package com.dphonor.bydguard.watch;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.dphonor.bydguard.VehicleStatus;

import org.json.JSONObject;

import java.util.Locale;
import java.util.UUID;

/**
 * Watch 云端控车（锁车 / 解锁 / 上下电 / 空调 / 车窗 / 尾门 / 闪灯 / 寻车）。
 *
 * 协议来自 qinl 的 WatchApiClient.remoteControl：
 *   POST watch/control/rc/remoteControl
 *   commandType = LOCKDOOR / OPENDOOR / VPDREMOTEPOWER / OPENTRUNK / CLOSETRUNK /
 *                 FLASHLIGHTNOWHISTLE / FINDCAR / RUNENGINENODRIVE / OPENAIR /
 *                 CLOSEAIR / DOWNWINDOW / CLOSEWINDOW
 *   commandPwd  = 扫码授权会话里的 pass_word
 * 然后轮询 watch/control/rc/remoteControlResult，controlState==2 视为车端执行成功。
 *
 * 语义提醒：
 *   1. 扫码通道的 CLOSEAIR 只关空调，不是整车下电；不要拿它冒充熄火。
 *   2. CMD_POWER_OFF（VPDREMOTEPOWER）才是下电指令，但实车尚未确认是否真正
 *      切断高压/熄火，调用方必须按“已发送 / 未确认”处理，不能直接回报成功。
 *
 * 注意：这是兜底链路，只在 BLE 断联时使用；正常控车仍走 BLE 直连。
 */
public final class CloudControl {

    private static final String TAG = "CloudControl";
    private static final String PREF = "guard";
    private static final String SESSION_KEY = "ble_watch_session";
    private static final Object LOCK = new Object();

    public static final String CMD_LOCK = "LOCKDOOR";
    public static final String CMD_UNLOCK = "OPENDOOR";
    /**
     * 整车下电指令。实车尚未确认是否真正熄火/断高压，
     * 调用方必须按“已发送 / 未确认”处理。
     */
    public static final String CMD_POWER_OFF = "VPDREMOTEPOWER";
    /** qinl WatchCloud：windows -> CLOSEWINDOW，云端关四窗（是否带天窗由车端决定）。 */
    public static final String CMD_CLOSE_WINDOWS = "CLOSEWINDOW";

    /** 开后备箱（扫码通道）。 */
    public static final String CMD_OPEN_TRUNK = "OPENTRUNK";
    /** 关后备箱（扫码通道）。 */
    public static final String CMD_CLOSE_TRUNK = "CLOSETRUNK";
    /** 闪灯（不鸣笛）。 */
    public static final String CMD_FLASH = "FLASHLIGHTNOWHISTLE";
    /** 寻车。 */
    public static final String CMD_FIND = "FINDCAR";
    /** 启动发动机（不可行驶模式，RUNENGINENODRIVE）。 */
    public static final String CMD_START = "RUNENGINENODRIVE";
    /** 开空调；温度/时长参数需另走带 payload 的通道。 */
    public static final String CMD_AC_ON = "OPENAIR";
    /**
     * 关空调。注意：扫码通道的 CLOSEAIR 只关空调，不是整车下电；
     * 真正的下电请用 {@link #CMD_POWER_OFF}。
     */
    public static final String CMD_AC_OFF = "CLOSEAIR";
    /** 车窗透气（开一条缝），由车端决定具体开度。 */
    public static final String CMD_AIR_VENT = "DOWNWINDOW";

    private CloudControl() {
    }

    public static final class Result {
        public final boolean sent;
        public final boolean ok;
        public final boolean pending;
        public final String command;
        public final String serial;
        public final int controlState;
        public final String message;

        Result(boolean sent, boolean ok, boolean pending, String command, String serial,
               int controlState, String message) {
            this.sent = sent;
            this.ok = ok;
            this.pending = pending;
            this.command = command;
            this.serial = serial;
            this.controlState = controlState;
            this.message = message == null ? "" : message;
        }

