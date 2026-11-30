package com.dphonor.bydguard.di;

import com.dphonor.roadbook.core.domain.ActionId;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Di 官方账号云通道客户端（BYD-reverse-analysis.md §4，纯协议层）。
 *
 * 语义来源（全部照文档，不猜）：
 *  - 基址 https://dilinksuperappserver-cn.byd.auto（§4.1，可配置）。
 *  - 登录 /app/auth/login：encryData=AES-CBC(pwdKey, JSON(payload))，
 *    signStr=按 key 字典序拼 k=v& + "password="+MD5(password)，sign=sha1Mixed(signStr)（§4.2）。
 *  - 信封字段名严格取 §4.3 字段表；contentKey/signKey 由登录响应下发
 *    （contentKey 藏在响应 encryData 里，AES(pwdKey) 解出）。
 *  - 控制端点：§4.1 Di 基座列出 /control/rc/getStatusNow，与 watch 通道
 *    watch/control/rc/* 仅差 "watch/" 前缀，故控制下发/结果/唤醒取
 *    /control/rc/remoteControl、/control/rc/remoteControlResult、/control/rc/remoteAwakeRequest。
 *  - 轮询成功判定 controlState==2 或 res==1（qinl CloudControl.java:282-289 语义，
 *    CloudControlChannel.kt 同源）；节奏 10×1500ms（参数化）。
 *  - VPDREMOTEPOWER 是真下电端点但实车未验证：所有指令只返回「已受理/未确认」，
 *    绝不把受理当成功。
 *
 * checkcode：任务书与 §4.3 字段表存在表述冲突（任务书写 MD5，§4.3 写 SHA-256(紧凑 JSON)）；
 * 以逆向文档 §4.3 为权威 → SHA-256(紧凑 JSON)。紧凑 JSON 用固定插入序序列化，
 * 不依赖 org.json 的 HashMap 遍历序。
 */
public class BydCloudClient {

    public static final String BASE_DEFAULT = "https://dilinksuperappserver-cn.byd.auto";

    // ---- 端点（§4.1） ----
    public static final String P_LOGIN = "/app/auth/login";
    public static final String P_VEHICLES = "/app/auth/getAllListByUserId";
    public static final String P_STATUS_NOW = "/control/rc/getStatusNow";
    public static final String P_RT_REQ = "/vehicleInfo/vehicle/vehicleRealTimeRequest";
    public static final String P_RT_RES = "/vehicleInfo/vehicle/vehicleRealTimeResult";
    public static final String P_AWAKE = "/control/rc/remoteAwakeRequest";
    public static final String P_CONTROL = "/control/rc/remoteControl";
    public static final String P_CONTROL_RESULT = "/control/rc/remoteControlResult";

    /** identifierType：带 VIN 取 1，否则 2（§4.3）。 */
    public static final int IDENTIFIER_TYPE_VIN = 1;
    public static final int IDENTIFIER_TYPE_NO_VIN = 2;

    /** 云控指令执行结果（已受理/未确认三态语义，绝不把受理当成功）。 */
    public static class ControlOutcome {
        public final boolean confirmed;
        public final int attempts;
        public final JSONObject lastResponse;

        ControlOutcome(boolean confirmed, int attempts, JSONObject lastResponse) {
            this.confirmed = confirmed;
            this.attempts = attempts;
            this.lastResponse = lastResponse;
        }
    }

    /** 登录后的会话（§4.3 字段名单）。不落盘，由调用方决定存储。 */
    public static class Session {
        public String identifier;
        public int identifierType = IDENTIFIER_TYPE_NO_VIN;
        public String objective;
        public String vehicleBrand = "1";
        public String appChannel = "99";
        public String imeiMD5;
        public String reqTimestamp;
        public String serviceTime;
        public String contentKey;
        public String signKey;
    }

    /** HTTP/协议层错误（断网、超时、登录失败等，可判别）。 */
    public static class BydCloudError extends RuntimeException {
        public BydCloudError(String message) {
            super(message);
        }

        public BydCloudError(String message, Throwable cause) {
            super(message, cause);
        }
    }

    // ---- 信封可配置字段（§4.3 字段表；取值未知留空，禁止编造） ----
    private String baseUrl = BASE_DEFAULT;
    private String appChannel = "99";
    private String targetBrand = "1";
    private String vehicleBrand = "1";
    private String ostype = "and";
    private String imei = "";
    private String mac = "";
    private String model = "";
    private String mod = "";
    private String sdk = "";
    private final int timeoutMs;
    private final int pollIntervalMs;
    private final int pollAttempts;

    private Session session;

    public BydCloudClient() {
        this(25000, 1500, 10);
    }

