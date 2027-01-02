package dev.huawen.compiler

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.PrintStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HuaCompilerCliTest {
    @TempDir
    lateinit var tempDir: Path

    @Test
    fun refusesJavascriptOutputThatAliasesTheInputFile() {
        val input = tempDir.resolve("main.hua")
        val original = "显示(「保留原文件」)"
        Files.writeString(input, original, StandardCharsets.UTF_8)
        val errors = ByteArrayOutputStream()

        val exitCode = HuaCompilerCli.run(
            arrayOf(input.toString(), input.toString()),
            PrintStream(ByteArrayOutputStream()),
            PrintStream(errors)
        )

        assertEquals(2, exitCode)
        assertEquals(original, Files.readString(input, StandardCharsets.UTF_8))
        assertTrue(errors.toString(StandardCharsets.UTF_8).contains("拒绝覆盖源文件"))
    }

    @Test
    fun refusesSourceMapOutputThatAliasesTheInputFile() {
        val input = tempDir.resolve("main.js.map")
        val original = "显示(「map collision」)"
        val output = tempDir.resolve("main.js")
        Files.writeString(input, original, StandardCharsets.UTF_8)
        val errors = ByteArrayOutputStream()

        val exitCode = HuaCompilerCli.run(
            arrayOf(input.toString(), output.toString()),
            PrintStream(ByteArrayOutputStream()),
            PrintStream(errors)
        )

        assertEquals(2, exitCode)
        assertEquals(original, Files.readString(input, StandardCharsets.UTF_8))
        assertFalse(Files.exists(output))
        assertTrue(errors.toString(StandardCharsets.UTF_8).contains("拒绝覆盖源文件"))
    }

    @Test
    fun refusesSymlinkAndHardlinkOutputsThatAliasTheInputFile() {
        val input = tempDir.resolve("main.hua")
        val original = "显示(「原文件必须保留」)"
        Files.writeString(input, original, StandardCharsets.UTF_8)

        val symlink = runCatching {
            Files.createSymbolicLink(tempDir.resolve("symlink.js"), input)
        }.getOrNull()
        val hardlink = runCatching {
            Files.createLink(tempDir.resolve("hardlink.js"), input)
        }.getOrNull()
        assumeTrue(symlink != null || hardlink != null, "当前文件系统不支持链接测试")

        fun assertRefused(alias: Path) {
            val errors = ByteArrayOutputStream()
            val exitCode = HuaCompilerCli.run(
                arrayOf(input.toString(), alias.toString()),
                PrintStream(ByteArrayOutputStream()),
                PrintStream(errors)
            )
            assertEquals(2, exitCode)
            assertEquals(original, Files.readString(input, StandardCharsets.UTF_8))
            assertTrue(errors.toString(StandardCharsets.UTF_8).contains("拒绝覆盖源文件"))
        }

        symlink?.let(::assertRefused)
        hardlink?.let(::assertRefused)
    }

    @Test
    fun rejectsOversizedSourceBeforeUnboundedAllocation() {
        val input = tempDir.resolve("oversized.hua")
        val output = tempDir.resolve("oversized.js")
        Files.write(input, ByteArray(HuaCompilerLimits.MAX_SOURCE_BYTES + 1) { 0x20 })
        val errors = ByteArrayOutputStream()

        val exitCode = HuaCompilerCli.run(
            arrayOf(input.toString(), output.toString()),
            PrintStream(ByteArrayOutputStream()),
            PrintStream(errors)
        )

        assertEquals(1, exitCode)
        assertFalse(Files.exists(output))
        assertTrue(errors.toString(StandardCharsets.UTF_8).contains("HUA-L004"))
    }

    @Test
    fun rejectsMalformedUtf8InsteadOfReplacingInvalidBytes() {
        val input = tempDir.resolve("invalid.hua")
        val output = tempDir.resolve("out.js")
        Files.write(input, byteArrayOf(0xC3.toByte(), 0x28))
        val errors = ByteArrayOutputStream()

        val exitCode = HuaCompilerCli.run(
            arrayOf(input.toString(), output.toString()),
            PrintStream(ByteArrayOutputStream()),
            PrintStream(errors)
        )

        assertEquals(1, exitCode)
        assertFalse(Files.exists(output))
        assertTrue(errors.toString(StandardCharsets.UTF_8).contains("HUA-L002"))
    }

    @Test
    fun cleansFirstTempWhenSecondTempCreationFails() {
        var creations = 0
        val failure = runCatching {
            HuaCompilerCli.writeArtifactsWithRollback(
                tempDir.resolve("bundle.js.map"),
                "new-map".toByteArray(StandardCharsets.UTF_8),
                tempDir.resolve("bundle.js"),
                "new-js".toByteArray(StandardCharsets.UTF_8),
                createTemp = { directory, prefix, suffix ->
                    creations++
                    if (creations == 2) throw IOException("injected second temp creation failure")
                    Files.createTempFile(directory, prefix, suffix)
                }
            )
        }.exceptionOrNull()

        assertTrue(failure is IOException)
        assertEquals(0L, Files.list(tempDir).use { it.count() })
    }

    @Test
    fun rollsBackBothArtifactsWhenSecondAtomicMoveFails() {
        val map = tempDir.resolve("bundle.js.map")
        val javascript = tempDir.resolve("bundle.js")
        Files.writeString(map, "old-map", StandardCharsets.UTF_8)
        Files.writeString(javascript, "old-js", StandardCharsets.UTF_8)
        var moves = 0

        val failure = runCatching {
            HuaCompilerCli.writeArtifactsWithRollback(
                map,
                "new-map".toByteArray(StandardCharsets.UTF_8),
                javascript,
                "new-js".toByteArray(StandardCharsets.UTF_8),
                move = { source, target ->
                    moves++
                    if (moves == 2) throw IOException("injected second move failure")
                    Files.move(
                        source,
                        target,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING
                    )
                }
            )
        }.exceptionOrNull()

        assertTrue(failure is IOException)
        assertEquals("old-map", Files.readString(map, StandardCharsets.UTF_8))
        assertEquals("old-js", Files.readString(javascript, StandardCharsets.UTF_8))
    }

    @Test
    fun writesMapSourcesRelativeToMapDirectoryWhenOutputIsElsewhere() {
        val sourceDirectory = Files.createDirectories(tempDir.resolve("src"))
        val outputDirectory = Files.createDirectories(tempDir.resolve("build"))
        val input = sourceDirectory.resolve("main.hua")
        val output = outputDirectory.resolve("bundle.js")
        Files.writeString(input, "显示(「路径正确」)", StandardCharsets.UTF_8)

        val exitCode = HuaCompilerCli.run(
            arrayOf(input.toString(), output.toString()),
            PrintStream(ByteArrayOutputStream()),
            PrintStream(ByteArrayOutputStream())
        )

        assertEquals(0, exitCode)
        assertTrue(Files.exists(output))
        val map = Files.readString(output.resolveSibling("bundle.js.map"), StandardCharsets.UTF_8)
        assertTrue(map.contains("\"sources\":[\"../src/main.hua\"]"), map)
        assertTrue(map.contains("\"sourcesContent\":[null]"), map)
        assertTrue(Files.readString(output, StandardCharsets.UTF_8).contains("sourceMappingURL=bundle.js.map"))
    }

    @Test
    fun includesSourceContentOnlyWhenExplicitlyRequested() {
        val input = tempDir.resolve("private.hua")
        val output = tempDir.resolve("private.js")
        assertTrue(map.contains("\"sourcesContent\":[\"显示(「source secret」)\"]"), map)

        val exitCode = HuaCompilerCli.run(
            arrayOf(input.toString(), output.toString(), "--include-sources-content"),
            PrintStream(ByteArrayOutputStream()),
            PrintStream(ByteArrayOutputStream())
        )

        assertEquals(0, exitCode)
        val map = Files.readString(output.resolveSibling("private.js.map"), StandardCharsets.UTF_8)
        assertTrue(map.contains("\"sourcesContent\":[\"显示(「source secret」)\"]"), map)
    }


    @Test
    fun attemptsJavascriptRollbackEvenWhenMapRollbackFails() {
        val map = tempDir.resolve("bundle.js.map")
        val javascript = tempDir.resolve("bundle.js")
        Files.writeString(map, "old-map", StandardCharsets.UTF_8)
        Files.writeString(javascript, "old-js", StandardCharsets.UTF_8)
        var moves = 0
        var restores = 0

        val failure = runCatching {
            HuaCompilerCli.writeArtifactsWithRollback(
                map,
                "new-map".toByteArray(StandardCharsets.UTF_8),
                javascript,
                "new-js".toByteArray(StandardCharsets.UTF_8),
                move = { source, target ->
                    moves++
                    if (moves == 2) throw IOException("injected second move failure")
                    Files.move(
                        source,
                        target,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING
                    )
                },
                restore = { backup, target, existed ->
                    restores++
                    if (restores == 1) throw IOException("injected map restore failure")
                    if (existed) {
                        Files.copy(
                            backup!!,
                            target,
                            java.nio.file.StandardCopyOption.REPLACE_EXISTING
                        )
                    } else {
                        Files.deleteIfExists(target)
                    }
                }
            )
        }.exceptionOrNull()

        assertTrue(failure is IOException)
        assertEquals(2, restores, "JavaScript restore must run after map restore fails")
        assertEquals("new-map", Files.readString(map, StandardCharsets.UTF_8))
        assertEquals("old-js", Files.readString(javascript, StandardCharsets.UTF_8))
        assertTrue(failure?.suppressed?.any { it.message?.contains("Source Map") == true } == true)
    }

    @Test
    fun continuesCleaningRemainingTempsAfterOneCleanupFails() {
        val map = tempDir.resolve("bundle.js.map")
        val javascript = tempDir.resolve("bundle.js")
        var cleanupCalls = 0

        val failure = runCatching {
            HuaCompilerCli.writeArtifactsWithRollback(
                map,
                "new-map".toByteArray(StandardCharsets.UTF_8),
                javascript,
                "new-js".toByteArray(StandardCharsets.UTF_8),
                deleteTemp = { path ->
                    cleanupCalls++
                    if (cleanupCalls == 1) throw IOException("injected cleanup failure")
                    Files.deleteIfExists(path)
                }
            )
        }.exceptionOrNull()

        assertTrue(failure is IOException)
        assertTrue(failure?.message.orEmpty().contains("清理失败"))
        assertEquals(2, cleanupCalls, "one cleanup failure must not stop later cleanup")
        assertEquals("new-map", Files.readString(map, StandardCharsets.UTF_8))
        assertEquals("new-js", Files.readString(javascript, StandardCharsets.UTF_8))
    }

    @Test
    fun attachesCleanupFailureToOriginalWriteFailure() {
        val map = tempDir.resolve("bundle.js.map")
        val javascript = tempDir.resolve("bundle.js")
        Files.writeString(map, "old-map", StandardCharsets.UTF_8)
        Files.writeString(javascript, "old-js", StandardCharsets.UTF_8)
        var moves = 0
        var cleanupCalls = 0

        val failure = runCatching {
            HuaCompilerCli.writeArtifactsWithRollback(
                map,
                "new-map".toByteArray(StandardCharsets.UTF_8),
                javascript,
                "new-js".toByteArray(StandardCharsets.UTF_8),
                move = { source, target ->
                    moves++
                    if (moves == 2) throw IOException("injected primary move failure")
                    Files.move(
                        source,
                        target,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING
                    )
                },
                deleteTemp = { path ->
                    cleanupCalls++
                    if (cleanupCalls == 1) throw IOException("injected cleanup failure")
                    Files.deleteIfExists(path)
                }
            )
        }.exceptionOrNull()

        assertTrue(failure is IOException)
        assertTrue(failure?.message.orEmpty().contains("injected primary move failure"))
        assertTrue(failure?.suppressed?.any { it.message?.contains("清理失败") == true } == true)
        assertEquals(4, cleanupCalls, "cleanup must attempt every temp and backup")
        assertEquals("old-map", Files.readString(map, StandardCharsets.UTF_8))
        assertEquals("old-js", Files.readString(javascript, StandardCharsets.UTF_8))
    }
}
