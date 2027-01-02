package dev.huawen.compiler

import java.io.File
import java.text.Normalizer
import kotlin.system.exitProcess

data class SourceSpan(val start: Int, val end: Int, val line: Int, val column: Int)
data class Diagnostic(val code: String, val message: String, val span: SourceSpan)
private enum class K { ID, NUMBER, STRING, OP, COLON, COMMA, LP, RP, NL, INDENT, DEDENT, EOF }
private data class Token(val kind: K, val text: String, val span: SourceSpan, val normalizedText: String = text)
private class ParseFailure(val diagnostic: Diagnostic) : RuntimeException()

private class Lexer(private val source: String) {
    private val out = mutableListOf<Token>()
    private val errors = mutableListOf<Diagnostic>()
    private val indents = mutableListOf(0)

    fun scan(): Pair<List<Token>, List<Diagnostic>> {
        var offset = 0
        val lines = source.split('\n')
        for ((lineNo, raw) in lines.withIndex()) {
            val line = raw.removeSuffix("\r")
            var i = 0
            while (i < line.length && line[i] == ' ') i++
            if (i < line.length && line[i] == '\t') {
                errors += Diagnostic("HUA-L001", "缩进不能使用 TAB，请使用四个空格。", SourceSpan(offset + i, offset + i + 1, lineNo + 1, i + 1))
                offset += raw.length + 1
                continue
            }
            if (line.substring(i).isBlank() || line.substring(i).startsWith("#")) {
                offset += raw.length + 1
                continue
            }
            val indent = i
            if (indent > indents.last()) {
                if (indent != indents.last() + 4) errors += Diagnostic("HUA-P002", "每级代码块必须恰好缩进四个空格。", SourceSpan(offset, offset + i, lineNo + 1, 1))
                indents += indent
                out += Token(K.INDENT, "", SourceSpan(offset, offset + i, lineNo + 1, 1))
            } else if (indent < indents.last()) {
                while (indents.size > 1 && indent < indents.last()) {
                    indents.removeAt(indents.lastIndex)
                    out += Token(K.DEDENT, "", SourceSpan(offset, offset + i, lineNo + 1, i + 1))
                }
                if (indents.last() != indent) errors += Diagnostic("HUA-P002", "缩进没有回到先前的代码块层级。", SourceSpan(offset, offset + i, lineNo + 1, 1))
            }
            while (i < line.length) {
                val start = i
                val ch = line[i]
                if (ch == ' ' || ch == '\r') { i++; continue }
                if (ch == '#') break
                fun span() = SourceSpan(offset + start, offset + i, lineNo + 1, line.codePointCount(0, start) + 1)
                when {
                    ch == '"' || ch == '\'' || ch == '「' -> {
                        val close = if (ch == '「') '」' else ch
                        i++
                        val value = StringBuilder()
                        var closed = false
                        while (i < line.length) {
                            val c = line[i++]
                            if (c == close) { closed = true; break }
                            if (c == '\\') {
                                if (i >= line.length) break
                                val e = line[i++]
                                when (e) {
                                    '\\' -> value.append('\\')
                                    'n' -> value.append('\n')
                                    'r' -> value.append('\r')
                                    't' -> value.append('\t')
                                    '"' -> value.append('"')
                                    '\'' -> value.append('\'')
                                    '{' -> value.append('{')
                                    '}' -> value.append('}')
                                    else -> errors += Diagnostic("HUA-L003", "不支持的字符串转义：\\$e", span())
                                }
                            } else value.append(c)
                        }
                        if (!closed) errors += Diagnostic("HUA-L003", "字符串没有正确结束。", span())
                        out += Token(K.STRING, value.toString(), span())
                    }
                    ch.isDigit() -> {
                        i++
                        while (i < line.length && (line[i].isDigit() || line[i] == '.')) i++
                        if (i < line.length && (line[i] == 'e' || line[i] == 'E')) {
                            i++
                            if (i < line.length && (line[i] == '+' || line[i] == '-')) i++
                            while (i < line.length && line[i].isDigit()) i++
                        }
                        val rawNumber = line.substring(start, i)
                        val number = rawNumber.toDoubleOrNull()
                        if (number == null || !number.isFinite()) errors += Diagnostic("HUA-L002", "数字字面量无效或超出有限数值范围。", span())
                        out += Token(K.NUMBER, rawNumber, span())
                    }
                    Character.isLetter(line.codePointAt(i)) || line.codePointAt(i) == '_'.code -> {
                        i += Character.charCount(line.codePointAt(i))
                        while (i < line.length) {
                            val codePoint = line.codePointAt(i)
                            if (!Character.isUnicodeIdentifierPart(codePoint) && codePoint != '_'.code) break
                            i += Character.charCount(codePoint)
                        }
                        val rawIdentifier = line.substring(start, i)
                        val normalizedIdentifier = Normalizer.normalize(rawIdentifier, Normalizer.Form.NFC)
                        out += Token(K.ID, rawIdentifier, span(), normalizedIdentifier)
                    }
                    ch == ':' || ch == '：' -> { i++; out += Token(K.COLON, ":", span()) }
                    ch == ',' -> { i++; out += Token(K.COMMA, ",", span()) }
                    ch == '(' -> { i++; out += Token(K.LP, "(", span()) }
                    ch == ')' -> { i++; out += Token(K.RP, ")", span()) }
                    else -> {
                        val two = if (i + 1 < line.length) line.substring(i, i + 2) else ""
                        if (two in setOf(">=", "<=", "==", "!=", "&&", "||")) {
                            i += 2; out += Token(K.OP, two, span())
                        } else if (ch in charArrayOf('+', '-', '*', '/', '%', '<', '>', '!', '=')) {
                            i++; out += Token(K.OP, ch.toString(), span())
                        } else {
                            val invalidCodePoint = line.codePointAt(i)
                            i += Character.charCount(invalidCodePoint)
                            errors += Diagnostic("HUA-L002", "无法识别的字符：" + String(Character.toChars(invalidCodePoint)), span())
                        }
                    }
                }
            }
            out += Token(K.NL, "", SourceSpan(offset + line.length, offset + line.length + 1, lineNo + 1, line.length + 1))
            offset += raw.length + 1
        }
        while (indents.size > 1) {
            indents.removeAt(indents.lastIndex)
            out += Token(K.DEDENT, "", SourceSpan(source.length, source.length, lines.size, 1))
        }
        out += Token(K.EOF, "", SourceSpan(source.length, source.length, lines.size, 1))
        return out to errors
    }
}

