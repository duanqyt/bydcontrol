@file:OptIn(
    androidx.compose.foundation.ExperimentalFoundationApi::class,
    androidx.compose.material3.ExperimentalMaterial3Api::class,
)

package com.dphonor.roadbook.feature.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalOverscrollConfiguration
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.dphonor.roadbook.core.domain.ActionId
import com.dphonor.roadbook.core.domain.Channel
import com.dphonor.roadbook.core.domain.ChannelPolicy
import com.dphonor.roadbook.core.domain.CommandRequest
import com.dphonor.roadbook.core.domain.CommandResult
import com.dphonor.roadbook.core.domain.TriggerSource
import com.dphonor.roadbook.core.error.AppError
import com.dphonor.roadbook.core.model.Door
import com.dphonor.roadbook.core.model.Field
import com.dphonor.roadbook.core.model.PowerState
import com.dphonor.roadbook.core.model.Source
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.model.Window
import com.dphonor.roadbook.core.protocol.BleState
import com.dphonor.roadbook.core.runtime.ActionFeedback
import com.dphonor.roadbook.core.runtime.LockReview
import com.dphonor.roadbook.core.state.VehicleStateCache
import com.dphonor.roadbook.data.automation.AutomationSettings
import com.dphonor.roadbook.designsystem.components.actions.PrimaryActionCard
import com.dphonor.roadbook.designsystem.components.actions.RoadbookIcon
import com.dphonor.roadbook.designsystem.components.actions.SectionHeader
import com.dphonor.roadbook.designsystem.components.actions.StatusPill
import com.dphonor.roadbook.designsystem.components.actions.StatusTone
import com.dphonor.roadbook.designsystem.components.actions.ValueTile
import com.dphonor.roadbook.designsystem.components.control.RoundControl
import com.dphonor.roadbook.designsystem.components.feedback.ErrorBanner
import com.dphonor.roadbook.designsystem.components.feedback.Skeleton
import com.dphonor.roadbook.designsystem.components.forms.SegmentedControl
import com.dphonor.roadbook.designsystem.components.forms.SwitchRow
import com.dphonor.roadbook.designsystem.components.typography.NumberText
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme
import com.dphonor.roadbook.feature.ble.BleAutomation
import com.dphonor.roadbook.feature.ble.BleLiveController
import com.dphonor.roadbook.feature.ble.BleLiveUi
import com.dphonor.roadbook.feature.home.refresher.CloudLockReviewer
import com.dphonor.roadbook.feature.home.refresher.HomePollPolicy
import com.dphonor.roadbook.feature.home.refresher.UnlockCloudFallback
import com.dphonor.roadbook.feature.home.refresher.VehicleStatusRefresher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.round

internal const val ACTION_LOCK = "lock"
internal const val ACTION_TRUNK = "trunk"
internal const val ACTION_FLASH = "flash"
internal const val ACTION_WINDOWS = "windows"
internal const val ACTION_AC = "ac"
internal const val ACTION_FIND = "find"
internal const val ACTION_START = "start"
internal const val ACTION_FLAMEOUT = "flameout"
internal const val ACTION_VENT = "vent"
private const val NOTICE_CLEAR_MS = 3_000L

/** 自动链解锁云兜底：ActionFeedback 轮询间隔（RESUMED 期间）。 */
private const val UNLOCK_FALLBACK_POLL_MS = 2_000L

/** 自动链解锁云兜底：单次观察回看窗口（必须 ≥ wrapper 的 10s 失败样本窗）。 */
private const val FALLBACK_LOOKBACK_MS = 20_000L

/** 云端模式补拉三连（控制反馈提速 2026-12-05）：500ms / 1.5s / 3s 三次静默补拉。 */
internal const val CLOUD_REPULL_1_MS = 500L
internal const val CLOUD_REPULL_2_MS = 1_500L
internal const val CLOUD_REPULL_3_MS = 3_000L

internal const val CHANNEL_BLE = "蓝牙"
internal const val CHANNEL_CLOUD = "云端"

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
    // 控制反馈提速（2026-12-05）：车况渲染主数据源是 VehicleStateCache.state
    // （collectAsStateWithLifecycle 订阅 StateFlow），叠加订阅 VehicleStateCache.updates
    // 版本号流——0x36/0x32 推送帧到达 → applyVehicleStatus 实际落盘 → updates 版本
    // 递增 → 本组合立即重组，推送帧到看到车端结果不再等下一次轮询回调
    // （最坏 7~8s 反馈时延砍半的关键路径）。轮询保留为云端兜底/未连接场景。
    val snapshot by VehicleStateCache.state.collectAsStateWithLifecycle()
    val vehicleVersion by VehicleStateCache.updates.collectAsStateWithLifecycle()
    val refreshUi by VehicleStatusRefresher.ui.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val appContext = LocalContext.current.applicationContext

    HomeContent(
        snapshot = snapshot,
        vehicleVersion = vehicleVersion,
        ble = ble,
        onGoAuthorize = onGoAuthorize,
        actionFeedback = actionFeedback,
        onGoSettings = onGoSettings,
        fetching = refreshUi.fetching,
        statusError = refreshUi.statusError,
        lastVehicleRefreshAt = refreshUi.lastVehicleRefreshAt,
        emptyBackoff = refreshUi.emptyBackoff,
        onRefresh = {
            scope.launch {
                // 下拉刷新是唯一显式反馈入口；5s 轮询与动作后的即时刷新全部静默。
                // feat(wake)：下拉刷新是用户主动拉取 → force 口径（30s 唤醒节流档）。
                VehicleStatusRefresher.refresh(appContext, force = true)
            }
        },
    )
}

