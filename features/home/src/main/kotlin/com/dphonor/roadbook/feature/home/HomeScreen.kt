package com.dphonor.roadbook.feature.home

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dphonor.roadbook.core.protocol.BleState
import com.dphonor.roadbook.core.domain.Channel
import com.dphonor.roadbook.core.state.VehicleStateCache
import com.dphonor.roadbook.core.domain.ActionId
import com.dphonor.roadbook.core.domain.ChannelPolicy
import com.dphonor.roadbook.core.domain.CommandRequest
import com.dphonor.roadbook.core.domain.CommandResult
import com.dphonor.roadbook.core.domain.TriggerSource
import com.dphonor.roadbook.core.error.AppError
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.runtime.ActionFeedback
import com.dphonor.roadbook.core.runtime.LockReview
import com.dphonor.roadbook.designsystem.components.actions.PrimaryActionCard
import com.dphonor.roadbook.designsystem.components.actions.RoadbookIcon
import com.dphonor.roadbook.designsystem.components.actions.SectionHeader
import com.dphonor.roadbook.designsystem.components.actions.StatusPill
import com.dphonor.roadbook.designsystem.components.actions.StatusTone
import com.dphonor.roadbook.designsystem.components.actions.ValueTile
import com.dphonor.roadbook.designsystem.components.control.RoundControl
import com.dphonor.roadbook.designsystem.components.feedback.ResultRibbon
import com.dphonor.roadbook.designsystem.components.feedback.ResultRibbonTone
import com.dphonor.roadbook.designsystem.components.forms.SwitchRow
import com.dphonor.roadbook.designsystem.components.forms.SegmentedControl
import com.dphonor.roadbook.designsystem.components.gauge.RingGauge
import com.dphonor.roadbook.designsystem.components.typography.NumberText
import com.dphonor.roadbook.designsystem.theme.GlassRadius
import com.dphonor.roadbook.designsystem.theme.LocalGlassNight
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme
import com.dphonor.roadbook.feature.ble.BleLiveController
import com.dphonor.roadbook.feature.ble.BleLiveUi
import com.dphonor.roadbook.feature.home.refresher.CloudLockReviewer
import com.dphonor.roadbook.feature.home.refresher.VehicleStatusRefresher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.round

private const val ACTION_LOCK = "lock"
private const val ACTION_TRUNK = "trunk"
private const val ACTION_FLASH = "flash"
private const val ACTION_WINDOWS = "windows"
private const val ACTION_AC = "ac"
private const val ACTION_FIND = "find"
private const val ACTION_START = "start"
private const val ACTION_FLAMEOUT = "flameout"
private const val ACTION_VENT = "vent"
private const val NOTICE_CLEAR_MS = 3_000L

/** 滚动边缘渐隐条高度（skill §6、原型 .scroll-edge）：顶栏下缘一条。 */
private val ScrollEdgeHeight = 32.dp

/** 滚动位移超过此值后渐隐条完全显现（有内容压近玻璃边时才出现）。 */
private val ScrollEdgeThreshold = 10.dp

/**
 * 滚动边缘渐隐条：页面底色 → 透明 的纵向渐变，24-32dp 高。
 *
 * 作用（skill §6 adaptivity、原型 .scroll-edge）：内容滚动靠近玻璃边时，先用一条渐隐条
 * 把内容「溶入」页面底色，避免内容直接顶到玻璃边，强化悬浮层与内容的空间分离（§16 Spatiality）。
 * 无内容压近时 alpha=0 不绘制，零开销。
 *
 * @param top true 为顶栏下缘（底色→透明，向下消隐）；false 为操作台上缘（透明→底色，向上消隐）。
 */
@Composable
private fun ScrollEdgeFade(
    scrollState: LazyListState,
    top: Boolean,
    modifier: Modifier = Modifier
) {
    val bg = MaterialTheme.colorScheme.background
    val scrolled = scrollState.firstVisibleItemScrollOffset > ScrollEdgeThreshold.value
    val alpha = if (scrolled) 1f else 0f

    Canvas(
        modifier = modifier
            .size(ScrollEdgeHeight)
            .alpha(alpha)
    ) {
        val brush = Brush.verticalGradient(
            colors = if (top) {
                listOf(bg.copy(alpha = 0.6f), bg.copy(alpha = 0f))
            } else {
                listOf(bg.copy(alpha = 0f), bg.copy(alpha = 0.6f))
            }
        )
        drawRect(brush = brush)
    }
}

/**
 * 车辆首页。
 *
 * 页面无参数：AppShell 拥有窗口壳与导航。数据来自 [VehicleStateCache]（写入点统一属接线冲刺），
 * 动作通过 [BleLiveController] 真实下发；控制器未连接时诚实提示，无演示模式入口。
 * 车况刷新走 [VehicleStatusRefresher]（阶段 2），进页自动拉取 + 手动刷新。
 *
 * @param onGoAuthorize 未授权时跳转账户页扫码引导（审计 V17 空态卡）。
 * @param onGoSettings 点击齿轮跳转设置页。
 */
@Composable
fun HomeScreen(
    ble: BleLiveController? = null,
    onGoAuthorize: () -> Unit = {},
    actionFeedback: ActionFeedback? = null,
    onGoSettings: () -> Unit = {},
) {
    val snapshot by VehicleStateCache.state.collectAsStateWithLifecycle()
    val refreshUi by VehicleStatusRefresher.ui.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val appContext = LocalContext.current.applicationContext

    HomeContent(
        snapshot = snapshot,
        ble = ble,
        onGoAuthorize = onGoAuthorize,
        actionFeedback = actionFeedback,
        onGoSettings = onGoSettings,
        fetching = refreshUi.fetching,
        statusError = refreshUi.statusError,
        connected = refreshUi.lastVehicleRefreshAt > 0L && refreshUi.statusError == null,
        onRefresh = {
            scope.launch {
                VehicleStatusRefresher.refresh(appContext)
            }
        },
    )
}

