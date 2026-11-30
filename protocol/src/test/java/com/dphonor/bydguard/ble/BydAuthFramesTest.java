package com.dphonor.bydguard.ble;

import org.junit.Assert;
import org.junit.Test;

/**
 * BydAuthFrames 单元测试：帧结构自检（魔数/尾部/CRC/长度），
 * 覆盖 05-测试用例与行车安全 A 组（A01-A04 思路）的协议向量验证。
 */
public class BydAuthFramesTest {

    private final BydAuthFrames frames = new BydAuthFrames();

    @Test
    public void wakeUpFrame_fixedLayout_selfCheck() {
        byte[] f = frames.buildWakeUpFrame(BydAuthFrames.TYPE_WAKE_UP_PLACEHOLDER);
        Assert.assertEquals(20, f.length);
        Assert.assertTrue(BydAuthFrames.selfCheck(f));
        // magic 5A A5、尾部 F5 FA
        Assert.assertEquals(0x5A, f[0] & 0xFF);
        Assert.assertEquals(0xA5, f[1] & 0xFF);
        Assert.assertEquals(0xF5, f[18] & 0xFF);
        Assert.assertEquals(0xFA, f[19] & 0xFF);
        // typeCode 写在 [2]
        Assert.assertEquals(BydAuthFrames.TYPE_WAKE_UP_PLACEHOLDER & 0xFF, f[2] & 0xFF);
    }

    @Test
    public void versionFrame_payloadFirstByte_version() {
        byte[] f = frames.buildVersionFrame(BydAuthFrames.TYPE_VERSION_PLACEHOLDER, 3);
        Assert.assertTrue(BydAuthFrames.selfCheck(f));
        byte[] p = BydAuthFrames.fixedPayload(f);
        Assert.assertEquals(3, p[0] & 0xFF);
        // 其余补 0
        for (int i = 1; i < p.length; i++) {
            Assert.assertEquals(0, p[i] & 0xFF);
        }
    }

    @Test
    public void kaFrame_variableLayout_selfCheck() {
        byte[] payload = new byte[]{0x01, 0x02, 0x03};
        byte[] f = frames.buildKaFrame(BydAuthFrames.TYPE_KA_PLACEHOLDER, payload);
        Assert.assertTrue(BydAuthFrames.selfCheck(f));
        // 变长帧：C5 5C + type + len + payload + crc8 + F5 FA
        Assert.assertEquals(0xC5, f[0] & 0xFF);
        Assert.assertEquals(0x5C, f[1] & 0xFF);
        Assert.assertEquals(BydAuthFrames.TYPE_KA_PLACEHOLDER & 0xFF, f[2] & 0xFF);
        Assert.assertEquals(3, f[3] & 0xFF);
        Assert.assertEquals(payload[0], f[4] & 0xFF);
        Assert.assertEquals(payload[2], f[6] & 0xFF);
        // CRC8 覆盖 0..n+3
        Assert.assertEquals(BydFrameCodec.crc8(f, 0, 6) & 0xFF, f[7] & 0xFF);
    }

    @Test
    public void userIdFrame_utf8_payload() {
        byte[] f = frames.buildUserIdFrame(BydAuthFrames.TYPE_USER_ID_PLACEHOLDER, "user123");
        Assert.assertTrue(BydAuthFrames.selfCheck(f));
        Assert.assertEquals("user123".length(), f[3] & 0xFF);
    }

    @Test
    public void pwdFrame_payload() {
        byte[] f = frames.buildPwdFrame(BydAuthFrames.TYPE_PWD_PLACEHOLDER, "deadbeef");
        Assert.assertTrue(BydAuthFrames.selfCheck(f));
        Assert.assertEquals(8, f[3] & 0xFF);
    }

    @Test
    public void csAuthFrame_challenge_passthrough() {
        byte[] challenge = new byte[]{0x10, 0x20, 0x30, 0x40};
        byte[] f = frames.buildCsAuthFrame(BydAuthFrames.TYPE_CS_AUTH_PLACEHOLDER, challenge);
        Assert.assertTrue(BydAuthFrames.selfCheck(f));
        Assert.assertEquals(4, f[3] & 0xFF);
        Assert.assertEquals(0x40, f[4 + 3] & 0xFF);
    }

    @Test
    public void rssiAreaFrame_fixedPoint_rssi() {
        byte[] f = frames.buildRssiAreaFrame(BydAuthFrames.TYPE_RSSI_AREA_PLACEHOLDER, 5, -72.5f);
        Assert.assertTrue(BydAuthFrames.selfCheck(f));
        Assert.assertEquals(3, f[3] & 0xFF);
        // areaCode 在 payload[0]，rssi×10 = -725 → 0xFE77（16 位有符号按无符号回读）
        byte[] p = new byte[]{f[4], f[5], f[6]};
        Assert.assertEquals(5, p[0] & 0xFF);
        int v = ((p[1] & 0xFF) << 8) | (p[2] & 0xFF);
        Assert.assertEquals(-725 & 0xFFFF, v);
    }

    @Test
    public void crc8_referenceVector() {
        // 02-蓝牙控车协议 §7：CRC8/0x07("123456789") = 0xF4
        byte[] data = "123456789".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Assert.assertEquals(0xF4, BydFrameCodec.crc8(data, 0, data.length - 1) & 0xFF);
    }

    @Test
    public void selfCheck_rejects_badFrames() {
        Assert.assertFalse(BydAuthFrames.selfCheck(null));
        Assert.assertFalse(BydAuthFrames.selfCheck(new byte[3]));
        // 篡改尾部
        byte[] f = frames.buildWakeUpFrame(1);
        f[19] = 0x00;
        Assert.assertFalse(BydAuthFrames.selfCheck(f));
        // 篡改 CRC
        byte[] g = frames.buildKaFrame(1, new byte[]{1, 2});
        g[g.length - 1] = 0x00;
        Assert.assertFalse(BydAuthFrames.selfCheck(g));
    }

    @Test
    public void oversizedPayload_rejected() {
        byte[] big = new byte[300];
        try {
            frames.buildKaFrame(1, big);
            Assert.fail("应拒绝超过 251 字节的 payload");
        } catch (IllegalArgumentException expected) {
            // 预期行为
        }
    }
}
