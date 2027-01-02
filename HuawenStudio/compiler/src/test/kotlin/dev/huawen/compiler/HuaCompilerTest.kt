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
        assertTrue(result.javascript!!.contains("__hua_runtime_add(\"华文\", \"工坊\")"))
    }

    @Test fun rejectsIncompatibleAddition() {
        val result = HuaCompiler.compile("定义 结果 = 1 + 「文本」")
        assertFalse(result.success)
        assertEquals("HUA-S003", result.diagnostics.first().code)
    }

    @Test fun usesCodePointAwareTextComparison() {
        val result = HuaCompiler.compile("定义 结果 为 布尔 = 「😀」 大于 「a」")
        assertTrue(result.success, result.diagnostics.joinToString { it.message })
        assertTrue(result.javascript!!.contains("__hua_runtime_compare"))
        assertTrue(result.javascript!!.contains("\"gt\""))
    }

    @Test fun comparesTextByCodePointWithoutAllocatingArrays() {
        val result = HuaCompiler.compile("定义 结果 为 布尔 = 「😀a」 大于 「😀」")
        assertTrue(result.success, result.diagnostics.joinToString { it.message })
        val javascript = result.javascript!!
        assertTrue(javascript.contains("codePointAt(i)"), javascript)
        assertTrue(javascript.contains("codePointAt(j)"), javascript)
        assertTrue(javascript.contains("0xFFFF"), javascript)
        assertFalse(javascript.contains("Array.from"), javascript)
    }

    @Test fun isolatesCompilerRuntimeHelperNamesFromUserSymbols() {
        val source = """
            定义 __huaFinite = 1
            定义 __huaAdd = 2
            定义 __huaDiv = 3
            定义 __huaMod = 4
            定义 __huaCompare = 5
            定义 __hua_runtime_finite = 6
            定义 __hua_runtime_add = 7
            定义 __hua_runtime_div = 8
            定义 __hua_runtime_mod = 9
            定义 __hua_runtime_compare = 10
            定义 数值 = 4 * 2
            定义 文本值 = 「甲」 + 「乙」
            定义 除法 = 8 / 2
            定义 余数 = 8 % 3
            定义 比较 为 布尔 = 「😀a」 大于 「😀」
        """.trimIndent()
        val result = HuaCompiler.compile(source)
        assertTrue(result.success, result.diagnostics.joinToString { it.message })
        val javascript = result.javascript!!
        assertTrue(javascript.contains("let __huaFinite = 1;"), javascript)
        assertTrue(javascript.contains("let __hua_runtime_finite = 6;"), javascript)
        assertTrue(javascript.contains("const __hua_runtime_finite_ ="), javascript)
        assertTrue(javascript.contains("const __hua_runtime_add_ ="), javascript)
        assertTrue(javascript.contains("const __hua_runtime_div_ ="), javascript)
        assertTrue(javascript.contains("const __hua_runtime_mod_ ="), javascript)
        assertTrue(javascript.contains("const __hua_runtime_compare_ ="), javascript)
    }

    @Test fun protectsHostGlobalsFromUserVariableShadowing() {
        val result = HuaCompiler.compile(
            "定义 Number = 1\n定义 Error = 2\n定义 Array = 3\n定义 Math = 4\n" +
                "定义 console = 5\n定义 结果 = 8 / 2\n显示(结果)"
        )
        assertTrue(result.success, result.diagnostics.joinToString { it.message })
        val javascript = result.javascript!!
        assertFalse(javascript.contains("let Number ="), javascript)
        assertFalse(javascript.contains("let Error ="), javascript)
        assertFalse(javascript.contains("let Array ="), javascript)
        assertFalse(javascript.contains("let Math ="), javascript)
        assertFalse(javascript.contains("let console ="), javascript)
        assertTrue(javascript.contains("Number.isFinite"), javascript)
        assertTrue(javascript.contains("new Error("), javascript)
        assertTrue(javascript.contains("console.log("), javascript)
    }

    @Test fun emitsRuntimeGuards() {
        val result = HuaCompiler.compile("定义 结果 为 数字 = 8 / 2")
        assertTrue(result.success, result.diagnostics.joinToString { it.message })
        assertTrue(result.javascript!!.contains("__hua_runtime_div(8 / 2)"))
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

    @Test fun compilesThroughTypedIrAndPreservesSymbolIdentity() {
        val result = HuaCompiler.compile("定义 年龄 为 数字 = 18\n显示(年龄)")
        assertTrue(result.success, result.diagnostics.joinToString { it.message })
        val ir = assertNotNull(result.ir)
        assertEquals("hua-ir-1", ir.irVersion)
        assertEquals(1, ir.symbols.size)
        assertEquals("年龄", ir.symbols.single().nameOriginal)
        assertEquals("年龄", ir.symbols.single().nameNormalized)
        assertTrue(HuaIrValidator.validate(ir).valid)
        assertTrue(result.javascript!!.contains("let 年龄 = 18;"))
        assertTrue(result.javascript!!.contains("console.log(年龄)"))
    }

    @Test fun typedIrKeepsConditionalBranchScopesSeparate() {
        val result = HuaCompiler.compile("如果 真：\n    定义 甲 = 1\n否则：\n    定义 乙 = 2")
        assertTrue(result.success, result.diagnostics.joinToString { it.message })
        val symbols = assertNotNull(result.ir).symbols
        assertEquals(2, symbols.size)
        assertFalse(symbols[0].scopeId == symbols[1].scopeId)
        assertTrue(symbols.all { it.scopeId != "scope:module" })
    }

    @Test fun irValidatorRejectsDanglingSymbolReferences() {
        val span = SourceSpan(0, 1, 1, 1)
        val dangling = HuaIrIdentifier("n1", span, HuaIrType.NUMBER, "missing-symbol")
        val statement = HuaIrExpressionStatement("n2", span, HuaIrType.VOID, dangling)
        val module = HuaIrModule("hua-ir-1", "test", null, listOf(statement), emptyList(), emptyList())
        val validation = HuaIrValidator.validate(module)
        assertFalse(validation.valid)
        assertEquals("HUA-IR002", validation.diagnostics.first().code)
    }

    @Test fun irValidatorRejectsUnknownIrVersions() {
        val module = HuaIrModule("hua-ir-999", "test", null, emptyList(), emptyList(), emptyList())
        val validation = HuaIrValidator.validate(module)
        assertFalse(validation.valid)
        assertEquals("HUA-IR000", validation.diagnostics.first().code)
    }

    @Test fun irValidatorRejectsDuplicateNamesWithinTheSameScope() {
        val span = SourceSpan(0, 1, 1, 1)
        val symbols = listOf(
            HuaIrSymbol("s1", "数量", "数量", "variable", HuaIrType.NUMBER, HuaIrType.NUMBER, "scope:module", true, span),
            HuaIrSymbol("s2", "数量", "数量", "variable", HuaIrType.NUMBER, HuaIrType.NUMBER, "scope:module", true, span)
        )
        val module = HuaIrModule("hua-ir-1", "test", null, emptyList(), symbols, emptyList())
        val validation = HuaIrValidator.validate(module)
        assertFalse(validation.valid)
        assertTrue(validation.diagnostics.any { it.code == "HUA-IR011" })
    }

    @Test fun irValidatorAllowsSameNameInDifferentScopes() {
        val span = SourceSpan(0, 1, 1, 1)
        val symbols = listOf(
            HuaIrSymbol("s1", "数量", "数量", "variable", HuaIrType.NUMBER, HuaIrType.NUMBER, "scope:then", true, span),
            HuaIrSymbol("s2", "数量", "数量", "variable", HuaIrType.NUMBER, HuaIrType.NUMBER, "scope:else", true, span)
        )
        val module = HuaIrModule("hua-ir-1", "test", null, emptyList(), symbols, emptyList())
        assertTrue(HuaIrValidator.validate(module).valid)
    }

    @Test fun irValidatorRequiresVoidTypesForStatementNodes() {
        val span = SourceSpan(0, 1, 1, 1)
        val literal = HuaIrLiteral("literal", span, HuaIrType.BOOLEAN, true)
        val nodes = listOf<HuaIrStatement>(
            HuaIrExpressionStatement("expression", span, HuaIrType.NUMBER, literal),
            HuaIrIf("if", span, HuaIrType.NUMBER, literal, emptyList(), emptyList())
        )
        val module = HuaIrModule("hua-ir-1", "test", null, nodes, emptyList(), emptyList())
        val validation = HuaIrValidator.validate(module)
        assertFalse(validation.valid)
        assertEquals(2, validation.diagnostics.count { it.code == "HUA-IR010" })
    }

    @Test fun irValidatorBoundsExternalMetadataAndOriginMappings() {
        val span = SourceSpan(0, 1, 1, 1)
        val oversizedSymbol = HuaIrSymbol(
            "s1", "x".repeat(HuaCompilerLimits.MAX_IR_METADATA_STRING_CHARS + 1), "x",
            "variable", HuaIrType.NUMBER, HuaIrType.NUMBER, "scope:module", true, span
        )
        val symbolModule = HuaIrModule("hua-ir-1", "test", null, emptyList(), listOf(oversizedSymbol), emptyList())
        assertEquals("HUA-IR004", HuaIrValidator.validate(symbolModule).diagnostics.first().code)

        val originNode = HuaIrLiteral(
            "literal", span, HuaIrType.NUMBER, 1.0,
            List(HuaCompilerLimits.MAX_IR_ORIGIN_NODE_IDS + 1) { "origin-$it" }
        )
        val originModule = HuaIrModule(
            "hua-ir-1", "test", null,
            listOf(HuaIrExpressionStatement("statement", span, HuaIrType.VOID, originNode)),
            emptyList(), emptyList()
        )
        assertEquals("HUA-IR004", HuaIrValidator.validate(originModule).diagnostics.first().code)
    }

    @Test fun rejectsEveryReservedWordAsADeclarationName() {
        for (reserved in HuaReservedWords.all) {
            val result = HuaCompiler.compile("定义 $reserved = 1")
            assertFalse(result.success, "保留字不应作为变量名：$reserved")
            assertEquals("HUA-P001", result.diagnostics.first().code, reserved)
        }
    }

    @Test fun reservedWordsAreNotIdentifiersButBooleanAndNullLiteralsRemainValid() {
        val invalid = HuaCompiler.compile("显示(如果)")
        assertFalse(invalid.success)
        assertEquals("HUA-P001", invalid.diagnostics.first().code)

        val valid = HuaCompiler.compile("显示(真)\n显示(假)\n显示(空)")
        assertTrue(valid.success, valid.diagnostics.joinToString { it.message })
    }

    @Test fun mapsJavaScriptReservedIdentifiersToSafeTargetNames() {
        val result = HuaCompiler.compile("定义 class = 1\n显示(class)")
        assertTrue(result.success, result.diagnostics.joinToString { it.message })
        val js = result.javascript!!
        assertFalse(js.contains("let class ="))
        val declaration = js.lines().first { it.startsWith("let __hua_reserved_") }
        val generatedName = declaration.substringAfter("let ").substringBefore(" =")
        assertTrue(js.contains("console.log($generatedName)"), js)
    }

    @Test fun enforcesSourceAndAstComplexityBudgets() {
        val tooLarge = HuaCompiler.compile(" ".repeat(HuaCompilerLimits.MAX_SOURCE_CHARS + 1))
        assertFalse(tooLarge.success)
        assertEquals("HUA-L004", tooLarge.diagnostics.first().code)

        val deepExpression = "显示(" + "1+".repeat(HuaCompilerLimits.MAX_AST_DEPTH + 2) + "1)"
        val tooDeep = HuaCompiler.compile(deepExpression)
        assertFalse(tooDeep.success)
        assertEquals("HUA-P004", tooDeep.diagnostics.first().code)

        val tooNested = HuaCompiler.compile("显示(" + "!".repeat(HuaCompilerLimits.MAX_NESTING_DEPTH + 2) + "真)")
        assertFalse(tooNested.success)
        assertEquals("HUA-P004", tooNested.diagnostics.first().code)

        val hugeLiteral = "显示(\"" + "x".repeat(HuaCompilerLimits.MAX_STRING_LITERAL_CHARS + 1) + "\")"
        val tooLong = HuaCompiler.compile(hugeLiteral)
        assertFalse(tooLong.success)
        assertEquals("HUA-L004", tooLong.diagnostics.first().code)

        val tokenFlood = "1\n".repeat(HuaCompilerLimits.MAX_TOKENS / 2 + 2)
        val tooManyTokens = HuaCompiler.compile(tokenFlood)
        assertFalse(tooManyTokens.success)
        assertEquals("HUA-L004", tooManyTokens.diagnostics.first().code)
    }

    @Test
    fun capsDiagnosticsForDenseInvalidCharacterFlood() {
        val source = "§".repeat(HuaCompilerLimits.MAX_DIAGNOSTICS + 500)
        val result = HuaCompiler.compile(source)

        assertFalse(result.success)
        assertEquals(HuaCompilerLimits.MAX_DIAGNOSTICS, result.diagnostics.size)
        assertEquals("HUA-L004", result.diagnostics.last().code)
    }

    @Test
    fun capsDiagnosticsForRepeatedInvalidStringEscapes() {
        val source = "显示(\"" + "\\q".repeat(HuaCompilerLimits.MAX_DIAGNOSTICS + 500) + "\")"
        val result = HuaCompiler.compile(source)

        assertFalse(result.success)
        assertEquals(HuaCompilerLimits.MAX_DIAGNOSTICS, result.diagnostics.size)
        assertEquals("HUA-L004", result.diagnostics.last().code)
    }

    @Test fun countsColumnsByUnicodeCodePoint() {
        val result = HuaCompiler.compile("显示(𐐀变量 + 缺失)")
        assertFalse(result.success)
        val missing = result.diagnostics.first { it.message.contains("名称“缺失”未定义") }
        assertEquals(10, missing.span.column)
        assertEquals(10, missing.span.start)
    }


    @Test fun rejectsPathologicalBlankLineFloodBeforeSplitting() {
        for (separator in listOf("\n", "\r")) {
            val source = separator.repeat(HuaCompilerLimits.MAX_LINES)
            val result = HuaCompiler.compile(source)
            assertFalse(result.success)
            assertEquals("HUA-L004", result.diagnostics.first().code)
        }
    }

    @Test fun reportsCorrectLineAfterCrLfAndCrBoundaries() {
        for (source in listOf("定义 名称 = 1\r\n显示(缺失)", "定义 名称 = 1\r显示(缺失)")) {
            val result = HuaCompiler.compile(source)
            assertFalse(result.success)
            val diagnostic = result.diagnostics.single { it.code == "HUA-S002" }
            assertEquals(2, diagnostic.span.line)
            assertEquals(4, diagnostic.span.column)
        }
    }


    @Test fun rejectsInvisibleJoinControlsInsideIdentifiers() {
        for (control in listOf('\u200C', '\u200D')) {
            val result = HuaCompiler.compile("定义 用户${control}名称 = 1")
            assertFalse(result.success, "不可见连接控制符不得进入标识符")
            assertEquals("HUA-L002", result.diagnostics.first().code)
        }
    }


    @Test fun rejectsUnpairedUtf16SurrogatesInDirectCompilerApi() {
        val source = "显示(\"" + '\uD800' + "\")"
        val result = HuaCompiler.compile(source)
        assertFalse(result.success)
        assertEquals("HUA-L002", result.diagnostics.first().code)
        assertEquals(5, result.diagnostics.first().span.column)
    }

    @Test fun rejectsOversizedIrRootAndSymbolCollectionsBeforeCopying() {
        val span = SourceSpan(0, 0, 1, 1)
        val tooManyRoots = HuaIrModule(
            "hua-ir-1",
            "test",
            null,
            List(HuaCompilerLimits.MAX_AST_NODES + 1) { index ->
                HuaIrExpressionStatement(
                    "root-$index",
                    span,
                    HuaIrType.VOID,
                    HuaIrLiteral("literal-$index", span, HuaIrType.NUMBER, 1.0)
                )
            },
            emptyList(),
            emptyList()
        )
        val rootValidation = HuaIrValidator.validate(tooManyRoots)
        assertFalse(rootValidation.valid)
        assertEquals("HUA-IR004", rootValidation.diagnostics.first().code)

        val tooManySymbols = HuaIrModule(
            "hua-ir-1",
            "test",
            null,
            emptyList(),
            List(HuaCompilerLimits.MAX_AST_NODES + 1) { index ->
                HuaIrSymbol(
                    "symbol-$index", "name-$index", "name-$index", "variable",
                    HuaIrType.NUMBER, HuaIrType.NUMBER, "scope:module", true, span
                )
            },
            emptyList()
        )
        val symbolValidation = HuaIrValidator.validate(tooManySymbols)
        assertFalse(symbolValidation.valid)
        assertEquals("HUA-IR004", symbolValidation.diagnostics.first().code)
    }

    @Test fun rejectsOversizedNestedIrFanOutBeforeQueueingAllChildren() {
        val span = SourceSpan(0, 0, 1, 1)
        val call = HuaIrCall(
            "call-root",
            span,
            HuaIrType.VOID,
            "external",
            List(HuaCompilerLimits.MAX_AST_NODES + 1) { index ->
                HuaIrLiteral("argument-$index", span, HuaIrType.NUMBER, index.toDouble())
            }
        )
        val module = HuaIrModule(
            "hua-ir-1",
            "test",
            null,
            listOf(HuaIrExpressionStatement("statement-root", span, HuaIrType.VOID, call)),
            emptyList(),
            emptyList()
        )
        val validation = HuaIrValidator.validate(module)
        assertFalse(validation.valid)
        assertEquals("HUA-IR004", validation.diagnostics.first().code)
    }


    @Test
    fun denseLongLineKeepsUnicodeDiagnosticColumnsWithoutRepeatedPrefixScans() {
        val prefix = "定义 𐐀变量 = " + List(5000) { "1" }.joinToString(" + ")
        val source = "$prefix @"
        val result = HuaCompiler.compile(source)

        assertFalse(result.success)
        val diagnostic = result.diagnostics.single { it.code == "HUA-L002" }
        assertEquals(source.codePointCount(0, prefix.length + 1) + 1, diagnostic.span.column)
    }

    @Test
    fun rejectsCyclicExternalIrObjectGraphsWithoutExhaustingNodeBudget() {
        val span = SourceSpan(0, 0, 1, 1)
        val cyclicArguments = mutableListOf<HuaIrExpression>()
        val cyclicCall = HuaIrCall(
            "cyclic-call", span, HuaIrType.VOID, "external", cyclicArguments
        )
        cyclicArguments += cyclicCall
        val callModule = HuaIrModule(
            "hua-ir-1", "test", null,
            listOf(HuaIrExpressionStatement("call-statement", span, HuaIrType.VOID, cyclicCall)),
            emptyList(), emptyList()
        )
        val callValidation = HuaIrValidator.validate(callModule)
        assertFalse(callValidation.valid)
        assertTrue(callValidation.diagnostics.any { it.code == "HUA-IR001" })
        assertFalse(callValidation.diagnostics.any { it.code == "HUA-IR004" })

        val cyclicBranch = mutableListOf<HuaIrStatement>()
        val cyclicIf = HuaIrIf(
            "cyclic-if", span, HuaIrType.VOID,
            HuaIrLiteral("condition", span, HuaIrType.BOOLEAN, true),
            cyclicBranch, emptyList()
        )
        cyclicBranch += cyclicIf
        val ifModule = HuaIrModule(
            "hua-ir-1", "test", null, listOf(cyclicIf), emptyList(), emptyList()
        )
        val ifValidation = HuaIrValidator.validate(ifModule)
        assertFalse(ifValidation.valid)
        assertTrue(ifValidation.diagnostics.any { it.code == "HUA-IR001" })
        assertFalse(ifValidation.diagnostics.any { it.code == "HUA-IR004" })
    }
    @Test
    fun irValidatorRejectsVariableDeclarationsWithDanglingSymbolReferences() {
        val span = SourceSpan(0, 1, 1, 1)
        val declaration = HuaIrVariableDeclaration(
            "declaration",
            span,
            HuaIrType.VOID,
            "missing-symbol",
            HuaIrLiteral("initializer", span, HuaIrType.NUMBER, 7)
        )
        val module = HuaIrModule(
            "hua-ir-1", "test", null, listOf(declaration), emptyList(), emptyList()
        )

        val validation = HuaIrValidator.validate(module)

        assertFalse(validation.valid)
        assertTrue(validation.diagnostics.any {
            it.code == "HUA-IR002" && it.nodeId == "declaration"
        })
    }

    @Test
    fun irValidatorRejectsUnsafeCallTargetCodeInjection() {
        val span = SourceSpan(0, 1, 1, 1)
        val call = HuaIrCall(
            "unsafe-call",
            span,
            HuaIrType.NULL,
            "external; globalThis.compromised = true //",
            emptyList()
        )
        val module = HuaIrModule(
            "hua-ir-1",
            "test",
            null,
            listOf(HuaIrExpressionStatement("call-statement", span, HuaIrType.VOID, call)),
            emptyList(),
            emptyList()
        )

        val validation = HuaIrValidator.validate(module)

        assertFalse(validation.valid)
        assertTrue(validation.diagnostics.any {
            it.code == "HUA-IR005" && it.nodeId == "unsafe-call"
        })
    }

    @Test
    fun irValidatorRejectsUnimplementedAndHostGlobalCallTargets() {
        val span = SourceSpan(0, 1, 1, 1)
        val blockedNames = listOf("Function", "fetch", "require", "setTimeout", "globalThis")
        blockedNames.forEachIndexed { index, name ->
            val call = HuaIrCall(
                "blocked-call-$index",
                span,
                HuaIrType.NULL,
                name,
                emptyList()
            )
            val module = HuaIrModule(
                "hua-ir-1",
                "test",
                null,
                listOf(HuaIrExpressionStatement("statement-$index", span, HuaIrType.VOID, call)),
                emptyList(),
                emptyList()
            )

            val validation = HuaIrValidator.validate(module)

            assertFalse(validation.valid, "call target $name must not pass the current IR allowlist")
            assertTrue(validation.diagnostics.any {
                it.code == "HUA-IR005" && it.nodeId == "blocked-call-$index"
            })
        }
    }

    @Test
    fun includesLineAndEofTokensInTheLexerBudget() {
        val prefix = "定义 甲 = 1\n".repeat(39_999)
        val source = prefix + "显示(1) @"
        val result = HuaCompiler.compile(source)

        assertFalse(result.success)
        assertTrue(result.diagnostics.any { it.code == "HUA-L004" }, result.diagnostics.takeLast(3).toString())
    }


    @Test
    fun irValidatorRejectsUnsafeSymbolNamesBeforeCodeGeneration() {
        val span = SourceSpan(0, 1, 1, 1)
        val maliciousName = "safe; globalThis.compromised = true; //"
        val symbol = HuaIrSymbol(
            "symbol-1",
            maliciousName,
            maliciousName,
            "variable",
            HuaIrType.NUMBER,
            HuaIrType.NUMBER,
            "scope:module",
            true,
            span
        )
        val declaration = HuaIrVariableDeclaration(
            "declaration",
            span,
            HuaIrType.VOID,
            symbol.symbolId,
            HuaIrLiteral("initializer", span, HuaIrType.NUMBER, 1.0)
        )
        val module = HuaIrModule(
            "hua-ir-1", "test", null, listOf(declaration), listOf(symbol), emptyList()
        )

        val validation = HuaIrValidator.validate(module)

        assertFalse(validation.valid)
        assertTrue(validation.diagnostics.any {
            it.code == "HUA-IR006" && it.nodeId == null
        })
    }

    @Test
    fun irValidatorRejectsUnsafeUnaryOperatorInjection() {
        val span = SourceSpan(0, 1, 1, 1)
        val unary = HuaIrUnary(
            "unsafe-unary",
            span,
            HuaIrType.NUMBER,
            "); globalThis.compromised = true; (",
            HuaIrLiteral("operand", span, HuaIrType.NUMBER, 1.0)
        )
        val module = HuaIrModule(
            "hua-ir-1",
            "test",
            null,
            listOf(HuaIrExpressionStatement("statement", span, HuaIrType.VOID, unary)),
            emptyList(),
            emptyList()
        )

        val validation = HuaIrValidator.validate(module)

        assertFalse(validation.valid)
        assertTrue(validation.diagnostics.any {
            it.code == "HUA-IR007" && it.nodeId == "unsafe-unary"
        })
    }

    @Test
    fun irValidatorRejectsMalformedLiteralPayloadsBeforeCodeGeneration() {
        val span = SourceSpan(0, 1, 1, 1)
        val maliciousBoolean = HuaIrLiteral(
            "malicious-boolean",
            span,
            HuaIrType.BOOLEAN,
            "true); globalThis.compromised = true; ("
        )
        val nonFiniteNumber = HuaIrLiteral(
            "non-finite-number",
            span,
            HuaIrType.NUMBER,
            Double.NaN
        )
        val unsupportedAny = HuaIrLiteral(
            "unsupported-any",
            span,
            HuaIrType.ANY,
            "globalThis.compromised = true"
        )
        val module = HuaIrModule(
            "hua-ir-1",
            "test",
            null,
            listOf(
                HuaIrExpressionStatement("boolean-statement", span, HuaIrType.VOID, maliciousBoolean),
                HuaIrExpressionStatement("number-statement", span, HuaIrType.VOID, nonFiniteNumber),
                HuaIrExpressionStatement("any-statement", span, HuaIrType.VOID, unsupportedAny)
            ),
            emptyList(),
            emptyList()
        )

        val validation = HuaIrValidator.validate(module)

        assertFalse(validation.valid)
        assertEquals(
            setOf("malicious-boolean", "non-finite-number", "unsupported-any"),
            validation.diagnostics.filter { it.code == "HUA-IR009" }.mapNotNull { it.nodeId }.toSet()
        )
    }

    @Test
    fun irValidatorRejectsExpressionTypesThatContradictTheirSemantics() {
        val span = SourceSpan(0, 1, 1, 1)
        val symbol = HuaIrSymbol(
            "number-symbol",
            "数值",
            "数值",
            "variable",
            HuaIrType.NUMBER,
            HuaIrType.NUMBER,
            "scope:module",
            true,
            span
        )
        val mismatchedIdentifier = HuaIrIdentifier(
            "wrong-identifier-type", span, HuaIrType.TEXT, symbol.symbolId
        )
        val mismatchedUnary = HuaIrUnary(
            "wrong-unary-result", span, HuaIrType.TEXT, "-", 
            HuaIrLiteral("unary-operand", span, HuaIrType.NUMBER, 1.0)
        )
        val mismatchedBinary = HuaIrBinary(
            "wrong-binary-result", span, HuaIrType.NUMBER, "等于",
            HuaIrLiteral("binary-left", span, HuaIrType.NUMBER, 1.0),
            HuaIrLiteral("binary-right", span, HuaIrType.NUMBER, 1.0)
        )
        val mismatchedCall = HuaIrCall(
            "wrong-call-result", span, HuaIrType.NUMBER, "显示", emptyList()
        )
        val module = HuaIrModule(
            "hua-ir-1",
            "test",
            null,
            listOf(
                HuaIrExpressionStatement("identifier-statement", span, HuaIrType.VOID, mismatchedIdentifier),
                HuaIrExpressionStatement("unary-statement", span, HuaIrType.VOID, mismatchedUnary),
                HuaIrExpressionStatement("binary-statement", span, HuaIrType.VOID, mismatchedBinary),
                HuaIrExpressionStatement("call-statement", span, HuaIrType.VOID, mismatchedCall)
            ),
            listOf(symbol),
            emptyList()
        )

        val validation = HuaIrValidator.validate(module)

        assertFalse(validation.valid)
        assertEquals(
            setOf(
                "wrong-identifier-type",
                "wrong-unary-result",
                "wrong-binary-result",
                "wrong-call-result"
            ),
            validation.diagnostics.filter { it.code == "HUA-IR010" }
                .mapNotNull { it.nodeId }.toSet()
        )
    }

    @Test
    fun irValidatorRejectsOperandConditionAndInitializerTypeMismatches() {
        val span = SourceSpan(0, 1, 1, 1)
        fun symbol(id: String, declared: HuaIrType, inferred: HuaIrType) = HuaIrSymbol(
            id, "变量$id", "变量$id", "variable", declared, inferred,
            "scope:module", true, span
        )

        val badUnary = HuaIrUnary(
            "bad-unary-operand", span, HuaIrType.NUMBER, "-",
            HuaIrLiteral("unary-text", span, HuaIrType.TEXT, "不是数字")
        )
        val badSubtraction = HuaIrBinary(
            "bad-subtraction-operands", span, HuaIrType.NUMBER, "-",
            HuaIrLiteral("subtract-left", span, HuaIrType.TEXT, "甲"),
            HuaIrLiteral("subtract-right", span, HuaIrType.TEXT, "乙")
        )
        val badLogical = HuaIrBinary(
            "bad-logical-operands", span, HuaIrType.BOOLEAN, "且",
            HuaIrLiteral("logical-left", span, HuaIrType.NUMBER, 1.0),
            HuaIrLiteral("logical-right", span, HuaIrType.NUMBER, 0.0)
        )
        val badCondition = HuaIrIf(
            "bad-if-condition", span, HuaIrType.VOID,
            HuaIrLiteral("numeric-condition", span, HuaIrType.NUMBER, 1.0),
            emptyList(), emptyList()
        )
        val badInitializer = HuaIrVariableDeclaration(
            "bad-initializer-type", span, HuaIrType.VOID, "number-symbol",
            HuaIrLiteral("text-initializer", span, HuaIrType.TEXT, "错误类型")
        )
        val module = HuaIrModule(
            "hua-ir-1", "test", null,
            listOf(
                HuaIrExpressionStatement("unary-statement", span, HuaIrType.VOID, badUnary),
                HuaIrExpressionStatement("subtract-statement", span, HuaIrType.VOID, badSubtraction),
                HuaIrExpressionStatement("logical-statement", span, HuaIrType.VOID, badLogical),
                badCondition,
                badInitializer
            ),
            listOf(symbol("number-symbol", HuaIrType.NUMBER, HuaIrType.NUMBER)),
            emptyList()
        )

        val validation = HuaIrValidator.validate(module)

        assertFalse(validation.valid)
        assertEquals(
            setOf(
                "bad-unary-operand",
                "bad-subtraction-operands",
                "bad-logical-operands",
                "bad-if-condition",
                "bad-initializer-type"
            ),
            validation.diagnostics.filter { it.code == "HUA-IR010" }
                .mapNotNull { it.nodeId }.toSet()
        )
    }

    @Test
    fun irValidatorRejectsUnsupportedBinaryOperators() {
        val span = SourceSpan(0, 1, 1, 1)
        val binary = HuaIrBinary(
            "unsupported-binary",
            span,
            HuaIrType.NUMBER,
            "power-with-unimplemented-semantics",
            HuaIrLiteral("left", span, HuaIrType.NUMBER, 2.0),
            HuaIrLiteral("right", span, HuaIrType.NUMBER, 8.0)
        )
        val module = HuaIrModule(
            "hua-ir-1",
            "test",
            null,
            listOf(HuaIrExpressionStatement("statement", span, HuaIrType.VOID, binary)),
            emptyList(),
            emptyList()
        )

        val validation = HuaIrValidator.validate(module)

        assertFalse(validation.valid)
        assertTrue(validation.diagnostics.any {
            it.code == "HUA-IR008" && it.nodeId == "unsupported-binary"
        })
    }

}
