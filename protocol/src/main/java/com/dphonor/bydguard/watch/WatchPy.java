package com.dphonor.bydguard.watch;

import android.util.Base64;

import java.util.Iterator;
import java.util.Locale;
import java.util.Map;

/**
 * Watch 通道 JSON 手写序列化 + base64/hex 工具。
 * 移植自 qinl {@code com.qinl.car.pub.cloud.WatchPy}，去掉 kotlin 依赖，保持输出语义一致。
 */
public final class WatchPy {
    private static final String HEX = "0123456789abcdef";

    private WatchPy() {
    }

    /** JSON 字符串转义（与 qinl quote() 一致）。 */
    public static String quote(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 2);
        sb.append('"');
        int length = s.length();
        for (int i = 0; i < length; i++) {
            char c = s.charAt(i);
            if (c == '"') {
                sb.append("\\\"");
            } else if (c == '\\') {
                sb.append("\\\\");
            } else if (c == '\n') {
                sb.append("\\n");
            } else if (c == '\r') {
                sb.append("\\r");
            } else if (c == '\t') {
                sb.append("\\t");
            } else if (c == '\b') {
                sb.append("\\b");
            } else if (c == '\f') {
                sb.append("\\f");
            } else if (c < 32) {
                sb.append(String.format(Locale.US, "\\u%04x", (int) c));
            } else {
                sb.append(c);
            }
        }
        sb.append('"');
        return sb.toString();
    }

    /** JSON 值渲染（qinl value()）。 */
    public static String value(Object o) {
        if (o == null) {
            return "null";
        }
        if (o instanceof String) {
            return quote((String) o);
        }
        if (o instanceof Boolean) {
            return ((Boolean) o).booleanValue() ? "true" : "false";
        }
        if (o instanceof Number) {
            return o.toString();
        }
        if (o instanceof Map) {
            StringBuilder sb = new StringBuilder();
            sb.append('{');
            boolean first = true;
            Iterator<?> it = ((Map<?, ?>) o).entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<?, ?> e = (Map.Entry<?, ?>) it.next();
                if (!first) {
                    sb.append(", ");
                }
                first = false;
                sb.append(quote(String.valueOf(e.getKey()))).append(": ").append(value(e.getValue()));
            }
            sb.append('}');
            return sb.toString();
        }
        if (o instanceof Iterable) {
            StringBuilder sb = new StringBuilder();
            sb.append('[');
            boolean first = true;
            for (Object v : (Iterable<?>) o) {
                if (!first) {
                    sb.append(", ");
                }
                first = false;
                sb.append(value(v));
            }
            sb.append(']');
            return sb.toString();
        }
        return quote(o.toString());
    }

    /** 小写 hex。 */
    public static String bytesToHex(byte[] b) {
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) {
            sb.append(HEX.charAt((x & 0xFF) >>> 4)).append(HEX.charAt(x & 0x0F));
        }
        return sb.toString();
    }

    /** 大写 hex。 */
    public static String bytesToHexUpper(byte[] b) {
        return bytesToHex(b).toUpperCase(Locale.ROOT);
    }

    public static byte[] hexToBytes(String s) {
        String t = s == null ? "" : s.trim();
        int length = t.length() / 2;
        byte[] out = new byte[length];
        for (int i = 0; i < length; i++) {
            int hi = Character.digit(t.charAt(i * 2), 16);
            int lo = Character.digit(t.charAt(i * 2 + 1), 16);
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }

    /** base64 解码（容忍缺 padding）。 */
    public static byte[] b64d(String s) {
        String t = s == null ? "" : s.trim();
        int pad = (4 - (t.length() % 4)) % 4;
        String padded = pad > 0 ? t + repeat("=", pad) : t;
        try {
            return Base64.decode(padded, 0);
        } catch (Throwable unused) {
            return Base64.decode(t, 0);
        }
    }

    /** base64 编码，NO_WRAP。 */
    public static String b64e(byte[] b) {
        return Base64.encodeToString(b, 2);
    }

    public static String s(Object v) {
        return v == null ? "" : v.toString();
    }

    private static String repeat(String s, int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) {
            sb.append(s);
        }
        return sb.toString();
    }
}