private sealed interface Expr { val span: SourceSpan }
private data class Num(val value: Double, override val span: SourceSpan) : Expr
private data class Str(val value: String, override val span: SourceSpan) : Expr
private data class Bool(val value: Boolean, override val span: SourceSpan) : Expr
private data class Nil(override val span: SourceSpan) : Expr
private data class Name(val value: String, val normalizedValue: String, override val span: SourceSpan) : Expr
private data class Unary(val op: String, val value: Expr, override val span: SourceSpan) : Expr
private data class Binary(val left: Expr, val op: String, val right: Expr, override val span: SourceSpan) : Expr
private data class Call(val callee: Expr, val args: List<Expr>, override val span: SourceSpan) : Expr

private sealed interface Stmt { val span: SourceSpan }
private data class Decl(val name: String, val normalizedName: String, val typeName: String?, val value: Expr, val constant: Boolean, override val span: SourceSpan) : Stmt
private data class Conditional(val condition: Expr, val yes: List<Stmt>, val no: List<Stmt>, override val span: SourceSpan) : Stmt
private data class Invoke(val call: Call, override val span: SourceSpan) : Stmt

private class Parser(private val tokens: List<Token>) {
    private var at = 0
    fun parse(): List<Stmt> {
        val result = mutableListOf<Stmt>()
        skipLines()
        while (!check(K.EOF)) { result += statement(); skipLines() }
        return result
    }
    private fun statement(): Stmt {
        if (word("定义") || word("常量")) {
            val constant = previous().text == "常量"
            val name = take(K.ID, "需要变量名称")
            val type = if (word("为")) take(K.ID, "需要类型名称").text else null
            takeOp("=", "变量声明需要 =")
            val value = expression()
            take(K.NL, "语句必须在行尾结束")
            return Decl(name.text, name.normalizedText, type, value, constant, name.span)
        }
        if (word("如果")) {
            val start = previous().span
            val condition = expression()
            take(K.COLON, "条件后需要冒号")
            val yes = block()
            val no = if (word("否则")) { take(K.COLON, "否则后需要冒号"); block() } else emptyList()
            return Conditional(condition, yes, no, start)
        }
        val value = expression()
        if (value !is Call) fail("HUA-P001", "当前版本只允许函数调用作为独立语句。", value.span)
        take(K.NL, "语句必须在行尾结束")
        return Invoke(value as Call, value.span)
    }
    private fun block(): List<Stmt> {
        take(K.NL, "冒号后需要换行")
        take(K.INDENT, "代码块需要缩进四个空格")
        val body = mutableListOf<Stmt>()
        skipLines()
        while (!check(K.DEDENT) && !check(K.EOF)) { body += statement(); skipLines() }
        take(K.DEDENT, "代码块没有正确结束")
        return body
    }
    private fun expression() = or()
    private fun or(): Expr {
        var e = and()
        while (op("||") || word("或")) { val t = previous(); e = Binary(e, "或", and(), t.span) }
        return e
    }
    private fun and(): Expr {
        var e = equality()
        while (op("&&") || word("且")) { val t = previous(); e = Binary(e, "且", equality(), t.span) }
        return e
    }
    private fun equality(): Expr {
        var e = comparison()
        if (op("==", "!=") || word("等于", "不等于")) {
            val t = previous()
            e = Binary(e, if (t.text == "!=" || t.text == "不等于") "不等于" else "等于", comparison(), t.span)
            if (isOp("==", "!=") || isWord("等于", "不等于")) fail("HUA-P001", "相等比较不能链式书写。", peek().span)
        }
        return e
    }
    private fun comparison(): Expr {
        var e = term()
        if (op("<", "<=", ">", ">=") || word("小于", "小于等于", "大于", "大于等于")) {
            val t = previous(); e = Binary(e, t.text, term(), t.span)
            if (isOp("<", "<=", ">", ">=") || isWord("小于", "小于等于", "大于", "大于等于")) fail("HUA-P001", "关系比较不能链式书写。", peek().span)
        }
        return e
    }
    private fun term(): Expr {
        var e = factor()
        while (op("+", "-")) { val t = previous(); e = Binary(e, t.text, factor(), t.span) }
        return e
    }
    private fun factor(): Expr {
        var e = unary()
        while (op("*", "/", "%")) { val t = previous(); e = Binary(e, t.text, unary(), t.span) }
        return e
    }
    private fun unary(): Expr {
        if (op("!", "+", "-") || word("非")) { val t = previous(); return Unary(t.text, unary(), t.span) }
        return postfix()
    }
    private fun postfix(): Expr {
        var e = primary()
        while (match(K.LP)) {
            val args = mutableListOf<Expr>()
            if (!check(K.RP)) do { args += expression() } while (match(K.COMMA))
            val end = take(K.RP, "函数调用缺少右括号")
            e = Call(e, args, SourceSpan(e.span.start, end.span.end, e.span.line, e.span.column))
        }
        return e
    }
    private fun primary(): Expr {
        if (match(K.NUMBER)) return Num(previous().text.toDouble(), previous().span)
        if (match(K.STRING)) return Str(previous().text, previous().span)
        if (word("真")) return Bool(true, previous().span)
        if (word("假")) return Bool(false, previous().span)
        if (word("空")) return Nil(previous().span)
        if (match(K.ID)) return Name(previous().text, previous().normalizedText, previous().span)
        if (match(K.LP)) { val e = expression(); take(K.RP, "表达式缺少右括号"); return e }
        fail("HUA-P001", "需要表达式。", peek().span)
    }
    private fun skipLines() { while (match(K.NL)) Unit }
    private fun word(vararg words: String) = if (isWord(*words)) { advance(); true } else false
    private fun isWord(vararg words: String) = check(K.ID) && peek().text in words
    private fun op(vararg values: String) = if (isOp(*values)) { advance(); true } else false
    private fun isOp(vararg values: String) = check(K.OP) && peek().text in values
    private fun takeOp(value: String, message: String): Token = if (isOp(value)) advance() else fail("HUA-P001", message, peek().span)
    private fun take(kind: K, message: String): Token = if (check(kind)) advance() else fail("HUA-P001", message, peek().span)
    private fun match(kind: K) = if (check(kind)) { advance(); true } else false
    private fun check(kind: K) = peek().kind == kind
    private fun advance(): Token { if (!check(K.EOF)) at++; return previous() }
    private fun peek() = tokens[at]
    private fun previous() = tokens[at - 1]
    private fun fail(code: String, message: String, span: SourceSpan): Nothing = throw ParseFailure(Diagnostic(code, message, span))
}

