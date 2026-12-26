package dev.apkworkbench

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipFile

data class AnalysisResult(val name: String, val entries: List<String>, val report: String)

object ApkAnalyzer {
    fun inspect(context: Context, uri: Uri): AnalysisResult {
        val name = uri.lastPathSegment?.substringAfterLast('/') ?: "selected-file"
        val input = context.contentResolver.openInputStream(uri)
            ?: return AnalysisResult(name, emptyList(), "无法读取文件。")
        val temp = File(context.cacheDir, "incoming-${'$'}{System.nanoTime()}")
        input.use { source -> temp.outputStream().use(source::copyTo) }
        return try {
            when {
                name.endsWith(".apk", true) || name.endsWith(".zip", true) -> inspectArchive(name, temp)
                name.endsWith(".dex", true) -> inspectDex(name, temp)
                name.endsWith(".json", true) -> inspectJson(name, temp)
                name.endsWith(".xml", true) -> inspectText(name, temp)
                name.endsWith(".smali", true) -> inspectText(name, temp)
                else -> AnalysisResult(name, listOf(name), "已载入文件。当前版本先识别文件类型；后续解析器将按格式扩展。")
            }
        } finally { temp.delete() }
    }

    private fun inspectArchive(name: String, file: File): AnalysisResult = try {
        ZipFile(file).use { zip ->
            val all = zip.entries().asSequence().map { it.name }.toList().sorted()
            val dex = all.filter { it.matches(Regex("classes(\\d*)?\\.dex")) }
            val manifests = all.filter { it.equals("AndroidManifest.xml", true) }
            val assets = all.filter { it.startsWith("assets/") }
            val native = all.filter { it.endsWith(".so") }
            val report = buildString {
                appendLine("容器：${'$'}name")
                appendLine("条目：${'$'}{all.size}")
                appendLine("DEX：${'$'}{dex.size}  ${'$'}{dex.joinToString()}")
                appendLine("Manifest：${'$'}{if (manifests.isEmpty()) "未发现" else "已发现（可能为二进制 XML）"}")
                appendLine("Assets：${'$'}{assets.size}    Native 库：${'$'}{native.size}")
                appendLine("分析模式：本地 ZIP/APK 目录扫描")
            }
            AnalysisResult(name, all.take(5000), report)
        }
    } catch (e: Exception) { AnalysisResult(name, emptyList(), "APK/ZIP 解析失败：${'$'}{e.message}") }

    private fun inspectDex(name: String, file: File): AnalysisResult {
        val bytes = file.readBytes()
        val magic = bytes.take(8).toByteArray().toString(Charsets.US_ASCII)
        val valid = magic.startsWith("dex\\n")
        val report = if (valid && bytes.size >= 112) {
            val version = magic.substringAfter("dex\\n").trimEnd('\\u0000')
            val strings = u32(bytes, 56)
            val types = u32(bytes, 64)
            val methods = u32(bytes, 88)
            "DEX：${'$'}name\\n版本：${'$'}version\\n文件大小：${'$'}{bytes.size} bytes\\n字符串数量：${'$'}strings\\n类型数量：${'$'}types\\n方法数量：${'$'}methods\\n\\nDEX 已识别。"
        } else "未识别为有效 DEX 文件。"
        return AnalysisResult(name, listOf("DEX header", "string_ids", "type_ids", "method_ids"), report)
    }

    private fun u32(b: ByteArray, offset: Int): Long =
        (b[offset].toLong() and 255) or ((b[offset+1].toLong() and 255) shl 8) or
        ((b[offset+2].toLong() and 255) shl 16) or ((b[offset+3].toLong() and 255) shl 24)

    private fun inspectJson(name: String, file: File): AnalysisResult = try {
        val text = file.readText()
        val pretty = if (text.trimStart().startsWith("{")) JSONObject(text).toString(2) else "JSON 数组或其他 JSON 结构已载入，完整树形查看器待接入。"
        AnalysisResult(name, listOf("JSON root"), pretty.take(12000))
    } catch (e: Exception) { AnalysisResult(name, emptyList(), "JSON 解析失败：${'$'}{e.message}") }

    private fun inspectText(name: String, file: File): AnalysisResult =
        AnalysisResult(name, listOf(name), file.readText().take(12000))
}
