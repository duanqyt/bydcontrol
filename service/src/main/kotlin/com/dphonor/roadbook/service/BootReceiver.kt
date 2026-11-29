package com.dphonor.roadbook.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** 开机自启：只有用户在设置里显式打开后台常驻才拉起服务。 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        val prefs = context.getSharedPreferences("roadbook_ble", Context.MODE_PRIVATE)
        if (prefs.getBoolean("bg_service_enabled", false)) {
            BydControlService.start(context)
        }
    }
}