private enum class T { NUMBER, TEXT, BOOLEAN, NULL, ANY }
private class Semantic {
    private val names = linkedMapOf<String, T>()
    private val errors = mutableListOf<Diagnostic>()
    fun check(stmts: List<Stmt>): List<Diagnostic> { visit(stmts); return errors }
    private fun visit(stmts: List<Stmt>) {
        for (s in stmts) when (s) {
            is Decl -> {
                if (names.containsKey(s.normalizedName)) { errors += Diagnostic("HUA-S001", "名称“${s.name}”重复定义。", s.span); continue }
                val actual = type(s.value)
                val declared = s.typeName?.let { typeName(it, s.span) } ?: actual
                if (declared != T.ANY && actual != T.ANY && declared != actual) errors += Diagnostic("HUA-S003", "变量声明类型与初始值不兼容。", s.span)
                names[s.normalizedName] = declared
            }
            is Conditional -> {
                val conditionType = type(s.condition)
                if (conditionType != T.BOOLEAN && conditionType != T.ANY) errors += Diagnostic("HUA-S003", "如果条件必须是布尔值。", s.condition.span)
                val before = names.toMap()
                visit(s.yes)
                names.clear(); names.putAll(before)
                visit(s.no)
                names.clear(); names.putAll(before)
            }
            is Invoke -> {
                val name = (s.call.callee as? Name)?.value
                if (name != "显示") errors += Diagnostic("HUA-S002", "当前首期切片只实现内置函数 显示。", s.call.span)
                s.call.args.forEach { type(it) }
            }
        }
    }
    private fun typeName(name: String, span: SourceSpan) = when (name) {
        "数字" -> T.NUMBER; "文本" -> T.TEXT; "布尔" -> T.BOOLEAN; "空值" -> T.NULL; "任意" -> T.ANY
        else -> { errors += Diagnostic("HUA-S003", "未知类型：$name", span); T.ANY }
    }
    private fun type(e: Expr): T = when (e) {
        is Num -> T.NUMBER; is Str -> T.TEXT; is Bool -> T.BOOLEAN; is Nil -> T.NULL
        is Name -> names[e.normalizedValue] ?: run { errors += Diagnostic("HUA-S002", "名称“${e.value}”未定义。", e.span); T.ANY }
        is Call -> {
            val n = (e.callee as? Name)?.value
            if (n != "显示") errors += Diagnostic("HUA-S002", "未知函数：${n ?: "表达式"}", e.span)
            e.args.forEach { type(it) }; T.NULL
        }
        is Unary -> {
            val t = type(e.value)
            if ((e.op == "非" || e.op == "!") && t !in setOf(T.BOOLEAN, T.ANY)) errors += Diagnostic("HUA-S003", "逻辑非只接受布尔值。", e.span)
            if ((e.op == "+" || e.op == "-") && t !in setOf(T.NUMBER, T.ANY)) errors += Diagnostic("HUA-S003", "一元正负只接受数字。", e.span)
            if (e.op == "非" || e.op == "!") T.BOOLEAN else T.NUMBER
        }
        is Binary -> {
            val a = type(e.left); val b = type(e.right)
            when (e.op) {
                "+" -> if (a == T.TEXT && b == T.TEXT) T.TEXT else numeric(a, b, e.span)
                "-", "*", "/", "%" -> numeric(a, b, e.span)
                "且", "或" -> { if (a !in setOf(T.BOOLEAN, T.ANY) || b !in setOf(T.BOOLEAN, T.ANY)) errors += Diagnostic("HUA-S003", "逻辑运算只接受布尔值。", e.span); T.BOOLEAN }
                "等于", "不等于" -> { if (a != b && a != T.ANY && b != T.ANY) errors += Diagnostic("HUA-S003", "相等比较要求两侧类型一致。", e.span); T.BOOLEAN }
                else -> { if (a != b && a != T.ANY && b != T.ANY) errors += Diagnostic("HUA-S003", "比较运算要求两侧类型一致。", e.span); if (a !in setOf(T.NUMBER, T.TEXT, T.ANY)) errors += Diagnostic("HUA-S003", "该类型不支持大小比较。", e.span); T.BOOLEAN }
            }
        }
    }
    private fun numeric(a: T, b: T, span: SourceSpan): T {
        if (a !in setOf(T.NUMBER, T.ANY) || b !in setOf(T.NUMBER, T.ANY)) errors += Diagnostic("HUA-S003", "算术运算的操作数类型不兼容。", span)
        return T.NUMBER
    }
}

