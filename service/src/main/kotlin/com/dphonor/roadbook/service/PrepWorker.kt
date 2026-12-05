package com.dphonor.roadbook.service

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Log
import com.dphonor.roadbook.core.state.VehicleStateCache
import com.dphonor.roadbook.data.prep.PrepDecision
import com.dphonor.roadbook.data.prep.PrepMode
import com.dphonor.roadbook.data.prep.PrepPrefs

/**
 * 备车每日检查任务（ROADMAP F4）。
 *
 * JobScheduler 每 [PERIOD_MS]（15min）醒一次：
 *  1. 读 PrepPrefs.mode；MANUAL → 直接结束（不自动执行）；
 *  2. 调 [PrepScheduler.contextInput] + [PrepDecision.evaluate]；
 *  3. 放行且产出 AC_ON → 经 [BydControlService.command] 既有下发链；
 *     拦截（行车/挡位/温度未知）→ 只记日志，绝不硬发。
 *
 * 与 GuardWatchdogJobService 同构：轻量 onStartJob，不阻塞；重复调度由
 * JobScheduler 合并（JOB_ID 固定）。真机验证项：JobScheduler 在 Doze 下的
 * 触发精度（备车场景通常在充电过夜时段，系统白名单概率高，仍需实测）。
 */
class PrepWorker : JobService() {

    override fun onStartJob(params: JobParameters?): Boolean {
        try {
            val mode = PrepPrefs.mode(this)
            if (mode == PrepMode.MANUAL) {
                Log.i(TAG, "备车手动模式，不自动执行")
                return false
            }
            val now = System.currentTimeMillis()
            val snapshot = VehicleStateCache.state.value
            val input = PrepScheduler.contextInput(
                context = this,
                snapshot = snapshot,
                lastActionAt = lastActionAt(),
                nowAt = now,
            )
            val out = PrepDecision.evaluate(input)
            if (!out.isAction) {
                Log.i(TAG, "备车不放行：${out.reason}")
                return false
            }
            // 离场状态二次门：TEMP_AWAY 激活/充电中不放行（保守口径）。
            if (!PrepScheduler.inAwayState(this, snapshot)) {
                Log.i(TAG, "备车拦截：车辆/用户在场状态，不放行自动执行")
                return false
            }
            val actions = PrepScheduler.actionsFor(out)
            actions.forEach { action ->
                BydControlService.command(this, action)
            }
            markActionAt(now)
            Log.i(TAG, "备车已下发 ${actions.joinToString(",")} temp=${out.tempC} min=${out.minutes}")
        } catch (t: Throwable) {
            Log.w(TAG, "备车检查异常", t)
        }
        return false
    }

    override fun onStopJob(params: JobParameters?): Boolean = false

    private fun lastActionAt(): Long =
        getSharedPreferences(PrepPrefs.PREFS_NAME, MODE_PRIVATE).getLong(KEY_LAST_ACTION_AT, 0L)

    private fun markActionAt(now: Long) {
        getSharedPreferences(PrepPrefs.PREFS_NAME, MODE_PRIVATE)
            .edit().putLong(KEY_LAST_ACTION_AT, now).apply()
    }

    companion object {
        private const val TAG = "PrepWorker"
        private const val JOB_ID = 8901
        /** 检查周期：15min；计划/季节窗口粒度足够（分钟级触发由 evaluate 的 minuteOfDay 判定）。 */
        const val PERIOD_MS = 15L * 60L * 1000L
        const val KEY_LAST_ACTION_AT = "prep_last_action_at"

        /** 幂等调度：重复调用由 JobScheduler 合并。 */
        fun schedule(context: Context) {
            try {
                val js = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
                val job = JobInfo.Builder(
                    JOB_ID,
                    ComponentName(context, PrepWorker::class.java),
                )
                    .setPeriodic(PERIOD_MS)
                    .setPersisted(true)
                    .build()
                js.schedule(job)
            } catch (t: Throwable) {
                Log.w(TAG, "备车任务调度失败", t)
            }
        }
    }
}
