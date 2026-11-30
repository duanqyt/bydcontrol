package com.dphonor.bydguard.ble;

import java.security.MessageDigest;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;

/**
 * WatchBleCrypto：qinl 开源 App 纯 Java「软件手表算法」的直译移植。
 *
 * 来源：com/qinl/car/pub/bluetooth/WatchBleCrypto.java（Kotlin 反编译）。
 * 这是 qinl 在真车上验证过的新钥匙 DK 认证帧/控车帧生成路径，
 * 与官方 libJniBtLib（native_analysis.md）的 KDF/帧布局有实质差异：
 *   - KDF = SHA256( hexToBytes(dk) ‖ carRandom8 ‖ appRandom8 )
 *   - k[0:16]=sessionKey, k[16:32]=cmacKey
 *   - IV = carRandom8 ‖ appRandom8（车在前）
 *   - 认证帧/控制帧：5B B5 + AES-ECB( (data12 ‖ CMAC4) XOR IV ) + F5 FA，无 CRC8 字段
 */
public final class WatchBleCrypto {
    public static final WatchBleCrypto INSTANCE = new WatchBleCrypto();

    private WatchBleCrypto() {
    }

    /** 派生结果：前 16 字节为 AES session key，后 16 字节为 CMAC key。 */
    public static final class DerivedKeys {
        public final byte[] sessionKey;
        public final byte[] cmacKey;

        DerivedKeys(byte[] sessionKey, byte[] cmacKey) {
            this.sessionKey = sessionKey;
            this.cmacKey = cmacKey;
        }
    }

    /** 5BB5 入站帧解密结果（R2 接收路径）。 */
    public static final class DecodedEncFrame {
        public final byte[] data12;
        public final byte[] mac4;
        public final int code;       // DATA12[0]：结果码（认证 0x01/0x60/0x61，控制见响应约定）
        public final boolean cmacOk;

        DecodedEncFrame(byte[] data12, byte[] mac4, int code, boolean cmacOk) {
            this.data12 = data12;
            this.mac4 = mac4;
            this.code = code;
            this.cmacOk = cmacOk;
        }
    }

    public byte[] hexToBytes(String s) {
        if (s == null) {
            return new byte[0];
        }
        String obj = s.trim();
        int length = obj.length() / 2;
        byte[] bArr = new byte[length];
        for (int i = 0; i < length; i++) {
            int i2 = i * 2;
            bArr[i] = (byte) ((Character.digit(obj.charAt(i2), 16) << 4) + Character.digit(obj.charAt(i2 + 1), 16));
        }
        return bArr;
    }

    public String bytesToHex(byte[] b) {
        if (b == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) {
            sb.append(String.format("%02x", x & 0xFF));
        }
        return sb.toString();
    }

    /** CRC-8，poly=0x07，init=0，MSB-first，无反射无 xorout。 */
    public int crc8(byte[] data, int off, int len) {
        int i = len + off;
        int i2 = 0;
        while (off < i) {
            i2 ^= data[off] & 0xFF;
            for (int i3 = 0; i3 < 8; i3++) {
                int i4 = i2 & 128;
                int i5 = i2 << 1;
                if (i4 != 0) {
                    i5 ^= 7;
                }
                i2 = i5 & 255;
            }
            off++;
        }
        return i2 & 255;
    }

    /**
     * KDF：SHA256( hexToBytes(dkHex) ‖ carRandom8 ‖ appRandom8 )，
     * 切分 k[0:16]=sessionKey、k[16:32]=cmacKey。
     */
    public DerivedKeys deriveKeys(String dkHex, byte[] carRandom8, byte[] appRandom8) {
        try {
            MessageDigest messageDigest = MessageDigest.getInstance("SHA-256");
            messageDigest.update(hexToBytes(dkHex));
            messageDigest.update(carRandom8);
            messageDigest.update(appRandom8);
            byte[] digest = messageDigest.digest();
            return new DerivedKeys(
                    Arrays.copyOfRange(digest, 0, 16),
                    Arrays.copyOfRange(digest, 16, 32));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    private byte[] aesEcbEncryptBlock(byte[] key, byte[] block) {
        try {
            Cipher cipher = Cipher.getInstance("AES/ECB/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"));
            return cipher.doFinal(block);
        } catch (Exception e) {
            throw new IllegalStateException("AES/ECB 不可用", e);
        }
    }

    /** AES-128-ECB 单块解密（5BB5 入站帧还原用，R2 修复）。 */
    public byte[] aesEcbDecryptBlock(byte[] key, byte[] block) {
        try {
            Cipher cipher = Cipher.getInstance("AES/ECB/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"));
            return cipher.doFinal(block);
        } catch (Exception e) {
            throw new IllegalStateException("AES/ECB 解密不可用", e);
        }
    }

