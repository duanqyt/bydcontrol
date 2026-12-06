package com.dphonor.roadbook.feature.home.refresher

import com.dphonor.roadbook.core.model.Field
import com.dphonor.roadbook.core.model.VehicleField
import com.dphonor.roadbook.core.model.VehiclePatch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * E5 code=29 静默口径单测（2026-12-06）：
 *  - 29 空结果 → 返回 true、statusError 清空、lastVehicleRefreshAt 不刷新；
 *  - 9001 会话被顶 → 仍提示重扫码（错误路径不变）；
 *  - 网络错误 → 仍报通用失败（错误路径不变）；
 *  - 有字段 patch → 原成功语义（刷新时间戳）不变。
 */
class VehicleStatusRefresherNoDataTest {

    @After
    fun cleanup() {
        VehicleStateCacheReset.reset()
    }

    private fun patchOf(vararg fields: Pair<VehicleField, Any>): VehiclePatch =
        VehiclePatch(
            fields.associate { (k, v) -> k to Field(v, com.dphonor.roadbook.core.model.Source.CLOUD, 42L) },
            sampleAt = 42L,
        )

    @Test
    fun emptyPatch_succeedsSilently_withoutTouchingRefreshAt() = runBlocking {
        // 预置一条旧错误横幅 + 旧刷新时刻，验证空结果清横幅但不推时间。
        VehicleStatusRefresher.markStatusError(VehicleStatusRefresher.ERR_GENERIC)
        VehicleStatusRefresher.setLastVehicleRefreshAtForTest(111_000L)

        val ok = VehicleStatusRefresher.refreshWith(
            fetch = { Result.success(VehiclePatch(emptyMap(), sampleAt = 0L)) },
            silent = false,
        )

        assertTrue("code=29 空结果必须按成功处理", ok)
        val after = VehicleStatusRefresher.ui.value
        assertNull("旧错误横幅必须清空", after.statusError)
        assertEquals("空结果不推进 lastVehicleRefreshAt", 111_000L, after.lastVehicleRefreshAt)
        assertFalse(after.fetching)
    }

    @Test
    fun sessionKicked_9001_stillShowsBanner() = runBlocking {
        val ok = VehicleStatusRefresher.refreshWith(
            fetch = { Result.failure(IllegalStateException("code=9001 message=会话被顶下线")) },
            silent = false,
        )

        assertFalse(ok)
        assertEquals(
            "9001 必须映射重扫码文案",
            VehicleStatusRefresher.ERR_SESSION_KICKED,
            VehicleStatusRefresher.ui.value.statusError,
        )
    }

    @Test
    fun networkError_stillShowsGenericBanner() = runBlocking {
        val ok = VehicleStatusRefresher.refreshWith(
            fetch = { Result.failure(java.net.SocketTimeoutException("timeout")) },
            silent = false,
        )

        assertFalse(ok)
        assertEquals(
            "网络错误必须映射通用失败文案",
            VehicleStatusRefresher.ERR_GENERIC,
            VehicleStatusRefresher.ui.value.statusError,
        )
    }

    @Test
    fun nonEmptyPatch_keepsOldSuccessSemantics() = runBlocking {
        val ok = VehicleStatusRefresher.refreshWith(
            fetch = { Result.success(patchOf(VehicleField.BATTERY to 66)) },
            silent = false,
        )

        assertTrue(ok)
        val after = VehicleStatusRefresher.ui.value
        assertNull(after.statusError)
        assertTrue("非空 patch 必须推进 lastVehicleRefreshAt", after.lastVehicleRefreshAt > 0L)
    }
}
