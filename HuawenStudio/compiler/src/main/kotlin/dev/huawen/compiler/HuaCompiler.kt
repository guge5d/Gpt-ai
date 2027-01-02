package dev.huawen.compiler

import java.text.Normalizer
import kotlin.system.exitProcess

data class SourceSpan(
    val start: Int,
    val end: Int,
    val line: Int,
    val column: Int,
    val fileId: String? = null,
    val startUtf8ByteOffset: Int? = null,
    val endUtf8ByteOffset: Int? = null
)
data class Diagnostic(val code: String, val message: String, val span: SourceSpan)

private fun coverSpan(first: SourceSpan, last: SourceSpan): SourceSpan {
    require(first.fileId == null || last.fileId == null || first.fileId == last.fileId) {
        "Cannot combine source spans from different files."
    }
    return SourceSpan(
        first.start, last.end, first.line, first.column,
        first.fileId ?: last.fileId,
        first.startUtf8ByteOffset,
        last.endUtf8ByteOffset
    )
}
private enum class K { ID, NUMBER, STRING, OP, COLON, COMMA, LP, RP, NL, INDENT, DEDENT, EOF }

internal object HuaReservedWords {
    val all = setOf(
        "定义", "常量",
        "如果", "否则如果", "否则", "当", "重复", "次", "遍历", "在",
        "函数", "返回",
        "导入", "从", "导出",
        "异步", "等待",
        "尝试", "捕获", "最终", "抛出",
        "跳出", "继续",
        "数字", "文本", "布尔", "空值", "数组", "对象", "任意",
        "且", "或", "非",
        "真", "假", "空"
    )
}

private data class Token(val kind: K, val text: String, val span: SourceSpan, val normalizedText: String = text)
private class ParseFailure(val diagnostic: Diagnostic) : RuntimeException()

internal object HuaCompilerLimits {
    const val MAX_SOURCE_BYTES = 4 * 1024 * 1024
    const val MAX_SOURCE_CHARS = 4 * 1024 * 1024
    const val MAX_TOKENS = 200_000
    const val MAX_DIAGNOSTICS = 10_000
    const val MAX_LINES = 200_000
    const val MAX_STRING_LITERAL_CHARS = 1 * 1024 * 1024
    const val MAX_NESTING_DEPTH = 128
    const val MAX_AST_DEPTH = 256
    const val MAX_AST_NODES = 100_000
    const val MAX_IR_METADATA_STRING_CHARS = 4_096
    const val MAX_IR_METADATA_TOTAL_CHARS = 4 * 1024 * 1024
    const val MAX_IR_ORIGIN_NODE_IDS = 100_000
    const val MAX_IR_SOURCE_FILES = 4_096
}

private class Lexer(private val source: String, private val snapshot: SourceSnapshot? = null) {
    private fun sourceSpan(start: Int, end: Int, line: Int, column: Int): SourceSpan {
        require(start in 0..source.length) { "Lexer span start is outside the source text." }
        require(end in start..source.length) { "Lexer span end is outside the source text." }
        val mapped = snapshot?.range(start, end)
        return SourceSpan(
            start, end, line, column,
            mapped?.fileId,
            mapped?.start?.utf8ByteOffset,
            mapped?.end?.utf8ByteOffset
        )
    }

    private val out = mutableListOf<Token>()
    private val errors = object : ArrayList<Diagnostic>() {
        var limitReached = false

        operator fun plusAssign(diagnostic: Diagnostic) {
            if (limitReached) return
            if (size >= HuaCompilerLimits.MAX_DIAGNOSTICS - 1) {
                add(Diagnostic(
                    "HUA-L004",
                    "词法诊断数量达到编译上限 ${HuaCompilerLimits.MAX_DIAGNOSTICS}。",
                    diagnostic.span
                ))
                limitReached = true
            } else {
                add(diagnostic)
            }
        }
    }
    private val indents = mutableListOf(0)

    private fun appendStructuralToken(token: Token): Boolean {
        if (out.size >= HuaCompilerLimits.MAX_TOKENS) {
            errors += Diagnostic(
                "HUA-L004",
                "词元数量超过编译上限 ${HuaCompilerLimits.MAX_TOKENS}。",
                token.span
            )
            return false
        }
        out += token
        return true
    }

