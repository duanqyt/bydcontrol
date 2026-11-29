package com.dphonor.roadbook.service

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

/**
 * 后台保活（v2.1，移植自 qinl runtime/KeepAlive.kt 的纯逻辑部分）。
 *
 * 「App 动不动自己退出」在国产 ROM 上最常见的直接原因是电池优化把前台服务冻结/回收。
 * 守护真正要跑起来时（授权 + 已绑定）提示一次系统白名单弹窗，每个安装只弹一次；
 * 用户拒绝后仍可在蓝牙页手动进入设置。
 *
 * 适配：本文件保留 Android 侧的白名单查询与系统设置跳转（这是 Android 组件，允许
 * 依赖 android.*）；判断逻辑与 intent 构建被抽成纯函数，便于将来接线与单测。
 * UI 弹窗调用由接线方（守护启动流程/蓝牙页）触发，本类不主动弹窗。
 */
object KeepAlive {

    private const val PREF = "guard"
    private const val KEY_PROMPTED = "battery_prompted_v2"

    /** 应用是否已加入电池优化白名单（Android 6 以下默认视为已加白）。 */
    fun isWhitelisted(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < 23) return true
        return try {
            val pm = ctx.getSystemService(PowerManager::class.java) ?: return false
            pm.isIgnoringBatteryOptimizations(ctx.packageName)
        } catch (ignore: Throwable) {
            false
        }
    }

    /**
     * 是否需要弹「忽略电池优化」提示。
     *
     * 纯逻辑：未加白且本安装尚未提示过时才需要。
     *
     * @param whitelisted    当前是否已在白名单
     * @param promptedBefore 本安装是否已提示过
     */
    fun shouldPrompt(whitelisted: Boolean, promptedBefore: Boolean): Boolean =
        !whitelisted && !promptedBefore

    /**
     * 构建「忽略电池优化」系统确认框的请求 intent。
     * 纯逻辑：只构建不跳转，接线方拿到后自行 startActivity。
     */
    fun buildRequestIntent(packageName: String): Intent =
        Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:$packageName"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /**
     * 构建应用详情页 intent（部分 ROM 不支持电池优化直达时回退）。
     * 纯逻辑：只构建不跳转。
     */
    fun buildAppDetailIntent(packageName: String): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(Uri.parse("package:$packageName"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /**
     * 需要提示时弹一次系统确认框，并记录本安装已提示过。
     * 已加白或已提示过则直接返回。
     */
    fun promptIfNeeded(ctx: Context) {
        if (isWhitelisted(ctx)) return
        val prefs = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_PROMPTED, false)) return
        prefs.edit().putBoolean(KEY_PROMPTED, true).apply()
        openBatterySettings(ctx)
    }

    /** 打开本应用的电池优化设置（部分 ROM 不支持直达，回退到应用详情）。 */
    fun openBatterySettings(ctx: Context) {
        try {
            ctx.startActivity(buildRequestIntent(ctx.packageName))
        } catch (ignore: Throwable) {
            try {
                ctx.startActivity(buildAppDetailIntent(ctx.packageName))
            } catch (ignore2: Throwable) {
            }
        }
    }
}
