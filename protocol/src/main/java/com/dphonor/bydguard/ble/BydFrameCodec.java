package com.dphonor.bydguard.ble;

import java.util.Arrays;

/**
 * 比亚迪蓝牙钥匙帧编解码。
 *
 * 控制帧（20 字节定长）：
 *   [0..1]  0x5AA5（大端；原版实测 5A A5）
 *   [2]     typeCode
 *   [3..16] payload（14 字节）
 *   [17]    CRC8
 *   [18..19]0xF5FA（大端）
 *
 * 变长帧（HwRpa 格式，认证长帧）：
 *   [0..1]  0xB55B 或 0xC55C（大端）
 *   [2]     typeCode / HwRpa 标记
 *   [3]     有效载荷长度 N
 *   [4..N+3] payload
 *   [N+4]   CRC8
 *   [N+5..N+6] 0xF5FA
 *   总长 = N + 7
 *
 * 发送帧 seqNo：大端 16bit，位于整帧 [4..5]；
 * 响应帧 seqNo：位于 dataInfo（即整帧去掉前两字节后的 [2..3]）。
 */
public class BydFrameCodec {
    public static final int MAGIC_A55A = 0xA55A; // 车端回包/旧解析路径的定长帧 magic（RX）
    public static final int MAGIC_5AA5 = 0x5AA5; // App 发送定长帧 magic（TX，原版实测 5A A5）
    public static final int MAGIC_B55B = 0xB55B; // 变长帧（HwRpa）
    public static final int MAGIC_C55C = 0xC55C; // 变长帧（HwRpa）
    public static final int MAGIC_5BB5 = 0x5BB5; // 加密帧（固定 20B，无 CRC，R2 修复）
    public static final int TAIL_MAGIC = 0xF5FA;

    // 明文响应 typeCode（dataInfo[0]）。
    // 0x2A：随机数交换应答（也是会话中车端要求重认证的挑战）；
    // 0x2B：认证结果帧 NewBtKeyAuth（code=0x01 才是成功，0x60/0x61 为失败）；
    // 0x24：控车回执。
    public static final int TYPE_VEHICLE_RND = 0x2A;
    public static final int TYPE_AUTH_FAIL = 0x2B; // 名字沿用调用方习惯：0x2B 既可能是失败结果
    public static final int TYPE_CTRL_RESP = 0x24;
    // 回执首字节：认证 D8，控车 E5。
    public static final int MARK_AUTH = 0xD8;
    public static final int MARK_CTRL = 0xE5;

    public static final int FIXED_FRAME_LEN = 20;
    public static final int FIXED_PAYLOAD_LEN = 14;
    /** 定长帧 CRC8 覆盖范围：索引 0..16（首部+type+完整 payload），与 DataSendRecv 的 crc8(frame,0,16) 对齐。 */
    private static final int FIXED_CRC_END = 16;

    // TODO(native): CRC8 多项式/初值/输出异或需按 BtJniUtils.crc8 真值校准。
    // 当前实现为常见 CRC-8(poly=0x07, init=0x00, xorout=0x00)，表驱动。
    private static final int CRC8_POLY = 0x07;
    private static final int CRC8_INIT = 0x00;
    private static final byte[] CRC8_TABLE = buildCrc8Table();

    private int seqNo;

    public BydFrameCodec() {
        this.seqNo = 0;
    }

    /** 取下一个发送 seqNo（0..65535 循环）。 */
    public synchronized int nextSeqNo() {
        int v = seqNo;
        seqNo = (seqNo + 1) & 0xFFFF;
        return v;
    }

    public synchronized void setSeqNoBase(int base) {
        this.seqNo = base & 0xFFFF;
    }

    // ---------------- 编码 ----------------

    /** 构建定长控制帧；seqNo 写入 [4..5]（会覆盖 payload 的第 1、2 字节）。 */
    public byte[] buildFixedFrame(int typeCode, byte[] payload, int seqNo) {
        byte[] frame = new byte[FIXED_FRAME_LEN];
        putMagic(frame, 0, MAGIC_5AA5);
        frame[2] = (byte) (typeCode & 0xFF);
        if (payload != null) {
            System.arraycopy(payload, 0, frame, 3, Math.min(payload.length, FIXED_PAYLOAD_LEN));
        }
        putSeqNo(frame, 4, seqNo);
        frame[17] = crc8(frame, 0, FIXED_CRC_END);
        putMagic(frame, 18, TAIL_MAGIC);
        return frame;
    }

    /** 构建定长控制帧（seqNo 自动递增）。 */
    public byte[] buildFixedFrame(int typeCode, byte[] payload) {
        return buildFixedFrame(typeCode, payload, nextSeqNo());
    }

