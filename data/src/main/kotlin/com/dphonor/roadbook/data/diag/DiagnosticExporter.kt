package com.dphonor.roadbook.data.diag

import com.dphonor.roadbook.core.log.CommandLogEntry
import com.dphonor.roadbook.core.log.LogOutcome
import com.dphonor.roadbook.core.runtime.MiniJson
import com.dphonor.roadbook.data.security.Masking

/**
 * 诊断包数据模型（ROADMAP E4）。
 *
 * 结构化字段先在内存组装，再由 [DiagnosticExporter.toJson] 落 JSON；
 * 文案类字段（日志/错误/证据）在组装时立即过 [Masking]，敏感串不进入本模型。
 */
data class DiagBundle(
    val device: DeviceInfo,
    val ble: BleDiag,
    val cloud: CloudDiag,
    val automation: AutomationDiag,
    val recentErrors: List<ErrorDiag>,
) {
    data class DeviceInfo(
        val model: String,
        val androidVersion: String,
        val sdkInt: Int,
        val appVersion: String,
        val appVersionCode: Long,
    )

    data class BleDiag(
        /** 连接态枚举名（READY/CONNECTING/IDLE/…），不是原始协议串。 */
        val state: String,
        val rssiLast: Int?,
        /** 最近 60 个 RSSI 样本（时间戳 ms + dBm）。 */
        val rssiSamples: List<RssiSample>,
        /** 最近 20 条操作日志（文本已脱敏）。 */
        val operationLog: List<LogLine>,
        val hasKey: Boolean,
    )

    data class RssiSample(val at: Long, val rssi: Int)

    data class LogLine(val at: Long, val text: String)

    data class CloudDiag(
        val state: String,
        /** session 有效期掩码：sign/encry/imei 等字段「存在与否」的位图，绝不含字段值。 */
        val validityMask: Int,
    ) {
        companion object {
            const val MASK_SIGN = 1
            const val MASK_ENCRY = 2
            const val MASK_IMEI = 4
            const val MASK_IDENTIFIER = 8
            const val MASK_TIME_BASE = 16
        }
    }

    data class AutomationDiag(
        val autoUnlock: Boolean,
        val autoLock: Boolean,
        val cloudFallback: Boolean,
        val pausedUntil: Long,
    )

    data class ErrorDiag(
        val at: Long,
        val outcome: String,
        val reasonCode: String?,
        /** 已脱敏的摘要文本。 */
        val message: String,
    )
}

/**
 * 纯 JVM 脱敏规则（ROADMAP E4 铁律）：
 * DK / token / session / VIN / 车牌 / MAC 一律不落包；
 * MAC 允许保留后 4 位掩码展示（`xx:xx:…:1234` 不适用——统一 `…1234` 后四位）。
 * 日志与错误文本过 [Masking]（hex 段 ≥8 位按 DK 口径掩码）。
 */
object DiagMasking {

    private val VIN_REGEX = Regex("(?i)\\bVIN\\b\\s*[:=]\\s*(\\S+)")
    private val VIN_PREFIX_REGEX = Regex("(?i)\\bVIN\\s+[A-HJ-NPR-Z0-9]{11,17}\\b")
    private val PLATE_REGEX = Regex("(京|沪|粤|苏|浙|皖|闽|赣|鲁|豫|鄂|湘|桂|琼|川|贵|云|渝|陕|甘|青|宁|新|晋|冀|辽|吉|黑|蒙|津|藏)[A-Z][A-Z0-9]{5,6}")
    private val MAC_REGEX = Regex("(?i)\\b([0-9A-F]{2}[:-]){5}[0-9A-F]{2}\\b")

    /** MAC 只留后 4 位（含分隔符去掉），前缀固定 `…`。 */
    fun maskMac(mac: String): String {
        val cleaned = mac.trim().replace(":", "").replace("-", "").uppercase()
        if (cleaned.length < 4) return "****"
        return "…" + cleaned.takeLast(4)
    }

    /** 自由文本统一脱敏：VIN/车牌/MAC/DK hex/token 片段全掩码。 */
    fun maskText(text: String): String {
        var out = text
        // VIN：先按前缀键匹配，再兜底 17 位合法 VIN 段（避免「VIN xxx」与「vin=xxx」漏网）。
        out = VIN_PREFIX_REGEX.replace(out) { "VIN=…" }
        out = VIN_REGEX.replace(out) { "VIN=…" }
        out = PLATE_REGEX.replace(out) { m -> "车牌" + m.value.takeLast(1) }
        out = MAC_REGEX.replace(out) { m -> maskMac(m.value) }
        out = Masking.maskAuthDetail(out, maxLen = 160)
        return out
    }

