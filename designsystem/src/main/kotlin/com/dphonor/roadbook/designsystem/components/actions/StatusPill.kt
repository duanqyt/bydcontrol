package com.dphonor.roadbook.designsystem.components.actions

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme

/**
 * [StatusPill] 的语义色调。容器统一为 qinl 灰底 #ECEDF0（暗色 #26272B），
 * 只有前导圆点与文字色随色调变化；中性/信息态走灰字，成功/告警/危险才上色。
 */
enum class StatusTone {
    Neutral,
    Info,
    Success,
    Warning,
    Danger,
    Stale
}

/**
 * 紧凑状态胶囊，对齐 qinl 风格：**灰底灰字 + 圆点**，无玻璃。
 *
 * 容器固定 [RoadbookTheme.colors.chipSoft] 灰底；前导圆点与文字色按 [tone] 着色。
 * 中性/信息/过期态保持灰字，只有成功、告警、危险等明确状态才上色，
 * 避免冷灰底上大面积色块。该组件不可点击，采用紧凑高度，文本在受限宽度内允许换行。
 */
@Composable
fun StatusPill(
    text: String,
    tone: StatusTone,
    modifier: Modifier = Modifier,
    glass: Boolean = true
) {
    val colors = MaterialTheme.colorScheme
    val roadbookColors = RoadbookTheme.colors

    // 文字色：中性/信息/过期走灰，成功/告警/危险走语义色。
    val contentColor: Color = when (tone) {
        StatusTone.Neutral -> roadbookColors.textSecondary
        StatusTone.Info -> roadbookColors.textSecondary
        StatusTone.Success -> roadbookColors.success
        StatusTone.Warning -> roadbookColors.warning
        StatusTone.Danger -> colors.error
        StatusTone.Stale -> roadbookColors.textSecondary
    }
    // 圆点色：中性/信息/过期用灰，其余用对应语义色。
    val dotColor: Color = when (tone) {
        StatusTone.Neutral -> roadbookColors.textMuted
        StatusTone.Info -> roadbookColors.textMuted
        StatusTone.Success -> roadbookColors.success
        StatusTone.Warning -> roadbookColors.warning
        StatusTone.Danger -> colors.error
        StatusTone.Stale -> roadbookColors.textMuted
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(RoadbookTheme.Radius.pill),
        color = roadbookColors.chipSoft,
        contentColor = contentColor,
        border = null
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = RoadbookTheme.Spacing.md,
                vertical = RoadbookTheme.Spacing.sm
            ),
            horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(RoadbookTheme.Spacing.xs)
                    .background(dotColor, CircleShape)
            )
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = contentColor
            )
        }
    }
}