    fun scan(): Pair<List<Token>, List<Diagnostic>> {
        val lines = mutableListOf<Triple<Int, Int, Int>>()
        var lineStart = 0
        var cursor = 0
        while (cursor < source.length) {
            if (source[cursor] == '\r' || source[cursor] == '\n') {
                val lineEnd = cursor
                if (source[cursor] == '\r' && cursor + 1 < source.length && source[cursor + 1] == '\n') {
                    cursor++
                }
                val nextStart = cursor + 1
                lines += Triple(lineStart, lineEnd, nextStart)
                if (lines.size + 1 > HuaCompilerLimits.MAX_LINES) {
                    errors += Diagnostic(
                        "HUA-L004",
                        "源文件行数超过编译上限 ${HuaCompilerLimits.MAX_LINES}。",
                        sourceSpan(nextStart, nextStart, lines.size + 1, 1)
                    )
                    return out to errors
                }
                lineStart = nextStart
            }
            cursor++
        }
        lines += Triple(lineStart, source.length, source.length)
        for ((lineIndex, bounds) in lines.withIndex()) {
            if (errors.limitReached) return out to errors
            val lineNo = lineIndex + 1
            val offset = bounds.first
            val lineEnd = bounds.second
            val nextStart = bounds.third
            val line = source.substring(offset, lineEnd)
            if (out.size >= HuaCompilerLimits.MAX_TOKENS) {
                errors += Diagnostic("HUA-L004", "词元数量超过编译上限 ${HuaCompilerLimits.MAX_TOKENS}。", sourceSpan(offset, offset, lineNo, 1))
                return out to errors
            }
            var i = 0
            while (i < line.length && line[i] == ' ') i++
            if (i < line.length && line[i] == '\t') {
                errors += Diagnostic("HUA-L001", "缩进不能使用 TAB，请使用四个空格。", sourceSpan(offset + i, offset + i + 1, lineNo, i + 1))
                continue
            }
            if (line.substring(i).isBlank() || line.substring(i).startsWith("#")) {
                continue
            }
            val indent = i
            var column = i + 1
            if (indent > indents.last()) {
                if (indent != indents.last() + 4) errors += Diagnostic("HUA-P002", "每级代码块必须恰好缩进四个空格。", sourceSpan(offset, offset + i, lineNo, 1))
                indents += indent
                if (!appendStructuralToken(Token(K.INDENT, "", sourceSpan(offset, offset + i, lineNo, 1)))) return out to errors
            } else if (indent < indents.last()) {
                while (indents.size > 1 && indent < indents.last()) {
                    indents.removeAt(indents.lastIndex)
                    if (!appendStructuralToken(Token(K.DEDENT, "", sourceSpan(offset, offset + i, lineNo, i + 1)))) return out to errors
                }
                if (indents.last() != indent) errors += Diagnostic("HUA-P002", "缩进没有回到先前的代码块层级。", sourceSpan(offset, offset + i, lineNo, 1))
            }
            while (i < line.length) {
                if (errors.limitReached) return out to errors
                if (out.size >= HuaCompilerLimits.MAX_TOKENS) {
                    errors += Diagnostic("HUA-L004", "词元数量超过编译上限 ${HuaCompilerLimits.MAX_TOKENS}。", sourceSpan(offset + i, offset + i, lineNo, column))
                    return out to errors
                }
                val start = i
                val startColumn = column
                val ch = line[i]
                if (ch == ' ' || ch == '\r') { i++; column++; continue }
                if (ch == '#') break
                fun span() = sourceSpan(offset + start, offset + i, lineNo, startColumn)
                when {
                    ch == '"' || ch == '\'' || ch == '「' -> {
                        val close = if (ch == '「') '」' else ch
                        i++
                        val value = StringBuilder()
                        var closed = false
                        var tooLong = false
                        fun appendValue(char: Char) {
                            if (value.length < HuaCompilerLimits.MAX_STRING_LITERAL_CHARS) value.append(char)
                            else tooLong = true
                        }
                        while (i < line.length) {
                            if (errors.limitReached) return out to errors
                            val c = line[i++]
                            if (c == close) { closed = true; break }
                            if (c == '\\') {
                                if (i >= line.length) break
                                val e = line[i++]
                                when (e) {
                                    '\\' -> appendValue('\\')
                                    'n' -> appendValue('\n')
                                    'r' -> appendValue('\r')
                                    't' -> appendValue('\t')
                                    '"' -> appendValue('"')
                                    '\'' -> appendValue('\'')
                                    '{' -> appendValue('{')
                                    '}' -> appendValue('}')
                                    else -> errors += Diagnostic("HUA-L003", "不支持的字符串转义：\\$e", span())
                                }
                            } else appendValue(c)
                        }
                        if (!closed) errors += Diagnostic("HUA-L003", "字符串没有正确结束。", span())
                        if (tooLong) errors += Diagnostic("HUA-L004", "字符串字面量超过编译上限 ${HuaCompilerLimits.MAX_STRING_LITERAL_CHARS} 个字符。", span())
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
                            val category = Character.getType(codePoint)
                            val allowedPart = Character.isLetter(codePoint) ||
                                category == Character.NON_SPACING_MARK.toInt() ||
                                category == Character.COMBINING_SPACING_MARK.toInt() ||
                                category == Character.ENCLOSING_MARK.toInt() ||
                                category == Character.DECIMAL_DIGIT_NUMBER.toInt() ||
                                codePoint == '_'.code
                            if (!allowedPart) break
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
                column += line.codePointCount(start, i)
            }
            if (!appendStructuralToken(Token(K.NL, "", sourceSpan(lineEnd, nextStart, lineNo, line.codePointCount(0, line.length) + 1)))) return out to errors
        }
        while (indents.size > 1) {
            indents.removeAt(indents.lastIndex)
            if (!appendStructuralToken(Token(K.DEDENT, "", sourceSpan(source.length, source.length, lines.size, 1)))) return out to errors
        }
        if (!appendStructuralToken(Token(K.EOF, "", sourceSpan(source.length, source.length, lines.size, 1)))) return out to errors
        return out to errors
    }
}

private sealed interface Expr { val span: SourceSpan; val nodeId: String get() = "ast:" + (span.fileId ?: "unbound") + ":" + javaClass.simpleName + ":" + span.start + ":" + span.end }
private data class Num(val value: Double, override val span: SourceSpan) : Expr
private data class Str(val value: String, override val span: SourceSpan) : Expr
private data class Bool(val value: Boolean, override val span: SourceSpan) : Expr
private data class Nil(override val span: SourceSpan) : Expr
private data class Name(val value: String, val normalizedValue: String, override val span: SourceSpan) : Expr
private data class Unary(val op: String, val value: Expr, override val span: SourceSpan) : Expr
private data class Binary(val left: Expr, val op: String, val right: Expr, override val span: SourceSpan) : Expr
private data class Call(val callee: Expr, val args: List<Expr>, override val span: SourceSpan) : Expr

private sealed interface Stmt { val span: SourceSpan; val nodeId: String get() = "ast:" + (span.fileId ?: "unbound") + ":" + javaClass.simpleName + ":" + span.start + ":" + span.end }
private data class Decl(val name: String, val normalizedName: String, val typeName: String?, val value: Expr, val constant: Boolean, override val span: SourceSpan) : Stmt
private data class Conditional(val condition: Expr, val yes: List<Stmt>, val no: List<Stmt>, override val span: SourceSpan) : Stmt
private data class Invoke(val call: Call, override val span: SourceSpan) : Stmt


enum class HuaIrType { NUMBER, TEXT, BOOLEAN, NULL, ANY, VOID }
data class HuaIrSymbol(val symbolId:String,val nameOriginal:String,val nameNormalized:String,val symbolKind:String,val declaredType:HuaIrType,val inferredType:HuaIrType,val scopeId:String,val mutable:Boolean,val declarationSource:SourceSpan)
sealed interface HuaIrNode { val nodeId:String; val source:SourceSpan; val type:HuaIrType; val originNodeIds:List<String> }
sealed interface HuaIrExpression:HuaIrNode
sealed interface HuaIrStatement:HuaIrNode
data class HuaIrLiteral(override val nodeId:String,override val source:SourceSpan,override val type:HuaIrType,val value:Any?,override val originNodeIds:List<String> = emptyList()):HuaIrExpression
data class HuaIrIdentifier(override val nodeId:String,override val source:SourceSpan,override val type:HuaIrType,val symbolId:String,override val originNodeIds:List<String> = emptyList()):HuaIrExpression
data class HuaIrUnary(override val nodeId:String,override val source:SourceSpan,override val type:HuaIrType,val operator:String,val operand:HuaIrExpression,override val originNodeIds:List<String> = emptyList()):HuaIrExpression
data class HuaIrBinary(override val nodeId:String,override val source:SourceSpan,override val type:HuaIrType,val operator:String,val left:HuaIrExpression,val right:HuaIrExpression,override val originNodeIds:List<String> = emptyList()):HuaIrExpression
data class HuaIrCall(override val nodeId:String,override val source:SourceSpan,override val type:HuaIrType,val functionName:String,val arguments:List<HuaIrExpression>,override val originNodeIds:List<String> = emptyList()):HuaIrExpression
data class HuaIrVariableDeclaration(override val nodeId:String,override val source:SourceSpan,override val type:HuaIrType,val symbolId:String,val initializer:HuaIrExpression,override val originNodeIds:List<String> = emptyList()):HuaIrStatement
data class HuaIrExpressionStatement(override val nodeId:String,override val source:SourceSpan,override val type:HuaIrType,val expression:HuaIrExpression,override val originNodeIds:List<String> = emptyList()):HuaIrStatement
data class HuaIrIf(override val nodeId:String,override val source:SourceSpan,override val type:HuaIrType,val condition:HuaIrExpression,val thenBranch:List<HuaIrStatement>,val elseBranch:List<HuaIrStatement>,override val originNodeIds:List<String> = emptyList()):HuaIrStatement
data class HuaIrModule(val irVersion:String,val sourceModuleId:String,val modulePath:String?,val declarations:List<HuaIrStatement>,val symbols:List<HuaIrSymbol>,val sourceFiles:List<String>)
data class HuaIrDiagnostic(val code:String,val message:String,val nodeId:String?)
data class HuaIrValidationResult(val valid:Boolean,val diagnostics:List<HuaIrDiagnostic>)

object HuaIrValidator {
    private val unaryOperators = setOf("!", "非", "+", "-")
    private val binaryOperators = setOf(
        "+", "-", "*", "/", "%", "且", "或", "等于", "不等于",
        "<", "<=", ">", ">=", "小于", "小于等于", "大于", "大于等于"
    )

    private fun isSafeSymbolName(name: String): Boolean {
        if (name.isEmpty() || name.length > 256 || name in HuaReservedWords.all ||
            !Normalizer.isNormalized(name, Normalizer.Form.NFC)
        ) return false

        var index = 0
        var first = true
        while (index < name.length) {
            val codePoint = name.codePointAt(index)
            val category = Character.getType(codePoint)
            val allowed = if (first) {
                Character.isLetter(codePoint) || codePoint == '_'.code
            } else {
                Character.isLetter(codePoint) ||
                    category == Character.NON_SPACING_MARK.toInt() ||
                    category == Character.COMBINING_SPACING_MARK.toInt() ||
                    category == Character.ENCLOSING_MARK.toInt() ||
                    category == Character.DECIMAL_DIGIT_NUMBER.toInt() ||
                    codePoint == '_'.code
            }
            if (!allowed) return false
            first = false
            index += Character.charCount(codePoint)
        }
        return true
    }

    private fun isSafeFunctionName(name: String): Boolean {
        // The current Hua semantic layer and backend implement only this builtin.
        // Do not treat arbitrary JavaScript globals as safe merely because their
        // names are syntactically valid identifiers (e.g. Function, fetch, require).
        return name == "显示"
    }

    private fun isNumericOrAny(type: HuaIrType): Boolean =
        type == HuaIrType.NUMBER || type == HuaIrType.ANY

    private fun isBooleanOrAny(type: HuaIrType): Boolean =
        type == HuaIrType.BOOLEAN || type == HuaIrType.ANY

    private fun isValidBinaryOperandTypes(operator: String, left: HuaIrType, right: HuaIrType): Boolean =
        when (operator) {
            "+", "-", "*", "/", "%" -> {
                if (operator == "+" && left == HuaIrType.TEXT && right == HuaIrType.TEXT) true
                else isNumericOrAny(left) && isNumericOrAny(right)
            }
            "且", "或" -> isBooleanOrAny(left) && isBooleanOrAny(right)
            "等于", "不等于" -> left == right || left == HuaIrType.ANY || right == HuaIrType.ANY
            "<", "<=", ">", ">=", "小于", "小于等于", "大于", "大于等于" -> {
                val supported = left in setOf(HuaIrType.NUMBER, HuaIrType.TEXT, HuaIrType.ANY) &&
                    right in setOf(HuaIrType.NUMBER, HuaIrType.TEXT, HuaIrType.ANY)
                val compatible = left == right || left == HuaIrType.ANY || right == HuaIrType.ANY
                supported && compatible
            }
            else -> false
        }

    private fun isValidLiteralPayload(literal: HuaIrLiteral): Boolean {
        return when (literal.type) {
            HuaIrType.NUMBER -> literal.value is Double && literal.value.isFinite()
            HuaIrType.TEXT -> {
                val value = literal.value as? String ?: return false
                var index = 0
                while (index < value.length) {
                    val ch = value[index]
                    if (Character.isHighSurrogate(ch)) {
                        if (index + 1 >= value.length || !Character.isLowSurrogate(value[index + 1])) {
                            return false
                        }
                        index += 2
                    } else {
                        if (Character.isLowSurrogate(ch)) return false
                        index++
                    }
                }
                true
            }
            HuaIrType.BOOLEAN -> literal.value is Boolean
            HuaIrType.NULL -> literal.value == null
            HuaIrType.ANY, HuaIrType.VOID -> false
        }
    }

    fun validate(module: HuaIrModule): HuaIrValidationResult {
        val errors = mutableListOf<HuaIrDiagnostic>()
        if (module.irVersion != "hua-ir-1") {
            errors += HuaIrDiagnostic("HUA-IR000", "不支持的 IR 版本：" + module.irVersion, null)
        }

        // Check caller-controlled collection sizes before copying them into maps or queues.
        if (module.symbols.size > HuaCompilerLimits.MAX_AST_NODES) {
            return HuaIrValidationResult(false, listOf(
                HuaIrDiagnostic("HUA-IR004", "IR 符号数量超过验证上限 " + HuaCompilerLimits.MAX_AST_NODES + "。", null)
            ))
        }
        if (module.declarations.size > HuaCompilerLimits.MAX_AST_NODES) {
            return HuaIrValidationResult(false, listOf(
                HuaIrDiagnostic("HUA-IR004", "IR 根节点数量超过验证上限 " + HuaCompilerLimits.MAX_AST_NODES + "。", null)
            ))
        }

        // Bound caller-controlled metadata before building lookup tables or traversing
        // externally supplied IR. Collection-size limits alone do not bound string/list payloads.
        var metadataChars = module.irVersion.length.toLong() +
            module.sourceModuleId.length.toLong() +
            (module.modulePath?.length?.toLong() ?: 0L)
        var originNodeIds = 0L
        fun metadataStringIsValid(value: String): Boolean =
            value.length <= HuaCompilerLimits.MAX_IR_METADATA_STRING_CHARS

        if (!metadataStringIsValid(module.irVersion) ||
            !metadataStringIsValid(module.sourceModuleId) ||
            (module.modulePath != null && !metadataStringIsValid(module.modulePath)) ||
            module.sourceFiles.size > HuaCompilerLimits.MAX_IR_SOURCE_FILES
        ) {
            return HuaIrValidationResult(false, listOf(
                HuaIrDiagnostic("HUA-IR004", "IR 模块元数据超过验证预算。", null)
            ))
        }
        for (sourceFile in module.sourceFiles) {
            if (!metadataStringIsValid(sourceFile)) {
                return HuaIrValidationResult(false, listOf(
                    HuaIrDiagnostic("HUA-IR004", "IR 源文件路径元数据超过长度上限。", null)
                ))
            }
            metadataChars += sourceFile.length.toLong()
        }
        for (symbol in module.symbols) {
            val values = listOf(symbol.symbolId, symbol.nameOriginal, symbol.nameNormalized, symbol.symbolKind, symbol.scopeId)
            if (values.any { !metadataStringIsValid(it) }) {
                return HuaIrValidationResult(false, listOf(
                    HuaIrDiagnostic("HUA-IR004", "IR 符号元数据超过长度上限。", null)
                ))
            }
            metadataChars += values.sumOf { it.length.toLong() }
        }
        if (metadataChars > HuaCompilerLimits.MAX_IR_METADATA_TOTAL_CHARS) {
            return HuaIrValidationResult(false, listOf(
                HuaIrDiagnostic("HUA-IR004", "IR 元数据总量超过验证预算。", null)
            ))
        }

        val nodeIds = mutableSetOf<String>()
        val scopeNames = mutableSetOf<Pair<String, String>>()
        // External IR may contain object-graph cycles through caller-owned mutable lists.
        // Track object identity separately from nodeId so a cycle is diagnosed once and
        // its children are not repeatedly scheduled until the global node budget is exhausted.
        val expandedNodes = java.util.Collections.newSetFromMap(
            java.util.IdentityHashMap<HuaIrNode, Boolean>()
        )
        val symbols = module.symbols.associateBy { it.symbolId }
        if (symbols.size != module.symbols.size) {
            errors += HuaIrDiagnostic("HUA-IR001", "IR symbolId 重复。", null)
        }
        module.symbols.forEach { symbol ->
            if (!scopeNames.add(symbol.scopeId to symbol.nameNormalized)) {
                errors += HuaIrDiagnostic(
                    "HUA-IR011",
                    "同一作用域中存在重复的规范化符号名称。",
                    null
                )
            }
            if (!isSafeSymbolName(symbol.nameNormalized)) {
                errors += HuaIrDiagnostic(
                    "HUA-IR006",
                    "IR 符号名称不是安全的 Hua 标识符。",
                    null
                )
            }
        }

        val pending = java.util.ArrayDeque<HuaIrNode>()
        module.declarations.asReversed().forEach(pending::addLast)
        var scheduled = module.declarations.size
        var overflow = false

        fun enqueue(node: HuaIrNode): Boolean {
            if (scheduled >= HuaCompilerLimits.MAX_AST_NODES) {
                overflow = true
                return false
            }
            pending.addLast(node)
            scheduled++
            return true
        }

        while (pending.isNotEmpty()) {
            val node = pending.removeLast()
            if (!metadataStringIsValid(node.nodeId)) {
                errors += HuaIrDiagnostic("HUA-IR004", "IR nodeId 超过元数据长度上限。", null)
                break
            }
            metadataChars += node.nodeId.length.toLong()
            originNodeIds += node.originNodeIds.size.toLong()
            if (node.originNodeIds.size > HuaCompilerLimits.MAX_IR_ORIGIN_NODE_IDS ||
                originNodeIds > HuaCompilerLimits.MAX_IR_ORIGIN_NODE_IDS
            ) {
                errors += HuaIrDiagnostic("HUA-IR004", "IR 来源节点映射数量超过验证预算。", node.nodeId)
                break
            }
            if (node.originNodeIds.any { !metadataStringIsValid(it) }) {
                errors += HuaIrDiagnostic("HUA-IR004", "IR 来源节点标识超过元数据长度上限。", node.nodeId)
                break
            }
            metadataChars += node.originNodeIds.sumOf { it.length.toLong() }
            if (metadataChars > HuaCompilerLimits.MAX_IR_METADATA_TOTAL_CHARS) {
                errors += HuaIrDiagnostic("HUA-IR004", "IR 元数据总量超过验证预算。", node.nodeId)
                break
            }
            if (!nodeIds.add(node.nodeId)) {
                errors += HuaIrDiagnostic("HUA-IR001", "IR nodeId 重复：" + node.nodeId, node.nodeId)
            }
            if (!expandedNodes.add(node)) continue
            when (node) {
                is HuaIrIdentifier -> {
                    val symbol = symbols[node.symbolId]
                    if (symbol == null) {
                        errors += HuaIrDiagnostic("HUA-IR002", "标识符引用指向不存在的 symbolId：" + node.symbolId, node.nodeId)
                    } else if (node.type != symbol.declaredType) {
                        errors += HuaIrDiagnostic(
                            "HUA-IR010",
                            "IR 标识符节点类型与其符号声明类型不一致。",
                            node.nodeId
                        )
                    }
                }
                is HuaIrUnary -> {
                    if (node.operator !in unaryOperators) {
                        errors += HuaIrDiagnostic(
                            "HUA-IR007",
                            "IR 一元运算符不受支持。",
                            node.nodeId
                        )
                    } else {
                        val isLogicalNot = node.operator == "!" || node.operator == "非"
                        val expectedType = if (isLogicalNot) HuaIrType.BOOLEAN else HuaIrType.NUMBER
                        val operandCompatible = if (isLogicalNot) {
                            isBooleanOrAny(node.operand.type)
                        } else {
                            isNumericOrAny(node.operand.type)
                        }
                        if (node.type != expectedType || !operandCompatible) {
                            errors += HuaIrDiagnostic(
                                "HUA-IR010",
                                "IR 一元表达式的操作数或结果类型与运算符语义不一致。",
                                node.nodeId
                            )
                        }
                    }
                    enqueue(node.operand)
                }
                is HuaIrBinary -> {
                    if (node.operator !in binaryOperators) {
                        errors += HuaIrDiagnostic(
                            "HUA-IR008",
                            "IR 二元运算符不受支持。",
                            node.nodeId
                        )
                    } else {
                        val expectedType = when (node.operator) {
                            "且", "或", "等于", "不等于",
                            "<", "<=", ">", ">=",
                            "小于", "小于等于", "大于", "大于等于" -> HuaIrType.BOOLEAN
                            "+" -> if (node.left.type == HuaIrType.TEXT &&
                                node.right.type == HuaIrType.TEXT
                            ) HuaIrType.TEXT else HuaIrType.NUMBER
                            else -> HuaIrType.NUMBER
                        }
                        val operandsCompatible = isValidBinaryOperandTypes(
                            node.operator, node.left.type, node.right.type
                        )
                        if (node.type != expectedType || !operandsCompatible) {
                            errors += HuaIrDiagnostic(
                                "HUA-IR010",
                                "IR 二元表达式的操作数或结果类型与运算符语义不一致。",
                                node.nodeId
                            )
                        }
                    }
                    enqueue(node.right)
                    if (!overflow) enqueue(node.left)
                }
                is HuaIrCall -> {
                    if (!isSafeFunctionName(node.functionName)) {
                        errors += HuaIrDiagnostic(
                            "HUA-IR005",
                            "IR 调用名称不是安全的 Hua/JavaScript 标识符。",
                            node.nodeId
                        )
                    }
                    if (node.functionName == "显示" && node.type != HuaIrType.NULL) {
                        errors += HuaIrDiagnostic(
                            "HUA-IR010",
                            "IR 内置函数调用结果类型与当前内置函数签名不一致。",
                            node.nodeId
                        )
                    }
                    for (index in node.arguments.indices.reversed()) {
                        if (!enqueue(node.arguments[index])) break
                    }
                }
                is HuaIrVariableDeclaration -> {
                    if (node.type != HuaIrType.VOID) {
                        errors += HuaIrDiagnostic(
                            "HUA-IR010",
                            "IR 变量声明语句的节点类型必须为 VOID。",
                            node.nodeId
                        )
                    }
                    val symbol = symbols[node.symbolId]
                    if (symbol == null) {
                        errors += HuaIrDiagnostic(
                            "HUA-IR002",
                            "变量声明指向不存在的 symbolId：" + node.symbolId,
                            node.nodeId
                        )
                    } else {
                        val inferredMatchesInitializer = symbol.inferredType == node.initializer.type
                        val declaredMatchesInferred = symbol.declaredType == HuaIrType.ANY ||
                            symbol.inferredType == HuaIrType.ANY ||
                            symbol.declaredType == symbol.inferredType
                        val initializerAssignable = symbol.declaredType == HuaIrType.ANY ||
                            node.initializer.type == HuaIrType.ANY ||
                            symbol.declaredType == node.initializer.type
                        if (!inferredMatchesInitializer || !declaredMatchesInferred || !initializerAssignable) {
                            errors += HuaIrDiagnostic(
                                "HUA-IR010",
                                "IR 变量声明的初始化值、推导类型与声明类型不兼容。",
                                node.nodeId
                            )
                        }
                    }
                    enqueue(node.initializer)
                }
                is HuaIrExpressionStatement -> {
                    if (node.type != HuaIrType.VOID) {
                        errors += HuaIrDiagnostic(
                            "HUA-IR010",
                            "IR 表达式语句的节点类型必须为 VOID。",
                            node.nodeId
                        )
                    }
                    enqueue(node.expression)
                }
                is HuaIrIf -> {
                    if (node.type != HuaIrType.VOID) {
                        errors += HuaIrDiagnostic(
                            "HUA-IR010",
                            "IR 条件语句的节点类型必须为 VOID。",
                            node.nodeId
                        )
                    }
                    if (!isBooleanOrAny(node.condition.type)) {
                        errors += HuaIrDiagnostic(
                            "HUA-IR010",
                            "IR 条件表达式必须为 BOOLEAN 或 ANY。",
                            node.nodeId
                        )
                    }
                    for (index in node.elseBranch.indices.reversed()) {
                        if (!enqueue(node.elseBranch[index])) break
                    }
                    if (!overflow) {
                        for (index in node.thenBranch.indices.reversed()) {
                            if (!enqueue(node.thenBranch[index])) break
                        }
                    }
                    if (!overflow) enqueue(node.condition)
                }
                is HuaIrLiteral -> {
                    if (!isValidLiteralPayload(node)) {
                        errors += HuaIrDiagnostic(
                            "HUA-IR009",
                            "IR 字面量的值与类型不匹配，或包含无效 Unicode 数据。",
                            node.nodeId
                        )
                    }
                }
                else -> errors += HuaIrDiagnostic("HUA-IR003", "未知 IR 节点类型。", node.nodeId)
            }
            if (overflow) {
                errors += HuaIrDiagnostic(
                    "HUA-IR004",
                    "IR 节点数量超过验证上限 " + HuaCompilerLimits.MAX_AST_NODES + "。",
                    node.nodeId
                )
                break
            }
        }
        return HuaIrValidationResult(errors.isEmpty(), errors)
    }
}

private class HuaIrLowering {
    private var n=1
    private var s=1
    private val symbols=mutableListOf<HuaIrSymbol>()
    private val byId=linkedMapOf<String,HuaIrSymbol>()
    private val bindings=linkedMapOf<String,String>()
    private var currentScopeId="scope:module"
    private fun node()="n"+n++
    fun lower(statements:List<Stmt>):HuaIrModule {
        val body=lowerStatements(statements)
        return HuaIrModule("hua-ir-1","memory:main",null,body,symbols.toList(),emptyList())
    }
    private fun lowerStatements(items:List<Stmt>)=items.map(::lowerStatement)
    private fun lowerStatement(item:Stmt):HuaIrStatement=when(item) {
        is Decl -> {
            val init=lowerExpression(item.value)
            val id="s"+s++
            val inferred=init.type
            val declared=item.typeName?.let(::mapType)?:inferred
            val symbol=HuaIrSymbol(id,item.name,item.normalizedName,if(item.constant)"constant" else "variable",declared,inferred,currentScopeId,!item.constant,item.span)
            symbols+=symbol; byId[id]=symbol; bindings[item.normalizedName]=id
            HuaIrVariableDeclaration(node(),item.span,HuaIrType.VOID,id,init,listOf(item.nodeId))
        }
        is Invoke -> HuaIrExpressionStatement(node(),item.span,HuaIrType.VOID,lowerExpression(item.call),listOf(item.nodeId))
        is Conditional -> {
            val condition=lowerExpression(item.condition)
            val id=node()
            val before=bindings.toMap()
            val parentScope=currentScopeId
            currentScopeId=id+":then"
            val yes=lowerStatements(item.yes)
            bindings.clear();bindings.putAll(before)
            currentScopeId=id+":else"
            val no=lowerStatements(item.no)
            bindings.clear();bindings.putAll(before)
            currentScopeId=parentScope
            HuaIrIf(id,item.span,HuaIrType.VOID,condition,yes,no,listOf(item.nodeId))
        }
    }
    private fun lowerExpression(e:Expr):HuaIrExpression=when(e) {
        is Num -> HuaIrLiteral(node(),e.span,HuaIrType.NUMBER,e.value,listOf(e.nodeId))
        is Str -> HuaIrLiteral(node(),e.span,HuaIrType.TEXT,e.value,listOf(e.nodeId))
        is Bool -> HuaIrLiteral(node(),e.span,HuaIrType.BOOLEAN,e.value,listOf(e.nodeId))
        is Nil -> HuaIrLiteral(node(),e.span,HuaIrType.NULL,null,listOf(e.nodeId))
        is Name -> {
            val id=bindings[e.normalizedValue]?:error("语义分析通过后仍无法解析符号："+e.value)
            HuaIrIdentifier(node(),e.span,byId[id]?.declaredType?:HuaIrType.ANY,id,listOf(e.nodeId))
        }
        is Unary -> {
            val value=lowerExpression(e.value)
            HuaIrUnary(node(),e.span,if(e.op=="非"||e.op=="!")HuaIrType.BOOLEAN else HuaIrType.NUMBER,e.op,value,listOf(e.nodeId))
        }
        is Binary -> {
            val left=lowerExpression(e.left);val right=lowerExpression(e.right)
            val type=when(e.op) {
                "且","或","等于","不等于","<","<=",">",">=","小于","小于等于","大于","大于等于" -> HuaIrType.BOOLEAN
                "+" -> if(left.type==HuaIrType.TEXT&&right.type==HuaIrType.TEXT)HuaIrType.TEXT else HuaIrType.NUMBER
                else -> HuaIrType.NUMBER
            }
            HuaIrBinary(node(),e.span,type,e.op,left,right,listOf(e.nodeId))
        }
        is Call -> {
            val name=(e.callee as? Name)?.value?:error("当前 IR 切片只支持具名函数调用。")
            HuaIrCall(node(),e.span,HuaIrType.NULL,name,e.args.map(::lowerExpression),listOf(e.nodeId))
        }
    }
    private fun mapType(name:String)=when(name) {
        "数字"->HuaIrType.NUMBER;"文本"->HuaIrType.TEXT;"布尔"->HuaIrType.BOOLEAN;"空值"->HuaIrType.NULL;else->HuaIrType.ANY
    }
}

private data class JsGeneratedOutput(
    val code: String,
    val sourceMap: SourceMapV3?
)

private class JsCodeWriter(
    private val snapshot: SourceSnapshot?,
    private val includeSourcesContent: Boolean
) {
    private val output = StringBuilder()
    private val entries = mutableListOf<SourceMapEntry>()
    private var generatedLine = 0
    private var generatedColumn = 0

    fun append(
        value: String,
        source: SourceSpan? = null,
        irNodeId: String = "",
        originNodeIds: List<String> = emptyList()
    ) {
        if (source != null && snapshot != null) {
            require(source.fileId == snapshot.file.id) {
                "Generated IR node does not belong to the active SourceSnapshot."
            }
            val original = snapshot.positionAt(source.start)
            val entry = SourceMapEntry(
                generatedLine = generatedLine,
                generatedColumn = generatedColumn,
                sourceIndex = 0,
                originalLine = original.line - 1,
                originalColumn = original.utf16Column - 1,
                irNodeId = irNodeId,
                originNodeIds = originNodeIds
            )
            val previous = entries.lastOrNull()
            if (previous == null ||
                previous.generatedLine != entry.generatedLine ||
                previous.generatedColumn != entry.generatedColumn
            ) {
                entries += entry
            }
        }

        output.append(value)
        value.forEach { ch ->
            if (ch == '\n') {
                generatedLine++
                generatedColumn = 0
            } else {
                // Kotlin Char and the Source Map v3 generated-column unit are UTF-16.
                generatedColumn++
            }
        }
    }

    fun appendLine(value: String = "") {
        append(value)
        append("\n")
    }

    fun build(): JsGeneratedOutput {
        val map = snapshot?.let {
            val immutableEntries = entries.toList()
            SourceMapV3(
                sources = listOf(it.file.path),
                mappings = SourceMapV3Encoder.encode(immutableEntries),
                sourcesContent = listOf(if (includeSourcesContent) it.text else null),
                entries = immutableEntries
            )
        }
        return JsGeneratedOutput(output.toString(), map)
    }
}

private object JsProtectedIdentifiers {
    val all = setOf(
        "await", "break", "case", "catch", "class", "const", "continue", "debugger",
        "default", "delete", "do", "else", "enum", "export", "extends", "false",
        "finally", "for", "function", "if", "implements", "import", "in", "instanceof",
        "interface", "let", "new", "null", "package", "private", "protected", "public",
        "return", "static", "super", "switch", "this", "throw", "true", "try", "typeof",
        "var", "void", "while", "with", "yield", "arguments", "eval", "Number", "Error", "Array", "Math", "console"
    )
}

private class JsIrBackend(
    private val module: HuaIrModule,
    private val snapshot: SourceSnapshot? = null,
    private val includeSourcesContent: Boolean = true
) {
    private val symbols = module.symbols.associateBy { it.symbolId }
    private val targetNames = buildMap<String, String> {
        val used = module.symbols.map { it.nameNormalized }.toMutableSet()
        var reservedIndex = 0
        module.symbols.forEach { symbol ->
            val targetName = if (symbol.nameNormalized in JsProtectedIdentifiers.all) {
                var candidate = "__hua_reserved_${reservedIndex++}"
                while (candidate in used) candidate += "_"
                used += candidate
                candidate
            } else symbol.nameNormalized
            put(symbol.symbolId, targetName)
        }
    }

    private val runtimeNames = buildMap<String, String> {
        val used = module.symbols.map { it.nameNormalized }.toMutableSet()
        used += targetNames.values
        listOf("finite", "add", "div", "mod", "compare").forEach { helper ->
            var candidate = "__hua_runtime_${helper}"
            while (candidate in used) candidate += "_"
            put(helper, candidate)
            used += candidate
        }
    }

    private fun runtimeName(helper: String): String =
        runtimeNames[helper] ?: error("Missing runtime helper name: " + helper)

    fun generate(): JsGeneratedOutput {
        val out = JsCodeWriter(snapshot, includeSourcesContent)
        val finite = runtimeName("finite")
        val add = runtimeName("add")
        val div = runtimeName("div")
        val mod = runtimeName("mod")
        val compare = runtimeName("compare")
        out.appendLine("const $finite = (v) => { if (!Number.isFinite(v)) throw new Error('HUA-R001: 数值结果必须是有限值'); return v; };")
        out.appendLine("const $add = (a, b) => (typeof a === 'string' && typeof b === 'string') ? a + b : $finite(a + b);")
        out.appendLine("const $div = (a, b) => { if (b === 0) throw new Error('HUA-R001: 除数不能为零'); return $finite(a / b); };")
        out.appendLine("const $mod = (a, b) => { if (b === 0) throw new Error('HUA-R001: 除数不能为零'); return $finite(a % b); };")
        out.appendLine("const $compare = (a, b, op) => { let c; if (typeof a === 'string' && typeof b === 'string') { let i = 0, j = 0; c = 0; while (i < a.length && j < b.length) { const x = a.codePointAt(i), y = b.codePointAt(j); if (x !== y) { c = x < y ? -1 : 1; break; } i += x > 0xFFFF ? 2 : 1; j += y > 0xFFFF ? 2 : 1; } if (c === 0) c = i < a.length ? 1 : j < b.length ? -1 : 0; } else { c = a < b ? -1 : a > b ? 1 : 0; } return op === 'lt' ? c < 0 : op === 'lte' ? c <= 0 : op === 'gt' ? c > 0 : c >= 0; };")
        if (module.declarations.isNotEmpty()) out.appendLine()
        module.declarations.forEach { emit(it, out, 0) }
        return out.build()
    }

    private fun emit(item: HuaIrStatement, out: JsCodeWriter, depth: Int) {
        val pad = "    ".repeat(depth)
        when (item) {
            is HuaIrVariableDeclaration -> {
                val symbol = symbols[item.symbolId] ?: error("IR symbol missing: " + item.symbolId)
                out.append(pad)
                out.append(
                    if (symbol.mutable) "let " else "const ",
                    item.source,
                    item.nodeId,
                    item.originNodeIds
                )
                out.append(targetNames[item.symbolId] ?: error("Target name missing for symbol: ${item.symbolId}"))
                out.append(" = ")
                emitExpression(item.initializer, out)
                out.appendLine(";")
            }
            is HuaIrExpressionStatement -> {
                out.append(pad)
                emitExpression(item.expression, out)
                out.appendLine(";")
            }
            is HuaIrIf -> {
                out.append(pad)
                out.append("if (", item.source, item.nodeId, item.originNodeIds)
                emitExpression(item.condition, out)
                out.appendLine(") {")
                item.thenBranch.forEach { emit(it, out, depth + 1) }
                out.append(pad)
                out.append("}")
                if (item.elseBranch.isNotEmpty()) {
                    out.append(" else {", item.source, item.nodeId, item.originNodeIds)
                    out.append("\n")
                    item.elseBranch.forEach { emit(it, out, depth + 1) }
                    out.append(pad)
                    out.append("}")
                }
                out.appendLine()
            }
        }
    }

    private fun emitExpression(expression: HuaIrExpression, out: JsCodeWriter) {
        when (expression) {
            is HuaIrLiteral -> {
                val literal = when (expression.type) {
                    HuaIrType.TEXT -> quote(expression.value as String)
                    HuaIrType.NULL -> "null"
                    HuaIrType.NUMBER -> (expression.value as Double).toString().removeSuffix(".0")
                    HuaIrType.BOOLEAN -> if (expression.value as Boolean) "true" else "false"
                    HuaIrType.ANY, HuaIrType.VOID -> error("Unsupported IR literal type: " + expression.type)
                }
                out.append(literal, expression.source, expression.nodeId, expression.originNodeIds)
            }
            is HuaIrIdentifier -> {
                val name = targetNames[expression.symbolId]
                    ?: error("IR symbol missing: " + expression.symbolId)
                out.append(name, expression.source, expression.nodeId, expression.originNodeIds)
            }
            is HuaIrUnary -> {
                val prefix = if (expression.operator == "非" || expression.operator == "!") "(!"
                    else "(" + expression.operator
                out.append(prefix, expression.source, expression.nodeId, expression.originNodeIds)
                emitExpression(expression.operand, out)
                out.append(")")
            }
            is HuaIrCall -> {
                val functionName = if (expression.functionName == "显示") "console.log"
                    else expression.functionName
                out.append(functionName, expression.source, expression.nodeId, expression.originNodeIds)
                out.append("(")
                expression.arguments.forEachIndexed { index, argument ->
                    if (index > 0) out.append(", ")
                    emitExpression(argument, out)
                }
                out.append(")")
            }
            is HuaIrBinary -> {
                when (expression.operator) {
                    "+" -> {
                        out.append(runtimeName("add") + "(", expression.source, expression.nodeId, expression.originNodeIds)
                        emitExpression(expression.left, out)
                        out.append(", ")
                        emitExpression(expression.right, out)
                        out.append(")")
                    }
                    "-", "*", "/", "%" -> {
                        val helper = when (expression.operator) {
                            "/" -> runtimeName("div") + "("
                            "%" -> runtimeName("mod") + "("
                            else -> runtimeName("finite") + "("
                        }
                        out.append(helper, expression.source, expression.nodeId, expression.originNodeIds)
                        emitExpression(expression.left, out)
                        out.append(" " + expression.operator + " ")
                        emitExpression(expression.right, out)
                        out.append(")")
                    }
                    "且" -> emitWrappedBinary(expression, " && ", out)
                    "或" -> emitWrappedBinary(expression, " || ", out)
                    "等于" -> emitWrappedBinary(expression, " === ", out)
                    "不等于" -> emitWrappedBinary(expression, " !== ", out)
                    "<", "小于" -> emitComparison(expression, "lt", out)
                    "<=", "小于等于" -> emitComparison(expression, "lte", out)
                    ">", "大于" -> emitComparison(expression, "gt", out)
                    ">=", "大于等于" -> emitComparison(expression, "gte", out)
                    else -> error("Unsupported IR operator: " + expression.operator)
                }
            }
        }
    }

    private fun emitWrappedBinary(expression: HuaIrBinary, operator: String, out: JsCodeWriter) {
        out.append("(", expression.source, expression.nodeId, expression.originNodeIds)
        emitExpression(expression.left, out)
        out.append(operator)
        emitExpression(expression.right, out)
        out.append(")")
    }

    private fun emitComparison(expression: HuaIrBinary, operator: String, out: JsCodeWriter) {
        out.append(runtimeName("compare") + "(", expression.source, expression.nodeId, expression.originNodeIds)
        emitExpression(expression.left, out)
        out.append(", ")
        emitExpression(expression.right, out)
        out.append(", \"" + operator + "\")")
    }

    private fun quote(value: String) = buildString {
        append('"')
        for (ch in value) when (ch) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            '\b' -> append("\\b")
            '\u000C' -> append("\\f")
            else -> if (ch.code < 0x20 || ch == '\u2028' || ch == '\u2029') {
                append("\\u")
                append(ch.code.toString(16).padStart(4, '0'))
            } else append(ch)
        }
        append('"')
    }
}
private class Parser(private val tokens: List<Token>) {
    private var at = 0
    private var nestingDepth = 0