    /** 操作日志行脱敏（截断 + 掩码）。 */
    fun maskLogLine(text: String): String = maskText(text)

    /** 错误摘要脱敏。 */
    fun maskErrorMessage(text: String): String = maskText(text)

    /** CommandLogEntry → 脱敏 ErrorDiag（仅 FAILED/BLOCKED）。 */
    fun toErrorDiag(entry: CommandLogEntry): DiagBundle.ErrorDiag? {
        if (entry.outcome != LogOutcome.FAILED && entry.outcome != LogOutcome.BLOCKED) return null
        return DiagBundle.ErrorDiag(
            at = entry.at,
            outcome = entry.outcome.name,
            reasonCode = entry.reasonCode,
            message = maskErrorMessage(
                entry.message() + (entry.evidence?.let { " · $it" } ?: ""),
            ),
        )
    }

    private fun CommandLogEntry.message(): String = title
}

/**
 * 组装入参：全部是已收敛的快照值，不持有 Flow（进程内一次性快照）。
 */
data class DiagInputs(
    val device: DiagBundle.DeviceInfo,
    val bleState: String,
    val rssiLast: Int?,
    val rssiSamples: List<Pair<Long, Int>>,
    val operationLog: List<String>,
    val hasKey: Boolean,
    val cloudState: String,
    val cloudValidityMask: Int,
    val automation: DiagBundle.AutomationDiag,
    val commandLog: List<CommandLogEntry>,
    val nowAt: Long,
)

/** 纯逻辑组装器：任意输入 → [DiagBundle]，敏感字段在组装期就被掩码。 */
object DiagAssembler {

    const val RSSI_SAMPLE_LIMIT = 60
    const val OPERATION_LOG_LIMIT = 20
    const val ERROR_LIMIT = 5

    fun assemble(inputs: DiagInputs): DiagBundle {
        val rssi = inputs.rssiSamples
            .takeLast(RSSI_SAMPLE_LIMIT)
            .map { DiagBundle.RssiSample(it.first, it.second) }
        val logs = inputs.operationLog
            .takeLast(OPERATION_LOG_LIMIT)
            .map { DiagBundle.LogLine(inputs.nowAt, DiagMasking.maskLogLine(it)) }
        val errors = inputs.commandLog
            .filter { it.at <= inputs.nowAt }
            .sortedByDescending { it.at }
            .mapNotNull { DiagMasking.toErrorDiag(it) }
            .take(ERROR_LIMIT)
        return DiagBundle(
            device = inputs.device,
            ble = DiagBundle.BleDiag(
                state = inputs.bleState,
                rssiLast = inputs.rssiLast?.takeIf { it != Int.MIN_VALUE },
                rssiSamples = rssi,
                operationLog = logs,
                hasKey = inputs.hasKey,
            ),
            cloud = DiagBundle.CloudDiag(
                state = inputs.cloudState,
                validityMask = inputs.cloudValidityMask,
            ),
            automation = inputs.automation,
            recentErrors = errors,
        )
    }
}

/** JSON 编解码（MiniJson，键序固定便于 diff/校验）。 */
object DiagJson {

    fun toJson(bundle: DiagBundle): String = MiniJson.encode(
        mapOf(
            "schema" to 1,
            "device" to mapOf(
                "model" to bundle.device.model,
                "androidVersion" to bundle.device.androidVersion,
                "sdkInt" to bundle.device.sdkInt,
                "appVersion" to bundle.device.appVersion,
                "appVersionCode" to bundle.device.appVersionCode,
            ),
            "ble" to mapOf(
                "state" to bundle.ble.state,
                "rssiLast" to bundle.ble.rssiLast,
                "rssiSamples" to bundle.ble.rssiSamples.map {
                    mapOf("at" to it.at, "rssi" to it.rssi)
                },
                "operationLog" to bundle.ble.operationLog.map {
                    mapOf("at" to it.at, "text" to it.text)
                },
                "hasKey" to bundle.ble.hasKey,
            ),
            "cloud" to mapOf(
                "state" to bundle.cloud.state,
                "validityMask" to bundle.cloud.validityMask,
            ),
            "automation" to mapOf(
                "autoUnlock" to bundle.automation.autoUnlock,
                "autoLock" to bundle.automation.autoLock,
                "cloudFallback" to bundle.automation.cloudFallback,
                "pausedUntil" to bundle.automation.pausedUntil,
            ),
            "recentErrors" to bundle.recentErrors.map {
                mapOf(
                    "at" to it.at,
                    "outcome" to it.outcome,
                    "reasonCode" to it.reasonCode,
                    "message" to it.message,
                )
            },
        ),
    )