    public BydCloudClient(int timeoutMs, int pollIntervalMs, int pollAttempts) {
        this.timeoutMs = timeoutMs;
        this.pollIntervalMs = pollIntervalMs;
        this.pollAttempts = pollAttempts;
    }

    // ---- 配置 ----

    public void setBaseUrl(String v) {
        if (v != null && v.length() > 0) {
            this.baseUrl = v;
        }
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public Session getSession() {
        return session;
    }

    public void setSession(Session s) {
        this.session = s;
    }

    public void setDeviceModel(String model, String sdk, String mod) {
        if (model != null) this.model = model;
        if (sdk != null) this.sdk = sdk;
        if (mod != null) this.mod = mod;
    }

    // ---- 12 指令映射（与 CloudControlChannel.commandTypeOf 完全一致） ----

    /** ActionId → 云端 commandType（CloudControlChannel.kt:263-277 同源映射）。 */
    public static String commandTypeOf(ActionId action) {
        if (action == null) {
            return null;
        }
        switch (action) {
            case UNLOCK: return "OPENDOOR";
            case LOCK: return "LOCKDOOR";
            case AC_ON: return "OPENAIR";
            case AC_OFF: return "CLOSEAIR";
            case TRUNK_OPEN: return "OPENTRUNK";
            case TRUNK_CLOSE: return "CLOSETRUNK";
            case FLASH: return "FLASHLIGHTNOWHISTLE";
            case FIND: return "FINDCAR";
            case WINDOWS_CLOSE: return "CLOSEWINDOW";
            case WINDOWS_VENT: return "DOWNWINDOW";
            case ENGINE_START: return "RUNENGINENODRIVE";
            case ENGINE_STOP: return "VPDREMOTEPOWER";
            default: return null;
        }
    }

    // ---- 登录 ----

    /**
     * 官方账号登录（§4.2/§4.3）。
     * 返回会话（contentKey/signKey 会话下发）；login 不落盘。
     */
    public Session login(String identifier, String password) {
        String md5Pwd = BydCrypto.md5Hex(password);
        String pwdKey = BydCrypto.pwdKey(password);

        Map<String, Object> payload = new LinkedHashMap<String, Object>();
        payload.put("appChannel", appChannel);
        payload.put("identifier", identifier);
        payload.put("identifierType", IDENTIFIER_TYPE_NO_VIN); // 登录不带 VIN → 2
        payload.put("imeiMD5", BydCrypto.md5Hex(identifier));
        payload.put("objective", "");
        payload.put("reqTimestamp", String.valueOf(System.currentTimeMillis()));
        payload.put("targetBrand", targetBrand);
        payload.put("vehicleBrand", vehicleBrand);
        payload.put("ostype", ostype);
        payload.put("imei", imei);
        payload.put("mac", mac);
        payload.put("model", model);
        payload.put("sdk", sdk);
        payload.put("mod", mod);

        String payloadJson = compactJson(payload);
        String encryData = BydCrypto.aesCbcPkcs5EncryptHex(pwdKey, payloadJson);
        String signStr = sortedSignStr(payload, "password=" + md5Pwd);
        String sign = BydCrypto.sha1Mixed(signStr);
        String checkcode = BydCrypto.checkcode(payloadJson);

        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("appChannel", appChannel);
        body.put("encryData", encryData);
        body.put("identifier", identifier);
        body.put("identifierType", IDENTIFIER_TYPE_NO_VIN);
        body.put("imeiMD5", BydCrypto.md5Hex(identifier));
        body.put("objective", "");
        body.put("reqTimestamp", payload.get("reqTimestamp"));
        body.put("sign", sign);
        body.put("targetBrand", targetBrand);
        body.put("vehicleBrand", vehicleBrand);
        body.put("ostype", ostype);
        body.put("imei", imei);
        body.put("mac", mac);
        body.put("model", model);
        body.put("sdk", sdk);
        body.put("mod", mod);
        body.put("checkcode", checkcode);

        String raw = post(P_LOGIN, compactJson(body));
        JSONObject resp = safeJson(raw);
        if (resp == null) {
            throw new BydCloudError("login 响应不是合法 JSON");
        }
        return parseSession(resp, pwdKey);
    }

    /** 解析登录响应 → Session（§4.3 字段名单；contentKey=AES(pwdKey) 解 encryData）。 */
    private Session parseSession(JSONObject resp, String pwdKey) {
        Session s = new Session();
        s.identifier = optString(resp, "identifier");
        s.identifierType = resp.optInt("identifierType", IDENTIFIER_TYPE_NO_VIN);
        s.objective = optString(resp, "objective");
        s.vehicleBrand = optString(resp, "vehicleBrand", "1");
        s.appChannel = optString(resp, "appChannel", "99");
        s.imeiMD5 = optString(resp, "imeiMD5");
        s.reqTimestamp = optString(resp, "reqTimestamp");
        s.serviceTime = optString(resp, "serviceTime");
        String encryData = optString(resp, "encryData");
        if (encryData != null && encryData.length() > 0) {
            // encryData = AES-CBC(pwdKey, contentKey) 的 hex（§4.3）
            s.contentKey = BydCrypto.aesCbcPkcs5DecryptHex(pwdKey, encryData);
        }
        s.signKey = optString(resp, "signKey");
        this.session = s;
        return s;
    }

    // ---- 业务请求（登录后，signKey 签名 + identifierType 按 VIN 有无取 1/2） ----

    /** 名下车辆列表（§4.1）。 */
    public JSONObject vehicles() {
        requireSession();
        Map<String, Object> payload = envelopePayload(null);
        return postBusiness(P_VEHICLES, payload);
    }

    /** 车况快照（§4.1 /control/rc/getStatusNow）。 */
    public JSONObject statusNow(String vin) {
        requireSession();
        Map<String, Object> payload = envelopePayload(vin);
        payload.put("vin", vin);
        return postBusiness(P_STATUS_NOW, payload);
    }

    /** 实时车况异步请求（§4.1）。 */
    public JSONObject vehicleRealTimeRequest(String vin) {
        requireSession();
        Map<String, Object> payload = envelopePayload(vin);
        payload.put("vin", vin);
        return postBusiness(P_RT_REQ, payload);
    }

    /** 实时车况结果轮询（§4.1）。 */
    public JSONObject vehicleRealTimeResult(String vin, String requestSerial) {
        requireSession();
        Map<String, Object> payload = envelopePayload(vin);
        payload.put("vin", vin);
        payload.put("requestSerial", requestSerial);
        return postBusiness(P_RT_RES, payload);
    }

    /** 远程唤醒 T-Box。失败由调用方决定是否仍发指令（qinl 语义：唤醒失败仍尝试发送）。 */
    public JSONObject remoteAwake(String vin) {
        requireSession();
        Map<String, Object> payload = envelopePayload(vin);
        payload.put("vin", vin);
        return postBusiness(P_AWAKE, payload);
    }

    /**
     * 发一条云控指令。commandType 取 [commandTypeOf]；
     * 返回受理响应。受理 ≠ 执行成功，必须走 [pollControlResult]。
     */
    public JSONObject remoteControl(String vin, String requestSerial, String commandType,
                                    String controlParamsMap) {
        requireSession();
        Map<String, Object> payload = envelopePayload(vin);
        payload.put("vin", vin);
        payload.put("requestSerial", requestSerial);
        payload.put("commandType", commandType);
        payload.put("controlParamsMap", controlParamsMap == null ? "{}" : controlParamsMap);
        return postBusiness(P_CONTROL, payload);
    }

    /** 查询云控指令执行结果（单次）。 */
    public JSONObject remoteControlResult(String vin, String requestSerial, String commandType) {
        requireSession();
        Map<String, Object> payload = envelopePayload(vin);
        payload.put("vin", vin);
        payload.put("requestSerial", requestSerial);
        payload.put("commandType", commandType);
        return postBusiness(P_CONTROL_RESULT, payload);
    }

    /**
     * 下发指令并轮询结果：10×1500ms（构造参数化），成功判定 controlState==2 或 res==1。
     * 轮询耗尽仍返回未确认（ControlOutcome.confirmed=false），保持「已发送/未确认」语义。
     */
    public ControlOutcome pollControlResult(String vin, String requestSerial, String commandType) {
        JSONObject last = null;
        int attempts = 0;
        for (int i = 0; i < pollAttempts; i++) {
            try {
                Thread.sleep(pollIntervalMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return new ControlOutcome(false, attempts, last);
            }
            attempts++;
            try {
                last = remoteControlResult(vin, requestSerial, commandType);
                if (isControlSuccess(last)) {
                    return new ControlOutcome(true, attempts, last);
                }
            } catch (RuntimeException e) {
                // 单次查询失败继续轮询（网络抖动不终止）
            }
        }
        return new ControlOutcome(false, attempts, last);
    }

    /** 轮询成功判定：controlState==2 或 res==1（qinl CloudControl.java:282-289 语义）。 */
    public static boolean isControlSuccess(JSONObject result) {
        if (result == null) {
            return false;
        }
        return result.optInt("controlState", -1) == 2 || result.optInt("res", -1) == 1;
    }

    // ---- 内部 ----

    private void requireSession() {
        if (session == null || session.signKey == null || session.signKey.length() == 0) {
            throw new BydCloudError("缺登录会话（signKey），请先 login()");
        }
    }

    /** 公共信封 payload（§4.3 字段名；identifierType 带 VIN 1 否则 2）。 */
    private Map<String, Object> envelopePayload(String vin) {
        boolean hasVin = vin != null && vin.length() > 0;
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("appChannel", session.appChannel);
        m.put("identifier", session.identifier);
        m.put("identifierType", hasVin ? IDENTIFIER_TYPE_VIN : IDENTIFIER_TYPE_NO_VIN);
        m.put("objective", hasVin ? vin : "");
        m.put("reqTimestamp", String.valueOf(System.currentTimeMillis()));
        m.put("vehicleBrand", session.vehicleBrand);
        return m;
    }

    /** 组信封（payload + sign + checkcode）并 POST，返回业务 JSON。 */
    private JSONObject postBusiness(String path, Map<String, Object> payload) {
        String payloadJson = compactJson(payload);
        String signStr = sortedSignStr(payload, "signKey=" + session.signKey);
        Map<String, Object> body = new LinkedHashMap<String, Object>(payload);
        body.put("sign", BydCrypto.sha1Mixed(signStr));
        body.put("checkcode", BydCrypto.checkcode(payloadJson));
        String raw = post(path, compactJson(body));
        JSONObject resp = safeJson(raw);
        if (resp == null) {
            throw new BydCloudError(path + " 响应不是合法 JSON");
        }
        return resp;
    }

    /** 按 key 字典序拼 "k=v&..."，末尾追加 tail（login 是 password=MD5，业务是 signKey=...）。 */
    private static String sortedSignStr(Map<String, Object> payload, String tail) {
        TreeMap<String, Object> sorted = new TreeMap<String, Object>(payload);
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Object> e : sorted.entrySet()) {
            sb.append(e.getKey()).append('=').append(e.getValue()).append('&');
        }
        sb.append(tail);
        return sb.toString();
    }

    /**
     * 紧凑 JSON 序列化：固定插入序（org.json 的 HashMap 遍历序不稳定，
     * checkcode 必须逐字节可复现）。String 加引号转义，Number/null 原样。
     */
    static String compactJson(Map<String, Object> m) {
        StringBuilder sb = new StringBuilder();
        sb.append('{');
        boolean first = true;
        for (Map.Entry<String, Object> e : m.entrySet()) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            sb.append(JSONObject.quote(e.getKey())).append(':');
            Object v = e.getValue();
            if (v == null) {
                sb.append("null");
            } else if (v instanceof Number) {
                sb.append(v.toString());
            } else {
                sb.append(JSONObject.quote(String.valueOf(v)));
            }
        }
        sb.append('}');
        return sb.toString();
    }