@Composable
private fun HomeContent(
    snapshot: VehicleSnapshot,
    /**
     * 缓存变更版本号（控制反馈提速）： VehicleStateCache.updates 的当前值。
     * 版本变化 → 本组合重组 → 所有子卡按最新 snapshot 渲染；推送帧到达即刷新，
     * 与轮询回调解耦。
     */
    vehicleVersion: Long = 0L,
    ble: BleLiveController? = null,
    onGoAuthorize: () -> Unit = {},
    actionFeedback: ActionFeedback? = null,
    onGoSettings: () -> Unit = {},
    fetching: Boolean = false,
    statusError: String? = null,
    lastVehicleRefreshAt: Long = 0L,
    /** 空壳退避感知（qinl 空壳语义）：上次拉取命中空壳 → 稳定档轮询放宽到 60s。 */
    emptyBackoff: Boolean = false,
    onRefresh: () -> Unit = {},
) {
    var localNotice by remember { mutableStateOf<String?>(null) }
    // U6（P1-13）：结果三态——与 localNotice 同步赋值，HomeRibbon 据此映射配色。
    var localNoticeTone by remember { mutableStateOf(HomeNoticeTone.Info) }
    // 锁车/解锁指令已下发、但车况尚未确认：主操作卡下方常驻“等待车况确认”，
    // 不再用 ACK 直接改写“已锁/未锁”。
    var lockReviewing by remember { mutableStateOf(false) }
    // 二次确认目标：start=启动、flameout=熄火、windows=关车窗、trunk=开关后备箱、vent=透气
    var confirmAction by remember { mutableStateOf<String?>(null) }

    // 确认冲刺窗口（控制反馈提速 2026-12-05）：最近一次控制动作（Sent/Confirmed 回执）
    // 时刻；10s 内 HomePollPolicy 进入 CONFIRM_SPRINT（500ms 轮询），结束自动回落阶梯。
    // 写入点：runConfirmed（BLE 全动作）与 runCloud（云端全动作）下发时刻。
    var lastActionAt by remember { mutableStateOf(0L) }

    // 确认态提前翻转（控制反馈提速 2026-12-05）：BLE 动作「已发出」后的本地等待标记，
    // 期望锁态流命中（0x32 帧锁态与期望一致）或云端 Confirmed 回执到达时清空。
    // true 期间主操作卡显示「XX 已发出…」等待态，命中即翻 Success「XX 已确认」。
    var lockSentPending by remember { mutableStateOf(false) }

    /** 等待中的动作名（锁车/解锁），供 10s 兜底提示文案复用。 */
    var pendingActionLabel by remember { mutableStateOf("") }
    // 滚动状态：驱动顶栏下缘的滚动边缘渐隐（skill §6、原型 .scroll-edge）
    val scrollState = rememberLazyListState()
    val appContext = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()

    // 通道切换：蓝牙 / 云端 双段。云端模式控制走 CloudControlChannel（T027）。
    // 声明前置：refreshNow（本地函数，定义在下方）按通道快照选补拉节奏，
    // Kotlin 本地闭包不允许前向引用，状态必须先于其消费函数声明。
    val selectedChannelState = remember { mutableStateOf(CHANNEL_BLE) }
    var selectedChannel by selectedChannelState

    val confirmRequired = remember {
        appContext.getSharedPreferences("ui", android.content.Context.MODE_PRIVATE)
            .getBoolean("confirm_actions", true)
    }

    /**
     * 控制动作后的即时车况刷新（静默），按通道分模式补拉（控制反馈提速 2026-12-05）：
     * - 云端模式：500ms / 1.5s / 3s 三次补拉——覆盖「车端执行要 1-2s」窗口，
     *   三连里总有一次落在车端执行完成之后（旧固定 2s 补两次都可能拉到旧状态）。
     *   通道以 selectedChannelState.value 快照判定：refreshNow 由动作回调触发时
     *   通道不可能同时被切换（动作在确认弹窗/点击中），快照足够且无竞态。
     * - BLE 模式：保持现状（立即 + 2s 补一次）——BLE 有 5s 推送帧 + updates 流直刷 UI，
     *   更快且省云端调用。
     * 静默口径：不弹错误横幅、不驱动下拉动画，车况有新值就原地更新。
     * feat(wake)：动作后补拉是用户主动触发的 force 口径（30s 唤醒节流档）。
     */
    fun refreshNow() {
        val cloudMode = selectedChannelState.value == CHANNEL_CLOUD
        scope.launch {
            VehicleStatusRefresher.refresh(appContext, silent = true, force = true)
            if (cloudMode) {
                delay(CLOUD_REPULL_1_MS)
                VehicleStatusRefresher.refresh(appContext, silent = true)
                delay(CLOUD_REPULL_2_MS - CLOUD_REPULL_1_MS)
                VehicleStatusRefresher.refresh(appContext, silent = true)
                delay(CLOUD_REPULL_3_MS - CLOUD_REPULL_2_MS)
                VehicleStatusRefresher.refresh(appContext, silent = true)
            } else {
                delay(2_000)
                VehicleStatusRefresher.refresh(appContext, silent = true)
            }
        }
    }

    /**
     * 解锁云端兜底入口（GAP-ANALYSIS §八 P0-1）：
     * BLE 解锁失败（手动回调或自动走近链观察命中）→ 尝试云端 OPENDOOR。
     * 幂等/冷却护栏在 [UnlockCloudFallback] 内部。
     */
    fun tryUnlockCloudFallback(actionAt: Long) {
        scope.launch(Dispatchers.IO) {
            val hit = UnlockCloudFallback.observe(
                context = appContext,
                actionAt = actionAt,
                feedback = actionFeedback,
            ) { text, err ->
                kotlinx.coroutines.withContext(Dispatchers.Main) {
                    ble?.log(text, error = err)
                }
            }
            if (hit) {
                kotlinx.coroutines.withContext(Dispatchers.Main) { refreshNow() }
            }
        }
    }

    val textAcOff = stringResource(R.string.home_notice_ac_off)
    val textVentCloudHint = stringResource(R.string.home_notice_vent_cloud_hint)
    val textVentNotEnabledHint = stringResource(R.string.home_notice_vent_not_enabled_hint)
    val textVentDispatched = stringResource(R.string.home_notice_vent_dispatched)
    val textStartConfirmed = stringResource(R.string.home_notice_start_confirmed)
    val textStopDispatched = stringResource(R.string.home_notice_stop_dispatched)
    val textWindowsClosed = stringResource(R.string.home_notice_windows_closed)
    // localNotice 文案资源化（P1-1/U1）：在组合期解析模板，非 Composable 回调里直接用变量
    val textNotConnected = stringResource(R.string.home_notice_not_connected)
    val textNotAuthorized = stringResource(R.string.home_notice_not_authorized)
    val textTrunkCloseSent = stringResource(R.string.home_notice_trunk_close_sent)
    val textTrunkOpenSent = stringResource(R.string.home_notice_trunk_open_sent)
    val textAcOn = stringResource(R.string.home_notice_ac_on)
    val textFlashSent = stringResource(R.string.home_notice_flash_sent)
    val textFindSent = stringResource(R.string.home_notice_find_sent)
    val textFailedTemplate = stringResource(R.string.home_notice_failed)
    val textCloudLoginFailedTemplate = stringResource(R.string.home_notice_cloud_login_failed)
    val textActionConfirmedTemplate = stringResource(R.string.home_notice_action_confirmed)
    val textActionSentTemplate = stringResource(R.string.home_notice_action_sent)

    // 确认后的实际执行体（从确认弹窗 onClick 提取；操作确认关闭时直达）。
    fun runConfirmed(kind: String) {
        val controller = ble
        if (controller == null) {
            localNotice = textNotConnected
            localNoticeTone = HomeNoticeTone.Warning
            return
        }
        // BLE 动作已下发：进入确认冲刺窗口（500ms 轮询 ×10s + 推送帧直刷 UI）。
        lastActionAt = System.currentTimeMillis()
        when (kind) {
            "start" -> controller.run(ActionId.ENGINE_START, "启动") { result ->
                localNotice = when (result) {
                    is CommandResult.Confirmed -> textStartConfirmed
                    is CommandResult.Failed -> textFailedTemplate.format(result.error.userMessage)
                    else -> null
                }
                localNoticeTone = when (result) {
                    is CommandResult.Confirmed -> HomeNoticeTone.Success
                    is CommandResult.Failed -> HomeNoticeTone.Error
                    else -> HomeNoticeTone.Info
                }
            }
            "flameout" -> controller.run(ActionId.ENGINE_STOP, "熄火") { result ->
                localNotice = when (result) {
                    is CommandResult.Confirmed -> textStopDispatched
                    is CommandResult.Failed -> textFailedTemplate.format(result.error.userMessage)
                    else -> null
                }
                localNoticeTone = when (result) {
                    // 熄火没有车况即时确认，措辞是「已下发」：Warning，不算成功。
                    is CommandResult.Confirmed -> HomeNoticeTone.Warning
                    is CommandResult.Failed -> HomeNoticeTone.Error
                    else -> HomeNoticeTone.Info
                }
            }
            "windows" -> controller.run(ActionId.WINDOWS_CLOSE, "关车窗") { result ->
                when (result) {
                    is CommandResult.Confirmed, is CommandResult.Sent -> {
                        // 不乐观改写「车窗已关」；车端结果确认改走两条快路径（控制反馈提速）：
                        // 1) 0x32/0x36 推送帧 → VehicleStateCache 落盘 → updates 流 → UI 立即重组；
                        // 2) 确认冲刺窗口 500ms 轮询兜底（推送新鲜自动跳过）。
                        // 旧「delay(3_000) 后单次拉取」固定等待已删——双路径都比 3s 快且不阻塞。
                        localNotice = textWindowsClosed
                        localNoticeTone = HomeNoticeTone.Warning
                    }
                    is CommandResult.Failed -> {
                        localNotice = textFailedTemplate.format(result.error.userMessage)
                        localNoticeTone = HomeNoticeTone.Error
                    }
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
                        is CommandResult.Confirmed, is CommandResult.Sent -> {
                            // 尾门状态以车况回读为准，不用回执直接翻转；
                            // 渲染路径同关窗：缓存流直刷 + 冲刺窗口 500ms 轮询兜底，
                            // 旧「delay(3_000) 后单次拉取」固定等待已删。
                            localNotice = if (open) textTrunkCloseSent else textTrunkOpenSent
                            localNoticeTone = HomeNoticeTone.Warning
                        }
                        is CommandResult.Failed -> {
                            localNotice = textFailedTemplate.format(result.error.userMessage)
                            localNoticeTone = HomeNoticeTone.Error
                        }
                        else -> Unit
                    }
                }
            }
        }
        refreshNow()
    }


    fun requestConfirm(kind: String) {
        if (confirmRequired) confirmAction = kind else runConfirmed(kind)
    }

    LaunchedEffect(localNotice) {
        if (localNotice == null) return@LaunchedEffect
        delay(NOTICE_CLEAR_MS)
        localNotice = null
    }

    // 进页/回前台立即拉一次，然后按 E5 阶梯轮询：前 30s 每 2s（页面刚打开的实时感），
    // 之后每 15s（稳定期；BLE 推送帧 <10s 内到过则跳过本轮云端拉取——推送数据比云端新，
    // 还省接口调用）。退后台自动停（repeatOnLifecycle），后台兜底由 BydControlService 负责。
    // 轮询全部静默：失败不弹横幅、不转圈，车况有新值就原地更新；显式反馈只留给下拉刷新。
    // 确认冲刺窗口（控制反馈提速）：控制动作 Sent/Confirmed 后 10s 内每 500ms 轮询一次，
    // 覆盖「车端执行要 1-2s、固定补拉可能拉到旧状态」的窗口；冲刺期内推送新鲜仍跳过云端
    // （推送帧已直进缓存，UI 随 updates 流重组），窗口结束自动回落阶梯。
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            // feat(wake)：进前台首拉是用户主动进入页面 → force 口径（30s 唤醒节流档）。
            VehicleStatusRefresher.refresh(appContext, silent = true, force = true)
            val resumedAt = System.currentTimeMillis()
            while (true) {
                val sinceResumed = System.currentTimeMillis() - resumedAt
                delay(
                    HomePollPolicy.nextIntervalMs(
                        sinceResumedMs = sinceResumed,
                        lastActionAt = lastActionAt,
                        now = System.currentTimeMillis(),
                        // qinl 空壳退避感知：上次拉取命中空壳（车醒但 TSP 缓存未就绪）
                        // → 稳定档放宽到 60s，过渡态不反复打云；冲刺/快速档不受限。
                        inEmptyBackoff = emptyBackoff,
                    )
                )
                // 推送新鲜跳过：0x36/0x32 推送帧 10s 内到过 → 不打云端（数据还比云端新）；
                // 冲刺期同样生效——推送帧已直进缓存，本轮只读缓存。
                if (HomePollPolicy.shouldSkipPoll(
                        lastPushAt = VehicleStateCache.lastPushAt,
                        now = System.currentTimeMillis(),
                    )
                ) {
                    continue
                }
                VehicleStatusRefresher.refresh(appContext, silent = true)
            }
        }
    }

    // 自动走近链的解锁云兜底观察（P0-1）：前台每 2s 扫一遍 ActionFeedback，
    // 命中「UNLOCK 已终态失败」且窗口内则尝试云端 OPENDOOR（幂等/冷却在 wrapper 内）。
    // 手动链失败已在上面的 controller.run 回调里直接触发，这里只补自动链。
    if (actionFeedback != null) {
        LaunchedEffect(actionFeedback) {
            lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    delay(UNLOCK_FALLBACK_POLL_MS)
                    UnlockCloudFallback.observe(
                        context = appContext,
                        actionAt = System.currentTimeMillis() - FALLBACK_LOOKBACK_MS,
                        feedback = actionFeedback,
                    ) { text, err ->
                        kotlinx.coroutines.withContext(Dispatchers.Main) {
                            ble?.log(text, error = err)
                        }
                    }
                }
            }
        }
    }

    // 未授权时显示「去授权」引导卡，点击跳账户页扫码
    val showAuthorize = statusError == VehicleStatusRefresher.ERR_NOT_AUTHORIZED
    val authorized = !showAuthorize

    // 确认态提前翻转（控制反馈提速 2026-12-05）：collect BleLiveController.lockExpectationFlow。
    // 期望命中（0x32 推送帧锁态与期望一致，控制器已消费清空）→ lockSentPending 立即翻 false，
    // 主操作卡从「已发出」翻「已确认」Success（文案复用 textActionConfirmedTemplate），不等云端。
    // 云端模式 Confirmed 回执已自带 Success，不走该流；NONE 清空语义以 confirmedAtMs>0 判定。
    val lockExpectationState by ble?.lockExpectationFlow?.collectAsState()
        ?: remember { mutableStateOf(BleLiveController.LockExpectationState.NONE) }
    LaunchedEffect(lockExpectationState.confirmedAtMs) {
        val atMs = lockExpectationState.confirmedAtMs
        if (atMs > 0L && lockSentPending) {
            lockSentPending = false
            localNotice = textActionConfirmedTemplate.format(
                if (lockExpectationState.locked) "锁车" else "解锁",
            )
            localNoticeTone = HomeNoticeTone.Success
        }
    }
    LaunchedEffect(lockSentPending) {
        if (lockSentPending) {
            // 兜底：10s 冲刺窗口结束仍未命中（0x32 未到/标定缺失）→ 回落「已发出」提示，
            // 由云端轮询/复核链路继续兜底，绝不乐观报成功。
            delay(HomePollPolicy.CONFIRM_SPRINT_WINDOW_MS)
            if (lockSentPending) {
                lockSentPending = false
                localNotice = textActionSentTemplate.format(pendingActionLabel)
                localNoticeTone = HomeNoticeTone.Warning
            }
        }
    }

    // BLE 实时 UI 态：驱动通道状态行与刷新交互。ble 为 null 时用空态。
    // 用 null 兜底的 StateFlow 订阅（lint ProduceStateDoesNotAssignValue：produceState
    // 内的 collect 回调赋值不被静态分析识别，改用 collectAsState）。
    val bleUi: BleLiveUi by ble?.ui?.collectAsState()
        ?: remember { mutableStateOf(BleLiveUi()) }

    // 自动化开关快照（只读展示）：唯一事实源在 BleLiveController.automation。
    val automation: BleAutomation by ble?.automation?.collectAsState()
        ?: remember { mutableStateOf(BleAutomation()) }

    // （通道状态已前置到 refreshNow 之前，见上方注释。）

    // 预先在组合期解析文案，避免在非 @Composable 回调里调 stringResource

    // 云端控车（T027）：Home 页「云端」模式下经 CloudControlChannel 执行动作，
    // 登录 → execute → Confirmed 更新本地缓存。失败映射为用户可读文案。
    // 操作日志写入 ble 控制器（账户页操作日志卡消费同一流）。
    fun runCloud(action: ActionId, label: String, onDone: ((CommandResult) -> Unit)? = null) {
        val channel = VehicleStatusRefresher.cloudChannel(appContext)
        if (channel == null) {
            localNotice = textNotAuthorized
            localNoticeTone = HomeNoticeTone.Warning
            ble?.log("发送：$label", error = true)
            ble?.log("失败：未授权（无云端会话）", error = true)
            return
        }
        ble?.log("发送：$label")
        // 云端动作已发出：进入确认冲刺窗口（500ms 轮询 ×10s，云端模式反馈提速）。
        lastActionAt = System.currentTimeMillis()
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val login = channel.login()
            if (login.isFailure) {
                val msg = login.exceptionOrNull()?.message ?: "会话失效"
                ble?.log("$label 失败：云端登录失败（$msg）", error = true)
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    localNotice = textCloudLoginFailedTemplate.format(msg)
                    localNoticeTone = HomeNoticeTone.Error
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
                        // 云端手动解锁成功同样立即退出 TEMP_AWAY（与 BLE run 的解锁语义一致）。
                        if (action == ActionId.UNLOCK) {
                            val wasTempAway = AutomationSettings.isTempAwayActive(appContext)
                            AutomationSettings.clearTempAway(appContext)
                            if (wasTempAway) ble?.log("解锁成功：临时下车已取消")
                        }
                        localNotice = textActionConfirmedTemplate.format(label)
                        localNoticeTone = HomeNoticeTone.Success
                        ble?.log("$label 已确认（云端）")
                    }
                    is CommandResult.Sent -> {
                        localNotice = textActionSentTemplate.format(label)
                        localNoticeTone = HomeNoticeTone.Warning
                        ble?.log("$label 已发出（云端）")
                    }
                    is CommandResult.Failed -> {
                        localNotice = textFailedTemplate.format(result.error.userMessage)
                        localNoticeTone = HomeNoticeTone.Error
                        ble?.log("$label 失败：${result.error.userMessage}", error = true)
                    }
                }
                onDone?.invoke(result)
                refreshNow()
            }
        }
    }

    val perform: (String) -> Unit = { id ->
        // 云端模式：全部分流到 CloudControlChannel；蓝牙模式维持原 BleLiveController 路径。
        if (selectedChannel == CHANNEL_CLOUD) {
            when (id) {
                ACTION_LOCK -> {
                    val unlock = snapshot.locked.value == true
                    val lockAction = if (unlock) LockReview.Action.UNLOCK else LockReview.Action.LOCK
                    val actionAt = System.currentTimeMillis()
                    runCloud(
                        if (unlock) ActionId.UNLOCK else ActionId.LOCK,
                        if (unlock) "解锁" else "锁车",
                    ) { result ->
                        when (result) {
                            is CommandResult.Confirmed, is CommandResult.Sent -> {
                                // 回执只代表指令送达，不代表车门已锁；等车况复核再改状态。
                                lockReviewing = true
                                // 确认态提前翻转（控制反馈提速）：Sent 时先进「已发出」等待态；
                                // 云端 Confirmed 回执（本分支 Confirmed）在 runCloud 内已直接
                                // 显示「XX 已确认」Success，lockSentPending 只服务 BLE 0x32 帧
                                // 提前翻转路径，云端模式不清它（Sent 分支由 10s 兜底回落）。
                                if (result is CommandResult.Sent) {
                                    lockSentPending = true
                                    pendingActionLabel = if (unlock) "解锁" else "锁车"
                                }
                                scope.launch {
                                    val reviewResult = CloudLockReviewer.review(
                                        context = appContext,
                                        action = lockAction,
                                        actionAt = actionAt,
                                        feedback = actionFeedback,
                                    )
                                    lockReviewing = false
                                    lockSentPending = false
                                    localNotice = reviewResult.label
                                    localNoticeTone = when {
                                        reviewResult.confirmed -> HomeNoticeTone.Success
                                        reviewResult.contradicted -> HomeNoticeTone.Error
                                        else -> HomeNoticeTone.Warning
                                    }
                                }
                            }
                            is CommandResult.Failed -> {
                                lockReviewing = false
                                lockSentPending = false
                                localNotice = textFailedTemplate.format(result.error.userMessage)
                                localNoticeTone = HomeNoticeTone.Error
                            }
                        }
                    }
                }
                ACTION_TRUNK -> requestConfirm("trunk")
                ACTION_AC -> {
                    val turnOff = snapshot.ac.value?.on == true
                    runCloud(if (turnOff) ActionId.AC_OFF else ActionId.AC_ON, if (turnOff) "关空调" else "开空调") { result ->
                        if (result is CommandResult.Confirmed) {
                            VehicleStateCache.setAc(!turnOff)
                            localNotice = if (turnOff) textAcOff else textAcOn
                            localNoticeTone = HomeNoticeTone.Success
                        }
                    }
                }
                ACTION_FLASH -> runCloud(ActionId.FLASH, "闪灯")
                ACTION_WINDOWS -> requestConfirm("windows")
                ACTION_FIND -> runCloud(ActionId.FIND, "寻车")
                ACTION_START -> requestConfirm("start")
                ACTION_FLAMEOUT -> requestConfirm("flameout")
                ACTION_VENT -> runCloud(ActionId.WINDOWS_VENT, "透气")
                else -> Unit
            }
        } else {
                    val controller = ble
                    if (controller == null) {
                        localNotice = textNotConnected
                        localNoticeTone = HomeNoticeTone.Warning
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
                                        is CommandResult.Confirmed, is CommandResult.Sent -> {
                                            // 回执不等于车门已锁：等动作后的新鲜车况复核再改状态。
                                            lockReviewing = true
                                            // 确认态提前翻转（控制反馈提速）：「已发出」态先显示，
                                            // 0x32 推送帧锁态与期望一致 → 立即翻「已确认」Success
                                            //（lockExpectationFlow 命中消费，不等云端）。
                                            lockSentPending = true
                                            pendingActionLabel = if (unlock) "解锁" else "锁车"
                                            scope.launch {
                                                val reviewResult = CloudLockReviewer.review(
                                                    context = appContext,
                                                    action = action,
                                                    actionAt = actionAt,
                                                    feedback = actionFeedback,
                                                )
                                                lockReviewing = false
                                                lockSentPending = false
                                                localNotice = reviewResult.label
                                                localNoticeTone = when {
                                                    reviewResult.confirmed -> HomeNoticeTone.Success
                                                    reviewResult.contradicted -> HomeNoticeTone.Error
                                                    else -> HomeNoticeTone.Warning
                                                }
                                            }
                                        }
                                        is CommandResult.Failed -> {
                                            lockReviewing = false
                                            lockSentPending = false
                                            localNotice = textFailedTemplate.format(result.error.userMessage)
                                            localNoticeTone = HomeNoticeTone.Error
                                            // 解锁云端兜底（P0-1）：BLE 解锁失败 → 云端 OPENDOOR。
                                            if (unlock) tryUnlockCloudFallback(actionAt)
                                        }
                                    }
                                }
                            }
                            ACTION_TRUNK -> requestConfirm("trunk")
                            ACTION_AC -> {
                                val turnOff = snapshot.ac.value?.on == true
                                controller.run(
                                    if (turnOff) ActionId.AC_OFF else ActionId.AC_ON,
                                    if (turnOff) "关空调" else "开空调",
                                ) { result ->
                                    when (result) {
                                        is CommandResult.Confirmed -> {
                                            VehicleStateCache.setAc(!turnOff)
                                            localNotice = if (turnOff) textAcOff else textAcOn
                                            localNoticeTone = HomeNoticeTone.Success
                                        }
                                        is CommandResult.Failed -> {
                                            localNotice = textFailedTemplate.format(result.error.userMessage)
                                            localNoticeTone = HomeNoticeTone.Error
                                        }
                                        else -> Unit
                                    }
                                }
                            }
                            ACTION_FLASH -> controller.run(ActionId.FLASH, "闪灯") { result ->
                                localNotice = if (result is CommandResult.Failed) {
                                    textFailedTemplate.format(result.error.userMessage)
                                } else {
                                    textFlashSent
                                }
                                // 闪灯无车况确认回读，「已下发」按 Warning；失败按 Error。
                                localNoticeTone = if (result is CommandResult.Failed) {
                                    HomeNoticeTone.Error
                                } else {
                                    HomeNoticeTone.Warning
                                }
                            }
                            ACTION_WINDOWS -> requestConfirm("windows")
                            ACTION_FIND -> controller.run(ActionId.FIND, "寻车") { result ->
                                localNotice = if (result is CommandResult.Failed) {
                                    textFailedTemplate.format(result.error.userMessage)
                                } else {
                                    textFindSent
                                }
                                localNoticeTone = if (result is CommandResult.Failed) {
                                    HomeNoticeTone.Error
                                } else {
                                    HomeNoticeTone.Warning
                                }
                            }
                            ACTION_START -> requestConfirm("start")
                            ACTION_FLAMEOUT -> requestConfirm("flameout")
                            ACTION_VENT -> {
                                // 透气（qinl VehicleScreen.kt:528-532 语义）：BleMode.REAL 才是「BLE 直连态」。
                                // BLE 通道不支持降窗（WINDOWS_VENT 无 BleAction 映射），真实下发会被
                                // coordinator 以 Unsupported 拒绝，此时按 qinl 口径提示切云端；
                                // DEMO（车控未启用）不走下发，只引导授权。
                                val realBle = controller.mode.value == com.dphonor.roadbook.feature.ble.BleMode.REAL
                                if (realBle) {
                                    controller.run(ActionId.WINDOWS_VENT, "透气") { result ->
                                        localNotice = when {
                                            result is CommandResult.Failed && result.error == AppError.Unsupported ->
                                                textVentCloudHint
                                            result is CommandResult.Failed ->
                                                textFailedTemplate.format(result.error.userMessage)
                                            else -> textVentDispatched
                                        }
                                        localNoticeTone = when {
                                            result is CommandResult.Failed && result.error == AppError.Unsupported ->
                                                HomeNoticeTone.Info
                                            result is CommandResult.Failed -> HomeNoticeTone.Error
                                            else -> HomeNoticeTone.Warning
                                        }
                                    }
                                } else {
                                    localNotice = textVentNotEnabledHint
                                    localNoticeTone = HomeNoticeTone.Info
                                }
                            }
                        }
                    }
        }
        refreshNow()
    }

    // 时间只用于安全卡结论与自动化暂停判断；随组合刷新即可。
    // 控制反馈提速：本行读取缓存变更版本号，updates 递增时强制本组合重组，
    // nowMs 同步前推，新鲜度/年龄类渲染不卡在旧轮询时刻。
    @Suppress("UNUSED_EXPRESSION")
    vehicleVersion
    val nowMs = System.currentTimeMillis()

    // U5（P1-12）：车况首帧未到（缓存为空且从未刷新）时整页骨架占位，
    // 避免用户看到满屏 "--" 空值卡阵。首帧到达后 Crossfade 平滑切真实内容。
    val statusReady = snapshot.name.value?.isNotBlank() == true || snapshot.observedAt > 0L
    if (!statusReady) {
        HomeSkeleton(modifier = Modifier.fillMaxSize())
        return
    }

    val primaryActionStatus = when {
        bleUi.busyAction != null -> stringResource(R.string.home_action_status_busy)
        lockReviewing -> stringResource(R.string.home_action_status_reviewing)
        localNotice != null -> localNotice.orEmpty()
        else -> stringResource(R.string.home_action_status_synced)
    }
    val vehicleName = snapshot.name.value?.takeIf { it.isNotBlank() }
        ?: if (showAuthorize) {
            stringResource(R.string.home_unauthorized_title)
        } else {
            stringResource(R.string.home_unknown_vehicle)
        }
    val syncText = syncTimeText(
        snapshot.fetchAt.takeIf { it > 0L } ?: lastVehicleRefreshAt
    )
    val showUnbound = snapshot.name.value.isNullOrBlank()
    val headerSubtitle = if (showAuthorize) {
        stringResource(R.string.home_header_unauthorized)
    } else {
        syncText
    }
    val headerSubtitleColor = if (showAuthorize) {
        RoadbookTheme.colors.warning
    } else {
        RoadbookTheme.colors.textMuted
    }

    // 下拉刷新：手动触发一次车况拉取（与 5s 轮询、动作后即时刷新共用同一把锁）。
    var pullRefreshing by remember { mutableStateOf(false) }
    LaunchedEffect(fetching) {
        pullRefreshing = fetching
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        RoadbookTheme.colors.surfaceAlt.copy(alpha = 0.55f),
                        RoadbookTheme.colors.bg,
                    )
                )
            ),
        contentAlignment = Alignment.TopCenter
    ) {
        PullToRefreshBox(
            isRefreshing = pullRefreshing,
            onRefresh = {
                scope.launch { onRefresh() }
            },
            modifier = Modifier
                .fillMaxHeight()
                .widthIn(max = RoadbookTheme.Size.contentMaxWidth)
                .fillMaxWidth(),
        ) {
        CompositionLocalProvider(LocalOverscrollConfiguration provides null) {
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
            verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.md)
        ) {
            item(key = "notice") {
                HomeRibbon(
                    text = localNotice.orEmpty(),
                    tone = localNoticeTone,
                    visible = localNotice != null
                )
            }
            if (!showUnbound) {
                item(key = "header") {
                    CockpitIdentityHeader(
                        name = vehicleName,
                        subtitle = headerSubtitle,
                        subtitleColor = headerSubtitleColor,
                    )
                }
            }
            if (statusError != null) {
                item(key = "error") {
                    ErrorBanner(
                        message = stringResource(R.string.home_refresh_failed),
                        onRetry = onRefresh,
                    )
                }
            }
            item(key = "controls") {
                CockpitControlDeck(
                    snapshot = snapshot,
                    selectedChannel = selectedChannel,
                    onSelectChannel = { selectedChannel = it },
                    bleUi = bleUi,
                    authorized = authorized,
                    actionStatus = primaryActionStatus,
                    onLock = { perform(ACTION_LOCK) },
                    onAction = perform,
                )
            }
            item(key = "status") {
                CockpitStatusCard(
                    snapshot = snapshot,
                    nowMs = nowMs,
                    automation = automation,
                    onRiskAction = perform,
                )
            }
            item(key = "drive") {
                CockpitDriveEnergyCard(snapshot = snapshot)
            }
            item(key = "climate") {
                CockpitClimateStrip(
                    snapshot = snapshot,
                    onToggleAc = { perform(ACTION_AC) },
                )
            }
            item(key = "details") {
                CockpitDetailsCard(snapshot = snapshot)
            }
        }
        }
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
                        runConfirmed(kind)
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
 * U5（P1-12）首屏骨架：车况缓存首帧未到时的占位。
 *
 * 三块结构对齐真实首屏（控制塔卡 + 车况卡 + 行驶能量卡）；
 * Skeleton 用「外层 Box 撑宽 + 内部 fillMaxSize」模式（同 TripsScreen 修复后的写法），
 * 避免 width<=0 时 Dp.Unspecified 导致的固有高度塌陷。
 */
