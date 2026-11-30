package com.dphonor.bydguard.di;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.dphonor.roadbook.core.domain.ActionId;

import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * Di 云通道客户端测试。HTTP 全部用覆写 post 注入 canned JSON（假账号/假 VIN：
 * 13800000000 / fake-password-do-not-use / LC0CESAMPLE），无真实网络请求。
 */
public class BydCloudClientTest {

    private static final String FAKE_ACCOUNT = "13800000000";
    private static final String FAKE_PASSWORD = "fake-password-do-not-use";
    private static final String FAKE_VIN = "LC0CESAMPLE";
    private static final String FAKE_CONTENT_KEY = "a1b2c3d4e5f607182934b5c6d7e8f912";
    private static final String FAKE_SIGN_KEY = "51b6e6a86c8ba3f0e2d43a1f5c8e97b2a6d0f45c";

    /** 测试客户端：记录最近一次请求，按队列回放 canned 响应。 */
    static class TestClient extends BydCloudClient {
        String lastPath;
        String lastBody;
        final ArrayDeque<String> canned = new ArrayDeque<String>();
        RuntimeException throwOnPost;

        TestClient(int pollIntervalMs, int pollAttempts) {
            super(25000, pollIntervalMs, pollAttempts);
        }

        @Override
        public String post(String path, String bodyJson) {
            this.lastPath = path;
            this.lastBody = bodyJson;
            if (throwOnPost != null) {
                throw throwOnPost;
            }
            String resp = canned.poll();
            if (resp == null) {
                throw new BydCloudError("测试无 canned 响应: " + path);
            }
            return resp;
        }
    }

    private static BydCloudClient.Session fakeSession() {
        BydCloudClient.Session s = new BydCloudClient.Session();
        s.identifier = FAKE_ACCOUNT;
        s.identifierType = 2;
        s.objective = "";
        s.vehicleBrand = "1";
        s.appChannel = "99";
        s.signKey = FAKE_SIGN_KEY;
        s.contentKey = FAKE_CONTENT_KEY;
        return s;
    }

    // ---- 12 指令映射（与 CloudControlChannel.commandTypeOf 一致） ----

    @Test
    public void commandTypeOf_matchesCloudControlChannel() {
        assertEquals("OPENDOOR", BydCloudClient.commandTypeOf(ActionId.UNLOCK));
        assertEquals("LOCKDOOR", BydCloudClient.commandTypeOf(ActionId.LOCK));
        assertEquals("OPENAIR", BydCloudClient.commandTypeOf(ActionId.AC_ON));
        assertEquals("CLOSEAIR", BydCloudClient.commandTypeOf(ActionId.AC_OFF));
        assertEquals("OPENTRUNK", BydCloudClient.commandTypeOf(ActionId.TRUNK_OPEN));
        assertEquals("CLOSETRUNK", BydCloudClient.commandTypeOf(ActionId.TRUNK_CLOSE));
        assertEquals("FLASHLIGHTNOWHISTLE", BydCloudClient.commandTypeOf(ActionId.FLASH));
        assertEquals("FINDCAR", BydCloudClient.commandTypeOf(ActionId.FIND));
        assertEquals("CLOSEWINDOW", BydCloudClient.commandTypeOf(ActionId.WINDOWS_CLOSE));
        assertEquals("DOWNWINDOW", BydCloudClient.commandTypeOf(ActionId.WINDOWS_VENT));
        assertEquals("RUNENGINENODRIVE", BydCloudClient.commandTypeOf(ActionId.ENGINE_START));
        assertEquals("VPDREMOTEPOWER", BydCloudClient.commandTypeOf(ActionId.ENGINE_STOP));
        // 越界动作不映射（不编造指令名）
        assertNull(BydCloudClient.commandTypeOf(ActionId.SUNROOF_CLOSE));
        assertNull(BydCloudClient.commandTypeOf(ActionId.SEAT_CLIMATE));
        assertNull(BydCloudClient.commandTypeOf(null));
    }

    // ---- 登录 ----

