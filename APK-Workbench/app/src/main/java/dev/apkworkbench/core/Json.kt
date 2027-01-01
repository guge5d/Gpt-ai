package dev.apkworkbench.core

/** Minimal dependency-free JSON codec (objects=Map, arrays=List). */
object Json {
    const val MAX_DEPTH = 64

    fun write(value: Any?): String = StringBuilder().also { write(it, value) }.toString()

    /** Indented form for human preview; strings are already escaped by [write]. */
    fun pretty(value: Any?): String {
        val compact = write(value)
        val out = StringBuilder()
        var depth = 0
        var quoted = false
        var i = 0
        fun newline() { out.append('\n'); repeat(depth) { out.append("  ") } }
        while (i < compact.length) {
            val c = compact[i]
            if (quoted) {
                out.append(c)
                if (c == '\\') out.append(compact[++i]) else if (c == '"') quoted = false
            } else when (c) {
                '"' -> { quoted = true; out.append(c) }
                '{', '[' -> if (compact.getOrNull(i + 1) == '}' || compact.getOrNull(i + 1) == ']') { out.append(c).append(compact[++i]) }
                    else { out.append(c); depth++; newline() }
                '}', ']' -> { depth--; newline(); out.append(c) }
                ',' -> { out.append(c); newline() }
                ':' -> out.append(": ")
                else -> out.append(c)
            }
            i++
        }
        return out.toString()
    }

    private fun write(out: StringBuilder, v: Any?) {
        when (v) {
            null -> out.append("null")
            is Boolean, is Int, is Long -> out.append(v)
            is Number -> out.append(if (v.toDouble().isFinite()) v.toString() else "null")
            is Map<*, *> -> {
                out.append('{')
                v.entries.forEachIndexed { i, e ->
                    if (i > 0) out.append(',')
                    quote(out, e.key.toString()); out.append(':'); write(out, e.value)
                }
                out.append('}')
            }
            is Iterable<*> -> {
                out.append('[')
                v.forEachIndexed { i, e -> if (i > 0) out.append(','); write(out, e) }
                out.append(']')
            }
            else -> quote(out, v.toString())
        }
    }

    private fun quote(out: StringBuilder, s: String) {
        out.append('"')
        for (c in s) when {
            c == '"' -> out.append("\\\"")
            c == '\\' -> out.append("\\\\")
            c == '\n' -> out.append("\\n")
            c == '\r' -> out.append("\\r")
            c == '\t' -> out.append("\\t")
            c < ' ' || c == '\u2028' || c == '\u2029' || c.isSurrogate() -> out.append("\\u%04x".format(c.code))
            else -> out.append(c)
        }
        out.append('"')
    }

    fun parse(text: String): Any? {
        val p = Parser(text)
        val v = p.value(0)
        p.ws()
        require(p.pos == text.length) { "JSON 尾部有多余内容" }
        return v
    }

    @Suppress("UNCHECKED_CAST")
    fun obj(text: String): Map<String, Any?> = parse(text) as? Map<String, Any?> ?: throw IllegalArgumentException("不是 JSON 对象")

    private class Parser(val s: String) {
        var pos = 0
        fun ws() { while (pos < s.length && s[pos] in " \t\r\n\uFEFF") pos++ }
        fun value(depth: Int): Any? {
            require(depth <= MAX_DEPTH) { "JSON 嵌套过深" }
            ws()
            require(pos < s.length) { "JSON 意外结束" }
            return when (s[pos]) {
                '{' -> {
                    pos++
                    val m = LinkedHashMap<String, Any?>()
                    ws()
                    if (peek('}')) return m
                    while (true) {
                        ws(); val k = string(); ws(); expect(':')
                        m[k] = value(depth + 1); ws()
                        if (peek('}')) return m
                        expect(',')
                    }
                    @Suppress("UNREACHABLE_CODE") m
                }
                '[' -> {
                    pos++
                    val l = ArrayList<Any?>()
                    ws()
                    if (peek(']')) return l
                    while (true) {
                        l.add(value(depth + 1)); ws()
                        if (peek(']')) return l
                        expect(',')
                    }
                    @Suppress("UNREACHABLE_CODE") l
                }
                '"' -> string()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> number()
            }
        }
        private fun peek(c: Char): Boolean = if (pos < s.length && s[pos] == c) { pos++; true } else false
        private fun expect(c: Char) { require(peek(c)) { "JSON 第 $pos 位应为 $c" } }
        private fun literal(w: String, v: Any?): Any? { require(s.startsWith(w, pos)) { "无效 JSON" }; pos += w.length; return v }
        private fun number(): Any {
            val start = pos
            while (pos < s.length && s[pos] in "+-0123456789.eE") pos++
            val t = s.substring(start, pos)
            return t.toLongOrNull() ?: t.toDoubleOrNull() ?: throw IllegalArgumentException("无效数字")
        }
        private fun string(): String {
            expect('"')
            val b = StringBuilder()
            while (true) {
                require(pos < s.length) { "字符串未结束" }
                val c = s[pos++]
                if (c == '"') return b.toString()
                if (c != '\\') { b.append(c); continue }
                require(pos < s.length) { "字符串未结束" }
                when (val e = s[pos++]) {
                    'n' -> b.append('\n'); 'r' -> b.append('\r'); 't' -> b.append('\t')
                    'b' -> b.append('\b'); 'f' -> b.append('\u000c')
                    'u' -> { require(pos + 4 <= s.length); b.append(s.substring(pos, pos + 4).toInt(16).toChar()); pos += 4 }
                    else -> b.append(e)
                }
            }
        }
    }
}

internal fun Map<*, *>.str(k: String): String = this[k] as? String ?: ""
internal fun Map<*, *>.num(k: String): Long = (this[k] as? Number)?.toLong() ?: 0L
internal fun Map<*, *>.list(k: String): List<Any?> = this[k] as? List<Any?> ?: emptyList()
internal fun Map<*, *>.maps(k: String): List<Map<*, *>> = list(k).filterIsInstance<Map<*, *>>()
internal fun Map<*, *>.strs(k: String): List<String> = list(k).filterIsInstance<String>()
