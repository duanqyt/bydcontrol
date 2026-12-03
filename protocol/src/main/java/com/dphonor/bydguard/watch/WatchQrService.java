package com.dphonor.bydguard.watch;

import android.content.Context;
import android.content.SharedPreferences;

import com.dphonor.roadbook.data.security.SecretStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/**
 * 扫码授权主流程（同步简化版，去协程/Zxing）。
 * 移植自 qinl {@code com.qinl.car.pub.cloud.WatchQrService}，保留核心 flow：
 *   WatchChan.init/selftest → serverTime 校时 → createQrCode → 轮询 qrCodeStatus
 *   （appChannel 非空即确认）→ getToken（最多 4 次）→ vehicleInfo/watchBlueInfo
 *   → 深度抽取 dk/keyNo/vin/mac → saveKey 落盘。
 *
 * TODO(zxing): qrPngB64 尚未移植（BydGuard 无 zxing core），当前以 payload 文本降级：
 *   把 uuid 字符串写入 files/watch_qr.txt 并交给 UI 展示，实车联调再补 PNG。
 * TODO(security): qinl 用 EncryptedSharedPreferences(qinl_secure_prefs)，BydGuard 无 AndroidX，
 *   这里用 AndroidKeyStore AES/GCM（SecretStore，ROADMAP S1）加密 DK/tokens/session；
 *   蓝牙密码 ble_watch_pwd 仍为明文（legacy 车机必需），后续评估同口径加密。
 */
public final class WatchQrService {
    private static final int MAX_ROUNDS = 6;
    private static final long POLL_MS = 2500;
    private static final long ROUND_MS = 110000;
    public static final String QR_PREFIX = "watchQRCode://yangwang=SEC_PRE";

    private static final String TAG = "WatchQrService";
    private static final String PREF = "guard";

    // qinl CredentialManager 对齐的存储键
    private static final String BLE_DK_KEY = "ble_dk_key";
    private static final String BLE_KA_KEY = "ble_ka_key";
    private static final String BLE_KD_KEY = "ble_kd_key";
    private static final String BLE_DK_SRC = "ble_dk_src";
    private static final String BLE_KEY_NO = "ble_key_no";
    private static final String BLE_KEY_NO_FP = "ble_key_no_fp";
    private static final String BLE_WATCH_MAC = "ble_watch_mac";
    private static final String BLE_WATCH_VIN = "ble_watch_vin";
    private static final String BLE_WATCH_USER_ID = "ble_watch_user_id";
    private static final String BLE_WATCH_IMEI = "ble_watch_imei";
    private static final String BLE_SIGN_TOKEN = "ble_sign_token";
    private static final String BLE_ENCRY_TOKEN = "ble_encry_token";
    private static final String BLE_AUTH_PROTO = "ble_auth_proto";
    private static final String BLE_AUTH_PROTO_STATE = "ble_auth_proto_state";
    private static final String BLE_WATCH_PWD = "ble_watch_pwd";
    private static final String BLE_WATCH_SESSION = "ble_watch_session";

    /** 流程事件回调（UI 层线程无关，自行切线程）。 */
    public interface QrCallback {
        void onPhase(String phase, String msg);          // init/log/qr/confirm/ok/fail
        void onQrPayload(String payload);                // 降级方案：出码后的文本 payload
        void onDone(boolean ok, String detail);
    }

    private static volatile boolean running = false;

    private WatchQrService() {
    }

    public static boolean isRunning() {
        return running;
    }

