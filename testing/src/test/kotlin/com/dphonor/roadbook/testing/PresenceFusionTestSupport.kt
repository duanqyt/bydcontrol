package com.dphonor.roadbook.testing

import com.dphonor.roadbook.core.runtime.presence.PresenceFusion

/**
 * testing 模块内的 PresenceFusion 单例复位入口。
 * core 的 PresenceFusion.resetState 是 public，这里包一层避免每个测试文件直接 import
 * core 内部单例（测试可读性）。
 */
object PresenceFusionTestSupport {
    fun reset() {
        PresenceFusion.resetState()
    }
}
