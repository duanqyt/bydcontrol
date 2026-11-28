package com.dphonor.roadbook.protocol.fake

import com.dphonor.roadbook.core.domain.ActionId
import com.dphonor.roadbook.core.domain.ChannelPolicy
import com.dphonor.roadbook.core.domain.CommandRequest
import com.dphonor.roadbook.core.domain.TriggerSource
import com.dphonor.roadbook.core.model.Field
import com.dphonor.roadbook.core.model.Source
import com.dphonor.roadbook.core.model.VehicleField
import com.dphonor.roadbook.core.model.VehiclePatch

/** 确定性输入，供 fake 与后续 CommandRouter / Repository 单测复用。 */
object FakeFixtures {

    /** 固定时间戳 2023-11-14T22:13:20Z，避免测试依赖当前时间。 */
    const val SAMPLE_AT: Long = 1_700_000_000_000L

    fun command(
        id: String = "fake-command-1",
        action: ActionId = ActionId.LOCK,
        policy: ChannelPolicy = ChannelPolicy.BLE_FIRST,
        trigger: TriggerSource = TriggerSource.TEST,
        createdAt: Long = SAMPLE_AT,
    ): CommandRequest = CommandRequest(
        id = id,
        action = action,
        policy = policy,
        trigger = trigger,
        createdAt = createdAt,
    )

    /** 仅使用契约里的字段；这是 fake 的示例数据，不代表真车协议。 */
    fun snapshotPatch(at: Long = SAMPLE_AT): VehiclePatch = VehiclePatch(
        mapOf<VehicleField, Field<*>>(
            VehicleField.LOCKED to Field<Boolean>(true, Source.CLOUD, at),
            VehicleField.BATTERY to Field<Int>(72, Source.CLOUD, at),
        ),
    )
}
