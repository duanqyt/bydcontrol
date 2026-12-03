package com.dphonor.roadbook.feature.trips

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dphonor.roadbook.designsystem.components.actions.SectionHeader
import com.dphonor.roadbook.designsystem.components.actions.ValueTile
import com.dphonor.roadbook.designsystem.components.feedback.Skeleton
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 行程页。
 *
 * 结构照抄 qinl TripScreen：顶部总里程总览卡 → 今日 → 本周（含 7 天柱状图）→ 最近行程。
 * 差异：去掉折叠交互、能耗分档、里程构成环形图（本项目无 HEV/EV 里程字段），
 * 只保留里程相关指标，强调色统一取 [MaterialTheme.colorScheme.primary]。
 *
 * 数据来源：[TripsRuntime.provider]。未注入或无数据时展示诚实空态，不生成虚构行程。
 */
@Composable
fun TripsScreen(
    modifier: Modifier = Modifier,
    provider: TripDataProvider? = LocalTripsProvider.current,
) {
    val snapshotState = provider?.snapshot?.collectAsState()
    val recordsState = provider?.records?.collectAsState()
    val snapshot = snapshotState?.value
    val records = recordsState?.value

    val now = System.currentTimeMillis()
    val totalKm = snapshot?.totalMileageKm?.value?.takeIf { it > 0 }
    val hasTotal = totalKm != null
    val hasRecords = !records.isNullOrEmpty()

    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        // P1-48：provider 未注入时给骨架占位，避免冷启动整页空白。
        if (provider == null) {
            TripsSkeleton(modifier = Modifier.fillMaxSize())
            return@Surface
        }

        if (!hasTotal && !hasRecords) {
            TripsEmptyState(modifier = Modifier.fillMaxSize())
            return@Surface
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = RoadbookTheme.Spacing.lg)
                .padding(top = RoadbookTheme.Spacing.md, bottom = RoadbookTheme.Spacing.xxl),
            verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.lg)
        ) {
            SectionHeader(title = stringResource(R.string.trips_title))

            TripOverviewCard(totalKm = totalKm)

            if (hasRecords) {
                val validRecords = TripAggregator.valid(records!!)

                TripSectionCard(
                    title = stringResource(R.string.trips_section_today),
                    icon = R.drawable.ic_trip_today
                ) {
                    val today = TripAggregator.today(validRecords, now)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.md)
                    ) {
                        ValueTile(
                            label = stringResource(R.string.trips_today_distance_label),
                            value = formatKm(today.km),
                            unit = stringResource(R.string.trips_unit_km_suffix),
                            modifier = Modifier.weight(1f)
                        )
                        ValueTile(
                            label = stringResource(R.string.trips_today_count_label),
                            value = today.count.toString(),
                            unit = stringResource(R.string.trips_unit_count),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                TripSectionCard(
                    title = stringResource(R.string.trips_section_week),
                    icon = R.drawable.ic_trip_week
                ) {
                    val week = TripAggregator.week(validRecords, now)
                    WeekBarsContent(week)
                }

                TripSectionCard(
                    title = stringResource(R.string.trips_section_recent),
                    icon = R.drawable.ic_trip_recent
                ) {
                    val recent = TripAggregator.recent(validRecords)
                    RecentTripsContent(recent = recent)
                }
            }
        }
    }
}

/** 顶部总览：整页唯一常显的整车级大数字。里程未知时显示 "--"。 */
@Composable
private fun TripOverviewCard(totalKm: Int?) {
    val accent = MaterialTheme.colorScheme.primary
    val surface = RoadbookTheme.colors.surface

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = surface,
        border = BorderStroke(1.dp, RoadbookTheme.colors.line)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(RoadbookTheme.Spacing.lg),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.trips_section_overview),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.xs))
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = totalKm?.let { it.toLong().toString() } ?: "--",
                        style = MaterialTheme.typography.displaySmall.copy(
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.5).sp
                        ),
                        color = if (totalKm != null) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        modifier = Modifier.alignByBaseline()
                    )
                    Text(
                        text = stringResource(R.string.trips_unit_km_suffix),
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .alignByBaseline()
                            .padding(start = RoadbookTheme.Spacing.xs)
                    )
                }
            }
            Box(
                modifier = Modifier
                    .size(RoadbookTheme.Size.iconLg + 8.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.10f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = tripIcon(R.drawable.ic_trip_total),
                    contentDescription = null,
                    modifier = Modifier.size(RoadbookTheme.Size.iconLg),
                    tint = accent
                )
            }
        }
    }
}

