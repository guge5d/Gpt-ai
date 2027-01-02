package dev.huawen.compiler

/**
 * Source-aware result layered over the legacy compiler API.
 *
 * This adapter keeps the original CompileResult API compatible while attaching
 * file identity and explicit UTF-8/UTF-16 position units to diagnostics and IR.
 */
data class SourceDiagnostic(
    val diagnostic: Diagnostic,
    val range: SourceRange
)

data class SourceCompileResult(
    val source: SourceFile,
    val result: CompileResult,
    val diagnostics: List<SourceDiagnostic>,
    val irSourceRanges: Map<String, SourceRange>,
    val astSourceRanges: Map<String, SourceRange>,
    val symbolDeclarationRanges: Map<String, SourceRange>
) {
    val success: Boolean get() = result.success
}


internal fun mapSourceSpan(snapshot: SourceSnapshot, span: SourceSpan): SourceRange {
    require(span.start in 0..snapshot.text.length) {
        "Compiler span start is outside the source snapshot."
    }
    require(span.end in span.start..snapshot.text.length) {
        "Compiler span end is outside the source snapshot or precedes its start."
    }
    val mapped = snapshot.range(span.start, span.end)
    require(span.fileId == null || span.fileId == mapped.fileId) {
        "Compiler span belongs to a different source file."
    }
    require(span.startUtf8ByteOffset == null || span.startUtf8ByteOffset == mapped.start.utf8ByteOffset) {
        "Compiler span UTF-8 start offset does not match its source snapshot."
    }
    require(span.endUtf8ByteOffset == null || span.endUtf8ByteOffset == mapped.end.utf8ByteOffset) {
        "Compiler span UTF-8 end offset does not match its source snapshot."
    }
    return mapped
}

object HuaSourceCompiler {
    fun compile(
        snapshot: SourceSnapshot,
        includeSourcesContent: Boolean = true
    ): SourceCompileResult {
        val result = HuaCompiler.compile(snapshot.text, snapshot, includeSourcesContent)
        val diagnostics = result.diagnostics.map { diagnostic ->
            SourceDiagnostic(diagnostic, mapSourceSpan(snapshot, diagnostic.span))
        }
        val nodeRanges = linkedMapOf<String, SourceRange>()
        val astRanges = linkedMapOf<String, SourceRange>()
        val symbolRanges = linkedMapOf<String, SourceRange>()
        result.ir?.let { module ->
            module.symbols.forEach { symbol ->
                symbolRanges[symbol.symbolId] = mapSourceSpan(snapshot, symbol.declarationSource)
            }
            fun visit(node: HuaIrNode) {
                val sourceRange = mapSourceSpan(snapshot, node.source)
                nodeRanges[node.nodeId] = sourceRange
                node.originNodeIds.forEach { astRanges[it] = sourceRange }
                when (node) {
                    is HuaIrUnary -> visit(node.operand)
                    is HuaIrBinary -> { visit(node.left); visit(node.right) }
                    is HuaIrCall -> node.arguments.forEach(::visit)
                    is HuaIrVariableDeclaration -> visit(node.initializer)
                    is HuaIrExpressionStatement -> visit(node.expression)
                    is HuaIrIf -> {
                        visit(node.condition)
                        node.thenBranch.forEach(::visit)
                        node.elseBranch.forEach(::visit)
                    }
                    is HuaIrIdentifier, is HuaIrLiteral -> Unit
                    else -> Unit
                }
            }
            module.declarations.forEach(::visit)
        }
        return SourceCompileResult(snapshot.file, result, diagnostics, nodeRanges, astRanges, symbolRanges)
    }
}
