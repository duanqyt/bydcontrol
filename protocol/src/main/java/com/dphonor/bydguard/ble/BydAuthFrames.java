package com.dphonor.bydguard.ble;

import java.util.Arrays;

/**
 * BLE 认证阶段扩展帧构造器。
 *
 * 依据调研（04-自研版差距分析 R3/R4 与官方 JNI 能力面）：
 * 官方除"随机数交换 + 通用认证"外，还有 WakeUp（唤醒）、Version（版本协商）、
 * KA（密钥协商）、UserId/Pwd（用户ID/密码）、CS（CS认证）等阶段。
 *
 * 约定：官方真实 type/码值在加密段内，未能静态提取（03-静态分析与缺口 G2）。
 * 因此所有帧构造器 **typeCode 一律参数化**，默认值仅为占位并标注"待 HCI 抓包确认"，
 * 严禁硬编码猜测值进常量表——猜错码值可能触发非预期动作（02-蓝牙控车协议 §5.2）。
 *
 * 帧结构全部对齐 {@link BydFrameCodec}：
 * - WakeUp / Version：定长 A55A 帧（CRC8 覆盖 0..16，不写 seqNo，与 APP_RND 同规则）
 * - KA / UserId / Pwd / CS / RssiArea：明文变长帧（C55C 路径，type+len+payload+crc8+F5FA）
 */
public class BydAuthFrames {

    /** 定长帧 magic（发送方向，原版实测 5A A5）。 */
    private static final int MAGIC_TX = BydFrameCodec.MAGIC_5AA5;
    /** 明文变长帧 magic。 */
    private static final int MAGIC_VAR_PLAIN = BydFrameCodec.MAGIC_C55C;
    /** 固定帧 payload 长度。 */
    private static final int FIXED_PAYLOAD_LEN = BydFrameCodec.FIXED_PAYLOAD_LEN;
    /** 固定帧总长。 */
    private static final int FIXED_FRAME_LEN = BydFrameCodec.FIXED_FRAME_LEN;

    /** 待抓包确认的默认占位 typeCode（仅用于自检与默认构造，正式接入需以 HCI 抓包校准）。 */
    public static final int TYPE_WAKE_UP_PLACEHOLDER = 0x01;
    public static final int TYPE_VERSION_PLACEHOLDER = 0x02;
    public static final int TYPE_KA_PLACEHOLDER = 0x30;
    public static final int TYPE_USER_ID_PLACEHOLDER = 0x31;
    public static final int TYPE_PWD_PLACEHOLDER = 0x32;
    public static final int TYPE_CS_AUTH_PLACEHOLDER = 0x33;
    public static final int TYPE_RSSI_AREA_PLACEHOLDER = 0x34;

    /** 构造器无状态；如需 seqNo 由 BydFrameCodec 管理，本类不涉及。 */
    public BydAuthFrames() {
    }

    // ---------------- 定长帧（A55A 路径） ----------------

    /**
     * WakeUp 唤醒帧（A55A 定长）。
     * payload 14 字节右补 0；不写 seqNo（与 APP_RND 同规则，避免破坏帧内语义）。
     *
     * @param typeCode 唤醒帧类型码（官方真实值待 HCI 抓包确认，此处参数化）
     */
    public byte[] buildWakeUpFrame(int typeCode) {
        return buildFixedNoSeq(typeCode, new byte[0]);
    }

    /**
     * Version 版本协商帧（A55A 定长）。
     * payload 首字节为版本号（大端 1 字节），其余补 0。
     *
     * @param typeCode 版本帧类型码（待抓包确认）
     * @param version 协议版本号（1 字节；超出范围截断）
     */
    public byte[] buildVersionFrame(int typeCode, int version) {
        byte[] payload = new byte[FIXED_PAYLOAD_LEN];
        payload[0] = (byte) (version & 0xFF);
        return buildFixedNoSeq(typeCode, payload);
    }

    /** 定长帧构造（不写 seqNo，CRC 覆盖 0..16，尾部 F5FA）。 */
    private byte[] buildFixedNoSeq(int typeCode, byte[] payload) {
        byte[] frame = new byte[FIXED_FRAME_LEN];
        putMagic(frame, 0, MAGIC_TX);
        frame[2] = (byte) (typeCode & 0xFF);
        if (payload != null) {
            System.arraycopy(payload, 0, frame, 3, Math.min(payload.length, FIXED_PAYLOAD_LEN));
        }
        // 不写 [4..5] seqNo：与 APP_RND 规则一致，seq 由上层单槽机制锚定
        frame[17] = BydFrameCodec.crc8(frame, 0, 16);
        putMagic(frame, 18, BydFrameCodec.TAIL_MAGIC);
        return frame;
    }

    // ---------------- 明文变长帧（C55C 路径） ----------------

