package com.dphonor.roadbook.feature.home

import com.dphonor.roadbook.core.model.PowerState
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.model.Window

/**
 * 安全项色调（纯数据，不含 Compose 类型）。
 *
 * OK = 正常；ATTENTION = 已知且需要留意；UNKNOWN = 未上报/已过期。
 */
enum class SafetyTone { OK, ATTENTION, UNKNOWN }

/** 安全概览中的单个模块读数：门锁 / 电源 / 车窗 / 尾门。 */
data class SafetyItem(
    val label: String,
    val value: String,
    val tone: SafetyTone,
)

/** 整卡结论等级；UNKNOWN 优先于 ATTENTION，ATTENTION 优先于 SAFE。 */
enum class SafetyLevel { SAFE, ATTENTION, UNKNOWN }

/**
 * 首页安全卡的数据模型。
 *
 * [subtitle] 用于补充结论（例如数据过期时的「数据已过期」），默认无。
 * [riskText] 只在「已知未锁 + 车窗未关/尾门开」时非空；[riskAction] 指向要执行的
 * 动作 id（与首页 perform 的动作常量一致）。
 */
data class SafetyOverview(
    val level: SafetyLevel,
    val title: String,
    val items: List<SafetyItem>,
    val riskText: String?,
    val riskAction: String?,
    val subtitle: String? = null,
)

/** 四项读数的最旧时间超过该阈值即视为过期（严格大于）。 */
const val SAFETY_STALE_AFTER_MS = 120_000L

/** 风险行点击动作：关车窗（与首页 ACTION_WINDOWS 同名）。 */
const val SAFETY_ACTION_WINDOWS = "windows"

/** 风险行点击动作：关尾门（与首页 ACTION_TRUNK 同名）。 */
const val SAFETY_ACTION_TRUNK = "trunk"

private val SAFETY_WINDOWS = listOf(Window.FL, Window.FR, Window.RL, Window.RR)

/**
 * 由车况快照推导安全结论。
 *
 * 规则（与首页信息层级方案一致）：
 * - 门锁：true=已锁 OK；false=未锁 ATTENTION；null=未知 UNKNOWN。
 * - 电源：OFF=熄火 OK；ACC/ON/READY=未熄火 ATTENTION；null/UNKNOWN=未知。
 * - 车窗（四窗）：全已知且全关=OK；任一 true=未关 ATTENTION；有未知且无已知开=部分未知
 *   UNKNOWN；全未知=未知 UNKNOWN。未知模块始终保留在 items 中。
 * - 尾门：false=已关 OK；true=未关 ATTENTION；null=未知 UNKNOWN。
 * - 结论：有过期或任一 UNKNOWN → UNKNOWN；否则有 ATTENTION → ATTENTION；否则 SAFE。
 * - 新鲜度：取四项 Field.at 的最旧值，nowMs - 最旧 > 120s 即过期（不使用 snapshot.stale）。
 * - 风险：已知未锁且（车窗未关或尾门开）才给 riskText，单独「未锁」不标红。
 *
 * @param snapshot 当前车况快照。
 * @param nowMs 当前时间戳（毫秒），由调用方注入便于测试。
 */
fun safetyOverview(snapshot: VehicleSnapshot, nowMs: Long): SafetyOverview {
    val lock = snapshot.locked.value
    val lockItem = when (lock) {
        true -> SafetyItem("门锁", "已锁", SafetyTone.OK)
        false -> SafetyItem("门锁", "未锁", SafetyTone.ATTENTION)
        null -> SafetyItem("门锁", "未知", SafetyTone.UNKNOWN)
    }

    val powerItem = when (snapshot.power.value) {
        PowerState.OFF -> SafetyItem("电源", "熄火", SafetyTone.OK)
        PowerState.ACC -> SafetyItem("电源", "ACC · 未熄火", SafetyTone.ATTENTION)
        PowerState.ON -> SafetyItem("电源", "已上电 · 未熄火", SafetyTone.ATTENTION)
        PowerState.READY -> SafetyItem("电源", "Ready · 未熄火", SafetyTone.ATTENTION)
        PowerState.UNKNOWN, null -> SafetyItem("电源", "未知", SafetyTone.UNKNOWN)
    }

    val windowFields = SAFETY_WINDOWS.map { snapshot.windowsOpen[it] }
    val windowValues = windowFields.mapNotNull { it?.value }
    val windowAnyOpen = windowValues.any { it }
    val windowItem = when {
        windowValues.size == SAFETY_WINDOWS.size && !windowAnyOpen ->
            SafetyItem("车窗", "已关", SafetyTone.OK)
        windowAnyOpen -> SafetyItem("车窗", "未关", SafetyTone.ATTENTION)
        windowValues.isEmpty() -> SafetyItem("车窗", "未知", SafetyTone.UNKNOWN)
        else -> SafetyItem("车窗", "部分未知", SafetyTone.UNKNOWN)
    }

    val trunk = snapshot.trunkOpen.value
    val trunkItem = when (trunk) {
        false -> SafetyItem("尾门", "已关", SafetyTone.OK)
        true -> SafetyItem("尾门", "未关", SafetyTone.ATTENTION)
        null -> SafetyItem("尾门", "未知", SafetyTone.UNKNOWN)
    }

    val items = listOf(lockItem, powerItem, windowItem, trunkItem)

    // 只统计“已知字段”的写入时间：未知字段不是“过期”，而是“未上报”。
    val knownAts = buildList {
        if (lock != null) snapshot.locked.at.takeIf { it > 0L }?.let(::add)
        if (snapshot.power.value != null && snapshot.power.value != PowerState.UNKNOWN) {
            snapshot.power.at.takeIf { it > 0L }?.let(::add)
        }
        windowFields.forEach { field ->
            if (field?.value != null) field.at.takeIf { it > 0L }?.let(::add)
        }
        if (trunk != null) snapshot.trunkOpen.at.takeIf { it > 0L }?.let(::add)
    }
    val oldestAt = knownAts.minOrNull()
    val expired = oldestAt != null && nowMs - oldestAt > SAFETY_STALE_AFTER_MS

    val level = when {
        expired -> SafetyLevel.UNKNOWN
        items.any { it.tone == SafetyTone.UNKNOWN } -> SafetyLevel.UNKNOWN
        items.any { it.tone == SafetyTone.ATTENTION } -> SafetyLevel.ATTENTION
        else -> SafetyLevel.SAFE
    }

    val attentionCount = items.count { it.tone == SafetyTone.ATTENTION }
    val title = when (level) {
        SafetyLevel.UNKNOWN -> "状态未知"
        SafetyLevel.ATTENTION -> "$attentionCount 项需注意"
        SafetyLevel.SAFE -> "车辆已安全"
    }

    val risk = lock == false && (windowAnyOpen || trunk == true)
    val riskAction = when {
        !risk -> null
        windowAnyOpen -> SAFETY_ACTION_WINDOWS
        else -> SAFETY_ACTION_TRUNK
    }

    return SafetyOverview(
        level = level,
        title = title,
        items = items,
        riskText = if (risk) "未锁 · 车窗/尾门未关" else null,
        riskAction = riskAction,
        subtitle = if (expired) "数据已过期" else null,
    )
}