    public static void start(final Context context, final QrCallback cb) {
        final Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                flowSync(context, cb);
            }
        }, "bydguard-watch-qr");
        t.setDaemon(true);
        t.start();
    }

    /** 同步执行完整 flow（阻塞当前线程，最长约 6*110s）。 */
    public static void flowSync(Context context, QrCallback cb) {
        if (running) {
            if (cb != null) cb.onDone(false, "上一次扫码流程仍在运行");
            return;
        }
        running = true;
        try {
            run(context, cb);
        } finally {
            running = false;
        }
    }

    private static void run(Context context, QrCallback cb) {
        emit(cb, "init", "正在准备加密通道…");
        try {
            WatchChan.init(context);
        } catch (Throwable th) {
            fail(cb, "加密通道不可用：" + WatchChan.getLastError());
            return;
        }
        if (!WatchChan.isReady()) {
            fail(cb, "加密通道不可用：" + WatchChan.getLastError());
            return;
        }
        String selftest = WatchChan.selftest(context);
        if (selftest.length() > 0) {
            fail(cb, "通道自检未通过：\n" + selftest);
            return;
        }
        log(context, cb, "加密通道自检通过 ✓");

        for (int round = 1; round <= MAX_ROUNDS; round++) {
            WatchApiClient client = new WatchApiClient();
            try {
                client.serverTime();
            } catch (Throwable th) {
                log(context, cb, "校时失败（继续）：" + th.getMessage());
            }

            JSONObject qr;
            try {
                qr = client.createQrCode();
            } catch (Throwable th) {
                log(context, cb, "第 " + round + " 轮出码失败：" + th.getMessage());
                sleep(3000);
                continue;
            }
            String uuid = qr.optString("uuid", "");
            if (uuid.length() == 0) {
                log(context, cb, "第 " + round + " 轮没有 uuid：" + truncate(qr.toString(), 160));
                sleep(3000);
                continue;
            }

            String payload = QR_PREFIX + uuid;
            writeQrPayload(context, payload);  // 仅存档备用，不回传给 UI
            emitQr(cb, "qr", payload);
            log(context, cb, "第 " + round + " 轮出码成功 uuid=" + truncate(uuid, 16) + "… payload=" + payload);

            long t0 = System.currentTimeMillis();
            String lastStatus = "";
            boolean confirmed = false;
            while (System.currentTimeMillis() - t0 < ROUND_MS) {
                sleep(POLL_MS);
                try {
                    JSONObject status = client.qrCodeStatus(uuid);
                    String codeStatus = status.optString("codeStatus", "");
                    if (codeStatus.length() > 0 && !codeStatus.equals(lastStatus)) {
                        log(context, cb, "状态 codeStatus=" + codeStatus);
                        lastStatus = codeStatus;
                    }
                    String appChannel = client.getAppChannel();
                    if (appChannel != null && appChannel.length() > 0) {
                        confirmed = true;
                        break;
                    }
                } catch (Throwable th) {
                    log(context, cb, "轮询异常：" + th.getMessage());
                }
            }

            if (!confirmed) {
                log(context, cb, "第 " + round + " 轮二维码超时/过期，自动换新码…");
                continue;
            }

            emit(cb, "confirm", "已确认，正在换取蓝牙钥匙…");
            log(context, cb, "★ 官方 App 已确认 appChannel=" + client.getAppChannel());

            boolean tokenOk = false;
            for (int i = 1; i <= 4; i++) {
                try {
                    client.getToken(uuid);
                    tokenOk = true;
                    break;
                } catch (Throwable th) {
                    log(context, cb, "换 token 第 " + i + " 次失败：" + th.getMessage());
                    sleep(2000);
                }
            }
            if (!tokenOk) {
                log(context, cb, "换 token 连续失败，重新出码");
                continue;
            }

            JSONObject basic = null;
            for (int i = 1; i <= 4; i++) {
                try {
                    basic = fetchKeyMaterial(context, cb, client);
                    if (basic != null) {
                        break;
                    }
                } catch (Throwable th) {
                    log(context, cb, "取钥匙材料第 " + i + " 次失败：" + th.getMessage());
                }
                sleep(2000);
            }
            if (basic == null) {
                log(context, cb, "取钥匙材料连续失败，重新出码");
                continue;
            }

            String family = basic.optString("family", "");
            String dk = basic.optString("dk", "");
            if ("dk".equals(family) && dk.length() > 0) {
                saveKey(context, client, basic, dk);
                String fp = fp(dk);
                emit(cb, "ok", "钥匙已落盘：DK 新钥匙 dk=" + fp);
                log(context, cb, "★ 扫码授权完成：" + fp);
                if (cb != null) cb.onDone(true, "扫码授权成功 dk=" + fp);
                return;
            }
            if (family.length() > 0) {
                saveKey(context, client, basic, dk);
                emit(cb, "ok", "老钥匙已落盘（蓝牙密码）");
                if (cb != null) cb.onDone(true, "老钥匙已落盘");
                return;
            }
            log(context, cb, "云端没给钥匙材料，重新出码");
        }
        fail(cb, "连续 " + MAX_ROUNDS + " 轮二维码都没有被确认。请确认：用**比亚迪官方 App** 扫码，并在手机上点了「确认」。");
        if (cb != null) cb.onDone(false, "扫码授权失败");
    }

    // ---------------- 钥匙材料抽取 ----------------

    private static JSONObject fetchKeyMaterial(Context context, QrCallback cb, WatchApiClient c) {
        JSONObject vehicle = null;
        JSONObject blue = null;
        try {
            vehicle = c.vehicleInfo();
        } catch (Throwable th) {
            log(context, cb, "vehicleInfo 通道失败：" + msg(th));
        }
        try {
            blue = c.watchBlueInfo();
        } catch (Throwable th) {
            log(context, cb, "watchBlueInfo 通道失败：" + msg(th));
        }

        String[] dkKeys = {"dk", "bluetoothDk", "watchBlueToothKey", "empowerBluetoothKey"};
        String[] pwdKeys = {"blueToothPassword", "bluetoothPassword", "btPassword", "shared_bt_password"};
        String[] protoKeys = {"authBluetoothProtocol", "bluetoothAuthProtocol", "bluetooth_protocol"};
        String[] protoStateKeys = {"authBluetoothProtocolState", "bluetoothAuthProtocolState"};
        String[] macKeys = {"bluetoothMacAddress", "btMacAddress"};
        String[] keyNoKeys = {"empowerBluetoothKeyNo", "keyNumber"};
        String[] vinKeys = {"vin"};

        String dk = or(deepStr(vehicle, dkKeys), deepStr(blue, dkKeys));
        String pwd = or(deepStr(vehicle, pwdKeys), deepStr(blue, pwdKeys));
        String proto = or(deepStr(vehicle, protoKeys), deepStr(blue, protoKeys));
        String protoState = or(deepStr(vehicle, protoStateKeys), deepStr(blue, protoStateKeys));
        String mac = or(deepStr(vehicle, macKeys), deepStr(blue, macKeys));
        String keyNoStr = or(deepStr(vehicle, keyNoKeys), deepStr(blue, keyNoKeys));
        String vin = optString(vehicle, "vin", "");
        if (vin.length() == 0) vin = deepStr(vehicle, vinKeys);
        if (vin.length() == 0) vin = optString(blue, "vin", "");

        String family;
        if (dk.length() > 0) {
            family = "dk";
        } else {
            family = "legacy";
            // 对齐 qinl：family 判据看 authBluetoothProtocol（proto），不是 protoState
            if (pwd.length() <= 0 && !"0".equals(proto)) {
                family = "";
            }
        }
        if (family.length() == 0) {
            log(context, cb, "两个端点都没有钥匙材料：dk=空 blueToothPassword=空 authProto="
                    + (protoState.length() == 0 ? "(云端未给该字段)" : protoState));
            return null;
        }

        long keyNo = -1;
        try {
            keyNo = Long.parseLong(keyNoStr);
        } catch (Exception ignored) {}

        log(context, cb, "★ 钥匙材料识别：协议族=" + ("dk".equals(family) ? "DK 新钥匙" : "老钥匙")
                + " dk=" + (dk.length() == 0 ? "无" : fp(dk)) + " 蓝牙密码=" + (pwd.length() == 0 ? "无" : pwd.length() + "字符")
                + " authProto=" + (proto.length() == 0 ? "(未给)" : proto)
                + " authProtoState=" + (protoState.length() == 0 ? "(未给)" : protoState));

        JSONObject basic = new JSONObject();
        try {
            basic.put("dk", dk);
            basic.put("blueToothPassword", pwd);
            basic.put("authBluetoothProtocol", proto);
            if (protoState.length() > 0) basic.put("authBluetoothProtocolState", protoState);
            basic.put("family", family);
            basic.put("bluetoothMacAddress", mac);
            if (keyNo >= 0) basic.put("empowerBluetoothKeyNo", keyNo);
            if (vin.length() > 0) basic.put("vin", vin);
        } catch (Exception ignored) {}
        return basic;
    }

    /** 深度优先搜索候选键（最大深度 6，跳过空/"null"/"0"；auth 开头或含 Protocol 的键特殊保留）。 */
    private static String deepStr(Object obj, String[] keys) {
        LinkedHashSet<String> found = new LinkedHashSet<String>();
        walk(keys, found, obj, 0);
        Iterator<String> it = found.iterator();
        return it.hasNext() ? it.next() : "";
    }

    private static void walk(String[] keys, LinkedHashSet<String> found, Object obj, int depth) {
        if (obj == null || depth > 6) {
            return;
        }
        if (obj instanceof JSONObject) {
            JSONObject jo = (JSONObject) obj;
            for (String k : keys) {
                String v = jo.optString(k, "");
                if (v.length() > 0 && !"null".equals(v) && !"0".equals(v)) {
                    found.add(v);
                } else if ((k.startsWith("auth") || k.contains("Protocol")) && jo.has(k) && v.length() > 0) {
                    found.add(v);
                }
            }
            Iterator<String> it = jo.keys();
            while (it.hasNext()) {
                walk(keys, found, jo.opt(it.next()), depth + 1);
            }
        } else if (obj instanceof JSONArray) {
            JSONArray arr = (JSONArray) obj;
            for (int i = 0; i < arr.length(); i++) {
                walk(keys, found, arr.opt(i), depth + 1);
            }
        }
    }

    // ---------------- 落盘 ----------------

    private static void saveKey(Context context, WatchApiClient c, JSONObject bi, String dk) {
        long keyNo = bi.optLong("empowerBluetoothKeyNo", -1L);
        String mac = bi.optString("bluetoothMacAddress", "");
        String vin = bi.optString("vin", "");
        String pwd = bi.optString("blueToothPassword", "");
        String proto = bi.optString("authBluetoothProtocol", "");
        String protoState = bi.optString("authBluetoothProtocolState", "");
        String userId = c.getIdentifier();

        SharedPreferences p = context.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        SharedPreferences.Editor e = p.edit();
        if (dk != null && dk.trim().length() > 0) {
            String d = dk.trim();
            // 审计 #18 / ROADMAP S1：DK 用 AndroidKeyStore AES/GCM 加密落盘（密文头 0x02）。
            String enc = SecretStore.encrypt(context, d);
            e.putString(BLE_DK_KEY, enc);
            e.putString(BLE_KA_KEY, enc);
            e.putString(BLE_KD_KEY, enc);
            e.putString(BLE_DK_SRC, "scan");
        }
        e.putString(BLE_KEY_NO, String.valueOf(keyNo >= 0 ? keyNo : 0));
        e.putString(BLE_KEY_NO_FP, take(dk, 8).toUpperCase(Locale.ROOT));
        if (mac.length() > 0) {
            // 云端 bluetoothMacAddress 是车机 BLE MAC；授权更新后必须同步所有桥接键，
            // 否则旧车/旧钥匙的 ble_target_mac 会继续生效，出现「怎么都连不上」。
            e.putString(BLE_WATCH_MAC, mac);
            e.putString("ble_target_mac", mac);
            e.putString("bleMac", mac);
            e.putString("targetMac", mac);
        }
        if (vin.length() > 0) e.putString(BLE_WATCH_VIN, vin);
        if (userId != null && userId.length() > 0) e.putString(BLE_WATCH_USER_ID, userId);
        e.putString(BLE_WATCH_IMEI, c.getWatchImei());
        // 审计 #18 / ROADMAP S1：tokens 同口径加密落盘。
        if (c.getSignToken() != null && c.getSignToken().length() > 0) {
            e.putString(BLE_SIGN_TOKEN, SecretStore.encrypt(context, c.getSignToken()));
        }
        if (c.getEncryToken() != null && c.getEncryToken().length() > 0) {
            e.putString(BLE_ENCRY_TOKEN, SecretStore.encrypt(context, c.getEncryToken()));
        }

        // 协议族：有 dk 时按 qinl 语义，无云端字段则反推 "1"（DK 新钥匙）
        if (proto.length() > 0) {
            e.putString(BLE_AUTH_PROTO, proto.trim());
        } else if (dk.length() > 0) {
            e.putString(BLE_AUTH_PROTO, "1");
        } else if (pwd.length() > 0) {
            e.putString(BLE_AUTH_PROTO, "0");
        }
        e.putString(BLE_AUTH_PROTO_STATE, protoState.trim());
        if (pwd.length() > 0) {
            e.putString(BLE_WATCH_PWD, pwd.trim());  // 老钥匙蓝牙密码，legacy 车必需
        }

        JSONObject session = new JSONObject();
        try {
            session.put("watch_imei", c.getWatchImei());
            session.put("sign_token", c.getSignToken());
            session.put("encry_token", c.getEncryToken());
            session.put("app_channel", c.getAppChannel());
            session.put("identifier", c.getIdentifier());
            session.put("identifier_type", c.getIdentifierType());
            session.put("objective", vin.length() > 0 ? vin : c.getObjective());
            session.put("vehicle_brand", c.getVehicleBrand());
            session.put("app_version", c.getAppVersion());
            session.put("soft_type", c.getSoftType());
            session.put("terminal_type", c.getTerminalType());
            session.put("pass_word", c.getPassWord());
            session.put("support", c.getSupport());
            session.put("time_base", c.getTimeBase());
            // 审计 #18 / ROADMAP S1：session JSON 同口径加密落盘。
            e.putString(BLE_WATCH_SESSION, SecretStore.encrypt(context, session.toString()));
        } catch (Exception ignored) {}
        e.apply();
    }

    // ---------------- 工具 ----------------

    private static String or(String a, String b) {
        return a.length() > 0 ? a : b;
    }

    private static String optString(JSONObject o, String k, String def) {
        if (o == null) return def;
        String v = o.optString(k, def);
        return v == null ? def : v;
    }

    private static String take(String s, int n) {
        if (s == null) return "";
        return s.length() <= n ? s : s.substring(0, n);
    }

    private static String fp(String s) {
        if (s == null) return "无";
        if (s.length() <= 10) return "len=" + s.length();
        return take(s, 6) + "…" + s.substring(s.length() - 4) + "(" + s.length() + "字符)";
    }

    private static String msg(Throwable th) {
        String m = th.getMessage();
        return m == null ? th.getClass().getSimpleName() : m;
    }

    private static String truncate(String s, int n) {
        if (s == null) return "";
        return s.length() <= n ? s : s.substring(0, n);
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {}
    }

    private static void emit(QrCallback cb, String phase, String msg) {
        if (cb != null) cb.onPhase(phase, msg);
    }

    private static void emitQr(QrCallback cb, String phase, String msg) {
        if (cb != null) {
            cb.onPhase(phase, msg);
            cb.onQrPayload(msg);  // 只传纯 payload，不掺文件路径
        }
    }

    private static void log(Context context, QrCallback cb, String s) {
        emit(cb, "log", s);
        appendCsv(context, "WATCH-QR", s);
    }

    private static void fail(QrCallback cb, String s) {
        emit(cb, "fail", s);
        if (cb != null) cb.onDone(false, s);
    }

    /** 降级方案：把二维码 payload 文本写入 files/watch_qr.txt（TODO: ZXing PNG）。 */
    private static String writeQrPayload(Context context, String payload) {
        try {
            File dir = context.getExternalFilesDir(null);
            File f = new File(dir, "watch_qr.txt");
            FileWriter w = new FileWriter(f, false);
            w.write(payload);
            w.close();
            return f.getAbsolutePath();
        } catch (Exception e) {
            return payload;
        }
    }

    private static final Object CSV_LOCK = new Object();

    private static void appendCsv(Context context, String ev, String detail) {
        try {
            synchronized (CSV_LOCK) {
                File f = new File(context.getExternalFilesDir(null), "guard.csv");
                boolean fresh = !f.exists() || f.length() == 0;
                PrintWriter pw = new PrintWriter(new FileWriter(f, true), true);
                if (fresh) pw.println("time,event,detail,rssi");
                String t = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(new Date());
                pw.printf(Locale.US, "%s,%s,%s,%d%n", t, ev, detail.replace(',', ' '), 0);
                pw.close();
            }
        } catch (Exception ignored) {}
    }
}
