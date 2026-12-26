package dev.apkworkbench

import android.content.Context
import android.util.Xml
import com.android.apksig.ApkSigner
import com.android.apksig.ApkVerifier
import net.dongliu.apk.parser.ApkFile
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlSerializer
import java.io.File
import java.io.StringReader
import java.io.StringWriter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.io.FileInputStream
import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

data class WorkbenchOperationResult(
    val title: String,
    val report: String,
    val outputFile: File? = null,
    val outputName: String? = null
)

object ApkTransformEngine {
    private fun isDex(name: String) = name.matches(Regex("classes[0-9]*[.]dex"))
    private fun isSignature(name: String): Boolean {
        val upper = name.uppercase()
        return upper == "META-INF/MANIFEST.MF" ||
            (upper.startsWith("META-INF/") &&
                (upper.endsWith(".SF") || upper.endsWith(".RSA") || upper.endsWith(".DSA") ||
                    upper.endsWith(".EC") || upper.endsWith(".MF") ||
                    upper.substringAfter("META-INF/").startsWith("SIG-")))
    }

    fun run(context: Context, input: File, operation: String, findText: String = "", replaceText: String = ""): WorkbenchOperationResult {
        require(input.isFile) { "输入文件不存在" }
        return when (operation) {
            "xml_decode" -> decodeManifest(input)
            "xml_format" -> formatXmlFile(input)
            "xml_batch_replace" -> batchReplace(input, findText, replaceText)
            "apk_optimize" -> optimize(input)
            "apk_coexist" -> coexistencePlan(input)
            "res_obfuscate" -> resourceMap(input, true)
            "res_deobfuscate" -> resourceMap(input, false)
            "res_shrink" -> resourceShrinkPlan(input)
            "data_reuse" -> dataReusePlan(input)
            "signature_audit" -> signatureAudit(input)
            "signature_bypass" -> WorkbenchOperationResult("签名校验保护", "不会移除或绕过第三方应用的签名/完整性校验。可用替代功能：签名元数据审计、输出 APK 重新签名与签名验证。")
            "dex_strings" -> dexStringScan(input)
            "dex_obfuscation" -> dexObfuscationScan(input)
            "dex_repartition" -> dexRepartitionPlan(input)
            "logging_template" -> exportTemplate(context, "workbench-debug-logging.kt", loggingTemplate(), "调试日志模板", "仅供自有应用 debug 源码集成；不会向第三方 APK 注入隐藏代码。")
            "provider_template" -> exportTemplate(context, "workbench-file-provider-template.md", providerTemplate(), "FileProvider 模板", "生成 exported=false、URI 授权和路径白名单模板；须在自有应用源码中审阅后集成。")
            else -> WorkbenchOperationResult("未知操作", "不支持的操作标识：" + operation)
        }
    }

