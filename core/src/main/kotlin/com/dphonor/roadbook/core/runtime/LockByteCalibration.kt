package com.dphonor.roadbook.core.runtime

/**
 * 0x32 锁字节两点标定（对应 qinl `CabinCalib` 的 lockedValue / unlockedValue）。
 *
 * qinl 在未标定时用 0/15 猜锁态；本项目不猜：两点标定完成前 [map] 一律返回 null，
 * 由 ControlVerifier 继续走云端复核。标定值持久化在注入的 [KeyValueStore] 中。
 */
class LockByteCalibration(private val store: KeyValueStore) {

    /**
     * 把 0x32 的锁原始字节映射为锁态。
     * 未标定、原始字节未知（255）或不在两个标定点内时返回 null。
     */
    fun map(raw: Int): Boolean? {
        if (raw < 0 || raw > 0xFF || raw == RAW_UNKNOWN) return null
        val locked = readValue(KEY_LOCKED) ?: return null
        val unlocked = readValue(KEY_UNLOCKED) ?: return null
        if (locked == unlocked) return null
        return when (raw) {
            locked -> true
            unlocked -> false
            else -> null
        }
    }

    /**
     * 学习一个标定点。仅接受 0..254；两个标定点必须不同。
     *
     * 与已存在的另一端点冲突时拒绝写入并返回 false，避免静默改写另一端点。
     * 单点学习成功只完成一半标定，[map] 仍返回 null，直到两个点都就绪。
     */
    fun learn(raw: Int, expectedLocked: Boolean): Boolean {
        if (raw < 0 || raw > MAX_LEARNABLE) return false
        val locked = readValue(KEY_LOCKED)
        val unlocked = readValue(KEY_UNLOCKED)
        if (expectedLocked) {
            if (unlocked == raw) return false
            store.write(KEY_LOCKED, raw.toString())
        } else {
            if (locked == raw) return false
            store.write(KEY_UNLOCKED, raw.toString())
        }
        return true
    }

    /** 清除两点标定；之后 [map] 返回 null。 */
    fun reset() {
        store.write(KEY_LOCKED, null)
        store.write(KEY_UNLOCKED, null)
    }

    private fun readValue(key: String): Int? =
        store.read(key)?.trim()?.toIntOrNull()?.takeIf { it in 0..MAX_LEARNABLE }

    companion object {
        const val KEY_LOCKED = "lock.lockedValue"
        const val KEY_UNLOCKED = "lock.unlockedValue"

        /** 255 是 qinl 的“无效/未上报”哨兵，不参与标定。 */
        private const val RAW_UNKNOWN = 0xFF
        private const val MAX_LEARNABLE = 0xFE
    }
}
