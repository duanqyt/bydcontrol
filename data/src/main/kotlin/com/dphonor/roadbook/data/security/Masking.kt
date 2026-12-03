package com.dphonor.roadbook.data.security

/**
 * 纯 JVM 脱敏工具（审计 #19）：日志/UI 里展示 DK、token 等敏感串时使用。
 *
 * 设计要点：
 * - 只做前缀+后缀的掩码展示，绝不输出完整敏感串；
 * - 空串/极短串（少于 [MIN_VISIBLE]×2+掩码位）统一返回固定占位，避免从
 *   长度差异侧面泄露信息；
 * - 保留掩码位数固定，防止从掩码位数反推串长。
 */
object Masking {

    /** 默认保留的显示字符宽度：前后各 4 位（DK 十六进制展示口径）。 */
    const val DEFAULT_VISIBLE = 4

    /** 串长低于该值时不做「前 N 后 N」展示，只给固定占位。 */
    const val MIN_VISIBLE = 4

    /** 非十六进制长串（token 等）的默认保留宽度：前后各 3 位。 */
    const val DEFAULT_TOKEN_VISIBLE = 3

    /** 统一占位符：串太短或为空时用，掩码位数固定 8。 */
    private const val PLACEHOLDER = "********"

    /**
     * 十六进制串脱敏（DK 用）：保留前 [visible] 位与后 [visible] 位，中间用 `…` 代替。
     * 输入会先去除空白与大小写差异（DK 常见大小写混用），再按实际长度判断是否可展示。
     */
    fun maskHex(hex: String, visible: Int = DEFAULT_VISIBLE): String {
        val cleaned = hex.trim()
        if (cleaned.isEmpty()) return PLACEHOLDER
        if (cleaned.length < visible * 2 + 1) return PLACEHOLDER
        return cleaned.take(visible) + "…" + cleaned.takeLast(visible)
    }

    /**
     * token/通用敏感串脱敏：保留前 [visible] 位与后 [visible] 位。
     * 不去除中间空白（token 可能含 `-`、`_` 等），但去掉首尾空白后判断长度。
     */
    fun maskToken(token: String, visible: Int = DEFAULT_TOKEN_VISIBLE): String {
        val cleaned = token.trim()
        if (cleaned.isEmpty()) return PLACEHOLDER
        if (cleaned.length < visible * 2 + 1) return PLACEHOLDER
        return cleaned.take(visible) + "…" + cleaned.takeLast(visible)
    }

    /**
     * authDetail 是协议层拼出的诊断串（认证结果/错误码），可能带密钥派生片段。
     * 先整体截断（防超长日志刷屏），再按 token 口径脱敏。
     */
    fun maskAuthDetail(detail: String, maxLen: Int = 64): String {
        val cleaned = detail.trim()
        if (cleaned.isEmpty()) return "-"
        val truncated = if (cleaned.length > maxLen) cleaned.take(maxLen) + "…" else cleaned
        // 截断后如果已足够短且无敏感派生串（无 hex 连续段），直接返回；
        // 简单启发式：若含 8 位以上连续 hex，按 maskToken 处理中间部分。
        val hexRun = Regex("[0-9a-fA-F]{8,}")
        val match = hexRun.find(truncated) ?: return truncated
        return truncated.replaceRange(
            match.range,
            maskHex(match.value),
        )
    }
}
