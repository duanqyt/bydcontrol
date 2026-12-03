package com.dphonor.bydguard.ble;

import com.dphonor.bydguard.ble.BydFrameCodec.DecodedFrame;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * BleDirectChannel：比亚迪宋L（王朝网）蓝牙钥匙直连控车 GATT 层。
 *
 * 流程：扫描（ServiceData UUID 0x0888/0x0889/0x0666/0x0667）→ 连接 → 服务发现 →
 *      协商 MTU → 订阅 notify → 写命令（按实际 MTU 分片）→ 超时/重试。
 *
 * service/characteristic UUID 由车端运行时给出，先用可配置常量占位；
 * 实车抓包后填入 SharedPreferences 或修改默认占位值。
 */
@SuppressLint("MissingPermission")
public class BleDirectChannel {
    public static final String TAG = "BydGuardBle";

    // ---- 配置项 ----
    public static final String PREF = "guard";
    public static final String K_BLE_MAC = "bleMac";
    public static final String K_BLE_SERVICE_UUID = "bleServiceUuid";
    public static final String K_BLE_SEND_UUID = "bleSendUuid";
    public static final String K_BLE_RECV_UUID = "bleRecvUuid";

    // 车端 BLE 广播 ServiceData UUID（16bit → 128bit 蓝牙基 UUID）
    private static final int[] ADV_SERVICE_UUIDS = {0x0888, 0x0889, 0x0666, 0x0667};

    // GATT UUID 真值（native getServiceUUID/getSendCharacteristicUUID/getReceiveCharacteristicUUID）
    // 前缀 42594420-4155-544f = "BYD AUTO"（Agent C native_analysis.md §2 已确认）
    private static final String UUID_SERVICE = "42594420-4155-544f-e0a9-e50e24dcca9e";
    private static final String UUID_SEND = "42590002-4155-544f-e0a9-e50e24dcca9e";
    private static final String UUID_RECV = "42590003-4155-544f-e0a9-e50e24dcca9e";
    private static final UUID UUID_CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    private static final int MTU_TARGET = 247;       // 请求协商的目标 MTU（R9：默认 23 属临界）
    private static final int MTU_MIN = 23;            // 未协商时的回退 MTU
    private volatile int currentMtu = MTU_MIN;       // 实际生效 MTU，onMtuChanged 更新
    private static final long SCAN_TIMEOUT_MS = 12000L;
    private static final long CONNECT_TIMEOUT_MS = 10000L;
    private static final long COMMAND_TIMEOUT_MS = 8000L;       // 原版 BleDirectSession 同量级；车机慢回执不误判无响应
    private static final int COMMAND_RETRIES = 1;

    // ---- 连接就绪门 / 写通道节拍（对齐 qinl BleDirectSession）----
    private static final long MTU_SETTLE_MS = 800L;       // requestMtu 等待 onMtuChanged 的短超时兜底
    private static final long CCCD_TIMEOUT_MS = 2500L;    // 等 onDescriptorWrite 的超时
    private static final long RSSI_POLL_MS = 500L;        // 连接 READY 后 GATT RSSI 采样周期
    private static final long WRITE_IDLE_MS = 200L;       // 两帧之间的写空闲墙
    private static final long WRITE_RETRY_GAP_MS = 90L;   // write=false 重试间隔
    private static final int WRITE_MAX_TRIES = 3;         // write=false 最多尝试次数
    private static final long WRITE_STEP_MS = 40L;        // 写完一个分片后的步进间隔
    private static final long AUTH_TOTAL_TIMEOUT_MS = 12000L; // keyNo 候选链总预算

    // 回调契约结果码（蓝牙页/车辆页按此分类展示）
    public static final int RCODE_OK = 1;              // 成功
    public static final int RCODE_TRANSPORT = 100;    // 连接/配置类失败
    public static final int RCODE_CMAC_FAIL = 96;     // 0x60 认证 CMAC 不通过
    public static final int RCODE_ID_FAIL = 97;       // 0x61 钥匙号/ID 不匹配
    public static final int RCODE_REJECTED = 101;     // 车端明确拒绝
    public static final int RCODE_NO_RESPONSE = 102;  // 车端无响应
    public static final int DOOR_NONE = -1;           // 无门状态信息
    public static final int DOOR_ALL_LOCKED = 0xC0;   // 实车观察到的“四门全锁”门位；仍需按车型 fixture 校验

    // ---- 连接状态机（对齐 qinl LinkTruth）：IDLE/SCANNING/CONNECTING/DISCOVERING/STANDBY/READY/DISCONNECTED/FAILED ----
    public static final String ST_IDLE = "IDLE";
    public static final String ST_SCANNING = "SCANNING";
    public static final String ST_CONNECTING = "CONNECTING";
    public static final String ST_DISCOVERING = "DISCOVERING";
    public static final String ST_STANDBY = "STANDBY";   // autoConnect 白名单已登记，等车端出现
    public static final String ST_AUTHING = "AUTHING";   // GATT 已就绪，APP_RND/AUTH 握手中
    public static final String ST_READY = "READY";       // 只有认证成功才是「已直连」
    public static final String ST_AUTH_FAILED = "AUTH_FAILED"; // 传输在，但钥匙认证失败
    public static final String ST_DISCONNECTED = "DISCONNECTED";
    public static final String ST_FAILED = "FAILED";

    // ---- 常驻会话参数（对齐 qinl BleDirectSession）----
    private static final long STANDBY_LABEL_MS = 12000L;      // 12s 无连接回调 -> 显示「待命」，不销毁客户端
    private static final long RECONNECT_FAST_MS = 300L;       // 首次断链快速重试
    private static final long RECONNECT_MID_MS = 3000L;
    private static final long RECONNECT_SLOW_MS = 10000L;
    private static final long RECONNECT_MAX_MS = 60000L;
    private static final long RSSI_STALE_MS = 60000L;         // 连接态 RSSI 60s 无回包 -> 判链路假死

    /** 原版实测唤醒帧（qinl diag：5aa5d50000f5fa），发 AppRnd 前必须先发。 */
    private static final byte[] WAKEUP_FRAME = {
            0x5A, (byte) 0xA5, (byte) 0xD5, 0x00, 0x00, (byte) 0xF5, (byte) 0xFA
    };


    private volatile String connState = ST_IDLE;
    private volatile String connFailDetail = "";

    // ---- 常驻会话（qinl 同款语义）----
    private volatile boolean sessionDesired = false;   // true=白名单常驻，断了要自愈
    private volatile boolean userWantsDisconnect = false; // 用户点「断开」后不再自动重连
    private volatile String activeMac = "";            // 当前 gatt 对应的车机 MAC
    private volatile int reconnectAttempt = 0;
    private volatile boolean linkWasUp = false;        // 当前客户端是否成功连上过（区分「等车」与「断链」）
    private volatile long gattCreatedAt = 0L;          // 当前客户端创建时间（20 分钟重挂兜底）
    private volatile long lastRssiReplyAt = 0L;
    private volatile Runnable standbyTask;
    private volatile boolean authReady = false;
    private volatile String authDetail = "";
    private volatile int authRetryCount = 0;
    private final Object authLock = new Object();


    private void setConnState(String s, String failDetail) {
        connState = s;
        if (ST_FAILED.equals(s) && failDetail != null) {
            connFailDetail = failDetail;
        }
        // 推给 AppRuntime（蓝牙页连接状态卡实时展示）。
        try {
// v3.0：断开/待命/异常时同步刷新信号与判定，避免界面停在旧的“靠近/已直连”。
            if (ST_STANDBY.equals(s) || ST_DISCONNECTED.equals(s)
                    || ST_FAILED.equals(s) || ST_IDLE.equals(s)) {
}
            String label;
            if (ST_READY.equals(s)) {
                label = authReady ? "已直连" : "认证中";
            } else if (ST_AUTHING.equals(s)) {
                label = "认证中";
            } else if (ST_AUTH_FAILED.equals(s)) {
                label = "认证失败";
            } else if (ST_STANDBY.equals(s)) {
                label = "待命";
            } else if (ST_DISCONNECTED.equals(s)) {
                label = "已断开";
            } else if (ST_FAILED.equals(s)) {
                label = "异常";
            } else if (ST_CONNECTING.equals(s) || ST_DISCOVERING.equals(s) || ST_SCANNING.equals(s)) {
                label = "连接中";
            } else {
                label = "待命";
            }
} catch (Throwable ignore) {
        }
    }

    private void publishAuthState() {
        try {
} catch (Throwable ignore) {
        }
    }

    public String getConnState() {
        return connState;
    }

    public String getConnFailDetail() {
        return connFailDetail;
    }

    /**
     * 当前 GATT 对应的车机地址（连接成功即由扫描/挂载结果写入，全大写）。
     * 空串表示尚未连接过、地址未知；上层据此自动记住/更新车机 MAC。
     */
    public String getActiveMac() {
        String mac = activeMac;
        return mac == null ? "" : mac;
    }

    /**
     * 常驻会话入口（原版连接方式）：
     * 启动即登记 autoConnect 白名单并长期待命；车端出现自动连上，断了自动重连。
     * 不阻塞、不因「暂时扫不到车」销毁客户端——这正是旧版「点连接等 20 秒然后失败」的根因。
     */
    public void ensureSession() {
        sessionDesired = true;
        userWantsDisconnect = false;
        reconnectAttempt = 0;
        authRetryCount = 0;
        armStandbyLabel();
        BluetoothAdapter ba = getAdapter();
        if (ba == null || !ba.isEnabled()) {
            setConnState(ST_STANDBY, null);
            Log.i(TAG, "常驻会话：系统蓝牙未开启，等蓝牙打开后自动连接");
            return;
        }
        try {
            startScan(ba);
        } catch (Throwable t) {
            Log.w(TAG, "常驻会话启动异常: " + t);
            scheduleReconnect("启动异常");
        }
    }

    /** 是否处于常驻待命/已连接状态（GuardService/UI 判断用）。 */
    public boolean isSessionDesired() {
        return sessionDesired && !userWantsDisconnect;
    }

    /** 认证是否已完成（READY 且握手通过）。 */
    public boolean isAuthReady() {
        return authReady;
    }

    public String getAuthDetail() {
        return authDetail;
    }

    /** 最近 TX/RX 帧（最多 200 条），供蓝牙页诊断导出。 */
    public List<String> recentFrames() {
        synchronized (frameLog) {
            return new ArrayList<>(frameLog);
        }
    }

    private void rememberFrame(String dir, byte[] data) {
        if (data == null) return;
        synchronized (frameLog) {
            frameLog.addLast(System.currentTimeMillis() + " " + dir + " " + hex(data));
            while (frameLog.size() > 200) frameLog.removeFirst();
        }
    }

    /** 用户点「重试认证」：清理旧会话后在同一链路上重新 APP_RND/AUTH。 */
    public void retryAuth() {
        if (!isConnected()) {
            ensureSession();
            return;
        }
        auth.invalidateSession("用户重试认证");
        authReady = false;
        authDetail = "";
        authRetryCount = 0;
        publishAuthState();
        setConnState(ST_AUTHING, null);
        prefetchAuth();
    }

    /**
     * 主动建立连接（兼容旧按钮）：先登记常驻会话，再最多等 timeoutMs 拿一次结果。
     * 超时不再销毁客户端，只回到「待命」，由后台自动等车。
     */
    public boolean connectNow(long timeoutMs) {
        ensureSession();
        return ensureConnected(timeoutMs);
    }

    /** 断开当前链路并停止自动重连（用户主动点「断开」）。 */
    public void disconnectLink() {
        sessionDesired = false;
        userWantsDisconnect = true;
        cancelStandbyLabel();
        handler.removeCallbacks(reconnectTask);
        stopRssiPoll();
        cancelReadyTimers();
        auth.invalidateSession("主动断开链路");
        authReady = false;
        authDetail = "";
        publishAuthState();
        sessionGeneration = -1;
        synchronized (gattLock) {
            connected = false;
            cccdOk = false;
            cccdConfirmed = false;
            mtuSettled = false;
            cccdWriteStarted = false;
            readySignaled = false;
            if (gatt != null) {
                try {
                    gatt.disconnect();
                } catch (Exception ignore) {
                }
            }
        }
        signalConnect(false, "主动断开链路");
        setConnState(ST_DISCONNECTED, null);
    }

    /**
     * 控车结果回调。新契约为 4 参结构化结果（蓝牙页按 resultCode 分类展示）；
     * 2 参版保留为默认桥接，未覆写 4 参版的旧实现（守护服务/车辆页）仍收到结构化调用
     * 经默认桥转回其 2 参覆写，双向兼容。
     */
    public interface Callback {
        /** 结构化结果：resultCode 见 RCODE_*；doorStatus 见 0xC0/0x01~0x08/0x10，未知为 DOOR_NONE。 */
        default void onResult(boolean ok, int resultCode, int doorStatus, String detail) {
            // 默认桥接：旧式实现（只覆写 2 参版）通过 2 参版接收。
            onResult(ok, detail);
        }

        /** 兼容旧契约（GuardService/VehicleScreen 使用）。 */
        default void onResult(boolean ok, String detail) {
            // 默认桥接：新式实现（只覆写 4 参版）由其覆写直接接收，此默认空实现不会触发。
        }
    }

    /**
     * 连接就绪后的 GATT RSSI 采样回调（500ms 一次，主线程交付）。
     * additive API：GuardService 通过 setRssiListener 接线，不改变既有公开方法。
     */
    public interface RssiListener {
        void onRssi(int dbm, long ts);
    }

