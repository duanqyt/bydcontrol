package com.dphonor.bydguard.watch;

import android.util.Base64;
import android.util.Log;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Watch 云 API 客户端（无 okhttp 依赖，用 HttpURLConnection 等价实现）。
 * 移植自 qinl {@code com.qinl.car.pub.cloud.WatchApiClient}，接口清单/信封/签名语义保持一致。
 */
public class WatchApiClient {
    public static final String BASE = "https://dilinkwatchapp-cn.byd.auto/";

    public static final String P_AWAKE = "watch/control/rc/remoteAwakeRequest";
    public static final String P_BLUE = "watch/discern/bluetooth/getWatchBlueInfo";
    public static final String P_CONTROL = "watch/control/rc/remoteControl";
    public static final String P_CONTROL_RESULT = "watch/control/rc/remoteControlResult";
    public static final String P_CREATE_QR = "watch/watchApp/login/watchLogin/createQrCode";
    public static final String P_QR_STATUS = "watch/watchApp/login/watchLogin/getQRCodeStatus";
    public static final String P_RT_REQ = "watch/vehicleInfo/vehicle/vehicleRealTimeRequest";
    public static final String P_RT_RES = "watch/vehicleInfo/vehicle/vehicleRealTimeResult";
    public static final String P_STATUS_NOW = "watch/control/rc/getStatusNow";
    public static final String P_TIME = "watch/watchApp/login/watchLogin/getServerCurrentTime";
    public static final String P_TOKEN = "watch/watchApp/login/watchLogin/getToken";
    public static final String P_VEHICLE = "watch/watchApp/login/watchLogin/getVehicleInfo";

    public static final String WATCH_APP_VERSION = "470";
    public static final String WATCH_OS = "ANDROID";

    private static final String TAG = "WatchApiClient";

    private final String watchBrand;
    private final String watchModel;
    private final String watchName;
    private final Map<String, String> device;
    private final int timeoutMs;

    private String appChannel;
    private String appVersion = WATCH_APP_VERSION;
    private String encryToken;
    private String identifier;
    private String identifierType;
    private String objective;
    private String passWord;
    private String signToken;
    private String softType = "0";
    private String support;
    private String terminalType;
    private long timeBase;
    private String vehicleBrand;
    private String watchImei;

    public WatchApiClient() {
        this(newWatchImei(), "WATCH", "byd", "WATCH", null, 25000);
    }

    public WatchApiClient(String watchImei, String watchModel, String watchBrand,
                          String watchName, Map<String, String> device, long timeoutSec) {
        this.watchImei = watchImei != null ? watchImei : newWatchImei();
        // 对齐 qinl synthetic 构造器（i=63）：watchModel="WATCH"、watchBrand="byd"、
        // watchName="WATCH"（i&8=8≠0 → "WATCH"），这是云端识别手表设备的关键字段
        this.watchModel = watchModel != null ? watchModel : "WATCH";
        this.watchBrand = watchBrand != null ? watchBrand : "byd";
        this.watchName = watchName != null ? watchName : "WATCH";
        this.device = device;
        this.timeoutMs = (int) (timeoutSec > 0 ? timeoutSec * 1000L : 25000L);
    }

    // ---- 访问器（用于移植 WatchQrService） ----

    public String getAppChannel() { return appChannel; }
    public void setAppChannel(String v) { this.appChannel = v; }
    public String getAppVersion() { return appVersion; }
    public void setAppVersion(String v) { this.appVersion = v; }
    public String getEncryToken() { return encryToken; }
    public void setEncryToken(String v) { this.encryToken = v; }
    public String getIdentifier() { return identifier; }
    public void setIdentifier(String v) { this.identifier = v; }
    public String getIdentifierType() { return identifierType; }
    public void setIdentifierType(String v) { this.identifierType = v; }
    public String getObjective() { return objective; }
    public void setObjective(String v) { this.objective = v; }
    public String getPassWord() { return passWord; }
    public void setPassWord(String v) { this.passWord = v; }
    public String getSignToken() { return signToken; }
    public void setSignToken(String v) { this.signToken = v; }
    public String getSoftType() { return softType; }
    public void setSoftType(String v) { this.softType = v; }
    public String getSupport() { return support; }
    public void setSupport(String v) { this.support = v; }
    public String getTerminalType() { return terminalType; }
    public void setTerminalType(String v) { this.terminalType = v; }
    public long getTimeBase() { return timeBase; }
    public void setTimeBase(long v) { this.timeBase = v; }
    public String getVehicleBrand() { return vehicleBrand; }
    public void setVehicleBrand(String v) { this.vehicleBrand = v; }
    public String getWatchImei() { return watchImei; }
    public void setWatchImei(String v) { if (v != null) this.watchImei = v; }

