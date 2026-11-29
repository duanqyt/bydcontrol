package com.dphonor.bydguard.ble;

import android.util.Log;

import java.util.Arrays;

/**
 * 蓝牙钥匙认证状态机（qinl WatchBleCrypto 软件手表算法）。
 *
 * 流程：IDLE → APP_RND（发 appRnd8 + keyNo）→ 收 vehRnd8 → AUTH（发认证帧）→ SESSION
 * 密钥派生与认证帧全部交给 WatchBleCrypto：
 *   KDF = SHA256( hexToBytes(dk) ‖ carRandom8 ‖ appRandom8 )
 *   IV  = carRandom8 ‖ appRandom8（车在前）
 *   AuthFrame = 5B B5 + AES-ECB(([D8,FF×11] ‖ CMAC4) XOR IV) + F5 FA
 */
public class BydAuthStateMachine {
    private static final String TAG = "BydGuardBle";

    public enum State { IDLE, APP_RND, AUTH, SESSION }

    public static final int RESP_AUTH_OK = 0x01;
    public static final int RESP_AUTH_CMAC_FAIL = 0x60;
    public static final int RESP_AUTH_ID_FAIL = 0x61;

    // TX typeCode（native_analysis.md §1）：AppRnd=0xD6, Auth=0xD8（TX 方向）
    private static final int TYPE_APP_RND = 0xD6;
    // RX：随机数交换应答 type=0x2A；失败/挑战 0x2B。
    private static final int TYPE_VEHICLE_RND_RESP = BydFrameCodec.TYPE_VEHICLE_RND;
    private static final int TYPE_AUTH_FAIL_RESP = BydFrameCodec.TYPE_AUTH_FAIL;
    // 车端随机数应答布局（A5 5A 定长帧）：[5..12]=carRnd8，[13]=keyState。
    private static final int OFF_CAR_RND = 5;
    private static final int OFF_KEY_STATE = 13;

    private final BydFrameCodec codec;

    private State state = State.IDLE;
    private String dkHex = "";
    private String keyNumber = "0";
    /** R7：keyNumber 字节数开关。false=1 字节（匹配协议向量），true=2 字节（官方 short 签名试验）。 */
    private boolean keyNo2Byte = false;
    private final java.security.SecureRandom random = new java.security.SecureRandom();
    private byte[] appRnd8 = new byte[8];
    private byte[] carRnd8 = new byte[8];

    /** 兼容旧构造：SessionCrypto 已改为薄包装，认证帧走 WatchBleCrypto，不再依赖它。 */
    public BydAuthStateMachine(BydFrameCodec codec, SessionCrypto crypto) {
        this.codec = codec;
    }

    public BydAuthStateMachine(BydFrameCodec codec) {
        this.codec = codec;
    }

    public synchronized State getState() {
        return state;
    }

    /**
     * 注入 dk（hex 字符串）与 keyNo。dk 全程按 hex 字符串处理。
     * 只有 DK/keyNo 真正变化时才重置状态：旧实现每次控车都调 setDk，
     * 会把 SESSION 打回 IDLE 并重跑 APP_RND→AUTH（审计 M4.4）。
     */
    public synchronized void setDk(String dk, String keyNumber) {
        String newDk = dk == null ? "" : dk.trim();
        String newKeyNo = (keyNumber == null || keyNumber.trim().isEmpty())
                ? this.keyNumber : keyNumber.trim();
        boolean changed = !newDk.equals(this.dkHex) || !newKeyNo.equals(this.keyNumber);
        this.dkHex = newDk;
        this.keyNumber = newKeyNo;
        if (changed) {
            this.state = State.IDLE;
            Arrays.fill(carRnd8, (byte) 0);
            Arrays.fill(appRnd8, (byte) 0);
        }
    }

    /** 仅当 DK/keyNo 变化时注入；返回是否发生了重置。 */
    public synchronized boolean setDkIfChanged(String dk, String keyNumber) {
        String newDk = dk == null ? "" : dk.trim();
        String newKeyNo = (keyNumber == null || keyNumber.trim().isEmpty())
                ? this.keyNumber : keyNumber.trim();
        if (newDk.equals(this.dkHex) && newKeyNo.equals(this.keyNumber)) {
            return false;
        }
        setDk(newDk, newKeyNo);
        return true;
    }

