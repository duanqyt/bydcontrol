package com.dphonor.bydguard.ble;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * 控车命令构建（qinl WatchBleCrypto 软件手表算法）。
 *
 * 命令码来自原版 BtJniUtils 码表：
 *   解锁 0x05、锁车 0x07、熄火 0x09、关窗 0x0C、开尾箱 0x1A、关尾箱 0x18、
 *   闪灯 0x16、寻车 0x0A、启动 0x02、开空调 0x03、关空调 0x08。
 *
 * 控制帧：WatchBleCrypto.buildCtrlFrame(dk, carRandom8, appRandom8, cmd, counter)
 *   data12 = [E5, cmd, counterHi, counterLo, FF×8]
 *   plain16 = data12 ‖ CMAC(cmacKey, data12)[0:4]
 *   cipher  = AES-128-ECB(sessionKey, plain16 XOR (carRandom8 ‖ appRandom8))
 *   frame   = 5B B5 ‖ cipher(16B) ‖ F5 FA（无 CRC8 字段）
 * counter 自增：起 1，>=65535 回 1。
 */
public class BydControlCommands {
    public static final int FEATURE_UNLOCK_FOUR_DOORS = 9001;
    public static final int FEATURE_LOCK = 9002;

    public static final int CMD_START = 0x02;
    public static final int CMD_AC_ON = 0x03;
    public static final int CMD_UNLOCK = 0x05;
    public static final int CMD_LOCK = 0x07;
    public static final int CMD_AC_OFF = 0x08;
    public static final int CMD_FLAMEOUT = 0x09;
    public static final int CMD_FIND = 0x0A;
    public static final int CMD_CLOSE_WINDOWS = 0x0C;
    public static final int CMD_FLASH = 0x16;
    public static final int CMD_TRUNK_CLOSE = 0x18;
    public static final int CMD_TRUNK_OPEN = 0x1A;

    private final AtomicInteger counter = new AtomicInteger(1);

    /** 兼容旧构造：构建器不再需要 codec（不再使用 seqNo/CRC8）。 */
    public BydControlCommands(BydFrameCodec codec) {
    }

    public BydControlCommands() {
    }

    public static int getCmdCtrlCode(int featureId) {
        switch (featureId) {
            case FEATURE_UNLOCK_FOUR_DOORS:
                return CMD_UNLOCK;
            case FEATURE_LOCK:
                return CMD_LOCK;
            default:
                return -1;
        }
    }

    /** 取下一个控制帧计数器：起 1，>=65535 回 1（与 qinl nextCtrlCounter 一致）。 */
    public int nextCtrlCounter() {
        int i;
        do {
            i = counter.get();
        } while (!counter.compareAndSet(i, i >= 65535 ? 1 : i + 1));
        return i;
    }

    public byte[] buildUnlockFrame(String dkHex, byte[] carRandom8, byte[] appRandom8) {
        return buildControlFrame(FEATURE_UNLOCK_FOUR_DOORS, dkHex, carRandom8, appRandom8);
    }

    public byte[] buildLockFrame(String dkHex, byte[] carRandom8, byte[] appRandom8) {
        return buildControlFrame(FEATURE_LOCK, dkHex, carRandom8, appRandom8);
    }

    public byte[] buildControlFrame(int featureId, String dkHex, byte[] carRandom8, byte[] appRandom8) {
        int cmd = getCmdCtrlCode(featureId);
        if (cmd < 0) {
            return null;
        }
        return buildCmdFrame(cmd, dkHex, carRandom8, appRandom8);
    }

    /** v3.0：按原始 cmd 字节构建 5BB5 控制帧（用于已验证的熄火指令码）。 */
    public byte[] buildCmdFrame(int cmd, String dkHex, byte[] carRandom8, byte[] appRandom8) {
        if (cmd <= 0 || cmd > 0xFF) {
            return null;
        }
        return WatchBleCrypto.INSTANCE.buildCtrlFrame(
                dkHex == null ? "" : dkHex.trim(),
                carRandom8,
                appRandom8,
                cmd,
                nextCtrlCounter());
    }
}