    public WatchApiClient setSession(String signToken, String encryToken, String watchImei,
                                     String appChannel, String identifier, String identifierType,
                                     String objective, String vehicleBrand, Long timeBase,
                                     String appVersion, String softType, String terminalType,
                                     String passWord, String support) {
        if (!blank(signToken)) this.signToken = signToken;
        if (!blank(encryToken)) this.encryToken = encryToken;
        if (!blank(watchImei)) this.watchImei = watchImei;
        if (!blank(appChannel)) this.appChannel = appChannel;
        if (!blank(identifier)) this.identifier = identifier;
        if (!blank(identifierType)) this.identifierType = identifierType;
        if (!blank(objective)) this.objective = objective;
        if (!blank(vehicleBrand)) this.vehicleBrand = vehicleBrand;
        if (timeBase != null) this.timeBase = timeBase.longValue();
        if (appVersion != null) this.appVersion = appVersion;
        if (softType != null) this.softType = softType;
        if (terminalType != null) this.terminalType = terminalType;
        if (!blank(passWord)) this.passWord = passWord;
        if (!blank(support)) this.support = support;
        return this;
    }

    // ---- 工具 ----

    public static String newWatchImei() {
        byte[] b = new byte[32];
        new SecureRandom().nextBytes(b);
        return Base64.encodeToString(b, 2);
    }

    private static boolean blank(String s) {
        return s == null || s.trim().length() == 0;
    }

    private String reqTs() {
        return String.valueOf(timeBase + System.currentTimeMillis());
    }

    private void log(String s) {
        Log.i(TAG, s);
    }

    // ---- HTTP ----

    /** HTTP 入口：抽成 public 以便测试用子类覆写隔离网络。 */
    public String post(String path, String bodyJson, String serviceTime) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(BASE + path).openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("X-Request-id", "android-" + UUID.randomUUID());
            conn.setRequestProperty("User-Agent", "okhttp/4.9.1");

            String outer = WatchPy.value(map("request",
                    WatchChan.b(bodyJson, "F", device, serviceTime)));
            byte[] out = outer.getBytes(StandardCharsets.UTF_8);
            OutputStream os = conn.getOutputStream();
            os.write(out);
            os.close();