@Composable
private fun HomeSkeleton(modifier: Modifier = Modifier) {
    val colors = RoadbookTheme.colors
    Column(
        modifier = modifier
            .widthIn(max = RoadbookTheme.Size.contentMaxWidth)
            .fillMaxWidth()
            .padding(horizontal = RoadbookTheme.Spacing.lg)
            .padding(top = RoadbookTheme.Spacing.sm),
        verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.md)
    ) {
        // Hero（控制塔卡）：标题行 + 主操作行 + 2×3 快捷网格
        SkeletonCard(height = 190.dp) {
            Skeleton(width = 92.dp, height = 14.dp)
            Spacer(modifier = Modifier.height(10.dp))
            SkeletonBox(height = 52.dp)
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                repeat(3) {
                    SkeletonBox(modifier = Modifier.weight(1f), height = 48.dp)
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                repeat(3) {
                    SkeletonBox(modifier = Modifier.weight(1f), height = 48.dp)
                }
            }
        }
        // 车况卡：标题 + 四态一行 + 脚注
        SkeletonCard(height = 108.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Skeleton(width = 72.dp, height = 14.dp)
                Spacer(modifier = Modifier.weight(1f))
                Skeleton(width = 48.dp, height = 18.dp)
            }
            Spacer(modifier = Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                repeat(4) {
                    SkeletonBox(modifier = Modifier.weight(1f), height = 32.dp)
                }
            }
        }
        // 行驶能量卡：标题 + 速度/挡位 + 电量/续航 + 电量条
        SkeletonCard(height = 150.dp) {
            Skeleton(width = 108.dp, height = 12.dp)
            Spacer(modifier = Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SkeletonBox(modifier = Modifier.weight(1f), height = 40.dp)
                SkeletonBox(modifier = Modifier.weight(1f), height = 40.dp)
            }
            Spacer(modifier = Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SkeletonBox(modifier = Modifier.weight(1f), height = 36.dp)
                SkeletonBox(modifier = Modifier.weight(1f), height = 36.dp)
            }
            Spacer(modifier = Modifier.height(10.dp))
            SkeletonBox(height = 5.dp)
        }
        Spacer(modifier = Modifier.height(8.dp))
        // 底部留白占位，预载「空调条/详情卡」即将出现的位置感
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(colors.line.copy(alpha = 0.0f))
        )
    }
}