    /**
     * 作废当前会话（0x2A 挑战、0x2B 失败、断链）。
     * 保留 dk/keyNo，只清随机数与状态，下一次 authenticateIfNeeded 会重跑握手。
     */
    public synchronized void invalidateSession(String reason) {
        if (state != State.IDLE) {
            Log.w(TAG, "认证会话作废：" + state + " → IDLE（" + reason + "）");
        }
        state = State.IDLE;
        Arrays.fill(carRnd8, (byte) 0);
        Arrays.fill(appRnd8, (byte) 0);
    }

    /** 构造 app 随机数帧（8 随机字节 + keyNo），进入 APP_RND。 */
    public synchronized byte[] createAppRndFrame(String keyNumber) {
        if (keyNumber != null && !keyNumber.trim().isEmpty()) {
            this.keyNumber = keyNumber.trim();
        }
        random.nextBytes(appRnd8);
        byte[] frame = new byte[BydFrameCodec.FIXED_FRAME_LEN];
        frame[0] = (byte) 0x5A;  // 原版实测 magic 字节序：5A A5（此前写反导致车端零回包）
        frame[1] = (byte) 0xA5;
        frame[2] = (byte) TYPE_APP_RND;
        System.arraycopy(appRnd8, 0, frame, 3, 8);       // [3..10] = appRnd8
        if (keyNo2Byte) {
            // R7 试验：官方 JNI 签名 keyNo 为 short（16 位），写入 [11..12] 两字节。
            int kv = parseIntSafe(this.keyNumber);
            frame[11] = (byte) ((kv >>> 8) & 0xFF);
            frame[12] = (byte) (kv & 0xFF);
            for (int i = 13; i <= 16; i++) {
                frame[i] = (byte) 0xFF;
            }
        } else {
            frame[11] = (byte) (parseIntSafe(this.keyNumber) & 0xFF); // [11] = keyNo（1 字节，与协议向量一致）
            for (int i = 12; i <= 16; i++) {
                frame[i] = (byte) 0xFF;
            }
        }
        frame[17] = codec.crc8(frame, 0, 16);
        frame[18] = (byte) 0xF5;
        frame[19] = (byte) 0xFA;
        state = State.APP_RND;
        return frame;
    }

    /** R7：keyNumber 按 1 字节还是 2 字节写入 APP_RND 帧（默认 1 字节，与协议向量一致）。 */
    public synchronized void setKeyNo2Byte(boolean twoByte) {
        this.keyNo2Byte = twoByte;
    }

    public synchronized boolean isKeyNo2Byte() {
        return keyNo2Byte;
    }

    /**
     * 车端随机数应答校验结果（qinl BleAuthSession：type / crc8CheckResult / keyState 三项）。
     * 任一项不通过都不得进入 AUTH，且应换下一个 keyNo 候选。
     */
    public static final class VehicleRndCheck {
        public final boolean ok;
        public final int typeCode;
        public final int keyState;
        public final int crc8CheckResult;
        public final String reason;

        VehicleRndCheck(boolean ok, int typeCode, int keyState, int crc8CheckResult, String reason) {
            this.ok = ok;
            this.typeCode = typeCode;
            this.keyState = keyState;
            this.crc8CheckResult = crc8CheckResult;
            this.reason = reason;
        }
    }

