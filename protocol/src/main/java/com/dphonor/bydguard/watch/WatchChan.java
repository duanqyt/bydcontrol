package com.dphonor.bydguard.watch;

import android.content.Context;
import android.util.Log;

import com.wbsk.CryptoTool;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Watch 表通道加解密与 wrapDevice（b/c/selftest）。
 * 移植自 qinl {@code com.qinl.car.pub.cloud.WatchChan}，去掉 kotlin 依赖。
 *
 * 依赖（由负责 assets/so 的 agent 落位）：
 *   - assets/byd/predata_tables.json、assets/byd/wb_keys.json
 *   - lib/<abi>/libwbsk_crypto_tool.so（com.wbsk.CryptoTool native 封装）
 */
public final class WatchChan {
    private static final String TAG = "WatchChan";

    private static volatile boolean ready = false;
    private static volatile String initErr = "";
    private static final byte[] ZERO16 = new byte[16];
    private static Map<String, int[]> PRE = new HashMap<String, int[]>();
    private static Map<String, String> KEYS = new HashMap<String, String>();

    private static final Map<String, String> DEVICE_DEFAULT = deviceDefault();

    private WatchChan() {
    }

    private static Map<String, String> deviceDefault() {
        Map<String, String> m = new LinkedHashMap<String, String>();
        m.put("ostype", "and");
        m.put("imei", "BANGCLE01234");
        m.put("mac", "00:00:00:00:00:00");
        m.put("model", "WATCH");
        m.put("sdk", "35");
        m.put("mod", "Xiaomi");
        return m;
    }

    public static boolean isReady() {
        return ready;
    }

    public static String getLastError() {
        return initErr;
    }