@Composable
private fun HomeContent(
    snapshot: VehicleSnapshot,
    ble: BleLiveController? = null,
    onGoAuthorize: () -> Unit = {},
    actionFeedback: ActionFeedback? = null,
    onGoSettings: () -> Unit = {},
    fetching: Boolean = false,
    statusError: String? = null,
    connected: Boolean = false,
    onRefresh: () -> Unit = {},
) {
    var localNotice by remember { mutableStateOf<String?>(null) }
    // 二次确认目标：start=启动、flameout=熄火、windows=关车窗、trunk=开关后备箱、vent=透气
    var confirmAction by remember { mutableStateOf<String?>(null) }
    // 滚动状态：驱动顶栏下缘的滚动边缘渐隐（skill §6、原型 .scroll-edge）
    val scrollState = rememberLazyListState()
    val appContext = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()

    LaunchedEffect(localNotice) {
        if (localNotice == null) return@LaunchedEffect
        delay(NOTICE_CLEAR_MS)
        localNotice = null
    }

    // 进页 LaunchedEffect 拉取一次真实车况（阶段 2：真实车况上屏）
    LaunchedEffect(Unit) {
        VehicleStatusRefresher.refresh(appContext)
    }

    // 未授权时显示「去授权」引导卡，点击跳账户页扫码
    val showAuthorize = statusError == VehicleStatusRefresher.ERR_NOT_AUTHORIZED

    // BLE 实时 UI 态：驱动通道状态行与刷新交互。ble 为 null 时用空态。
    // 用 null 兜底的 StateFlow 订阅（lint ProduceStateDoesNotAssignValue：produceState
    // 内的 collect 回调赋值不被静态分析识别，改用 collectAsState）。
    val bleUi: BleLiveUi by ble?.ui?.collectAsState()
        ?: remember { mutableStateOf(BleLiveUi()) }

    // 通道切换：蓝牙 / 云端 双段。云端模式控制走 CloudControlChannel（T027）。
    var selectedChannel by remember { mutableStateOf("蓝牙") }

    // 预先在组合期解析文案，避免在非 @Composable 回调里调 stringResource
    val textAcOff = stringResource(R.string.home_notice_ac_off)
    val textVentBleHint = stringResource(R.string.home_notice_vent_ble_hint)
    val textVentDispatched = stringResource(R.string.home_notice_vent_dispatched)
    val textStartConfirmed = stringResource(R.string.home_notice_start_confirmed)
    val textStopDispatched = stringResource(R.string.home_notice_stop_dispatched)
    val textWindowsClosed = stringResource(R.string.home_notice_windows_closed)

    // 云端控车（T027）：Home 页「云端」模式下经 CloudControlChannel 执行动作，
    // 登录 → execute → Confirmed 更新本地缓存。失败映射为用户可读文案。
    // 操作日志写入 ble 控制器（账户页操作日志卡消费同一流）。
    fun runCloud(action: ActionId, label: String, onDone: ((CommandResult) -> Unit)? = null) {
        val channel = VehicleStatusRefresher.cloudChannel(appContext)
        if (channel == null) {
            localNotice = "未授权，去账户页扫码"
            ble?.log("发送：$label", error = true)
            ble?.log("失败：未授权（无云端会话）", error = true)
            return
        }
        ble?.log("发送：$label")
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val login = channel.login()
            if (login.isFailure) {
                val msg = login.exceptionOrNull()?.message ?: "会话失效"
                ble?.log("$label 失败：云端登录失败（$msg）", error = true)
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    localNotice = "云端登录失败：$msg"
                }
                onDone?.invoke(
                    CommandResult.Failed("", Channel.CLOUD, AppError.CloudAuth, retryable = false),
                )
                return@launch
            }
            val result = channel.execute(
                CommandRequest(
                    action = action,
                    policy = ChannelPolicy.CLOUD_ONLY,
                    trigger = TriggerSource.UI,
                    createdAt = System.currentTimeMillis(),
                ),
            )
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                when (result) {
                    is CommandResult.Confirmed -> {
                        localNotice = "$label 已确认"
                        ble?.log("$label 已确认（云端）")
                    }
                    is CommandResult.Sent -> {
                        localNotice = "$label 已发出"
                        ble?.log("$label 已发出（云端）")
                    }
                    is CommandResult.Failed -> {
                        localNotice = "失败：${result.error.userMessage}"
                        ble?.log("$label 失败：${result.error.userMessage}", error = true)
                    }
                }
                onDone?.invoke(result)
            }
        }
    }

    val perform: (String) -> Unit = { id ->
        // 云端模式：全部分流到 CloudControlChannel；蓝牙模式维持原 BleLiveController 路径。
        if (selectedChannel == "云端") {
            when (id) {
                ACTION_LOCK -> {
                    val unlock = snapshot.locked.value == true
                    val lockAction = if (unlock) LockReview.Action.UNLOCK else LockReview.Action.LOCK
                    val actionAt = System.currentTimeMillis()
                    runCloud(
                        if (unlock) ActionId.UNLOCK else ActionId.LOCK,
                        if (unlock) "解锁" else "锁车",
                    ) { result ->
                        if (result is CommandResult.Confirmed) {
                            VehicleStateCache.setLocked(!unlock)
                            scope.launch {
                                val reviewResult = CloudLockReviewer.review(
                                    context = appContext,
                                    action = lockAction,
                                    actionAt = actionAt,
                                    feedback = actionFeedback,
                                )
                                localNotice = reviewResult.label
                            }
                        }
                    }
                }
                ACTION_TRUNK -> confirmAction = "trunk"
                ACTION_AC -> {
                    val turnOff = snapshot.ac.value?.on == true
                    runCloud(if (turnOff) ActionId.AC_OFF else ActionId.AC_ON, if (turnOff) "关空调" else "开空调") { result ->
                        if (result is CommandResult.Confirmed) {
                            VehicleStateCache.setAc(!turnOff)
                            localNotice = if (turnOff) textAcOff else "空调已开"
                        }
                    }
                }
                ACTION_FLASH -> runCloud(ActionId.FLASH, "闪灯")
                ACTION_WINDOWS -> confirmAction = "windows"
                ACTION_FIND -> runCloud(ActionId.FIND, "寻车")
                ACTION_START -> confirmAction = "start"
                ACTION_FLAMEOUT -> confirmAction = "flameout"
                ACTION_VENT -> runCloud(ActionId.WINDOWS_VENT, "透气")
                else -> Unit
            }
        } else {
        val controller = ble
        if (controller == null) {
            localNotice = "未连接车辆"
        } else {
            when (id) {
                ACTION_LOCK -> {
                    val unlock = snapshot.locked.value == true
                    val action = if (unlock) LockReview.Action.UNLOCK else LockReview.Action.LOCK
                    val actionAt = System.currentTimeMillis()
                    controller.run(
                        if (unlock) ActionId.UNLOCK else ActionId.LOCK,
                        if (unlock) "解锁" else "锁车",
                    ) { result ->
                        when (result) {
                            is CommandResult.Confirmed -> {
                                VehicleStateCache.setLocked(!unlock)
                                // 锁车/解锁 Confirmed 后触发云端复核（阶段 3）：
                                // 拉新鲜车况，三态文案，拒绝旧缓存报成功。
                                scope.launch {
                                    val reviewResult = CloudLockReviewer.review(
                                        context = appContext,
                                        action = action,
                                        actionAt = actionAt,
                                        feedback = actionFeedback,
                                    )
                                    localNotice = reviewResult.label
                                }
                            }
                            is CommandResult.Failed ->
                                localNotice = "失败：${result.error.userMessage}"
                            else -> Unit
                        }
                    }
                }
                ACTION_TRUNK -> confirmAction = "trunk"
                ACTION_AC -> {
                    val turnOff = snapshot.ac.value?.on == true
                    controller.run(
                        if (turnOff) ActionId.AC_OFF else ActionId.AC_ON,
                        if (turnOff) "关空调" else "开空调",
                    ) { result ->
                        when (result) {
                            is CommandResult.Confirmed -> {
                                VehicleStateCache.setAc(!turnOff)
                                localNotice = if (turnOff) textAcOff else "空调已开"
                            }
                            is CommandResult.Failed ->
                                localNotice = "失败：${result.error.userMessage}"
                            else -> Unit
                        }
                    }
                }
                ACTION_FLASH -> controller.run(ActionId.FLASH, "闪灯") { result ->
                    localNotice = if (result is CommandResult.Failed) {
                        "失败：${result.error.userMessage}"
                    } else {
                        "闪灯已下发"
                    }
                }
                ACTION_WINDOWS -> confirmAction = "windows"
                ACTION_FIND -> controller.run(ActionId.FIND, "寻车") { result ->
                    localNotice = if (result is CommandResult.Failed) {
                        "失败：${result.error.userMessage}"
                    } else {
                        "寻车已下发"
                    }
                }
                ACTION_START -> confirmAction = "start"
                ACTION_FLAMEOUT -> confirmAction = "flameout"
                ACTION_VENT -> {
                    // 透气：BLE 通道无回执，仅「已下发」；BLE 模式下提示切云端（qinl VehicleScreen.kt:528-532）
                    val isBleMode = controller.mode.value == com.dphonor.roadbook.feature.ble.BleMode.DEMO
                    if (isBleMode) {
                        localNotice = textVentBleHint
                    } else {
                        controller.run(ActionId.WINDOWS_VENT, "透气") { result ->
                            localNotice = if (result is CommandResult.Failed) {
                                "失败：${result.error.userMessage}"
                            } else {
                                textVentDispatched
                            }
                        }
                    }
                }
            }
        }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxHeight()
                .widthIn(max = RoadbookTheme.Size.contentMaxWidth)
                .fillMaxWidth(),
            state = scrollState,
            contentPadding = PaddingValues(
                start = RoadbookTheme.Spacing.lg,
                top = RoadbookTheme.Spacing.sm,
                end = RoadbookTheme.Spacing.lg,
                bottom = RoadbookTheme.Spacing.xxxl
            ),
            verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.xl)
        ) {
            item(key = "notice") {
                ResultRibbon(
                    text = localNotice.orEmpty(),
                    tone = ResultRibbonTone.Info,
                    visible = localNotice != null
                )
            }
            item(key = "title") {
                // 页面级标题区（卡外）：车辆名 + 连接状态副标题 + 右侧图标钮（铃铛/齿轮/刷新）
                TitleArea(
                    snapshot = snapshot,
                    connected = connected,
                    fetching = fetching,
                    onRefresh = onRefresh,
                    onGoSettings = onGoSettings,
                )
            }
            item(key = "online_pill") {
                // 离线/在线 pill：标题区下方独立胶囊
                OnlinePill(online = snapshot.online.value)
            }
            item(key = "authorize") {
                // 未授权引导卡（审计 V17）：hero 区显示引导卡
                if (showAuthorize) {
                    AuthorizeCard(onClick = onGoAuthorize)
                }
            }
            item(key = "hero") { HeroCard(snapshot = snapshot, connected = connected) }
            item(key = "primary") {
                PrimaryVehicleAction(
                    snapshot = snapshot,
                    onClick = { perform(ACTION_LOCK) }
                )
            }
            item(key = "channel") {
                // 通道切换 Segmented（审计 V9）：蓝牙 / 云端 双段切换 + 通道状态行
                ChannelSwitch(
                    selected = selectedChannel,
                    onSelect = { selectedChannel = it },
                    bleUi = bleUi,
                    authorized = statusError != VehicleStatusRefresher.ERR_NOT_AUTHORIZED,
                )
            }
            item(key = "quick") {
                // 车辆控制网格：SectionHeader + RoundControl ×8
                ControlGrid(
                    locked = snapshot.locked.value,
                    trunkOpen = snapshot.trunkOpen.value,
                    onAction = perform
                )
            }
            item(key = "climate") {
                ClimateCard(snapshot = snapshot, onToggleAc = { perform(ACTION_AC) })
            }
            item(key = "condition") { VehicleCondition(snapshot = snapshot) }
        }

        // 滚动边缘渐隐（skill §6、原型 .scroll-edge）：顶栏下缘一条，
        // 内容压近时显现，把内容溶入底色，避免直接顶到玻璃边，强化悬浮层与内容的空间分离。
        ScrollEdgeFade(
            scrollState = scrollState,
            top = true,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .widthIn(max = RoadbookTheme.Size.contentMaxWidth)
                .fillMaxWidth()
                .padding(horizontal = RoadbookTheme.Spacing.lg)
        )
    }

    confirmAction?.let { kind ->
        val titleText = when (kind) {
            "start" -> stringResource(R.string.home_confirm_start_title)
            "flameout" -> stringResource(R.string.home_confirm_stop_title)
            "windows" -> stringResource(R.string.home_confirm_windows_title)
            "trunk" -> stringResource(R.string.home_confirm_trunk_title)
            else -> stringResource(R.string.home_confirm_default_title)
        }
        val bodyText = when (kind) {
            "start" -> stringResource(R.string.home_confirm_start_body)
            "flameout" -> stringResource(R.string.home_confirm_stop_body)
            "windows" -> stringResource(R.string.home_confirm_windows_body)
            "trunk" -> {
                val open = snapshot.trunkOpen.value == true
                if (open) stringResource(R.string.home_confirm_trunk_close_body)
                else stringResource(R.string.home_confirm_trunk_open_body)
            }
            else -> ""
        }
        AlertDialog(
            onDismissRequest = { confirmAction = null },
            title = { Text(titleText) },
            text = { Text(bodyText) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmAction = null
                        val controller = ble
                        if (controller == null) {
                            localNotice = "未连接车辆"
                            return@TextButton
                        }
                        when (kind) {
                            "start" -> controller.run(ActionId.ENGINE_START, "启动") { result ->
                                localNotice = when (result) {
                                    is CommandResult.Confirmed -> textStartConfirmed
                                    is CommandResult.Failed -> "失败：${result.error.userMessage}"
                                    else -> null
                                }
                            }
                            "flameout" -> controller.run(ActionId.ENGINE_STOP, "熄火") { result ->
                                localNotice = when (result) {
                                    is CommandResult.Confirmed -> textStopDispatched
                                    is CommandResult.Failed -> "失败：${result.error.userMessage}"
                                    else -> null
                                }
                            }
                            "windows" -> controller.run(ActionId.WINDOWS_CLOSE, "关车窗") { result ->
                                when (result) {
                                    is CommandResult.Confirmed -> {
                                        VehicleStateCache.setWindowsClosed()
                                        localNotice = textWindowsClosed
                                    }
                                    is CommandResult.Failed -> localNotice = "失败：${result.error.userMessage}"
                                    else -> Unit
                                }
                            }
                            "trunk" -> {
                                val open = snapshot.trunkOpen.value == true
                                controller.run(
                                    if (open) ActionId.TRUNK_CLOSE else ActionId.TRUNK_OPEN,
                                    if (open) "关后备箱" else "开后备箱",
                                ) { result ->
                                    when (result) {
                                        is CommandResult.Confirmed -> {
                                            VehicleStateCache.setTrunk(!open)
                                            localNotice = if (open) "后备箱已关" else "后备箱已开"
                                        }
                                        is CommandResult.Failed -> localNotice = "失败：${result.error.userMessage}"
                                        else -> Unit
                                    }
                                }
                            }
                        }
                    }
                ) { Text(stringResource(R.string.home_action_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmAction = null }) {
                    Text(stringResource(R.string.home_action_cancel))
                }
            },
        )
    }
}

