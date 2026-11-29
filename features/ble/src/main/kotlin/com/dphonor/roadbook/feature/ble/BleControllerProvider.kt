package com.dphonor.roadbook.feature.ble

import android.content.Context

/**
 * 进程内单例：UI 与前台服务必须共用同一个 [BleLiveController]，
 * 否则会出现两个 GATT 所有者互相抢连接。
 */
object BleControllerProvider {
    @Volatile
    private var instance: BleLiveController? = null

    fun get(context: Context): BleLiveController {
        val existing = instance
        if (existing != null) return existing
        return synchronized(this) {
            instance ?: BleLiveController(context.applicationContext).also { instance = it }
        }
    }

    fun peek(): BleLiveController? = instance
}
