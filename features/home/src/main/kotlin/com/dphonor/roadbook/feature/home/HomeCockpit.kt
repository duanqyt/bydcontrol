package com.dphonor.roadbook.feature.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dphonor.roadbook.core.model.Door
import com.dphonor.roadbook.core.model.Field
import com.dphonor.roadbook.core.model.Gear
import com.dphonor.roadbook.core.model.PowerState
import com.dphonor.roadbook.core.model.Source
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.model.Window
import com.dphonor.roadbook.core.protocol.BleState
import com.dphonor.roadbook.data.automation.AutomationSettings
import com.dphonor.roadbook.designsystem.components.actions.RoadbookIcon
import com.dphonor.roadbook.designsystem.modifiers.pressable
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme
import com.dphonor.roadbook.designsystem.theme.RoadbookTypeScale
import com.dphonor.roadbook.feature.ble.BleAutomation
import com.dphonor.roadbook.feature.ble.BleLiveUi
import com.dphonor.roadbook.feature.home.refresher.VehicleStatusRefresher
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.round

/**
 * 首页「控制塔」视觉层。
 *
 * 设计方向：黑/白/红/灰的仪表盘（instrument panel）。
 * - 整页只有一个深色焦点：车辆控制面板。锁车是面板里唯一实心红按钮。
 * - 车况、行驶、能量压成两条横向信息带，不再各占一张大卡。
 * - 未绑定车辆用一行提示条，不再用整屏插画。
 * - 功能色只在必要处出现：车窗冷蓝、透气青、尾门琥珀、充电绿。
 */

// P1-8：控制塔圆角沉淀为 token（RoadbookTheme.Radius.cockpit / cockpitInner）。
private val CockpitShape = RoundedCornerShape(RoadbookTheme.Radius.cockpit)
private val CockpitInnerShape = RoundedCornerShape(RoadbookTheme.Radius.cockpitInner)

/**
 * 顶部身份区：车名 + 一行同步信息 + 纯图标刷新。
 *
 * 刷新按钮从「图标 + 刷新中」文字按钮收成一个 40dp 圆形图标点：
 * 刷新中转圈，平时只留 18dp 图标，右侧不再出现大块文字。
 */
@Composable
internal fun CockpitIdentityHeader(
    name: String,
    subtitle: String,
    subtitleColor: Color,
) {
    val colors = RoadbookTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                style = RoadbookTypeScale.title.copy(fontWeight = FontWeight.Bold),
                color = colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .background(subtitleColor, CircleShape),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = subtitle,
                    style = RoadbookTypeScale.minor,
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * 未绑定提示条：40dp 车图标 + 两行文案 + 红色「去授权」胶囊。
 * 高度控制在 64dp，不再让空态插画占据首屏。
 */
@Composable
internal fun CockpitBindingBanner(onAuthorize: () -> Unit) {
    val colors = RoadbookTheme.colors
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(RoadbookTheme.Radius.lg),
        color = colors.surface,
        contentColor = colors.text,
        border = BorderStroke(1.dp, colors.line),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = RoadbookTheme.Spacing.md, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .background(colors.dangerSoft, RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(RoadbookIcon.Car),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = colors.accent,
                )
            }
            Spacer(modifier = Modifier.width(11.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.home_unbound_title),
                    style = RoadbookTypeScale.body.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.text,
                )
                Spacer(modifier = Modifier.height(1.dp))
                Text(
                    text = stringResource(R.string.home_unbound_hint),
                    style = RoadbookTypeScale.footnote,
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Surface(
                onClick = onAuthorize,
                shape = RoundedCornerShape(RoadbookTheme.Radius.pill),
                color = colors.accent,
                contentColor = colors.onAccent,
            ) {
                Text(
                    text = stringResource(R.string.home_action_go_authorize),
                    style = RoadbookTypeScale.minor.copy(fontWeight = FontWeight.SemiBold),
                    modifier = Modifier.padding(horizontal = RoadbookTheme.CardSpacing.compact, vertical = RoadbookTheme.Spacing.sm),
                )
            }
        }
    }
}

/**
 * 深色控制塔：通道选择、门锁主操作、6 个高频控制放在同一张卡里。
 *
 * 这是整页唯一的「深色焦点」，也是首屏第一优先级。车况/能量卡都在它之后，
 * 不再把车辆控制挤到第二屏。
 */