/**
 * 页面级标题区（卡外）：车辆名大粗黑体 + 连接状态副标题 + 右侧 40dp 图标钮
 * （铃铛通知位预留 / 齿轮跳设置 / 刷新图标钮）。
 */
@Composable
private fun TitleArea(
    snapshot: VehicleSnapshot,
    connected: Boolean,
    fetching: Boolean,
    onRefresh: () -> Unit,
    onGoSettings: () -> Unit,
) {
    val colors = RoadbookTheme.colors
    val name = snapshot.name.value?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.home_unknown_vehicle)
    val subtitle = if (connected)
        stringResource(R.string.home_conn_connected)
    else
        stringResource(R.string.home_conn_disconnected)

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.xs)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = name,
                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Black),
                    color = colors.text,
                    maxLines = 1
                )
                Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.xs))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted
                )
            }
            Spacer(modifier = Modifier.width(RoadbookTheme.Spacing.sm))
            // 铃铛通知位预留
            TitleIconButton(
                iconRes = RoadbookIcon.Bell,
                contentDescription = "通知",
                onClick = {}
            )
            TitleIconButton(
                iconRes = RoadbookIcon.Refresh,
                contentDescription = stringResource(R.string.home_action_refresh),
                fetching = fetching,
                onClick = onRefresh
            )
            TitleIconButton(
                iconRes = RoadbookIcon.Sliders,
                contentDescription = "设置",
                onClick = onGoSettings
            )
        }
    }
}