    /**
     * 0x3D 车况帧回调（additive API，A 组「真实车况接入」）。
     * GATT notify 收到 CRC 通过的明文 0x3D 帧，或 5BB5 解密后 data12 首字节 0x3D 的帧时触发。
     * 回调在主线程交付；status 为 VehicleStatusFrameParser.VehicleStatus（含 rawHex/plainHex）。
     */
    public interface VehicleStatusListener {
        void onVehicleStatus(VehicleStatusFrameParser.VehicleStatus status);
    }

    /**
     * 状态订阅回调（additive API，P0-3 状态订阅帧）。
     * [onAuthReady] 认证通过时触发，协调器应在此发送订阅指令；
     * [onSubscribeSent] 订阅指令帧已写出；[onSubscribeRejected] 车端拒绝订阅（永久停订）；
     * [onStatePush] 收到推送的状态帧（0x23/0x28/0x32/0x36），raw 为归一化载荷
     * （[0]=帧类型：明文帧去掉 2 字节 magic，5BB5 帧取解密后的 data12），与 qinl 的 pl 下标一致。
     */
    public interface StateSubscribeListener {
        void onAuthReady();
        void onSubscribeSent(int frameType, boolean on);
        void onSubscribeRejected(int frameType);
        void onStatePush(int frameType, byte[] raw);
    }

    private final Context ctx;
    private final SharedPreferences prefs;
    private final BydFrameCodec codec = new BydFrameCodec();
    private final SessionCrypto crypto = new SessionCrypto();
    private final BydAuthStateMachine auth = new BydAuthStateMachine(codec);
    private final BydControlCommands commands = new BydControlCommands();

    // close() 后 GuardService 可能拿着同一单例再次启动：执行器按需重建。
    private volatile ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Object gattLock = new Object();
    // ensureConnected 串行化：GuardService / UI 同时触发时不重复拉起连接。
    private final Object connectLock = new Object();
    private BluetoothAdapter adapter;
    private volatile BluetoothGatt gatt;
    private BluetoothGattCharacteristic sendChar;
    private BluetoothGattCharacteristic recvChar;
    private boolean writeWithResponse = true;
    private volatile boolean connected;

    // 控车互斥：认证/控车共用一个 GATT 写通道，禁止并发控车。
    private final AtomicBoolean cmdBusy = new AtomicBoolean(false);

    // 连接就绪门：CCCD 与 MTU 都落地后才允许 READY。
    private volatile boolean cccdOk;
    private volatile boolean cccdConfirmed;
    private volatile boolean mtuSettled;
    private volatile boolean cccdWriteStarted;
    private volatile boolean readySignaled;
    private volatile Runnable mtuFallbackTask;
    private volatile Runnable cccdTimeoutTask;
    // 链路代号：即使漏收断开回调，也不能拿旧链路的 SESSION 去发控车帧。
    private volatile int linkGeneration;
    private volatile int sessionGeneration = -1;

    // 写通道节拍。
    private volatile long lastWriteAt;

    // GATT RSSI 采样（additive API）。
    private volatile RssiListener rssiListener;
    private volatile int lastRssi = Integer.MIN_VALUE;

    // 0x3D 车况帧（additive API，A 组）。
    private volatile VehicleStatusListener vehicleStatusListener;

    // 状态订阅（additive API，P0-3）。
    private volatile StateSubscribeListener stateSubscribeListener;

    private BluetoothLeScanner scanner;
    private CountDownLatch connectLatch;
    private boolean connectOk;
    private String connectErr;

    private CountDownLatch writeLatch;
    private int writeStatus;

    private final Map<Integer, Pending> pendingBySeqNo = new ConcurrentHashMap<>();
    private final ByteArrayOutputStream rxBuf = new ByteArrayOutputStream();
    // 最近 200 帧 TX/RX 内存环形日志：蓝牙页「导出诊断」直接带走，无需 ADB。
    private final Deque<String> frameLog = new ArrayDeque<>();

    private volatile String dkHex = "";
    private volatile String keyNumber = "0";

    // ---- createBond 配对（块2）：CCCD 确认后发起，失败不阻断认证 ----
    private final BondCoordinator bondCoordinator = new BondCoordinator();
    private volatile boolean bondReceiverRegistered = false;
    private BroadcastReceiver bondReceiver;

    public BleDirectChannel(Context ctx, SharedPreferences prefs) {
        this.ctx = ctx.getApplicationContext();
        this.prefs = prefs;
        // 自动向从扫码授权落盘的存储里读 dk（ble_dk_key / ble_key_no），无需手动 setDk。
        // ROADMAP S1：DK 可能是 SecretStore 加密密文，走 SecretPrefs 统一读取（旧明文自动迁移）。
        String dk = com.dphonor.bydguard.watch.SecretPrefs.getStringDecrypted(prefs, this.ctx, "ble_dk_key");
        String keyNo = prefs.getString("ble_key_no", "0");
        if (dk != null && dk.trim().length() > 0) {
            setDk(dk.trim(), keyNo);
            Log.i(TAG, "dk 已从 ble_dk_key 自动注入，keyNo=" + keyNo);
        }
    }

    /** 认证密钥由云端注入。dk 为 hex 字符串。 */
    public void setDk(String dk, String keyNumber) {
        this.dkHex = dk == null ? "" : dk;
        this.keyNumber = keyNumber == null ? "0" : keyNumber;
        auth.setDk(this.dkHex, this.keyNumber);
    }

    /** 当前是否持有可用 GATT 连接（跨包只读访问用）。 */
    public boolean isConnected() {
        synchronized (gattLock) {
            return connected;
        }
    }

    /** 接线 GATT RSSI（传 null 取消）。回调在主线程，ts 为采样时刻。 */
    public void setRssiListener(RssiListener listener) {
        this.rssiListener = listener;
    }

    /** 接线 0x3D 车况帧（传 null 取消）。回调在主线程，status 含 rawHex/plainHex。 */
    public void setVehicleStatusListener(VehicleStatusListener listener) {
        this.vehicleStatusListener = listener;
    }

    /** 接线状态订阅（传 null 取消）。回调在主线程。 */
    public void setStateSubscribeListener(StateSubscribeListener listener) {
        this.stateSubscribeListener = listener;
    }

    /** 认证通过通知（主线程交付，供订阅协调器发订阅指令）。 */
    private void notifyAuthReady() {
        final StateSubscribeListener l = stateSubscribeListener;
        if (l == null) return;
        handler.post(new Runnable() {
            @Override
            public void run() {
                try {
                    l.onAuthReady();
                } catch (Throwable t) {
                    Log.w(TAG, "StateSubscribeListener.onAuthReady 异常", t);
                }
            }
        });
    }

    /**
     * 发送一条状态订阅指令帧（fire-and-forget，不等回执）。
     * 订阅指令本身车端可能不回执，状态由车端按 interval 主动推送；
     * 若车端回拒绝帧，由 dispatch 层识别并交 [StateSubscribeListener.onSubscribeRejected]。
     */
    public boolean sendSubscribeFrame(boolean on, int intervalMs, int frameType) {
        if (!authReady) return false;
        byte[] carRnd8 = auth.getCarRnd8();
        byte[] appRnd8 = auth.getAppRnd8();
        if (carRnd8 == null || appRnd8 == null || carRnd8.length != 8 || appRnd8.length != 8) {
            Log.w(TAG, "订阅帧跳过：会话随机数缺失");
            return false;
        }
        byte[] frame = WatchBleCrypto.INSTANCE.buildSubscribeFrame(dkHex, carRnd8, appRnd8, on, intervalMs, frameType);
        if (frame == null) return false;
        boolean ok = writeFrame(frame);
        Log.i(TAG, "订阅指令 frameType=0x" + Integer.toHexString(frameType)
                + " on=" + on + " interval=" + intervalMs + "ms 写出=" + ok);
        final StateSubscribeListener l = stateSubscribeListener;
        if (l != null && ok) {
            handler.post(new Runnable() {
                @Override
                public void run() {
                    try {
                        l.onSubscribeSent(frameType, on);
                    } catch (Throwable t) {
                        Log.w(TAG, "StateSubscribeListener.onSubscribeSent 异常", t);
                    }
                }
            });
        }
        return ok;
    }

    /** 最近一次 GATT RSSI；未采到返回 Integer.MIN_VALUE。 */
    public int getLastRssi() {
        return lastRssi;
    }

    public void unlock(Callback cb) {
        send(BleAction.UNLOCK, cb);
    }

    public void lock(Callback cb) {
        send(BleAction.LOCK, cb);
    }

    /** 统一动作入口：只负责发送，不在这里做安全判断。 */
    public void send(BleAction action, Callback cb) {
        if (action == null) {
            post(cb, false, RCODE_TRANSPORT, DOOR_NONE, "空动作");
            return;
        }
        submitCommand(action.code, action.label, cb);
    }

    public void closeWindows(Callback cb) {
        send(BleAction.CLOSE_WINDOWS, cb);
    }

    public void openTrunk(Callback cb) {
        send(BleAction.TRUNK_OPEN, cb);
    }

    public void closeTrunk(Callback cb) {
        send(BleAction.TRUNK_CLOSE, cb);
    }

    public void flash(Callback cb) {
        send(BleAction.FLASH, cb);
    }

    public void find(Callback cb) {
        send(BleAction.FIND, cb);
    }

    public void start(Callback cb) {
        send(BleAction.START, cb);
    }

    public void acOn(Callback cb) {
        send(BleAction.AC_ON, cb);
    }

    public void acOff(Callback cb) {
        send(BleAction.AC_OFF, cb);
    }

    /**
     * v3.0：发送原始控制指令（用于已验证的熄火指令码）。
     * 指令码从 prefs 的 flameout_cmd 读取；未配置时不发送，避免猜指令伤车。
     */
    public void flameout(Callback cb) {
        // 官方 BtJniUtils.getCtrlVehicleStalling() = 9（0x09），已用 qinl 的官方 JNI 实测确认。
        int cmd = prefs.getInt("flameout_cmd", BydControlCommands.CMD_FLAMEOUT);
        if (cmd <= 0 || cmd > 0xFF) {
            post(cb, false, RCODE_TRANSPORT, DOOR_NONE, "熄火指令未配置");
            return;
        }
        submitCommand(cmd, "熄火", cb);
    }

    private void submitCommand(final int cmd, final String label, final Callback cb) {
        // 手动点按经常与自动解锁/锁车撞车。直接回“拒绝并发”会让用户以为坏了，
        // 这里排队最多 3s：上一条刚结束就接着发，超过才拒绝。
        try {
            controlExecutor().execute(new Runnable() {
                @Override
                public void run() {
                    long deadline = System.currentTimeMillis() + 3000L;
                    boolean acquired = false;
                    while (System.currentTimeMillis() < deadline) {
                        if (cmdBusy.compareAndSet(false, true)) {
                            acquired = true;
                            break;
                        }
                        try {
                            Thread.sleep(80L);
                        } catch (InterruptedException ie) {
                            Thread.currentThread().interrupt();
                            break;
                        }
                    }
                    if (!acquired) {
                        Log.w(TAG, "控车请求被拒：上一条命令仍在执行");
                        // 本地通道忙，不是车端拒绝：用 TRANSPORT，避免上层误判为“钥匙在车内”等车端原因。
                        post(cb, false, RCODE_TRANSPORT, DOOR_NONE, "上一条控车命令仍在执行，请稍后再试");
                        return;
                    }
                    try {
                        sendCommand(cmd, label, cb);
                    } finally {
                        cmdBusy.set(false);
                    }
                }
            });
        } catch (Throwable t) {
            cmdBusy.set(false);
            post(cb, false, RCODE_TRANSPORT, DOOR_NONE, "控车线程不可用: " + t);
        }
    }

    /** 取可用的单线程执行器；close() 关闭后下次控车自动重建。 */
    private ExecutorService controlExecutor() {
        ExecutorService ex = executor;
        if (ex == null || ex.isShutdown()) {
            synchronized (this) {
                if (executor == null || executor.isShutdown()) {
                    executor = Executors.newSingleThreadExecutor();
                }
                ex = executor;
            }
        }
        return ex;
    }

    public void close() {
        executor.shutdownNow();
        // 队列里未执行的任务不会走 finally，必须在这里释放互斥位。
        cmdBusy.set(false);
        closeGatt();
    }

    // ---------------- 控车流程 ----------------