@Composable
internal fun CockpitControlDeck(
    snapshot: VehicleSnapshot,
    selectedChannel: String,
    onSelectChannel: (String) -> Unit,
    bleUi: BleLiveUi,
    authorized: Boolean,
    actionStatus: String,
    onLock: () -> Unit,
    onAction: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = RoadbookTheme.colors
    val context = LocalContext.current.applicationContext
    val cloudReady = selectedChannel == CHANNEL_CLOUD &&
        VehicleStatusRefresher.cloudChannel(context) != null
    val bleReady = bleUi.connection is BleState.Ready
    val connText = when {
        !authorized -> stringResource(R.string.home_channel_unauthorized)
        selectedChannel == CHANNEL_CLOUD ->
            if (cloudReady) stringResource(R.string.home_channel_cloud_ready)
            else stringResource(R.string.home_channel_cloud_needs_net)
        bleReady -> stringResource(R.string.home_channel_key_authed)
        bleUi.isWorking -> stringResource(R.string.home_channel_connecting)
        else -> stringResource(R.string.home_channel_idle)
    }
    val connColor = when {
        !authorized -> colors.warning
        selectedChannel == CHANNEL_CLOUD -> if (cloudReady) colors.success else colors.textMuted
        bleReady -> colors.success
        bleUi.isWorking -> colors.info
        else -> colors.textMuted
    }

    val locked = snapshot.locked.value
    val lockTitle = when (locked) {
        true -> stringResource(R.string.home_primary_title_locked)
        false -> stringResource(R.string.home_primary_title_unlocked)
        null -> stringResource(R.string.home_primary_title_unknown)
    }
    val lockSubtitle = when (locked) {
        true -> stringResource(R.string.home_lock_subtitle_locked)
        false -> stringResource(R.string.home_lock_subtitle_unlocked)
        null -> stringResource(R.string.home_lock_subtitle_unknown)
    }
    val lockAction = when (locked) {
        true -> stringResource(R.string.home_action_unlock)
        false -> stringResource(R.string.home_action_lock)
        null -> stringResource(R.string.home_action_unavailable)
    }

    val engineOn = snapshot.power.value == PowerState.ACC ||
        snapshot.power.value == PowerState.ON ||
        snapshot.power.value == PowerState.READY
    val engineKnown = snapshot.power.value != null &&
        snapshot.power.value != PowerState.UNKNOWN
    val engineLabel = when {
        !engineKnown -> stringResource(R.string.home_action_start_stop)
        engineOn -> stringResource(R.string.home_action_flameout)
        else -> stringResource(R.string.home_action_start)
    }

    val controls = listOf(
        CockpitControl(
            id = ACTION_WINDOWS,
            label = stringResource(R.string.home_action_windows),
            icon = RoadbookIcon.Windows,
            tint = colors.funcAc,
        ),
        CockpitControl(
            id = ACTION_VENT,
            label = stringResource(R.string.home_action_vent),
            icon = RoadbookIcon.Vent,
            tint = colors.funcVent,
        ),
        CockpitControl(
            id = ACTION_TRUNK,
            label = if (snapshot.trunkOpen.value == true) {
                stringResource(R.string.home_action_trunk_close)
            } else {
                stringResource(R.string.home_action_trunk)
            },
            icon = RoadbookIcon.Trunk,
            tint = colors.funcTrunk,
        ),
        CockpitControl(
            id = ACTION_FLASH,
            label = stringResource(R.string.home_action_flash),
            icon = RoadbookIcon.Bolt,
            tint = colors.funcFind,
        ),
        CockpitControl(
            id = ACTION_FIND,
            label = stringResource(R.string.home_action_find),
            icon = RoadbookIcon.Pin,
            tint = colors.textSecondary,
        ),
        CockpitControl(
            id = if (engineOn) ACTION_FLAMEOUT else ACTION_START,
            label = engineLabel,
            icon = RoadbookIcon.Power,
            tint = if (engineOn) colors.warning else colors.success,
            enabled = engineKnown,
            danger = engineOn,
        ),
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .shadow(
                elevation = 8.dp,
                shape = CockpitShape,
                // P1-6：阴影色走语义 token（浅/暗各一套），不再硬编码。
                ambientColor = colors.shadowAmbient,
                spotColor = colors.shadowSpot,
            )
            .background(colors.surface, CockpitShape)
            .border(1.dp, colors.line, CockpitShape)
            .padding(RoadbookTheme.CardSpacing.compact),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(19.dp)
                    .background(colors.accent, RoundedCornerShape(2.dp)),
            )
            Spacer(modifier = Modifier.width(9.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.home_control_section),
                    style = RoadbookTypeScale.subtitle.copy(fontWeight = FontWeight.Bold),
                    color = colors.text,
                )
                Spacer(modifier = Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .background(connColor, CircleShape),
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = connText,
                        style = RoadbookTypeScale.footnote,
                        color = colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            CockpitChannelSwitch(
                selected = selectedChannel,
                enabled = true,
                bleReady = bleReady,
                cloudReady = cloudReady,
                onSelect = onSelectChannel,
            )
        }

        Spacer(modifier = Modifier.height(13.dp))
        LockActionRow(
            locked = locked,
            title = lockTitle,
            subtitle = lockSubtitle,
            action = lockAction,
            onClick = onLock,
        )
        Spacer(modifier = Modifier.height(10.dp))

        controls.chunked(3).forEachIndexed { index, rowItems ->
            if (index > 0) Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                rowItems.forEachIndexed { colIndex, control ->
                    // U7（P1-14）：快捷键入场 stagger——全局序 × 40ms 递增延迟，200ms 淡入+上移。
                    // MutableTransitionState(false) + LaunchedEffect 启动，只在首帧入场一次。
                    val staggerState = remember {
                        androidx.compose.animation.core.MutableTransitionState(false)
                    }
                    androidx.compose.runtime.LaunchedEffect(Unit) {
                        kotlinx.coroutines.delay((index * 3 + colIndex) * 40L)
                        staggerState.targetState = true
                    }
                    AnimatedVisibility(
                        visibleState = staggerState,
                        enter = fadeIn(tween(200)) +
                            slideInVertically(tween(200)) { it / 3 },
                        exit = fadeOut(tween(150)),
                    ) {
                        CockpitControlTile(
                            control = control,
                            onClick = { onAction(control.id) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                repeat(3 - rowItems.size) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }

        Spacer(modifier = Modifier.height(11.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .background(
                        if (bleReady || cloudReady) colors.success else colors.textMuted,
                        CircleShape,
                    ),
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = actionStatus,
                style = RoadbookTypeScale.footnote,
                color = colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private data class CockpitControl(
    val id: String,
    val label: String,
    val icon: Int,
    val tint: Color,
    val enabled: Boolean = true,
    val danger: Boolean = false,
)

@Composable
private fun CockpitChannelSwitch(
    selected: String,
    enabled: Boolean,
    bleReady: Boolean,
    cloudReady: Boolean,
    onSelect: (String) -> Unit,
) {
    val colors = RoadbookTheme.colors
    Row(
        modifier = Modifier
            .background(colors.surfaceSunken, RoundedCornerShape(RoadbookTheme.Radius.pill))
            .border(
                1.dp,
                colors.line,
                RoundedCornerShape(RoadbookTheme.Radius.pill),
            )
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        CockpitChannelOption(
            label = stringResource(R.string.home_channel_ble),
            icon = RoadbookIcon.Bluetooth,
            ready = bleReady,
            selected = selected == CHANNEL_BLE,
            enabled = enabled,
            onClick = { onSelect(CHANNEL_BLE) },
        )
        CockpitChannelOption(
            label = stringResource(R.string.home_channel_cloud),
            icon = RoadbookIcon.Cloud,
            ready = cloudReady,
            selected = selected == CHANNEL_CLOUD,
            enabled = enabled,
            onClick = { onSelect(CHANNEL_CLOUD) },
        )
    }
}

@Composable
private fun CockpitChannelOption(
    label: String,
    icon: Int,
    ready: Boolean,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = RoadbookTheme.colors
    val content = when {
        !enabled -> colors.textMuted.copy(alpha = 0.45f)
        selected -> colors.surface
        else -> colors.textMuted
    }
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(RoadbookTheme.Radius.pill),
        color = if (selected) colors.text else Color.Transparent,
        contentColor = content,
        modifier = Modifier.height(30.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .background(
                        if (ready) colors.success else content.copy(alpha = 0.55f),
                        CircleShape,
                    ),
            )
            Spacer(modifier = Modifier.width(5.dp))
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                modifier = Modifier.size(12.dp),
                tint = content,
            )
            Spacer(modifier = Modifier.width(3.dp))
            Text(
                text = label,
                style = RoadbookTypeScale.footnote.copy(fontWeight = FontWeight.SemiBold),
                color = content,
            )
        }
    }
}

@Composable
private fun LockActionRow(
    locked: Boolean?,
    title: String,
    subtitle: String,
    action: String,
    onClick: () -> Unit,
) {
    val colors = RoadbookTheme.colors
    val dangerTone = locked == false
    val enabled = locked != null
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(RoadbookTheme.Radius.lg),
        color = if (dangerTone) colors.dangerSoft else colors.surfaceSunken,
        contentColor = colors.text,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = RoadbookTheme.Spacing.md, vertical = RoadbookTheme.Spacing.sm + 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .background(
                        if (locked == true) colors.accent else colors.surfaceSunken,
                        CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(
                        if (locked == true) RoadbookIcon.Lock else RoadbookIcon.Unlock
                    ),
                    contentDescription = null,
                    modifier = Modifier.size(21.dp),
                    tint = colors.text,
                )
            }
            Spacer(modifier = Modifier.width(11.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = RoadbookTypeScale.bodyStrong.copy(fontWeight = FontWeight.SemiBold),
                    color = if (dangerTone) colors.danger else colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(1.dp))
                Text(
                    text = subtitle,
                    style = RoadbookTypeScale.footnote,
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Surface(
                shape = RoundedCornerShape(RoadbookTheme.Radius.pill),
                color = when {
                    !enabled -> colors.surfaceSunken
                    dangerTone -> colors.accent
                    else -> Color.Transparent
                },
                contentColor = when {
                    !enabled -> colors.textMuted.copy(alpha = 0.5f)
                    dangerTone -> colors.onAccent
                    else -> colors.text
                },
                border = if (enabled && !dangerTone) {
                    BorderStroke(1.dp, colors.line)
                } else {
                    null
                },
            ) {
                Text(
                    text = action,
                    style = RoadbookTypeScale.minor.copy(fontWeight = FontWeight.SemiBold),
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                )
            }
        }
    }
}

@Composable
private fun CockpitControlTile(
    control: CockpitControl,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = RoadbookTheme.colors
    val contentColor = when {
        !control.enabled -> colors.textMuted.copy(alpha = 0.4f)
        control.danger -> colors.warning
        else -> colors.text
    }
    Surface(
        onClick = onClick,
        enabled = control.enabled,
        shape = CockpitInnerShape,
        color = colors.surfaceSunken,
        contentColor = contentColor,
        modifier = modifier.height(48.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(control.icon),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = if (control.enabled) control.tint else contentColor,
            )
            Spacer(modifier = Modifier.width(7.dp))
            Text(
                text = control.label,
                style = RoadbookTypeScale.minor.copy(fontWeight = FontWeight.Medium),
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * 车况状态带：原来的 2×2 大格子压成一行四项。
 *
 * 读数仍然逐项保留（门锁/电源/车窗/尾门），未知不会被隐藏；
 * 风险行只在「未锁 + 窗/尾门未关」时出现。
 */
@Composable
internal fun CockpitStatusCard(
    snapshot: VehicleSnapshot,
    nowMs: Long,
    automation: BleAutomation,
    onRiskAction: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = RoadbookTheme.colors
    val overview = safetyOverview(snapshot, nowMs)

    val safetyFields: List<Field<*>> = buildList {
        add(snapshot.locked)
        add(snapshot.power)
        Window.entries.filter { it != Window.SUNROOF }.forEach { win ->
            snapshot.windowsOpen[win]?.let { add(it) }
        }
        add(snapshot.trunkOpen)
    }
    val oldest = safetyFields.filter { it.at > 0L }.minByOrNull { it.at }
    val sourceLabel = when (oldest?.source) {
        Source.BLE -> stringResource(R.string.home_channel_ble)
        Source.CLOUD -> stringResource(R.string.home_channel_cloud)
        Source.LOCAL -> stringResource(R.string.home_source_local)
        null -> null
    }
    val syncLine = if (oldest != null) {
        val time = stringResource(R.string.home_sync_at, formatClockCockpit(oldest.at))
        if (sourceLabel != null) "$time · $sourceLabel" else time
    } else {
        stringResource(R.string.home_sync_never)
    }
    val autoOn = stringResource(R.string.home_automation_on)
    val autoOff = stringResource(R.string.home_automation_off)
    val autoText = when {
        automation.pausedUntil > nowMs -> stringResource(
            R.string.home_automation_temp_away,
            ((automation.pausedUntil - nowMs + 59_999L) / 60_000L).toInt(),
        )
        !automation.approachUnlock && !automation.leaveLock ->
            stringResource(R.string.home_automation_off_all)
        else -> stringResource(
            R.string.home_automation_summary,
            if (automation.approachUnlock) autoOn else autoOff,
            if (automation.leaveLock) autoOn else autoOff,
        )
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(RoadbookTheme.Radius.card),
        color = colors.surface,
        contentColor = colors.text,
        border = BorderStroke(1.dp, colors.line),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                // P1-9：三张同级密排卡统一 padding（compact 16 / compactVertical 14）。
                .padding(
                    horizontal = RoadbookTheme.CardSpacing.compact,
                    vertical = RoadbookTheme.CardSpacing.compactVertical,
                ),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.home_status_card_title),
                    style = RoadbookTypeScale.body.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.text,
                    modifier = Modifier.weight(1f),
                )
                SafetyStatusPill(level = overview.level, title = overview.title)
            }
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                overview.items.forEach { item ->
                    SafetyMiniCell(
                        item = item,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            // U7（P1-15）：风险行出现/消失加过渡——AnimatedVisibility 以 riskText 是否
            // 非空驱动，退出动画期间 riskText 已变 null，content 内需要 nullable 兜底。
            AnimatedVisibility(
                visible = overview.riskText != null,
                enter = fadeIn(tween(RoadbookTheme.Motion.fast)) +
                    expandVertically(tween(RoadbookTheme.Motion.normal)),
                exit = fadeOut(tween(RoadbookTheme.Motion.fast)) +
                    shrinkVertically(tween(RoadbookTheme.Motion.fast)),
            ) {
                val riskText = overview.riskText ?: return@AnimatedVisibility
                val riskLabel = when (overview.riskAction) {
                    SAFETY_ACTION_WINDOWS -> stringResource(R.string.home_risk_action_windows)
                    SAFETY_ACTION_TRUNK -> stringResource(R.string.home_risk_action_trunk)
                    else -> null
                }
                Surface(
                    onClick = { overview.riskAction?.let(onRiskAction) },
                    shape = RoundedCornerShape(12.dp),
                    color = colors.dangerSoft,
                    contentColor = colors.danger,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = riskText,
                            style = RoadbookTypeScale.minor.copy(fontWeight = FontWeight.Medium),
                            color = colors.danger,
                            modifier = Modifier.weight(1f),
                        )
                        if (riskLabel != null) {
                            Text(
                                text = riskLabel,
                                style = RoadbookTypeScale.minor.copy(fontWeight = FontWeight.Bold),
                                color = colors.danger,
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(9.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = syncLine,
                    style = RoadbookTypeScale.footnote,
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = autoText,
                    style = RoadbookTypeScale.footnote,
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End,
                )
            }
        }
    }
}

@Composable
private fun SafetyStatusPill(level: SafetyLevel, title: String) {
    val colors = RoadbookTheme.colors
    val (container, content) = when (level) {
        SafetyLevel.SAFE -> colors.successSoft to colors.success
        SafetyLevel.ATTENTION -> colors.warningSoft to colors.warning
        SafetyLevel.UNKNOWN -> colors.surfaceSunken to colors.textMuted
    }
    Surface(
        shape = RoundedCornerShape(RoadbookTheme.Radius.pill),
        color = container,
        contentColor = content,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .background(content, CircleShape),
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = title,
                style = RoadbookTypeScale.footnote.copy(fontWeight = FontWeight.SemiBold),
                color = content,
            )
        }
    }
}

@Composable
private fun SafetyMiniCell(item: SafetyItem, modifier: Modifier = Modifier) {
    val colors = RoadbookTheme.colors
    val valueColor = when (item.tone) {
        SafetyTone.OK -> colors.text
        SafetyTone.ATTENTION -> colors.warning
        SafetyTone.UNKNOWN -> colors.textMuted
    }
    Column(modifier = modifier) {
        Text(
            text = item.label,
            style = RoadbookTypeScale.footnote,
            color = colors.textMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(2.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(4.5.dp)
                    .background(valueColor, CircleShape),
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = item.value.substringBefore(" · "),
                style = RoadbookTypeScale.compactBody.copy(fontWeight = FontWeight.SemiBold),
                color = valueColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 时间戳 → HH:mm（本地时区）。 */
private fun formatClockCockpit(at: Long): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(at))

/**
 * 行驶与能量合并卡：车速、挡位、电量/续航共用一条横向信息带。
 *
 * 原来 44sp 车速 + 36sp 挡位 + 独立能量卡合计约 350dp；这里压到约 150dp，
 * 让「车辆控制」留在首屏。电量条会随数值做弹簧动画，但数字仍是即时值。
 */
@Composable
internal fun CockpitDriveEnergyCard(
    snapshot: VehicleSnapshot,
    modifier: Modifier = Modifier,
) {
    val colors = RoadbookTheme.colors
    val speed = snapshot.speedKph.value
    val gear = snapshot.gear.value?.takeIf { it != Gear.UNKNOWN }
    val battery = snapshot.batteryPercent.value?.coerceIn(0, 100)
    val rangeKm = snapshot.evRangeKm.value
    val inside = snapshot.insideTempC.value ?: snapshot.ac.value?.insideC
    val outside = snapshot.outsideTempC.value ?: snapshot.ac.value?.outsideC
    val charging = snapshot.charging.value
    val chargePower = snapshot.chargePowerKw.value
    val chargeRemain = snapshot.chargeRemainMin.value
    val fuelPercent = snapshot.fuelPercent.value?.coerceIn(0, 100)
    val fuelRange = snapshot.fuelRangeKm.value

    val driveState = when {
        speed == null -> stringResource(R.string.home_unreported)
        speed > 0 -> stringResource(R.string.home_drive_driving)
        else -> stringResource(R.string.home_drive_parked)
    }
    val chargeRemainUnit = stringResource(R.string.home_unit_minutes_suffix)
    val chargeLine = when (charging) {
        true -> buildList {
            add(stringResource(R.string.home_status_charging))
            chargePower?.let { add("${formatCockpitTemp(it)} kW") }
            chargeRemain?.let { add("$it $chargeRemainUnit") }
        }.joinToString(" · ")
        false -> stringResource(R.string.home_status_not_charging)
        null -> stringResource(R.string.home_status_charging_unknown)
    }
    val temperatureLine = buildString {
        append(stringResource(R.string.home_drive_cabin))
        append(' ')
        append(inside?.let { "${formatCockpitTemp(it)}°" } ?: "--")
        append(" · ")
        append(stringResource(R.string.home_drive_outside))
        append(' ')
        append(outside?.let { "${formatCockpitTemp(it)}°" } ?: "--")
    }
    // 能量语义统一走绿色；只有低电量用琥珀色提示，避免把「有电」误读成警示。
    val batteryColor = when {
        battery == null -> colors.textMuted
        battery <= 15 -> colors.warning
        else -> colors.success
    }
    val barColor = when {
        battery != null && battery <= 15 -> colors.warning
        else -> colors.success
    }
    val targetFraction = (battery ?: 0) / 100f
    val barFraction by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "battery-fill",
    )

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(RoadbookTheme.Radius.card),
        color = colors.surface,
        contentColor = colors.text,
        border = BorderStroke(1.dp, colors.line),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                // P1-9：与车况卡同组 padding。
                .padding(
                    horizontal = RoadbookTheme.CardSpacing.compact,
                    vertical = RoadbookTheme.CardSpacing.compactVertical,
                ),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.home_drive_energy_title),
                    // P1-7：标题同 caption 档加字距，letterSpacing 单独保留（token 无对应字段）。
                    style = RoadbookTypeScale.caption.copy(letterSpacing = 0.2.sp),
                    color = colors.textSecondary,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .background(
                            if (speed != null && speed > 0) colors.accent else colors.success,
                            CircleShape,
                        ),
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = driveState,
                    style = RoadbookTypeScale.footnote,
                    color = colors.textMuted,
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.home_drive_speed_label),
                        style = RoadbookTypeScale.footnote,
                        color = colors.textMuted,
                    )
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = speed?.toString() ?: "--",
                            style = RoadbookTypeScale.display.copy(fontWeight = FontWeight.Bold),
                            color = if (speed != null) colors.text else colors.textMuted,
                            maxLines = 1,
                        )
                        Text(
                            text = stringResource(R.string.home_unit_kmh),
                            style = RoadbookTypeScale.footnote,
                            color = colors.textMuted,
                            modifier = Modifier.padding(start = 3.dp, bottom = 4.dp),
                        )
                    }
                }
                CockpitMetricDivider()
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.home_drive_gear_label),
                        style = RoadbookTypeScale.footnote,
                        color = colors.textMuted,
                    )
                    Text(
                        text = gear?.name ?: "--",
                        style = RoadbookTypeScale.display.copy(fontWeight = FontWeight.SemiBold),
                        color = if (gear != null) colors.text else colors.textMuted,
                        maxLines = 1,
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.home_battery),
                        style = RoadbookTypeScale.footnote,
                        color = colors.textMuted,
                    )
                    Text(
                        text = battery?.let { "$it%" } ?: "--",
                        style = RoadbookTypeScale.title.copy(fontWeight = FontWeight.Bold),
                        color = batteryColor,
                        maxLines = 1,
                    )
                }
                CockpitMetricDivider()
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.home_range),
                        style = RoadbookTypeScale.footnote,
                        color = colors.textMuted,
                    )
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = rangeKm?.toString() ?: "--",
                            style = RoadbookTypeScale.title.copy(fontWeight = FontWeight.SemiBold),
                            color = if (rangeKm != null) colors.success else colors.textMuted,
                            maxLines = 1,
                        )
                        Text(
                            text = stringResource(R.string.home_unit_kilometers),
                            style = RoadbookTypeScale.footnote,
                            color = if (rangeKm != null) colors.success else colors.textMuted,
                            modifier = Modifier.padding(start = 3.dp, bottom = 3.dp),
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .background(
                        colors.surfaceSunken,
                        RoundedCornerShape(RoadbookTheme.Radius.pill),
                    ),
            ) {
                if (barFraction > 0f) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(barFraction)
                            .background(
                                barColor,
                                RoundedCornerShape(RoadbookTheme.Radius.pill),
                            ),
                    )
                }
            }
            Spacer(modifier = Modifier.height(9.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = temperatureLine,
                    style = RoadbookTypeScale.footnote,
                    color = colors.textMuted,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = chargeLine,
                    style = RoadbookTypeScale.footnote.copy(
                        fontWeight = if (charging == true) FontWeight.SemiBold else FontWeight.Normal
                    ),
                    color = if (charging == true) colors.success else colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End,
                )
            }
            if (fuelPercent != null) {
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = buildString {
                        append(stringResource(R.string.home_fuel))
                        append(" $fuelPercent%")
                        fuelRange?.let { append(" · $it km") }
                    },
                    style = RoadbookTypeScale.footnote,
                    color = colors.textMuted,
                )
            }
        }
    }
}