    /**
     * KA 密钥协商帧（明文变长 C55C）。
     *
     * @param typeCode KA 类型码（待抓包确认）
     * @param payload 协商负载（字节布局待抓包确认，本实现为透传）
     */
    public byte[] buildKaFrame(int typeCode, byte[] payload) {
        return buildVarPlain(typeCode, payload == null ? new byte[0] : payload);
    }

    /**
     * UserId 帧（明文变长 C55C）。
     *
     * @param typeCode 类型码（待抓包确认）
     * @param userId 用户 ID（UTF-8 字节；超过 251 字节截断并告警）
     */
    public byte[] buildUserIdFrame(int typeCode, String userId) {
        byte[] p = userId == null ? new byte[0] : userId.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        return buildVarPlain(typeCode, p);
    }

    /**
     * Pwd 帧（明文变长 C55C）。
     *
     * @param typeCode 类型码（待抓包确认）
     * @param pwdHash 密码哈希（hex/明文按接入约定透传，布局待抓包确认）
     */
    public byte[] buildPwdFrame(int typeCode, String pwdHash) {
        byte[] p = pwdHash == null ? new byte[0] : pwdHash.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        return buildVarPlain(typeCode, p);
    }

    /**
     * CS 认证帧（明文变长 C55C）。
     *
     * @param typeCode 类型码（待抓包确认）
     * @param challenge 车端下发的挑战负载（透传，布局待抓包确认）
     */
    public byte[] buildCsAuthFrame(int typeCode, byte[] challenge) {
        return buildVarPlain(typeCode, challenge == null ? new byte[0] : challenge);
    }

    /**
     * RSSI 区域上报帧（明文变长 C55C）。
     * 对应官方 {@code sendRssiLocationArea}——App 算出区域后上报车端。
     *
     * @param typeCode 类型码（待抓包确认）
     * @param areaCode 区域码（枚举语义待抓包确认，此处透传）
     * @param rssiDb 判定 RSSI（dBm，按 2 字节大端定点写入 ×10）
     */
    public byte[] buildRssiAreaFrame(int typeCode, int areaCode, float rssiDb) {
        byte[] p = new byte[3];
        p[0] = (byte) (areaCode & 0xFF);
        int v = Math.round(rssiDb * 10f) & 0xFFFF; // dBm×10 定点化
        p[1] = (byte) ((v >>> 8) & 0xFF);
        p[2] = (byte) (v & 0xFF);
        return buildVarPlain(typeCode, p);
    }

    /** 明文变长帧构造：C5 5C + type + len + payload + crc8 + F5FA。 */
    private byte[] buildVarPlain(int typeCode, byte[] payload) {
        byte[] p = payload == null ? new byte[0] : payload;
        if (p.length > 251) {
            throw new IllegalArgumentException("变长帧 payload 过长: " + p.length);
        }
        int n = p.length;
        byte[] frame = new byte[n + 7];
        putMagic(frame, 0, MAGIC_VAR_PLAIN);
        frame[2] = (byte) (typeCode & 0xFF);
        frame[3] = (byte) n;
        System.arraycopy(p, 0, frame, 4, n);
        frame[n + 4] = BydFrameCodec.crc8(frame, 0, n + 3);
        putMagic(frame, n + 5, BydFrameCodec.TAIL_MAGIC);
        return frame;
    }

    /** 帧自检：魔数、尾部、CRC 全部通过。供测试与接入前自检使用。 */
    public static boolean selfCheck(byte[] frame) {
        if (frame == null || frame.length < 7) {
            return false;
        }
        int magic = readMagic(frame, 0);
        if (magic == MAGIC_TX) {
            if (frame.length != FIXED_FRAME_LEN) return false;
            if (readMagic(frame, 18) != BydFrameCodec.TAIL_MAGIC) return false;
            return (BydFrameCodec.crc8(frame, 0, 16) & 0xFF) == (frame[17] & 0xFF);
        }
        if (magic == MAGIC_VAR_PLAIN) {
            int n = frame[3] & 0xFF;
            if (frame.length != n + 7) return false;
            if (readMagic(frame, n + 5) != BydFrameCodec.TAIL_MAGIC) return false;
            return (BydFrameCodec.crc8(frame, 0, n + 3) & 0xFF) == (frame[n + 4] & 0xFF);
        }
        return false;
    }

    /** 定长帧 payload（[3..16]，14 字节）。 */
    public static byte[] fixedPayload(byte[] frame) {
        return Arrays.copyOfRange(frame, 3, 17);
    }

    // ---------------- 工具 ----------------

    private static void putMagic(byte[] buf, int off, int magic) {
        buf[off] = (byte) ((magic >>> 8) & 0xFF);
        buf[off + 1] = (byte) (magic & 0xFF);
    }

    private static int readMagic(byte[] buf, int off) {
        if (buf == null || off + 1 >= buf.length) return -1;
        return ((buf[off] & 0xFF) << 8) | (buf[off + 1] & 0xFF);
    }
}
