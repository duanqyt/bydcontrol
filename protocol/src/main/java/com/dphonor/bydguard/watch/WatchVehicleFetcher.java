package com.dphonor.bydguard.watch;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.dphonor.bydguard.VehicleStatus;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Iterator;
import java.util.LinkedHashSet;

/**
 * Watch 云端车况拉取 + 填充 VehicleStatus（无需账号密码，复用扫码授权已存的 watch token）。
 *
 * 流程对齐 qinl {@code WatchCloud.brief()}：
 *   ble_watch_session 恢复 WatchApiClient 会话 → vehicleRealTimeRequest 拿 requestSerial
 *   → 1.2s × 6 轮询 vehicleRealTimeResult → 满足 isReadyRaw 后 deep 抽取字段填充 VehicleStatus。
 *
 * ROADMAP S1：session 读取/回写统一走 SecretStore 加密口（旧明文自动迁移）。
 */
public final class WatchVehicleFetcher {
    private static final String PREF = "guard";
    private static final String SESSION_KEY = "ble_watch_session";
    /** 唤醒节流时间戳持久键（跨进程/重启保留，对齐 qinl lastAwakeAt 语义）。 */
    private static final String AWAKE_AT_KEY = "cloud_awake_last_at";
    /** 调用方 force 口径声明键（noteForceRefresh 写入，30s 内放宽静默档节流）。 */
    private static final String AWAKE_FORCE_AT_KEY = "cloud_awake_force_at";
    private static final String DEFAULT_VIN = "LC0C74C42S5082159";
    private static final String ENERGY_TYPE = "0";
    private static final int POLL_MAX = 6;
    private static final long POLL_MS = 1200L;
    /** 唤醒后 TBOX 需要 settle 时间，再轮询的间隔与 qinl RT_GAP_MS 一致（1200ms）。 */
    private static final int AWAKE_POLL_MAX = 4;
    private static final long AWAKE_SETTLE_MS = 2500L;
    /** 小于该值的时间戳按“秒”解释（10^10 秒 ≈ 2286 年；当前秒级约 1.76e9，毫秒级约 1.76e12）。 */
    private static final long SECONDS_TO_MILLIS_THRESHOLD = 10_000_000_000L;
    /** 唤醒节流：前台 force 档（qinl AWAKE_FORCE_GAP_MS，BydLocal.java:60）。 */
    static final long AWAKE_FORCE_GAP_MS = 30_000L;
    /** 唤醒节流：后台静默档（qinl AWAKE_MIN_GAP_MS，BydLocal.java:61）。 */
    static final long AWAKE_MIN_GAP_MS = 300_000L;

    private WatchVehicleFetcher() {
    }

    /**
     * 拉取云端车况。无会话/无网络/云端未就绪/超时等任何失败均返回 null，
     * 调用方自行保留占位数据并提示。
     *
     * E5 语义刷新（2026-12-06，真机 vivo V2419A 13:00:44-13:00:56 日志确认）：
     * 业务码 29 = TSP 无车况缓存（车辆休眠时的正常状态，网络与 HTTP 200 正常）。
     * 车辆越静止这个码越常出现，旧实现把它当异常吞掉返回 null → 上层报
     * 「车况刷新失败」，车越静止报错越频繁。现在 code=29 在 fetch 层降级为
     * 「空结果」：返回全未知占位 VehicleStatus（[isNoDataResult] 可识别），
     * 经 CloudStatusBridge.toPatch 自然产出无字段更新的空 VehiclePatch，
     * 观察时间不推进、缓存不清空、调用方按「成功但无更新」处理。
     * WatchApiClient.business() 层保留原始错误码透出，其他调用方（如
     * CloudControlChannel 的控车轮询）不受影响。
     */
    public static VehicleStatus fetch(Context ctx) {
        return fetch(ctx, false);
    }