    /** 构建变长帧（HwRpa）。magic 取 MAGIC_B55B 或 MAGIC_C55C。 */
    public byte[] buildVariableFrame(int magic, int typeCode, byte[] payload) {
        if (magic != MAGIC_B55B && magic != MAGIC_C55C) {
            throw new IllegalArgumentException("magic 不是 B55B/C55C");
        }
        byte[] p = payload == null ? new byte[0] : payload;
        if (p.length > 251) {
            throw new IllegalArgumentException("payload 过长: " + p.length);
        }
        int n = p.length;
        byte[] frame = new byte[n + 7];
        putMagic(frame, 0, magic);
        frame[2] = (byte) (typeCode & 0xFF);
        frame[3] = (byte) n;
        System.arraycopy(p, 0, frame, 4, n);
        frame[n + 4] = crc8(frame, 0, n + 3);
        putMagic(frame, n + 5, TAIL_MAGIC);
        return frame;
    }

    // ---------------- 解码 ----------------

    public DecodedFrame decode(byte[] raw) {
        if (raw == null || raw.length < 7) {
            return DecodedFrame.invalid(raw);
        }
        int magic = readMagic(raw, 0);
        if (magic == MAGIC_A55A || magic == MAGIC_5AA5) {
            if (raw.length < FIXED_FRAME_LEN) {
                return DecodedFrame.invalid(raw);
            }
            if (readMagic(raw, 18) != TAIL_MAGIC) {
                return DecodedFrame.invalid(raw, "tail");
            }
            byte[] payload = Arrays.copyOfRange(raw, 3, 17);
            boolean crcOk = (crc8(raw, 0, FIXED_CRC_END) & 0xFF) == (raw[17] & 0xFF);
            int seqNo = parseSeqNo(raw, 4);
            return new DecodedFrame(raw, magic, raw[2] & 0xFF, payload, seqNo, false, crcOk);
        }
        if (magic == MAGIC_B55B || magic == MAGIC_C55C) {
            int n = raw[3] & 0xFF;
            int total = n + 7;
            if (raw.length < total) {
                return DecodedFrame.invalid(raw, "length");
            }
            if (readMagic(raw, n + 5) != TAIL_MAGIC) {
                return DecodedFrame.invalid(raw, "tail");
            }
            byte[] payload = Arrays.copyOfRange(raw, 4, n + 4);
            boolean crcOk = (crc8(raw, 0, n + 3) & 0xFF) == (raw[n + 4] & 0xFF);
            return new DecodedFrame(raw, magic, raw[2] & 0xFF, payload, -1, true, crcOk);
        }
        return DecodedFrame.invalid(raw, "magic");
    }

    /**
     * 5BB5 加密帧解码（R2：固定 20 字节，无 type/len/CRC）。
     * 仅校验 magic 与尾部 F5FA，密文有效性由 SessionCrypto.decodeInbound5bb5
     * 用 CMAC 判定，本方法不判 CRC。
     */
    public EncFrame decodeEncrypted5bb5(byte[] raw) {
        if (raw == null || raw.length != 20) {
            return null;
        }
        if (readMagic(raw, 0) != MAGIC_5BB5) {
            return null;
        }
        if (readMagic(raw, 18) != TAIL_MAGIC) {
            return null;
        }
        return new EncFrame(raw, java.util.Arrays.copyOfRange(raw, 2, 18));
    }

    /** 5BB5 加密帧解码结果。 */
    public static final class EncFrame {
        public final byte[] raw;
        public final byte[] cipher;  // 密文 16B（[2..18]）

        EncFrame(byte[] raw, byte[] cipher) {
            this.raw = raw;
            this.cipher = cipher;
        }
    }

    /** 从整帧解析发送 seqNo：[4..5] 大端。 */
    public int parseSendSeqNo(byte[] frame) {
        return parseSeqNo(frame, 4);
    }

    /** 从 dataInfo（整帧去掉前两字节）解析响应 seqNo：[2..3] 大端。 */
    public int parseResponseSeqNo(byte[] dataInfo) {
        if (dataInfo == null || dataInfo.length < 4) return -1;
        return ((dataInfo[2] & 0xFF) << 8) | (dataInfo[3] & 0xFF);
    }

    /** 去掉帧首 magic 两字节，得到 dataInfo（typeCode 起始）。 */
    public byte[] toDataInfo(byte[] frame) {
        if (frame == null || frame.length < 2) return frame;
        return Arrays.copyOfRange(frame, 2, frame.length);
    }

    public static boolean isKnownMagic(int magic) {
        return magic == MAGIC_A55A || magic == MAGIC_5AA5 || magic == MAGIC_B55B || magic == MAGIC_C55C || magic == MAGIC_5BB5;
    }

    /** 0x2A 挑战 / 0x2B 认证结果：收到后应重新评估会话，必要时允许下一次重认证。 */
    public static boolean isReauthType(int typeCode) {
        return typeCode == TYPE_VEHICLE_RND || typeCode == TYPE_AUTH_FAIL;
    }

