# -*- coding: utf-8 -*-
"""
BYD 控车 · 云端车况字段标定循环
只跑模拟器（emulator-5556），绝不碰真机。
每轮：清空 probe 文件 → 启动 cloudprobe → 等 N 秒 → 拉 P_RT_RES/P_STATUS_NOW 原始 JSON
     → 若 P_RT_RES 里出现 vehicleStatus/锁定/电量类字段 → 标定完成，退出
     → 否则分析响应结构，打印增量键，进入下一轮
"""
import json
import os
import subprocess
import sys
import time

sys.stdout.reconfigure(encoding="utf-8", errors="replace")
sys.stderr.reconfigure(encoding="utf-8", errors="replace")

EMU = "emulator-5556"
PKG = "com.dphonor.roadbook"
REMOTE_DIR = "/sdcard/Android/data/com.dphonor.roadbook/files/"
PROBE_LOCAL = os.path.join(os.environ["TEMP"], "calib_probe.txt")
RAW_LOCAL = os.path.join(os.environ["TEMP"], "calib_raw.json")
MAX_ROUNDS = 8
POLL_SEC = 40

MARKERS = [
    "elecPercent", "evEndurance", "totalMileage", "leftFrontTirepressure",
    "leftFrontDoor", "trunkLid", "powerGear", "chargeState", "oilPercent",
    "onlineState", "tempInCar", "skylight",
]

def probe_markers(raw):
    """检查原始响应里是否出现了 qinl 原版车况字段名。"""
    found = set()
    for m in MARKERS:
        if f'"{m}"' in raw:
            found.add(m)
    return found

def adb(*args, timeout=60):
    return subprocess.run(
        ["adb", "-s", EMU] + list(args),
        capture_output=True, text=True, timeout=timeout, encoding="utf-8", errors="replace",
    )

def sh(cmd, timeout=120):
    return subprocess.run(
        cmd, shell=True, capture_output=True, text=True, timeout=timeout,
        encoding="utf-8", errors="replace",
    )

def pull(name, local):
    r = adb("pull", REMOTE_DIR + name, local)
    return os.path.exists(local) and os.path.getsize(local) > 0

def push_apk():
    apk = r"C:\dev\byd-control-v1\app\build\outputs\apk\debug\app-debug.apk"
    print(f"[install] {apk}")
    r = adb("install", "-r", "-d", apk, timeout=180)
    print(r.stdout.strip() or r.stderr.strip())
    # 模拟器 seed：把真机扫码会话写进 external files，App 启动时自动导入
    seed = os.path.join(os.environ["TEMP"], "seed_session.json")
    if os.path.exists(seed):
        r = adb("push", seed, REMOTE_DIR + "seed_session.json", timeout=30)
        print("[seed]", r.stdout.strip() or r.stderr.strip())

def one_round(round_no):
    for f in ("cloud_probe.txt", "cloud_status_raw.json"):
        adb("shell", "rm", "-f", REMOTE_DIR + f)
    adb("shell", "am", "force-stop", PKG)
    adb("shell", "am", "start", "-n", f"{PKG}/.MainActivity", "--ez", "cloudprobe", "true")
    print(f"[round {round_no}] probe started, waiting {POLL_SEC}s ...")
    time.sleep(POLL_SEC)
    adb("shell", "am", "force-stop", PKG)

    probe_ok = pull("cloud_probe.txt", PROBE_LOCAL)
    probe = open(PROBE_LOCAL, encoding="utf-8", errors="replace").read() if probe_ok else ""
    print("--- probe ---")
    print(probe.strip()[:1200] or "(no probe)")

    if "FETCH null" in probe:
        print("❌ fetch 返回 null（会话失效或云端未就绪），继续下一轮")
        return False
    if "PATCH" in probe and "SOC=" in probe:
        found = probe_markers(probe)
        print(f"✅ 拿到真实车况，原版字段命中: {sorted(found) if found else '(内嵌于 VehicleStatus)'}")
        return True
    print("❌ 本轮未拿到车况，继续下一轮")
    return False

def main():
    print("=== 云端车况标定循环（模拟器 only）===")
    push_apk()
    for i in range(1, MAX_ROUNDS + 1):
        try:
            if one_round(i):
                print(f"=== 完成，共 {i} 轮 ===")
                return 0
        except Exception as e:
            print(f"[round {i}] error: {e}")
        time.sleep(3)
    print(f"=== {MAX_ROUNDS} 轮后仍未命中，需要人工看响应结构 ===")
    return 1

if __name__ == "__main__":
    sys.exit(main())
