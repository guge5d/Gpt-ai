package dev.huawen.compiler

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SourceCompilationTest {
    @Test
    fun compileResultCarriesFileIdentityAndUtf8DiagnosticRange() {
        val snapshot = SourceManager().register(
            "src/main.hua",
            "显示(\"😀\" + 缺失)"
        )
        val compiled = HuaSourceCompiler.compile(snapshot)

        assertTrue(!compiled.success)
        val missing = compiled.diagnostics.single {
            it.diagnostic.message.contains("名称“缺失”未定义")
        }
        assertEquals(snapshot.file.id, missing.range.fileId)
        assertEquals(16, missing.range.start.utf8ByteOffset)
        assertEquals(10, missing.range.start.column)
        assertEquals(snapshot.file.id, missing.diagnostic.span.fileId)
        assertEquals(16, missing.diagnostic.span.startUtf8ByteOffset)
    }

    @Test
    fun successfulIrNodesAndSymbolsHaveSourceRanges() {
        val snapshot = SourceManager().register(
            "src/main.hua",
            "定义 年龄 为 数字 = 18\n显示(年龄)"
        )
        val compiled = HuaSourceCompiler.compile(snapshot)

        assertTrue(compiled.success)
        assertEquals(snapshot.file.id, compiled.source.id)
        assertTrue(compiled.irSourceRanges.isNotEmpty())
        assertTrue(compiled.astSourceRanges.isNotEmpty())
        assertTrue(compiled.result.ir!!.declarations.all { it.originNodeIds.isNotEmpty() })
        assertTrue(compiled.result.ir!!.declarations.all { it.source.fileId == snapshot.file.id })
        assertTrue(compiled.result.ir!!.declarations.all { it.source.startUtf8ByteOffset != null })
        assertTrue(compiled.result.ir!!.declarations.all { it.source.endUtf8ByteOffset != null })
        val declarationSpan = compiled.result.ir!!.declarations.first().source
        assertEquals(0, declarationSpan.start)
        assertEquals(15, declarationSpan.end)
        assertEquals(0, declarationSpan.startUtf8ByteOffset)
        assertEquals(29, declarationSpan.endUtf8ByteOffset)
        assertTrue(compiled.result.ir!!.declarations.all { it.originNodeIds.all { id -> id.startsWith("ast:${snapshot.file.id}:") } })
        assertEquals(1, compiled.symbolDeclarationRanges.size)
        assertTrue(compiled.irSourceRanges.values.all { it.fileId == snapshot.file.id })
    }
    @Test
    fun lexerDiagnosticsCarrySnapshotIdentityAndUtf8Offsets() {
        val snapshot = SourceManager().register("src/tab.hua", "如果 真：\n\t显示(「不合法」)")
        val compiled = HuaSourceCompiler.compile(snapshot)

        val tab = compiled.diagnostics.single { it.diagnostic.code == "HUA-L001" }
        assertEquals(snapshot.file.id, tab.diagnostic.span.fileId)
        assertEquals(14, tab.diagnostic.span.startUtf8ByteOffset)
        assertEquals(14, tab.range.start.utf8ByteOffset)
    }

    @Test
    fun rejectsOutOfRangeReversedAndSurrogateSplittingCompilerSpans() {
        val snapshot = SourceManager().register("src/unicode.hua", "A😀B")

        assertFailsWith<IllegalArgumentException> {
            mapSourceSpan(snapshot, SourceSpan(-1, 1, 1, 1))
        }
        assertFailsWith<IllegalArgumentException> {
            mapSourceSpan(snapshot, SourceSpan(0, 5, 1, 1))
        }
        assertFailsWith<IllegalArgumentException> {
            mapSourceSpan(snapshot, SourceSpan(3, 2, 1, 1))
        }
        assertFailsWith<IllegalArgumentException> {
            mapSourceSpan(snapshot, SourceSpan(2, 2, 1, 1))
        }
    }

    @Test
    fun astNodeIdsAreQualifiedBySourceFileIdentity() {
        val manager = SourceManager()
        val first = HuaSourceCompiler.compile(manager.register("src/first.hua", "显示(1)"))
        val second = HuaSourceCompiler.compile(manager.register("src/second.hua", "显示(1)"))

        val firstIds = first.result.ir!!.declarations.flatMap { it.originNodeIds }.toSet()
        val secondIds = second.result.ir!!.declarations.flatMap { it.originNodeIds }.toSet()
        assertTrue(firstIds.isNotEmpty())
        assertTrue(secondIds.isNotEmpty())
        assertTrue(firstIds.intersect(secondIds).isEmpty())
    }

}