/** 骨架卡容器：surface 圆角底 + 内容列。 */
@Composable
private fun SkeletonCard(
    height: Dp,
    content: @Composable () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .height(height),
        shape = RoundedCornerShape(RoadbookTheme.Radius.card),
        color = RoadbookTheme.colors.surface,
        border = BorderStroke(1.dp, RoadbookTheme.colors.line),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(RoadbookTheme.CardSpacing.compact),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            content()
        }
    }
}

/** U5 骨架块：外层 Box 撑宽定高，Skeleton 内部 fillMaxSize（复用 designsystem 组件）。 */
@Composable
private fun SkeletonBox(
    modifier: Modifier = Modifier,
    height: Dp,
) {
    Box(modifier = modifier.fillMaxWidth().height(height)) {
        Skeleton(
            modifier = Modifier.fillMaxSize(),
            width = 0.dp,
            height = 0.dp,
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
                shape = RoundedCornerShape(RoadbookTheme.Radius.card),
                ambientColor = Color(0x0F15181D),
                spotColor = Color(0x1A15181D)
            ),
        shape = RoundedCornerShape(RoadbookTheme.Radius.card),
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
 * 首屏身份区：车名 + 当前通道/连接状态 + 同步时间 + 刷新按钮，下方是通道切换。
 *
 * 连接口径只在这里出现一次：同一行给出「通道 · 连接状态」，右侧给出「同步于 HH:mm」。
 * 刷新中禁用按钮并显示「刷新中」，避免重复触发。
 */
@Composable
private fun VehicleStatusHeader(
    name: String,
    selectedChannel: String,
    authorized: Boolean,
    bleUi: BleLiveUi,
    syncText: String,
    fetching: Boolean,
    onSelectChannel: (String) -> Unit,
    onRefresh: () -> Unit,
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
    val statusColor = when {
        !authorized -> colors.warning
        selectedChannel == CHANNEL_CLOUD -> if (cloudReady) colors.success else colors.textMuted
        bleReady -> colors.success
        bleUi.isWorking -> colors.info
        else -> colors.textMuted
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.md)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = name,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.xs))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .background(statusColor, CircleShape)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "$selectedChannel · $connText",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Spacer(modifier = Modifier.width(RoadbookTheme.Spacing.sm))
                    Text(
                        text = syncText,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted
                    )
                }
            }
            TextButton(
                onClick = onRefresh,
                enabled = !fetching,
            ) {
                Icon(
                    painter = painterResource(RoadbookIcon.Refresh),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(RoadbookTheme.Spacing.xs))
                Text(
                    text = stringResource(
                        if (fetching) R.string.home_refreshing else R.string.home_refresh
                    )
                )
            }
        }
        SegmentedControl(
            options = listOf(
                stringResource(R.string.home_channel_ble),
                stringResource(R.string.home_channel_cloud)
            ),
            selected = selectedChannel,
            onSelect = onSelectChannel,
            enabled = authorized
        )
    }
}