            int code = conn.getResponseCode();
            InputStream in = code < 400 ? conn.getInputStream() : conn.getErrorStream();
            String body = readAll(in);
            log("[<- " + path.substring(path.lastIndexOf('/') + 1) + "] HTTP " + code
                    + " " + truncate(body, 200));
            return body;
        } catch (Exception e) {
            Log.w(TAG, "post " + path + " failed: " + e);
            return "";
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static String readAll(InputStream in) throws Exception {
        if (in == null) return "";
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
        if (s == null) return "";
        return s.length() <= n ? s : s.substring(0, n);
    }

    private static <K, V> Map<K, V> map(K k, V v) {
        Map<K, V> m = new LinkedHashMap<K, V>();
        m.put(k, v);
        return m;
    }

    // ---- 信封 ----

    private static JSONObject safeJson(String s) {
        try {
            if (s == null || s.trim().length() == 0) {
                s = "{}";
            }
            return new JSONObject(s);
        } catch (Throwable unused) {
            return null;
        }
    }

    private static String firstStr(JSONObject o, List<String> keys) {
        for (String k : keys) {
            if (o.has(k)) {
                Object v = o.opt(k);
                if (v instanceof String && ((String) v).length() > 0) {
                    return (String) v;
                }
            }
        }
        return null;
    }

    private static String firstStr(JSONObject o, String... keys) {
        List<String> list = new java.util.ArrayList<String>();
        for (String k : keys) list.add(k);
        return firstStr(o, list);
    }

    private JSONObject unwrap(String raw) {
        JSONObject o = safeJson(raw);
        if (o == null) {
            JSONObject err = new JSONObject();
            try {
                err.put("code", "bad_json");
                err.put("message", truncate(raw, 300));
            } catch (Exception ignored) {}
            return err;
        }
        Object code = o.opt("code");
        boolean hasCode = code != null && code.toString().length() > 0;
        String resp = firstStr(o, new String[]{"respondData", "response"});
        if (!hasCode && resp != null && resp.length() != 0) {
            try {
                String plain = WatchChan.c(resp);
                if (plain.length() != 0) {
                    JSONObject inner = safeJson(plain);
                    if (inner == null) {
                        return o;
                    }
                    JSONObject out = new JSONObject(inner.toString());
                    String innerResp = firstStr(inner, new String[]{"respondData", "response"});
                    if (innerResp != null && innerResp.length() != 0) {
                        out.put("respondData", innerResp);
                    }
                    return out;
                }
            } catch (Throwable th) {
                log("解外层失败：" + th.getMessage());
            }
        }
        return o;
    }

    /** 最近一次业务响应的外层报文（诊断用，不含解密后的敏感字段）。 */
    public static volatile String lastEnvelope = "";
    /** 最近一次解包后的业务内容（诊断用）。 */
    public static volatile String lastInner = "";

    private JSONObject business(String raw, String aesKey) {
        lastEnvelope = truncate(raw, 400);
        JSONObject unwrapped = unwrap(raw);
        lastInner = truncate(unwrapped == null ? "null" : unwrapped.toString(), 500);
        Object code = unwrapped.opt("code");
        if (code != null && code.toString().length() > 0 && !"0".equals(code.toString())) {
            throw new WatchApiError("code=" + code + " message=" + unwrapped.optString("message"));
        }
        String resp = firstStr(unwrapped, new String[]{"respondData"});
        if (resp == null || resp.length() == 0) {
            log("[WatchApi] 响应无 respondData 字段 → 原始=" + truncate(unwrapped.toString(), 300));
            // 有些接口（云控）只回 uuid/message，没有 respondData；把外层内容原样交给调用方，
            // 否则调用方会误以为“服务端什么都没回”。
            return unwrapped;
        }
        String plain;
        try {
            plain = WatchCipher.aes256CbcDecryptBase64Key(resp, aesKey);
        } catch (Throwable t) {
            log("[WatchApi] respondData 解密失败：" + t.getMessage());
            return unwrapped;
        }
        JSONObject out = safeJson(plain);
        if (out != null) {
            // 云控接口把 uuid/message 放在外层，respondData 解密后是空对象；
            // 不合并回去，调用方就拿不到可用于查询结果的流水号。
            for (String k : new String[]{"uuid", "requestSerial", "identifier", "message", "code"}) {
                if (!out.has(k) && unwrapped.has(k)) {
                    try {
                        out.put(k, unwrapped.opt(k));
                    } catch (Throwable ignore) {
                    }
                }
            }
            return out;
        }
        try {
            return new JSONObject().put("_raw", plain);
        } catch (Exception e) {
            return unwrapped;
        }
    }

    // ---- 请求体 ----

    private String bodyWatchInfo(Map<String, String> extra) {
        Map<String, String> m = new LinkedHashMap<String, String>();
        m.put("watchImei", watchImei);
        m.put("watchModel", watchModel);
        m.put("watchBrand", watchBrand);
        m.put("watchName", watchName);
        m.put("reqTimestamp", reqTs());
        m.put("watchAppVersion", WATCH_APP_VERSION);
        m.put("watchOs", WATCH_OS);
        if (extra != null) {
            m.putAll(extra);
        }
        m.put("sign", WatchCipher.buildWatchSign(m, watchImei));
        return WatchPy.value(m);
    }

    private String bodyParams(Map<String, String> innerMap, String encKey, String signKey,
                              boolean withIdentity, boolean withAppChannel) {
        String encryData = WatchCipher.aes256CbcEncryptBase64Key(WatchPy.value(innerMap), encKey);
        String ts = reqTs();
        Map<String, String> outer = new LinkedHashMap<String, String>();
        outer.put("encryData", encryData);
        outer.put("reqTimestamp", ts);
        outer.put("watchImei", watchImei);

        Map<String, String> signMap = new LinkedHashMap<String, String>(innerMap);
        signMap.put("watchImei", watchImei);
        signMap.put("reqTimestamp", ts);
        if (withIdentity) {
            signMap.put("identifierType", WatchPy.s(identifierType));
            signMap.put("objective", WatchPy.s(objective));
            signMap.put("identifier", WatchPy.s(identifier));
            signMap.put("appChannel", WatchPy.s(appChannel));
            signMap.put("vehicleBrand", WatchPy.s(vehicleBrand));
        } else if (withAppChannel) {
            signMap.put("appChannel", WatchPy.s(appChannel));
        }
        outer.put("sign", WatchCipher.buildWatchSign(signMap, signKey));

        if (withIdentity) {
            String[][] fields = {
                    {"identifier", identifier}, {"identifierType", identifierType},
                    {"objective", objective}, {"vehicleBrand", vehicleBrand},
                    {"appChannel", appChannel}};
            for (String[] f : fields) {
                if (f[1] != null) {
                    outer.put(f[0], WatchPy.s(f[1]));
                }
            }
        } else if (withAppChannel && appChannel != null) {
            outer.put("appChannel", WatchPy.s(appChannel));
        }
        return WatchPy.value(outer);
    }

    private String bodyLoginParams() {
        Map<String, String> m = new LinkedHashMap<String, String>();
        m.put("appVersion", appVersion == null ? "" : appVersion);
        m.put("softType", softType == null ? "" : softType);
        if (terminalType != null && terminalType.trim().length() > 0) {
            m.put("terminalType", terminalType);
        }
        String enc = encryToken == null ? "" : encryToken;
        String sign = signToken == null ? watchImei : signToken;
        return bodyParams(m, enc, sign, true, false);
    }

    // ---- 业务接口（qinl 同名方法语义） ----

    public JSONObject serverTime() {
        Map<String, String> extra = new LinkedHashMap<String, String>();
        extra.put("objective", "");
        extra.put("identifier", "");
        String raw = post(P_TIME, bodyWatchInfo(extra), null);
        JSONObject uw = unwrap(raw);
        String resp = firstStr(uw, new String[]{"respondData"});
        if (resp == null) {
            return null;
        }
        JSONObject o = safeJson(WatchCipher.aes256CbcDecryptBase64Key(resp, watchImei));
        if (o == null) {
            return null;
        }
        long server = parseLong(o.optString("serverTime", "0"));
        long span = parseLong(o.optString("timeSpan", "0"));
        if (server != 0) {
            long offset = server - System.currentTimeMillis();
            timeBase = Math.abs(offset) > span ? offset : 0L;
        }
        log("校时 serverTime=" + server + " timeSpan=" + span + " offset=" + timeBase + "ms");
        return o;
    }

    public JSONObject createQrCode() {
        return business(post(P_CREATE_QR, bodyWatchInfo(null), null), watchImei);
    }

    public JSONObject qrCodeStatus(String qrUuid) {
        Map<String, String> m = new LinkedHashMap<String, String>();
        m.put("uuid", qrUuid);
        JSONObject o = business(post(P_QR_STATUS, bodyParams(m, watchImei, watchImei, false, false), null), watchImei);
        String ch = o.optString("appChannel", "");
        if (ch.length() > 0) {
            appChannel = ch;
        }
        return o;
    }

    public JSONObject getToken(String qrUuid) {
        Map<String, String> m = new LinkedHashMap<String, String>();
        m.put("uuid", qrUuid);
        JSONObject o = business(post(P_TOKEN, bodyParams(m, watchImei, watchImei, false, true), null), watchImei);

        String st = o.optString("signToken", "");
        if (st.length() > 0) signToken = st;
        String et = o.optString("encryToken", "");
        if (et.length() > 0) encryToken = et;
        String ac = o.optString("appChannel", "");
        if (ac.length() > 0) appChannel = ac;
        String id = o.optString("identifier", "");
        if (id.length() > 0) identifier = id;
        String it = o.optString("identifierType", "");
        if (it.length() > 0) identifierType = it;
        String ob = o.optString("objective", "");
        if (ob.length() > 0) objective = ob;
        String vb = o.optString("vehicleBrand", "");
        if (vb.length() > 0) vehicleBrand = vb;
        String av = o.optString("appVersion", "");
        if (av.length() > 0) appVersion = av;
        String sf = o.optString("softType", "");
        if (sf.length() > 0) softType = sf;
        String tt = o.optString("terminalType", "");
        if (tt.length() > 0) terminalType = tt;
        String pw = o.optString("passWord", "");
        if (pw.length() > 0) passWord = pw;
        String sp = o.optString("support", "");
        if (sp.length() > 0) support = sp;
        return o;
    }

    private void requireToken() {
        if (encryToken == null || encryToken.length() == 0) {
            throw new WatchApiError("缺 encryToken：请先 getToken() 或 setSession()");
        }
    }

    public JSONObject vehicleInfo() {
        requireToken();
        return business(post(P_VEHICLE, bodyLoginParams(), null), encryToken);
    }

    public JSONObject watchBlueInfo() {
        requireToken();
        return business(post(P_BLUE, bodyLoginParams(), null), encryToken);
    }

    // ---- 车况（watch 云端，复用扫码 token，无需账号密码） ----

    private String loginBody(Map<String, String> inner) {
        Map<String, String> m = new LinkedHashMap<String, String>(inner);
        m.put("appVersion", appVersion == null ? "" : appVersion);
        m.put("softType", softType == null ? "" : softType);
        if (terminalType != null && terminalType.trim().length() > 0) {
            m.put("terminalType", terminalType);
        }
        String enc = encryToken == null ? "" : encryToken;
        String sign = signToken == null ? watchImei : signToken;
        return bodyParams(m, enc, sign, true, false);
    }

    public JSONObject vehicleRealTimeRequest(String vin, String energyType, String version, String tboxVersion) {
        requireToken();
        Map<String, String> m = new LinkedHashMap<String, String>();
        m.put("vin", vin);
        m.put("energyType", energyType);
        m.put("version", version);
        m.put("tboxVersion", tboxVersion);
        return business(post(P_RT_REQ, loginBody(m), null), encryToken);
    }

    public JSONObject vehicleRealTimeResult(String vin, String energyType, String tboxVersion,
                                            String requestSerial, String version, String support) {
        requireToken();
        Map<String, String> m = new LinkedHashMap<String, String>();
        m.put("vin", vin);
        m.put("energyType", energyType);
        m.put("tboxVersion", tboxVersion);
        m.put("requestSerial", requestSerial);
        m.put("version", version);
        m.put("support", support);
        return business(post(P_RT_RES, loginBody(m), null), encryToken);
    }

    public JSONObject statusNow(String vin) {
        requireToken();
        Map<String, String> m = new LinkedHashMap<String, String>();
        m.put("vin", vin);
        return business(post(P_STATUS_NOW, loginBody(m), null), encryToken);
    }

    // ---- 云控（watch 云端，字段对齐 qinl WatchApiClient.remoteControl） ----

    /**
     * 远程唤醒 T-Box。原版发控车指令前会先调这里；车机休眠时直接发指令
     * 服务端会回 code=2「网络繁忙，请稍后再试」。
     */
    public JSONObject remoteAwake(String vin) {
        requireToken();
        Map<String, String> m = new LinkedHashMap<String, String>();
        m.put("vin", vin);
        return business(post(P_AWAKE, loginBody(m), null), encryToken);
    }

    /**
     * 发一条云控指令。
     * commandType: LOCKDOOR / OPENDOOR / VPDREMOTEPOWER 等。
     * controlParamsMap: JSON 字符串；锁车/熄火传 "{}"。
     */
    public JSONObject remoteControl(String vin, String tboxVersion, String requestSerial,
                                    String autoType, String commandPwd, String commandType,
                                    String controlParamsMap, String version, String deviceType) {
        requireToken();
        Map<String, String> m = new LinkedHashMap<String, String>();
        m.put("vin", vin);
        m.put("tboxVersion", tboxVersion == null ? "" : tboxVersion);
        m.put("requestSerial", requestSerial);
        m.put("autoType", autoType == null ? "" : autoType);
        m.put("commandPwd", commandPwd == null ? "" : commandPwd);
        m.put("commandType", commandType);
        m.put("controlParamsMap", controlParamsMap == null ? "{}" : controlParamsMap);
        m.put("source", "watch");
        m.put("version", version == null ? "" : version);
        m.put("deviceType", deviceType == null ? "0" : deviceType);
        return business(post(P_CONTROL, loginBody(m), null), encryToken);
    }

    /** 查询云控指令执行结果。 */
    public JSONObject remoteControlResult(String vin, String tboxVersion, String requestSerial,
                                          String commandType, String version, String deviceType) {
        requireToken();
        Map<String, String> m = new LinkedHashMap<String, String>();
        m.put("vin", vin);
        m.put("tboxVersion", tboxVersion == null ? "" : tboxVersion);
        m.put("requestSerial", requestSerial);
        m.put("commandType", commandType);
        m.put("source", "watch");
        m.put("version", version == null ? "" : version);
        m.put("deviceType", deviceType == null ? "0" : deviceType);
        return business(post(P_CONTROL_RESULT, loginBody(m), null), encryToken);
    }

    private static long parseLong(String s) {
        try {
            return Long.parseLong(s);
        } catch (Exception e) {
            return 0L;
        }
    }
}
