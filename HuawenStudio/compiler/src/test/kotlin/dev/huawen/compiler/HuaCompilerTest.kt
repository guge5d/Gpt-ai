package dev.huawen.compiler

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class HuaCompilerTest {
    @Test fun compilesChineseVariableAndConditional() {
        val source = """
            定义 用户年龄 为 数字 = 18
            如果 用户年龄 大于等于 18：
                显示(「你已经成年」)
            否则：
                显示(「你还未成年」)
        """.trimIndent()
        val result = HuaCompiler.compile(source)
        assertTrue(result.success, result.diagnostics.joinToString { it.message })
        val js = assertNotNull(result.javascript)
        assertTrue(js.contains("let 用户年龄 = 18;"))
        assertTrue(js.contains("console.log(\"你已经成年\")"))
    }

    @Test fun rejectsUndefinedNames() {
        val result = HuaCompiler.compile("显示(未知变量)")
        assertFalse(result.success)
        assertEquals("HUA-S002", result.diagnostics.first().code)
    }

    @Test fun rejectsNonBooleanCondition() {
        val result = HuaCompiler.compile("如果 1：\n    显示(「不合法」)")
        assertFalse(result.success)
        assertEquals("HUA-S003", result.diagnostics.first().code)
    }

    @Test fun rejectsTabIndentation() {
        val result = HuaCompiler.compile("如果 真：\n\t显示(「不合法」)")
        assertFalse(result.success)
        assertEquals("HUA-L001", result.diagnostics.first().code)
    }

    @Test fun rejectsChainedComparisons() {
        val result = HuaCompiler.compile("定义 结果 = 1 < 2 < 3")
        assertFalse(result.success)
        assertEquals("HUA-P001", result.diagnostics.first().code)
    }

    @Test fun preservesTextAddition() {
        val result = HuaCompiler.compile("定义 名称 为 文本 = 「华文」 + 「工坊」")
        assertTrue(result.success, result.diagnostics.joinToString { it.message })
        assertTrue(result.javascript!!.contains("__huaAdd(\"华文\", \"工坊\")"))
    }

    @Test fun rejectsIncompatibleAddition() {
        val result = HuaCompiler.compile("定义 结果 = 1 + 「文本」")
        assertFalse(result.success)
        assertEquals("HUA-S003", result.diagnostics.first().code)
    }

    @Test fun usesCodePointAwareTextComparison() {
        val result = HuaCompiler.compile("定义 结果 为 布尔 = 「😀」 大于 「a」")
        assertTrue(result.success, result.diagnostics.joinToString { it.message })
        assertTrue(result.javascript!!.contains("__huaCompare"))
        assertTrue(result.javascript!!.contains("\"gt\""))
    }

    @Test fun emitsRuntimeGuards() {
        val result = HuaCompiler.compile("定义 结果 为 数字 = 8 / 2")
        assertTrue(result.success, result.diagnostics.joinToString { it.message })
        assertTrue(result.javascript!!.contains("__huaDiv(8, 2)"))
        assertTrue(result.javascript!!.contains("HUA-R001"))
    }

    @Test fun normalizesCanonicalEquivalentIdentifiers() {
        val result = HuaCompiler.compile("定义 e\u0301 = 1\n显示(é)")
        assertTrue(result.success, result.diagnostics.joinToString { it.message })
        assertTrue(result.javascript!!.contains("let é = 1;"))
        assertTrue(result.javascript!!.contains("console.log(é)"))
    }

    @Test fun rejectsCanonicallyEquivalentDuplicateIdentifiers() {
        val result = HuaCompiler.compile("定义 e\u0301 = 1\n定义 é = 2")
        assertFalse(result.success)
        assertEquals("HUA-S001", result.diagnostics.first().code)
    }

    @Test fun scansSupplementaryPlaneIdentifiers() {
        val identifier = "𐐀变量"
        val result = HuaCompiler.compile("定义 $identifier = 1\n显示($identifier)")
        assertTrue(result.success, result.diagnostics.joinToString { it.message })
        assertTrue(result.javascript!!.contains("let $identifier = 1;"))
    }

    @Test fun escapesControlCharactersInJavaScriptStrings() {
        val result = HuaCompiler.compile("显示(\"A\u0001B\u2028C\u2029D\")")
        assertTrue(result.success, result.diagnostics.joinToString { it.message })
        assertTrue(result.javascript!!.contains("\"A\\u0001B\\u2028C\\u2029D\""))
    }

    @Test fun countsColumnsByUnicodeCodePoint() {
        val result = HuaCompiler.compile("显示(𐐀变量 + 缺失)")
        assertFalse(result.success)
        val missing = result.diagnostics.first { it.message.contains("名称“缺失”未定义") }
        assertEquals(10, missing.span.column)
        assertEquals(10, missing.span.start)
    }

}