/** 分区卡片：标题 + 图标 + 内容，统一中性卡片。 */
@Composable
private fun TripSectionCard(
    title: String,
    icon: Int,
    content: @Composable () -> Unit
) {
    val accent = MaterialTheme.colorScheme.primary
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = RoadbookTheme.colors.surface,
        border = BorderStroke(1.dp, RoadbookTheme.colors.line)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(RoadbookTheme.Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.md)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(RoadbookTheme.Size.iconMd)
                        .clip(RoundedCornerShape(RoadbookTheme.Radius.sm))
                        .background(accent.copy(alpha = 0.10f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = tripIcon(icon),
                        contentDescription = null,
                        modifier = Modifier.size(RoadbookTheme.Size.iconSm),
                        tint = accent
                    )
                }
                Spacer(modifier = Modifier.width(RoadbookTheme.Spacing.sm))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            content()
        }
    }
}

/** 本周内容：近 7 天柱状图 + 周里程 / 平均。 */
@Composable
private fun WeekBarsContent(week: TripAggregator.WeekSummary) {
    val accent = MaterialTheme.colorScheme.primary
    val track = RoadbookTheme.colors.surfaceSunken
    val maxKm = maxOf(week.days.maxOfOrNull { it.km } ?: 0f, 1f)
    val dateFmt = rememberDateFormat("MM/dd")
    val barMaxHeight = 64.dp
    val barMinHeight = 3.dp
    val barMinTrackHeight = 2.dp

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(120.dp),
            horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)
        ) {
            week.days.forEach { day ->
                Column(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.BottomCenter
                    ) {
                        // P1-19：柱高用弹簧动画跟随数据变化，跨周重算不再突跳。
                        val targetHeight = when {
                            day.km > 0f -> (barMaxHeight.value * (day.km / maxKm))
                                .coerceAtLeast(barMinHeight.value)
                                .dp
                            else -> barMinTrackHeight
                        }
                        val barHeight by animateDpAsState(
                            targetValue = targetHeight,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMediumLow,
                            ),
                            label = "week-bar-height"
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.58f)
                                .height(barHeight)
                                .clip(RoundedCornerShape(RoadbookTheme.Radius.sm))
                                .background(
                                    if (day.km > 0f) {
                                        Brush.verticalGradient(
                                            listOf(accent, accent.copy(alpha = 0.55f))
                                        )
                                    } else {
                                        Brush.verticalGradient(listOf(track, track))
                                    }
                                )
                        )
                    }
                    Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.xs))
                    Text(
                        text = dateFmt.format(Date(day.dayStartMs)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.md))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = formatKm(week.totalKm),
                style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = " " + stringResource(R.string.trips_week_suffix_tail),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = RoadbookTheme.Spacing.xs)
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = stringResource(
                    R.string.trips_week_stats,
                    week.tripCount,
                    formatKm(week.avgKmPerTrip)
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End
            )
        }
    }
}

/** 最近行程：日期 / 里程 / 时长。 */
@Composable
private fun RecentTripsContent(recent: List<TripRecord>) {
    Column(modifier = Modifier.fillMaxWidth()) {
        if (recent.isEmpty()) {
            Text(
                text = stringResource(R.string.trips_recent_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            return@Column
        }
        recent.forEachIndexed { index, trip ->
            if (index > 0) {
                // P1-17：与全仓列表 divider 统一，去掉 0.5dp 裸值（默认 1dp）。
                HorizontalDivider(color = RoadbookTheme.colors.line)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = RoadbookTheme.Spacing.md),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val minutes = tripDurationMinutes(trip)
                val duration = if (minutes >= 60) {
                    stringResource(
                        R.string.trips_duration_hours_minutes,
                        minutes / 60,
                        minutes % 60
                    )
                } else {
                    stringResource(R.string.trips_duration_minutes, minutes)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = DATE_FMT.format(Date(trip.startTs)),
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(
                            R.string.trips_recent_meta,
                            formatKm(trip.km),
                            duration
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = RoadbookTheme.Spacing.xs)
                    )
                }
                Text(
                    text = stringResource(R.string.trips_recent_end_at, TIME_FMT.format(Date(trip.endTs))),
                    style = MaterialTheme.typography.labelMedium,
                    color = RoadbookTheme.colors.textMuted
                )
            }
        }
    }
}