@Composable
private fun CockpitMetricDivider() {
    Box(
        modifier = Modifier
            .padding(horizontal = 10.dp)
            .width(1.dp)
            .height(30.dp)
            .background(RoadbookTheme.colors.line),
    )
}

private fun formatCockpitTemp(value: Double?): String {
    if (value == null || !value.isFinite()) return "--"
    val rounded = round(value * 10.0) / 10.0
    return if (rounded % 1.0 == 0.0) rounded.toInt().toString() else rounded.toString()
}

/**
 * 空调条：只保留「开关 + 目标温度」，不重复座舱/车外温度。
 * 开启时用冷青色（功能色），红色仍只留给门锁等最高优先级动作。
 */
@Composable
internal fun CockpitClimateStrip(
    snapshot: VehicleSnapshot,
    onToggleAc: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = RoadbookTheme.colors
    val acState = snapshot.ac.value
    val isOn = acState?.on == true
    val known = acState?.on != null
    val target = acState?.targetC
    val subtitle = when {
        !known -> stringResource(R.string.home_climate_unknown)
        isOn -> stringResource(
            R.string.home_climate_running,
            target?.let { formatCockpitTemp(it) }
                ?: stringResource(R.string.home_value_missing),
        )
        else -> stringResource(
            R.string.home_climate_off,
            target?.let { formatCockpitTemp(it) }
                ?: stringResource(R.string.home_value_missing),
        )
    }
    val accent = colors.funcAc

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(RoadbookTheme.Radius.lg),
        color = colors.surface,
        contentColor = colors.text,
        border = BorderStroke(1.dp, colors.line),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                // P1-9：与三张同级卡对齐（13/10 视觉上等同于 compact 组）。
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .background(
                        if (isOn) colors.funcAcSoft else colors.surfaceSunken,
                        RoundedCornerShape(12.dp),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(RoadbookIcon.Snow),
                    contentDescription = null,
                    modifier = Modifier.size(19.dp),
                    tint = if (isOn) accent else colors.textMuted,
                )
            }
            Spacer(modifier = Modifier.width(11.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.home_climate_title),
                    style = RoadbookTypeScale.body.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.text,
                )
                Spacer(modifier = Modifier.height(1.dp))
                Text(
                    text = subtitle,
                    style = RoadbookTypeScale.footnote,
                    color = if (isOn) accent else colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            CockpitToggle(
                checked = isOn,
                enabled = known,
                activeColor = accent,
                onCheckedChange = { onToggleAc() },
            )
        }
    }
}