    private fun <T> nested(span: SourceSpan, action: () -> T): T {
        if (nestingDepth >= HuaCompilerLimits.MAX_NESTING_DEPTH) {
            fail("HUA-P004", "语法嵌套深度超过编译上限 ${HuaCompilerLimits.MAX_NESTING_DEPTH}。", span)
        }
        nestingDepth++
        return try { action() } finally { nestingDepth-- }
    }
    fun parse(): List<Stmt> {
        val result = mutableListOf<Stmt>()
        skipLines()
        while (!check(K.EOF)) { result += statement(); skipLines() }
        return result
    }
    private fun statement(): Stmt {
        if (word("定义") || word("常量")) {
            val declarationStart = previous().span
            val constant = previous().text == "常量"
            val name = takeIdentifier("需要变量名称")
            val type = if (word("为")) take(K.ID, "需要类型名称").text else null
            takeOp("=", "变量声明需要 =")
            val value = expression()
            take(K.NL, "语句必须在行尾结束")
            return Decl(name.text, name.normalizedText, type, value, constant, coverSpan(declarationStart, value.span))
        }
        if (word("如果")) {
            val start = previous().span
            val condition = expression()
            take(K.COLON, "条件后需要冒号")
            val yes = block()
            val no = if (word("否则")) { take(K.COLON, "否则后需要冒号"); block() } else emptyList()
            val branchEnd = (no.lastOrNull() ?: yes.lastOrNull())?.span ?: condition.span
            return Conditional(condition, yes, no, coverSpan(start, branchEnd))
        }
        val value = expression()
        if (value !is Call) fail("HUA-P001", "当前版本只允许函数调用作为独立语句。", value.span)
        take(K.NL, "语句必须在行尾结束")
        return Invoke(value as Call, value.span)
    }
    private fun block(): List<Stmt> = nested(peek().span) {
        take(K.NL, "冒号后需要换行")
        take(K.INDENT, "代码块需要缩进四个空格")
        val body = mutableListOf<Stmt>()
        skipLines()
        while (!check(K.DEDENT) && !check(K.EOF)) { body += statement(); skipLines() }
        take(K.DEDENT, "代码块没有正确结束")
        body
    }
    private fun expression() = or()
    private fun or(): Expr {
        var e = and()
        while (op("||") || word("或")) { val right = and(); e = Binary(e, "或", right, coverSpan(e.span, right.span)) }
        return e
    }
    private fun and(): Expr {
        var e = equality()
        while (op("&&") || word("且")) { val right = equality(); e = Binary(e, "且", right, coverSpan(e.span, right.span)) }
        return e
    }
    private fun equality(): Expr {
        var e = comparison()
        if (op("==", "!=") || word("等于", "不等于")) {
            val t = previous()
            val right = comparison()
            e = Binary(e, if (t.text == "!=" || t.text == "不等于") "不等于" else "等于", right, coverSpan(e.span, right.span))
            if (isOp("==", "!=") || isWord("等于", "不等于")) fail("HUA-P001", "相等比较不能链式书写。", peek().span)
        }
        return e
    }
    private fun comparison(): Expr {
        var e = term()
        if (op("<", "<=", ">", ">=") || word("小于", "小于等于", "大于", "大于等于")) {
            val t = previous(); val right = term(); e = Binary(e, t.text, right, coverSpan(e.span, right.span))
            if (isOp("<", "<=", ">", ">=") || isWord("小于", "小于等于", "大于", "大于等于")) fail("HUA-P001", "关系比较不能链式书写。", peek().span)
        }
        return e
    }
    private fun term(): Expr {
        var e = factor()
        while (op("+", "-")) { val t = previous(); val right = factor(); e = Binary(e, t.text, right, coverSpan(e.span, right.span)) }
        return e
    }
    private fun factor(): Expr {
        var e = unary()
        while (op("*", "/", "%")) { val t = previous(); val right = unary(); e = Binary(e, t.text, right, coverSpan(e.span, right.span)) }
        return e
    }
    private fun unary(): Expr = nested(peek().span) {
        if (op("!", "+", "-") || word("非")) { val t = previous(); val operand = unary(); Unary(t.text, operand, coverSpan(t.span, operand.span)) }
        else postfix()
    }
    private fun postfix(): Expr {
        var e = primary()
        while (match(K.LP)) {
            val callStart = previous().span
            nested(callStart) {
                val args = mutableListOf<Expr>()
                if (!check(K.RP)) do { args += expression() } while (match(K.COMMA))
                val end = take(K.RP, "函数调用缺少右括号")
                e = Call(e, args, coverSpan(e.span, end.span))
            }
        }
        return e
    }
    private fun primary(): Expr {
        if (match(K.NUMBER)) return Num(previous().text.toDouble(), previous().span)
        if (match(K.STRING)) return Str(previous().text, previous().span)
        if (word("真")) return Bool(true, previous().span)
        if (word("假")) return Bool(false, previous().span)
        if (word("空")) return Nil(previous().span)
        if (check(K.ID)) {
            val token = peek()
            if (token.text in HuaReservedWords.all) {
                fail("HUA-P001", "保留字“${token.text}”不能作为标识符。", token.span)
            }
            advance()
            return Name(token.text, token.normalizedText, token.span)
        }
        if (match(K.LP)) return nested(previous().span) {
            val e = expression()
            take(K.RP, "表达式缺少右括号")
            e
        }
        fail("HUA-P001", "需要表达式。", peek().span)
    }
    private fun skipLines() { while (match(K.NL)) Unit }
    private fun word(vararg words: String) = if (isWord(*words)) { advance(); true } else false
    private fun isWord(vararg words: String) = check(K.ID) && peek().text in words
    private fun op(vararg values: String) = if (isOp(*values)) { advance(); true } else false
    private fun isOp(vararg values: String) = check(K.OP) && peek().text in values
    private fun takeOp(value: String, message: String): Token = if (isOp(value)) advance() else fail("HUA-P001", message, peek().span)
    private fun takeIdentifier(message: String): Token {
        val token = take(K.ID, message)
        if (token.text in HuaReservedWords.all) {
            fail("HUA-P001", "保留字“${token.text}”不能作为标识符。", token.span)
        }
        return token
    }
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

private fun validateAstComplexity(statements: List<Stmt>): Diagnostic? {
    val pending = java.util.ArrayDeque<Pair<Any, Int>>()
    statements.forEach { pending.addLast(it to 1) }
    var visited = 0
    while (pending.isNotEmpty()) {
        val (node, depth) = pending.removeLast()
        visited++
        val span = when (node) {
            is Stmt -> node.span
            is Expr -> node.span
            else -> continue
        }
        if (depth > HuaCompilerLimits.MAX_AST_DEPTH) {
            return Diagnostic("HUA-P004", "语法树深度超过编译上限 ${HuaCompilerLimits.MAX_AST_DEPTH}。", span)
        }
        if (visited > HuaCompilerLimits.MAX_AST_NODES) {
            return Diagnostic("HUA-L004", "语法节点数量超过编译上限 ${HuaCompilerLimits.MAX_AST_NODES}。", span)
        }
        val nextDepth = depth + 1
        when (node) {
            is Decl -> pending.addLast(node.value to nextDepth)
            is Conditional -> {
                pending.addLast(node.condition to nextDepth)
                node.yes.forEach { pending.addLast(it to nextDepth) }
                node.no.forEach { pending.addLast(it to nextDepth) }
            }
            is Invoke -> pending.addLast(node.call to nextDepth)
            is Unary -> pending.addLast(node.value to nextDepth)
            is Binary -> {
                pending.addLast(node.left to nextDepth)
                pending.addLast(node.right to nextDepth)
            }
            is Call -> {
                pending.addLast(node.callee to nextDepth)
                node.args.forEach { pending.addLast(it to nextDepth) }
            }
            is Num, is Str, is Bool, is Nil, is Name -> Unit
        }
    }
    return null
}

private fun invalidUtf16Diagnostic(source: String, snapshot: SourceSnapshot?): Diagnostic? {
    var index = 0
    var line = 1
    var column = 1
    while (index < source.length) {
        val ch = source[index]
        when {
            Character.isHighSurrogate(ch) -> {
                if (index + 1 >= source.length || !Character.isLowSurrogate(source[index + 1])) {
                    return Diagnostic(
                        "HUA-L002",
                        "源文本包含不成对的 UTF-16 代理项。",
                        SourceSpan(index, index + 1, line, column, snapshot?.file?.id)
                    )
                }
                index += 2
                column++
            }
            Character.isLowSurrogate(ch) -> {
                return Diagnostic(
                    "HUA-L002",
                    "源文本包含不成对的 UTF-16 代理项。",
                    SourceSpan(index, index + 1, line, column, snapshot?.file?.id)
                )
            }
            ch == '\r' -> {
                index++
                if (index < source.length && source[index] == '\n') index++
                line++
                column = 1
            }
            ch == '\n' -> {
                index++
                line++
                column = 1
            }
            else -> {
                index++
                column++
            }
        }
    }
    return null
}

data class CompileResult(
    val javascript: String?,
    val diagnostics: List<Diagnostic>,
    val ir: HuaIrModule? = null,
    val sourceMap: SourceMapV3? = null
) {
    val success get() = javascript != null && diagnostics.isEmpty()
    val sourceMapJson: String? get() = sourceMap?.toJson()
}
object HuaCompiler {
    const val VERSION = "0.3.1"
    fun compile(
        source: String,
        snapshot: SourceSnapshot? = null,
        includeSourcesContent: Boolean = true
    ): CompileResult {
        require(snapshot == null || snapshot.text == source) { "Source snapshot text must match the compilation input." }
        if (source.length > HuaCompilerLimits.MAX_SOURCE_CHARS) {
            return CompileResult(null, listOf(Diagnostic(
                "HUA-L004",
                "源文本超过 ${HuaCompilerLimits.MAX_SOURCE_CHARS} 个 UTF-16 单元的编译上限。",
                SourceSpan(0, 0, 1, 1, snapshot?.file?.id, 0, 0)
            )))
        }
        invalidUtf16Diagnostic(source, snapshot)?.let {
            return CompileResult(null, listOf(it))
        }
        val (tokens, lexErrors) = Lexer(source, snapshot).scan()
        if (lexErrors.isNotEmpty()) return CompileResult(null, lexErrors)
        return try {
            val ast = Parser(tokens).parse()
            validateAstComplexity(ast)?.let { return CompileResult(null, listOf(it)) }
            val semanticErrors = Semantic().check(ast)
            if (semanticErrors.isNotEmpty()) CompileResult(null, semanticErrors)
            else {
                val ir = HuaIrLowering().lower(ast)
                val validation = HuaIrValidator.validate(ir)
                if (!validation.valid) CompileResult(null, validation.diagnostics.map { Diagnostic(it.code, it.message, SourceSpan(0, 0, 1, 1, snapshot?.file?.id, 0, 0)) }, ir)
                else {
                    val generated = JsIrBackend(ir, snapshot, includeSourcesContent).generate()
                    CompileResult(generated.code, emptyList(), ir, generated.sourceMap)
                }
            }
        } catch (e: ParseFailure) { CompileResult(null, listOf(e.diagnostic)) }
        catch (e: IllegalStateException) { CompileResult(null, listOf(Diagnostic("HUA-I001", "编译器内部 IR 错误：" + (e.message ?: "未知错误"), SourceSpan(0, 0, 1, 1, snapshot?.file?.id, 0, 0)))) }
    }
}
fun main(args: Array<String>) {
    val exitCode = HuaCompilerCli.run(args)
    if (exitCode != 0) exitProcess(exitCode)
}