/**
 * 安全结论卡：总结论 + 2×2 四态（门锁/电源/车窗/尾门）+ 风险行。
 *
 * 具体规则在 [safetyOverview]（纯 Kotlin）里推导；这里只负责展示。
 * 颜色只落在文字/小圆点上，不整卡铺红绿。
 */
@Composable
private fun SafetyHeroCard(
    snapshot: VehicleSnapshot,
    nowMs: Long,
    automation: BleAutomation,
    onRiskAction: (String) -> Unit,
) {
    val colors = RoadbookTheme.colors
    val overview = safetyOverview(snapshot, nowMs)
    val titleColor = when (overview.level) {
        SafetyLevel.UNKNOWN -> colors.textMuted
        SafetyLevel.ATTENTION -> colors.warning
        SafetyLevel.SAFE -> colors.text
    }
    // 安全卡脚注：最新一项安全读数的时间 + 来源，和头部「同步于」保持同一套口径。
    val safetyFields: List<Field<*>> = buildList {
        add(snapshot.locked)
        add(snapshot.power)
        Window.entries.filter { it != Window.SUNROOF }.forEach { win ->
            snapshot.windowsOpen[win]?.let { add(it) }
        }
        add(snapshot.trunkOpen)
    }
    // 安全卡脚注：四项安全读数里「最旧」的一项，代表整卡可信度的下限。
    val oldest = safetyFields.filter { it.at > 0L }.minByOrNull { it.at }
    val sourceLabel = when (oldest?.source) {
        Source.BLE -> stringResource(R.string.home_channel_ble)
        Source.CLOUD -> stringResource(R.string.home_channel_cloud)
        Source.LOCAL -> stringResource(R.string.home_source_local)
        null -> null
    }
    val syncLine = if (oldest != null) {
        val time = stringResource(R.string.home_sync_at, formatClock(oldest.at))
        if (sourceLabel != null) "$time · $sourceLabel" else time
    } else {
        stringResource(R.string.home_sync_never)
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(RoadbookTheme.Radius.card),
        color = colors.surface,
        contentColor = colors.text
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(RoadbookTheme.CardSpacing.padding)
        ) {
            Text(
                text = overview.title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = titleColor
            )
            overview.subtitle?.let { subtitle ->
                Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.xs))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted
                )
            }
            Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.lg))
            Column(verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)) {
                overview.items.chunked(2).forEach { rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)
                    ) {
                        rowItems.forEach { item ->
                            SafetyCell(item = item, modifier = Modifier.weight(1f))
                        }
                        if (rowItems.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
            overview.riskText?.let { riskText ->
                val riskAction = overview.riskAction
                val riskLabel = when (riskAction) {
                    SAFETY_ACTION_WINDOWS -> stringResource(R.string.home_risk_action_windows)
                    SAFETY_ACTION_TRUNK -> stringResource(R.string.home_risk_action_trunk)
                    else -> null
                }
                Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.md))
                Surface(
                    onClick = { riskAction?.let(onRiskAction) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(RoadbookTheme.Radius.control),
                    color = colors.dangerSoft,
                    contentColor = colors.danger
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                horizontal = RoadbookTheme.Spacing.md,
                                vertical = RoadbookTheme.Spacing.md
                            ),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = riskText,
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.danger,
                            modifier = Modifier.weight(1f)
                        )
                        if (riskLabel != null) {
                            Text(
                                text = riskLabel,
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.danger
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.md))
            Text(
                text = syncLine,
                style = TextStyle(fontSize = 11.sp),
                color = colors.textMuted
            )
            val autoOn = stringResource(R.string.home_automation_on)
            val autoOff = stringResource(R.string.home_automation_off)
            val autoText = when {
                // 临时下车（TEMP_AWAY）：显示剩余分钟，并明确只拦自动锁车。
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
            Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.xs))
            Text(
                text = autoText,
                style = TextStyle(fontSize = 11.sp),
                color = colors.textSecondary
            )
        }
    }
}

