package dev.huawen.compiler

import kotlin.test.Test
import kotlin.test.assertEquals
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
        assertEquals(1, compiled.symbolDeclarationRanges.size)
        assertTrue(compiled.irSourceRanges.values.all { it.fileId == snapshot.file.id })
    }
}
