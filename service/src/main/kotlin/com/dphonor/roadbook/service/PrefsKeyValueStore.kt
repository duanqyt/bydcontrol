package com.dphonor.roadbook.service

import android.content.SharedPreferences
import com.dphonor.roadbook.core.runtime.KeyValueStore

/**
 * 把 Android [SharedPreferences] 适配成 core 的 [KeyValueStore]。
 *
 * 阶段 2 起守护引擎/开关持久化复用同一套读写口径；[GuardWatchdogJobService]
 * 原有的私有适配同步改用本类，避免重复实现。
 */
class PrefsKeyValueStore(private val prefs: SharedPreferences) : KeyValueStore {

    override fun read(key: String): String? = prefs.getString(key, null)

    override fun write(key: String, value: String?) {
        prefs.edit().apply {
            if (value == null) remove(key) else putString(key, value)
        }.apply()
    }
}
