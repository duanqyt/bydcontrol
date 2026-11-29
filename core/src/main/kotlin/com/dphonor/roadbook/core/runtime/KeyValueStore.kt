package com.dphonor.roadbook.core.runtime

/**
 * 键值持久化抽象。
 *
 * 适配：原 qinl 的 ActionFeedback/TripRecorder 直接用 SharedPreferences 落地，
 * 本项目要求纯 Kotlin、JVM 可测，因此把持久化接口抽象出来：
 * 主源集不依赖任何 Android/平台存储，接线时由 app 层提供基于 SharedPreferences 的实现，
 * 单测用内存实现即可。
 */
interface KeyValueStore {

    /** 读取原始字符串；键不存在时返回 null。 */
    fun read(key: String): String?

    /** 写入原始字符串；value 为 null 等价于删除。 */
    fun write(key: String, value: String?)
}

/** 内存实现：仅用于单测与临时运行，不跨进程持久化。 */
class InMemoryKeyValueStore(initial: Map<String, String> = emptyMap()) : KeyValueStore {

    private val map = LinkedHashMap<String, String>(initial)

    override fun read(key: String): String? = map[key]

    override fun write(key: String, value: String?) {
        if (value == null) map.remove(key) else map[key] = value
    }
}