@Composable
private fun CockpitToggle(
    checked: Boolean,
    enabled: Boolean,
    activeColor: Color,
    onCheckedChange: (Boolean) -> Unit,
) {
    val colors = RoadbookTheme.colors
    // P1-5：semantics lambda 非 composable，状态描述需在组合期解析。
    val stateOn = stringResource(R.string.home_switch_on)
    val stateOff = stringResource(R.string.home_switch_off)
    val knobOffset by animateDpAsState(
        targetValue = if (checked) 18.dp else 0.dp,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium,
        ),
        label = "toggle-knob",
    )
    Surface(
        onClick = { onCheckedChange(!checked) },
        enabled = enabled,
        shape = RoundedCornerShape(RoadbookTheme.Radius.pill),
        color = when {
            !enabled -> colors.surfaceSunken
            checked -> activeColor
            else -> colors.surfaceSunken
        },
        modifier = Modifier
            .width(44.dp)
            .height(26.dp)
            .semantics {
                role = Role.Switch
                stateDescription = if (checked) stateOn else stateOff
            },
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(26.dp)
                .padding(3.dp),
            contentAlignment = Alignment.TopStart,
        ) {
            // P1-10：knob 恒白是对齐 BYD 控件的刻意选择（轨道深灰时白球合理），
            // 不随主题 surface 反转，避免暗色下 knob 不可见。
            Box(
                modifier = Modifier
                    .offset(x = knobOffset)
                    .size(20.dp)
                    .background(Color.White, CircleShape),
            )
        }
    }
}