    fun formatXml(source: String): String {
        val parser = Xml.newPullParser()
        parser.setInput(StringReader(source))
        val writer = StringWriter()
        val serializer: XmlSerializer = Xml.newSerializer()
        serializer.setOutput(writer)
        serializer.setFeature("http://xmlpull.org/v1/doc/features.html#indent-output", true)
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_DOCUMENT -> serializer.startDocument("UTF-8", null)
                XmlPullParser.START_TAG -> {
                    serializer.startTag(parser.namespace, parser.name)
                    for (i in 0 until parser.attributeCount) {
                        serializer.attribute(parser.getAttributeNamespace(i), parser.getAttributeName(i), parser.getAttributeValue(i))
                    }
                }
                XmlPullParser.END_TAG -> serializer.endTag(parser.namespace, parser.name)
                XmlPullParser.TEXT -> serializer.text(parser.text)
                XmlPullParser.CDSECT -> serializer.cdsect(parser.text)
                XmlPullParser.COMMENT -> serializer.comment(parser.text)
                XmlPullParser.DOCDECL -> serializer.docdecl(parser.text)
            }
            event = parser.next()
        }
        serializer.endDocument()
        serializer.flush()
        return writer.toString()
    }

    private fun decodeManifest(input: File): WorkbenchOperationResult {
        val manifest = ApkFile(input).use { it.manifestXml ?: "" }
        if (manifest.isBlank()) return WorkbenchOperationResult("XML 翻译模式", "未能解码 AndroidManifest.xml，请确认输入是有效 APK。")
        val text = runCatching { formatXml(manifest) }.getOrDefault(manifest)
        val output = File(input.parentFile, input.nameWithoutExtension + "-manifest-decoded.xml")
        output.writeText(text, Charsets.UTF_8)
        return WorkbenchOperationResult("XML 翻译模式", "已将二进制 AndroidManifest.xml 解码为可读 XML。该结果是只读导出，不会回写二进制 Manifest。", output, output.name)
    }

    private fun formatXmlFile(input: File): WorkbenchOperationResult {
        val text = formatXml(input.readText(Charsets.UTF_8))
        val output = File(input.parentFile, input.nameWithoutExtension + "-formatted.xml")
        output.writeText(text, Charsets.UTF_8)
        return WorkbenchOperationResult("XML 格式化", "XML 已解析并格式化。", output, output.name)
    }

    private fun batchReplace(input: File, find: String, replace: String): WorkbenchOperationResult {
        require(find.isNotEmpty()) { "查找内容不能为空" }
        if (input.extension.equals("xml", true) && !input.readBytes().take(256).any { it == 0.toByte() }) {
            val source = input.readText(Charsets.UTF_8)
            val updated = source.replace(find, replace)
            val output = File(input.parentFile, input.nameWithoutExtension + "-replaced.xml")
            output.writeText(updated, Charsets.UTF_8)
            val count = Regex(Regex.escape(find)).findAll(source).count()
            return WorkbenchOperationResult(
                "XML 批量替换",
                "已处理独立文本 XML；命中次数：" + count + "；是否发生变化：" + (source != updated),
                output, output.name
            )
        }
        val output = File(input.parentFile, input.nameWithoutExtension + "-xml-replaced.apk")
        var modified = 0
        var skippedBinary = 0
        rewriteZip(input, output) { entry, bytes ->
            if (entry.name.endsWith(".xml", true) && bytes.none { it == 0.toByte() }) {
                val old = bytes.toString(Charsets.UTF_8)
                val updated = old.replace(find, replace)
                if (old != updated) modified++
                updated.toByteArray(Charsets.UTF_8)
            } else {
                if (entry.name.endsWith(".xml", true)) skippedBinary++
                bytes
            }
        }
        return WorkbenchOperationResult(
            "XML 批量替换",
            "修改文本 XML：$modified 个；疑似二进制 XML 跳过：$skippedBinary 个。输出 APK 的旧 v1 签名块已清理，必须重新签名后才能安装。该操作不会重建 resources.arsc 中的资源 ID。",
            output, output.name
        )
    }

    private fun optimize(input: File): WorkbenchOperationResult {
        val output = File(input.parentFile, input.nameWithoutExtension + "-optimized.apk")
        var count = 0
        rewriteZip(input, output) { _, bytes -> count++; bytes }
        val delta = 100.0 * (1.0 - output.length().toDouble() / input.length().coerceAtLeast(1))
        val pct = "%.1f".format(delta)
        return WorkbenchOperationResult(
            "APK 优化",
            "已重打包 $count 个条目，采用 DEFLATE 最佳压缩。输入：" + input.length() + " bytes；输出：" + output.length() +
                " bytes；体积变化：" + pct + "%。旧 v1 签名块已清理，必须重新签名。压缩不保证对已压缩资源继续减小体积。",
            output, output.name
        )
    }

    private fun coexistencePlan(input: File): WorkbenchOperationResult {
        val manifest = runCatching { ApkFile(input).use { it.manifestXml ?: "" } }.getOrDefault("")
        val pkgMatch = Regex("""package\s*=\s*["']([^"']+)["']""").find(manifest)
        val packageName = pkgMatch?.groupValues?.getOrNull(1)
            ?: return WorkbenchOperationResult("APK 共存分析", "未能从 Manifest 解出原包名，无法生成改包计划。")
        return WorkbenchOperationResult(
            "APK 共存改包计划",
            "原包名：" + packageName + "\n建议候选：" + packageName + ".clone\n\n改包必须同步检查 Manifest 组件类名、Provider authorities、DEX 包名/类引用、反射字符串、资源表、共享 UID 和签名。当前只生成计划，不直接修改已编译 APK；只改 Manifest 会导致组件加载或资源引用失败。"
        )
    }

    private fun resourceMap(input: File, obfuscate: Boolean): WorkbenchOperationResult {
        val paths = mutableListOf<String>()
        ZipFile(input).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (!entry.isDirectory && entry.name.startsWith("res/")) paths.add(entry.name)
            }
        }
        val mapping = JSONArray()
        paths.distinct().sorted().forEachIndexed { index, path ->
            val slash = path.lastIndexOf('/')
            val dot = path.lastIndexOf('.')
            val folder = path.substring(0, slash + 1)
            val extension = if (dot > slash) path.substring(dot) else ""
            val renamed = folder + "r" + (index + 1).toString().padStart(5, '0') + extension
            mapping.put(JSONObject().put("original", if (obfuscate) path else renamed).put("mapped", if (obfuscate) renamed else path))
        }
        val output = File(input.parentFile, input.nameWithoutExtension + "-resource-map.json")
        output.writeText(JSONObject().put("format", "apk-workbench-resource-map-v1").put("mapping", mapping).toString(2))
        val mode = if (obfuscate) "RES 资源混淆映射" else "RES 反资源混淆映射"
        return WorkbenchOperationResult(
            mode,
            "已为 " + paths.distinct().size + " 个资源文件生成可逆映射表。当前仅导出映射，不会直接改写已编译 APK；resources.arsc、二进制 XML 和 DEX 资源引用必须同步重建，否则会损坏应用。",
            output, output.name
        )
    }

    private fun resourceShrinkPlan(input: File): WorkbenchOperationResult {
        var resourceFiles = 0
        var xmlFiles = 0
        val references = linkedSetOf<String>()
        val refRegex = Regex("""@(?:[A-Za-z0-9_.]+:)?([A-Za-z0-9_]+)/([A-Za-z0-9_.]+)""")
        ZipFile(input).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.isDirectory) continue
                if (entry.name.startsWith("res/")) resourceFiles++
                if (entry.name.endsWith(".xml", true) && entry.size in 1..(2L * 1024 * 1024)) {
                    val bytes = zip.getInputStream(entry).use { it.readBytes() }
                    if (bytes.none { it == 0.toByte() }) {
                        xmlFiles++
                        refRegex.findAll(bytes.toString(Charsets.UTF_8)).forEach { references.add(it.value) }
                    }
                }
            }
        }
        val details = references.take(100).joinToString("\n")
        return WorkbenchOperationResult(
            "RES 资源精简分析",
            "资源文件：" + resourceFiles + "；可读 XML：" + xmlFiles + "；从文本 XML 提取到的引用：" + references.size + "\n" +
                details + "\n\n本次只生成候选分析，不删除资源。二进制 XML、resources.arsc、DEX 的 R 引用、反射和动态资源名会造成漏报，自动删除可能破坏运行时功能。"
        )
    }

    fun signApk(input: File, keyStoreFile: File, storePassword: String, keyPassword: String, alias: String): WorkbenchOperationResult {
        require(alias.isNotBlank()) { "签名别名不能为空" }
        val preferredType = if (keyStoreFile.extension.lowercase() in setOf("p12", "pfx")) "PKCS12" else "JKS"
        var loadedKeyStore: KeyStore? = null
        var loadError: Exception? = null
        for (type in listOf(preferredType, if (preferredType == "JKS") "PKCS12" else "JKS")) {
            try {
                val candidate = KeyStore.getInstance(type)
                FileInputStream(keyStoreFile).use { candidate.load(it, storePassword.toCharArray()) }
                loadedKeyStore = candidate
                break
            } catch (e: Exception) {
                loadError = e
            }
        }
        val keyStore = loadedKeyStore ?: throw IllegalArgumentException(
            "无法按 JKS 或 PKCS12 读取密钥库，请检查文件和密码：" + (loadError?.message ?: "未知格式错误")
        )
        val privateKey = keyStore.getKey(alias, keyPassword.toCharArray()) as? PrivateKey
            ?: error("别名不存在，或条目不是私钥")
        val certificate = keyStore.getCertificate(alias) as? X509Certificate
            ?: error("别名没有有效 X.509 证书")
        val signerConfig = ApkSigner.SignerConfig.Builder("APK Workbench", privateKey, listOf(certificate)).build()
        val output = File(input.parentFile, input.nameWithoutExtension + "-signed.apk")
        ApkSigner.Builder(listOf(signerConfig))
            .setInputApk(input)
            .setOutputApk(output)
            .setV1SigningEnabled(true)
            .setV2SigningEnabled(true)
            .setV3SigningEnabled(true)
            .setDebuggableApkPermitted(false)
            .build()
            .sign()
        val verified = ApkVerifier.Builder(output).build().verify()
        if (!verified.isVerified) {
            output.delete()
            error("签名后验证失败：" + verified.errors.joinToString("; "))
        }
        return WorkbenchOperationResult(
            "APK 签名",
            "已使用所选本地密钥签名，并通过 apksig 密码学验证。签名别名：" + alias +
                "；验证状态：通过。请妥善保管 keystore 和密码；修改后 APK 的签名身份通常与原开发者不同。",
            output, output.name
        )
    }

    private fun dataReusePlan(input: File): WorkbenchOperationResult {
        val groups = linkedMapOf<String, MutableList<Pair<String, Long>>>()
        var scanned = 0
        ZipFile(input).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.isDirectory || entry.size !in 1..(16L * 1024 * 1024)) continue
                val bytes = zip.getInputStream(entry).use { it.readBytes() }
                val hash = java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
                    .joinToString("") { "%02x".format(it) }
                groups.getOrPut(hash) { mutableListOf() }.add(entry.name to bytes.size.toLong())
                scanned++
            }
        }
        val duplicates = groups.values.filter { it.size > 1 }
        val saved = duplicates.sumOf { group -> group.sumOf { it.second } - group.maxOf { it.second } }
        val lines = duplicates.take(100).map { group ->
            "重复内容 " + group.first().second + " bytes：" + group.joinToString(" / ") { it.first }
        }
        return WorkbenchOperationResult(
            "数据复用优化分析",
            "扫描条目：" + scanned + "；重复内容组：" + duplicates.size + "；理论去重上限：" + saved + " bytes。\n" +
                (if (lines.isEmpty()) "未发现完全相同的文件内容。" else lines.joinToString("\n")) +
                "\n\n这是一份重复数据审计，不会把资源/资产替换成共享引用。APK 的资源 ID、Asset 路径和二进制索引必须保持一致，不能靠 ZIP 层去重直接删除原条目。"
        )
    }

    private fun signatureAudit(input: File): WorkbenchOperationResult {
        val matches = mutableListOf<String>()
        var manifest = false
        ZipFile(input).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val name = entries.nextElement().name
                if (name.equals("META-INF/MANIFEST.MF", true)) manifest = true
                if (isSignature(name)) matches.add(name)
            }
        }
        val status = if (manifest) "存在" else "不存在"
        val list = if (matches.isEmpty()) "未发现常见 v1 签名块；仍可能使用 v2/v3/v4 签名。" else matches.joinToString("\n")
        return WorkbenchOperationResult(
            "APK 签名审计",
            "文件：" + input.name + "\n常见 v1 签名块：" + matches.size + "\nMETA-INF/MANIFEST.MF：" + status + "\n" + list +
                "\n注意：这是 ZIP 元数据检查，不是密码学签名验证。"
        )
    }

    private fun dexStringScan(input: File): WorkbenchOperationResult {
        val found = linkedSetOf<String>()
        val markers = linkedSetOf<String>()
        val encoded = Regex("""(?<![A-Za-z0-9+/])[A-Za-z0-9+/]{16,}={0,2}(?![A-Za-z0-9+/])""")
        val crypto = listOf("javax.crypto", "Cipher.getInstance", "Base64.decode", "StringFog", "DexGuard")
        ZipFile(input).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (!isDex(entry.name) || entry.size !in 1..(48L * 1024 * 1024)) continue
                val text = zip.getInputStream(entry).use { it.readBytes().toString(Charsets.ISO_8859_1) }
                crypto.filter { text.contains(it, true) }.forEach { markers.add(entry.name + ": " + it) }
                encoded.findAll(text).take(800).forEach { match ->
                    val value = runCatching { String(Base64.getDecoder().decode(match.value), Charsets.UTF_8) }.getOrNull()
                    if (!value.isNullOrBlank() && value.length >= 4 && value.all { it.code in 32..126 || it == '\n' } && value.any { it.isLetter() }) found.add(value)
                }
            }
        }
        val report = buildString {
            appendLine("Base64 静态常量候选：" + found.size)
            found.take(300).forEach { appendLine("• " + it) }
            appendLine()
            appendLine("字符串保护 API 特征：" + markers.size)
            markers.forEach { appendLine("• " + it) }
            appendLine()
            appendLine("限制：只识别 DEX 中直接存储的 Base64 候选；不执行代码，不通用破解运行时密钥、AES/XOR 变体或自定义虚拟机保护。")
        }
        val output = File(input.parentFile, input.nameWithoutExtension + "-dex-strings.txt")
        output.writeText(report)
        return WorkbenchOperationResult("DEX 字符串静态恢复", "扫描已完成，详情已导出到报告文件。", output, output.name)
    }

    private fun dexObfuscationScan(input: File): WorkbenchOperationResult {
        val groups = linkedMapOf(
            "反射" to listOf("java/lang/reflect", "Class.forName", "getDeclaredMethod"),
            "动态加载" to listOf("DexClassLoader", "PathClassLoader", "InMemoryDexClassLoader"),
            "字符串保护" to listOf("StringFog", "Cipher.getInstance", "Base64.decode", "javax.crypto"),
            "壳/保护线索" to listOf("StubApp", "ProxyApplication", "Bangcle", "ijiami", "DexProtect"),
            "混淆器线索" to listOf("proguard", "r8", "allatori", "dexguard")
        )
        val result = linkedMapOf<String, MutableSet<String>>()
        ZipFile(input).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (!isDex(entry.name) || entry.size !in 1..(48L * 1024 * 1024)) continue
                val text = zip.getInputStream(entry).use { it.readBytes().toString(Charsets.ISO_8859_1) }
                groups.forEach { group ->
                    group.value.filter { text.contains(it, true) }.forEach { marker ->
                        result.getOrPut(group.key) { linkedSetOf() }.add(entry.name + ": " + marker)
                    }
                }
            }
        }
        val report = buildString {
            appendLine("DEX 混淆/保护特征审计")
            if (result.isEmpty()) appendLine("未命中当前启发式特征库；不代表不存在混淆或保护。")
            result.forEach { group ->
                appendLine()
                appendLine("【" + group.key + "】")
                group.value.forEach { appendLine("• " + it) }
            }
            appendLine()
            appendLine("此模块用于发现线索，不移除壳、不绕过反调试/反篡改，也不保证还原任意控制流。")
        }
        val output = File(input.parentFile, input.nameWithoutExtension + "-obfuscation-audit.txt")
        output.writeText(report)
        return WorkbenchOperationResult("DEX 混淆对抗审计", "静态特征扫描完成，详情已导出。", output, output.name)
    }

    private fun dexRepartitionPlan(input: File): WorkbenchOperationResult {
        val rows = mutableListOf<String>()
        ZipFile(input).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (!isDex(entry.name)) continue
                val methods = if (entry.size >= 112) {
                    val header = ByteArray(112)
                    val read = zip.getInputStream(entry).use { stream ->
                        var offset = 0
                        while (offset < header.size) {
                            val count = stream.read(header, offset, header.size - offset)
                            if (count < 0) break
                            offset += count
                        }
                        offset
                    }
                    if (read >= 92) ByteBuffer.wrap(header, 88, 4).order(ByteOrder.LITTLE_ENDIAN).int else -1
                } else -1
                rows.add(entry.name + ": " + entry.size + " bytes; method_ids_size=" + methods)
            }
        }
        val info = if (rows.isEmpty()) "未找到 classes*.dex" else rows.joinToString("\n")
        return WorkbenchOperationResult(
            "DEX 重新划分分析",
            "现有 DEX：\n" + info +
                "\n\n真正重新划分需要按类/方法引用图重分配 ClassDef、TypeId、MethodId、注解与调用点索引并重写 DEX。当前只生成容量审计，不做字节级拆分，以免破坏索引。"
        )
    }

    private fun exportTemplate(context: Context, name: String, content: String, title: String, report: String): WorkbenchOperationResult {
        val output = File(context.cacheDir, name)
        output.writeText(content)
        return WorkbenchOperationResult(title, report, output, output.name)
    }

    private fun rewriteZip(input: File, output: File, transform: (ZipEntry, ByteArray) -> ByteArray) {
        ZipFile(input).use { source ->
            ZipOutputStream(output.outputStream().buffered()).use { target ->
                target.setLevel(Deflater.BEST_COMPRESSION)
                val entries = source.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (isSignature(entry.name)) continue
                    val bytes = if (entry.isDirectory) ByteArray(0) else source.getInputStream(entry).use { it.readBytes() }
                    val updated = transform(entry, bytes)
                    val copied = ZipEntry(entry.name).apply { time = entry.time; comment = entry.comment }
                    target.putNextEntry(copied)
                    if (!entry.isDirectory) target.write(updated)
                    target.closeEntry()
                }
            }
        }
    }

    private fun loggingTemplate() = """
package your.app.debug

import android.util.Log

/** Integrate only in your own app's debug source set. Never log credentials or personal data. */
object WorkbenchDebugLog {
    private const val TAG = "Workbench"
    fun event(name: String, detail: String? = null) {
        if (BuildConfig.DEBUG) Log.d(TAG, if (detail.isNullOrBlank()) name else "${'$'}name: ${'$'}detail")
    }
}
""".trimIndent()

    private fun providerTemplate() = """
# FileProvider 集成模板

先将以下片段合并到自有应用的 AndroidManifest.xml 的 <application> 节点中，并将 `[applicationId]` 替换为真实应用 ID。

```xml
<provider
    android:name="androidx.core.content.FileProvider"
    android:authorities="[applicationId].workbench.files"
    android:exported="false"
    android:grantUriPermissions="true">
    <meta-data
        android:name="android.support.FILE_PROVIDER_PATHS"
        android:resource="@xml/workbench_file_paths" />
</provider>
```

另存为 `res/xml/workbench_file_paths.xml`：

```xml
<paths xmlns:android="http://schemas.android.com/apk/res/android">
    <files-path name="exports" path="exports/" />
</paths>
```

仅向 FileProvider 暴露确实需要分享的最小目录；不要使用宽泛的根路径。
""".trimIndent()
}