/**
 * 标题区 40dp 圆形图标钮：实色白底圆（无玻璃）+ 灰细线图标，按压缩放。
 */
@Composable
private fun TitleIconButton(
    iconRes: Int,
    contentDescription: String,
    onClick: () -> Unit,
    fetching: Boolean = false,
) {
    val transition = rememberInfiniteTransition(label = "refresh-rotate")
    val rotation by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1000),
            repeatMode = RepeatMode.Restart
        ),
        label = "refresh-rotate"
    )
    val circleColor = MaterialTheme.colorScheme.surface
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = Color.Transparent,
        contentColor = RoadbookTheme.colors.textSecondary,
        modifier = Modifier
            .size(44.dp)
            .shadow(
                elevation = 6.dp,
                shape = CircleShape,
                ambientColor = Color(0x0F15181D),
                spotColor = Color(0x1A15181D)
            )
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .background(circleColor, CircleShape)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                .rotate(if (fetching) rotation else 0f)
                .padding(11.dp),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = contentDescription,
                tint = RoadbookTheme.colors.textSecondary
            )
        }
    }
}

/**
 * 离线/在线 pill：独立胶囊，统一 StatusPill 灰底灰字。在线时淡蓝底蓝字区分。
 */
@Composable
private fun OnlinePill(online: Boolean?) {
    val colors = RoadbookTheme.colors
    val isOnline = online == true
    val label = when (online) {
        true -> stringResource(R.string.home_online_online)
        false -> stringResource(R.string.home_online_offline)
        null -> stringResource(R.string.home_value_missing)
    }
    // 在线：淡蓝底蓝字；离线/未知：统一灰底灰字 StatusPill
    if (isOnline) {
        Surface(
            modifier = Modifier.widthIn(min = 120.dp, max = 160.dp),
            shape = RoundedCornerShape(RoadbookTheme.Radius.pill),
            color = colors.infoSoft,
            contentColor = colors.link
        ) {
            Row(
                modifier = Modifier
                    .padding(horizontal = RoadbookTheme.Spacing.md, vertical = RoadbookTheme.Spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)
            ) {
                Box(
                    modifier = Modifier
                        .size(RoadbookTheme.Spacing.sm)
                        .background(colors.link, CircleShape)
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.link
                )
            }
        }
    } else {
        StatusPill(
            text = label,
            tone = StatusTone.Neutral,
            modifier = Modifier.widthIn(min = 120.dp, max = 160.dp)
        )
    }
}