@Composable
private fun SafetyCell(item: SafetyItem, modifier: Modifier = Modifier) {
    val colors = RoadbookTheme.colors
    val valueColor = when (item.tone) {
        SafetyTone.OK -> colors.text
        SafetyTone.ATTENTION -> colors.warning
        SafetyTone.UNKNOWN -> colors.textMuted
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(RoadbookTheme.Radius.control),
        color = colors.surfaceSunken
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = RoadbookTheme.Spacing.md,
                    vertical = RoadbookTheme.Spacing.md
                )
        ) {
            Text(
                text = item.label,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted
            )
            Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.xs))
            Text(
                text = item.value,
                style = MaterialTheme.typography.titleMedium,
                color = valueColor
            )
        }
    }
}

/**
 * 行驶数据卡：左车速（44sp）+ km/h + 驻车/行驶；右挡位（36sp）+ P/R/N/D 轨；
 * 底部一行三格：座舱温度、车外温度、充电状态。未知统一「--」+「未上报」。
 */
@Composable
private fun DriveCluster(snapshot: VehicleSnapshot) {
    val colors = RoadbookTheme.colors
    val unreported = stringResource(R.string.home_unreported)
    val speed = snapshot.speedKph.value
    val gear = snapshot.gear.value?.takeIf { it != com.dphonor.roadbook.core.model.Gear.UNKNOWN }
    val inside = snapshot.insideTempC.value ?: snapshot.ac.value?.insideC
    val outside = snapshot.outsideTempC.value ?: snapshot.ac.value?.outsideC
    val charging = snapshot.charging.value
    val chargePower = snapshot.chargePowerKw.value
    val chargeRemain = snapshot.chargeRemainMin.value

    val driveState = when {
        speed == null -> unreported
        speed > 0 -> stringResource(R.string.home_drive_driving)
        else -> stringResource(R.string.home_drive_parked)
    }
    val chargeText = when (charging) {
        true -> stringResource(R.string.home_status_charging)
        false -> stringResource(R.string.home_status_not_charging)
        null -> null
    }
    val chargeHint = when {
        charging == true -> listOfNotNull(
            chargePower?.let { "${formatTemperature(it)} kW" },
            chargeRemain?.let { "$it min" },
        ).joinToString(" · ").ifBlank { null }
        charging == null -> unreported
        else -> null
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(RoadbookTheme.Radius.card),
        color = colors.surface,
        contentColor = colors.text
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(RoadbookTheme.CardSpacing.padding)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    NumberText(
                        value = speed?.toString().orEmpty(),
                        unit = stringResource(R.string.home_unit_kmh),
                        known = speed != null,
                        numberSize = 44.sp,
                        unitSize = 13.sp
                    )
                    Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.xs))
                    Text(
                        text = driveState,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted
                    )
                }
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)
                ) {
                    NumberText(
                        value = gear?.name.orEmpty(),
                        known = gear != null,
                        numberSize = 36.sp,
                        unitSize = 12.sp
                    )
                    if (gear == null) {
                        Text(
                            text = unreported,
                            style = TextStyle(fontSize = 10.sp),
                            color = colors.textMuted
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("P", "R", "N", "D").forEach { letter ->
                            GearBadge(letter = letter, selected = gear?.name == letter)
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.md))
            HorizontalDivider(color = colors.line)
            Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.md))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)
            ) {
                DriveCell(
                    label = stringResource(R.string.home_drive_cabin),
                    value = inside?.let { formatTemperature(it) },
                    unit = stringResource(R.string.home_unit_celsius),
                    hint = if (inside == null) unreported else null,
                    modifier = Modifier.weight(1f)
                )
                DriveCell(
                    label = stringResource(R.string.home_drive_outside),
                    value = outside?.let { formatTemperature(it) },
                    unit = stringResource(R.string.home_unit_celsius),
                    hint = if (outside == null) unreported else null,
                    modifier = Modifier.weight(1f)
                )
                DriveCell(
                    label = stringResource(R.string.home_charge_status_label),
                    value = chargeText,
                    hint = chargeHint,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun GearBadge(letter: String, selected: Boolean) {
    val colors = RoadbookTheme.colors
    Box(
        modifier = Modifier
            .size(24.dp)
            .background(
                color = if (selected) colors.accent else colors.surfaceSunken,
                shape = CircleShape
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = letter,
            style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
            color = if (selected) colors.onAccent else colors.textMuted
        )
    }
}

@Composable
private fun DriveCell(
    label: String,
    value: String?,
    modifier: Modifier = Modifier,
    unit: String? = null,
    hint: String? = null,
) {
    val colors = RoadbookTheme.colors
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(RoadbookTheme.Radius.control),
        color = colors.surfaceSunken
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = RoadbookTheme.Spacing.md,
                    vertical = RoadbookTheme.Spacing.sm
                )
        ) {
            Text(
                text = label,
                style = TextStyle(fontSize = 11.sp),
                color = colors.textMuted
            )
            Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.xs))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = value ?: "--",
                    style = MaterialTheme.typography.titleMedium,
                    color = if (value != null) colors.text else colors.textMuted,
                    maxLines = 1
                )
                if (value != null && unit != null) {
                    Text(
                        text = unit,
                        style = TextStyle(fontSize = 11.sp),
                        color = colors.textMuted,
                        modifier = Modifier.padding(start = 2.dp)
                    )
                }
            }
            if (hint != null) {
                Text(
                    text = hint,
                    style = TextStyle(fontSize = 10.sp),
                    color = colors.textMuted,
                    maxLines = 1
                )
            }
        }
    }
}

