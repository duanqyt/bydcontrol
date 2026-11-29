package com.dphonor.roadbook.feature.trips

import androidx.compose.runtime.staticCompositionLocalOf
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.data.runtime.TripRecorder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 行程页数据源契约。
 *
 * 行程页本身不关心数据从哪来：它只订阅这两条流。真实实现由接线冲刺提供，
 * 把车况刷新驱动的 [TripRecorder] 与 [VehicleSnapshot] 暴露成 [StateFlow]。
 *
 * @property snapshot 整车快照，用于总里程等整车级指标；未接入时为 null。
 * @property records 已完成行程（新的在前），来自 [TripRecorder.trips]。
 */
interface TripDataProvider {

    /** 整车快照流；没有车况接入时保持 null。 */
    val snapshot: StateFlow<VehicleSnapshot?>

    /** 行程记录流；无记录时为空列表，而不是 null。 */
    val records: StateFlow<List<TripRecord>>
}

/** [TripRecorder.Trip] 在行程页内的别名，让 UI 层直接以「行程记录」语义引用。 */
typealias TripRecord = TripRecorder.Trip

/**
 * 行程页数据源注入点。
 *
 * 接线方式（接线冲刺执行，本模块不主动连数据）：
 * 1. 在应用启动处（AppShell / Application）构造 [TripRecorder]，
 *    传入 [com.dphonor.roadbook.core.runtime.KeyValueStore] 实现与时钟；
 * 2. 把车况刷新回调接到 [TripRecorder.onStatus]：每次收到 [VehicleSnapshot] 就调用一次，
 *    由它内部完成「上电开行程 / 熄火收行程」；
 * 3. 用 [MutableStateFlow] 包装 [TripRecorder.trips] 与当前 [VehicleSnapshot]，实现 [TripDataProvider]；
 * 4. 在应用启动处执行 `TripsRuntime.provider = YourTripDataProvider(...)`；
 * 5. 数据流驱动 [TripsScreen] 自动重绘，无需额外刷新逻辑。
 *
 * 未注入 provider（[provider] 为 null）时 [TripsScreen] 展示诚实空态，不生成任何虚构数据。
 */
object TripsRuntime {

    /**
     * 当前数据源。启动时注入一次即可；置为 null 可让行程页回到空态。
     * 该字段是可变全局状态，仅在应用启动/下线这类一次性时机写入，不在重组中读写。
     */
    var provider: TripDataProvider? = null
}

/**
 * 行程页读取的数据源。默认回落到 [TripsRuntime.provider]，
 * @Preview 可通过 [CompositionLocalProvider] 覆盖，避免改动全局状态。
 */
val LocalTripsProvider = staticCompositionLocalOf<TripDataProvider?> { TripsRuntime.provider }

/**
 * 内存假数据源，仅用于 @Preview 预览布局，不进入生产路径。
 *
 * 预览里可以构造若干条不同日期的行程与一份总里程，方便查看「有数据」形态；
 * 生产代码不得实例化本类。
 *
 * @param snapshot 预览用的整车快照；不传则不展示总里程。
 * @param records 预览用的行程列表。
 */
class FakeTripDataProvider(
    snapshot: VehicleSnapshot? = null,
    records: List<TripRecord> = emptyList(),
) : TripDataProvider {

    private val snapshotFlow = MutableStateFlow(snapshot)
    private val recordsFlow = MutableStateFlow(records)

    override val snapshot: StateFlow<VehicleSnapshot?> = snapshotFlow.asStateFlow()

    override val records: StateFlow<List<TripRecord>> = recordsFlow.asStateFlow()
}
