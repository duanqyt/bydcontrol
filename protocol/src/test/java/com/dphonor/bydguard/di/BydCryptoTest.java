package com.dphonor.bydguard.di;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Di 通道密码学原语测试（向量均为离线计算，无真实凭证）。
 * sha1Mixed 断言逐字符核对 §4.2 语义：奇数下标大写、偶数下标 '0' 删除。
 */
public class BydCryptoTest {

    // ---- md5Hex ----

    @Test
    public void md5_emptyVector() {
        assertEquals("d41d8cd98f00b204e9800998ecf8427e", BydCrypto.md5Hex(""));
    }

    @Test
    public void md5_abcVector() {
        assertEquals("900150983cd24fb0d6963f7d28e17f72", BydCrypto.md5Hex("abc"));
    }

    // ---- pwdKey = MD5(MD5(password)) ----

    @Test
    public void pwdKey_doubleMd5() {
        // md5("test1234") = 16d7a4fca7442dda3ad93c9a726597e4
        // pwdKey = md5(该串) = b670eab762c7013782d240ea562305e8
        assertEquals("b670eab762c7013782d240ea562305e8", BydCrypto.pwdKey("test1234"));
    }

    @Test
    public void pwdKey_is32LowercaseHex() {
        String k = BydCrypto.pwdKey("fake-password-do-not-use");
        assertEquals(32, k.length());
        assertEquals(k, k.toLowerCase());
    }

    // ---- sha1Mixed：逐字符语义 ----

    @Test
    public void sha1Mixed_abc_perIndex() {
        // sha1("abc") = a9993e364706816aba3e25717850c26c9cd0d89d
        String h = "a9993e364706816aba3e25717850c26c9cd0d89d";
        // 偶数下标 '0' 删除：i=10（'0'）；奇数下标大写：i=27 '0'→'0'、i=35 '0'→'0'（'0' 大写不变）
        String expected = "a9993E36476816AbA3E25717850c26C9Cd0d89D";
        assertEquals(expected, BydCrypto.sha1MixedFromHex(h));
        assertEquals(expected, BydCrypto.sha1Mixed("abc"));
        assertEquals(39, expected.length()); // sha1("abc") 无偶数位 '0'，仅奇数位大写不删字符
    }

    @Test
    public void sha1Mixed_emptyInput_deletesEvenZeros() {
        // sha1("") = da39a3ee5e6b4b0d3255bfef95601890afd80709
        // 偶数下标 '0' 删除：i=14、i=36、i=38 → 删 3 个 → 输出 37 字符
        // 奇数下标 '0'（i=27、i=31）转大写仍是 '0'，不删除
        String h = "da39a3ee5e6b4b0d3255bfef95601890afd80709";
        String expected = "dA39a3eE5E6B4BD3255bFeF95601890aFd879";
        assertEquals(expected, BydCrypto.sha1MixedFromHex(h));
        assertEquals(37, expected.length());
        // 奇数位 '0' 未被删除（i=31 是 '0'，仍在输出里）
        assertTrue(expected.contains("90"));
    }

    @Test
    public void sha1Mixed_syntheticHex_coversAllFourCases() {
        // 人工构造 hex（合法 40 位，覆盖四种逐字符行为）：
        // 偶数位 '0' 删除：i=0、i=20、i=32 → 删 3 个 → 输出 37 字符
        // 偶数位非 '0' 保持小写原样：i=22 'b'、i=24 'c'、i=26 'd'、i=28 'e'、i=30 'f' 等
        // 奇数位一律大写：'a'→'A' 等；奇数位 '0'（i=13）大写后仍是 '0'，不删除
        String h = "0a1b2c3d4e5f6071829304b5c6d7e8f901234567";
        String expected = "A1B2C3D4E5F607182934b5c6d7e8f91234567";
        assertEquals(expected, BydCrypto.sha1MixedFromHex(h));
        assertEquals(37, expected.length());
        // 奇数位 '0' 保留（i=13 → 输出仍含 '071'）
        assertTrue(expected.contains("071"));
    }

    @Test
    public void sha1Mixed_rejectsNon40Length() {
        assertThrows(IllegalArgumentException.class, () -> BydCrypto.sha1MixedFromHex(""));
        assertThrows(IllegalArgumentException.class, () -> BydCrypto.sha1MixedFromHex("abc"));
        assertThrows(IllegalArgumentException.class,
                () -> BydCrypto.sha1MixedFromHex("a9993e364706816aba3e25717850c26c9cd0d89"));
        assertThrows(IllegalArgumentException.class, () -> BydCrypto.sha1MixedFromHex(null));
    }

    // ---- AES-CBC-PKCS5（key=16B，IV=0^16） ----

    @Test
    public void aesCbc_knownVector() {
        // pwdKey("test1234") = b670eab762c7013782d240ea562305e8, IV=0
        // 明文 {"vin":"LC0CESAMPLE"}（20 字节，pad=12）
        // 密文（hex）：fddec05c38af347f5495341637f6af2655ae5fdc52ca1641d902fc3a44ef490b
        String ct = BydCrypto.aesCbcPkcs5EncryptHex(
                "b670eab762c7013782d240ea562305e8", "{\"vin\":\"LC0CESAMPLE\"}");
        assertEquals("fddec05c38af347f5495341637f6af2655ae5fdc52ca1641d902fc3a44ef490b", ct);
        // 解密回原明文
        String pt = BydCrypto.aesCbcPkcs5DecryptHex(
                "b670eab762c7013782d240ea562305e8", ct);
        assertEquals("{\"vin\":\"LC0CESAMPLE\"}", pt);
    }

    @Test
    public void aesCbc_roundTrip_variousLengths() {
        String key = BydCrypto.pwdKey("fake-password-do-not-use");
        String[] samples = {
                "",
                "a",
                "1234567890123456", // 恰好一个块（PKCS5 仍会加一整块 pad）
                "{\"identifier\":\"13800000000\",\"identifierType\":2}",
        };
        for (String s : samples) {
            String ct = BydCrypto.aesCbcPkcs5EncryptHex(key, s);
            assertEquals(0, ct.length() % 32);
            assertEquals(s, BydCrypto.aesCbcPkcs5DecryptHex(key, ct));
        }
    }

    @Test
    public void aesCbc_rejectsWrongKeyLength() {
        assertThrows(IllegalArgumentException.class,
                () -> BydCrypto.aesCbcPkcs5EncryptHex("00112233", "x"));
    }

    // ---- checkcode（§4.3：SHA-256(紧凑 JSON)） ----

    @Test
    public void checkcode_sha256OfCompactJson() {
        // sha256("{\"a\":\"1\"}") =
        // 9afeb0f2b203f254312ec8ded441d0318b7c34c57f8695ede42d2215a30c0960
        assertEquals("9afeb0f2b203f254312ec8ded441d0318b7c34c57f8695ede42d2215a30c0960",
                BydCrypto.checkcode("{\"a\":\"1\"}"));
    }

    // ---- hex 工具 ----

    @Test
    public void hexRoundTrip() {
        byte[] src = {0, 1, (byte) 0xFE, (byte) 0xFF, 127, -128};
        assertEquals(Arrays.toString(src),
                Arrays.toString(BydCrypto.hexToBytes(BydCrypto.bytesToHex(src))));
        assertTrue(new String(BydCrypto.hexToBytes(BydCrypto.bytesToHex(
                "test".getBytes(StandardCharsets.UTF_8))), StandardCharsets.UTF_8)
                .equals("test"));
    }
}