    /**
     * 校验并解析车端随机数帧（vehRnd8 在 [5..12]）。
     * 响应帧实测布局（两次交互一致）：
     *   [0..1] A5 5A | [2] 响应类型(0x2A) | [3] 回显请求类型(0xD6) | [4] 01
     *   [5..12] carRnd8 | [13] 01(keyState) | [14..16] FF×3 | [17] CRC | [18..19] F5 FA
     * crc8CheckResult 用本地 CRC8 重算：1=通过；keyState 必须为 1（钥匙已激活）。
     */
    public synchronized VehicleRndCheck checkVehicleRndFrame(byte[] frame, boolean crcOkHint) {
        if (frame == null || frame.length < BydFrameCodec.FIXED_FRAME_LEN) {
            return new VehicleRndCheck(false, -1, -1, 0, "帧长度不足 " + (frame == null ? 0 : frame.length));
        }
        int magic = ((frame[0] & 0xFF) << 8) | (frame[1] & 0xFF);
        if (magic != BydFrameCodec.MAGIC_A55A && magic != BydFrameCodec.MAGIC_5AA5) {
            return new VehicleRndCheck(false, -1, -1, 0, "magic 不是 A55A");
        }
        int typeCode = frame[2] & 0xFF;
        if (typeCode != TYPE_VEHICLE_RND_RESP) {
            String why = typeCode == TYPE_AUTH_FAIL_RESP
                    ? "收到 0x2B 认证结果帧（不是随机数应答 0x2A）"
                    : "响应 type=0x" + Integer.toHexString(typeCode) + "，不是 0x2A";
            return new VehicleRndCheck(false, typeCode, -1, 0, why);
        }
        int crcCalc = codec.crc8(frame, 0, 16) & 0xFF;
        int crcField = frame[17] & 0xFF;
        int crcResult = (crcCalc == crcField && crcOkHint) ? 1 : 0;
        if (crcResult != 1) {
            return new VehicleRndCheck(false, typeCode, -1, 0,
                    "CRC8 不通过 calc=0x" + Integer.toHexString(crcCalc)
                            + " field=0x" + Integer.toHexString(crcField));
        }
        int keyState = frame[OFF_KEY_STATE] & 0xFF;
        if (keyState != 1) {
            // qinl：1=可用；0=车无钥匙/未激活；2=车已被其他设备连接。
            String why = keyState == 0 ? "车无钥匙/钥匙未激活 keyState=0"
                    : keyState == 2 ? "车已被其他设备连接 keyState=2"
                    : "keyState=0x" + Integer.toHexString(keyState) + "（非 1）";
            return new VehicleRndCheck(false, typeCode, keyState, crcResult, why);
        }
        System.arraycopy(frame, OFF_CAR_RND, carRnd8, 0, 8);
        return new VehicleRndCheck(true, typeCode, keyState, crcResult, "ok");
    }

    /** 兼容旧调用：只取随机数（调用方负责先用 checkVehicleRndFrame 校验）。 */
    public synchronized void parseVehicleRndFrame(byte[] frame) {
        if (frame == null || frame.length < 13) {
            return;
        }
        System.arraycopy(frame, 5, carRnd8, 0, 8);
    }

    /** 构造认证帧（WatchBleCrypto.buildAuthFrame），进入 AUTH。 */
    public synchronized byte[] createAuthenticationFrame(String dk) {
        if (dk != null && !dk.trim().isEmpty()) {
            this.dkHex = dk.trim();
        }
        byte[] frame = WatchBleCrypto.INSTANCE.buildAuthFrame(dkHex, carRnd8, appRnd8);
        state = State.AUTH;
        return frame;
    }

    /**
     * 处理认证响应。只有 code==0x01 才进入 SESSION；
     * 0x60/0x61 或其他值一律回到 IDLE，并清掉本次随机数（换 keyNo 必须重发 AppRnd）。
     */
    public synchronized boolean onAuthResponse(int code) {
        if (code == RESP_AUTH_OK) {
            state = State.SESSION;
            return true;
        }
        state = State.IDLE;
        Arrays.fill(carRnd8, (byte) 0);
        Arrays.fill(appRnd8, (byte) 0);
        return false;
    }

    public synchronized byte[] getDk() {
        return WatchBleCrypto.INSTANCE.hexToBytes(dkHex);
    }

    public synchronized String getDkHex() {
        return dkHex;
    }

    public synchronized String getKeyNumber() {
        return keyNumber;
    }

    public synchronized byte[] getCarRnd8() {
        return carRnd8.clone();
    }

    public synchronized byte[] getAppRnd8() {
        return appRnd8.clone();
    }

    private static int parseIntSafe(String s) {
        try {
            return Integer.parseInt(s);
        } catch (Exception e) {
            return 0;
        }
    }

    public static byte[] hexToBytes(String hex) {
        return WatchBleCrypto.INSTANCE.hexToBytes(hex);
    }
}