    private void sendCommand(final int cmd, final String label, final Callback cb) {
        try {
            if (!ensureConnected(CONNECT_TIMEOUT_MS)) {
                post(cb, false, RCODE_TRANSPORT, DOOR_NONE, "BLE未连接: " + lastConnectErr());
                return;
            }
            int authRc = authenticateIfNeeded();
            if (authRc != 0) {
                authReady = false;
                authDetail = "认证失败（" + authRc + "）";
                publishAuthState();
                setConnState(ST_AUTH_FAILED, authDetail);
                String msg;
                switch (authRc) {
                    case RCODE_CMAC_FAIL:
                        msg = "认证失败：CMAC 不通过（0x60）";
                        break;
                    case RCODE_ID_FAIL:
                        msg = "认证失败：钥匙号/ID 不匹配（0x61）";
                        break;
                    case RCODE_NO_RESPONSE:
                        msg = "认证失败：车端无响应";
                        break;
                    default:
                        msg = "认证失败：未授权/未绑定（DK 未注入）";
                }
                post(cb, false, authRc, DOOR_NONE, msg);
                return;
            }
            authReady = true;
            authDetail = "";
            publishAuthState();
            setConnState(ST_READY, null);
            startRssiPoll();
            notifyAuthReady();
            final byte[] carRnd8 = auth.getCarRnd8();
            final byte[] appRnd8 = auth.getAppRnd8();
            final byte[] frame = commands.buildCmdFrame(cmd, dkHex, carRnd8, appRnd8);
            if (frame == null) {
                post(cb, false, RCODE_TRANSPORT, DOOR_NONE, "featureId 无命令码");
                return;
            }
            // 期望回执回显 cmd；pending 层会丢弃不符的帧，避免把状态帧当控车成功。
            Response resp = sendAndWaitResponse(frame, COMMAND_TIMEOUT_MS, COMMAND_RETRIES,
                    cmd, Pending.KIND_CONTROL);
            if (resp == null) {
                post(cb, false, RCODE_NO_RESPONSE, DOOR_NONE, "车端无响应（已重试）");
                return;
            }
            if (resp.reauthType != 0) {
                // 车端在控车途中发了 0x2A 挑战/0x2B 失败：本次不算成功，下一次重新认证。
                authReady = false;
                authDetail = "车端要求重新认证";
                publishAuthState();
                setConnState(ST_AUTH_FAILED, authDetail);
                post(cb, false, RCODE_REJECTED, DOOR_NONE,
                        "车端要求重新认证 type=0x" + Integer.toHexString(resp.reauthType));
                return;
            }
            if ((resp.isEnc() && resp.enc == null) || (!resp.isEnc() && resp.plain == null)) {
                post(cb, false, RCODE_NO_RESPONSE, DOOR_NONE, "回执为空");
                return;
            }
            int result = -1;
            int door = DOOR_NONE;
            boolean parsed = false;
            int echoCmd = -1;
            String extra;
            if (resp.isEnc()) {
                // R2：加密控制响应，DATA12 镜像明文布局 [E5, cmd, result, door...]
                WatchBleCrypto.DecodedEncFrame e = resp.enc;
                extra = " enc5BB5 code=0x" + Integer.toHexString(e.code) + " data12=" + hex(e.data12);
                if (!e.cmacOk) {
                    post(cb, false, RCODE_REJECTED, DOOR_NONE, "密文回执 CMAC 校验失败" + extra);
                    return;
                }
                echoCmd = BydFrameCodec.parseEchoCmd(e.data12);
                if (echoCmd >= 0 && e.data12.length >= 4) {
                    result = e.data12[2] & 0xFF;
                    door = e.data12[3] & 0xFF;
                    parsed = true;
                    extra += " echo=0x" + Integer.toHexString(echoCmd)
                            + " result=0x" + Integer.toHexString(result)
                            + " door=0x" + Integer.toHexString(door);
                }
            } else {
                // 控制响应（明文，type=0x24, payload[0]=0xE5）：payload[1]=回显 cmd、payload[2]=结果、payload[3]=门状态。
                DecodedFrame d = resp.plain;
                extra = " seq=" + d.seqNo + " type=0x" + Integer.toHexString(d.typeCode);
                echoCmd = BydFrameCodec.parseEchoCmd(d);
                if (echoCmd >= 0 && d.payload.length >= 3) {
                    result = d.payload[2] & 0xFF;
                    if (d.payload.length > 3) {
                        door = d.payload[3] & 0xFF;
                    }
                    parsed = true;
                    extra += " echo=0x" + Integer.toHexString(echoCmd)
                            + " result=0x" + Integer.toHexString(result)
                            + " door=0x" + Integer.toHexString(door);
                }
            }
            if (!parsed) {
                // 没解析出 result 绝不按成功处理（审计 L10）。
                post(cb, false, RCODE_NO_RESPONSE, DOOR_NONE, "车端回执无法解析" + extra);
                return;
            }
            if (echoCmd != cmd) {
                post(cb, false, RCODE_REJECTED, door,
                        "回执 cmd=0x" + Integer.toHexString(echoCmd)
                                + " 与请求 0x" + Integer.toHexString(cmd) + " 不符" + extra);
                return;
            }
            if (result != 0x01) {
                // 只有 result==0x01 才算成功；result<0 或其它值一律失败。
                post(cb, false, RCODE_REJECTED, door, "车端拒绝 result=0x"
                        + Integer.toHexString(result) + extra);
                return;
            }
            post(cb, true, RCODE_OK, door, "BLE直连" + label + "完成" + extra);
        } catch (Throwable t) {
            post(cb, false, RCODE_TRANSPORT, DOOR_NONE, "BLE异常: " + t);
        }
        // 不再关闭 GATT：autoConnect 白名单常驻等车（qinl 同款策略），
        // 连接断开由控制器自动重连；销毁客户端会丢掉登记、反而更难连上。
    }

    /**
     * 认证骨架：APP_RND → AUTH → SESSION。
     * M4.4：先判 SESSION 且 DK/keyNo 未变则直接复用；变化时才重置。
     * keyNo 走候选链 {stored,0,1,2,3}，成功后回写 prefs ble_key_no。
     * 返回 0=成功；否则返回 RCODE_* 错误码。
     */
    private int authenticateIfNeeded() throws InterruptedException {
        synchronized (authLock) {
            return authenticateIfNeededInner();
        }
    }

    private int authenticateIfNeededInner() throws InterruptedException {
        // ROADMAP S1：DK 读取走 SecretPrefs（旧明文自动迁移，密文解密）。
        String dkNow = com.dphonor.bydguard.watch.SecretPrefs.getStringDecrypted(prefs, ctx, "ble_dk_key").trim();
        String keyNoNow = prefs.getString("ble_key_no", "0").trim();
        if (keyNoNow.isEmpty()) {
            keyNoNow = "0";
        }
        boolean changed = !dkNow.equals(dkHex) || !keyNoNow.equals(keyNumber);
        if (changed) {
            Log.i(TAG, "DK/keyNo 变化，重置认证：keyNo " + keyNumber + " -> " + keyNoNow);
            setDk(dkNow, keyNoNow);
        }
        if (dkHex == null || dkHex.trim().isEmpty()) {
            Log.e(TAG, "dk 未注入，认证直接失败（拒绝未认证控车帧）");
            return RCODE_TRANSPORT;
        }
        // SESSION 复用：同一链路、同一 DK/keyNo 下不再重跑 APP_RND→AUTH。
        if (!changed && auth.getState() == BydAuthStateMachine.State.SESSION
                && crypto.hasKeys() && sessionGeneration == linkGeneration) {
            Log.i(TAG, "认证会话复用：state=SESSION keyNo=" + auth.getKeyNumber()
                    + " linkGen=" + linkGeneration);
            return 0;
        }
        // R7：keyNumber 字节数开关每次认证前重读（可随时切换试验）
        auth.setKeyNo2Byte(prefs.getBoolean("ble_key_no_2byte", false));
        Log.i(TAG, "auth 准备: dkLen=" + dkHex.length() + " dkTail=" + tail4(dkHex)
                + " keyNo=" + keyNumber + " keyNo2B=" + auth.isKeyNo2Byte());

        // 原版实测：AppRnd 之前先发 7 字节唤醒帧，否则车端完全不回包。
        Log.i(TAG, "发送唤醒帧 " + hex(WAKEUP_FRAME));
        rememberFrame("TX", WAKEUP_FRAME);
        if (!writeFrame(WAKEUP_FRAME)) {
            Log.w(TAG, "唤醒帧写入失败（链路不可写）");
            return RCODE_TRANSPORT;
        }
        sleepQuiet(200L);

        List<Integer> candidates = keyNoCandidates(keyNoNow);
        long deadline = System.currentTimeMillis() + AUTH_TOTAL_TIMEOUT_MS;
        int lastFailRc = RCODE_NO_RESPONSE;
        for (int idx = 0; idx < candidates.size(); idx++) {
            if (System.currentTimeMillis() > deadline) {
                Log.w(TAG, "认证候选链超出总预算 " + AUTH_TOTAL_TIMEOUT_MS + "ms，停止");
                break;
            }
            String cand = String.valueOf(candidates.get(idx));
            Log.i(TAG, "认证候选 keyNo=" + cand + "（" + (idx + 1) + "/" + candidates.size() + "）");

            byte[] appRnd = auth.createAppRndFrame(cand);
            Response r1 = sendAndWaitResponse(appRnd, COMMAND_TIMEOUT_MS, COMMAND_RETRIES,
                    -1, Pending.KIND_AUTH_RND);
            if (r1 == null) {
                // APP_RND 完全无回包与 keyNo 无关，不再空耗其余候选。
                Log.w(TAG, "APP_RND 无响应（keyNo=" + cand + "）");
                return RCODE_NO_RESPONSE;
            }
            if (r1.reauthType != 0) {
                // 随机数阶段直接收到 0x2B：该 keyNo 被车端拒绝，换候选。
                Log.w(TAG, "APP_RND 阶段收到 0x" + Integer.toHexString(r1.reauthType)
                        + "，keyNo=" + cand + " 被拒绝");
                lastFailRc = r1.reauthType == BydFrameCodec.TYPE_AUTH_FAIL
                        ? RCODE_ID_FAIL : RCODE_NO_RESPONSE;
                continue;
            }
            if (r1.isEnc()) {
                // 规范要求：APP_RND 收到 5BB5 密文必须明确失败，不能静默当成功。
                Log.e(TAG, "APP_RND 收到 5BB5 密文，无法取得 carRnd/校验 CMAC，认证失败 raw="
                        + (r1.enc == null ? "null" : hex(r1.enc.data12)));
                auth.invalidateSession("APP_RND 收到 5BB5 密文");
                return RCODE_NO_RESPONSE;
            }
            if (r1.plain.typeCode != BydFrameCodec.TYPE_VEHICLE_RND) {
                Log.w(TAG, "APP_RND 响应类型异常 type=0x" + Integer.toHexString(r1.plain.typeCode)
                        + "，期望 0x2A");
                lastFailRc = RCODE_NO_RESPONSE;
                continue;
            }
            // 校验 type/CRC8/keyState，三项必须全过；keyState 不符则换下一个 keyNo。
            BydAuthStateMachine.VehicleRndCheck chk =
                    auth.checkVehicleRndFrame(r1.plain.raw, r1.plain.crcOk);
            if (!chk.ok) {
                Log.w(TAG, "APP_RND 校验失败 keyNo=" + cand + "：" + chk.reason
                        + " type=0x" + Integer.toHexString(chk.typeCode)
                        + " keyState=0x" + Integer.toHexString(chk.keyState)
                        + " crc8=" + chk.crc8CheckResult);
                // keyState 存在但不等于 1（钥匙未激活）属于 keyNo/ID 问题；
                // type/CRC 失败才归到链路无有效响应。
                boolean idProblem = chk.typeCode == BydFrameCodec.TYPE_AUTH_FAIL
                        || chk.keyState >= 0;
                lastFailRc = idProblem ? RCODE_ID_FAIL : RCODE_NO_RESPONSE;
                continue;
            }
            // R5：接线 SessionCrypto——派生会话密钥，供 5BB5 入站解密与 CMAC 校验
            crypto.derive(dkHex, auth.getCarRnd8(), auth.getAppRnd8());
            Log.i(TAG, "会话密钥派生: carRnd=" + hex(auth.getCarRnd8()) + " appRnd=" + hex(auth.getAppRnd8())
                    + " ksTail=" + tail4hex(crypto.getSessionKey())
                    + " kcTail=" + tail4hex(crypto.getCmacKey()));

            // 原版在 0x2A 后等 180ms 再发 AUTH，给车端留准备时间。
            sleepQuiet(180L);
            byte[] authFrame = auth.createAuthenticationFrame(dkHex);
            Response r2 = sendAndWaitResponse(authFrame, COMMAND_TIMEOUT_MS, COMMAND_RETRIES,
                    -1, Pending.KIND_AUTH_RESULT);
            if (r2 == null) {
                Log.w(TAG, "AUTH 无响应 keyNo=" + cand);
                auth.invalidateSession("AUTH 无响应 keyNo=" + cand);
                lastFailRc = RCODE_NO_RESPONSE;
                continue;
            }
            if (r2.reauthType != 0) {
                Log.w(TAG, "AUTH 阶段收到 0x" + Integer.toHexString(r2.reauthType)
                        + "（车端拒绝/要求重认证）keyNo=" + cand);
                lastFailRc = RCODE_ID_FAIL;
                continue;
            }
            // 认证响应：明文帧 payload[0]=回显请求类型(0xD8)，payload[1]=结果码；
            // 密文帧 DATA12 同构（见 BydFrameCodec.parseAuthCode）。
            int code;
            if (r2.isEnc()) {
                if (!r2.enc.cmacOk) {
                    Log.w(TAG, "AUTH 5BB5 回执 CMAC 校验失败 keyNo=" + cand
                            + " data12=" + hex(r2.enc.data12));
                    lastFailRc = RCODE_CMAC_FAIL;
                    auth.invalidateSession("AUTH 回执 CMAC 失败");
                    continue;
                }
                code = BydFrameCodec.parseAuthCode(r2.enc.data12);
                Log.i(TAG, "auth response (5BB5) code=0x" + Integer.toHexString(code)
                        + " cmac=" + r2.enc.cmacOk + " data12=" + hex(r2.enc.data12));
            } else {
                code = BydFrameCodec.parseAuthCode(r2.plain);
                Log.i(TAG, "auth response code=0x" + Integer.toHexString(code)
                        + " type=0x" + Integer.toHexString(r2.plain.typeCode)
                        + " payload=" + hex(r2.plain.payload));
            }
            if (auth.onAuthResponse(code)) {
                // 成功：把命中的 keyNo 回写，下一次连接/进程重启直接复用。
                // 1 字节模式下帧里实际只写低 8 位，回写也必须用有效值，否则下次会误判“变化”。
                int effectiveKeyNo = auth.isKeyNo2Byte()
                        ? parseIntSafe(cand) : (parseIntSafe(cand) & 0xFF);
                keyNumber = String.valueOf(effectiveKeyNo);
                sessionGeneration = linkGeneration;
                prefs.edit().putString("ble_key_no", keyNumber).apply();
                Log.i(TAG, "认证通过 keyNo=" + cand + "（有效值 " + keyNumber
                        + "），已回写 ble_key_no linkGen=" + linkGeneration);
                return 0;
            }
            if (code == BydAuthStateMachine.RESP_AUTH_CMAC_FAIL) {
                lastFailRc = RCODE_CMAC_FAIL;
            } else if (code == BydAuthStateMachine.RESP_AUTH_ID_FAIL) {
                lastFailRc = RCODE_ID_FAIL;
            } else {
                lastFailRc = RCODE_REJECTED;
            }
            auth.invalidateSession("认证结果失败 code=0x" + Integer.toHexString(code)
                    + " keyNo=" + cand);
        }
        Log.e(TAG, "认证失败：keyNo 候选 " + candidates + " 全部未通过");
        auth.invalidateSession("keyNo 候选全部失败");
        return lastFailRc;
    }