    private byte[] xor16(byte[] a, byte[] b) {
        byte[] bArr = new byte[16];
        for (int i = 0; i < 16; i++) {
            bArr[i] = (byte) (a[i] ^ b[i]);
        }
        return bArr;
    }

    private byte[] shiftLeftOne(byte[] src) {
        byte[] bArr = new byte[16];
        int i = 0;
        for (int i2 = 15; i2 >= 0; i2--) {
            int i3 = src[i2] & 0xFF;
            bArr[i2] = (byte) (i | (i3 << 1));
            i = (i3 >>> 7) & 1;
        }
        return bArr;
    }

    /** 单块 AES-CMAC（NIST SP 800-38B），取 tag 前 4 字节。 */
    public byte[] aesCmac4(byte[] ck, byte[] msg) {
        byte[] xor16;
        if (ck.length != 16) {
            throw new IllegalArgumentException("CK 必须 16 字节");
        }
        if (msg.length > 16) {
            throw new IllegalArgumentException("本实现只处理单块（msg≤16B），实际=" + msg.length);
        }
        byte[] doFinal = aesEcbEncryptBlock(ck, new byte[16]);
        byte[] shiftLeftOne = shiftLeftOne(doFinal);
        if ((doFinal[0] & 0x80) != 0) {
            shiftLeftOne[15] = (byte) (shiftLeftOne[15] ^ 0x87);
        }
        byte[] shiftLeftOne2 = shiftLeftOne(shiftLeftOne);
        if ((shiftLeftOne[0] & 0x80) != 0) {
            shiftLeftOne2[15] = (byte) (shiftLeftOne2[15] ^ 0x87);
        }
        if (msg.length == 16) {
            xor16 = xor16(msg, shiftLeftOne);
        } else {
            byte[] bArr = new byte[16];
            System.arraycopy(msg, 0, bArr, 0, msg.length);
            bArr[msg.length] = (byte) 0x80;
            xor16 = xor16(bArr, shiftLeftOne2);
        }
        return Arrays.copyOfRange(aesEcbEncryptBlock(ck, xor16), 0, 4);
    }

    private byte[] build5bb5(String dkHex, byte[] carRandom8, byte[] appRandom8, byte[] data12) {
        if (carRandom8.length != 8 || appRandom8.length != 8) {
            throw new IllegalArgumentException("随机数必须各 8 字节");
        }
        if (data12.length != 12) {
            throw new IllegalArgumentException("DATA 必须 12 字节");
        }
        DerivedKeys deriveKeys = deriveKeys(dkHex, carRandom8, appRandom8);
        byte[] bArr = new byte[16];
        System.arraycopy(data12, 0, bArr, 0, 12);
        System.arraycopy(aesCmac4(deriveKeys.cmacKey, data12), 0, bArr, 12, 4);
        byte[] bArr2 = new byte[16];
        System.arraycopy(carRandom8, 0, bArr2, 0, 8);
        System.arraycopy(appRandom8, 0, bArr2, 8, 8);
        byte[] aesEcbEncryptBlock = aesEcbEncryptBlock(deriveKeys.sessionKey, xor16(bArr, bArr2));
        byte[] bArr3 = new byte[20];
        bArr3[0] = 0x5B;
        bArr3[1] = (byte) 0xB5;
        System.arraycopy(aesEcbEncryptBlock, 0, bArr3, 2, 16);
        bArr3[18] = (byte) 0xF5;
        bArr3[19] = (byte) 0xFA;
        return bArr3;
    }

