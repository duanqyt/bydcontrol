package com.dphonor.bydguard.di;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Di 云通道密码学原语（BYD-reverse-analysis.md §4.2/§4.3 语义，纯 JDK 实现）。
 *
 * 算法语义来源（不得改动）：
 *  - pwdKey    = MD5( MD5(password) ) 小写 hex（§4.2）
 *  - sha1Mixed = SHA-1 摘要 hex 后，奇数下标字符转大写，并删除偶数下标处的 '0'（§4.2）
 *  - AES-CBC-PKCS5Padding，key=16 字节 pwdKey/contentKey，IV=16 字节 0（§4.2）
 *  - checkcode = SHA-256(紧凑 JSON) hex（§4.3 信封字段表）
 */
public final class BydCrypto {

    private BydCrypto() {
    }

    /** MD5 小写 hex。 */
    public static String md5Hex(String input) {
        return digestHex("MD5", utf8(input));
    }

    /** SHA-1 小写 hex。 */
    public static String sha1Hex(String input) {
        return digestHex("SHA-1", utf8(input));
    }

    /** SHA-256 小写 hex（§4.3 checkcode 语义）。 */
    public static String sha256Hex(String input) {
        return digestHex("SHA-256", utf8(input));
    }

    /** pwdKey = MD5( MD5(password) ) 小写 hex（§4.2）。 */
    public static String pwdKey(String password) {
        return md5Hex(md5Hex(password));
    }

    /** checkcode = SHA-256(紧凑 JSON) hex（§4.3）。 */
    public static String checkcode(String compactJson) {
        return sha256Hex(compactJson);
    }

    /** sha1Mixed(input)：先算 SHA-1 hex，再做私有字符变换。 */
    public static String sha1Mixed(String input) {
        return sha1MixedFromHex(sha1Hex(input));
    }

    /**
     * 对 40 位 SHA-1 hex 做服务端私有编码（§4.2，逐字符语义）：
     * 奇数下标字符转大写；删除偶数下标处的 '0'；其余字符保持小写原样。
     * 输出长度 = 40 - (偶数下标中 '0' 的个数)。
     */
    public static String sha1MixedFromHex(String sha1Hex) {
        if (sha1Hex == null || sha1Hex.length() != 40) {
            throw new IllegalArgumentException("sha1Mixed 需要 40 位 hex，实际 "
                    + (sha1Hex == null ? "null" : String.valueOf(sha1Hex.length())));
        }
        StringBuilder out = new StringBuilder(40);
        for (int i = 0; i < 40; i++) {
            char c = sha1Hex.charAt(i);
            if (i % 2 == 0) {
                if (c == '0') {
                    continue; // 偶数下标处的 '0' 删除
                }
                out.append(c); // 偶数下标非 '0' 保持原样
            } else {
                out.append(Character.toUpperCase(c)); // 奇数下标转大写（含 '0'→'0'）
            }
        }
        return out.toString();
    }

    /** AES-CBC-PKCS5Padding 加密，key=16 字节，IV=16 字节 0（§4.2），返回 hex。 */
    public static String aesCbcPkcs5EncryptHex(String keyHex16Bytes, String plain) {
        byte[] key = hexToBytes(keyHex16Bytes);
        byte[] iv = new byte[16];
        byte[] ct = aesCbcPkcs5(key, iv, utf8(plain), Cipher.ENCRYPT_MODE);
        return bytesToHex(ct);
    }

    /** AES-CBC-PKCS5Padding 解密（key/IV 同上），入参 hex 密文，返回 UTF-8 明文。 */
    public static String aesCbcPkcs5DecryptHex(String keyHex16Bytes, String cipherHex) {
        byte[] key = hexToBytes(keyHex16Bytes);
        byte[] iv = new byte[16];
        byte[] pt = aesCbcPkcs5(key, iv, hexToBytes(cipherHex), Cipher.DECRYPT_MODE);
        return new String(pt, StandardCharsets.UTF_8);
    }

    /** AES-CBC-PKCS5Padding 原始字节接口（供测试向量与通用调用）。 */
    public static byte[] aesCbcPkcs5(byte[] key16, byte[] iv16, byte[] data, int opmode) {
        if (key16 == null || key16.length != 16) {
            throw new IllegalArgumentException("AES-128 key 必须 16 字节");
        }
        if (iv16 == null || iv16.length != 16) {
            throw new IllegalArgumentException("IV 必须 16 字节");
        }
        try {
            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            cipher.init(opmode, new SecretKeySpec(key16, "AES"), new IvParameterSpec(iv16));
            return cipher.doFinal(data);
        } catch (Exception e) {
            throw new IllegalStateException("AES-CBC-PKCS5 失败: " + e.getMessage(), e);
        }
    }

    private static String digestHex(String algo, byte[] data) {
        try {
            return bytesToHex(MessageDigest.getInstance(algo).digest(data));
        } catch (Exception e) {
            throw new IllegalStateException("摘要计算失败: " + algo, e);
        }
    }

    private static byte[] utf8(String s) {
        return (s == null ? "" : s).getBytes(StandardCharsets.UTF_8);
    }

    public static byte[] hexToBytes(String hex) {
        int n = hex.length();
        if (n % 2 != 0) {
            throw new IllegalArgumentException("hex 长度必须为偶数");
        }
        byte[] out = new byte[n / 2];
        for (int i = 0; i < n; i += 2) {
            out[i / 2] = (byte) Integer.parseInt(hex.substring(i, i + 2), 16);
        }
        return out;
    }

    public static String bytesToHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }
}