/**
 * 未授权引导卡（审计 V17）：未扫码授权时引导跳账户页。
 */
@Composable
private fun AuthorizeCard(onClick: () -> Unit) {
    val colors = RoadbookTheme.colors
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(
                elevation = 8.dp,
                shape = RoundedCornerShape(GlassRadius.component),
                ambientColor = Color(0x0F15181D),
                spotColor = Color(0x1A15181D)
            ),
        shape = RoundedCornerShape(GlassRadius.component),
        color = colors.surface,
        contentColor = colors.text
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(RoadbookTheme.Spacing.lg),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.md)
        ) {
            Text(
                text = stringResource(R.string.home_authorize_card_hint),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary
            )
            TextButton(onClick = onClick) {
                Text(stringResource(R.string.home_action_go_authorize))
            }
        }
    }
}

/**
 * hero 大卡：RingGauge（SOC）居左 + 右侧四宫格两列 + 底部状态行。
 *
 * 视觉纪律：大圆角 20、极大留白；卡内 RingGauge/控件容器用 concentricInner(20,6)=14。
 */
@Composable
private fun HeroCard(
    snapshot: VehicleSnapshot,
    connected: Boolean,
) {
    val colors = RoadbookTheme.colors
    val soc = snapshot.batteryPercent.value?.coerceIn(0, 100)
    val batteryKnown = soc != null
    val evRange = snapshot.evRangeKm.value?.coerceAtLeast(0)
    val fuelPercent = snapshot.fuelPercent.value?.coerceIn(0, 100)
    val fuelRange = snapshot.fuelRangeKm.value?.coerceAtLeast(0)
    val locked = snapshot.locked.value

    // 底部状态行文案
    val hintRes = when (locked) {
        true -> R.string.home_hero_locked_hint
        false -> R.string.home_hero_unlocked_hint
        null -> R.string.home_hero_lock_unknown_hint
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            // 柔和投影：卡片从「贴在灰底上」变为「浮起」，双层（ambient 大范围 + spot 近场）。
            .shadow(
                elevation = 10.dp,
                shape = RoundedCornerShape(GlassRadius.component),
                ambientColor = Color(0x0F15181D),
                spotColor = Color(0x1A15181D)
            ),
        shape = RoundedCornerShape(GlassRadius.component),
        colors = CardDefaults.cardColors(containerColor = colors.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(RoadbookTheme.Spacing.xl)
        ) {
            // 主体：RingGauge 居左 + 右侧四宫格两列
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.xl),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // RingGauge：SOC 环形仪表，中心大数字 + %
                RingGauge(
                    progress = (soc ?: 0).toFloat() / 100f,
                    known = batteryKnown,
                    size = 136.dp,
                    strokeWidth = 11.dp
                )

                // 四宫格两列：电量 / 纯电续航 / 油量 / 燃油续航
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.lg)
                ) {
                    HeroQuadRow(
                        cells = listOf(
                            HeroQuadCellModel(
                                label = stringResource(R.string.home_battery),
                                value = soc?.toString().orEmpty(),
                                unit = stringResource(R.string.home_unit_percent),
                                known = batteryKnown
                            ),
                            HeroQuadCellModel(
                                label = stringResource(R.string.home_ev_range),
                                value = evRange?.toString().orEmpty(),
                                unit = stringResource(R.string.home_unit_kilometers),
                                known = evRange != null
                            ),
                        )
                    )
                    HeroQuadRow(
                        cells = listOf(
                            HeroQuadCellModel(
                                label = stringResource(R.string.home_fuel),
                                value = fuelPercent?.toString().orEmpty(),
                                unit = stringResource(R.string.home_unit_percent),
                                known = fuelPercent != null
                            ),
                            HeroQuadCellModel(
                                label = stringResource(R.string.home_fuel_range),
                                value = fuelRange?.toString().orEmpty(),
                                unit = stringResource(R.string.home_unit_kilometers),
                                known = fuelRange != null
                            ),
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.lg))

            // 底部状态行：分隔线上方，文案 + 右侧连接胶囊
            HorizontalDivider(color = colors.line)
            Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.md))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(hintRes),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary
                )
                Spacer(modifier = Modifier.width(RoadbookTheme.Spacing.sm))
                // 右侧连接胶囊：已连接淡蓝底蓝字，未连接统一灰底灰字 StatusPill
                if (connected) {
                    Surface(
                        shape = RoundedCornerShape(RoadbookTheme.Radius.pill),
                        color = colors.infoSoft,
                        contentColor = colors.link
                    ) {
                        Text(
                            text = "已连接",
                            modifier = Modifier.padding(
                                horizontal = RoadbookTheme.Spacing.md,
                                vertical = RoadbookTheme.Spacing.xs
                            ),
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                } else {
                    StatusPill(
                        text = "未连接",
                        tone = StatusTone.Neutral
                    )
                }
            }
        }
    }
}