    fun fromJson(text: String): DiagBundle? {
        val root = MiniJson.decode(text) as? Map<*, *> ?: return null
        val device = root["device"] as? Map<*, *> ?: return null
        val ble = root["ble"] as? Map<*, *> ?: return null
        val cloud = root["cloud"] as? Map<*, *> ?: return null
        val automation = root["automation"] as? Map<*, *> ?: return null
        val rssiSamples = (ble["rssiSamples"] as? List<Any?> ?: listOf<Any?>()).mapNotNull {
            val m = it as? Map<*, *> ?: return@mapNotNull null
            val at = (m["at"] as? Number)?.toLong() ?: return@mapNotNull null
            val rssi = (m["rssi"] as? Number)?.toInt() ?: return@mapNotNull null
            DiagBundle.RssiSample(at, rssi)
        }
        val logs = (ble["operationLog"] as? List<Any?> ?: listOf<Any?>()).mapNotNull {
            val m = it as? Map<*, *> ?: return@mapNotNull null
            val at = (m["at"] as? Number)?.toLong() ?: return@mapNotNull null
            val text = m["text"] as? String ?: return@mapNotNull null
            DiagBundle.LogLine(at, text)
        }
        val errors = (root["recentErrors"] as? List<Any?> ?: listOf<Any?>()).mapNotNull {
            val m = it as? Map<*, *> ?: return@mapNotNull null
            val at = (m["at"] as? Number)?.toLong() ?: return@mapNotNull null
            val outcome = m["outcome"] as? String ?: return@mapNotNull null
            DiagBundle.ErrorDiag(
                at = at,
                outcome = outcome,
                reasonCode = m["reasonCode"] as? String,
                message = m["message"] as? String ?: "",
            )
        }
        return DiagBundle(
            device = DiagBundle.DeviceInfo(
                model = device["model"] as? String ?: "",
                androidVersion = device["androidVersion"] as? String ?: "",
                sdkInt = (device["sdkInt"] as? Number)?.toInt() ?: 0,
                appVersion = device["appVersion"] as? String ?: "",
                appVersionCode = (device["appVersionCode"] as? Number)?.toLong() ?: 0L,
            ),
            ble = DiagBundle.BleDiag(
                state = ble["state"] as? String ?: "",
                rssiLast = (ble["rssiLast"] as? Number)?.toInt(),
                rssiSamples = rssiSamples,
                operationLog = logs,
                hasKey = ble["hasKey"] == true,
            ),
            cloud = DiagBundle.CloudDiag(
                state = cloud["state"] as? String ?: "",
                validityMask = (cloud["validityMask"] as? Number)?.toInt() ?: 0,
            ),
            automation = DiagBundle.AutomationDiag(
                autoUnlock = automation["autoUnlock"] == true,
                autoLock = automation["autoLock"] == true,
                cloudFallback = automation["cloudFallback"] == true,
                pausedUntil = (automation["pausedUntil"] as? Number)?.toLong() ?: 0L,
            ),
            recentErrors = errors,
        )
    }
}

/**
 * 限期删除判断（纯函数）：诊断包落盘 7 天后启动时清理。
 * 文件名约定 `diag-<createdAt>-<seq>.json`，mtime 也可靠但测试里不便伪造，
 * 统一以文件名里的 createdAt 为准；解析失败的文件按「过期」处理（宁可多删）。
 */
object DiagRetention {

    const val KEEP_DAYS = 7
    const val FILE_PREFIX = "diag-"
    const val FILE_SUFFIX = ".json"

    fun isExpired(fileName: String, nowAt: Long): Boolean {
        val createdAt = createdAtOf(fileName) ?: return true
        return nowAt - createdAt > KEEP_DAYS * 24L * 60L * 60L * 1000L
    }

    fun createdAtOf(fileName: String): Long? {
        if (!fileName.startsWith(FILE_PREFIX) || !fileName.endsWith(FILE_SUFFIX)) return null
        val body = fileName.removePrefix(FILE_PREFIX).removeSuffix(FILE_SUFFIX)
        val createdAt = body.substringBefore("-").toLongOrNull() ?: return null
        return if (createdAt > 0) createdAt else null
    }

    fun fileNameFor(createdAt: Long, seq: Int): String =
        "$FILE_PREFIX$createdAt-$seq$FILE_SUFFIX"
}
