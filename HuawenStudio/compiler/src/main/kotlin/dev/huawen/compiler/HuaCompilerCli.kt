package dev.huawen.compiler

import java.io.IOException
import java.io.PrintStream
import java.net.URI
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

internal object HuaCompilerCli {
    fun run(
        args: Array<String>,
        stdout: PrintStream = System.out,
        stderr: PrintStream = System.err
    ): Int {
        if (args.isEmpty() || args.size > 3 || (args.size == 3 && args[2] != "--include-sources-content")) {
            stderr.println("用法：huawen-compiler <source.hua> [output.js] [--include-sources-content]")
            return 2
        }

        val inputArgument = try {
            Path.of(args[0])
        } catch (error: RuntimeException) {
            stderr.println("源文件路径无效：${error.message}")
            return 2
        }
        if (!Files.isRegularFile(inputArgument)) {
            stderr.println("找不到源文件：$inputArgument")
            return 1
        }

        val input = try {
            inputArgument.toRealPath()
        } catch (error: IOException) {
            stderr.println("无法解析源文件路径：$inputArgument：${error.message}")
            return 1
        }

        val defaultName = input.fileName.toString().substringBeforeLast('.', input.fileName.toString()) + ".js"
        val outputArgument = try {
            args.getOrNull(1)?.let { Path.of(it) } ?: input.resolveSibling(defaultName)
        } catch (error: RuntimeException) {
            stderr.println("输出文件路径无效：${error.message}")
            return 2
        }
        val output = outputArgument.toAbsolutePath().normalize()
        val outputName = output.fileName
        if (outputName == null || output.parent == null || !Files.isDirectory(output.parent)) {
            stderr.println("输出目录不存在或不是目录：$output")
            return 2
        }
        val mapOutput = output.resolveSibling(outputName.toString() + ".map")

        val outputIdentity: Path
        val mapIdentity: Path
        try {
            outputIdentity = canonicalTarget(output)
            mapIdentity = canonicalTarget(mapOutput)
        } catch (error: IOException) {
            stderr.println("无法验证输出路径：${error.message}")
            return 2
        }

        val outputConflicts = try {
            val conflictsWithInput =
                sameFileOrPath(input, outputIdentity, input, output) ||
                    sameFileOrPath(input, mapIdentity, input, mapOutput)
            val outputsConflict =
                sameFileOrPath(outputIdentity, mapIdentity, output, mapOutput)
            conflictsWithInput to outputsConflict
        } catch (error: IOException) {
            stderr.println("无法验证输出文件身份：${error.message}")
            return 2
        }
        if (outputConflicts.first) {
            stderr.println("拒绝覆盖源文件：JavaScript 或 Source Map 输出路径指向输入文件。")
            return 2
        }
        if (outputConflicts.second) {
            stderr.println("JavaScript 与 Source Map 输出路径发生冲突。")
            return 2
        }

        val sourceBytes = try {
            Files.newInputStream(input).use { stream ->
                stream.readNBytes(HuaCompilerLimits.MAX_SOURCE_BYTES + 1)
            }
        } catch (error: IOException) {
            stderr.println("读取源文件失败：$input：${error.message}")
            return 1
        }
        if (sourceBytes.size > HuaCompilerLimits.MAX_SOURCE_BYTES) {
            stderr.println("$input: HUA-L004: 源文件超过 ${HuaCompilerLimits.MAX_SOURCE_BYTES} 字节的编译上限。")
            return 1
        }
        val sourceText = try {
            StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(sourceBytes))
                .toString()
        } catch (error: CharacterCodingException) {
            stderr.println("$input: HUA-L002: 源文件不是合法 UTF-8，拒绝继续编译。")
            return 1
        } catch (error: IOException) {
            stderr.println("读取源文件失败：$input：${error.message}")
            return 1
        }

        val sourcePath = try {
            output.parent.toRealPath().relativize(input).toString().replace('\\', '/')
        } catch (_: IllegalArgumentException) {
            stderr.println("无法为跨文件系统根的源文件和输出目录生成可靠的相对 Source Map 路径。")
            return 2
        }
        val snapshot = try {
            // SourceManager paths are project-root relative and intentionally reject
            // leading `..`. Keep its internal identity safe; Source Map paths below
            // are separately expressed relative to the map file and may legitimately
            // point to a sibling directory such as ../samples/main.hua.
            SourceManager().register(input.fileName.toString(), sourceText)
        } catch (error: IllegalArgumentException) {
            stderr.println("$input: HUA-L002: 源文件文本无效：${error.message}")
            return 1
        }

        val includeSourcesContent = args.getOrNull(2) == "--include-sources-content"
        val result = try {
            HuaSourceCompiler.compile(snapshot, includeSourcesContent).result
        } catch (error: IllegalArgumentException) {
            stderr.println("$input: HUA-I002: 编译器生成了无效的源代码范围：${error.message}")
            return 2
        }
        if (!result.success) {
            result.diagnostics.forEach { diagnostic ->
                stderr.println("$input:${diagnostic.span.line}:${diagnostic.span.column}: ${diagnostic.code}: ${diagnostic.message}")
            }
            return 1
        }

        val sourceMap = result.sourceMap?.copy(
            file = outputName.toString(),
            sources = listOf(sourcePath)
        )
        if (sourceMap == null) {
            stderr.println("$input: HUA-I001: 源感知编译没有生成 Source Map。")
            return 2
        }
        val javascriptCode = result.javascript
        if (javascriptCode == null) {
            stderr.println("$input: HUA-I001: 编译结果没有生成 JavaScript 代码。")
            return 2
        }
        val mapUrl = URI(null, null, mapOutput.fileName.toString(), null, null).rawPath
        val javascript = javascriptCode + "\n//# sourceMappingURL=$mapUrl\n"

