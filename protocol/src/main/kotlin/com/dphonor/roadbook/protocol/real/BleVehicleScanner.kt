package com.dphonor.roadbook.protocol.real

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanRecord
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.util.Log
import com.dphonor.roadbook.core.runtime.presence.BydMacIdentity
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.util.UUID

/**
 * 常驻 BLE 广播扫描器（官方版「扫描采样」对齐）。
 *
 * 现状：RSSI 只在 GATT 连上后由 `readRemoteRssi` 产生，没连上车就没有波形；
 * 车机随机 MAC 轮换后旧地址也连不上。官方做法是持续低延迟扫描，
 * 用 service UUID / 厂商 ID / 名称三路识别车辆，并用厂商数据还原的
 * 「真身 MAC」（见 [BydMacIdentity]）解决地址轮换。
 *
 * 本类只做「扫 + 识别 + 抛样本」，匹配/学习/连接优先全部交给
 * `LegacyBleCoordinator`；扫描回调里不做任何重活。
 */
@SuppressLint("MissingPermission")
class BleVehicleScanner(context: Context) {

    /** 一条广播样本。address 是实时广播地址（随机地址会轮换），identityMac 是真身 MAC。 */
    data class Sample(
        val at: Long,
        val address: String,
        val rssi: Int,
        val name: String,
        val isByd: Boolean,
        val identityMac: String?,
        val device: BluetoothDevice,
    )

    private val appContext = context.applicationContext

    private val _samples = MutableSharedFlow<Sample>(
        extraBufferCapacity = SAMPLE_BUFFER,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    /** 广播样本流（无订阅者时直接丢弃，不占内存）。 */
    val samples: SharedFlow<Sample> = _samples.asSharedFlow()

    /** 是否正在扫描（供观察循环做幂等检查）。 */
    @Volatile
    var isScanning: Boolean = false
        private set

    private val lock = Any()
    /** 稀疏扫描（息屏/省电）：true=SCAN_MODE_LOW_POWER，false=SCAN_MODE_LOW_LATENCY。 */
    private var lowPower: Boolean = false
    @Volatile
    private var scanner: BluetoothLeScanner? = null
    @Volatile
    private var callback: ScanCallback? = null
    /** startScan 失败后的退避截止（elapsedRealtime），避免 800ms 观察循环反复砸栈。 */
    @Volatile
    private var retryAfterAt = 0L
    /** 缺 BLUETOOTH_CONNECT 时取不到 address，只记一次日志，避免刷屏。 */
    @Volatile
    private var addressErrorLogged = false

    /**
     * 启动扫描：需要 BLUETOOTH_SCAN（12 以下用定位权限）、蓝牙开启、扫描器可用。
     * 幂等：已在扫描直接返回 true。失败一律返回 false 并静默（只打日志）。
     */
    fun start(): Boolean {
        synchronized(lock) {
            if (isScanning && callback != null) return true
            // 权限未授予不烧退避窗口：用户授权后下一轮观察循环即可自动开始。
            if (!hasScanPermission()) {
                Log.w(TAG, "缺少扫描权限，暂不启动常驻扫描")
                return false
            }
            if (SystemClock.elapsedRealtime() < retryAfterAt) return false
            val manager = runCatching {
                appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            }.getOrNull()
            val adapter = runCatching { manager?.adapter }.getOrNull()
            if (adapter == null || !runCatching { adapter.isEnabled }.getOrDefault(false)) {
                return false
            }
            val leScanner = runCatching { adapter.bluetoothLeScanner }.getOrNull()
            if (leScanner == null) {
                Log.w(TAG, "bluetoothLeScanner 不可用（蓝牙关闭或未授权）")
                retryAfterAt = SystemClock.elapsedRealtime() + RETRY_BACKOFF_MS
                return false
            }
            val cb = newCallback()
            val settings = ScanSettings.Builder()
                .setScanMode(scanMode())
                .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
                .setReportDelay(0L)
                .build()
            return try {
                // 不用 ScanFilter：厂商广播格式不统一，识别放在回调里做（对齐 docs/reverse/01）。
                leScanner.startScan(null, settings, cb)
                scanner = leScanner
                callback = cb
                isScanning = true
                Log.i(TAG, "常驻广播扫描已启动")
                true
            } catch (t: Throwable) {
                Log.w(TAG, "startScan 失败: ${t.message}", t)
                scanner = null
                callback = null
                isScanning = false
                retryAfterAt = SystemClock.elapsedRealtime() + RETRY_BACKOFF_MS
                false
            }
        }
    }

    /**
     * 切换扫描功耗模式：true=稀疏（SCAN_MODE_LOW_POWER），false=常驻（SCAN_MODE_LOW_LATENCY）。
     * 幂等；模式变化且正在扫描时，停扫后按新模式立即重启。
     */
    fun setLowPower(enabled: Boolean) {
        synchronized(lock) {
            if (lowPower == enabled) return
            lowPower = enabled
            if (!isScanning) return
            stop()
            start()
        }
    }

    /** 停止扫描并清空回调/扫描器引用；重复调用安全。 */
    fun stop() {
        synchronized(lock) {
            val cb = callback
            val sc = scanner
            callback = null
            scanner = null
            isScanning = false
            if (cb != null && sc != null) {
                try {
                    sc.stopScan(cb)
                    Log.i(TAG, "常驻广播扫描已停止")
                } catch (t: Throwable) {
                    Log.w(TAG, "stopScan 失败: ${t.message}", t)
                }
            }
        }
    }

    private fun scanMode(): Int = if (lowPower) {
        ScanSettings.SCAN_MODE_LOW_POWER
    } else {
        ScanSettings.SCAN_MODE_LOW_LATENCY
    }

    private fun newCallback(): ScanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult?) {
            if (result != null) emitSample(result)
        }

