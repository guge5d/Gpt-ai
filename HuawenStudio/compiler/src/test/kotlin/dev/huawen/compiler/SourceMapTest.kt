package dev.huawen.compiler

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SourceMapTest {
    @Test
    fun emitsStandardVersionThreeMapWithEmbeddedSource() {
        val snapshot = SourceManager().register(
            "src/main.hua",
            "定义 年龄 为 数字 = 18\n显示(年龄)"
        )
        val result = HuaSourceCompiler.compile(snapshot)
        assertTrue(result.success, result.result.diagnostics.joinToString { it.message })

        val map = assertNotNull(result.result.sourceMap)
        assertEquals(3, map.version)
        assertEquals(listOf("src/main.hua"), map.sources)
        assertEquals(listOf(snapshot.text), map.sourcesContent)
        assertTrue(map.mappings.isNotBlank())
        assertTrue(map.entries.isNotEmpty())
        assertTrue(map.entries.all { it.sourceIndex == 0 })
        assertEquals(6, map.entries.first().generatedLine)
        assertEquals(0, map.entries.first().generatedColumn)
        assertTrue(map.toJson().contains("\"version\":3"))
        assertTrue(map.toJson().contains("\"sourcesContent\""))
        assertFalse(map.toJson().contains("\n"))
    }

    @Test
    fun recordsMappingsForNestedExpressionNodesAndKeepsUtf16Columns() {
        val source = "定义 𐐀变量 为 文本 = 「值」\n显示(\"😀\" + 𐐀变量)"
        val snapshot = SourceManager().register("src/unicode.hua", source)
        val result = HuaSourceCompiler.compile(snapshot)
        assertTrue(result.success, result.result.diagnostics.joinToString { it.message })

        val map = assertNotNull(result.result.sourceMap)
        val identifier = map.entries.single {
            it.originNodeIds.any { id -> id.contains("Name") }
        }
        assertEquals(1, identifier.originalLine)
        // The identifier on line two starts after ten UTF-16 code units, including
        // the two-code-unit emoji earlier on that line.
        assertEquals(10, identifier.originalColumn)
        assertTrue(map.entries.size >= 3)
        assertTrue(identifier.irNodeId.isNotBlank())
        assertTrue(identifier.originNodeIds.isNotEmpty())
    }

    @Test
    fun sourceMapEncodingUsesBase64VlqDeltas() {
        val entries = listOf(
            SourceMapEntry(0, 0, 0, 0, 0, "n1", listOf("ast:a")),
            SourceMapEntry(0, 5, 0, 0, 10, "n2", listOf("ast:b"))
        )
        assertEquals("AAAA,KAAU", SourceMapV3Encoder.encode(entries))
    }

    @Test
    fun sourceMapGenerationIsDeterministic() {
        val snapshot = SourceManager().register(
            "src/stable.hua",
            "定义 值 = 1 + 2\n显示(值)"
        )
        val first = HuaSourceCompiler.compile(snapshot).result.sourceMap
        val second = HuaSourceCompiler.compile(snapshot).result.sourceMap

        assertEquals(first?.mappings, second?.mappings)
        assertEquals(first?.toJson(), second?.toJson())
    }

    @Test
    fun compilationWithoutSnapshotDoesNotInventSourceMap() {
        val result = HuaCompiler.compile("显示(1)")
        assertTrue(result.success)
        assertEquals(null, result.sourceMap)
    }

    @Test
    fun oneHuaConditionalNodeMapsToMultipleGeneratedSegments() {
        val snapshot = SourceManager().register(
            "src/branch.hua",
            "如果 真：\n    显示(1)\n否则：\n    显示(2)"
        )
        val result = HuaSourceCompiler.compile(snapshot)
        assertTrue(result.success, result.result.diagnostics.joinToString { it.message })

        val branchMappings = assertNotNull(result.result.sourceMap).entries.filter {
            it.originNodeIds.any { id -> id.contains(":Conditional:") }
        }
        assertEquals(2, branchMappings.size)
        assertTrue(branchMappings[0].generatedLine < branchMappings[1].generatedLine)
        assertEquals(0, branchMappings[0].generatedColumn)
        assertTrue(branchMappings[1].generatedColumn > branchMappings[0].generatedColumn)
    }

    @Test
    fun generatedColumnsCountSupplementaryCharactersAsTwoUtf16Units() {
        val snapshot = SourceManager().register(
            "src/generated-unicode.hua",
            "定义 𐐀变量 为 文本 = 「值」\n显示(\"😀\" + 𐐀变量)"
        )
        val result = HuaSourceCompiler.compile(snapshot)
        assertTrue(result.success, result.result.diagnostics.joinToString { it.message })

        val map = assertNotNull(result.result.sourceMap)
        val identifier = map.entries.single {
            it.originNodeIds.any { id -> id.contains(":Name:") }
        }
        val generatedLine = result.result.javascript!!.lineSequence().elementAt(identifier.generatedLine)
        assertEquals(generatedLine.indexOf("𐐀变量"), identifier.generatedColumn)
    }


    @Test
    fun sourceMapJsonEscapesUnpairedSurrogatesAndPreservesValidPairs() {
        val malformed = "\uD800"
        val map = SourceMapV3(
            sources = listOf("src/$malformed.hua"),
            mappings = malformed,
            sourcesContent = listOf(malformed),
            entries = emptyList(),
            file = malformed,
            names = listOf(malformed, "valid-😀")
        )

        val json = map.toJson()

        assertFalse(json.contains(malformed))
        assertTrue(json.contains("\\ud800"))
        assertTrue(json.contains("valid-😀"))
    }

    @Test
    fun sourceMapEncodingResetsGeneratedColumnOnNewLines() {
        val entries = listOf(
            SourceMapEntry(0, 4, 0, 0, 0, "n1", listOf("ast:first")),
            SourceMapEntry(1, 2, 0, 1, 3, "n2", listOf("ast:second"))
        )
        assertEquals("IAAA;EACG", SourceMapV3Encoder.encode(entries))
    }

}