/** 四宫格一行两列。 */
@Composable
private fun HeroQuadRow(cells: List<HeroQuadCellModel>) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.lg)
    ) {
        cells.forEach { cell ->
            HeroQuadCell(
                label = cell.label,
                value = cell.value,
                unit = cell.unit,
                known = cell.known,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

/** 四宫格单元格：标签 + NumberText 大数字。 */
@Composable
private fun HeroQuadCell(
    label: String,
    value: String,
    unit: String,
    known: Boolean,
    modifier: Modifier = Modifier,
) {
    // D3：浅色下大数字 weight 降为 700 减轻墨量过重；深色保持 800 维持对比。
    val numberWeight = if (LocalGlassNight.current) androidx.compose.ui.text.font.FontWeight.ExtraBold
    else androidx.compose.ui.text.font.FontWeight.Bold
    Column(modifier = modifier) {
        Text(
            text = label,
            style = TextStyle(fontSize = 11.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium),
            color = RoadbookTheme.colors.textMuted
        )
        Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.xs))
        NumberText(
            value = value,
            unit = unit,
            known = known,
            numberWeight = numberWeight,
            numberSize = 24.sp,
            unitSize = 12.sp
        )
    }
}

private data class HeroQuadCellModel(
    val label: String,
    val value: String,
    val unit: String,
    val known: Boolean,
)

@Composable
private fun PrimaryVehicleAction(snapshot: VehicleSnapshot, onClick: () -> Unit) {
    val locked = snapshot.locked.value
    val titleRes = when (locked) {
        true -> R.string.home_primary_title_locked
        false -> R.string.home_primary_title_unlocked
        null -> R.string.home_primary_title_unknown
    }
    val subtitleRes = when (locked) {
        true -> R.string.home_primary_subtitle_locked
        false -> R.string.home_primary_subtitle_unlocked
        null -> R.string.home_primary_subtitle_unknown
    }
    val actionRes = when (locked) {
        true -> R.string.home_action_unlock
        false -> R.string.home_action_lock
        null -> R.string.home_action_unavailable
    }

    PrimaryActionCard(
        title = stringResource(titleRes),
        subtitle = stringResource(subtitleRes),
        actionLabel = stringResource(actionRes),
        enabled = locked != null,
        glass = false,
        onClick = onClick
    )
}

/**
 * 通道切换（审计 V9）：蓝牙 / 云端 双段 Segmented + 通道状态行。
 *
 * UI 占位级：分流逻辑在 BleLiveController，此处仅展示与本地切换。
 */
@Composable
private fun ChannelSwitch(
    selected: String,
    onSelect: (String) -> Unit,
    bleUi: BleLiveUi,
    authorized: Boolean,
) {
    val colors = RoadbookTheme.colors
    // 通道状态行随所选通道变化：云端选中时显示云端可用性（会话是否有效），蓝牙选中时看 BLE 状态。
    val cloudSessionOk = selected == "云端" &&
        VehicleStatusRefresher.cloudChannel(LocalContext.current.applicationContext) != null
    val channelStatus = when {
        !authorized -> stringResource(R.string.home_channel_unauthorized)
        selected == "云端" ->
            if (cloudSessionOk) stringResource(R.string.home_channel_cloud_ready)
            else stringResource(R.string.home_channel_cloud_needs_net)
        bleUi.connection is BleState.Ready -> stringResource(R.string.home_channel_key_authed)
        bleUi.connection is BleState.Connecting ||
        bleUi.connection is BleState.Authenticating ||
        bleUi.connection is BleState.Scanning -> stringResource(R.string.home_channel_connecting)
        else -> stringResource(R.string.home_channel_cloud_needs_net)
    }
    val statusColor = when {
        !authorized -> colors.warning
        selected == "云端" && cloudSessionOk -> colors.success
        bleUi.connection is BleState.Ready -> colors.success
        bleUi.connection is BleState.Connecting ||
        bleUi.connection is BleState.Authenticating ||
        bleUi.connection is BleState.Scanning -> colors.info
        else -> colors.textMuted
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)
    ) {
        SegmentedControl(
            options = listOf(
                stringResource(R.string.home_channel_ble),
                stringResource(R.string.home_channel_cloud)
            ),
            selected = selected,
            onSelect = onSelect,
            enabled = authorized
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = RoadbookTheme.Spacing.sm),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // D3：通道状态行弱化——textMuted + 11sp，贴近 Segmented 下缘 8dp。
            Text(
                text = channelStatus,
                style = TextStyle(fontSize = 11.sp),
                color = colors.textMuted
            )
        }
    }
}