        public String brief() {
            if (ok) return "云端已确认执行";
            if (pending) return "云端已受理，但还没等到车端终态";
            if (!sent) return "云端指令未发出：" + message;
            return "云端指令失败：" + message;
        }
    }

    /** 与云控串行拉车况，避免同一 watch 会话并发请求。 */
    public static VehicleStatus fetchStatus(Context ctx) {
        synchronized (LOCK) {
            return WatchVehicleFetcher.fetch(ctx);
        }
    }

    /** 云端锁车。 */
    public static Result lock(Context ctx) {
        return send(ctx, CMD_LOCK);
    }

    /** 云端解锁。 */
    public static Result unlock(Context ctx) {
        return send(ctx, CMD_UNLOCK);
    }

    /** 云端熄火/下电。 */
    public static Result powerOff(Context ctx) {
        return send(ctx, CMD_POWER_OFF);
    }

    /** 云端关窗（锁车兜底用）。 */
    public static Result closeWindows(Context ctx) {
        return send(ctx, CMD_CLOSE_WINDOWS);
    }

    /** 云端开后备箱。 */
    public static Result openTrunk(Context ctx) {
        return send(ctx, CMD_OPEN_TRUNK);
    }

    /** 云端关后备箱。 */
    public static Result closeTrunk(Context ctx) {
        return send(ctx, CMD_CLOSE_TRUNK);
    }

    /** 云端闪灯（不鸣笛）。 */
    public static Result flash(Context ctx) {
        return send(ctx, CMD_FLASH);
    }

    /** 云端寻车。 */
    public static Result find(Context ctx) {
        return send(ctx, CMD_FIND);
    }

    /** 云端启动（RUNENGINENODRIVE，不可行驶模式）。 */
    public static Result start(Context ctx) {
        return send(ctx, CMD_START);
    }

    /** 云端开空调。带温度/时长请走带 payload 的通道。 */
    public static Result acOn(Context ctx) {
        return send(ctx, CMD_AC_ON);
    }

    /** 云端关空调。只关空调，不代表整车下电。 */
    public static Result acOff(Context ctx) {
        return send(ctx, CMD_AC_OFF);
    }

    /** 云端车窗透气（DOWNWINDOW）。 */
    public static Result airVent(Context ctx) {
        return send(ctx, CMD_AIR_VENT);
    }

    public static Result send(Context ctx, String commandType) {
        return send(ctx, commandType, "{}");
    }

