package com.dphonor.roadbook.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.dphonor.roadbook.data.automation.AutomationSettings

/** 开机自启：只有自动化开关开启（AutomationSettings 写入的 bg_service_enabled）才拉起服务。 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        val prefs = context.getSharedPreferences(AutomationSettings.GUARD_PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(AutomationSettings.BG_SERVICE_KEY, false)) {
            BydControlService.start(context)
        }
    }
}