/**
 * 车辆详情：默认收起，只露一行摘要。
 *
 * 车门/车窗/胎压是二级信息，不再把首屏拉成长列表；用户需要时再展开。
 */
@Composable
internal fun CockpitDetailsCard(
    snapshot: VehicleSnapshot,
    modifier: Modifier = Modifier,
) {
    val colors = RoadbookTheme.colors
    var expanded by remember { mutableStateOf(false) }
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 90f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium,
        ),
        label = "details-chevron",
    )
    val missing = stringResource(R.string.home_value_missing)
    val closed = stringResource(R.string.home_state_closed_full)
    val open = stringResource(R.string.home_state_open_full)

    val doorSlots = listOf(Door.FL, Door.FR, Door.RL, Door.RR)
    val windowSlots = listOf(Window.FL, Window.FR, Window.RL, Window.RR)
    val doorKnown = doorSlots.mapNotNull { snapshot.doorsOpen[it]?.value }
    val windowKnown = windowSlots.mapNotNull { snapshot.windowsOpen[it]?.value }
    val doorOpen = doorKnown.count { it }
    val windowOpen = windowKnown.count { it }
    val doorSummary = when {
        doorKnown.isEmpty() -> missing
        doorOpen > 0 -> stringResource(R.string.home_details_open_count, doorOpen)
        doorKnown.size < doorSlots.size ->
            stringResource(R.string.home_details_known_count, doorKnown.size, doorSlots.size)
        else -> stringResource(R.string.home_details_closed_all)
    }
    val windowSummary = when {
        windowKnown.isEmpty() -> missing
        windowOpen > 0 -> stringResource(R.string.home_details_open_count, windowOpen)
        windowKnown.size < windowSlots.size ->
            stringResource(R.string.home_details_known_count, windowKnown.size, windowSlots.size)
        else -> stringResource(R.string.home_details_closed_all)
    }
    val sunroofValue = when (snapshot.skylightOpen.value) {
        true -> open
        false -> closed
        null -> missing
    }
    val trunkValue = when (snapshot.trunkOpen.value) {
        true -> open
        false -> closed
        null -> missing
    }
    val allUnknown = doorKnown.isEmpty() &&
        windowKnown.isEmpty() &&
        snapshot.skylightOpen.value == null &&
        snapshot.trunkOpen.value == null
    val collapsedSummary = if (allUnknown) {
        stringResource(R.string.home_details_waiting)
    } else {
        stringResource(
            R.string.home_details_summary,
            stringResource(R.string.home_details_doors),
            doorSummary,
            stringResource(R.string.home_details_windows),
            windowSummary,
        )
    }
    val doorColor = if (doorOpen > 0) colors.warning else colors.text
    val windowColor = if (windowOpen > 0) colors.warning else colors.text
    val sunroofColor = if (snapshot.skylightOpen.value == true) colors.warning else colors.text
    val trunkColor = if (snapshot.trunkOpen.value == true) colors.warning else colors.text

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(RoadbookTheme.Radius.lg),
        color = colors.surface,
        contentColor = colors.text,
        border = BorderStroke(1.dp, colors.line),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize(),
        ) {
            Surface(
                onClick = { expanded = !expanded },
                shape = RoundedCornerShape(RoadbookTheme.Radius.lg),
                color = Color.Transparent,
                contentColor = colors.text,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.home_details_title),
                            style = RoadbookTypeScale.compactBody.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.text,
                        )
                        Spacer(modifier = Modifier.height(1.dp))
                        Text(
                            text = collapsedSummary,
                            style = RoadbookTypeScale.footnote,
                            color = colors.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .background(colors.surfaceSunken, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(RoadbookIcon.Chev),
                            contentDescription = if (expanded) {
                                stringResource(R.string.home_details_collapse)
                            } else {
                                stringResource(R.string.home_details_expand)
                            },
                            modifier = Modifier
                                .size(14.dp)
                                .rotate(chevronRotation),
                            tint = colors.textSecondary,
                        )
                    }
                }
            }

            if (expanded) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp)
                        .height(1.dp)
                        .background(colors.line),
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                ) {
                    Text(
                        text = stringResource(R.string.home_details_glass_title),
                        style = RoadbookTypeScale.footnote,
                        color = colors.textMuted,
                    )
                    Spacer(modifier = Modifier.height(7.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CockpitDetailTile(
                            label = stringResource(R.string.home_details_doors),
                            value = doorSummary,
                            valueColor = doorColor,
                            modifier = Modifier.weight(1f),
                        )
                        CockpitDetailTile(
                            label = stringResource(R.string.home_details_windows),
                            value = windowSummary,
                            valueColor = windowColor,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CockpitDetailTile(
                            label = stringResource(R.string.home_window_sunroof),
                            value = sunroofValue,
                            valueColor = sunroofColor,
                            modifier = Modifier.weight(1f),
                        )
                        CockpitDetailTile(
                            label = stringResource(R.string.home_trunk_label),
                            value = trunkValue,
                            valueColor = trunkColor,
                            modifier = Modifier.weight(1f),
                        )
                    }

                    Spacer(modifier = Modifier.height(13.dp))
                    Text(
                        text = stringResource(R.string.home_details_tire_title),
                        style = RoadbookTypeScale.footnote,
                        color = colors.textMuted,
                    )
                    Spacer(modifier = Modifier.height(7.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            R.string.home_tire_front_left,
                            R.string.home_tire_front_right,
                            R.string.home_tire_rear_left,
                            R.string.home_tire_rear_right,
                        ).forEachIndexed { index, labelRes ->
                            val kpa = snapshot.tireKpa.getOrNull(index)?.value
                            CockpitDetailTile(
                                label = stringResource(labelRes),
                                value = kpa?.toString() ?: missing,
                                unit = stringResource(R.string.home_unit_kilopascals),
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(11.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(R.string.home_total_mileage),
                            style = RoadbookTypeScale.footnote,
                            color = colors.textMuted,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = snapshot.totalMileageKm.value?.let {
                                "${NumberFormat.getIntegerInstance(Locale.getDefault()).format(it)} km"
                            } ?: missing,
                            style = RoadbookTypeScale.minor.copy(fontWeight = FontWeight.Medium),
                            color = colors.textSecondary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CockpitDetailTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    unit: String? = null,
    valueColor: Color = RoadbookTheme.colors.text,
) {
    val colors = RoadbookTheme.colors
    Surface(
        modifier = modifier.heightIn(min = 50.dp),
        shape = RoundedCornerShape(12.dp),
        color = colors.surfaceSunken,
        contentColor = colors.text,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
        ) {
            Text(
                text = label,
                style = RoadbookTypeScale.micro,
                color = colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = value,
                    style = RoadbookTypeScale.compactBody.copy(fontWeight = FontWeight.SemiBold),
                    color = valueColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (unit != null) {
                    Text(
                        text = unit,
                        style = RoadbookTypeScale.footnote,
                        color = colors.textMuted,
                        modifier = Modifier.padding(start = 2.dp, bottom = 1.dp),
                    )
                }
            }
        }
    }
}