    /**
     * 带控制参数的云控下发（如空调 5 键集）。流程与 {@link #send(Context, String)} 完全一致，
     * 仅 controlParamsMap 可变；其余入口请走无参重载（保持 "{}"）。
     */
    public static Result send(Context ctx, String commandType, String controlParamsMap) {
        synchronized (LOCK) {
            String serial = UUID.randomUUID().toString().replace("-", "").toUpperCase(Locale.ROOT);
            try {
                WatchChan.init(ctx);
                if (!WatchChan.isReady()) {
                    return new Result(false, false, false, commandType, serial, -1,
                            "云端通道未就绪（网络或授权异常）");
                }
                SharedPreferences p = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
                // ROADMAP S1：session 读取走 SecretPrefs（旧明文自动迁移，密文解密）。
                String raw = SecretPrefs.getStringDecrypted(p, ctx, SESSION_KEY);
                if (raw == null || raw.trim().isEmpty()) {
                    return new Result(false, false, false, commandType, serial, -1,
                            "没有云端授权会话，请重新扫码授权");
                }
                JSONObject s = new JSONObject(raw);
                String vin = str(s, "objective");
                String sign = str(s, "sign_token");
                String enc = str(s, "encry_token");
                String pwd = str(s, "pass_word");
                String imei = str(s, "watch_imei");
                if (vin.isEmpty() || sign.isEmpty() || enc.isEmpty() || imei.isEmpty()) {
                    return new Result(false, false, false, commandType, serial, -1,
                            "云端授权信息不完整，请重新扫码授权");
                }
                if (pwd.isEmpty()) {
                    return new Result(false, false, false, commandType, serial, -1,
                            "授权里没有云控口令（passWord），请重新扫码授权");
                }

                String tbox = str(s, "tbox_version");
                // 与原版 basicOf 一致：会话里没有 tbox_version 时按 "1" 发。
                if (tbox.isEmpty()) tbox = "1";
                String version = str(s, "app_version");
                if (version.isEmpty()) version = WatchApiClient.WATCH_APP_VERSION;
                // qinl 在拿不到 autoType 时传空串（不是 "0"），这里保持一致。
                String autoType = str(s, "auto_type");

                WatchApiClient client = new WatchApiClient(imei, null, null, null, null, 10);
                client.setSession(sign, enc, imei,
                        str(s, "app_channel"), str(s, "identifier"), str(s, "identifier_type"),
                        vin, str(s, "vehicle_brand"), longOrNull(s, "time_base"),
                        version, str(s, "soft_type"), str(s, "terminal_type"), pwd,
                        str(s, "support"));

                // 原版控车前会先 POST watch/control/rc/remoteAwakeRequest 唤醒 T-Box；
                // 不唤醒直接发指令，车机常回 code=2「网络繁忙，请稍后再试」（实机已复现）。
                boolean awake = false;
                String wakeText;
                try {
                    JSONObject wake = client.remoteAwake(vin);
                    awake = true;
                    wakeText = "ok " + truncate(wake == null ? "null" : wake.toString(), 200);
                } catch (Throwable t) {
                    wakeText = "fail " + (t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage());
                }
                diag(ctx, commandType + " wake=" + wakeText
                        + " tbox=" + tbox + " autoType=" + autoType + " version=" + version);
                if (awake) sleep(400L);

                JSONObject first;
                try {
                    first = client.remoteControl(
                            vin, tbox, serial, autoType, pwd, commandType, controlParamsMap, version, "0");
                    diag(ctx, commandType + " control=" + truncate(first.toString(), 240)
                            + " inner=" + WatchApiClient.lastInner);
                } catch (Throwable t) {
                    diag(ctx, commandType + " controlErr=" + t.getMessage());
                    if (!looksBusy(t)) throw t;
                    // 仍然“网络繁忙”：再等一轮唤醒后重试一次，避免刚唤醒 T-Box 还没上线。
                    Log.w(TAG, "云控被拒（" + t.getMessage() + "），唤醒后重试一次");
                    String retryWake;
                    try {
                        JSONObject w = client.remoteAwake(vin);
                        retryWake = "ok " + truncate(w == null ? "null" : w.toString(), 160);
                    } catch (Throwable t2) {
                        retryWake = "fail " + t2.getMessage();
                    }
                    diag(ctx, commandType + " retryWake=" + retryWake);
                    sleep(1200L);
                    first = client.remoteControl(
                            vin, tbox, serial, autoType, pwd, commandType, controlParamsMap, version, "0");
                    diag(ctx, commandType + " retryControl=" + truncate(first.toString(), 240));
                }
                String respSerial = first.optString("requestSerial", "");
                if (respSerial.isEmpty()) respSerial = first.optString("uuid", "");
                if (respSerial.isEmpty()) respSerial = first.optString("identifier", "");
                if (respSerial.length() > 0) serial = respSerial;
                Log.i(TAG, "云控已发送 " + commandType + " serial=" + serial
                        + " tbox=" + tbox + " autoType=" + autoType
                        + " resp=" + truncate(first.toString(), 240));

                int lastState = -1;
                String lastMsg = "";
                String lastPollErr = "";
                // 原版 CTRL_POLL=10 × 1500ms；这里先密后疏，终态一到立即返回，
                // 既保持同样的轮询语义，又把常见路径压到 1s 内、最坏约 5s。
                long[] gaps = {0L, 500L, 600L, 700L, 800L, 900L, 1000L, 1000L};
                for (int i = 0; i < gaps.length; i++) {
                    if (gaps[i] > 0L) sleep(gaps[i]);
                    JSONObject r;
                    try {
                        r = client.remoteControlResult(vin, tbox, serial, commandType, version, "0");
                    } catch (Throwable t) {
                        // 结果服务会在指令执行期间偶发“网络繁忙”。这不能当成“指令未发出”：
                        // 指令已经受理（remoteControl 返回 code=0），这里继续轮询即可。
                        lastPollErr = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
                        diag(ctx, commandType + " pollErr[" + i + "]=" + lastPollErr);
                        continue;
                    }
                    lastState = r.optInt("controlState", -1);
                    int res = r.optInt("res", -1);
                    lastMsg = firstNonEmpty(r.optString("message", ""), r.optString("msg", ""));
                    diag(ctx, commandType + " poll[" + i + "] state=" + lastState
                            + " res=" + res + " msg=" + lastMsg);
                    if (lastState == 2 || res == 1) {
                        return new Result(true, true, false, commandType, serial, lastState,
                                lastMsg);
                    }
                    if (lastState > 2) {
                        return new Result(true, false, false, commandType, serial, lastState,
                                lastMsg.isEmpty() ? ("controlState=" + lastState) : lastMsg);
                    }
                }
                if (!lastPollErr.isEmpty() && lastState == -1) {
                    // 指令已受理，但结果一直查不到：标“已发送/未确认”，不要说“未发出”。
                    return new Result(true, false, true, commandType, serial, lastState,
                            "指令已受理，结果查询繁忙：" + lastPollErr);
                }
                return new Result(true, false, true, commandType, serial, lastState,
                        lastMsg.isEmpty() ? "等待车端终态超时" : lastMsg);
            } catch (Throwable t) {
                Log.w(TAG, "云控异常 " + commandType, t);
                String msg = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
                if (looksBusy(t)) {
                    msg = "车辆未响应（T-Box 休眠或离线），已尝试唤醒仍失败："
                            + "code=2 网络繁忙。请稍后重试，或靠近车辆用蓝牙控车";
                }
                return new Result(false, false, false, commandType, serial, -1, msg);
            }
        }
    }

