package com.dphonor.bydguard.ble;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

/**
 * 统一扫描管理（修复 scan failed code=1 的双扫描冲突）。
 *
 * 根因：守护服务（unfiltered 扫描）与 BleDirectChannel（filtered 扫描）同时启动，
 * Android BLE 栈拒绝并发扫描（scan failed code=1），导致连接永远失败。
 *
 * 方案：全局单例扫描器——同一时刻只有一个扫描实例；
 * 守护与直连通过持有者切换扫描模式（守护=目标车过滤扫描、直连=服务过滤扫描），
 * 直连期间守护暂停，结束后自动恢复守护的扫描。
 */
@SuppressLint("MissingPermission")
public final class ScanCoordinator {

    public interface ScanListener {
        void onResult(ScanResult result);
        void onFailed(int errorCode);
    }

    private static final String TAG = "ScanCoord";
    private static final ScanCoordinator INSTANCE = new ScanCoordinator();
    public static ScanCoordinator get() { return INSTANCE; }

    private Context appContext;
    private volatile BluetoothLeScanner scanner;
    private volatile ScanCallback callback;
    private volatile boolean scanning;
    private volatile ScanListener listener;
    private volatile String owner;      // 当前扫描持有者：guard / bledirect
    private volatile List<ScanFilter> activeFilters = new ArrayList<>();
    private volatile int activeMode = ScanSettings.SCAN_MODE_BALANCED;

    private ScanCoordinator() {}

    /** 初始化（App 启动时调用一次）。 */
    public void init(Context ctx) {
        appContext = ctx.getApplicationContext();
        BluetoothAdapter ba = ((BluetoothManager) ctx.getSystemService(Context.BLUETOOTH_SERVICE)).getAdapter();
        if (ba != null && ba.isEnabled()) {
            scanner = ba.getBluetoothLeScanner();
        }
        callback = new ScanCallback() {
            @Override
            public void onScanResult(int callbackType, ScanResult result) {
                ScanListener l = listener;
                if (l != null) l.onResult(result);
            }

            @Override
            public void onScanFailed(int errorCode) {
                Log.e(TAG, "scan failed code=" + errorCode);
                ScanListener l = listener;
                if (l != null) l.onFailed(errorCode);
                // 立即清理，避免死循环重试。
                stop();
            }
        };
    }

    /** 请求开始扫描（旧三参入口：guard 固定 BALANCED，bledirect 仍 LOW_LATENCY）。 */
    public boolean start(String owner, List<ScanFilter> filters, ScanListener listener) {
        return start(owner, filters, false, listener);
    }

    /**
     * 请求开始扫描，带扫描档位。
     *
     * @param fast guard 靠近时传 true -> SCAN_MODE_LOW_LATENCY；false -> SCAN_MODE_BALANCED。
     *             bledirect 忽略该参数，始终 LOW_LATENCY。
     */
    @SuppressLint("MissingPermission")
    public boolean start(String owner, List<ScanFilter> filters, boolean fast, ScanListener listener) {
        synchronized (this) {
            if (appContext == null || scanner == null) {
                // 防御性初始化（任何调用路径都不得因漏 init 而静默失败）。
                if (appContext == null) return false;
                BluetoothAdapter ba = ((BluetoothManager) appContext.getSystemService(Context.BLUETOOTH_SERVICE)).getAdapter();
                if (ba != null && ba.isEnabled()) scanner = ba.getBluetoothLeScanner();
                if (scanner == null) {
                    Log.e(TAG, "scanner null（蓝牙不可用或未授权）");
                    this.listener = null;
                    return false;
                }
            }
            // 加锁内先停止旧扫描，再启动新扫描——原子化，杜绝并发双启（scan failed code=1）。
            if (scanning) {
                stopLocked();
            }
            this.listener = listener;
            this.owner = owner;
            // 空过滤列表语义：各厂商不一致——统一转 null（匹配一切），判定放回调里做。
            this.activeFilters = (filters == null || filters.isEmpty())
                    ? null : filters;
            // 直连永远低延迟；guard 由 fast 决定（靠近时 LOW_LATENCY，远端 BALANCED）。
            this.activeMode = ("bledirect".equals(owner) || fast)
                    ? ScanSettings.SCAN_MODE_LOW_LATENCY
                    : ScanSettings.SCAN_MODE_BALANCED;
            try {
                scanner.startScan(activeFilters,
                        new ScanSettings.Builder().setScanMode(activeMode).build(), callback);
                scanning = true;
                Log.i(TAG, "scan started owner=" + owner + " mode=" + activeMode
                        + " filters=" + (activeFilters == null ? 0 : activeFilters.size()));
                return true;
            } catch (Exception e) {
                Log.e(TAG, "startScan failed", e);
                stopLocked();
                return false;
            }
        }
    }

    /** 停止扫描（当前持有者结束）。 */
    public void stop() {
        synchronized (this) {
            stopLocked();
        }
    }

    /** 锁内停止（由 start/stop 的同步块调用，不再递归）。 */
    private void stopLocked() {
        if (!scanning) return;
        try {
            if (scanner != null && callback != null) {
                scanner.stopScan(callback);
            }
        } catch (Exception ignore) {
        }
        scanning = false;
        listener = null;
        owner = null;
        activeFilters = new ArrayList<>();
        Log.i(TAG, "scan stopped");
    }

    /** 当前是否正在扫描。 */
    public boolean isScanning() {
        return scanning;
    }

    /** 当前扫描持有者。 */
    public String getOwner() {
        return owner;
    }
}
