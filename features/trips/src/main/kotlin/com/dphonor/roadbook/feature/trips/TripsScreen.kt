package com.dphonor.roadbook.feature.trips

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.dphonor.roadbook.designsystem.components.actions.SectionHeader
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme

/**
 * 行程页：没有真实数据源时只展示空态，不生成任何虚构行程或统计。
 * 真实行程需要 BLE 0x3D 状态帧或云端车况接入。
 */
@Composable
fun TripsScreen() {
    val colors = RoadbookTheme.colors
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(
                modifier = Modifier
                    .widthIn(max = RoadbookTheme.Size.contentMaxWidth)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = RoadbookTheme.Spacing.lg)
                    .padding(top = RoadbookTheme.Spacing.lg, bottom = RoadbookTheme.Spacing.xxl),
                verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.lg)
            ) {
                SectionHeader(title = "行程")
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    color = colors.surface,
                    border = BorderStroke(1.dp, colors.line)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(RoadbookTheme.Spacing.lg),
                        verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)
                    ) {
                        Text(
                            text = "暂无真实行程数据",
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.text
                        )
                        Text(
                            text = "行程统计依赖车辆的里程与上电/熄火状态。当前 BLE 引擎只解析控制回执，" +
                                "0x3D 车况帧与云端车况都还未接入，因此不展示任何推算或演示数值。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textSecondary
                        )
                    }
                }
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    color = colors.surfaceAlt,
                    border = BorderStroke(1.dp, colors.line)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(RoadbookTheme.Spacing.lg),
                        verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.xs)
                    ) {
                        Text(
                            text = "数据来源状态",
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.text
                        )
                        Text(
                            text = "BLE 状态帧：未解析\n云端车况：未接入",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textMuted
                        )
                    }
                }
            }
        }
    }
}
