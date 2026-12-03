package com.dphonor.roadbook.service

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.util.Log
import com.dphonor.roadbook.core.runtime.KeyValueStore
import com.dphonor.roadbook.data.automation.AutomationSettings

/**
 * 后台看门狗（v3.0，移植自 qinl bydguard/GuardWatchdogJobService.java）。
 *
 * 每 15 分钟检查一次车控前台服务（[BydControlService]）是否还活着；
 * 被系统回收时尝试重新拉起。Android 12+ 若禁止后台启动前台服务，
 * 则发一条可点击通知让用户恢复。
 *
 * 适配：原 qinl 看门狗检查的是 qinl GuardService 的 running 静态标志与 ble_dk_key 授权；
 * 本项目不修改 [BydControlService]（只保活），因此改用 ActivityManager 判断目标服务
 * 进程是否在运行，键名沿用 qinl（autostart / ble_dk_key）。
 */
class GuardWatchdogJobService : JobService() {

    companion object {
        const val TAG = "BydGuardJob"
        const val JOB_ID = 8801
        const val INTERVAL_MS = 15L * 60L * 1000L
        const val PREF = "guard"
        const val NOTIF_ID = 8802
        const val NOTIF_CHANNEL_ID = "guard"
        const val KEY_AUTOSTART = "autostart"
        const val KEY_DK = "ble_dk_key"

        /** 调度 15 分钟周期的看门狗任务（幂等：重复调用由 JobScheduler 合并）。 */
        fun schedule(ctx: Context) {
            try {
                val js = ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
                val job = JobInfo.Builder(
                    JOB_ID,
                    ComponentName(ctx, GuardWatchdogJobService::class.java),
                )
                    .setPeriodic(INTERVAL_MS)
                    .setPersisted(true)
                    .build()
                js.schedule(job)
            } catch (t: Throwable) {
                Log.w(TAG, "看门狗调度失败", t)
            }
        }
    }

    override fun onStartJob(params: JobParameters): Boolean {
        try {
            val store = serviceStore()
            val autostart = store.read(KEY_AUTOSTART)?.toBooleanStrictOrNull() ?: true
            val dk = store.read(KEY_DK).orEmpty()
            // 审计 #11：拉起前必须检查自动化开关（AutomationSettings.BG_SERVICE_KEY，
            // 唯一事实源是 data 层 AutomationSettings.shouldRunService 写入的布尔值）。
            // 用户在设置页关掉「自动解锁/自动锁车」后，看门狗不得再偷偷拉起服务。
            // 这里只引用 data 层常量（GUARD_PREFS/BG_SERVICE_KEY）读单键布尔，
            // 不订阅 AutomationSettings 的 Flow，看门狗 onStartJob 保持同步轻量。
            val automationEnabled = getSharedPreferences(AutomationSettings.GUARD_PREFS, MODE_PRIVATE)
                .getBoolean(AutomationSettings.BG_SERVICE_KEY, false)
            if (autostart && dk.isNotEmpty() && automationEnabled && !isGuardRunning()) {
                Log.i(TAG, "看门狗发现守护未运行且自动化开关已开启，尝试拉起")
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        startForegroundService(Intent(this, BydControlService::class.java))
                    } else {
                        startService(Intent(this, BydControlService::class.java))
                    }
                } catch (t: Throwable) {
                    Log.w(TAG, "后台拉起被系统拒绝，发通知提示", t)
                    notifyManual()
                }
            } else {
                Log.i(
                    TAG,
                    "看门狗跳过拉起：autostart=$autostart dk=${dk.isNotEmpty()} " +
                        "automationEnabled=$automationEnabled guardRunning=${isGuardRunning()}",
                )
            }
        } catch (t: Throwable) {
            Log.w(TAG, "看门狗执行异常", t)
        }
        // 任务本身不耗时，立即结束，交给 JobScheduler 按周期重排。
        return false
    }

    override fun onStopJob(params: JobParameters): Boolean = true

    /**
     * 判断车控服务是否仍在运行。
     * 适配：本项目不改动 [BydControlService]，因此不引入 static running 标志，
     * 改用 ActivityManager 查询目标服务进程是否存活。
     */
    private fun isGuardRunning(): Boolean {
        return try {
            val am = getSystemService(ActivityManager::class.java) ?: return false
            val name = ComponentName(this, BydControlService::class.java).flattenToString()
            am.getRunningServices(Int.MAX_VALUE)
                ?.any { it.service.className == name } ?: false
        } catch (t: Throwable) {
            false
        }
    }

    /** 从 service 的 SharedPreferences 读守护开关（接线时 app 层提供实现）。 */
    private fun serviceStore(): KeyValueStore = PrefsKeyValueStore(getSharedPreferences(PREF, MODE_PRIVATE))

    private fun notifyManual() {
        try {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        NOTIF_CHANNEL_ID,
                        "车控守护",
                        NotificationManager.IMPORTANCE_LOW,
                    ),
                )
            }
            val open = packageManager.getLaunchIntentForPackage(packageName) ?: Intent()
            open.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            val pending = PendingIntent.getActivity(
                this,
                901,
                open,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Notification.Builder(this, NOTIF_CHANNEL_ID)
            } else {
                @Suppress("DEPRECATION")
                Notification.Builder(this)
            }
            val notification = builder
                .setSmallIcon(android.R.drawable.ic_lock_lock)
                .setContentTitle("BYD 控车")
                .setContentText("后台车控服务未运行，点此恢复")
                .setContentIntent(pending)
                .setAutoCancel(true)
                .build()
            nm.notify(NOTIF_ID, notification)
        } catch (ignore: Throwable) {
        }
    }

    /** 把 SharedPreferences 适配成 core 的 [KeyValueStore]，让看门狗复用同一套读写口径。 */
    private class PrefsKeyValueStore(private val prefs: SharedPreferences) : KeyValueStore {
        override fun read(key: String): String? = prefs.getString(key, null)

        override fun write(key: String, value: String?) {
            prefs.edit().apply {
                if (value == null) remove(key) else putString(key, value)
            }.apply()
        }
    }
}