    public static synchronized void init(Context context) {
        if (ready) {
            return;
        }
        try {
            String predata = readAsset(context, "byd/predata_tables.json");
            JSONObject jo = new JSONObject(predata);
            HashMap<String, int[]> pre = new HashMap<String, int[]>();
            Iterator<String> keys = jo.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                JSONArray arr = jo.getJSONArray(k);
                int len = arr.length();
                int[] vals = new int[len];
                for (int i = 0; i < len; i++) {
                    vals[i] = arr.getInt(i);
                }
                if (len != 256) {
                    throw new IllegalArgumentException(k + " 长度异常 " + len);
                }
                pre.put(k, vals);
            }
            PRE = pre;

            String wbkeys = readAsset(context, "byd/wb_keys.json");
            JSONObject ko = new JSONObject(wbkeys);
            HashMap<String, String> kv = new HashMap<String, String>();
            Iterator<String> kk = ko.keys();
            while (kk.hasNext()) {
                String k = kk.next();
                kv.put(k, ko.getString(k));
            }
            KEYS = kv;

            CryptoTool.ensureLoaded();
            if (!CryptoTool.isLoaded()) {
                throw new IllegalStateException("加密库加载失败：" + CryptoTool.lastError());
            }
            ready = true;
            initErr = "";
            Log.i(TAG, "通道就绪：pre=" + PRE.size() + " 表 / keys=" + KEYS.size() + " 份 / so=OK");
        } catch (Throwable th) {
            ready = false;
            initErr = th.getClass().getSimpleName() + ": " + th.getMessage();
            Log.e(TAG, "通道初始化失败", th);
            throw new IllegalStateException(initErr, th);
        }
    }

    private static String readAsset(Context context, String path) throws Exception {
        InputStream in = context.getAssets().open(path);
        try {
            byte[] buf = new byte[4096];
            int n;
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            in.close();
        }
    }

    private static void requireReady() {
        if (!ready) {
            throw new IllegalStateException("通道未就绪：" + initErr);
        }
    }

    private static byte[] in0(byte[] b) {
        int[] t = PRE.get("T_PRE_DATA_IN0");
        byte[] out = new byte[b.length];
        for (int i = 0; i < b.length; i++) {
            out[i] = (byte) t[b[i] & 0xFF];
        }
        return out;
    }

    private static byte[] in1(byte[] b) {
        int[] t = PRE.get("T_PRE_DATA_IN1");
        byte[] out = new byte[b.length + 256];
        for (int i = 0; i < b.length; i++) {
            out[i] = (byte) t[b[i] & 0xFF];
        }
        return out;
    }

    private static byte[] out0(byte[] b) {
        int[] t = PRE.get("T_PRE_DATA_OUT0");
        byte[] out = new byte[b.length];
        for (int i = 0; i < b.length; i++) {
            out[i] = (byte) t[b[i] & 0xFF];
        }
        return out;
    }

    private static byte[] out1(byte[] b, int n0) {
        int[] t = PRE.get("T_PRE_DATA_OUT1");
        byte[] out = new byte[n0];
        for (int i = 0; i < n0; i++) {
            out[i] = (byte) t[b[i] & 0xFF];
        }
        int i2 = out[n0 - 1] & 0xFF;
        if (i2 == 0) {
            i2 = 256;
        }
        if (n0 > i2) {
            n0 -= i2;
        }
        return Arrays.copyOf(out, n0);
    }

    private static byte[] iv0(byte[] b) {
        int[] t = PRE.get("T_PRE_IV0");
        byte[] out = new byte[b.length];
        for (int i = 0; i < b.length; i++) {
            out[i] = (byte) t[b[i] & 0xFF];
        }
        return out;
    }

    private static byte[] iv1(byte[] b) {
        int[] t = PRE.get("T_PRE_IV1");
        byte[] out = new byte[b.length];
        for (int i = 0; i < b.length; i++) {
            out[i] = (byte) t[b[i] & 0xFF];
        }
        return out;
    }

    /** 向 JSON 对象或数组追加一个字符串字段（qinl appendField 语义）。 */
    public static String appendField(String body, String key, String value) {
        if (body.endsWith("]")) {
            return body.substring(0, body.length() - 2) + ",\"" + key + "\":\"" + value + "\"}]";
        }
        if (!body.endsWith("}")) {
            return body;
        }
        return body.substring(0, body.length() - 1) + ",\"" + key + "\":\"" + value + "\"}";
    }

    public static String wrapDevice(String body, Map<String, String> device, String serviceTime) {
        Map<String, String> m = new LinkedHashMap<String, String>(DEVICE_DEFAULT);
        if (device != null) {
            m.putAll(device);
        }
        if (serviceTime == null) {
            serviceTime = String.valueOf(System.currentTimeMillis());
        }
        String[] fields = {"ostype", "imei", "mac", "model", "sdk"};
        for (String f : fields) {
            String v = m.get(f);
            body = appendField(body, f, v != null ? v : "");
        }
        body = appendField(body, "serviceTime", serviceTime);
        String mod = m.get("mod");
        body = appendField(body, "mod", mod != null ? mod : "");
        return appendField(body, "checkcode", WatchCipher.obfMd5(body));
    }

    /** 加密出站消息。prefix=F/S；返回 prefix + base64。 */
    public static String b(String msg, String prefix, Map<String, String> device, String serviceTime) {
        if (prefix == null) {
            prefix = "F";
        }
        requireReady();
        boolean isS = "S".equals(prefix);
        byte[] bytes = wrapDevice(msg, device, serviceTime).getBytes(StandardCharsets.UTF_8);
        byte[] enc = CryptoTool.aesEncryptByteArr(in0(bytes), KEYS.get("wb_enc" + (isS ? 1 : 0)), iv0(ZERO16));
        return prefix + WatchPy.b64e(out0(enc));
    }

    /** 解密入站消息（可带 F/S 前缀）。 */
    public static String c(String cipher) {
        requireReady();
        if (cipher == null || cipher.length() == 0) {
            return "";
        }
        char c0 = cipher.charAt(0);
        int idx = (c0 == 'S') ? 1 : 0;
        if (c0 == 'F' || c0 == 'S') {
            cipher = cipher.substring(1);
        }
        byte[] raw = WatchPy.b64d(cipher);
        byte[] dec = CryptoTool.aesDecryptByteArr(in1(raw), KEYS.get("wb_dec" + idx), iv1(ZERO16));
        return new String(out1(dec, raw.length), StandardCharsets.UTF_8);
    }

    /** 通道自检。返回空串表示通过。 */
    public static String selftest(Context context) {
        init(context);
        if (!ready) {
            return "通道未就绪：" + initErr;
        }
        StringBuilder sb = new StringBuilder();
        String b1 = b("hello", "F", null, "1758800000000");
        chk(sb, "ct.b(hello)", b1, "FsFbBBn9/qw4cYEF9S1Jk6w==");
        chk(sb, "ct.c(往返)", c(b1), "hello");
        chk(sb, "wrapDevice({a:1})", wrapDevice("{\"a\":1}", null, "1758800000000"),
                "{\"a\":1,\"ostype\":\"and\",\"imei\":\"BANGCLE01234\",\"mac\":\"00:00:00:00:00:00\",\"model\":\"WATCH\",\"sdk\":\"35\",\"serviceTime\":\"1758800000000\",\"mod\":\"Xiaomi\",\"checkcode\":\"9991925181762596d46bc8da347d2fff\"}");
        chk(sb, "ct.b(appVersion)",
                b("{\"appVersion\":\"470\",\"softType\":\"0\"}", "F", null, "1758800000000"),
                "FcP2mCMhuTTclKaBGJg2MyZx7Q4RxJlCF3oCp9UIvXPuGeLOFQ93P3Bu3wi0Ev+ODGvQBZ4HBclNJyg+TYablWIHzl4If8W5t6+rKcVkdz+IlNblRvIUfDfpN0TkdmZVK/ASxT3zWQcj0IFjsE64pkd0JnaOBlqb5M+PrAYZW0lsIPvtGd2yPgEz49/FN4QOm5sGhkURJJ/3HvWHEXYy0hDqNbc+eUeJMWANHzEUs036cdkZOetMBQGYLyvJzKn806gvh1Vozi7foo+0hn1yT16g9HdSjVLMGbrCMJ5pSK7M=");
        return sb.toString();
    }

    private static void chk(StringBuilder sb, String name, String got, String expected) {
        if (expected.equals(got)) {
            return;
        }
        sb.append(name).append("\n  期望 ").append(expected).append("\n  实得 ").append(got).append('\n');
    }
}