    /** keyNo 候选链：{stored, 0, 1, 2, 3}（去重保序，最多 5 个）。 */
    private static List<Integer> keyNoCandidates(String stored) {
        ArrayList<Integer> out = new ArrayList<>(5);
        addCandidate(out, parseIntSafe(stored));
        addCandidate(out, 0);
        addCandidate(out, 1);
        addCandidate(out, 2);
        addCandidate(out, 3);
        return out;
    }

    private static void addCandidate(ArrayList<Integer> out, int value) {
        if (out.size() >= 5) {
            return;
        }
        Integer boxed = value;
        if (!out.contains(boxed)) {
            out.add(boxed);
        }
    }

    private static int parseIntSafe(String s) {
        try {
            return Integer.parseInt(s == null ? "0" : s.trim());
        } catch (Exception e) {
            return 0;
        }
    }

    private static String tail4(String s) {
        if (s == null || s.length() <= 4) return "****";
        return s.substring(s.length() - 4);
    }

    private static String tail4hex(byte[] b) {
        if (b == null || b.length <= 4) return "****";
        return hex(java.util.Arrays.copyOfRange(b, b.length - 4, b.length));
    }

    private Response sendAndWaitResponse(byte[] frame, long timeoutMs, int retries) throws InterruptedException {
        return sendAndWaitResponse(frame, timeoutMs, retries, -1, Pending.KIND_OTHER);
    }

    private Response sendAndWaitResponse(byte[] frame, long timeoutMs, int retries,
                                         int expectedCmd, int pendingKind) throws InterruptedException {
        for (int i = 0; i <= retries; i++) {
            if (!ensureConnected(CONNECT_TIMEOUT_MS)) {
                Log.w(TAG, "发送前连接失败");
                return null;
            }
            int seqNo = codec.parseSendSeqNo(frame);
            Pending pending = new Pending(seqNo, expectedCmd, pendingKind);
            pendingBySeqNo.put(seqNo, pending);
            synchronized (pendingLock) {
                outstandingPending = pending;   // seq 回退匹配锚点
            }
            Log.i(TAG, "发送帧 seq=" + seqNo + " len=" + frame.length + " hex=" + hex(frame));
            rememberFrame("TX", frame);
            boolean wrote = writeFrame(frame);
            if (!wrote) {
                pendingBySeqNo.remove(seqNo);
                synchronized (pendingLock) {
                    if (outstandingPending == pending) outstandingPending = null;
                }
                Log.w(TAG, "写入失败");
                return null;
            }
            boolean got = pending.latch.await(timeoutMs, TimeUnit.MILLISECONDS);
            pendingBySeqNo.remove(seqNo);
            synchronized (pendingLock) {
                if (outstandingPending == pending) outstandingPending = null;
            }
            if (got) {
                if (pending.reauthType != 0) {
                    return new Response(pending.reauthType);
                }
                if (pending.plain != null) {
                    return new Response(pending.plain);
                }
                if (pending.enc != null) {
                    return new Response(pending.enc);
                }
                Log.w(TAG, "响应为空");
                return null;
            }
            Log.w(TAG, "等待响应超时 seq=" + seqNo + " attempt=" + i);
        }
        return null;
    }

    /** 待响应结果：明文帧、密文帧、0x2A/0x2B 重认证信号三通道。 */
    private static final class Response {
        final DecodedFrame plain;      // 明文 A55A/B55B 帧
        final WatchBleCrypto.DecodedEncFrame enc; // 密文 5BB5 帧（R2）
        final int reauthType;          // 0x2A/0x2B：车端要求/拒绝重新认证

        Response(DecodedFrame plain) {
            this.plain = plain;
            this.enc = null;
            this.reauthType = 0;
        }

        Response(WatchBleCrypto.DecodedEncFrame enc) {
            this.plain = null;
            this.enc = enc;
            this.reauthType = 0;
        }

        Response(int reauthType) {
            this.plain = null;
            this.enc = null;
            this.reauthType = reauthType;
        }

        boolean isEnc() {
            return enc != null;
        }
    }

    // ---------------- GATT ----------------

    /** 12s 无连接结果只改状态文案，不销毁客户端。 */
    private void armStandbyLabel() {
        cancelStandbyLabel();
        Runnable task = new Runnable() {
            @Override
            public void run() {
                if (!sessionDesired || userWantsDisconnect) return;
                if (!connected && !ST_READY.equals(connState)) {
                    setConnState(ST_STANDBY, null);
                    Log.i(TAG, "12s 无连接回调 → 待命（白名单保留）");
                }
            }
        };
        standbyTask = task;
        handler.postDelayed(task, STANDBY_LABEL_MS);
    }

    private void cancelStandbyLabel() {
        Runnable task = standbyTask;
        if (task != null) {
            handler.removeCallbacks(task);
            standbyTask = null;
        }
    }

    /** 断链自愈：保留客户端时优先 gatt.connect()；客户端已被系统回收才重建。 */
    private final Runnable reconnectTask = new Runnable() {
        @Override
        public void run() {
            try {
            if (!sessionDesired || userWantsDisconnect) return;
            BluetoothAdapter ba = getAdapter();
            if (ba == null || !ba.isEnabled()) {
                setConnState(ST_STANDBY, null);
                handler.postDelayed(this, RECONNECT_SLOW_MS);
                return;
            }
            BluetoothGatt g;
            synchronized (gattLock) {
                g = gatt;
            }
            if (g == null) {
                startScan(ba);
            } else if (!linkWasUp && System.currentTimeMillis() - gattCreatedAt < 20 * 60 * 1000L) {
                // 首次连接尚未成功：autoConnect 自己在等车，别反复 connect() 破坏登记。
                setConnState(ST_STANDBY, null);
                handler.postDelayed(this, 20 * 60 * 1000L); // 20 分钟后重挂兜底
                return;
            } else {
                if (!linkWasUp) {
                    Log.i(TAG, "客户端等待超 20 分钟 → 重挂一次 autoConnect 登记");
                    synchronized (gattLock) {
                        if (gatt == g) {
                            try {
                                g.close();
                            } catch (Throwable ignore) {
                            }
                            gatt = null;
                        }
                    }
                    startScan(ba);
                    return;
                }
                setConnState(ST_CONNECTING, null);
                armStandbyLabel();
                boolean ok;
                try {
                    ok = g.connect();
                } catch (Throwable t) {
                    Log.w(TAG, "自愈 gatt.connect() 异常: " + t);
                    ok = false;
                }
                if (!ok) {
                    synchronized (gattLock) {
                        if (gatt == g) {
                            try {
                                g.close();
                            } catch (Throwable ignore) {
                            }
                            gatt = null;
                        }
                    }
                    scheduleReconnect("gatt.connect 返回 false");
                } else {
                    // gatt.connect() 入队成功但可能再次静默失败：按退避复查。
                    reconnectAttempt++;
                    long delay = reconnectAttempt >= 4 ? RECONNECT_MAX_MS : RECONNECT_SLOW_MS;
                    handler.postDelayed(this, delay);
                }
            }
            } catch (Throwable t) {
                // v2.1：主线程 Handler 里绝不能让异常逃出去（SecurityException 会直接杀进程）。
                Log.e(TAG, "reconnectTask 异常", t);
                setConnState(ST_FAILED, "重连异常：" + t);
            }
        }
    };

    private void scheduleReconnect(String why) {
        if (!sessionDesired || userWantsDisconnect) return;
        handler.removeCallbacks(reconnectTask);
        reconnectAttempt++;
        long delay;
        if (reconnectAttempt <= 1) {
            delay = RECONNECT_FAST_MS;
        } else if (reconnectAttempt <= 3) {
            delay = RECONNECT_MID_MS;
        } else if (reconnectAttempt <= 6) {
            delay = RECONNECT_SLOW_MS;
        } else {
            delay = RECONNECT_MAX_MS;
        }
        Log.i(TAG, "安排自愈重连 " + delay + "ms（第 " + reconnectAttempt + " 次，原因=" + why + "）");
        handler.postDelayed(reconnectTask, delay);
    }

    private void nudgeReconnect(String why) {
        if (!sessionDesired || userWantsDisconnect) return;
        Log.w(TAG, "主动判死链路：" + why);
        stopRssiPoll();
        BluetoothGatt g;
        synchronized (gattLock) {
            g = gatt;
        }
        if (g != null) {
            try {
                g.disconnect();
            } catch (Throwable ignore) {
            }
        }
        setConnState(ST_STANDBY, null);
        scheduleReconnect(why);
    }

