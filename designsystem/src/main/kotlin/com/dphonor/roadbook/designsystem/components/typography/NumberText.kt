package com.dphonor.roadbook.designsystem.components.typography

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme.Spacing

/**
 * 数字排版组件：等宽数字（tabular figures）+ 可参数化字重，用于 SOC、续航、速度等
 * 实时变化的大数字，保证刷新时宽度稳定不跳动。
 *
 * 未知值（[value] 为空或 [known]=false）渲染为灰色 `--`，与产品缺失数据标记一致。
 * 数字与单位基线对齐（[baselineAlign]），大数字 800、单位 500 的字重层级由 [numberWeight]
 * / [unitWeight] 分别指定。
 *
 * @property value 数值文本；空串或 [known]=false 时渲染 `--`。
 * @property unit 单位（如 "%"、"km"）；可空。
 * @property known 是否为已知有效值；false 渲染灰色 `--`。
 * @property numberWeight 数字字重，大数字默认 800。
 * @property unitWeight 单位字重，默认 500。
 * @property numberSize 数字字号。
 * @property unitSize 单位字号。
 * @property baselineAlign 数字与单位是否基线对齐，默认 true。
 * @property modifier 外层修饰符。
 */
@Composable
fun NumberText(
    value: String,
    unit: String? = null,
    known: Boolean = true,
    numberWeight: FontWeight = FontWeight.ExtraBold,
    unitWeight: FontWeight = FontWeight.Medium,
    numberSize: TextUnit = 32.sp,
    unitSize: TextUnit = 14.sp,
    baselineAlign: Boolean = true,
    modifier: Modifier = Modifier
) {
    val colors = RoadbookTheme.colors
    val displayValue = if (!known || value.isBlank()) "--" else value
    val valueColor = if (known && value.isNotBlank()) colors.text else colors.textMuted

    // 等宽数字：fontFeatureSettings = "tnum"，刷新时各位数字宽度恒定，不抖动（与 Type.kt 一致）
    val numberStyle = TextStyle(
        fontWeight = numberWeight,
        fontSize = numberSize,
        color = valueColor,
        fontFeatureSettings = "tnum"
    )
    val unitStyle = TextStyle(
        fontWeight = unitWeight,
        fontSize = unitSize,
        color = valueColor.copy(alpha = 0.7f),
        fontFeatureSettings = "tnum"
    )

    Row(
        modifier = modifier,
        verticalAlignment = if (baselineAlign) Alignment.Bottom else Alignment.CenterVertically
    ) {
        Text(
            text = displayValue,
            style = numberStyle
        )
        if (!unit.isNullOrBlank()) {
            Text(
                text = unit,
                style = unitStyle,
                modifier = Modifier.padding(start = 4.dp)
            )
        }
    }
}

@Preview(name = "NumberText light", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_NO)
@Composable
private fun NumberTextLightPreview() {
    RoadbookTheme(darkTheme = false) {
        Surface(color = RoadbookTheme.colors.bg) {
            NumberTextPreviewContent()
        }
    }
}

@Preview(name = "NumberText dark", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun NumberTextDarkPreview() {
    RoadbookTheme(darkTheme = true) {
        Surface(color = RoadbookTheme.colors.bg) {
            NumberTextPreviewContent()
        }
    }
}

@Composable
private fun NumberTextPreviewContent() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(Spacing.xl),
        verticalArrangement = Arrangement.spacedBy(Spacing.lg)
    ) {
        NumberText(value = "86", unit = "%")
        NumberText(value = "412", unit = "km")
        NumberText(value = "", unit = "km", known = false)
    }
}
