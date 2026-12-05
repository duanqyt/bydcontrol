package com.dphonor.roadbook.feature.home

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.dphonor.roadbook.designsystem.components.feedback.ResultRibbon
import com.dphonor.roadbook.designsystem.components.feedback.ResultRibbonTone

/**
 * Home 结果条三态（U6 / P1-13）：结果类型 → ResultRibbon tone 的稳定映射。
 *
 * HomeScreen 的 localNotice 是纯字符串（资源化后仍无类型），无法从文本反推语气；
 * 这里在赋值处维护 [HomeNoticeTone]，由 HomeRibbon 统一映射到 ResultRibbon 三态：
 *  - [HomeNoticeTone.Success] → Success（绿色）：指令确认/动作完成/解锁复核成功；
 *  - [HomeNoticeTone.Warning] → Warning（琥珀）：已下发但未确认、「请手动检查」类不确定态；
 *  - [HomeNoticeTone.Error] → Error（红）：失败/被拒/复核矛盾；
 *  - [HomeNoticeTone.Info] → Info（蓝）：提示/引导（默认）。
 *
 * 不改 designsystem 的 ResultRibbon（其 tone 体系已完整）：HomeRibbon 是调用方适配层。
 */
enum class HomeNoticeTone {
    /** 操作完成、复核确认。 */
    Success,
    /** 已下发未确认、车况未回读等不确定态。 */
    Warning,
    /** 失败、被拒、复核矛盾。 */
    Error,
    /** 提示、引导（默认）。 */
    Info,
}

/** [HomeNoticeTone] → [ResultRibbonTone]（与 ResultRibbon 的语义三态一一对应）。 */
private fun HomeNoticeTone.toResultTone(): ResultRibbonTone = when (this) {
    HomeNoticeTone.Success -> ResultRibbonTone.Success
    HomeNoticeTone.Warning -> ResultRibbonTone.Warning
    HomeNoticeTone.Error -> ResultRibbonTone.Error
    HomeNoticeTone.Info -> ResultRibbonTone.Info
}

/** Home 页统一结果条：透传 [ResultRibbon]，tone 由 [HomeNoticeTone] 映射。 */
@Composable
internal fun HomeRibbon(
    text: String,
    tone: HomeNoticeTone = HomeNoticeTone.Info,
    visible: Boolean = true,
    modifier: Modifier = Modifier,
) {
    ResultRibbon(
        text = text,
        tone = tone.toResultTone(),
        visible = visible,
        modifier = modifier,
    )
}