    /** 控车回执回显 cmd（明文 payload[1]）；不是控车回执返回 -1，绝不猜测。 */
    public static int parseEchoCmd(DecodedFrame frame) {
        if (frame == null || frame.payload == null || frame.payload.length < 2) {
            return -1;
        }
        if (frame.typeCode != TYPE_CTRL_RESP) {
            return -1;
        }
        if ((frame.payload[0] & 0xFF) != MARK_CTRL) {
            return -1;
        }
        return frame.payload[1] & 0xFF;
    }

    /** 控车回执回显 cmd（5BB5 解密后 data12[1]）；不是控车回执返回 -1。 */
    public static int parseEchoCmd(byte[] data12) {
        if (data12 == null || data12.length < 2) {
            return -1;
        }
        if ((data12[0] & 0xFF) != MARK_CTRL) {
            return -1;
        }
        return data12[1] & 0xFF;
    }

    /**
     * 认证结果帧粗判：兼容两种布局——[D8, code, ...] 或 [code, ...]。
     * 认证等待期只接受像认证结果的帧，避免把周期状态帧误当 0x01 成功。
     */
    public static boolean looksLikeAuthResult(DecodedFrame frame) {
        if (frame == null || frame.payload == null || frame.payload.length == 0) {
            return false;
        }
        int c0 = frame.payload[0] & 0xFF;
        if (frame.typeCode == TYPE_AUTH_FAIL) {
            // 0x2B 是认证结果容器，允许 [D8, code] 或 [code]
            return c0 == MARK_AUTH || isAuthResultCode(c0);
        }
        // 其它类型必须是 D8 回显布局，避免状态帧里的 0x01 被误判。
        return c0 == MARK_AUTH;
    }

    /**
     * 5BB5 解密后 data12 的认证结果粗判：密文帧没有 typeCode 可依赖，
     * 只认 D8 回显布局，避免把其它密文帧里的 0x01 误判成认证成功。
     */
    public static boolean looksLikeAuthResult(byte[] data) {
        return data != null && data.length > 0 && (data[0] & 0xFF) == MARK_AUTH;
    }

    private static boolean isAuthResultCode(int code) {
        return code == 0x01 || code == 0x60 || code == 0x61;
    }

    /**
     * 认证结果码：兼容 [D8 回显, code, ...] 与 [code, ...] 两种布局。
     * 0x2B（NewBtKeyAuth）是认证结果的容器类型，里面 0x01 才是成功。
     */
    public static int parseAuthCode(DecodedFrame frame) {
        return frame == null ? -1 : parseAuthCode(frame.payload);
    }

    public static int parseAuthCode(byte[] data) {
        if (data == null || data.length == 0) {
            return -1;
        }
        int c0 = data[0] & 0xFF;
        if (c0 == MARK_AUTH) {
            return data.length > 1 ? (data[1] & 0xFF) : -1;
        }
        return c0;
    }

    public static byte crc8(byte[] data, int start, int endInclusive) {
        byte crc = (byte) CRC8_INIT;
        for (int i = start; i <= endInclusive && i < data.length; i++) {
            crc = CRC8_TABLE[(crc ^ data[i]) & 0xFF];
        }
        return crc;
    }

    public static byte[] buildCrc8Table() {
        byte[] table = new byte[256];
        for (int i = 0; i < 256; i++) {
            int crc = i;
            for (int bit = 0; bit < 8; bit++) {
                if ((crc & 0x80) != 0) {
                    crc = ((crc << 1) ^ CRC8_POLY) & 0xFF;
                } else {
                    crc = (crc << 1) & 0xFF;
                }
            }
            table[i] = (byte) crc;
        }
        return table;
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

    private static void putSeqNo(byte[] buf, int off, int seqNo) {
        buf[off] = (byte) ((seqNo >>> 8) & 0xFF);
        buf[off + 1] = (byte) (seqNo & 0xFF);
    }

    private static int parseSeqNo(byte[] buf, int off) {
        if (buf == null || off + 1 >= buf.length) return -1;
        return ((buf[off] & 0xFF) << 8) | (buf[off + 1] & 0xFF);
    }

    /** 解码结果。 */
    public static final class DecodedFrame {
        public final byte[] raw;
        public final int magic;
        public final int typeCode;
        public final byte[] payload;
        public final int seqNo;      // 定长帧有效；变长帧为 -1
        public final boolean variable;
        public final boolean crcOk;

        DecodedFrame(byte[] raw, int magic, int typeCode, byte[] payload, int seqNo, boolean variable, boolean crcOk) {
            this.raw = raw;
            this.magic = magic;
            this.typeCode = typeCode;
            this.payload = payload;
            this.seqNo = seqNo;
            this.variable = variable;
            this.crcOk = crcOk;
        }

        static DecodedFrame invalid(byte[] raw) {
            return invalid(raw, "unknown");
        }

        static DecodedFrame invalid(byte[] raw, String reason) {
            return new DecodedFrame(raw, -1, -1, new byte[0], -1, false, false);
        }
    }
}
