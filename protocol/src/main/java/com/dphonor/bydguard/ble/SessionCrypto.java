package com.dphonor.bydguard.ble;

import java.util.Arrays;

/**
 * 会话密钥派生薄包装：直接代理 WatchBleCrypto（qinl 软件手表算法）。
 *
 * 算法来源：com/qinl/car/pub/bluetooth/WatchBleCrypto.java ——
 *   k = SHA256( hexToBytes(dk) ‖ carRandom8 ‖ appRandom8 )
 *   sessionKey = k[0:16], cmacKey = k[16:32]
 *   IV = carRandom8 ‖ appRandom8（车在前）
 *
 * 帧的加密/CMAC 不在本类兜底：WatchBleCrypto 已提供完整 buildAuthFrame/buildCtrlFrame，
 * 认证与控制帧应直接调用 WatchBleCrypto，而非在此重复实现。
 */
public class SessionCrypto {
    private byte[] sessionKey;
    private byte[] cmacKey;
    private byte[] iv;

    public SessionCrypto() {
    }

    /** 由 dk（hex 字符串）+ 双方随机数派生会话密钥，并按 carRandom8‖appRandom8 记录 IV。 */
    public static SessionCrypto fromDk(String dk, byte[] carRandom8, byte[] appRandom8) {
        SessionCrypto c = new SessionCrypto();
        c.derive(dk, carRandom8, appRandom8);
        return c;
    }

    /** 兼容旧调用（无随机数时不派生，保持未初始化状态）。 */
    public static SessionCrypto fromDk(String dk) {
        return new SessionCrypto();
    }

    /** 按 WatchBleCrypto.deriveKeys 派生。随机数各 8 字节，缺省时用零向量。 */
    public void derive(String dkHex, byte[] carRandom8, byte[] appRandom8) {
        byte[] car = norm8(carRandom8);
        byte[] app = norm8(appRandom8);
        if (dkHex == null) {
            dkHex = "";
        }
        WatchBleCrypto.DerivedKeys k = WatchBleCrypto.INSTANCE.deriveKeys(dkHex.trim(), car, app);
        sessionKey = k.sessionKey;
        cmacKey = k.cmacKey;
        iv = new byte[16];
        System.arraycopy(car, 0, iv, 0, 8);
        System.arraycopy(app, 0, iv, 8, 8);
    }

    /** 兼容旧名：等价 derive(dk, carRandom8, appRandom8)。 */
    public void deriveFromDk(String dk, byte[] carRandom8, byte[] appRandom8) {
        derive(dk, carRandom8, appRandom8);
    }

    /** 兼容旧签名 deriveFromDk(dk)：保留 no-op，调用方应改用带随机数的版本。 */
    public void deriveFromDk(String dk) {
        // no-op：没有随机数无法执行 WatchBleCrypto KDF。
    }

    /** 注入 IV（carRandom8 ‖ appRandom8，共 16 字节）。 */
    public void setIv(byte[] iv16) {
        this.iv = (iv16 == null || iv16.length != 16) ? new byte[16] : Arrays.copyOf(iv16, 16);
    }

    public boolean hasKeys() {
        return sessionKey != null && cmacKey != null;
    }

    public byte[] getSessionKey() {
        return sessionKey == null ? null : sessionKey.clone();
    }

    public byte[] getCmacKey() {
        return cmacKey == null ? null : cmacKey.clone();
    }

    public byte[] getIv() {
        return iv == null ? null : iv.clone();
    }

    /** 单块 AES-CMAC4 代理。 */
    public byte[] cmac(byte[] data) {
        if (cmacKey == null) {
            return new byte[16];
        }
        return WatchBleCrypto.INSTANCE.aesCmac4(cmacKey, data);
    }

    private static byte[] norm8(byte[] b) {
        if (b == null || b.length != 8) {
            return new byte[8];
        }
        return b;
    }

    /**
     * 解析 5BB5 入站帧（R2/R5：接上 SessionCrypto 的解密能力，此前从未被调用）。
     * 布局：5B B5 | 16B AES-ECB(Ks, P16 XOR IV) | F5 FA（固定 20B，无 CRC）。
     * 还原：P16 = AES-Dec(Ks, 密文) XOR IV；DATA12=P16[0..12]、CMAC4=P16[12..16]；
     * 用已派生的 cmacKey 重算 CMAC 比对前 4 字节；结果码 = DATA12[0]。
     * 未派生密钥、布局不符或 CMAC 不过时 cmacOk=false（不抛异常，交上层判负）。
     */
    public WatchBleCrypto.DecodedEncFrame decodeInbound5bb5(byte[] frame) {
        if (frame == null || frame.length != 20) {
            return null;
        }
        if ((frame[0] & 0xFF) != 0x5B || (frame[1] & 0xFF) != 0xB5) {
            return null;
        }
        if ((frame[18] & 0xFF) != 0xF5 || (frame[19] & 0xFF) != 0xFA) {
            return null;
        }
        if (!hasKeys() || iv == null) {
            return null;
        }
        byte[] cipher = java.util.Arrays.copyOfRange(frame, 2, 18);
        byte[] plain = WatchBleCrypto.INSTANCE.aesEcbDecryptBlock(sessionKey, cipher);
        byte[] p16 = new byte[16];
        for (int i = 0; i < 16; i++) {
            p16[i] = (byte) (plain[i] ^ iv[i]);
        }
        byte[] data12 = java.util.Arrays.copyOfRange(p16, 0, 12);
        byte[] mac4 = java.util.Arrays.copyOfRange(p16, 12, 16);
        byte[] calc = WatchBleCrypto.INSTANCE.aesCmac4(cmacKey, data12);
        boolean ok = java.util.Arrays.equals(mac4, calc);
        return new WatchBleCrypto.DecodedEncFrame(data12, mac4, data12[0] & 0xFF, ok);
    }
}
