package com.dphonor.roadbook.designsystem.components.control

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dphonor.roadbook.designsystem.modifiers.pressable
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme

/**
 * 圆形控制按钮（对齐 qinl 参考：白圆底 + 灰图标 + 下方标签）。
 *
 * 规格：
 * - 圆底 64dp，**实色白底（无玻璃）**，20dp 场景下的同心纯色圆。
 * - 细线图标 24dp 居中，未连接/未激活态用灰 #8A8F99，仅选中/激活态才上色。
 * - 下方 11sp 标签，颜色随状态。
 * - enabled=false 全灰（灰描边 + 灰图标 + 灰标签），不响应按压。
 * - 按压 scale 0.96 + 白色高光（复用 [Modifier.pressable]），仅作用于圆底。
 * - 危险态（熄火等破坏性操作）：描边用 warning 色，图标/标签保持 warning，
 *   使危险不只靠形状/颜色单一信号，符合无障碍原则。
 *
 * 点击由 [onClick] 处理；[enabled]=false 时不触发回调。
 *
 * @property label 按钮下方标签，11sp。
 * @property onClick 点击回调。
 * @property modifier 外层修饰符。
 * @property iconRes drawable 图标资源；0 表示无图标。
 * @property iconVector 矢量图标；与 [iconRes] 二选一，[iconVector] 优先。
 * @property enabled 是否可用；false 全灰禁用。
 * @property danger 危险态（描边 warning 色）。
 */
@Composable
fun RoundControl(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @DrawableRes iconRes: Int = 0,
    iconVector: ImageVector? = null,
    enabled: Boolean = true,
    danger: Boolean = false,
    /** 功能分类色（空调青/透气青绿/后备箱橙/寻车紫）；null = 默认灰。 */
    funcTint: Color? = null,
    /** 功能色对应的淡底色，与 [funcTint] 成对传入。 */
    funcTintSoft: Color? = null
) {
    val colors = RoadbookTheme.colors
    val cs = MaterialTheme.colorScheme
    // 功能色：调用方传入 tint（分类色）时图标用它、圆底用同系淡色（分类直观可辨）；
    // 未传时保持默认灰/警告/禁用语义。
    val hasFuncTint = funcTint != null
    val iconColor: Color = when {
        !enabled -> colors.disabled
        danger -> colors.warning
        hasFuncTint -> funcTint
        else -> colors.textSecondary
    }
    val labelColor: Color = when {
        !enabled -> colors.disabled
        danger -> colors.warning
        hasFuncTint -> funcTint
        else -> colors.textSecondary
    }
    // 圆底：功能色淡底（funcTintSoft）、危险态 warning 淡底、禁用态灰底，默认实色 surface。
    val circleColor: Color = when {
        !enabled -> colors.surfaceSunken
        danger -> colors.warningSoft
        hasFuncTint -> funcTintSoft ?: colors.surface
        else -> cs.surface
    }

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)
    ) {
        Surface(
            onClick = { if (enabled) onClick() },
            enabled = enabled,
            shape = CircleShape,
            color = Color.Transparent,
            contentColor = iconColor,
            modifier = Modifier
                .size(64.dp)
                .pressable(
                    enabled = enabled,
                    pressedScale = 0.96f,
                    // 正常态按压叠加高光；危险/禁用态不叠加（由语义色表达状态）。
                    // P1-11：高光色统一走 pressHighlight token（浅黑/暗白）。
                    highlightColor = if (enabled && !danger) RoadbookTheme.colors.pressHighlight else null,
                    restHighlightAlpha = 0f,
                    pressedHighlightAlpha = 1f
                )
                .semantics(mergeDescendants = true) {
                    role = Role.Button
                    contentDescription = label
                },
            // 危险态 warning 描边，禁用态灰边；正常态白底圆无描边，避免双线
            border = when {
                !enabled -> BorderStroke(1.dp, colors.lineStrong)
                danger -> BorderStroke(1.dp, colors.warning)
                else -> null
            }
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .background(circleColor, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                if (iconVector != null) {
                    Icon(
                        imageVector = iconVector,
                        contentDescription = null,
                        modifier = Modifier.size(24.dp),
                        tint = iconColor
                    )
                } else if (iconRes != 0) {
                    Icon(
                        painter = painterResource(iconRes),
                        contentDescription = null,
                        modifier = Modifier.size(24.dp),
                        tint = iconColor
                    )
                }
            }
        }

        Text(
            text = label,
            style = TextStyle(fontSize = 11.sp),
            color = labelColor
        )
    }
}

@Preview(name = "RoundControl light", showBackground = true, uiMode = android.content.res.Configuration.UI_MODE_NIGHT_NO)
@Composable
private fun RoundControlLightPreview() {
    RoadbookTheme(darkTheme = false) {
        Surface(color = RoadbookTheme.colors.bg) {
            RoundControlPreviewContent()
        }
    }
}

@Preview(name = "RoundControl dark", showBackground = true, uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun RoundControlDarkPreview() {
    RoadbookTheme(darkTheme = true) {
        Surface(color = RoadbookTheme.colors.bg) {
            RoundControlPreviewContent()
        }
    }
}

@Composable
private fun RoundControlPreviewContent() {
    Column(
        modifier = Modifier.size(180.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.md)
    ) {
        // preview-only 标签（P1-44）：组件本身不持有业务文案。
        RoundControl(
            label = "unlock",
            onClick = {},
            iconRes = com.dphonor.roadbook.designsystem.R.drawable.ic_unlock
        )
        RoundControl(
            label = "flameout",
            onClick = {},
            iconRes = com.dphonor.roadbook.designsystem.R.drawable.ic_power,
            danger = true
        )
        RoundControl(
            label = "lock",
            onClick = {},
            iconRes = com.dphonor.roadbook.designsystem.R.drawable.ic_lock,
            enabled = false
        )
    }
}
