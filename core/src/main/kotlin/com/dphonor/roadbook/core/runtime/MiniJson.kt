package com.dphonor.roadbook.core.runtime

/**
 * 极简 JSON 读写（纯 Kotlin，无第三方依赖）。
 *
 * 适配：原 qinl 的 ActionFeedback/TripRecorder 用 org.json 做持久化编解码，
 * 本项目 core 模块是纯 Kotlin/JVM（无 Android、无 org.json），
 * 因此提供一个够用的 JSON 子集实现：
 * object / array / string / number / boolean / null，解析失败返回 null（由调用方兜底）。
 * 数值统一按 Double 解析，整型字段在调用处自行转回。
 */
object MiniJson {

    /** 把 value 编码为 JSON 文本。 */
    fun encode(value: Any?): String = StringBuilder().apply { write(value) }.toString()

    /** 解析 JSON 文本；失败（含空串/非法内容）返回 null。 */
    fun decode(text: String?): Any? {
        if (text.isNullOrBlank()) return null
        return try {
            val p = Parser(text)
            val v = p.parseValue()
            p.skipWs()
            if (!p.eof()) null else v
        } catch (t: Throwable) {
            null
        }
    }

    private fun StringBuilder.write(value: Any?) {
        when (value) {
            null -> append("null")
            is String -> writeString(value)
            is Boolean -> append(value.toString())
            is Number -> append(value.toString())
            is Map<*, *> -> {
                append('{')
                var first = true
                value.forEach { (k, v) ->
                    if (!first) append(',')
                    first = false
                    writeString(k.toString())
                    append(':')
                    write(v)
                }
                append('}')
            }
            is Collection<*> -> {
                append('[')
                var first = true
                value.forEach { v ->
                    if (!first) append(',')
                    first = false
                    write(v)
                }
                append(']')
            }
            is Array<*> -> {
                append('[')
                var first = true
                value.forEach { v ->
                    if (!first) append(',')
                    first = false
                    write(v)
                }
                append(']')
            }
            is Iterable<*> -> {
                append('[')
                var first = true
                value.forEach { v ->
                    if (!first) append(',')
                    first = false
                    write(v)
                }
                append(']')
            }
            else -> writeString(value.toString())
        }
    }

    private fun StringBuilder.writeString(s: String) {
        append('"')
        for (c in s) {
            when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (c < ' ') {
                    append(String.format("\\u%04x", c.code))
                } else {
                    append(c)
                }
            }
        }
        append('"')
    }

    private class Parser(private val s: String) {
        var i = 0
            private set

        fun eof(): Boolean = i >= s.length

        fun skipWs() {
            while (i < s.length && s[i].isWhitespace()) i++
        }

        fun parseValue(): Any? {
            skipWs()
            if (eof()) return null
            return when (s[i]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> parseLiteral("true", true)
                'f' -> parseLiteral("false", false)
                'n' -> parseLiteral("null", null)
                else -> parseNumber()
            }
        }

        private fun parseLiteral(literal: String, value: Any?): Any? {
            if (s.startsWith(literal, i)) {
                i += literal.length
                return value
            }
            throw IllegalArgumentException("非法 JSON：位置 $i 处不是字面量 $literal")
        }

        private fun parseObject(): Map<String, Any?> {
            check('{')
            val map = LinkedHashMap<String, Any?>()
            skipWs()
            if (!eof() && s[i] == '}') {
                i++
                return map
            }
            while (!eof()) {
                skipWs()
                val key = parseString()
                skipWs()
                check(':')
                map[key] = parseValue()
                skipWs()
                if (eof()) throw IllegalArgumentException("非法 JSON：object 未闭合")
                when (val c = s[i]) {
                    ',' -> i++
                    '}' -> {
                        i++
                        return map
                    }
                    else -> throw IllegalArgumentException("非法 JSON：位置 $i 处期望 , 或 }")
                }
            }
            throw IllegalArgumentException("非法 JSON：object 未闭合")
        }

        private fun parseArray(): List<Any?> {
            check('[')
            val list = ArrayList<Any?>()
            skipWs()
            if (!eof() && s[i] == ']') {
                i++
                return list
            }
            while (!eof()) {
                list.add(parseValue())
                skipWs()
                if (eof()) throw IllegalArgumentException("非法 JSON：array 未闭合")
                when (val c = s[i]) {
                    ',' -> i++
                    ']' -> {
                        i++
                        return list
                    }
                    else -> throw IllegalArgumentException("非法 JSON：位置 $i 处期望 , 或 ]")
                }
            }
            throw IllegalArgumentException("非法 JSON：array 未闭合")
        }

        private fun parseString(): String {
            check('"')
            val sb = StringBuilder()
            while (i < s.length) {
                val c = s[i]
                when (c) {
                    '"' -> {
                        i++
                        return sb.toString()
                    }
                    '\\' -> {
                        i++
                        if (i >= s.length) break
                        when (val e = s[i]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'u' -> {
                                if (i + 4 >= s.length) throw IllegalArgumentException("非法 JSON：unicode 转义不完整")
                                val hex = s.substring(i + 1, i + 5)
                                sb.append(hex.toInt(16).toChar())
                                i += 4
                            }
                            else -> throw IllegalArgumentException("非法 JSON：位置 $i 处非法转义")
                        }
                        i++
                    }
                    else -> {
                        sb.append(c)
                        i++
                    }
                }
            }
            throw IllegalArgumentException("非法 JSON：string 未闭合")
        }

        private fun parseNumber(): Any? {
            val start = i
            if (!eof() && (s[i] == '-' || s[i] == '+')) i++
            var sawDot = false
            var sawExp = false
            while (!eof()) {
                val c = s[i]
                if (c.isDigit()) {
                    i++
                } else if (c == '.' && !sawDot && !sawExp) {
                    sawDot = true
                    i++
                } else if ((c == 'e' || c == 'E') && !sawExp) {
                    sawExp = true
                    i++
                    if (!eof() && (s[i] == '-' || s[i] == '+')) i++
                } else {
                    break
                }
            }
            if (start == i) throw IllegalArgumentException("非法 JSON：位置 $i 处期望数值")
            val text = s.substring(start, i)
            // 整数形态按 Long 存，小数形态按 Double 存，保持调用方数值语义。
            return if (sawDot || sawExp) {
                text.toDoubleOrNull() ?: throw IllegalArgumentException("非法 JSON：数值 $text")
            } else {
                text.toLongOrNull() ?: throw IllegalArgumentException("非法 JSON：数值 $text")
            }
        }

        private fun check(expected: Char) {
            if (eof() || s[i] != expected) {
                throw IllegalArgumentException("非法 JSON：位置 $i 处期望 $expected")
            }
            i++
        }
    }
}