/**
 * 能量条：横向电量条 +「78% · 420 km」；油量/燃油续航仅在油量有上报时出现第二条。
 * 未知用灰轨 +「--」，不画任何弧线。
 */
@Composable
private fun EnergyStrip(snapshot: VehicleSnapshot) {
    val colors = RoadbookTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.md)) {
        SectionHeader(title = stringResource(R.string.home_energy_title))
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(RoadbookTheme.Radius.card),
            color = colors.surface,
            contentColor = colors.text
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(RoadbookTheme.CardSpacing.padding),
                verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.lg)
            ) {
                EnergyRow(
                    label = stringResource(R.string.home_battery),
                    percent = snapshot.batteryPercent.value,
                    rangeKm = snapshot.evRangeKm.value
                )
                if (snapshot.fuelPercent.value != null) {
                    HorizontalDivider(color = colors.line)
                    EnergyRow(
                        label = stringResource(R.string.home_fuel),
                        percent = snapshot.fuelPercent.value,
                        rangeKm = snapshot.fuelRangeKm.value
                    )
                }
            }
        }
    }
}

@Composable
private fun EnergyRow(
    label: String,
    percent: Int?,
    rangeKm: Int?,
) {
    val colors = RoadbookTheme.colors
    val clamped = percent?.coerceIn(0, 100)
    val summary = "${clamped?.let { "$it%" } ?: "--"} · ${rangeKm?.let { "$it km" } ?: "--"}"

    Column(verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = summary,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = if (clamped != null) colors.text else colors.textMuted
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(RoadbookTheme.Radius.pill))
                .background(colors.surfaceSunken)
        ) {
            if (clamped != null && clamped > 0) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(clamped / 100f)
                        .fillMaxHeight()
                        .background(
                            color = colors.accent,
                            shape = RoundedCornerShape(RoadbookTheme.Radius.pill)
                        )
                )
            }
        }
    }
}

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
        onClick = onClick
    )
}