/** 空态：provider 未注入或完全无数据时诚实说明，白卡样式。 */
@Composable
private fun TripsEmptyState(modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(RoadbookTheme.Spacing.xl),
                shape = RoundedCornerShape(RoadbookTheme.Radius.card),
                color = RoadbookTheme.colors.surface,
                contentColor = MaterialTheme.colorScheme.onSurface,
                border = BorderStroke(1.dp, RoadbookTheme.colors.line)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(RoadbookTheme.Spacing.xl),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)
                ) {
                    Icon(
                        imageVector = tripIcon(R.drawable.ic_trip_total),
                        contentDescription = null,
                        tint = RoadbookTheme.colors.textMuted,
                        modifier = Modifier.size(RoadbookTheme.Size.iconLg)
                    )
                    Text(
                        text = stringResource(R.string.trips_empty_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.trips_empty_message),
                        style = MaterialTheme.typography.bodyMedium,
                        color = RoadbookTheme.colors.textMuted,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

/** 图片资源 id → ImageVector 的小工具，供 Icon 着色使用。 */
@Composable
private fun tripIcon(id: Int): ImageVector = ImageVector.vectorResource(id)

/** P1-48：行程页首帧骨架，复用 designsystem Skeleton（shimmer 底）。 */
@Composable
private fun TripsSkeleton(modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = RoadbookTheme.Spacing.lg)
                .padding(top = RoadbookTheme.Spacing.md, bottom = RoadbookTheme.Spacing.xxl),
            verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.lg)
        ) {
            Skeleton(
                width = 96.dp,
                height = 20.dp,
                shape = RoundedCornerShape(RoadbookTheme.Radius.sm)
            )
            // 骨架 Box 无固有高度，fillMaxWidth 依赖会让大卡片高度塌陷为 0
            // （Skeleton 内部 width<=0 时返回 Dp.Unspecified）。改为外层 Box
            // 撑满宽度并固定高度，Skeleton 在其中 fillMaxSize。
            Box(modifier = Modifier.fillMaxWidth().height(96.dp)) {
                Skeleton(
                    modifier = Modifier.fillMaxSize(),
                    width = 0.dp,
                    height = 0.dp,
                    shape = RoundedCornerShape(RoadbookTheme.Radius.card)
                )
            }
            Box(modifier = Modifier.fillMaxWidth().height(140.dp)) {
                Skeleton(
                    modifier = Modifier.fillMaxSize(),
                    width = 0.dp,
                    height = 0.dp,
                    shape = RoundedCornerShape(RoadbookTheme.Radius.card)
                )
            }
            Box(modifier = Modifier.fillMaxWidth().height(180.dp)) {
                Skeleton(
                    modifier = Modifier.fillMaxSize(),
                    width = 0.dp,
                    height = 0.dp,
                    shape = RoundedCornerShape(RoadbookTheme.Radius.card)
                )
            }
        }
    }
}

private val DATE_FMT = SimpleDateFormat("MM/dd HH:mm", Locale.US)
private val TIME_FMT = SimpleDateFormat("HH:mm", Locale.US)

@Composable
private fun rememberDateFormat(pattern: String): SimpleDateFormat =
    remember(pattern) { SimpleDateFormat(pattern, Locale.US) }

private fun formatKm(km: Float): String =
    if (km == km.toLong().toFloat()) {
        km.toLong().toString()
    } else {
        String.format(Locale.US, "%.1f", km)
    }

private fun tripDurationMinutes(trip: TripRecord): Long =
    ((trip.endTs - trip.startTs) / 60000L).coerceAtLeast(0L)
