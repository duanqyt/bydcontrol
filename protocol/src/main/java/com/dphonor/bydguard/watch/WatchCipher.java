package com.dphonor.bydguard.watch;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Watch 通道 AES-256-CBC 零 IV / HMAC-SHA256 签名 / obfMd5 checkcode。
 * 移植自 qinl {@code com.qinl.car.pub.cloud.WatchCipher}。
 */
public final class WatchCipher {
    private static final byte[] ZERO16 = new byte[16];

    private WatchCipher() {
    }

    /** MD5 后按 [12..15][4..7][8..11][0..3] 重排，hex 输出（obfMd5）。 */
    public static String obfMd5(String s) {
        return obfMd5(s.getBytes(StandardCharsets.UTF_8));
    }

    public static String obfMd5(byte[] s) {
        try {
            byte[] digest = MessageDigest.getInstance("MD5").digest(s);
            byte[] out = new byte[16];
            System.arraycopy(digest, 12, out, 0, 4);
            System.arraycopy(digest, 4, out, 4, 4);
            System.arraycopy(digest, 8, out, 8, 4);
            System.arraycopy(digest, 0, out, 12, 4);
            return WatchPy.bytesToHex(out);
        } catch (Exception e) {
            return "";
        }
    }

    public static String hmacSha256Hex(String text, String key) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return WatchPy.bytesToHexUpper(mac.doFinal(text.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            return "";
        }
    }

    /** key=base64 解出 32B（不足补 0，超出截断）。 */
    private static byte[] key32(String keyB64) {
        byte[] b = WatchPy.b64d(keyB64);
        if (b.length < 32) {
            byte[] out = new byte[32];
            System.arraycopy(b, 0, out, 0, b.length);
            return out;
        }
        byte[] out = new byte[32];
        System.arraycopy(b, 0, out, 0, 32);
        return out;
    }

    public static String aes256CbcEncryptBase64Key(String plain, String keyB64) {
        try {
            Cipher c = Cipher.getInstance("AES/CBC/PKCS5Padding");
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key32(keyB64), "AES"), new IvParameterSpec(ZERO16));
            return WatchPy.bytesToHexUpper(c.doFinal(plain.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            return "";
        }
    }

    public static String aes256CbcDecryptBase64Key(String cipherHex, String keyB64) {
        try {
            Cipher c = Cipher.getInstance("AES/CBC/PKCS5Padding");
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key32(keyB64), "AES"), new IvParameterSpec(ZERO16));
            return new String(c.doFinal(WatchPy.hexToBytes(cipherHex)), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    /** 按 key 排序拼 k=v&，末尾 password={signKey}，HMAC-SHA256 大写 hex。 */
    public static String buildWatchSign(Map<String, String> params, String signKey) {
        List<String> keys = new ArrayList<String>(params.keySet());
        Collections.sort(keys);
        StringBuilder sb = new StringBuilder();
        for (String k : keys) {
            if (!"sign".equals(k)) {
                sb.append(k).append('=').append(params.get(k)).append('&');
            }
        }
        sb.append("password=").append(signKey);
        return hmacSha256Hex(sb.toString(), signKey);
    }

    /** 自检（返回空串表示通过，否则为差异描述）。 */
    public static String selftest() {
        StringBuilder sb = new StringBuilder();
        chk(sb, "obfMd5(abc)", obfMd5("abc"), "28e17f723cd24fb0d6963f7d90015098");
        chk(sb, "obfMd5(hello)", obfMd5("hello"), "1017c592bc4b2a76b9719d915d41402a");
        chk(sb, "hmacSha256Hex(hello,key)", hmacSha256Hex("hello", "key"),
                "9307B3B915EFB5171FF14D8CB55FBCC798C6C0EF1456D66DED1A6AA723A58B7B");
        byte[] b = new byte[32];
        for (int i = 0; i < 32; i++) {
            b[i] = (byte) i;
        }
        chk(sb, "aes256CbcEncryptBase64Key",
                aes256CbcEncryptBase64Key("HELLO-WORLD-1234", WatchPy.b64e(b)),
                "EE4CA93AFD4C8B1E460DFB559D69889A27053AAF1B5C487D3611E5FC45843380");
        Map<String, String> m = new java.util.LinkedHashMap<String, String>();
        m.put("watchImei", "AAA");
        m.put("reqTimestamp", "123");
        m.put("watchModel", "WATCH");
        chk(sb, "buildWatchSign", buildWatchSign(m, "AAA"),
                "AFAFD978485984C510133463F9C8B3470DB017A0FF273BCB22CCBC9B116DEC91");
        return sb.toString();
    }

    private static void chk(StringBuilder sb, String name, String got, String expected) {
        if (expected.equals(got)) {
            return;
        }
        sb.append(name).append(" 期望=").append(expected).append(" 实得=").append(got).append("；");
    }
}