private class JsBackend {
    fun generate(stmts: List<Stmt>): String = buildString {
        appendLine("const __huaFinite = (v) => { if (!Number.isFinite(v)) throw new Error('HUA-R001: 数值结果必须是有限值'); return v; };")
        appendLine("const __huaAdd = (a, b) => (typeof a === 'string' && typeof b === 'string') ? a + b : __huaFinite(a + b);")
        appendLine("const __huaDiv = (a, b) => { if (b === 0) throw new Error('HUA-R001: 除数不能为零'); return __huaFinite(a / b); };")
        appendLine("const __huaMod = (a, b) => { if (b === 0) throw new Error('HUA-R001: 除数不能为零'); return __huaFinite(a % b); };")
        appendLine("const __huaCompare = (a, b, op) => { let c; if (typeof a === 'string' && typeof b === 'string') { const x = Array.from(a, v => v.codePointAt(0)); const y = Array.from(b, v => v.codePointAt(0)); c = 0; for (let i = 0; i < Math.min(x.length, y.length); i++) { if (x[i] !== y[i]) { c = x[i] - y[i]; break; } } if (c === 0) c = x.length - y.length; } else { c = a < b ? -1 : a > b ? 1 : 0; } return op === 'lt' ? c < 0 : op === 'lte' ? c <= 0 : op === 'gt' ? c > 0 : c >= 0; };")
        if (stmts.isNotEmpty()) appendLine()
        stmts.forEach { emit(it, this, 0) }
    }
    private fun emit(s: Stmt, out: StringBuilder, depth: Int) {
        val pad = "    ".repeat(depth)
        when (s) {
            is Decl -> out.append(pad).append(if (s.constant) "const " else "let ").append(s.normalizedName).append(" = ").append(expr(s.value)).appendLine(";")
            is Invoke -> out.append(pad).append(expr(s.call)).appendLine(";")
            is Conditional -> {
                out.append(pad).append("if (").append(expr(s.condition)).appendLine(") {")
                s.yes.forEach { emit(it, out, depth + 1) }
                out.append(pad).append("}")
                if (s.no.isNotEmpty()) { out.appendLine(" else {"); s.no.forEach { emit(it, out, depth + 1) }; out.append(pad).append("}") }
                out.appendLine()
            }
        }
    }
    private fun expr(e: Expr): String = when (e) {
        is Num -> e.value.toString().removeSuffix(".0")
        is Str -> quote(e.value)
        is Bool -> e.value.toString(); is Nil -> "null"; is Name -> e.normalizedValue
        is Unary -> if (e.op == "非") "(!${expr(e.value)})" else "(${e.op}${expr(e.value)})"
        is Call -> {
            val name = (e.callee as? Name)?.value
            "${if (name == "显示") "console.log" else expr(e.callee)}(${e.args.joinToString(", ") { expr(it) }})"
        }
        is Binary -> {
            val a = expr(e.left); val b = expr(e.right)
            when (e.op) {
                "+" -> "__huaAdd($a, $b)"
                "-" -> "__huaFinite($a - $b)"
                "*" -> "__huaFinite($a * $b)"
                "/" -> "__huaDiv($a, $b)"
                "%" -> "__huaMod($a, $b)"
                "且" -> "($a && $b)"; "或" -> "($a || $b)"
                "等于" -> "($a === $b)"; "不等于" -> "($a !== $b)"
                "<", "小于" -> "__huaCompare($a, $b, \"lt\")"
                "<=", "小于等于" -> "__huaCompare($a, $b, \"lte\")"
                ">", "大于" -> "__huaCompare($a, $b, \"gt\")"
                ">=", "大于等于" -> "__huaCompare($a, $b, \"gte\")"
                else -> "($a ${e.op} $b)"
            }
        }
    }
    private fun quote(value: String): String = buildString {
        append('"')
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                else -> {
                    if (ch.code < 0x20 || ch == '\u2028' || ch == '\u2029') {
                        append("\\u")
                        append(ch.code.toString(16).padStart(4, '0'))
                    } else append(ch)
                }
            }
        }
        append('"')
    }

}