    /** HTTP 入口：public 可覆写，测试用子类注入 canned JSON（对齐 WatchApiClient 模式）。 */
    public String post(String path, String bodyJson) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(baseUrl + path).openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            byte[] out = bodyJson.getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(out.length);
            OutputStream os = conn.getOutputStream();
            os.write(out);
            os.close();
            int code = conn.getResponseCode();
            InputStream in = code < 400 ? conn.getInputStream() : conn.getErrorStream();
            String resp = readAll(in);
            if (code >= 400) {
                throw new BydCloudError("HTTP " + code + " " + path + ": " + truncate(resp, 300));
            }
            return resp;
        } catch (BydCloudError e) {
            throw e;
        } catch (Exception e) {
            // 断网/超时统一转可判别错误
            throw new BydCloudError("post " + path + " 失败: " + e.getMessage(), e);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static String readAll(InputStream in) throws Exception {
        if (in == null) {
            return "";
        }
        BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = r.readLine()) != null) {
            sb.append(line);
        }
        r.close();
        return sb.toString();
    }

    private static String truncate(String s, int n) {
        if (s == null) {
            return "";
        }
        return s.length() <= n ? s : s.substring(0, n);
    }

    private static String optString(JSONObject o, String key) {
        return optString(o, key, "");
    }

    private static String optString(JSONObject o, String key, String def) {
        Object v = o.opt(key);
        if (v == null || JSONObject.NULL.equals(v)) {
            return def;
        }
        String s = String.valueOf(v);
        return s.length() == 0 ? def : s;
    }

    private static JSONObject safeJson(String s) {
        try {
            if (s == null || s.trim().length() == 0) {
                return null;
            }
            return new JSONObject(s);
        } catch (Exception e) {
            return null;
        }
    }

}