        return try {
            writeArtifactsWithRollback(
                mapOutput,
                sourceMap.toJson().toByteArray(StandardCharsets.UTF_8),
                output,
                javascript.toByteArray(StandardCharsets.UTF_8)
            )
            stdout.println("编译成功：$output")
            stdout.println("Source Map：$mapOutput")
            0
        } catch (error: IOException) {
            stderr.println("写入编译产物失败：${error.message}")
            1
        }
    }

    private fun canonicalTarget(path: Path): Path {
        val absolute = path.toAbsolutePath().normalize()
        if (Files.exists(absolute)) return absolute.toRealPath()
        val parent = absolute.parent ?: throw IOException("输出路径没有父目录：$absolute")
        if (!Files.isDirectory(parent)) throw IOException("输出目录不存在：$parent")
        return parent.toRealPath().resolve(absolute.fileName).normalize()
    }

    private fun sameFileOrPath(
        leftIdentity: Path,
        rightIdentity: Path,
        leftOriginal: Path,
        rightOriginal: Path
    ): Boolean {
        if (leftIdentity.normalize() == rightIdentity.normalize()) return true
        return Files.exists(leftOriginal) &&
            Files.exists(rightOriginal) &&
            Files.isSameFile(leftOriginal, rightOriginal)
    }

    internal fun writeArtifactsWithRollback(
        mapPath: Path,
        mapBytes: ByteArray,
        javascriptPath: Path,
        javascriptBytes: ByteArray,
        move: (Path, Path) -> Unit = ::moveAtomically,
        createTemp: (Path, String, String) -> Path = { directory, prefix, suffix ->
            Files.createTempFile(directory, prefix, suffix)
        },
        restore: (Path?, Path, Boolean) -> Unit = { backup, target, existed ->
            if (existed) {
                Files.copy(
                    backup ?: throw IOException("缺少产物备份：$target"),
                    target,
                    StandardCopyOption.REPLACE_EXISTING
                )
            } else {
                Files.deleteIfExists(target)
            }
        },
        deleteTemp: (Path) -> Unit = { path -> Files.deleteIfExists(path) }
    ) {
        val directory = javascriptPath.parent
        var mapTemp: Path? = null
        var javascriptTemp: Path? = null
        var mapBackup: Path? = null
        var javascriptBackup: Path? = null
        var operationFailure: Throwable? = null

        try {
            // All temporary-file creation and target inspection must be inside
            // the protected region so every successfully created file is cleaned.
            val mapTempFile = createTemp(directory, ".huawen-map-", ".tmp")
            mapTemp = mapTempFile
            val mapExisted = Files.exists(mapPath)
            val javascriptExisted = Files.exists(javascriptPath)

            val javascriptTempFile = createTemp(directory, ".huawen-js-", ".tmp")
            javascriptTemp = javascriptTempFile
            if (mapExisted) {
                val backup = createTemp(directory, ".huawen-map-backup-", ".tmp")
                mapBackup = backup
                Files.copy(mapPath, backup, StandardCopyOption.REPLACE_EXISTING)
            }
            if (javascriptExisted) {
                val backup = createTemp(directory, ".huawen-js-backup-", ".tmp")
                javascriptBackup = backup
                Files.copy(javascriptPath, backup, StandardCopyOption.REPLACE_EXISTING)
            }

            Files.write(mapTempFile, mapBytes)
            Files.write(javascriptTempFile, javascriptBytes)

            try {
                move(mapTempFile, mapPath)
                move(javascriptTempFile, javascriptPath)
            } catch (writeFailure: Exception) {
                // Roll back each artifact independently. A failure restoring the
                // map must never prevent an attempt to restore JavaScript.
                try {
                    restore(mapBackup, mapPath, mapExisted)
                } catch (rollbackFailure: Exception) {
                    writeFailure.addSuppressed(
                        IOException("恢复 Source Map 产物失败：$mapPath", rollbackFailure)
                    )
                }
                try {
                    restore(javascriptBackup, javascriptPath, javascriptExisted)
                } catch (rollbackFailure: Exception) {
                    writeFailure.addSuppressed(
                        IOException("恢复 JavaScript 产物失败：$javascriptPath", rollbackFailure)
                    )
                }
                throw writeFailure
            }
        } catch (failure: Throwable) {
            operationFailure = failure
            throw failure
        } finally {
            val cleanupFailures = mutableListOf<Exception>()
            listOfNotNull(mapTemp, javascriptTemp, mapBackup, javascriptBackup).forEach { path ->
                try {
                    deleteTemp(path)
                } catch (cleanupFailure: Exception) {
                    // Continue attempting all remaining cleanup operations.
                    cleanupFailures += cleanupFailure
                }
            }

            if (cleanupFailures.isNotEmpty()) {
                val cleanupError = IOException(
                    "编译产物写入流程结束，但 " + cleanupFailures.size + " 个临时文件/备份清理失败。"
                )
                cleanupFailures.forEach(cleanupError::addSuppressed)
                val primaryFailure = operationFailure
                if (primaryFailure != null) {
                    primaryFailure.addSuppressed(cleanupError)
                } else {
                    throw cleanupError
                }
            }
        }
    }

    private fun moveAtomically(source: Path, target: Path) {
        try {
            Files.move(
                source,
                target,
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING
            )
        } catch (error: AtomicMoveNotSupportedException) {
            throw IOException("文件系统不支持原子替换：$target", error)
        }
    }
}