    @Test
    public void login_buildsEncryptedEnvelope_andParsesSession() throws Exception {
        TestClient c = new TestClient(1, 1);
        String pwdKey = BydCrypto.pwdKey(FAKE_PASSWORD);
        String md5Pwd = BydCrypto.md5Hex(FAKE_PASSWORD);
        // canned 登录响应：encryData = AES(pwdKey, contentKey) hex（§4.3 contentKey 会话下发）
        String respEncryData = BydCrypto.aesCbcPkcs5EncryptHex(pwdKey, FAKE_CONTENT_KEY);
        JSONObject resp = new JSONObject();
        resp.put("identifier", FAKE_ACCOUNT);
        resp.put("identifierType", 2);
        resp.put("objective", "");
        resp.put("appChannel", "99");
        resp.put("vehicleBrand", "1");
        resp.put("reqTimestamp", "1700000000000");
        resp.put("serviceTime", "1700000000000");
        resp.put("encryData", respEncryData);
        resp.put("signKey", FAKE_SIGN_KEY);
        c.canned.add(resp.toString());

        BydCloudClient.Session s = c.login(FAKE_ACCOUNT, FAKE_PASSWORD);

        assertEquals("/app/auth/login", c.lastPath);
        assertEquals(FAKE_CONTENT_KEY, s.contentKey);
        assertEquals(FAKE_SIGN_KEY, s.signKey);
        assertEquals(FAKE_ACCOUNT, s.identifier);
        assertEquals(2, s.identifierType);
        assertEquals("1700000000000", s.serviceTime);

        // 请求体字段核对（§4.2/§4.3 字段名单）
        JSONObject body = new JSONObject(c.lastBody);
        assertEquals("99", body.optString("appChannel"));
        assertEquals(FAKE_ACCOUNT, body.optString("identifier"));
        assertEquals(2, body.optInt("identifierType", -1)); // 登录不带 VIN → 2
        assertEquals(BydCrypto.md5Hex(FAKE_ACCOUNT), body.optString("imeiMD5"));
        assertEquals("and", body.optString("ostype"));

        // encryData = AES-CBC(pwdKey, payload JSON)，解密后重推 sign 验证签名链
        String payloadJson = BydCrypto.aesCbcPkcs5DecryptHex(pwdKey, body.optString("encryData"));
        JSONObject payload = new JSONObject(payloadJson);
        TreeMap<String, Object> sorted = new TreeMap<String, Object>();
        org.json.JSONArray keys = payload.names();
        for (int i = 0; i < keys.length(); i++) {
            String k = keys.getString(i);
            sorted.put(k, payload.get(k));
        }
        StringBuilder signStr = new StringBuilder();
        for (Map.Entry<String, Object> e : sorted.entrySet()) {
            signStr.append(e.getKey()).append('=').append(e.getValue()).append('&');
        }
        signStr.append("password=").append(md5Pwd);
        assertEquals(BydCrypto.sha1Mixed(signStr.toString()), body.optString("sign"));

        // checkcode = SHA-256(紧凑 JSON)（§4.3）
        assertEquals(BydCrypto.checkcode(payloadJson), body.optString("checkcode"));
    }

    @Test
    public void login_networkFailure_throwsDiscernibleError() {
        TestClient c = new TestClient(1, 1);
        c.throwOnPost = new BydCloudClient.BydCloudError(
                "post /app/auth/login 失败: connect timed out",
                new RuntimeException("connect timed out"));
        BydCloudClient.BydCloudError e = assertThrows(BydCloudClient.BydCloudError.class,
                () -> c.login(FAKE_ACCOUNT, FAKE_PASSWORD));
        assertTrue(e.getMessage().contains("connect timed out"));
    }

    // ---- 信封：identifierType 1/2 与公共字段 ----

    @Test
    public void businessRequests_identifierTypeByVinPresence() throws Exception {
        TestClient c = new TestClient(1, 1);
        c.setSession(fakeSession());
        c.canned.add("{}");
        c.vehicles();
        JSONObject noVin = new JSONObject(c.lastBody);
        assertEquals("/app/auth/getAllListByUserId", c.lastPath);
        assertEquals(2, noVin.optInt("identifierType", -1));
        assertEquals("", noVin.optString("objective"));

        c.canned.add("{}");
        c.statusNow(FAKE_VIN);
        JSONObject withVin = new JSONObject(c.lastBody);
        assertEquals("/control/rc/getStatusNow", c.lastPath);
        assertEquals(1, withVin.optInt("identifierType", -1));
        assertEquals(FAKE_VIN, withVin.optString("objective"));
    }

    @Test
    public void businessRequests_signAndCheckcodeDerivation() throws Exception {
        TestClient c = new TestClient(1, 1);
        c.setSession(fakeSession());
        c.canned.add("{}");
        c.remoteControl(FAKE_VIN, "SERIAL1", "LOCKDOOR", "{}");

        JSONObject body = new JSONObject(c.lastBody);
        // 按 client 的插入序重建 payload，重算 checkcode
        Map<String, Object> payload = new LinkedHashMap<String, Object>();
        payload.put("appChannel", body.optString("appChannel"));
        payload.put("identifier", body.optString("identifier"));
        payload.put("identifierType", body.optInt("identifierType"));
        payload.put("objective", body.optString("objective"));
        payload.put("reqTimestamp", body.optString("reqTimestamp"));
        payload.put("vehicleBrand", body.optString("vehicleBrand"));
        payload.put("vin", body.optString("vin"));
        payload.put("requestSerial", body.optString("requestSerial"));
        payload.put("commandType", body.optString("commandType"));
        payload.put("controlParamsMap", body.optString("controlParamsMap"));
        String payloadJson = BydCloudClient.compactJson(payload);
        assertEquals(BydCrypto.checkcode(payloadJson), body.optString("checkcode"));

        // sign = sha1Mixed(字典序 k=v& + signKey=...)（§4.3）
        TreeMap<String, Object> sorted = new TreeMap<String, Object>(payload);
        StringBuilder signStr = new StringBuilder();
        for (Map.Entry<String, Object> e : sorted.entrySet()) {
            signStr.append(e.getKey()).append('=').append(e.getValue()).append('&');
        }
        signStr.append("signKey=").append(FAKE_SIGN_KEY);
        assertEquals(BydCrypto.sha1Mixed(signStr.toString()), body.optString("sign"));
    }