/**
 * 车辆控制网格：SectionHeader「车辆控制」→ RoundControl 网格（3列，6 项）。
 *
 * 去掉了锁车项（锁车主卡已承担）；启动/熄火按电源态合并成一个按钮。
 */
@Composable
private fun ControlGrid(
    power: PowerState?,
    trunkOpen: Boolean?,
    onAction: (String) -> Unit
) {
    val engineOn = power == PowerState.ACC || power == PowerState.ON || power == PowerState.READY
    val engineKnown = power != null && power != PowerState.UNKNOWN
    val engineLabel = when {
        !engineKnown -> stringResource(R.string.home_action_start_stop)
        engineOn -> stringResource(R.string.home_action_flameout)
        else -> stringResource(R.string.home_action_start)
    }

    Column(verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.lg)) {
        SectionHeader(
            title = stringResource(R.string.home_control_section)
        )
        val controls = listOf(
            ControlItem(
                id = ACTION_WINDOWS,
                label = stringResource(R.string.home_action_windows),
                iconRes = RoadbookIcon.Windows,
            ),
            ControlItem(
                id = ACTION_VENT,
                label = stringResource(R.string.home_action_vent),
                iconRes = RoadbookIcon.Vent,
            ),
            ControlItem(
                id = ACTION_TRUNK,
                label = if (trunkOpen == true) {
                    stringResource(R.string.home_action_trunk_close)
                } else {
                    stringResource(R.string.home_action_trunk)
                },
                iconRes = RoadbookIcon.Trunk,
            ),
            ControlItem(
                id = ACTION_FLASH,
                label = stringResource(R.string.home_action_flash),
                iconRes = RoadbookIcon.Bolt,
            ),
            ControlItem(
                id = ACTION_FIND,
                label = stringResource(R.string.home_action_find),
                iconRes = RoadbookIcon.Pin,
            ),
            ControlItem(
                id = if (engineOn) ACTION_FLAMEOUT else ACTION_START,
                label = engineLabel,
                iconRes = RoadbookIcon.Power,
                enabled = engineKnown,
                danger = engineOn,
            ),
        )
        // 3 列布局：两行各 3 个，网格对齐不留空位
        controls.chunked(3).forEach { rowItems ->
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
                        danger = control.danger,
                        modifier = Modifier.weight(1f)
                    )
                }
                repeat(3 - rowItems.size) {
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
    val danger: Boolean = false,
)

@Composable
private fun ClimateCard(snapshot: VehicleSnapshot, onToggleAc: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val acState = snapshot.ac.value
    val target = acState?.targetC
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
                shape = RoundedCornerShape(RoadbookTheme.Radius.card),
                ambientColor = Color(0x0F15181D),
                spotColor = Color(0x1A15181D)
            ),
        shape = RoundedCornerShape(RoadbookTheme.Radius.card),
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
                    )
            ) {
                ClimateMetric(
                    label = stringResource(R.string.home_climate_target),
                    value = target,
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

    // 逐项车门/车窗状态
    val doorLabels = mapOf(
        Door.FL to stringResource(R.string.home_door_fl),
        Door.FR to stringResource(R.string.home_door_fr),
        Door.RL to stringResource(R.string.home_door_rl),
        Door.RR to stringResource(R.string.home_door_rr),
        Door.HOOD to stringResource(R.string.home_door_hood),
    )
    val windowLabels = mapOf(
        Window.FL to stringResource(R.string.home_window_fl),
        Window.FR to stringResource(R.string.home_window_fr),
        Window.RL to stringResource(R.string.home_window_rl),
        Window.RR to stringResource(R.string.home_window_rr),
    )
    val doorMetrics = Door.entries.mapNotNull { door ->
        val field = snapshot.doorsOpen[door] ?: return@mapNotNull null
        ConditionMetric(
            label = doorLabels[door] ?: door.name,
            value = when (field.value) {
                true -> stringResource(R.string.home_state_open)
                false -> stringResource(R.string.home_state_closed)
                null -> missing
            },
            unit = "",
            warn = field.value == true,
        )
    }
    val windowMetrics = listOf(Window.FL, Window.FR, Window.RL, Window.RR).mapNotNull { win ->
        val field = snapshot.windowsOpen[win] ?: return@mapNotNull null
        ConditionMetric(
            label = windowLabels[win] ?: win.name,
            value = when (field.value) {
                true -> stringResource(R.string.home_state_open)
                false -> stringResource(R.string.home_state_closed)
                null -> missing
            },
            unit = "",
            warn = field.value == true,
        )
    }

    val skylightText = when (snapshot.skylightOpen.value) {
        true -> stringResource(R.string.home_state_open)
        false -> stringResource(R.string.home_state_closed)
        null -> missing
    }
    val trunkText = when (snapshot.trunkOpen.value) {
        true -> stringResource(R.string.home_state_open)
        false -> stringResource(R.string.home_state_closed)
        null -> missing
    }

    val metrics = buildList {
        addAll(doorMetrics)
        addAll(windowMetrics)
        add(
            ConditionMetric(
                label = stringResource(R.string.home_trunk_label),
                value = trunkText,
                unit = "",
                warn = snapshot.trunkOpen.value == true,
            )
        )
        add(
            ConditionMetric(
                label = stringResource(R.string.home_window_sunroof),
                value = skylightText,
                unit = "",
                warn = snapshot.skylightOpen.value == true,
            )
        )
        add(
            ConditionMetric(
                label = stringResource(R.string.home_total_mileage),
                value = snapshot.totalMileageKm.value?.toString() ?: missing,
                unit = stringResource(R.string.home_unit_kilometers)
            )
        )
        listOf(0, 1, 2, 3).forEachIndexed { index, position ->
            add(
                ConditionMetric(
                    label = stringResource(
                        when (index) {
                            0 -> R.string.home_tire_front_left
                            1 -> R.string.home_tire_front_right
                            2 -> R.string.home_tire_rear_left
                            else -> R.string.home_tire_rear_right
                        }
                    ),
                    value = snapshot.tireKpa.getOrNull(position)?.value?.toString() ?: missing,
                    unit = tireUnit
                )
            )
        }
    }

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
                            warn = metric.warn,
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
    val unit: String,
    val warn: Boolean = false,
)

@Composable
private fun syncTimeText(lastVehicleRefreshAt: Long): String {
    if (lastVehicleRefreshAt <= 0L) {
        return stringResource(R.string.home_sync_never)
    }
    val clock = remember(lastVehicleRefreshAt) { formatClock(lastVehicleRefreshAt) }
    return stringResource(R.string.home_sync_at, clock)
}

/** 时间戳 → HH:mm（本地时区）。 */
private fun formatClock(at: Long): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(at))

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
