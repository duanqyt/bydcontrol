package com.dphonor.roadbook.data.key

import android.content.SharedPreferences

/**
 * 测试用 SharedPreferences 假实现（JVM 单测无 Android 运行时）。
 * 仅覆盖 KeyLifecyclePrefs 用到的子集，未实现的编辑操作抛 UnsupportedOperationException。
 */
open class FakePrefsStore : SharedPreferences {
    private val map = mutableMapOf<String, Any?>()

    override fun getAll(): MutableMap<String, *> = map
    override fun getString(key: String?, defValues: String?): String? = map[key] as? String ?: defValues
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
        @Suppress("UNCHECKED_CAST") (map[key] as? MutableSet<String>) ?: defValues
    override fun getInt(key: String?, defValue: Int): Int = map[key] as? Int ?: defValue
    override fun getLong(key: String?, defValue: Long): Long = map[key] as? Long ?: defValue
    override fun getFloat(key: String?, defValue: Float): Float = map[key] as? Float ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = map[key] as? Boolean ?: defValue
    override fun contains(key: String?): Boolean = map.containsKey(key)
    override fun edit(): SharedPreferences.Editor = Editor()
    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}

    inner class Editor : SharedPreferences.Editor {
        private val pending = mutableMapOf<String, Any?>()
        private val toRemove = mutableSetOf<String>()
        private var clearAll = false

        override fun putString(key: String?, value: String?): SharedPreferences.Editor {
            pending[key!!] = value; return this
        }
        override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor {
            pending[key!!] = values; return this
        }
        override fun putInt(key: String?, value: Int): SharedPreferences.Editor {
            pending[key!!] = value; return this
        }
        override fun putLong(key: String?, value: Long): SharedPreferences.Editor {
            pending[key!!] = value; return this
        }
        override fun putFloat(key: String?, value: Float): SharedPreferences.Editor {
            pending[key!!] = value; return this
        }
        override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor {
            pending[key!!] = value; return this
        }
        override fun remove(key: String?): SharedPreferences.Editor {
            toRemove.add(key!!); return this
        }
        override fun clear(): SharedPreferences.Editor {
            clearAll = true; return this
        }
        override fun apply() { commit() }
        override fun commit(): Boolean {
            if (clearAll) map.clear()
            toRemove.forEach { map.remove(it) }
            pending.forEach { (k, v) -> map[k] = v }
            return true
        }
    }
}
