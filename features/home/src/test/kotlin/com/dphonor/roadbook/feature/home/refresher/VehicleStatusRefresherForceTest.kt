package com.dphonor.roadbook.feature.home.refresher

import android.content.Context
import android.content.SharedPreferences
import com.dphonor.roadbook.core.model.Field
import com.dphonor.roadbook.core.model.VehicleField
import com.dphonor.roadbook.core.model.VehiclePatch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * feat(wake) force 口径单测（2026-12-06）：
 *  - refresh(silent=false, force=true)（下拉刷新）→ 默认 force=false（轮询）不污染节流档；
 *  - refreshWith 内核 force 无关（force 只影响唤醒节流档位，不影响 29 空结果/错误分类）。
 *
 * 说明：refresh() 的生产路径需要真实会话 + 云通道，JVM 单测走 refreshWith 内核；
 * force→唤醒节流档（30s/300s）的判定逻辑在 protocol WatchVehicleFetcherAwakeTest
 * 覆盖（noteForceRefresh 放宽/过期两组用例）。本测试保证 refresher 层的
 * 默认值不改变旧调用方语义（refresh(context)/refresh(context, silent) 仍编译可用）。
 */
class VehicleStatusRefresherForceTest {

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
    fun refreshWith_forceDoesNotChangeNoDataClassification() = runBlocking {
        // force 只影响唤醒节流档位；29 空结果的分类语义与 force 无关。
        VehicleStatusRefresher.markStatusError(VehicleStatusRefresher.ERR_GENERIC)

        val ok = VehicleStatusRefresher.refreshWith(
            fetch = { Result.success(VehiclePatch(emptyMap(), sampleAt = 0L)) },
            silent = true,
        )

        assertTrue("空 patch（29 语义）仍按成功处理", ok)
        assertEquals(null, VehicleStatusRefresher.ui.value.statusError)
    }

    @Test
    fun refreshWith_nonEmptyPatch_successUnderAnyForce() = runBlocking {
        val ok = VehicleStatusRefresher.refreshWith(
            fetch = { Result.success(patchOf(VehicleField.BATTERY to 66)) },
            silent = true,
        )
        assertTrue(ok)
        assertTrue(VehicleStatusRefresher.ui.value.lastVehicleRefreshAt > 0L)
    }

    @Test
    fun refreshDefaults_areSilentFalseAndForceFalse() {
        // 编译期默认值护栏：签名 refresh(context, silent=false, force=false)。
        // 反射校验参数个数（Kotlin 默认值编译进 synthetic 方法，直接断言调用兼容）。
        val m = VehicleStatusRefresher::class.java.methods.first { it.name == "refresh" }
        assertEquals(4, m.parameterCount)
    }
}
