package dev.apkworkbench

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import org.jf.baksmali.Baksmali
import org.jf.baksmali.BaksmaliOptions
import org.jf.dexlib2.DexFileFactory
import org.jf.dexlib2.Opcodes
import java.io.File
import java.util.zip.ZipFile

data class AnalysisResult(val name: String, val entries: List<String>, val report: String)

object ApkAnalyzer {
    fun inspect(context: Context, uri: Uri): AnalysisResult {
        val name = uri.lastPathSegment?.substringAfterLast('/') ?: "selected-file"
        val input = context.contentResolver.openInputStream(uri)
            ?: return AnalysisResult(name, emptyList(), "无法读取文件。")
        val temp = File(context.cacheDir, "incoming-${System.nanoTime()}")
        input.use { source -> temp.outputStream().use { out -> source.copyTo(out) } }
        return try {
            when {
                name.endsWith(".apk", true) || name.endsWith(".zip", true) -> inspectArchive(context, name, temp)
                name.endsWith(".dex", true) -> inspectDex(context, name, temp)
                name.endsWith(".json", true) -> inspectJson(name, temp)
                name.endsWith(".xml", true) -> inspectText(name, temp)
                name.endsWith(".smali", true) -> inspectText(name, temp)
                else -> AnalysisResult(name, listOf(name), "已载入文件。当前版本先识别文件类型；后续解析器将按格式扩展。")
            }
        } catch (e: Exception) {
            AnalysisResult(name, emptyList(), "分析失败：${e.message ?: e.javaClass.simpleName}")
        } finally {
            temp.delete()
        }
    }

    private fun inspectArchive(context: Context, name: String, file: File): AnalysisResult {
        ZipFile(file).use { zip ->
            val all = zip.entries().asSequence().map { it.name }.toList().sorted()
            val dexNames = all.filter { it.matches(Regex("classes(\\d*)?\\.dex")) }
            val manifests = all.filter { it.equals("AndroidManifest.xml", true) }
            val assets = all.filter { it.startsWith("assets/") }
            val native = all.filter { it.endsWith(".so") }
            val output = newOutputDirectory(context, name)
            val report = buildString {
                appendLine("容器：$name")
                appendLine("条目：${all.size}")
                appendLine("DEX：${dexNames.size}  ${dexNames.joinToString()}")
                appendLine("Manifest：${if (manifests.isEmpty()) "未发现" else "已发现（可能为二进制 XML）"}")
                appendLine("Assets：${assets.size}    Native 库：${native.size}")
                appendLine("分析模式：本地 ZIP/APK 扫描")
                appendLine()
                if (dexNames.isEmpty()) {
                    appendLine("未发现 classes*.dex。")
                } else {
                    dexNames.forEach { dexName ->
                        val dexFile = File(context.cacheDir, "dex-${System.nanoTime()}.dex")
                        try {
                            val entry = zip.getEntry(dexName)
                            zip.getInputStream(entry).use { source -> dexFile.outputStream().use { source.copyTo(it) } }
                            val target = File(output, dexName.substringBeforeLast('.').replace('/', '_'))
                            val result = disassemble(dexFile, target)
                            appendLine("$dexName：${if (result.success) "Smali 反汇编成功" else "反汇编失败"}")
                            appendLine("  类：${result.classes}，输出：${target.absolutePath}")
                            if (result.error != null) appendLine("  原因：${result.error}")
                        } finally {
                            dexFile.delete()
                        }
                    }
                    appendLine()
                    appendLine("输出目录：${output.absolutePath}")
                    appendLine("Smali 文件预览：")
                    append(smaliPreview(output))
                }
            }
            val smaliFiles = output.walkTopDown().filter { it.isFile && it.extension == "smali" }
                .map { it.relativeTo(output).path }.toList()
            return AnalysisResult(name, (all.take(5000) + smaliFiles.map { "smali/$it" }).distinct(), report)
        }
    }

    private data class DisassemblyResult(val success: Boolean, val classes: Int, val error: String?)

    private fun disassemble(input: File, output: File): DisassemblyResult {
        return try {
            output.mkdirs()
            val dex = DexFileFactory.loadDexFile(input, Opcodes.getDefault())
            val options = BaksmaliOptions().apply { apiLevel = 35 }
            val success = Baksmali.disassembleDexFile(dex, output, 2, options)
            val count = output.walkTopDown().count { it.isFile && it.extension == "smali" }
            DisassemblyResult(success, count, if (success) null else "Baksmali 返回失败状态")
        } catch (e: Exception) {
            DisassemblyResult(false, 0, "${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun inspectDex(context: Context, name: String, file: File): AnalysisResult {
        val bytes = file.readBytes()
        val magic = bytes.take(8).toByteArray().toString(Charsets.US_ASCII)
        if (!magic.startsWith("dex\\n") || bytes.size < 112) {
            return AnalysisResult(name, emptyList(), "未识别为有效 DEX 文件。")
        }
        val version = magic.substringAfter("dex\\n").trimEnd('\\u0000')
        val strings = u32(bytes, 56)
        val types = u32(bytes, 64)
        val methods = u32(bytes, 88)
        val output = newOutputDirectory(context, name)
        val result = disassemble(file, output)
        val files = output.walkTopDown().filter { it.isFile && it.extension == "smali" }.toList()
        val report = buildString {
            appendLine("DEX：$name")
            appendLine("版本：$version")
            appendLine("文件大小：${bytes.size} bytes")
            appendLine("字符串数量：$strings")
            appendLine("类型数量：$types")
            appendLine("方法数量：$methods")
            appendLine()
            appendLine(if (result.success) "Smali 反汇编成功：${result.classes} 个类" else "Smali 反汇编失败：${result.error}")
            appendLine("输出目录：${output.absolutePath}")
            appendLine()
            append(smaliPreview(output))
        }
        return AnalysisResult(name, files.map { it.relativeTo(output).path }, report)
    }

    private fun newOutputDirectory(context: Context, name: String): File {
        val safe = name.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]"), "_").take(48)
        return File(context.filesDir, "analysis/${System.currentTimeMillis()}-$safe").apply { mkdirs() }
    }

    private fun smaliPreview(directory: File): String {
        val files = directory.walkTopDown().filter { it.isFile && it.extension == "smali" }.take(3).toList()
        if (files.isEmpty()) return "（没有生成 Smali 文件）"
        return buildString {
            files.forEach { file ->
                appendLine("--- ${file.name} ---")
                appendLine(file.readText().take(2500))
            }
        }.take(9000)
    }

    private fun u32(b: ByteArray, offset: Int): Long =
        (b[offset].toLong() and 255) or ((b[offset + 1].toLong() and 255) shl 8) or
            ((b[offset + 2].toLong() and 255) shl 16) or ((b[offset + 3].toLong() and 255) shl 24)

    private fun inspectJson(name: String, file: File): AnalysisResult = try {
        val text = file.readText()
        val trimmed = text.trimStart()
        val pretty = when {
            trimmed.startsWith("{") -> JSONObject(text).toString(2)
            trimmed.startsWith("[") -> JSONArray(text).toString(2)
            else -> "不是有效的 JSON 对象或数组。"
        }
        AnalysisResult(name, listOf("JSON root"), pretty.take(12000))
    } catch (e: Exception) {
        AnalysisResult(name, emptyList(), "JSON 解析失败：${e.message}")
    }

    private fun inspectText(name: String, file: File): AnalysisResult =
        AnalysisResult(name, listOf(name), file.readText().take(12000))
}