        // reportDelay=0 时走不到批量回调；防御性处理，避免个别 ROM 改行为后丢样本。
        override fun onBatchScanResults(results: MutableList<ScanResult>?) {
            results?.forEach { emitSample(it) }
        }

        override fun onScanFailed(errorCode: Int) {
            Log.w(TAG, "onScanFailed errorCode=$errorCode")
            synchronized(lock) {
                scanner = null
                callback = null
                isScanning = false
                retryAfterAt = SystemClock.elapsedRealtime() + RETRY_BACKOFF_MS
            }
        }
    }

    /** 回调线程上只做字段读取与一次 emit，不做匹配/连接等重活。 */
    private fun emitSample(result: ScanResult) {
        val device = result.device ?: return
        val address = try {
            device.address.orEmpty()
        } catch (t: Throwable) {
            if (!addressErrorLogged) {
                addressErrorLogged = true
                Log.w(TAG, "读取广播地址失败（缺少 BLUETOOTH_CONNECT？）: ${t.message}")
            }
            return
        }
        if (address.isEmpty()) return
        // rssi >= 0 是「不可用」占位值，直接丢弃，避免被当成贴脸信号。
        val rssi = result.rssi
        if (rssi >= 0 || rssi < -127) return

        val record = result.scanRecord
        val name = resolveName(record, device)
        val isByd = runCatching { looksLikeByd(record, name) }.getOrDefault(false)
        val identityMac = runCatching {
            // 厂商数据 13460 已去掉 2 字节 companyId，直接喂真身 MAC 还原。
            BydMacIdentity.fromManufacturerData(record?.manufacturerSpecificData?.get(BYD_COMPANY_ID))
        }.getOrNull()

        _samples.tryEmit(
            Sample(
                at = System.currentTimeMillis(),
                address = address,
                rssi = rssi,
                name = name,
                isByd = isByd,
                identityMac = identityMac,
                device = device,
            )
        )
    }

    private fun resolveName(record: ScanRecord?, device: BluetoothDevice): String {
        val advName = record?.deviceName.orEmpty()
        if (advName.isNotBlank()) return advName
        // 广播里没带名称时回落系统设备名（需要 BLUETOOTH_CONNECT，可能抛 SecurityException）。
        return runCatching { device.name.orEmpty() }.getOrDefault("")
    }

    /**
     * 广播识别三路（对齐 docs/reverse/06 §4.1）：
     * 1. serviceData 命中 0x0888/0x0889/0x0666/0x0667 且首字节 0x01（车端就绪标志）；
     * 2. 厂商数据含 companyId 13460；
     * 3. 设备名含 "BYD" 或 "BLE3"。
     */
    private fun looksLikeByd(record: ScanRecord?, name: String): Boolean {
        if (record != null) {
            val serviceData = record.serviceData
            if (serviceData != null) {
                for ((parcel, data) in serviceData) {
                    if (parcel.uuid in BYD_SERVICE_UUIDS &&
                        data != null && data.isNotEmpty() && data[0] == ADV_FLAG_READY
                    ) {
                        return true
                    }
                }
            }
            val mfr = record.manufacturerSpecificData
            if (mfr != null && mfr.indexOfKey(BYD_COMPANY_ID) >= 0) return true
        }
        return name.contains("BYD", ignoreCase = true) ||
            name.contains("BLE3", ignoreCase = true)
    }

    private fun hasScanPermission(): Boolean {
        if (Build.VERSION.SDK_INT < 31) {
            // 12 以下扫描走定位权限（与 Manifest 的 ACCESS_FINE_LOCATION 一致）。
            return appContext.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
        }
        return appContext.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) ==
            PackageManager.PERMISSION_GRANTED
    }

    companion object {
        private const val TAG = "BleVehicleScanner"
        /** 厂商 ID（0x3494）。 */
        private const val BYD_COMPANY_ID = BydMacIdentity.COMPANY_ID
        /** serviceData 首字节「车端就绪」标志。 */
        private const val ADV_FLAG_READY: Byte = 0x01
        private const val SAMPLE_BUFFER = 64
        private const val RETRY_BACKOFF_MS = 5_000L
        private val BYD_SERVICE_UUIDS = setOf(0x0888, 0x0889, 0x0666, 0x0667).mapTo(HashSet()) {
            UUID.fromString(String.format("0000%04x-0000-1000-8000-00805f9b34fb", it))
        }
    }
}