    /** 认证帧：data12 = [0xD8, 0xFF×11]，CMAC 取前 4 字节拼尾，再单块加密。 */
    public byte[] buildAuthFrame(String dkHex, byte[] carRandom8, byte[] appRandom8) {
        byte[] bArr = new byte[12];
        bArr[0] = (byte) 0xD8;
        for (int i = 1; i < 12; i++) {
            bArr[i] = (byte) 0xFF;
        }
        return build5bb5(dkHex, carRandom8, appRandom8, bArr);
    }

    /** 控制帧：data12 = [0xE5, cmd, counterHi, counterLo, 0xFF×8]。 */
    public byte[] buildCtrlFrame(String dkHex, byte[] carRandom8, byte[] appRandom8, int cmd, int counter) {
        byte[] bArr = new byte[12];
        bArr[0] = (byte) 0xE5;
        bArr[1] = (byte) (cmd & 0xFF);
        bArr[2] = (byte) ((counter >>> 8) & 0xFF);
        bArr[3] = (byte) (counter & 0xFF);
        for (int i = 4; i < 12; i++) {
            bArr[i] = (byte) 0xFF;
        }
        return build5bb5(dkHex, carRandom8, appRandom8, bArr);
    }

    /**
     * 状态订阅指令帧（qinl 自创能力，规格书 §4.4）。
     * data12 = [0x2A, on(1/0), intervalHi, intervalLo, typeHi, typeLo, 0xFF×6]。
     * 布局「0x2A? 类型 + on/off + interval + type」来自规格书 §4.4，
     * 字段偏移待 HCI 抓包确认；interval 为推送间隔（ms），type 为目标状态帧类型（0x28/0x32/0x36）。
     */
    public byte[] buildSubscribeFrame(String dkHex, byte[] carRandom8, byte[] appRandom8,
                                      boolean on, int intervalMs, int frameType) {
        byte[] bArr = new byte[12];
        bArr[0] = (byte) 0x2A;
        bArr[1] = (byte) (on ? 1 : 0);
        bArr[2] = (byte) ((intervalMs >>> 8) & 0xFF);
        bArr[3] = (byte) (intervalMs & 0xFF);
        bArr[4] = (byte) ((frameType >>> 8) & 0xFF);
        bArr[5] = (byte) (frameType & 0xFF);
        for (int i = 6; i < 12; i++) {
            bArr[i] = (byte) 0xFF;
        }
        return build5bb5(dkHex, carRandom8, appRandom8, bArr);
    }

    /** 内置固定向量自检：通过返回 null，失败返回错误描述。 */
    public String selfTest() {
        try {
            byte[] bArr = new byte[8];
            for (int i = 0; i < 8; i++) {
                bArr[i] = (byte) i;
            }
            byte[] bArr2 = new byte[8];
            for (int i2 = 0; i2 < 8; i2++) {
                bArr2[i2] = (byte) (i2 + 16);
            }
            byte[] buildAuthFrame = buildAuthFrame("0123456789ABCDEF0123456789ABCDEF", bArr, bArr2);
            if (buildAuthFrame.length == 20 && buildAuthFrame[0] == 0x5B && buildAuthFrame[1] == (byte) 0xB5
                    && buildAuthFrame[18] == (byte) 0xF5 && buildAuthFrame[19] == (byte) 0xFA) {
                if (buildCtrlFrame("0123456789ABCDEF0123456789ABCDEF", bArr, bArr2, 5, 1).length != 20) {
                    return "车控帧长度异常";
                }
                if (Arrays.equals(buildAuthFrame, buildAuthFrame("0123456789ABCDEF0123456789ABCDEF", bArr, bArr2))) {
                    return null;
                }
                return "认证帧不确定";
            }
            return "认证帧格式异常";
        } catch (Throwable th) {
            return "自检异常: " + th.getClass().getSimpleName() + ": " + th.getMessage();
        }
    }
}