    @Test
    public void businessRequests_withoutSession_throws() {
        BydCloudClient c = new BydCloudClient();
        assertThrows(BydCloudClient.BydCloudError.class, () -> c.vehicles());
    }

    // ---- 轮询语义 ----

    @Test
    public void isControlSuccess_controlState2OrRes1() {
        assertTrue(BydCloudClient.isControlSuccess(json("{'controlState':2}")));
        assertTrue(BydCloudClient.isControlSuccess(json("{'res':1}")));
        assertTrue(BydCloudClient.isControlSuccess(json("{'controlState':2,'res':0}")));
        assertFalse(BydCloudClient.isControlSuccess(json("{'controlState':1}")));
        assertFalse(BydCloudClient.isControlSuccess(json("{'controlState':3}")));
        assertFalse(BydCloudClient.isControlSuccess(json("{'controlState':0,'res':0}")));
        assertFalse(BydCloudClient.isControlSuccess(json("{}")));
        assertFalse(BydCloudClient.isControlSuccess(null));
    }

    @Test
    public void pollControlResult_confirmsOnTerminalState() {
        TestClient c = new TestClient(10, 5); // 10ms 间隔，测试内快速轮询
        c.setSession(fakeSession());
        // 第 1 次查询：处理中；第 2 次：controlState==2 成功
        c.canned.add("{}".toString()); // remoteControl 受理响应
        c.canned.add(json("{'controlState':1}").toString());
        c.canned.add(json("{'controlState':2}").toString());

        c.remoteControl(FAKE_VIN, "SERIAL2", "LOCKDOOR", "{}");
        assertEquals(BydCloudClient.P_CONTROL, c.lastPath);

        BydCloudClient.ControlOutcome outcome =
                c.pollControlResult(FAKE_VIN, "SERIAL2", "LOCKDOOR");
        assertEquals(BydCloudClient.P_CONTROL_RESULT, c.lastPath);
        assertTrue(outcome.confirmed);
        assertEquals(2, outcome.attempts);
    }

    @Test
    public void pollControlResult_exhaustedKeepsUnconfirmed() {
        TestClient c = new TestClient(10, 3);
        c.setSession(fakeSession());
        c.canned.add(json("{'controlState':1}").toString());
        c.canned.add(json("{'controlState':1}").toString());
        c.canned.add(json("{'controlState':1}").toString());

        BydCloudClient.ControlOutcome outcome =
                c.pollControlResult(FAKE_VIN, "SERIAL3", "VPDREMOTEPOWER");
        // VPDREMOTEPOWER（真下电，实车未验证）：受理后轮询耗尽也保持「已发送/未确认」
        assertFalse(outcome.confirmed);
        assertEquals(3, outcome.attempts);
    }

    @Test
    public void pollControlResult_queryErrorsDoNotAbort() {
        TestClient c = new TestClient(10, 3);
        c.setSession(fakeSession());
        // 前两次返回非法 JSON（客户端抛 BydCloudError），第三次成功
        c.canned.add("not-json");
        c.canned.add("not-json");
        c.canned.add(json("{'res':1}").toString());

        BydCloudClient.ControlOutcome outcome =
                c.pollControlResult(FAKE_VIN, "SERIAL4", "FINDCAR");
        assertTrue(outcome.confirmed);
        assertEquals(3, outcome.attempts);
    }

    // ---- 实时车况端点 ----

    @Test
    public void vehicleRealTimeEndpoints_useDocumentedPaths() throws Exception {
        TestClient c = new TestClient(1, 1);
        c.setSession(fakeSession());
        c.canned.add("{}");
        c.vehicleRealTimeRequest(FAKE_VIN);
        assertEquals("/vehicleInfo/vehicle/vehicleRealTimeRequest", c.lastPath);
        JSONObject req = new JSONObject(c.lastBody);
        assertEquals(FAKE_VIN, req.optString("vin"));
        assertEquals(1, req.optInt("identifierType", -1));

        c.canned.add("{}");
        c.vehicleRealTimeResult(FAKE_VIN, "SERIAL5");
        assertEquals("/vehicleInfo/vehicle/vehicleRealTimeResult", c.lastPath);
        JSONObject res = new JSONObject(c.lastBody);
        assertEquals("SERIAL5", res.optString("requestSerial"));
    }

    // ---- 辅助 ----

    /** 单引号 JSON 简写 → JSONObject（测试可读性）。 */
    private static JSONObject json(String singleQuoted) {
        try {
            return new JSONObject(singleQuoted.replace('\'', '"'));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
