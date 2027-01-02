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

object HuaSourceCompiler {
    fun compile(snapshot: SourceSnapshot): SourceCompileResult {
        val result = HuaCompiler.compile(snapshot.text, snapshot)
        val diagnostics = result.diagnostics.map { diagnostic ->
            SourceDiagnostic(diagnostic, snapshot.range(
                diagnostic.span.start.coerceIn(0, snapshot.text.length),
                diagnostic.span.end.coerceIn(
                    diagnostic.span.start.coerceIn(0, snapshot.text.length),
                    snapshot.text.length
                )
            ))
        }
        val nodeRanges = linkedMapOf<String, SourceRange>()
        val astRanges = linkedMapOf<String, SourceRange>()
        val symbolRanges = linkedMapOf<String, SourceRange>()
        result.ir?.let { module ->
            module.symbols.forEach { symbol ->
                symbolRanges[symbol.symbolId] = snapshot.range(
                    symbol.declarationSource.start.coerceIn(0, snapshot.text.length),
                    symbol.declarationSource.end.coerceIn(
                        symbol.declarationSource.start.coerceIn(0, snapshot.text.length),
                        snapshot.text.length
                    )
                )
            }
            fun visit(node: HuaIrNode) {
                val sourceRange = snapshot.range(
                    node.source.start.coerceIn(0, snapshot.text.length),
                    node.source.end.coerceIn(
                        node.source.start.coerceIn(0, snapshot.text.length),
                        snapshot.text.length
                    )
                )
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