data class CompileResult(val javascript: String?, val diagnostics: List<Diagnostic>) {
    val success get() = javascript != null && diagnostics.isEmpty()
}
object HuaCompiler {
    const val VERSION = "0.1.1"
    fun compile(source: String): CompileResult {
        val (tokens, lexErrors) = Lexer(source).scan()
        if (lexErrors.isNotEmpty()) return CompileResult(null, lexErrors)
        return try {
            val ast = Parser(tokens).parse()
            val semanticErrors = Semantic().check(ast)
            if (semanticErrors.isNotEmpty()) CompileResult(null, semanticErrors)
            else CompileResult(JsBackend().generate(ast), emptyList())
        } catch (e: ParseFailure) { CompileResult(null, listOf(e.diagnostic)) }
    }
}
fun main(args: Array<String>) {
    if (args.isEmpty()) { System.err.println("用法：huawen-compiler <source.hua> [output.js]"); return }
    val input = File(args[0])
    if (!input.isFile) { System.err.println("找不到源文件：${input.path}"); exitProcess(1) }
    val result = HuaCompiler.compile(input.readText(Charsets.UTF_8))
    if (!result.success) {
        result.diagnostics.forEach { d -> System.err.println("${input.path}:${d.span.line}:${d.span.column}: ${d.code}: ${d.message}") }
        exitProcess(1)
    }
    val output = File(args.getOrNull(1) ?: input.resolveSibling(input.nameWithoutExtension + ".js").path)
    output.writeText(result.javascript!!, Charsets.UTF_8)
    println("编译成功：${output.path}")
}