    /**
     * 注入测试替身客户端的车况拉取（仅测试用）：与 [fetch] 逻辑完全一致，
     * 只把「由 session 恢复出的真实 WatchApiClient」换为注入实例，轮询/唤醒/
     * 节流路径全部可断言。会话缺失/未就绪仍提前返回（不构造 client）。
     */
    static VehicleStatus fetchWithClient(Context ctx, WatchApiClient injected, boolean force) {
        try {
            // 仅测试入口：跳过 WatchChan 通道守卫。JVM 单测没有 native 加密库
            // （CryptoTool 加载失败 → ready=false），而 fake client 不走加解密；
            // 生产 [fetch] 的 WatchChan 守卫保持原样。
            String sessionRaw = com.dphonor.bydguard.watch.SecretPrefs.getStringDecrypted(
                    ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE), ctx, SESSION_KEY);
            if (sessionRaw == null || sessionRaw.trim().length() == 0) {
                Log.w("WatchVehicle", "无 ble_watch_session");
                return null;
            }
            JSONObject s = new JSONObject(sessionRaw);
            if (str(s, "sign_token").length() == 0 || str(s, "encry_token").length() == 0) {
                Log.w("WatchVehicle", "session 缺 token: sign=" + (str(s, "sign_token").length() > 0) + " enc=" + (str(s, "encry_token").length() > 0));
                return null;
            }

            WatchApiClient client = injected;
            String vin = str(s, "objective");
            if (vin.length() == 0) {
                vin = DEFAULT_VIN;
            }
            String version = str(s, "app_version");
            if (version.length() == 0) {
                version = WatchApiClient.WATCH_APP_VERSION;
            }
            String tbox = str(s, "tbox_version");
            String support = str(s, "support");

            JSONObject trigger = client.vehicleRealTimeRequest(vin, ENERGY_TYPE, version, tbox);
            String serial = trigger == null ? "" : trigger.optString("requestSerial", "");
            if (serial.length() == 0) {
                Log.w("WatchVehicle", "无 requestSerial，trigger=" + (trigger == null ? "null" : trigger.toString()));
                return null;
            }

            JSONObject data = pollRealtime(
                    client, vin, ENERGY_TYPE, tbox, serial, version, support, POLL_MAX, POLL_MS);
            boolean noData29 = (data == null) && round29Thrown;
            if (noData29) {
                long now = System.currentTimeMillis();
                if (!awakeThrottlePassed(ctx, now, force)) {
                    return noDataResult();
                }
                markAwakeAt(ctx, now);
                Log.i("WatchVehicle", "车况无数据→唤醒车机(force=" + force + ")");
                try {
                    client.remoteAwake(vin);
                } catch (Throwable awakeErr) {
                    Log.w("WatchVehicle", "唤醒请求失败(忽略): " + awakeErr.getMessage());
                    return noDataResult();
                }
                sleep(AWAKE_SETTLE_MS);
                JSONObject awakeData = pollRealtime(
                        client, vin, ENERGY_TYPE, tbox, serial, version, support,
                        AWAKE_POLL_MAX, POLL_MS);
                if (awakeData == null) {
                    Log.i("WatchVehicle", "唤醒后仍无车况数据(29/未就绪)");
                    return noDataResult();
                }
                Log.i("WatchVehicle", "唤醒后车况就绪");
                data = awakeData;
            }
            if (data == null) {
                // 轮询未就绪 = 车端在醒、TSP 缓存还没补上（过渡态，qinl WebBridge 按空壳退避
                // 处理：EMPTY_BACKOFF_STEP_MS=60s 起、×2 至 BACKOFF_MAX_MS=5min 封顶）。
                // 与 code=29 同语义：返回空占位（静默，不抛错），由上层退避接管。
                Log.i("WatchVehicle", "轮询未就绪，车辆醒但 TSP 缓存未就绪 → 空结果退避");
                return noDataResult();
            }
            VehicleStatus vs = parse(data);
            vs.setRawJson(data.toString());
            Log.i("WatchVehicle", "车况解析完成: " + vs);
            return vs;
        } catch (WatchApiError apiErr) {
            // 仅测试入口：业务码（如 9001）按生产语义原样上抛，供错误路径断言。
            throw apiErr;
        } catch (Throwable t) {
            Log.e("WatchVehicle", "fetch 异常", t);
            return null;
        }
    }

    /**
     * 带唤醒链路的车况拉取（对齐 qinl BydLocal 825-1240 官方「实时车况」机制）：
     * 首轮轮询 code=29（车 TBOX 休眠）→ 唤醒节流检查 → remoteAwakeRequest →
     * settle 2.5s → 再轮询最多 4 次，就绪即解析返回真实车况。
     *
     * @param force true=前台用户主动拉取（下拉刷新/动作后补拉/首页进前台首拉），
     *              用 30s 唤醒节流；false=静默/后台兜底，用 300s 节流
     *              （qinl BydLocal.java:886-891：force=30_000 / 其他=300_000）。
     */
    public static VehicleStatus fetch(Context ctx, boolean force) {
        try {
            WatchChan.init(ctx);
            if (!WatchChan.isReady()) {
                Log.w("WatchVehicle", "WatchChan 未就绪");
                return null;
            }
            // ROADMAP S1：session 读取走 SecretPrefs（旧明文自动迁移，密文解密）。
            String sessionRaw = com.dphonor.bydguard.watch.SecretPrefs.getStringDecrypted(
                    ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE), ctx, SESSION_KEY);
            if (sessionRaw == null || sessionRaw.trim().length() == 0) {
                Log.w("WatchVehicle", "无 ble_watch_session");
                return null;
            }
            JSONObject s = new JSONObject(sessionRaw);
            if (str(s, "sign_token").length() == 0 || str(s, "encry_token").length() == 0) {
                Log.w("WatchVehicle", "session 缺 token: sign=" + (str(s, "sign_token").length() > 0) + " enc=" + (str(s, "encry_token").length() > 0));
                return null;
            }

            WatchApiClient client = new WatchApiClient(str(s, "watch_imei"), null, null, null, null, 25);
            client.setSession(
                    str(s, "sign_token"),
                    str(s, "encry_token"),
                    str(s, "watch_imei"),
                    str(s, "app_channel"),
                    str(s, "identifier"),
                    str(s, "identifier_type"),
                    str(s, "objective"),
                    str(s, "vehicle_brand"),
                    longOrNull(s, "time_base"),
                    str(s, "app_version"),
                    str(s, "soft_type"),
                    str(s, "terminal_type"),
                    str(s, "pass_word"),
                    str(s, "support"));

            String vin = str(s, "objective");
            if (vin.length() == 0) {
                vin = DEFAULT_VIN;
            }
            String version = str(s, "app_version");
            if (version.length() == 0) {
                version = WatchApiClient.WATCH_APP_VERSION;
            }
            // 会话里没有 tbox_version 键时先试空串（qinl 的 tboxVersion 来自 session 或 getToken 响应）
            String tbox = str(s, "tbox_version");
            String support = str(s, "support");

            // 车辆基础信息（tboxVersion / autoType / energyType）只在车辆信息接口里，
            // 会话里通常没有；落盘一份，便于核对云控参数与服务端拒绝原因。
            try {
                JSONObject info = client.vehicleInfo();
                java.io.File dir = ctx.getExternalFilesDir(null);
                if (dir == null) dir = ctx.getFilesDir();
                java.io.FileWriter w = new java.io.FileWriter(
                        new java.io.File(dir, "vehicle_info.json"), false);
                w.write(info == null ? "{}" : info.toString());
                w.close();
                // 云控必须带真实的 tboxVersion / autoType，否则服务端无法路由（回 code=2 网络繁忙）。
                JSONObject basic = info == null ? null : info.optJSONObject("vehicleBasic");
                if (basic != null) {
                    String tboxV = str(basic, "tboxVersion");
                    String autoT = str(basic, "autoType");
                    String energyT = str(basic, "energyType");
                    if (!tboxV.isEmpty() || !autoT.isEmpty()) {
                        JSONObject session = new JSONObject(sessionRaw);
                        if (!tboxV.isEmpty()) session.put("tbox_version", tboxV);
                        if (!autoT.isEmpty()) session.put("auto_type", autoT);
                        if (!energyT.isEmpty()) session.put("energy_type", energyT);
                        // ROADMAP S1：回写 session 同口径加密。
                        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                                .putString("ble_watch_session",
                                        com.dphonor.bydguard.watch.SecretPrefs.encryptForStore(
                                                ctx, session.toString())).apply();
                    }
                }
            } catch (Throwable ignore) {
            }

            JSONObject trigger = client.vehicleRealTimeRequest(vin, ENERGY_TYPE, version, tbox);
            Log.i("WatchVehicle", "realtimeRequest 返回: " + (trigger == null ? "null" : trigger.toString().substring(0, Math.min(200, trigger.toString().length()))));
            String serial = trigger == null ? "" : trigger.optString("requestSerial", "");
            if (serial.length() == 0) {
                Log.w("WatchVehicle", "无 requestSerial，trigger=" + (trigger == null ? "null" : trigger.toString()));
                return null;
            }

            JSONObject data = pollRealtime(
                    client, vin, ENERGY_TYPE, tbox, serial, version, support, POLL_MAX, POLL_MS);
            boolean noData29 = (data == null) && round29Thrown;
            if (noData29) {
                // code=29 唤醒链路（qinl BydLocal.java:883-965 官方行为）：车休眠时不发
                // 唤醒就永远拿不到车况——先查节流（force=30s/后台=5min，qinl 30s/300s），
                // 通过 → remoteAwakeRequest（官方标准状态查询配套接口，非控车指令）→
                // settle 2.5s → 再轮询 4 次；仍无数据/节流未过/唤醒失败 → 空结果（静默语义）。
                long now = System.currentTimeMillis();
                if (!awakeThrottlePassed(ctx, now, force)) {
                    return noDataResult();
                }
                markAwakeAt(ctx, now);
                Log.i("WatchVehicle", "车况无数据→唤醒车机(force=" + force + ")");
                try {
                    client.remoteAwake(vin);
                } catch (Throwable awakeErr) {
                    // 唤醒失败（网络/业务错）不影响静默语义：吞掉返回空结果，
                    // 节流时间戳已写（本轮窗口内不再重复打扰）。
                    Log.w("WatchVehicle", "唤醒请求失败(忽略): " + awakeErr.getMessage());
                    return noDataResult();
                }
                sleep(AWAKE_SETTLE_MS);
                JSONObject awakeData = pollRealtime(
                        client, vin, ENERGY_TYPE, tbox, serial, version, support,
                        AWAKE_POLL_MAX, POLL_MS);
                if (awakeData == null) {
                    Log.i("WatchVehicle", "唤醒后仍无车况数据(29/未就绪)");
                    return noDataResult();
                }
                Log.i("WatchVehicle", "唤醒后车况就绪");
                data = awakeData;
            }
            if (data == null) {
                // 轮询未就绪 = 车端在醒、TSP 缓存还没补上（过渡态，qinl WebBridge 按空壳退避
                // 处理：EMPTY_BACKOFF_STEP_MS=60s 起、×2 至 BACKOFF_MAX_MS=5min 封顶）。
                // 与 code=29 同语义：返回空占位（静默，不抛错），由上层退避接管。
                Log.i("WatchVehicle", "轮询未就绪，车辆醒但 TSP 缓存未就绪 → 空结果退避");
                return noDataResult();
            }
            VehicleStatus vs = parse(data);
            vs.setRawJson(data.toString());
            Log.i("WatchVehicle", "原始报文: " + data.toString());
            Log.i("WatchVehicle", "车况解析完成: " + vs);
            // 车况原始报文落盘：用于核对 onlineStatus / updateTime / tboxVersion 等云端控车所需字段。
            try {
                java.io.File dir = ctx.getExternalFilesDir(null);
                if (dir == null) dir = ctx.getFilesDir();
                java.io.File f = new java.io.File(dir, "last_status.json");
                java.io.FileWriter w = new java.io.FileWriter(f, false);
                w.write(data.toString());
                w.close();
            } catch (Throwable ignore) {
            }
            return vs;
        } catch (Throwable t) {
            Log.e("WatchVehicle", "fetch 异常", t);
            return null;
        }
    }

    /**
     * 参数化轮询内核（首轮 6 次 / 唤醒后 4 次复用同一循环，qinl RT_POLL=6 与
     * BydLocal 二次 fetchRealtime pollTimes=4 的移植口径）。
     * 返回就绪数据；轮询中命中 code=29 → 结束返回 null（并置 [round29Thrown]）；
     * 其他业务码原样上抛（保持错误语义）。未就绪（不足轮次超时）也返回 null。
     */
    private static JSONObject pollRealtime(WatchApiClient client, String vin, String energyType,
                                           String tbox, String serial, String version, String support,
                                           int pollMax, long pollMs) {
        round29Thrown = false;
        for (int i = 0; i < pollMax; i++) {
            if (i > 0) {
                sleep(pollMs);
            }
            JSONObject r = null;
            try {
                r = client.vehicleRealTimeResult(vin, energyType, tbox, serial, version, support);
            } catch (WatchApiError e) {
                if (isNoDataError(e)) {
                    Log.i("WatchVehicle", "车况无数据(29)，车辆可能休眠");
                    round29Thrown = true;
                    return null;
                }
                throw e;
            }
            Log.i("WatchVehicle", "result[" + i + "] ready=" + isReadyRaw(r) + " resp=" + (r == null ? "null" : r.toString().substring(0, Math.min(300, r.toString().length()))));
            if (isReadyRaw(r)) {
                return r;
            }
        }
        return null;
    }

    /** 最近一轮 [pollRealtime] 是否命中 code=29（唤醒链路只在 29 时启动）。 */
    static volatile boolean round29Thrown = false;

    private static void markAwakeAt(Context ctx, long now) {
        SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        sp.edit().putLong(AWAKE_AT_KEY, now).apply();
        // force 声明已完成使命（唤醒已发生），清零避免旧 force 声明长期放宽静默档。
        sp.edit().remove(AWAKE_FORCE_AT_KEY).apply();
    }

    /**
     * 仅限单测：预置/清除唤醒节流时间戳（0=清除）。
     * 节流存储键 [AWAKE_AT_KEY] 与生产路径完全一致（存 prefs 跨进程重启保留）。
     */
    static void setAwakeAtForTest(Context ctx, long atMs) {
        SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        if (atMs <= 0L) {
            sp.edit().remove(AWAKE_AT_KEY).commit();
        } else {
            sp.edit().putLong(AWAKE_AT_KEY, atMs).commit();
        }
    }

    /** 仅限单测：读取当前节流时间戳（0=从未唤醒）。 */
    static long getAwakeAtForTest(Context ctx) {
        return ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getLong(AWAKE_AT_KEY, 0L);
    }

    /**
     * 调用方 force 口径（feat(wake)）：进程内显式 force 刷新（下拉/动作后补拉/首拉）
     * 调用本方法，使下一次 fetch(ctx, force=false)（CloudControlChannel 固定默认档）
     * 仍按 force=30s 窗口判定唤醒节流（qinl BydLocal.java:886-891）。
     * 实现：force 窗口判定 = 距上次唤醒 ≥30s 或距最近一次 force 声明 <30s。
     */
    public static void noteForceRefresh(Context ctx) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                .putLong(AWAKE_FORCE_AT_KEY, System.currentTimeMillis()).apply();
    }

    /** @return true=节流通过（force 档 / 背景档；或 30s 内有显式 force 声明放宽背景档）。 */
    private static boolean awakeThrottlePassed(Context ctx, long now, boolean force) {
        SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        long last = sp.getLong(AWAKE_AT_KEY, 0L);
        long gap = force ? AWAKE_FORCE_GAP_MS : AWAKE_MIN_GAP_MS;
        if (!force && last > 0L && now - last < AWAKE_MIN_GAP_MS) {
            // 静默档被调用方 force 声明放宽：30s 内有显式 force 刷新 → 按 force 档判定。
            long lastForce = sp.getLong(AWAKE_FORCE_AT_KEY, 0L);
            if (lastForce > 0L && now - lastForce < AWAKE_FORCE_GAP_MS) {
                return true;
            }
        }
        return last <= 0L || now - last >= gap;
    }

    // ---------------- 字段解析 ----------------

    /** code=29 哨兵值：TSP 无车况缓存（车辆休眠正常态）。 */
    public static final int NO_DATA_CODE = 29;

    /** WatchApiError 是否为 code=29（message 形如 "code=29 message=暂无车况数据"）。
     *  实现：取 "code=" 后连续数字段解析为整数比对；"code=29abc" 截断出 29 也会命中——
     *  现网错误 message 不会出现这种形态，宽容处理比误判丢语义更安全。 */
    static boolean isNoDataError(WatchApiError e) {
        if (e == null) return false;
        String m = e.getMessage();
        if (m == null) return false;
        int idx = m.indexOf("code=");
        if (idx < 0) return false;
        int start = idx + 5;
        int end = start;
        while (end < m.length() && Character.isDigit(m.charAt(end))) {
            end++;
        }
        if (end == start) return false;
        try {
            return Integer.parseInt(m.substring(start, end)) == NO_DATA_CODE;
        } catch (NumberFormatException ignored) {
            return false;
        }
    }
    /**
     * code=29 占位空结果：全字段未知（VehicleStatus 默认值即全 unknown），
     * 不写 updatedAt/serverSampleAt（观察时间不推进）。[isNoDataResult] 用
     * updatedAt==0 且无 rawJson 标记，上层（退避接线）据此识别「本轮无数据」。
     */
    static VehicleStatus noDataResult() {
        VehicleStatus v = new VehicleStatus();
        v.setUpdatedAt(0L);
        v.setServerSampleAt(0L);
        return v;
    }

    /** VehicleStatus 是否为 [noDataResult] 产出的占位（本轮拉取无数据，非错误）。 */
    public static boolean isNoDataResult(VehicleStatus v) {
        return v != null && v.getUpdatedAt() == 0L && v.getRawJson() == null;
    }

    /**
     * 把 P_RT_RES 解密后的 vehicleStatus JSON 解析成 [VehicleStatus]。
     * 纯静态、不绑 Context，供 JVM 回放测试直接喂真实 fixture 验证字段映射。
     * 字段名全部来自 qinl 原版逆向，不做任何猜测。
     */
    public static VehicleStatus parse(JSONObject o) {
        VehicleStatus v = new VehicleStatus();
        // v3.4：电量/油量/HEV 里程必须区分「真实为 0」与「字段缺失」。
        // 旧实现缺失时填 0，会让行程能耗出现 -18.3kWh/100km 之类的假差值。
        Double soc = numOrNull(o, "elecPercent");
        if (soc != null && soc >= 0 && soc <= 100) {
            v.setSoc(intOf(soc));
            v.setSocKnown(true);
        } else {
            v.setSoc(0);
            v.setSocKnown(false);
        }
        v.setRangeKm(intOf(num(o, "evEndurance")));
        v.setTotalKm(longOf(num(o, "totalMileage")));
        Double hev = numOrNull(o, "hevMileage");
        if (hev != null && hev >= 0) {
            v.setHevKm(intOf(hev));
            v.setHevKnown(true);
        } else {
            v.setHevKm(0);
            v.setHevKnown(false);
        }

        float[] tire = new float[4];
        tire[0] = floatOf(num(o, "leftFrontTirepressure"));
        tire[1] = floatOf(num(o, "rightFrontTirepressure"));
        tire[2] = floatOf(num(o, "leftRearTirepressure"));
        tire[3] = floatOf(num(o, "rightRearTirepressure"));
        v.setTirePressure4(tire);

        int[] tireTemp = new int[4];
        tireTemp[0] = intOf(num(o, "leftFrontTireTemp"));
        tireTemp[1] = intOf(num(o, "rightFrontTireTemp"));
        tireTemp[2] = intOf(num(o, "leftRearTireTemp"));
        tireTemp[3] = intOf(num(o, "rightRearTireTemp"));
        v.setTireTemp4(tireTemp);

        // 车门锁：四门锁字段全部存在且为 1/2 才认为“已知”；2=锁上。
        // 旧 allEq2 在字段缺失时返回 false，会被当成“未锁”；这里补 known 标志，供锁车 fail-closed。
        String[] lockKeys = {"leftFrontDoorLock", "rightFrontDoorLock", "leftRearDoorLock", "rightRearDoorLock"};
        boolean lockKnown = true;
        boolean allLocked = true;
        for (String k : lockKeys) {
            Integer x = intOrNull(o, k);
            if (x == null || (x != 1 && x != 2)) {
                lockKnown = false;
            } else if (x != 2) {
                allLocked = false;
            }
        }
        v.setDoorLocked(lockKnown && allLocked);
        v.setDoorLockKnown(lockKnown);

        // 车门开合：云端 leftFrontDoor/rightFrontDoor/leftRearDoor/rightRearDoor，==1 为开。
        // 四扇必须全部已知；任一缺失/非法值 → 未知（锁车 fail-closed）。
        String[] doorKeys = {"leftFrontDoor", "rightFrontDoor", "leftRearDoor", "rightRearDoor"};
        boolean doorKnown = true;
        boolean doorOpen = false;
        for (String k : doorKeys) {
            Integer x = intOrNull(o, k);
            if (x == null || (x != 1 && x != 2)) {
                doorKnown = false;
            } else if (x == 1) {
                doorOpen = true;
            }
        }
        v.setDoorOpen(doorOpen);
        v.setDoorOpenKnown(doorKnown);

        // 主驾门单独解析：只用于 presence 的“上车/下车”边沿，不替代四门安全门控。
        Integer driverDoor = intOrNull(o, "leftFrontDoor");
        if (driverDoor != null && (driverDoor == 1 || driverDoor == 2)) {
            v.setDriverDoorOpen(driverDoor == 1);
        } else {
            v.setDriverDoorKnown(false);
        }
        Integer driverLock = intOrNull(o, "leftFrontDoorLock");
        if (driverLock != null && (driverLock == 1 || driverLock == 2)) {
            v.setDriverDoorLocked(driverLock == 2);
        } else {
            v.setDriverDoorLockKnown(false);
        }

        // 车窗三态编码（qinl app.js:1328 逆向确认）：2=开，1/-1=关，其他（0/缺失）=未知。
        // 四窗必须全部已知才认为“车窗已确认”；任一缺失 → 未知（锁车 fail-closed）。
        String[] windowKeys = {"leftFrontWindow", "rightFrontWindow", "leftRearWindow", "rightRearWindow"};
        boolean windowKnown = true;
        boolean anyWindowOpen = false;
        for (String k : windowKeys) {
            Integer x = intOrNull(o, k);
            if (x == null || (x != 1 && x != -1 && x != 2)) {
                windowKnown = false;
            } else if (x == 2) {
                anyWindowOpen = true;
            }
        }
        v.setWindowClosed(windowKnown && !anyWindowOpen);
        v.setWindowKnown(windowKnown);

        // 天窗：qinl 归一化语义 skylight=false 才是“已开启”、true 是“已关闭”
        // （原车字段 0=开、1=关）。缺字段/非法值必须显示未知，不能默认“已关”。
        Integer skylight = intOrNull(o, "skylight");
        if (skylight != null && (skylight == 0 || skylight == 1)) {
            v.setSkylightOpen(skylight == 0);
            v.setSkylightKnown(true);
        } else {
            v.setSkylightOpen(false);
            v.setSkylightKnown(false);
        }

        // 后备箱：云端 trunkLid==1 为开（vehicle_data_pipeline.md）；缺字段=未知，不猜“已关”。
        Integer trunkLid = intOrNull(o, "trunkLid");
        if (trunkLid != null) {
            v.setTrunkOpen(trunkLid == 1);
        } else {
            v.setTrunkOpen(false);
            v.setTrunkKnown(false);
        }

        // 前机盖：云端/车况帧 doorFrontEngine；1=开、2=关，缺字段=未知。
        Integer hood = firstInt(o, "doorFrontEngine", "frontEngineHood", "engineHood", "hood");
        if (hood != null && (hood == 1 || hood == 2)) {
            v.setHoodOpen(hood == 1);
        } else {
            v.setHoodOpen(false);
            v.setHoodKnown(false);
        }

        // 车速：云端 speed（km/h）。0 是合法值；缺字段保持 unknown，绝不用 0 冒充。
        Double speed = firstNum(o, "speed", "speedKmh", "vehicleSpeed");
        if (speed == null) {
            speed = deepNum(o, "speed");
        }
        if (speed != null) {
            v.setSpeedKmh(speed.floatValue());
        } else {
            v.setSpeedKnown(false);
        }

        // 油量 / 燃油续航 / 平均能耗（2026-11-21 真机报文实证：oilPercent=43、oilEndurance=610）。
        Double oil = numOrNull(o, "oilPercent");
        if (oil != null && oil >= 0 && oil <= 100) {
            v.setFuelPercent(intOf(oil));
            v.setFuelKnown(true);
        } else {
            v.setFuelPercent(0);
            v.setFuelKnown(false);
        }
        v.setFuelRangeKm(intOf(num(o, "oilEndurance")));
        String cons = str(o, "totalConsumption");
        if (cons.length() == 0) {
            cons = str(o, "energyConsumption");
        }
        v.setConsumption(cons);

        // 电源/档位：文档口径 powerGear==3 上电、==1 熄火（不是 P/R/N/D）。
        // 保留 powerGear 文本给旧 UI/TripRecorder，同时把 engineOn 独立解析出来供门控使用。
        Integer powerGear = intOrNull(o, "powerGear");
        if (powerGear != null) {
            v.setPowerGear(gearText(powerGear));
            // v2.5：powerGear 是整车电源态（3=上电 / 1=下电），与发动机 engineStatus 无关。
            if (powerGear == 3) {
                v.setPoweredOn(true);
            } else if (powerGear == 1) {
                v.setPoweredOn(false);
            } else {
                v.setPoweredKnown(false);
            }
        } else {
            v.setPowerGear("--");
            v.setPoweredKnown(false);
        }

        // 上电状态：显式 engine_on/engineOn 优先；其次 engineStatus/powerState 等 1/0；
        // 最后按文档用 powerGear 3=上电、1=熄火推导。都没有则保持未知。
        Boolean engineOn = boolOrNull(o, "engine_on");
        if (engineOn == null) {
            engineOn = boolOrNull(o, "engineOn");
        }
        if (engineOn == null) {
            Integer es = firstInt(o, "engineStatus", "powerState", "isStart", "engineStart");
            if (es != null && (es == 0 || es == 1)) {
                engineOn = es == 1;
            }
        }
        if (engineOn == null && powerGear != null) {
            if (powerGear == 3) {
                engineOn = true;
            } else if (powerGear == 1) {
                engineOn = false;
            }
        }
        if (engineOn != null) {
            v.setEngineOn(engineOn);
        } else {
            v.setEngineKnown(false);
        }

        // 档位：优先显式 gear/gearPosition；power_gear 仅在确有序号时按 1..4 映射。
        // 没有真实档位就保持未知，绝不把 powerGear(3=上电) 当成 N 档。
        String gear = firstStr(o, "gear", "gearPosition", "gear_position", "shiftPosition");
        if (gear.length() == 0) {
            Integer gearCode = firstInt(o, "gearCode", "gear_code");
            if (gearCode == null) {
                // 云端的 power_gear 若存在，按 1..4 档位码解释；powerGear 是电源态，二者不混用。
                gearCode = intOrNull(o, "power_gear");
            }
            if (gearCode != null && gearCode >= 1 && gearCode <= 4) {
                gear = gearCodeText(gearCode);
            }
        }
        if (gear.length() > 0) {
            v.setGear(gear);
            // 只把 P/R/N/D 视为已知；其他文本不得当成有效档位。
            String g = v.getGear();
            v.setGearKnown("P".equals(g) || "R".equals(g) || "N".equals(g) || "D".equals(g));
        } else {
            v.setGearKnown(false);
        }

        // 充电三态：枪=0 → 明确未充电；chargeState==1 → 明确充电中；
        // chargeState=15 等未文档化值保持未知（chargeKnown=false），不猜成“未充电”。
        Integer chargeState = intOrNull(o, "chargeState");
        Integer gunState = firstInt(o, "chargeGunConnectStatus", "chargeGunConnectStatusRaw");
        boolean chargeKnown = false;
        boolean charging = false;
        if (gunState != null && gunState == 0) {
            charging = false;
            chargeKnown = true;
        } else if (chargeState != null && chargeState == 1) {
            charging = true;
            chargeKnown = true;
        }
        v.setCharging(charging);
        v.setChargeKnown(chargeKnown);
        v.setChargeGun(gunState != null && gunState == 1);

        // 充电功率：优先 chargingPower，回退 rate；<=0 / -999 哨兵 → 0（未知）。
        Double power = numOrNull(o, "chargingPower");
        if (power == null) {
            power = numOrNull(o, "rate");
        }
        v.setChargeRate(power != null && power > 0.0d ? power.floatValue() : 0f);

        int leftH = intOf(num(o, "remainingHours"));
        int leftM = intOf(num(o, "remainingMinutes"));
        v.setChargeLeftMin(leftH >= 0 && leftM >= 0 ? leftH * 60 + leftM : (leftM > 0 ? leftM : 0));

        v.setAcOn(acOnOf(o));
        // 温度 known 只看字段是否存在：0℃ 是合法值，缺失时值 0 且 known=false。
        if (o.has("tempInCar") && !o.isNull("tempInCar")) {
            v.setInCarTemp(intOf(num(o, "tempInCar")));
            v.setInCarTempKnown(true);
        } else {
            v.setInCarTemp(0);
            v.setInCarTempKnown(false);
        }
        if (o.has("tempOutCar") && !o.isNull("tempOutCar")) {
            v.setOutCarTemp(intOf(num(o, "tempOutCar")));
            v.setOutCarTempKnown(true);
        } else {
            v.setOutCarTemp(0);
            v.setOutCarTempKnown(false);
        }
        v.setAcSetTemp(intOf(num(o, "mainSettingTemp")));

        v.setWarnings(warningsOf(o));

        // E5 onlineStatus 三值映射（2026-12-06）：
        //  -1（任一字段）→ online=false 已知（车辆离线，真机 vivo V2419A 实证）；
        //  onlineStatus 0/1 或 onlineState 1 → online=true 已知
        //  （0=在线：任务口径与 qinl online==1 等价一致；1=在线：2026-11-29 真机标定
        //   fixture cloud_status_raw.json 回放测试断言背书）；
        //  其他值/缺字段 → unknown（known=false），绝不猜。
        // 必须用 intOrNull 区分「缺字段」与 0：缺失时不能读成 0=在线。
        Integer onlineStateN = intOrNull(o, "onlineState");
        Integer onlineStatusN = intOrNull(o, "onlineStatus");
        boolean onlineKnown = false;
        boolean online = false;
        if ((onlineStateN != null && onlineStateN == -1)
                || (onlineStatusN != null && onlineStatusN == -1)) {
            online = false;
            onlineKnown = true;
        } else if ((onlineStateN != null && onlineStateN == 1)
                || (onlineStatusN != null && (onlineStatusN == 0 || onlineStatusN == 1))) {
            online = true;
            onlineKnown = true;
        }
        v.setOnline(online);
        v.setOnlineKnown(onlineKnown);

        v.setPosition(positionOf(o));
        // 车况新鲜度基准：场景守卫据此判断“车速/档位/门窗”是否可用于自动动作。
        v.setUpdatedAt(System.currentTimeMillis());
        // v4：0x09 停放证明要求样本时间；本机解析时间不能代替服务端/车端时间。
        v.setServerSampleAt(serverSampleAtOf(o));
        return v;
    }

    /** isReadyRaw 判据：任一胎压 > 0 或 enduranceMileage > 0；onlineState == -1 视为离线壳。 */
    private static boolean isReadyRaw(JSONObject o) {
        if (o == null) {
            return false;
        }
        if (intOf(num(o, "onlineState")) == -1) {
            return false;
        }
        if (num(o, "leftFrontTirepressure") > 0.0d
                || num(o, "rightFrontTirepressure") > 0.0d
                || num(o, "leftRearTirepressure") > 0.0d
                || num(o, "rightRearTirepressure") > 0.0d) {
            return true;
        }
        return num(o, "enduranceMileage") > 0.0d;
    }

    private static String gearText(int g) {
        switch (g) {
            case 1:
                return "P";
            case 2:
                return "R";
            case 3:
                return "N";
            case 4:
                return "D";
            default:
                return g > 0 ? String.valueOf(g) : "--";
        }
    }

    /** 档位码 1..4 -> P/R/N/D；其他返回空串（未知，不猜）。 */
    private static String gearCodeText(int g) {
        return (g >= 1 && g <= 4) ? gearText(g) : "";
    }

    private static boolean acOnOf(JSONObject o) {
        for (String k : new String[]{"acSwitch", "ac_switch", "airRunState"}) {
            int v = intOf(num(o, k));
            if (v != 0) {
                return v != 2;
            }
        }
        return false;
    }

    private static String warningsOf(JSONObject o) {
        String[][] table = {
                {"abs", "ABS"},
                {"svs", "SVS"},
                {"srs", "气囊"},
                {"eps", "转向助力"},
                {"esp", "ESP"},
                {"brakingSystem", "制动系统"},
                {"steeringSystem", "转向系统"},
                {"oilPressureSystem", "机油压力"},
                {"chargingSystem", "充电系统"},
                {"powerSystem", "动力系统"}};
        StringBuilder sb = new StringBuilder();
        for (String[] pair : table) {
            int v = intOf(num(o, pair[0]));
            if (v > 0) {
                if (sb.length() > 0) {
                    sb.append(' ');
                }
                sb.append(pair[1]);
            }
        }
        return sb.length() == 0 ? "无告警" : sb.toString();
    }

    private static String positionOf(JSONObject o) {
        String lat = str(o, "latitude");
        String lng = str(o, "longitude");
        if (lat.length() == 0) {
            lat = deepStr(o, new String[]{"latitude"});
        }
        if (lng.length() == 0) {
            lng = deepStr(o, new String[]{"longitude"});
        }
        if (lat.length() > 0 && lng.length() > 0) {
            return lat + ", " + lng;
        }
        return "位置未知";
    }

    // ---------------- deep 抽取 / 数字工具 ----------------

    private static String deepStr(Object obj, String[] keys) {
        LinkedHashSet<String> found = new LinkedHashSet<String>();
        walk(keys, found, obj, 0);
        Iterator<String> it = found.iterator();
        return it.hasNext() ? it.next() : "";
    }

    private static void walk(String[] keys, LinkedHashSet<String> found, Object obj, int depth) {
        if (obj == null || depth > 6) {
            return;
        }
        if (obj instanceof JSONObject) {
            JSONObject jo = (JSONObject) obj;
            for (String k : keys) {
                String v = jo.optString(k, "");
                if (v.length() > 0 && !"null".equals(v) && !"0".equals(v)) {
                    found.add(v);
                }
            }
            Iterator<String> it = jo.keys();
            while (it.hasNext()) {
                walk(keys, found, jo.opt(it.next()), depth + 1);
            }
        } else if (obj instanceof JSONArray) {
            JSONArray arr = (JSONArray) obj;
            for (int i = 0; i < arr.length(); i++) {
                walk(keys, found, arr.opt(i), depth + 1);
            }
        }
    }

    private static double num(JSONObject o, String k) {
        Double v = numOrNull(o, k);
        return v == null ? 0.0d : v;
    }

    /** 缺失/null/非数字返回 null；0 是合法值（车速 0 不能当未知）。 */
    private static Double numOrNull(JSONObject o, String k) {
        if (o == null || k == null || !o.has(k) || o.isNull(k)) {
            return null;
        }
        Object v = o.opt(k);
        if (v instanceof Number) {
            double d = ((Number) v).doubleValue();
            return Double.isNaN(d) ? null : d;
        }
        if (v == null) {
            return null;
        }
        try {
            String s = v.toString().trim();
            if (s.length() == 0 || "null".equalsIgnoreCase(s)) {
                return null;
            }
            return Double.parseDouble(s);
        } catch (Exception e) {
            return null;
        }
    }

    private static Double firstNum(JSONObject o, String... keys) {
        for (String k : keys) {
            Double v = numOrNull(o, k);
            if (v != null) {
                return v;
            }
        }
        return null;
    }

    private static Integer intOrNull(JSONObject o, String k) {
        Double d = numOrNull(o, k);
        return d == null ? null : (int) Math.round(d);
    }

    private static Integer firstInt(JSONObject o, String... keys) {
        for (String k : keys) {
            Integer v = intOrNull(o, k);
            if (v != null) {
                return v;
            }
        }
        return null;
    }

    private static String firstStr(JSONObject o, String... keys) {
        for (String k : keys) {
            String v = str(o, k);
            if (v.length() > 0 && !"null".equalsIgnoreCase(v)) {
                return v;
            }
        }
        return "";
    }

    /** 布尔解析：支持 true/false、1/0、"true"/"false"；其他返回 null（未知）。 */
    private static Boolean boolOrNull(JSONObject o, String k) {
        if (o == null || k == null || !o.has(k) || o.isNull(k)) {
            return null;
        }
        Object v = o.opt(k);
        if (v instanceof Boolean) {
            return (Boolean) v;
        }
        if (v instanceof Number) {
            int n = ((Number) v).intValue();
            if (n == 1) return Boolean.TRUE;
            if (n == 0) return Boolean.FALSE;
            return null;
        }
        String s = v == null ? "" : v.toString().trim();
        if ("true".equalsIgnoreCase(s) || "1".equals(s)) return Boolean.TRUE;
        if ("false".equalsIgnoreCase(s) || "0".equals(s)) return Boolean.FALSE;
        return null;
    }

    /** 在嵌套 JSON 中找指定键的数值（最深 6 层）；找不到返回 null。 */
    private static Double deepNum(JSONObject o, String key) {
        return deepNum(o, key, 0);
    }

    private static Double deepNum(Object obj, String key, int depth) {
        if (obj == null || depth > 6) {
            return null;
        }
        if (obj instanceof JSONObject) {
            JSONObject jo = (JSONObject) obj;
            Double direct = numOrNull(jo, key);
            if (direct != null) {
                return direct;
            }
            Iterator<String> it = jo.keys();
            while (it.hasNext()) {
                Double v = deepNum(jo.opt(it.next()), key, depth + 1);
                if (v != null) {
                    return v;
                }
            }
        } else if (obj instanceof JSONArray) {
            JSONArray arr = (JSONArray) obj;
            for (int i = 0; i < arr.length(); i++) {
                Double v = deepNum(arr.opt(i), key, depth + 1);
                if (v != null) {
                    return v;
                }
            }
        }
        return null;
    }

    private static String str(JSONObject o, String k) {
        if (o == null) {
            return "";
        }
        String v = o.optString(k, "");
        return v == null ? "" : v.trim();
    }

    private static Long longOrNull(JSONObject o, String k) {
        if (o == null || k == null || !o.has(k)) {
            return null;
        }
        Object v = o.opt(k);
        if (v == null || v == JSONObject.NULL) {
            return null;
        }
        if (v instanceof Number) {
            return ((Number) v).longValue();
        }
        String s = v.toString().trim();
        if (s.length() == 0 || "null".equalsIgnoreCase(s)) {
            return null;
        }
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException ignored) {
            // 某些后端把时间戳序列化成 "1764000000.0"；整数部分仍在 double 精确范围内。
            try {
                return (long) Double.parseDouble(s);
            } catch (NumberFormatException ignoredAgain) {
                return null;
            }
        }
    }

    /**
     * v4：尝试解析云端/车端样本时间（毫秒）。不同接口字段名不统一；找不到就返回 0，
     * 绝不回退到 System.currentTimeMillis()，也不用会话里的 time_base（那是 API 会话/签名时间）。
     * 秒级时间戳自动换算为毫秒。
     */
    private static long serverSampleAtOf(JSONObject o) {
        if (o == null) return 0L;
        Long v = firstLong(o,
                "dataTime", "data_time", "collectTime", "collect_time",
                "sampleTime", "sample_time", "reportTime", "report_time",
                "updateTime", "update_time", "timestamp", "time");
        return normalizeServerSampleAt(v == null ? 0L : v);
    }

    /**
     * 0 保持 0（未知）；秒级转毫秒；毫秒级原样返回。
     * 包级可见，便于单测直接/反射验证 0/秒/毫秒三种输入。
     */
    static long normalizeServerSampleAt(long raw) {
        if (raw <= 0L) return 0L;
        return raw < SECONDS_TO_MILLIS_THRESHOLD ? raw * 1000L : raw;
    }

    private static Long firstLong(JSONObject o, String... keys) {
        for (String k : keys) {
            Long v = longOrNull(o, k);
            if (v != null && v > 0L) return v;
        }
        return null;
    }

    private static int intOf(double d) {
        if (Double.isNaN(d) || d < 0.0d) {
            return 0;
        }
        return (int) Math.round(d);
    }

    private static long longOf(double d) {
        if (Double.isNaN(d) || d < 0.0d) {
            return 0L;
        }
        return Math.round(d);
    }

    private static float floatOf(double d) {
        if (Double.isNaN(d) || d <= 0.0d) {
            return 0f;
        }
        return (float) d;
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
        }
    }
}
