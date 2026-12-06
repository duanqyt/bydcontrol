package com.dphonor.roadbook.feature.home.refresher

import com.dphonor.roadbook.core.state.VehicleStateCache

/** 测试辅助：重置 VehicleStateCache（object 单例跨测试隔离）。 */
internal object VehicleStateCacheReset {
    fun reset() = VehicleStateCache.resetForTest()
}