    /** 云控诊断落盘：系统日志常被 ROM 限制，这里单独记一份可 adb pull 的日志。 */
    private static void diag(Context ctx, String text) {
        try {
            java.io.File dir = ctx.getExternalFilesDir(null);
            if (dir == null) dir = ctx.getFilesDir();
            java.io.File f = new java.io.File(dir, "cloud_diag.log");
            String ts = new java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.US)
                    .format(new java.util.Date());
            java.io.FileWriter w = new java.io.FileWriter(f, true);
            w.write(ts + " " + text + "\n");
            w.close();
        } catch (Throwable ignore) {
        }
    }

    /** 服务端“网络繁忙”多半是 T-Box 未就绪，可唤醒后重试。 */
    private static boolean looksBusy(Throwable t) {        String m = t == null || t.getMessage() == null ? "" : t.getMessage();
        return m.contains("code=2") || m.contains("网络繁忙") || m.contains("稍后再试");
    }

    private static String str(JSONObject o, String key) {        if (o == null) return "";
        String v = o.optString(key, "");
        return v == null ? "" : v.trim();
    }

    private static long longOrNull(JSONObject o, String key) {
        try {
            return o.optLong(key, 0L);
        } catch (Throwable ignore) {
            return 0L;
        }
    }

    private static String firstNonEmpty(String a, String b) {
        if (a != null && !a.trim().isEmpty()) return a.trim();
        return b == null ? "" : b.trim();
    }

    private static String truncate(String s, int n) {
        if (s == null) return "";
        return s.length() <= n ? s : s.substring(0, n);
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