/**
 * 车辆控制网格：SectionHeader「车辆控制」+ 右侧「编辑」占位 → RoundControl ×8（4列2行）。
 */
@Composable
private fun ControlGrid(
    locked: Boolean?,
    trunkOpen: Boolean?,
    onAction: (String) -> Unit
) {
    val colors = RoadbookTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.lg)) {
        SectionHeader(
            title = stringResource(R.string.home_control_section),
            actionLabel = stringResource(R.string.home_control_edit),
            onAction = {}
        )
        // 4 列 2 行：解锁/锁车（互斥）/关车窗/车窗透气/开后备箱/关后备箱/闪灯/寻车
        // 每个控件带功能分类色：一眼区分动作类型（蓝=锁控、青=车窗、橙=后备箱、紫=寻车闪灯）
        val controls = listOf(
            ControlItem(
                id = ACTION_LOCK,
                label = if (locked == true) stringResource(R.string.home_action_unlock) else stringResource(R.string.home_action_lock),
                iconRes = if (locked == true) RoadbookIcon.Unlock else RoadbookIcon.Lock,
                enabled = locked != null,
                funcTint = colors.accent,
                funcTintSoft = colors.accentSoft
            ),
            ControlItem(
                id = ACTION_WINDOWS,
                label = stringResource(R.string.home_action_windows),
                iconRes = RoadbookIcon.Windows,
                funcTint = colors.funcVent,
                funcTintSoft = colors.funcVentSoft
            ),
            ControlItem(
                id = ACTION_VENT,
                label = stringResource(R.string.home_action_vent),
                iconRes = RoadbookIcon.Vent,
                funcTint = colors.funcVent,
                funcTintSoft = colors.funcVentSoft
            ),
            ControlItem(
                id = ACTION_TRUNK,
                label = if (trunkOpen == true) stringResource(R.string.home_action_trunk_close) else stringResource(R.string.home_action_trunk),
                iconRes = RoadbookIcon.Trunk,
                funcTint = colors.funcTrunk,
                funcTintSoft = colors.funcTrunkSoft
            ),
            ControlItem(
                id = ACTION_FLASH,
                label = stringResource(R.string.home_action_flash),
                iconRes = RoadbookIcon.Bolt,
                funcTint = colors.funcFind,
                funcTintSoft = colors.funcFindSoft
            ),
            ControlItem(
                id = ACTION_FIND,
                label = stringResource(R.string.home_action_find),
                iconRes = RoadbookIcon.Pin,
                funcTint = colors.funcFind,
                funcTintSoft = colors.funcFindSoft
            ),
        )
        // 4 列布局：第一行 4 个，第二行 2 个（留 2 格空位保持网格对齐）
        controls.chunked(4).forEachIndexed { rowIndex, rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.lg)
            ) {
                rowItems.forEach { control ->
                    RoundControl(
                        label = control.label,
                        onClick = { onAction(control.id) },
                        iconRes = control.iconRes,
                        enabled = control.enabled,
                        funcTint = control.funcTint,
                        funcTintSoft = control.funcTintSoft,
                        modifier = Modifier.weight(1f)
                    )
                }
                // 补齐空位保持网格对齐
                repeat(4 - rowItems.size) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

private data class ControlItem(
    val id: String,
    val label: String,
    val iconRes: Int,
    val enabled: Boolean = true,
    val funcTint: androidx.compose.ui.graphics.Color? = null,
    val funcTintSoft: androidx.compose.ui.graphics.Color? = null,
)

@Composable
private fun ClimateCard(snapshot: VehicleSnapshot, onToggleAc: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val acState = snapshot.ac.value
    val target = acState?.targetC
    val inside = acState?.insideC ?: snapshot.insideTempC.value
    val outside = acState?.outsideC ?: snapshot.outsideTempC.value
    val isOn = acState?.on == true
    val missing = stringResource(R.string.home_value_missing)
    val targetText = formatTemperature(target).ifBlank { missing }
    val subtitle = stringResource(
        if (isOn) R.string.home_climate_running else R.string.home_climate_off,
        targetText
    )

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(
                elevation = 8.dp,
                shape = RoundedCornerShape(GlassRadius.component),
                ambientColor = Color(0x0F15181D),
                spotColor = Color(0x1A15181D)
            ),
        shape = RoundedCornerShape(GlassRadius.component),
        color = colors.surface,
        contentColor = colors.onSurface
    ) {
        Column {
            SwitchRow(
                title = stringResource(R.string.home_climate_title),
                subtitle = subtitle,
                checked = isOn,
                enabled = acState?.on != null,
                onCheckedChange = { onToggleAc() }
            )
            HorizontalDivider(color = colors.outlineVariant)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = RoadbookTheme.Spacing.lg,
                        vertical = RoadbookTheme.Spacing.md
                    ),
                horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.md)
            ) {
                ClimateMetric(
                    label = stringResource(R.string.home_climate_target),
                    value = target,
                    missing = missing,
                    modifier = Modifier.weight(1f)
                )
                ClimateMetric(
                    label = stringResource(R.string.home_climate_inside),
                    value = inside,
                    missing = missing,
                    modifier = Modifier.weight(1f)
                )
                ClimateMetric(
                    label = stringResource(R.string.home_climate_outside),
                    value = outside,
                    missing = missing,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun ClimateMetric(
    label: String,
    value: Double?,
    missing: String,
    modifier: Modifier = Modifier
) {
    val valueText = if (value == null) {
        missing
    } else {
        stringResource(R.string.home_temperature_value, formatTemperature(value))
    }
    val valueStyle = if (LocalDensity.current.fontScale > 1.4f) {
        MaterialTheme.typography.titleMedium
    } else {
        MaterialTheme.typography.titleLarge
    }

    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = RoadbookTheme.colors.textMuted
        )
        Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.xs))
        Text(
            text = valueText,
            style = valueStyle,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun VehicleCondition(snapshot: VehicleSnapshot) {
    val missing = stringResource(R.string.home_value_missing)
    val tireUnit = stringResource(R.string.home_unit_kilopascals)
    val temperatureUnit = stringResource(R.string.home_unit_celsius)
    val metrics = listOf(
        ConditionMetric(
            label = stringResource(R.string.home_tire_front_left),
            value = snapshot.tireKpa.getOrNull(0)?.value?.toString() ?: missing,
            unit = tireUnit
        ),
        ConditionMetric(
            label = stringResource(R.string.home_tire_front_right),
            value = snapshot.tireKpa.getOrNull(1)?.value?.toString() ?: missing,
            unit = tireUnit
        ),
        ConditionMetric(
            label = stringResource(R.string.home_tire_rear_left),
            value = snapshot.tireKpa.getOrNull(2)?.value?.toString() ?: missing,
            unit = tireUnit
        ),
        ConditionMetric(
            label = stringResource(R.string.home_tire_rear_right),
            value = snapshot.tireKpa.getOrNull(3)?.value?.toString() ?: missing,
            unit = tireUnit
        ),
        ConditionMetric(
            label = stringResource(R.string.home_total_mileage),
            value = snapshot.totalMileageKm.value?.toString() ?: missing,
            unit = stringResource(R.string.home_unit_kilometers)
        ),
        ConditionMetric(
            label = stringResource(R.string.home_inside_temperature),
            value = temperatureText(snapshot.insideTempC.value, missing),
            unit = temperatureUnit
        ),
        ConditionMetric(
            label = stringResource(R.string.home_outside_temperature),
            value = temperatureText(snapshot.outsideTempC.value, missing),
            unit = temperatureUnit
        )
    )

    Column(verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.md)) {
        SectionHeader(title = stringResource(R.string.home_condition_section))
        Column(verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)) {
            metrics.chunked(2).forEach { rowMetrics ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)
                ) {
                    rowMetrics.forEach { metric ->
                        ValueTile(
                            label = metric.label,
                            value = metric.value,
                            unit = metric.unit,
                            stale = snapshot.stale,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        )
                    }
                    if (rowMetrics.size == 1) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

private data class ConditionMetric(
    val label: String,
    val value: String,
    val unit: String
)

private fun temperatureText(value: Double?, missing: String): String {
    val formatted = formatTemperature(value)
    return formatted.ifBlank { missing }
}

private fun formatTemperature(value: Double?): String {
    if (value == null || !value.isFinite()) return ""
    val rounded = round(value * 10.0) / 10.0
    return if (rounded % 1.0 == 0.0) {
        rounded.toInt().toString()
    } else {
        rounded.toString()
    }
}

@Preview(
    name = "Home · 浅色",
    group = "Home",
    showBackground = true,
    widthDp = 390,
    heightDp = 844,
    locale = "zh-rCN"
)
@Composable
private fun HomeScreenLightPreview() {
    RoadbookTheme(darkTheme = false) {
        HomeContent(snapshot = VehicleStateCache.state.collectAsState().value)
    }
}

@Preview(
    name = "Home · 深色",
    group = "Home",
    showBackground = true,
    widthDp = 390,
    heightDp = 844,
    locale = "zh-rCN"
)
@Composable
private fun HomeScreenDarkPreview() {
    RoadbookTheme(darkTheme = true) {
        HomeContent(snapshot = VehicleStateCache.state.collectAsState().value)
    }
}