    private boolean ensureConnected(long timeoutMs) {
        // 串行化建连：GuardService 与 UI 同时触发时只保留一条在途连接。
        synchronized (connectLock) {
            synchronized (gattLock) {
                if (connected && gatt != null) {
                    return true;
                }
            }
            BluetoothAdapter ba = getAdapter();
            if (ba == null || !ba.isEnabled()) {
                setConnState(ST_FAILED, "蓝牙未开启/不可用");
                return false;
            }
            synchronized (gattLock) {
                connectLatch = new CountDownLatch(1);
                connectOk = false;
                connectErr = "timeout";
            }
            startScan(ba);
            try {
                boolean done = connectLatch.await(timeoutMs, TimeUnit.MILLISECONDS);
                if (!done) {
                    boolean okNow;
                    synchronized (gattLock) {
                        okNow = connectOk;
                    }
                    if (!okNow) {
                        // 原版语义：等不到车不是失败。但复用坏掉的 GATT 客户端会永远超时
                        //（实测连续 BLE未连接: timeout），这里超时即丢弃客户端，下次用全新的重连。
                        synchronized (gattLock) {
                            if (gatt != null && !connected) {
                                try {
                                    gatt.disconnect();
                                } catch (Throwable ignore) {
                                }
                                try {
                                    gatt.close();
                                } catch (Throwable ignore) {
                                }
                                gatt = null;
                            }
                        }
                        setConnState(ST_STANDBY, null);
                        Log.i(TAG, "建连等待 " + timeoutMs + "ms 未完成 → 丢弃客户端并保持待命");
                        scheduleReconnect("连接超时，客户端已重建");
                    }
                    return okNow;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                stopScan(ba);
                return false;
            }
            synchronized (gattLock) {
                return connectOk;
            }
        }
    }

    private BluetoothAdapter getAdapter() {
        if (adapter != null) {
            return adapter;
        }
        BluetoothManager bm = (BluetoothManager) ctx.getSystemService(Context.BLUETOOTH_SERVICE);
        adapter = bm == null ? null : bm.getAdapter();
        return adapter;
    }

    /**
     * v2.1：未授予 BLUETOOTH_CONNECT 时，connectGatt / gatt 操作都会抛 SecurityException。
     * 这类异常发生在主线程 Handler 里会直接杀掉整个进程（重装后首次启动实测崩溃）。
     */
    private boolean hasBleConnectPermission() {
        if (android.os.Build.VERSION.SDK_INT < 31) return true;
        return ctx.checkSelfPermission(
                android.Manifest.permission.BLUETOOTH_CONNECT)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    private volatile long lastGattConnectAt = 0L;   // 主动 gatt.connect() 节流
    private volatile BluetoothDevice lastSeenDevice; // 扫描回调里看到的实时车机设备
    private volatile long lastSeenDeviceAt = 0L;

    /** 守护扫描命中本车广播时调用：记下实时地址，连接时优先使用（车机随机地址会轮换）。 */
    public void noteAdvertisedDevice(BluetoothDevice dev, int rssi) {
        if (dev == null || rssi < -95) return;
        lastSeenDevice = dev;
        lastSeenDeviceAt = System.currentTimeMillis();
    }

    private void startScan(BluetoothAdapter ba) {
        // 权限未授予：只置失败态，不发起任何 GATT 调用（等用户授权后重新 ensureSession）。
        if (!hasBleConnectPermission()) {
            setConnState(ST_FAILED, "缺少蓝牙权限（附近设备/蓝牙），请到系统设置授予");
            signalConnect(false, "缺少蓝牙权限");
            return;
        }
        // 直连连接不再需要扫描：车端休眠时不广播，扫描扫不到就是白等。
        // 改为直接用绑定的 MAC 发起连接。若 gatt 已存在但未连接，用 gatt.connect()
        // 重连（保留 autoConnect 白名单，不丢失登记）；仅在 gatt==null 时首次
        // connectGatt 创建客户端。
        String mac = prefs.getString(K_BLE_MAC, "").trim().toUpperCase(Locale.US);
        BluetoothAdapter ba2 = getAdapter();
        if (ba2 == null) {
            signalConnect(false, "蓝牙不可用");
            return;
        }
        // v2.3：优先用扫描回调刚刚看到的实时车机地址。车机随机地址轮换后，
        // 继续连云端/旧广播里的 MAC 会永远超时（实测 guard.csv 反复 BLE未连接）。
        BluetoothDevice liveDev = lastSeenDevice;
        boolean liveFresh = liveDev != null
                && System.currentTimeMillis() - lastSeenDeviceAt < 30000L;
        if (mac.isEmpty() && !liveFresh) {
            sessionDesired = false;
            signalConnect(false, "未绑定车辆 MAC");
            setConnState(ST_FAILED, "未绑定车辆 MAC（先在蓝牙页扫描绑定）");
            return;
        }
        BluetoothDevice dev;
        if (liveFresh) {
            dev = liveDev;
            Log.i(TAG, "使用实时广播地址连接 " + dev.getAddress() + "（绑定 MAC=" + mac + "）");
        } else {
            try {
                dev = ba2.getRemoteDevice(mac);
            } catch (Throwable t) {
                Log.e(TAG, "getRemoteDevice 失败 MAC=" + mac, t);
                signalConnect(false, "MAC 非法: " + mac);
                setConnState(ST_FAILED, "绑定的车辆 MAC 非法");
                return;
            }
        }
        final String targetAddr = dev.getAddress().toUpperCase(Locale.US);
        // 换车/授权更新/地址轮换后：旧客户端必须丢弃，否则会一直连旧地址。
        synchronized (gattLock) {
            if (gatt != null) {
                String bound = "";
                try {
                    bound = gatt.getDevice().getAddress();
                } catch (Throwable ignore) {
                }
                if (bound != null && !bound.isEmpty() && !bound.equalsIgnoreCase(targetAddr)) {
                    Log.i(TAG, "目标车机地址变更 " + bound + " → " + targetAddr + "，重建客户端");
                    try {
                        gatt.disconnect();
                    } catch (Throwable ignore) {
                    }
                    try {
                        gatt.close();
                    } catch (Throwable ignore) {
                    }
                    gatt = null;
                    connected = false;
                }
            }
        }
        activeMac = targetAddr;
        setConnState(ST_CONNECTING, null);
        armStandbyLabel();
        synchronized (gattLock) {
            if (gatt != null) {
                // 已经 READY 时禁止再 gatt.connect()：这会把健康链路反复打断/重挂。
                if (connected) {
                    if (authReady) setConnState(ST_READY, null);
                    return;
                }
                long now = System.currentTimeMillis();
                // v2.3：autoConnect 在部分机型/车机上不会自发连上。节流只防抖，不能代替连接：
                // 曾经 5s 内直接 return，导致第二次解锁根本没发起连接、干等 8s 超时。
                if (now - lastGattConnectAt < 1500L) {
                    setConnState(ST_CONNECTING, null);
                    return;
                }
                lastGattConnectAt = now;
                Log.i(TAG, "主动重连：gatt.connect() " + targetAddr);
                boolean ok;
                try {
                    ok = gatt.connect();
                } catch (Throwable t) {
                    Log.e(TAG, "gatt.connect() 异常", t);
                    ok = false;
                }
                if (!ok) {
                    try {
                        gatt.close();
                    } catch (Throwable ignore) {
                    }
                    gatt = null;
                    signalConnect(false, "gatt.connect 返回 false，重建客户端");
                    scheduleReconnect("gatt.connect 失败");
                }
                return;
            }
            try {
                gatt = dev.connectGatt(ctx, true, gattCallback, BluetoothDevice.TRANSPORT_LE);
            } catch (Throwable t) {
                gatt = null;
                Log.e(TAG, "connectGatt 异常 addr=" + targetAddr, t);
                setConnState(ST_FAILED, "connectGatt 异常：" + t.getMessage());
                signalConnect(false, "connectGatt 异常");
                return;
            }
            gattCreatedAt = System.currentTimeMillis();
            linkWasUp = false;
            if (gatt == null) {
                Log.w(TAG, "connectGatt 返回 null（适配器忙/客户端槽位满）");
                signalConnect(false, "connectGatt null（适配器忙）");
                scheduleReconnect("connectGatt null");
            } else {
                Log.i(TAG, "直连发起: 白名单等车 addr=" + targetAddr + "（autoConnect，车端广播时自动连上）");
            }
        }
    }

    /** 扫描命中后的连接处理（保留给扫描绑定场景，直连不依赖扫描）。 */
    private void onScanHit(ScanResult result) {
        if (!isTarget(result)) {
            Log.i(TAG, "非目标广播 " + result.getDevice().getAddress());
            BluetoothAdapter ba = getAdapter();
            if (ba != null) startScan(ba);
            return;
        }
        BluetoothDevice dev = result.getDevice();
        Log.i(TAG, "连接目标 " + dev.getAddress());
        setConnState(ST_CONNECTING, null);
        synchronized (gattLock) {
            if (gatt != null) {
                // 已存在客户端：主动重连，不重复创建。
                Log.i(TAG, "扫描命中重连：gatt.connect()");
                boolean ok;
                try {
                    ok = gatt.connect();
                } catch (Exception e) {
                    Log.e(TAG, "gatt.connect() ex", e);
                    ok = false;
                }
                if (!ok) signalConnect(false, "gatt.connect 返回 false");
                return;
            }
            // autoConnect=true + TRANSPORT_LE：白名单等车（车端休眠/间歇广播也能连），
            // 并强制低功耗传输层（对齐 qinl BleDirectSession connectGatt(context,true,cb,2)）。
            try {
                gatt = dev.connectGatt(ctx, true, gattCallback, BluetoothDevice.TRANSPORT_LE);
            } catch (Throwable t) {
                gatt = null;
                Log.e(TAG, "connectGatt 异常（扫描命中）", t);
                setConnState(ST_FAILED, "connectGatt 异常：" + t.getMessage());
                signalConnect(false, "connectGatt 异常");
                return;
            }
            gattCreatedAt = System.currentTimeMillis();
            linkWasUp = false;
            if (gatt == null) {
                Log.w(TAG, "connectGatt 返回 null（适配器忙/客户端槽位满）");
                signalConnect(false, "connectGatt null（适配器忙）");
            }
        }
    }

    private void stopScan(BluetoothAdapter ba) {
        // 统一扫描器负责停止（扫描回调里已处理，此方法保留兼容调用）。
        ScanCoordinator.get().stop();
    }

    /**
     * 构建扫描过滤器。
     * 注意：本机型（vivo）上任何带过滤条件的扫描都会把返回的 ScanRecord.serviceData
     * 剥空（设备能扫到但回调判不出目标，日志实锤"无 serviceData"），
     * 因此直连也走**完全无过滤扫描**——目标判定全部在回调 isTarget 中完成（先查 MAC 白名单、
     * 再查 serviceData，与守护的识别规则一致）。连接时扫一次，功耗可接受。
     */
    private List<ScanFilter> buildScanFilters(String mac) {
        // 空列表 = 全量扫描（判定逻辑在回调里，不依赖系统过滤）。
        return new ArrayList<>();
    }

    private boolean isTarget(ScanResult r) {
        String mac = prefs.getString(K_BLE_MAC, "").trim().toUpperCase(Locale.US);
        String devMac = r.getDevice().getAddress().toUpperCase(Locale.US);
        if (!mac.isEmpty() && !devMac.equals(mac)) {
            Log.i(TAG, "MAC 不匹配: 白名单=" + mac + " 广播=" + devMac);
            return false;
        }
        ScanRecord rec = r.getScanRecord();
        if (rec == null) {
            Log.i(TAG, "无 scanRecord: " + devMac);
            return false;
        }
        Map<ParcelUuid, byte[]> sd = rec.getServiceData();
        if (sd == null || sd.isEmpty()) {
            Log.i(TAG, "无 serviceData: " + devMac);
            return false;
        }
        for (int id : ADV_SERVICE_UUIDS) {
            ParcelUuid key = parcelUuid(id);
            byte[] data = sd.get(key);
            // 对齐守护侧判定：首字节==0x01 即为目标车（serviceData 可为单字节）。
            if (data != null && data.length > 0 && (data[0] & 0xFF) == 0x01) {
                Log.i(TAG, "命中广播 serviceDataUuid=0x" + Integer.toHexString(id)
                        + " data=" + hex(data) + " rssi=" + r.getRssi());
                return true;
            }
        }
        Log.i(TAG, "非目标广播 serviceData=" + sd + " " + devMac);
        return false;
    }

    private final BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
            if (!isCurrentGatt(g)) {
                Log.i(TAG, "忽略旧 GATT 回调 status=" + status + " newState=" + newState);
                return;
            }
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                boolean alreadyReady;
                synchronized (gattLock) {
                    alreadyReady = connected;
                }
                if (alreadyReady) {
                    Log.w(TAG, "重复 CONNECTED 回调，忽略（已 READY）");
                    return;
                }
                Log.i(TAG, "GATT connected status=" + status);
                linkWasUp = true;
                handler.removeCallbacks(reconnectTask);
                stopRssiPoll();
                cancelStandbyLabel();
                reconnectAttempt = 0;
                auth.invalidateSession("新建 GATT 连接");
                authReady = false;
                authDetail = "";
                publishAuthState();
                linkGeneration++;
                sessionGeneration = -1;
                synchronized (gattLock) {
                    connected = false;
                    cccdOk = false;
            cccdConfirmed = false;
                    mtuSettled = false;
                    cccdWriteStarted = false;
                    readySignaled = false;
                    currentMtu = MTU_MIN;
                }
                setConnState(ST_DISCOVERING, null);
                try {
                    if (!g.discoverServices()) {
                        failReady("discoverServices 未入队");
                        return;
                    }
                } catch (Throwable t) {
                    failReady("discoverServices 异常: " + t);
                    return;
                }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                Log.i(TAG, "GATT disconnected status=" + status);
                rollbackBondState();
                stopRssiPoll();
                cancelReadyTimers();
                cancelStandbyLabel();
                // 断链后旧随机数/会话密钥必然失效，下一次控车必须重新握手。
                auth.invalidateSession("链路断开 status=" + status);
                authReady = false;
                authDetail = "";
                publishAuthState();
                sessionGeneration = -1;
                BluetoothGatt dead = null;
                synchronized (gattLock) {
                    connected = false;
                    sendChar = null;
                    recvChar = null;
                    cccdOk = false;
            cccdConfirmed = false;
                    mtuSettled = false;
                    cccdWriteStarted = false;
                    readySignaled = false;
                    currentMtu = MTU_MIN;
                    // status=0 的正常断开保留 gatt（autoConnect 白名单登记）；
                    // 133 等异常断开直接丢弃客户端，避免在坏状态上反复 connect()。
                    if (status != BluetoothGatt.GATT_SUCCESS && gatt == g) {
                        dead = gatt;
                        gatt = null;
                    }
                }
                if (dead != null) {
                    try {
                        dead.close();
                    } catch (Throwable ignore) {
                    }
                }
                // 唤醒仍在 ensureConnected 等待的线程，避免白等 8s。
                signalConnect(false, "GATT 断开 status=" + status);
                if (sessionDesired && !userWantsDisconnect) {
                    // 原版语义：断开不是终点，回到待命并立即排队自愈。
                    setConnState(ST_STANDBY, null);
                    scheduleReconnect("GATT 断开 status=" + status);
                } else {
                    setConnState(ST_DISCONNECTED, null);
                }
                return;
            }
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt g, int status) {
            if (!isCurrentGatt(g)) {
                return;
            }
            if (status != BluetoothGatt.GATT_SUCCESS) {
                failReady("discoverServices status=" + status);
                return;
            }
            // 新连接的服务发现从干净接收缓冲开始，避免上一连接的残帧串进来。
            synchronized (rxBuf) {
                rxBuf.reset();
            }
            // M4.2：精确 UUID → 00003008 前缀 → 任意同时具备 write+notify 的服务。
            BluetoothGattService service = pickService(g);
            if (service == null) {
                failReady("未找到车控服务（精确/00003008/write+notify 均未命中）");
                return;
            }
            // 写/通知特征同样按属性兜底；prefs 覆盖优先。
            BluetoothGattCharacteristic snd = pickChar(g,
                    cfgUuid(K_BLE_SEND_UUID, UUID_SEND),
                    BluetoothGattCharacteristic.PROPERTY_WRITE
                            | BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE);
            BluetoothGattCharacteristic rcv = pickChar(g,
                    cfgUuid(K_BLE_RECV_UUID, UUID_RECV),
                    BluetoothGattCharacteristic.PROPERTY_NOTIFY
                            | BluetoothGattCharacteristic.PROPERTY_INDICATE);
            if (snd == null) {
                failReady("未找到可写特征（write/write_no_response）");
                return;
            }
            if (rcv == null) {
                failReady("未找到通知特征（notify/indicate）");
                return;
            }
            int props = snd.getProperties();
            boolean noResp = (props & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0;
            boolean withResp = (props & BluetoothGattCharacteristic.PROPERTY_WRITE) != 0;
            if (!noResp && !withResp) {
                failReady("写特征不具备 WRITE 属性 props=0x" + Integer.toHexString(props));
                return;
            }
            // 优先 NO_RESPONSE（qinl 同款）：减少 ATT 往返，配合 200ms 空闲墙。
            writeWithResponse = withResp && !noResp;
            snd.setWriteType(writeWithResponse
                    ? BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                    : BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
            synchronized (gattLock) {
                sendChar = snd;
                recvChar = rcv;
                cccdOk = false;
            cccdConfirmed = false;
                mtuSettled = false;
                cccdWriteStarted = false;
                readySignaled = false;
                currentMtu = MTU_MIN;
            }
            Log.i(TAG, "车控服务=" + service.getUuid()
                    + " 写=" + snd.getUuid() + " props=0x" + Integer.toHexString(props)
                    + " 收=" + rcv.getUuid() + " props=0x" + Integer.toHexString(rcv.getProperties())
                    + " noResponse=" + !writeWithResponse);
            if (!g.setCharacteristicNotification(rcv, true)) {
                failReady("setCharacteristicNotification false");
                return;
            }
            if (rcv.getDescriptor(UUID_CCCD) == null) {
                failReady("CCCD 缺失");
                return;
            }
            // 原版节奏：CCCD 入队后立刻开始认证，不再等 MTU 回调（MTU 只影响后续分片）。
            try {
                if (g.requestMtu(MTU_TARGET)) {
                    Log.i(TAG, "requestMtu(" + MTU_TARGET + ") 已请求（不阻塞认证）");
                }
            } catch (Throwable t) {
                Log.w(TAG, "requestMtu 异常，继续用默认 MTU", t);
            }
            startCccdWrite();
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor descriptor, int status) {
            if (!isCurrentGatt(g) || descriptor == null || !UUID_CCCD.equals(descriptor.getUuid())) {
                return;
            }
            cancelCccdTimeout();
            if (status != BluetoothGatt.GATT_SUCCESS) {
                // CCCD 写失败必须直接失败，绝不继续认证（审计 M4.1）。
                failReady("CCCD 写入失败 status=" + status);
                return;
            }
            Log.i(TAG, "CCCD 写入确认 status=0，通知已生效");
            cccdConfirmed = true;
            cccdOk = true;
            maybeCompleteReady();
            // 块2：CCCD 确认后发起 createBond 配对。失败/取消只记日志，
            // 绝不 failReady、不断链，认证/控车照常走无配对路径。
            initiateBondAfterCccd();
        }

        @Override
        public void onCharacteristicRead(BluetoothGatt g, BluetoothGattCharacteristic characteristic, int status) {
            if (!isCurrentGatt(g)) {
                return;
            }
            // API 26–32 旧签名：值需从 characteristic.getValue() 取。
            if (status == BluetoothGatt.GATT_SUCCESS && characteristic.getValue() != null
                    && characteristic.getValue().length > 0) {
                Log.i(TAG, "read 回包 " + hex(characteristic.getValue())
                        + " len=" + characteristic.getValue().length);
                handleNotification(characteristic.getValue());
            }
        }

        // API 33+ 新签名：value 直接传入。不加 @Override——编译基类在部分配置下
        // 不暴露该重载，运行时按签名匹配由系统回调。
        public void onCharacteristicRead(BluetoothGatt g, BluetoothGattCharacteristic characteristic, byte[] value) {
            if (!isCurrentGatt(g)) {
                return;
            }
            if (value != null && value.length > 0) {
                Log.i(TAG, "read 回包 " + hex(value) + " len=" + value.length);
                handleNotification(value);
            }
        }

        @Override
        public void onMtuChanged(BluetoothGatt g, int mtu, int status) {
            if (!isCurrentGatt(g)) {
                return;
            }
            cancelMtuFallback();
            synchronized (gattLock) {
                currentMtu = status == BluetoothGatt.GATT_SUCCESS ? mtu : MTU_MIN;
                mtuSettled = true;
            }
            Log.i(TAG, "onMtuChanged mtu=" + currentMtu + " status=" + status);
            startCccdWrite();
            maybeCompleteReady();
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic characteristic, int status) {
            if (!isCurrentGatt(g)) {
                return;
            }
            writeStatus = status;
            CountDownLatch l = writeLatch;
            if (l != null) {
                l.countDown();
            }
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic characteristic) {
            if (!isCurrentGatt(g)) {
                return;
            }
            byte[] value = characteristic.getValue();
            if (value != null) {
                handleNotification(value);
            }
        }

        @Override
        public void onReadRemoteRssi(BluetoothGatt g, int rssi, int status) {
            if (!isCurrentGatt(g)) {
                return;
            }
            // 任何 RSSI 回调都证明 ATT 层还活着（即使本次读数无效）。
            lastRssiReplyAt = System.currentTimeMillis();
            if (status != BluetoothGatt.GATT_SUCCESS || rssi >= 0 || rssi < -127) {
                Log.w(TAG, "onReadRemoteRssi 无效 status=" + status + " rssi=" + rssi);
                return;
            }
            lastRssi = rssi;
            final long ts = System.currentTimeMillis();
            final RssiListener l = rssiListener;
            if (l != null) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            l.onRssi(rssi, ts);
                        } catch (Throwable t) {
                            Log.w(TAG, "RssiListener 异常", t);
                        }
                    }
                });
            }
        }
    };

    /** GATT 回调是否来自当前客户端（失败重连后旧回调直接忽略）。 */
    private boolean isCurrentGatt(BluetoothGatt g) {
        BluetoothGatt cur;
        synchronized (gattLock) {
            cur = gatt;
        }
        return cur != null && cur == g;
    }

    /** 服务选择：prefs 覆盖 → 精确 BYD UUID → 00003008 前缀 → 同时具备 write+notify 的服务。 */
    private BluetoothGattService pickService(BluetoothGatt g) {
        List<BluetoothGattService> services = g.getServices();
        if (services == null) {
            return null;
        }
        UUID cfg = cfgUuid(K_BLE_SERVICE_UUID, null);
        if (cfg != null) {
            for (BluetoothGattService s : services) {
                if (cfg.equals(s.getUuid())) {
                    Log.i(TAG, "使用 prefs 服务覆盖 " + cfg);
                    return s;
                }
            }
            Log.w(TAG, "prefs 服务覆盖未命中，回退默认: " + cfg);
        }
        UUID exact = UUID.fromString(UUID_SERVICE);
        for (BluetoothGattService s : services) {
            if (exact.equals(s.getUuid())) {
                return s;
            }
        }
        for (BluetoothGattService s : services) {
            if (s.getUuid().toString().toLowerCase(Locale.US).startsWith("00003008")) {
                Log.i(TAG, "服务兜底命中 00003008 前缀: " + s.getUuid());
                return s;
            }
        }
        for (BluetoothGattService s : services) {
            if (hasWriteChar(s) && hasNotifyChar(s)) {
                Log.i(TAG, "服务兜底命中 write+notify: " + s.getUuid());
                return s;
            }
        }
        return null;
    }

    private static boolean hasWriteChar(BluetoothGattService s) {
        for (BluetoothGattCharacteristic c : s.getCharacteristics()) {
            if ((c.getProperties() & (BluetoothGattCharacteristic.PROPERTY_WRITE
                    | BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE)) != 0) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasNotifyChar(BluetoothGattService s) {
        for (BluetoothGattCharacteristic c : s.getCharacteristics()) {
            if ((c.getProperties() & (BluetoothGattCharacteristic.PROPERTY_NOTIFY
                    | BluetoothGattCharacteristic.PROPERTY_INDICATE)) != 0) {
                return true;
            }
        }
        return false;
    }

    /** 特征选择：prefs 覆盖 → 任意服务精确 UUID → 任意具备目标属性的特征。 */
    private BluetoothGattCharacteristic pickChar(BluetoothGatt g, UUID want, int needProps) {
        List<BluetoothGattService> services = g.getServices();
        if (services == null) {
            return null;
        }
        if (want != null) {
            BluetoothGattService pref = pickService(g);
            if (pref != null) {
                BluetoothGattCharacteristic c = pref.getCharacteristic(want);
                if (c != null && (c.getProperties() & needProps) != 0) {
                    return c;
                }
            }
            for (BluetoothGattService s : services) {
                BluetoothGattCharacteristic c = s.getCharacteristic(want);
                if (c != null && (c.getProperties() & needProps) != 0) {
                    Log.i(TAG, "特征精确命中 " + want + " @ " + s.getUuid());
                    return c;
                }
            }
            Log.w(TAG, "特征覆盖/默认 UUID 未命中，按属性兜底: " + want);
        }
        BluetoothGattService pref = pickService(g);
        if (pref != null) {
            for (BluetoothGattCharacteristic c : pref.getCharacteristics()) {
                if ((c.getProperties() & needProps) != 0) {
                    Log.i(TAG, "特征属性兜底（首选服务） " + c.getUuid());
                    return c;
                }
            }
        }
        for (BluetoothGattService s : services) {
            for (BluetoothGattCharacteristic c : s.getCharacteristics()) {
                if ((c.getProperties() & needProps) != 0) {
                    Log.i(TAG, "特征属性兜底 " + c.getUuid() + " @ " + s.getUuid());
                    return c;
                }
            }
        }
        return null;
    }

    /** prefs UUID 覆盖；空值返回 def，非法值记录后也回退 def。 */
    private UUID cfgUuid(String key, String def) {
        String raw = prefs.getString(key, "");
        if (raw == null || raw.trim().isEmpty()) {
            return def == null ? null : UUID.fromString(def);
        }
        try {
            return UUID.fromString(raw.trim());
        } catch (Exception e) {
            Log.w(TAG, "prefs UUID 非法 " + key + "=" + raw + "，回退 " + def);
            return def == null ? null : UUID.fromString(def);
        }
    }

    /** CCCD 写入（MTU 落地后调用）；只有 onDescriptorWrite 成功才允许 READY。 */
    private void startCccdWrite() {
        BluetoothGatt g;
        BluetoothGattCharacteristic rcv;
        synchronized (gattLock) {
            if (cccdWriteStarted || cccdOk) {
                return;
            }
            cccdWriteStarted = true;
            g = gatt;
            rcv = recvChar;
        }
        if (g == null || rcv == null) {
            return;
        }
        BluetoothGattDescriptor cccd = rcv.getDescriptor(UUID_CCCD);
        if (cccd == null) {
            failReady("CCCD 缺失");
            return;
        }
        boolean queued;
        try {
            cccd.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
            queued = g.writeDescriptor(cccd);
        } catch (Throwable t) {
            failReady("CCCD 写入异常: " + t);
            return;
        }
        if (!queued) {
            failReady("CCCD 写入失败（未入队）");
            return;
        }
        Log.i(TAG, "CCCD 写已入队 → 立即开始认证（不再等 MTU/描述符回调）");
        // 原版同款：写描述符入队即视为通知通道已配置，先发认证；
        // onDescriptorWrite 失败会立刻 failReady 断开重连，避免在坏链路上空耗。
        cccdOk = true;
        maybeCompleteReady();
        cccdTimeoutTask = new Runnable() {
            @Override
            public void run() {
                if (!cccdConfirmed) {
                    failReady("CCCD 写回调超时 " + CCCD_TIMEOUT_MS + "ms");
                }
            }
        };
        handler.postDelayed(cccdTimeoutTask, CCCD_TIMEOUT_MS);
    }

    /**
     * 块2：CCCD 确认后发起 createBond。
     * - 已 BONDED / 注入缺失：跳过（记原因，不阻断）；
     * - createBond() false / BOND_NONE：只记日志，不 failReady、不断链；
     * - BroadcastReceiver 监听 ACTION_BOND_STATE_CHANGED，failReady/disconnect 清理时注销。
     */
    private void initiateBondAfterCccd() {
        try {
            BluetoothDevice dev = null;
            BluetoothGatt g;
            synchronized (gattLock) {
                g = gatt;
            }
            if (g != null) {
                dev = g.getDevice();
            }
            final BluetoothDevice target = dev;
            final boolean initiate = bondCoordinator.shouldInitiateBond(
                    target == null ? null : new BondCoordinator.BondDevice() {
                        @Override
                        public String getAddress() {
                            return target.getAddress();
                        }

                        @Override
                        public int getBondState() {
                            try {
                                return target.getBondState();
                            } catch (Throwable t) {
                                return BondCoordinator.BOND_NONE;
                            }
                        }
                    },
                    new BondCoordinator.BondStarter() {
                        @Override
                        public boolean createBond() {
                            try {
                                return target.createBond();
                            } catch (Throwable t) {
                                Log.w(TAG, "createBond 异常（不阻断认证）: " + t);
                                return false;
                            }
                        }
                    });
            if (!initiate) {
                Log.i(TAG, "配对判定: 跳过 createBond（"
                        + (bondCoordinator.lastSkipReason().isEmpty() ? "已 BONDED" : bondCoordinator.lastSkipReason())
                        + "）");
                return;
            }
            registerBondReceiver();
            boolean ok = false;
            try {
                ok = target.createBond();
            } catch (Throwable t) {
                Log.w(TAG, "createBond 异常（不阻断认证）: " + t);
                ok = false;
            }
            bondCoordinator.onCreateBondResult(ok);
            if (!ok) {
                Log.i(TAG, "配对发起失败（createBond=false），不阻断认证继续");
            } else {
                Log.i(TAG, "配对已发起，等待 ACTION_BOND_STATE_CHANGED");
            }
        } catch (Throwable t) {
            Log.w(TAG, "配对流程异常（不阻断认证）: " + t);
        }
    }

    /** 注册 bond 状态广播；重复注册幂等。 */
    private void registerBondReceiver() {
        if (bondReceiverRegistered) {
            return;
        }
        bondReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (!android.bluetooth.BluetoothDevice.ACTION_BOND_STATE_CHANGED.equals(intent.getAction())) {
                    return;
                }
                int state = intent.getIntExtra(android.bluetooth.BluetoothDevice.EXTRA_BOND_STATE,
                        BondCoordinator.BOND_NONE);
                bondCoordinator.onBondStateChanged(state);
                if (state == BondCoordinator.BOND_NONE) {
                    Log.i(TAG, "配对失败/取消（BOND_NONE），不阻断认证继续");
                } else if (state == BondCoordinator.BOND_BONDED) {
                    Log.i(TAG, "配对完成（BONDED）");
                }
            }
        };
        try {
            ctx.registerReceiver(bondReceiver,
                    new IntentFilter(android.bluetooth.BluetoothDevice.ACTION_BOND_STATE_CHANGED));
            bondReceiverRegistered = true;
        } catch (Throwable t) {
            Log.w(TAG, "bond receiver 注册失败（配对状态改由发起结果跟踪）: " + t);
            bondReceiverRegistered = false;
        }
    }

    /** 注销 bond 状态广播；重复调用幂等。 */
    private void unregisterBondReceiver() {
        if (!bondReceiverRegistered) {
            return;
        }
        bondReceiverRegistered = false;
        BroadcastReceiver r = bondReceiver;
        bondReceiver = null;
        if (r == null) {
            return;
        }
        try {
            ctx.unregisterReceiver(r);
        } catch (Throwable t) {
            Log.w(TAG, "bond receiver 注销异常: " + t);
        }
    }

    /** failReady/disconnect 清理点共用的 bond 状态回滚。 */
    private void rollbackBondState() {
        unregisterBondReceiver();
        bondCoordinator.reset();
    }

    /** 就绪门：CCCD 确认 + MTU 落地（或超时兜底）后才 READY。 */
    private void maybeCompleteReady() {
        synchronized (gattLock) {
            if (readySignaled || !cccdOk) {
                return;
            }
            if (gatt == null || sendChar == null || recvChar == null) {
                return;
            }
            connected = true;
            readySignaled = true;
        }
        cancelReadyTimers();
        cancelStandbyLabel();
        reconnectAttempt = 0;
        Log.i(TAG, "GATT ready（CCCD+MTU 均已落地） writeWithResponse=" + writeWithResponse
                + " mtu=" + currentMtu);
        // 传输就绪 ≠ 车钥匙就绪：先显示认证中，认证成功才允许显示「已直连」。
        setConnState(ST_AUTHING, null);
        signalConnect(true, null);
        // 认证期间不读 RSSI/recv：避免 ATT 往返和 APP_RND/AUTH 抢 GATT 队列。
        prefetchAuth();
    }

    /**
     * 连接就绪后预热认证（原版在 LIVE 前完成握手）。
     * 串行在控车线程上执行，认证期间用户点控车会排在后面，不会重复握手。
     */
    private void prefetchAuth() {
        try {
            controlExecutor().execute(new Runnable() {
                @Override
                public void run() {
                    if (!isConnected()) return;
                    try {
                        int rc = authenticateIfNeeded();
                        if (rc == 0) {
                            authReady = true;
                            authDetail = "";
                            authRetryCount = 0;
                            publishAuthState();
                            setConnState(ST_READY, null);
                            startRssiPoll();
                            Log.i(TAG, "连接后预热认证通过，车钥匙就绪");
                        } else {
                            authReady = false;
                            authDetail = "认证未完成（" + rc + "）";
                            publishAuthState();
                            setConnState(ST_AUTH_FAILED, authDetail);
                            startRssiPoll();
                            scheduleAuthRetry(rc);
                            Log.w(TAG, "连接后预热认证未通过 rc=" + rc + "，稍后自动重试");
                        }
                    } catch (Throwable t) {
                        authReady = false;
                        authDetail = "认证异常";
                        publishAuthState();
                        setConnState(ST_AUTH_FAILED, authDetail);
                        startRssiPoll();
                        scheduleAuthRetry(RCODE_NO_RESPONSE);
                        Log.w(TAG, "预热认证异常: " + t);
                    }
                }
            });
        } catch (Throwable t) {
            Log.w(TAG, "预热认证入队失败: " + t);
        }
    }

    /**
     * 认证失败自愈：0x60/超时/车端拒绝最多重连 3 次，指数退避。
     * 0x61（钥匙号/ID 不匹配）不自动重试，避免无意义空转，交由 UI 提示重新授权。
     */
    private void scheduleAuthRetry(int rc) {
        if (rc == RCODE_ID_FAIL) return;
        if (!sessionDesired || userWantsDisconnect) return;
        if (authRetryCount >= 3) return;
        authRetryCount++;
        final long delay = 1200L * authRetryCount;
        Log.i(TAG, "认证失败自动重试 " + authRetryCount + "/3，延迟 " + delay + "ms");
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (authReady || userWantsDisconnect) return;
                nudgeReconnect("认证失败自动重试");
            }
        }, delay);
    }

    /**
     * 主动读一次 recv 特征值：部分车端需收到 READ 才启动状态机。
     * 延迟到认证之后执行，避免和首帧写抢 GATT 队列。
     */
    private void scheduleRecvRead() {
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                BluetoothGatt g;
                BluetoothGattCharacteristic rcv;
                synchronized (gattLock) {
                    g = gatt;
                    rcv = recvChar;
                }
                if (g == null || rcv == null || !connected) {
                    return;
                }
                if ((rcv.getProperties() & BluetoothGattCharacteristic.PROPERTY_READ) == 0) {
                    return;
                }
                try {
                    if (g.readCharacteristic(rcv)) {
                        Log.i(TAG, "主动 read recvChar 已触发（触发车端状态机）");
                    }
                } catch (Throwable ignore) {
                }
            }
        }, 2000L);
    }

    /** 就绪失败统一收尾：断链、清半状态、唤醒等待者。任何失败分支必须 return。 */
    private void failReady(String reason) {
        Log.e(TAG, "连接就绪失败: " + reason);
        rollbackBondState();
        stopRssiPoll();
        cancelReadyTimers();
        auth.invalidateSession("连接未就绪: " + reason);
        sessionGeneration = -1;
        BluetoothGatt old;
        synchronized (gattLock) {
            connected = false;
            sendChar = null;
            recvChar = null;
            cccdOk = false;
            cccdConfirmed = false;
            mtuSettled = false;
            cccdWriteStarted = false;
            readySignaled = false;
            currentMtu = MTU_MIN;
            old = gatt;
            gatt = null;
        }
        signalConnect(false, reason);
        if (old != null) {
            try {
                old.disconnect();
            } catch (Throwable ignore) {
            }
            try {
                old.close();
            } catch (Throwable ignore) {
            }
        }
        if (sessionDesired && !userWantsDisconnect) {
            // 服务/CCCD 类失败也按原版回「待命」并重建，不把状态钉死在 FAILED。
            setConnState(ST_STANDBY, null);
            scheduleReconnect(reason);
        } else {
            setConnState(ST_FAILED, reason);
        }
    }

    private void cancelReadyTimers() {
        cancelMtuFallback();
        cancelCccdTimeout();
    }

    private void cancelMtuFallback() {
        if (mtuFallbackTask != null) {
            handler.removeCallbacks(mtuFallbackTask);
            mtuFallbackTask = null;
        }
    }

    private void cancelCccdTimeout() {
        if (cccdTimeoutTask != null) {
            handler.removeCallbacks(cccdTimeoutTask);
            cccdTimeoutTask = null;
        }
    }

    // ---------------- GATT RSSI ----------------

    private final Runnable rssiPollTask = new Runnable() {
        @Override
        public void run() {
            BluetoothGatt g;
            synchronized (gattLock) {
                g = gatt;
            }
            if (g == null || !connected) {
                return;
            }
            long now = System.currentTimeMillis();
            if (lastRssiReplyAt > 0 && now - lastRssiReplyAt > RSSI_STALE_MS) {
                nudgeReconnect("GATT RSSI " + RSSI_STALE_MS + "ms 无回包");
                return;
            }
            try {
                if (!g.readRemoteRssi()) {
                    Log.w(TAG, "readRemoteRssi 未接受（下个周期继续）");
                }
            } catch (Throwable t) {
                Log.w(TAG, "readRemoteRssi 异常: " + t);
            }
            handler.postDelayed(this, RSSI_POLL_MS);
        }
    };

    private void startRssiPoll() {
        handler.removeCallbacks(rssiPollTask);
        lastRssiReplyAt = System.currentTimeMillis();
        handler.postDelayed(rssiPollTask, RSSI_POLL_MS);
        Log.i(TAG, "GATT RSSI 采样启动，周期 " + RSSI_POLL_MS + "ms");
    }

    private void stopRssiPoll() {
        handler.removeCallbacks(rssiPollTask);
    }

    private void signalConnect(boolean ok, String err) {
        synchronized (gattLock) {
            if (!ok) {
                connected = false;
            }
            connectOk = ok;
            connectErr = err;
            if (connectLatch != null) {
                connectLatch.countDown();
            }
        }
        // 连接状态机：常驻会话下的失败只表示「现在没连上」，回到待命等自愈；
        // 只有未登记会话（配置错误/用户断开）才显示 FAILED。
        if (!ok) {
            if (sessionDesired && !userWantsDisconnect) {
                setConnState(ST_STANDBY, null);
            } else {
                setConnState(ST_FAILED, err == null ? "unknown" : err);
            }
        }
    }

    private String lastConnectErr() {
        synchronized (gattLock) {
            return connectErr == null ? "unknown" : connectErr;
        }
    }

    // ---------------- 写通道 ----------------

    private boolean writeFrame(byte[] frame) {
        BluetoothGatt g;
        BluetoothGattCharacteristic ch;
        boolean withResponse;
        int maxWrite;
        synchronized (gattLock) {
            if (gatt == null || sendChar == null) {
                return false;
            }
            g = gatt;
            ch = sendChar;
            withResponse = writeWithResponse;
            // R9：按实际协商 MTU 分片（帧≤20B，但 MTU 更稳时写通道不易超时/丢包）。
            maxWrite = Math.max(3, currentMtu - 3);
        }
        // 200ms 写空闲墙：距上一帧不足 200ms 时补等（qinl WRITE_IDLE_MS）。
        long sinceLast = System.currentTimeMillis() - lastWriteAt;
        if (lastWriteAt > 0 && sinceLast < WRITE_IDLE_MS) {
            if (!sleepQuiet(WRITE_IDLE_MS - sinceLast)) {
                return false;
            }
        }
        for (int off = 0; off < frame.length; off += maxWrite) {
            int len = Math.min(maxWrite, frame.length - off);
            byte[] chunk = Arrays.copyOfRange(frame, off, off + len);
            boolean chunkDone = false;
            for (int attempt = 1; attempt <= WRITE_MAX_TRIES; attempt++) {
                CountDownLatch latch = withResponse ? new CountDownLatch(1) : null;
                if (latch != null) {
                    writeLatch = latch;
                    writeStatus = -1;
                }
                ch.setValue(chunk);
                boolean accepted;
                try {
                    // 单参 writeCharacteristic(ch)：写类型已由 onServicesDiscovered 的
                    // setWriteType 设定（优先 WRITE_TYPE_NO_RESPONSE），兼容 minSdk26。
                    accepted = g.writeCharacteristic(ch);
                } catch (Exception e) {
                    Log.e(TAG, "writeCharacteristic ex", e);
                    accepted = false;
                }
                if (!accepted) {
                    Log.w(TAG, "writeCharacteristic not accepted attempt=" + attempt
                            + "/" + WRITE_MAX_TRIES + " len=" + chunk.length);
                    if (attempt < WRITE_MAX_TRIES && !sleepQuiet(WRITE_RETRY_GAP_MS)) {
                        return false;
                    }
                    continue;
                }
                lastWriteAt = System.currentTimeMillis();
                if (!withResponse) {
                    chunkDone = true;
                    break;
                }
                try {
                    boolean done = latch.await(3000, TimeUnit.MILLISECONDS);
                    if (!done || writeStatus != BluetoothGatt.GATT_SUCCESS) {
                        // 已入队的写不再重发，避免车端重复执行控制帧。
                        Log.w(TAG, "write chunk 回调失败 status=" + writeStatus);
                        return false;
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
                chunkDone = true;
                break;
            }
            if (!chunkDone) {
                return false;
            }
            // 写完一个分片后 40ms 步进，再发下一片。
            if (!sleepQuiet(WRITE_STEP_MS)) {
                return false;
            }
        }
        return true;
    }

    private static boolean sleepQuiet(long ms) {
        if (ms <= 0) {
            return true;
        }
        try {
            Thread.sleep(ms);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    // ---------------- 接收重组 ----------------

    private void handleNotification(byte[] value) {
        rememberFrame("RX", value);
        byte[] data;
        synchronized (rxBuf) {
            rxBuf.write(value, 0, value.length);
            data = rxBuf.toByteArray();
            rxBuf.reset();
        }
        int i = 0;
        while (i + 7 <= data.length) {
            int magic = ((data[i] & 0xFF) << 8) | (data[i + 1] & 0xFF);
            int need;
            if (magic == BydFrameCodec.MAGIC_A55A || magic == BydFrameCodec.MAGIC_5AA5) {
                need = BydFrameCodec.FIXED_FRAME_LEN;
            } else if (magic == BydFrameCodec.MAGIC_5BB5) {
                // R2：5BB5 固定 20 字节，无长度/CRC，仅校验尾部
                need = BydFrameCodec.FIXED_FRAME_LEN;
            } else if (magic == BydFrameCodec.MAGIC_B55B || magic == BydFrameCodec.MAGIC_C55C) {
                if (i + 4 > data.length) {
                    break;
                }
                need = (data[i + 3] & 0xFF) + 7;
            } else {
                if (i + 2 <= data.length) {
                    Log.w(TAG, "未知帧 magic=0x" + Integer.toHexString(magic)
                            + "，丢弃并继续找帧头 hex=" + hex(Arrays.copyOfRange(data, i,
                            Math.min(data.length, i + 20))));
                }
                i++;
                continue;
            }
            if (i + need > data.length) {
                break;
            }
            byte[] frame = Arrays.copyOfRange(data, i, i + need);
            if (magic == BydFrameCodec.MAGIC_5BB5) {
                // R2：加密帧不走 CRC，直接交给密文通道解密校验
                dispatchEncrypted(frame);
            } else {
                DecodedFrame decoded = codec.decode(frame);
                if (decoded.crcOk) {
                    dispatch(decoded);
                } else {
                    Log.w(TAG, "CRC错误，丢弃帧 " + hex(frame));
                }
            }
            i += need;
        }
        if (i < data.length) {
            synchronized (rxBuf) {
                rxBuf.write(data, i, data.length - i);
            }
        }
    }

    private void dispatch(DecodedFrame decoded) {
        Log.i(TAG, "收到帧 seq=" + decoded.seqNo + " type=0x" + Integer.toHexString(decoded.typeCode)
                + " crc=" + decoded.crcOk + " hex=" + hex(decoded.raw));
        // 0x3D 明文车况帧（A 组）：CRC 已通过，交解析器与监听器。
        if (decoded.typeCode == VehicleStatusFrameParser.TYPE_VEHICLE_STATUS) {
            VehicleStatusFrameParser.VehicleStatus vs =
                    VehicleStatusFrameParser.parseFixedFrame(decoded.raw);
            if (vs != null) {
                notifyVehicleStatus(vs);
            }
        }
        // 状态订阅推送帧（P0-3）：0x23/0x28/0x32/0x36，交订阅协调器。
        // 明文帧去掉 2 字节 magic，使载荷 [0]=type，与 qinl 的 pl 下标一致。
        if (isStatePushType(decoded.typeCode)) {
            notifyStatePush(decoded.typeCode, codec.toDataInfo(decoded.raw));
        }
        Pending p = peekPending(decoded.seqNo);

        // 0x2B 是 NewBtKeyAuth 认证结果帧的容器类型：code=0x01 才是成功。
        // 认证等待期必须把它交给 authenticateIfNeeded 解析，不能无条件判失败。
        if (decoded.typeCode == BydFrameCodec.TYPE_AUTH_FAIL) {
            if (p != null && p.kind == Pending.KIND_AUTH_RESULT) {
                clearPending(p);
                p.plain = decoded;
                p.latch.countDown();
                return;
            }
            int authCode = BydFrameCodec.parseAuthCode(decoded);
            if (authCode == BydAuthStateMachine.RESP_AUTH_OK) {
                // LIVE 期重复出现的认证成功帧：只记录，不作废会话。
                Log.i(TAG, "收到重复认证结果 0x2B/1，忽略");
                return;
            }
            Log.w(TAG, "车端 0x2B 认证结果 code=0x" + Integer.toHexString(authCode)
                    + "（非 1），作废当前会话");
            auth.invalidateSession("收到 0x2B code=0x" + Integer.toHexString(authCode));
            authReady = false;
            authDetail = "车端认证失败 0x" + Integer.toHexString(authCode);
            publishAuthState();
            if (connected) setConnState(ST_AUTH_FAILED, authDetail);
            sessionGeneration = -1;
            if (p != null) {
                clearPending(p);
                p.reauthType = BydFrameCodec.TYPE_AUTH_FAIL;
                p.latch.countDown();
            }
            return;
        }

        // 0x2A：认证阶段是随机数应答；会话中则是车端要求重新认证的挑战。
        if (decoded.typeCode == BydFrameCodec.TYPE_VEHICLE_RND) {
            if (p != null && p.kind == Pending.KIND_AUTH_RND) {
                clearPending(p);
                p.plain = decoded;
                p.latch.countDown();
                return;
            }
            Log.w(TAG, "会话中收到 0x2A 挑战，作废 SESSION，下次控车前重新认证");
            auth.invalidateSession("收到 0x2A 挑战");
            authReady = false;
            authDetail = "车端要求重新认证";
            publishAuthState();
            if (connected) setConnState(ST_AUTH_FAILED, authDetail);
            sessionGeneration = -1;
            if (p != null) {
                clearPending(p);
                p.reauthType = BydFrameCodec.TYPE_VEHICLE_RND;
                p.latch.countDown();
            }
            return;
        }

        if (p == null) {
            return;
        }
        // 等随机数应答时，只接受 0x2A（上面已处理 0x2A/0x2B），其它帧丢弃继续等。
        if (p.kind == Pending.KIND_AUTH_RND) {
            Log.w(TAG, "丢弃非 0x2A 帧 type=0x" + Integer.toHexString(decoded.typeCode));
            return;
        }
        // 等认证结果时，只接受像认证结果的帧，避免周期状态帧里的 0x01 被误判为认证成功。
        if (p.kind == Pending.KIND_AUTH_RESULT && !BydFrameCodec.looksLikeAuthResult(decoded)) {
            Log.w(TAG, "丢弃疑似非认证结果帧 type=0x" + Integer.toHexString(decoded.typeCode)
                    + " payload=" + hex(decoded.payload));
            return;
        }
        // 控车回执必须回显 cmd；类型或 cmd 不符的帧直接丢弃，继续等真正的回执。
        if (p.kind == Pending.KIND_CONTROL) {
            if (decoded.typeCode != BydFrameCodec.TYPE_CTRL_RESP) {
                Log.w(TAG, "丢弃非控车回执 type=0x" + Integer.toHexString(decoded.typeCode));
                return;
            }
            int echo = BydFrameCodec.parseEchoCmd(decoded);
            if (echo != p.expectedCmd) {
                Log.w(TAG, "丢弃回执 cmd 不符：echo=" + echo + " 期望=" + p.expectedCmd
                        + " hex=" + hex(decoded.raw));
                return;
            }
        }
        clearPending(p);
        p.plain = decoded;
        p.latch.countDown();
    }

    /** 5BB5 密文帧解密 + CMAC 校验 + 分发。CMAC 不过不交付，交上层超时判负。 */
    private void dispatchEncrypted(byte[] frame) {
        Pending p = peekPending(-1);
        if (p != null && p.kind == Pending.KIND_AUTH_RND) {
            // 规范要求：APP_RND 若收到 5BB5 密文，必须明确失败，不能静默等超时当成功。
            // 此时会话密钥尚未派生，无法解密校验，直接按失败交付。
            Log.e(TAG, "APP_RND 阶段收到 5BB5 密文，认证明确失败 raw=" + hex(frame));
            clearPending(p);
            p.enc = new WatchBleCrypto.DecodedEncFrame(
                    new byte[12], new byte[4], -1, false);
            p.latch.countDown();
            return;
        }
        WatchBleCrypto.DecodedEncFrame enc = crypto.decodeInbound5bb5(frame);
        if (enc == null) {
            Log.w(TAG, "5BB5 解密失败（密钥未派生/布局不符），丢弃帧 " + hex(frame));
            return;
        }
        Log.i(TAG, "收到 5BB5 密文帧 cmac=" + enc.cmacOk + " code=0x" + Integer.toHexString(enc.code)
                + " data12=" + hex(enc.data12));
        if (!enc.cmacOk) {
            Log.w(TAG, "5BB5 回执 CMAC 校验失败，丢弃（不得交付为成功）");
            return;
        }
        // 0x3D 加密车况帧（A 组）：data12 首字节 0x3D、CMAC 已通过，交解析器与监听器。
        if ((enc.data12.length >= VehicleStatusFrameParser.MIN_STATUS_DATA12_LEN)
                && ((enc.data12[0] & 0xFF) == VehicleStatusFrameParser.TYPE_VEHICLE_STATUS)) {
            VehicleStatusFrameParser.VehicleStatus vs =
                    VehicleStatusFrameParser.parseEncrypted5bb5(frame, enc.data12);
            if (vs != null) {
                notifyVehicleStatus(vs);
            }
        }
        // 状态订阅推送帧（P0-3，加密）：data12 首字节为 0x23/0x28/0x32/0x36。
        // 直接交付解密后的 data12（[0]=type），与 qinl 的 pl 下标一致。
        if (enc.data12.length >= 1 && isStatePushType(enc.data12[0] & 0xFF)) {
            notifyStatePush(enc.data12[0] & 0xFF, enc.data12);
        }
        if (p == null) {
            return;
        }
        if (p.kind == Pending.KIND_AUTH_RESULT && !BydFrameCodec.looksLikeAuthResult(enc.data12)) {
            Log.w(TAG, "丢弃疑似非认证结果的 5BB5 帧 data12=" + hex(enc.data12));
            return;
        }
        if (p.kind == Pending.KIND_CONTROL) {
            int echo = BydFrameCodec.parseEchoCmd(enc.data12);
            if (echo != p.expectedCmd) {
                Log.w(TAG, "丢弃 5BB5 回执 cmd 不符：echo=" + echo + " 期望=" + p.expectedCmd);
                return;
            }
        }
        clearPending(p);
        p.enc = enc;
        p.latch.countDown();
    }

    /** 查当前待响应（优先 seq 精确，其次单槽回退），但不移除，便于丢弃后继续等待。 */
    private Pending peekPending(int seqNo) {
        Pending p = seqNo >= 0 ? pendingBySeqNo.get(seqNo) : null;
        if (p != null) {
            return p;
        }
        synchronized (pendingLock) {
            // 回退匹配：APP_RND 不写 seq、控制帧 seq 在加密载荷内、响应 seq 是车端自增。
            return outstandingPending;
        }
    }

    private void clearPending(Pending p) {
        pendingBySeqNo.values().remove(p);
        synchronized (pendingLock) {
            if (outstandingPending == p) {
                outstandingPending = null;
            }
        }
    }

    /** 当前唯一待响应（seq 匹配失败时的回退匹配锚点）。 */
    private final Object pendingLock = new Object();
    private Pending outstandingPending;

    private void closeGatt() {
        sessionDesired = false;
        userWantsDisconnect = true;
        rollbackBondState();
        cancelStandbyLabel();
        handler.removeCallbacks(reconnectTask);
        stopRssiPoll();
        cancelReadyTimers();
        auth.invalidateSession("关闭通道");
        authReady = false;
        authDetail = "";
        publishAuthState();
        sessionGeneration = -1;
        synchronized (gattLock) {
            connected = false;
            cccdOk = false;
            cccdConfirmed = false;
            mtuSettled = false;
            cccdWriteStarted = false;
            readySignaled = false;
            if (gatt != null) {
                try {
                    gatt.close();
                } catch (Exception ignore) {
                }
                gatt = null;
            }
        }
        // 唤醒可能仍在 ensureConnected 等待的线程。
        signalConnect(false, "通道已关闭");
    }

    // ---------------- 工具 ----------------

    private void post(final Callback cb, final boolean ok, final int rc, final int door, final String detail) {
        handler.post(new Runnable() {
            @Override
            public void run() {
                if (cb != null) {
                    cb.onResult(ok, rc, door, detail);
                }
            }
        });
    }

    /** 0x3D 车况帧主线程交付（additive API，A 组）。 */
    private void notifyVehicleStatus(final VehicleStatusFrameParser.VehicleStatus status) {
        handler.post(new Runnable() {
            @Override
            public void run() {
                final VehicleStatusListener l = vehicleStatusListener;
                if (l != null) {
                    try {
                        l.onVehicleStatus(status);
                    } catch (Throwable t) {
                        Log.w(TAG, "VehicleStatusListener 异常", t);
                    }
                }
            }
        });
    }

    /** 状态订阅推送帧类型（P0-3，规格书 §4.4）：0x23/0x28/0x32/0x36。 */
    private static boolean isStatePushType(int type) {
        return type == 0x23 || type == 0x28 || type == 0x32 || type == 0x36;
    }

    private void notifyStatePush(final int frameType, final byte[] raw) {
        handler.post(new Runnable() {
            @Override
            public void run() {
                final StateSubscribeListener l = stateSubscribeListener;
                if (l != null) {
                    try {
                        l.onStatePush(frameType, raw);
                    } catch (Throwable t) {
                        Log.w(TAG, "StateSubscribeListener.onStatePush 异常", t);
                    }
                }
            }
        });
    }

    private static ParcelUuid parcelUuid(int id16) {
        String base = "0000%04X-0000-1000-8000-00805f9b34fb";
        return ParcelUuid.fromString(String.format(Locale.US, base, id16));
    }

    private static UUID uuid(String s) {
        try {
            return UUID.fromString(s.trim());
        } catch (Exception e) {
            return UUID.fromString(UUID_SERVICE);
        }
    }

    private static String hex(byte[] b) {
        if (b == null) return "null";
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) {
            sb.append(String.format(Locale.US, "%02X", x & 0xFF));
        }
        return sb.toString();
    }

    private static final class Pending {
        static final int KIND_OTHER = 0;
        static final int KIND_AUTH_RND = 1;     // 等 0x2A 随机数应答
        static final int KIND_AUTH_RESULT = 2;  // 等认证结果
        static final int KIND_CONTROL = 3;      // 等控车回执（必须回显 cmd）

        final int seqNo;
        final int expectedCmd;                 // 控车期望回显 cmd；非控车为 -1
        final int kind;
        final CountDownLatch latch = new CountDownLatch(1);
        DecodedFrame plain;                    // 明文响应（A55A/B55B）
        WatchBleCrypto.DecodedEncFrame enc;    // 密文响应（5BB5，R2）
        int reauthType;                        // 0x2A/0x2B：车端要求重新认证

        Pending(int seqNo, int expectedCmd, int kind) {
            this.seqNo = seqNo;
            this.expectedCmd = expectedCmd;
            this.kind = kind;
        }
    }
}
