package dev.apkworkbench

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import net.dongliu.apk.parser.ApkFile
import org.json.JSONArray
import org.json.JSONObject
import org.jf.baksmali.Baksmali
import org.jf.baksmali.BaksmaliOptions
import org.jf.dexlib2.DexFileFactory
import org.jf.dexlib2.Opcodes
import java.io.File
import java.util.zip.ZipFile

data class AnalysisResult(
    val name: String,
    val entries: List<String>,
    val report: String,
    val endpoints: List<String> = emptyList()
)

object ApkAnalyzer {
    private val domainRegex = Regex("(?i)(?<![a-z0-9_-])(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,24}(?![a-z0-9_-])")
    private val ipv4Regex = Regex("(?<![0-9])(?:[0-9]{1,3}\\.){3}[0-9]{1,3}(?![0-9])")
    private val ipv6Regex = Regex("(?i)(?<![0-9a-f:])(?:[0-9a-f]{1,4}:){2,7}[0-9a-f:]{1,4}(?![0-9a-f:])")

    private val adMarkers = linkedMapOf(
        "Google AdMob / Google Mobile Ads" to listOf("com.google.android.gms.ads", "com.google.ads", "google_mobile_ads"),
        "AppLovin" to listOf("com.applovin", "applovin-sdk"),
        "Unity Ads" to listOf("com.unity3d.ads", "unityads"),
        "Meta Audience Network" to listOf("com.facebook.ads", "audience_network"),
        "ironSource / LevelPlay" to listOf("com.ironsource", "com.unity3d.mediation"),
        "Pangle" to listOf("com.bytedance.sdk.openadsdk", "pangle"),
        "Mintegral" to listOf("com.mbridge.msdk", "mintegral"),
        "Huawei Ads" to listOf("com.huawei.hms.ads", "hms-ads"),
        "Baidu MobAds" to listOf("com.baidu.mobads", "mobads"),
        "穿山甲 / 巨量引擎" to listOf("com.bytedance.sdk", "adsdk"),
        "快手广告" to listOf("com.kwad.sdk", "kwad"),
        "小米广告" to listOf("com.miui.systemadsolution", "miad"),
        "TopOn 聚合广告" to listOf("com.topon", "topon"),
        "TradPlus 聚合广告" to listOf("com.tradplus", "tradplus"),
        "GroMore 聚合广告" to listOf("com.bytedance.msdk", "gromore"),
        "Chartboost" to listOf("com.chartboost.sdk", "chartboost"),
        "InMobi" to listOf("com.inmobi", "inmobi"),
        "Vungle / Liftoff" to listOf("com.vungle", "liftoff"),
        "Yandex Ads" to listOf("com.yandex.mobile.ads", "yandex.mobile.ads"),
        "Sigmob" to listOf("com.sigmob", "sigmob")
    )

    fun inspect(context: Context, uri: Uri): AnalysisResult {
        val displayName = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (column >= 0) cursor.getString(column) else null
                } else null
            }
        }.getOrNull()
        val name = dev.apkworkbench.core.Importer.cleanName(
            displayName?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment?.substringAfterLast("/") ?: "selected-file"
        )
        val temp = File(context.cacheDir, "incoming-${System.nanoTime()}")
        return try {
            val input = context.contentResolver.openInputStream(uri)
                ?: return AnalysisResult(name, emptyList(), "无法读取文件。")
            input.use { source -> temp.outputStream().use { out -> source.copyTo(out) } }
            when {
                name.endsWith(".apk", true) || name.endsWith(".zip", true) -> inspectArchive(context, name, temp)
                name.endsWith(".dex", true) -> inspectDex(context, name, temp)
                name.endsWith(".json", true) -> inspectJson(name, temp)
                name.endsWith(".xml", true) || name.endsWith(".smali", true) -> inspectText(name, temp)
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
            val assets = all.filter { it.startsWith("assets/") }
            val native = all.filter { it.endsWith(".so", true) }
            val scanText = StringBuilder()
            val endpoints = linkedSetOf<String>()
            val scanEntries = zip.entries().asSequence().filter { !it.isDirectory }
            scanEntries.forEach { entry ->
                if (entry.size < 0 || entry.size > 12L * 1024 * 1024) return@forEach
                val bytes = zip.getInputStream(entry).use { it.readBytes() }
                val text = bytes.toString(Charsets.ISO_8859_1)
                if (scanText.length < 8_000_000) scanText.append(text).append('\n')
                collectEndpoints(text, endpoints)
            }

            val manifest = try {
                ApkFile(file).use { it.manifestXml ?: "" }
            } catch (e: Exception) {
                ""
            }
            val permissions = parsePermissions(manifest)
            val appDefinedPermissions = parseDeclaredPermissions(manifest)
            val ads = adMarkers.filterValues { markers ->
                markers.any { marker -> scanText.contains(marker, ignoreCase = true) }
            }.keys.toList()
            val output = newOutputDirectory(context, name)
            val dexReports = mutableListOf<String>()
            dexNames.forEach { dexName ->
                val dexEntry = zip.getEntry(dexName)
                if (dexEntry == null || dexEntry.size !in 1..(128L * 1024 * 1024)) {
                    dexReports += "$dexName：跳过（DEX 缺失、为空或超过 128 MiB 安全上限）"
                } else {
                    val dexFile = File(context.cacheDir, "dex-${System.nanoTime()}.dex")
                    try {
                        zip.getInputStream(dexEntry).use { source ->
                            dexFile.outputStream().use { source.copyTo(it) }
                        }
                        val target = File(output, dexName.substringBeforeLast('.').replace('/', '_'))
                        val result = disassemble(dexFile, target)
                        dexReports += "$dexName：${if (result.success) "反汇编成功" else "反汇编失败"}；类文件 ${result.classes}${result.error?.let { "；$it" } ?: ""}"
                    } finally {
                        dexFile.delete()
                    }
                }
            }

            val report = buildString {
                appendLine("容器：$name")
                appendLine("条目：${all.size}    DEX：${dexNames.size}    Assets：${assets.size}    Native 库：${native.size}")
                appendLine("分析模式：本地静态扫描；不会执行 APK 代码")
                appendLine()
                appendLine("【权限审计】")
                if (manifest.isBlank()) appendLine("Manifest 解码失败或不存在，权限清单暂不可用。")
                else if (permissions.isEmpty()) appendLine("未发现 uses-permission 声明。")
                else permissions.forEach { permission ->
                    appendLine("• $permission")
                    appendLine("  ${permissionDescription(permission)}")
                }
                if (appDefinedPermissions.isNotEmpty()) {
                    appendLine("应用自身定义的权限：")
                    appDefinedPermissions.forEach { appendLine("• $it") }
                }
                appendLine()
                appendLine("【广告 SDK 识别】")
                if (ads.isEmpty()) appendLine("未命中当前特征库；不代表 APK 不含广告。")
                else ads.forEach { appendLine("• $it") }
                appendLine()
                appendLine("【DEX 反汇编】")
                if (dexReports.isEmpty()) appendLine("未发现 classes*.dex。")
                else dexReports.forEach { appendLine(it) }
                appendLine("Smali 输出目录：${output.absolutePath}")
                appendLine()
                appendLine("【网络端点】")
                appendLine("发现域名/IP：${endpoints.size} 个。下方清单仅显示地址；连接状态可由用户主动检测。")
            }
            val smaliFiles = output.walkTopDown().filter { it.isFile && it.extension == "smali" }
                .map { "smali/${it.relativeTo(output).path}" }.toList()
            return AnalysisResult(name, (all.take(5000) + smaliFiles).distinct(), report, endpoints.toList())
        }
    }

    private fun collectEndpoints(text: String, into: MutableSet<String>) {
        domainRegex.findAll(text).forEach { match ->
            val host = match.value.trimEnd('.').lowercase()
            if (!host.endsWith(".xml") && !host.endsWith(".json") && !host.endsWith(".png") &&
                !host.endsWith(".jpg") && !host.endsWith(".class") && !host.endsWith(".dex")) into.add(host)
        }
        ipv4Regex.findAll(text).forEach { match ->
            val parts = match.value.split('.').mapNotNull { it.toIntOrNull() }
            if (parts.size == 4 && parts.all { it in 0..255 }) into.add(match.value)
        }
        ipv6Regex.findAll(text).forEach { match -> into.add(match.value.lowercase()) }
    }

    private fun parsePermissions(manifest: String): List<String> {
        val regex = Regex("<uses-permission(?:-sdk-23|-sdk-m)?\\b[^>]*?android:name\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
        return regex.findAll(manifest).map { it.groupValues[1] }.distinct().sorted().toList()
    }

    private fun parseDeclaredPermissions(manifest: String): List<String> {
        val regex = Regex("""<permission\s+[^>]*?android:name\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        return regex.findAll(manifest).map { it.groupValues[1] }.distinct().sorted().toList()
    }

    private fun permissionDescription(permission: String): String {
        val common = mapOf(
            "android.permission.INTERNET" to "Android 通用 · 网络访问；允许应用建立网络连接。",
            "android.permission.ACCESS_NETWORK_STATE" to "Android 通用 · 网络状态；读取当前网络连接状态。",
            "android.permission.ACCESS_FINE_LOCATION" to "Android 通用 · 精确位置；可能获取精确地理位置。",
            "android.permission.ACCESS_COARSE_LOCATION" to "Android 通用 · 大致位置；可能获取粗略地理位置。",
            "android.permission.CAMERA" to "Android 通用 · 摄像头；允许访问摄像头。",
            "android.permission.RECORD_AUDIO" to "Android 通用 · 麦克风；允许录制音频。",
            "android.permission.READ_CONTACTS" to "Android 通用 · 联系人；读取通讯录数据。",
            "android.permission.READ_PHONE_STATE" to "Android 通用 · 电话状态；可读取设备电话状态等信息。",
            "android.permission.READ_SMS" to "Android 通用 · 短信；读取短信内容，敏感权限。",
            "android.permission.SEND_SMS" to "Android 通用 · 短信；发送短信，可能产生资费。",
            "android.permission.READ_CALL_LOG" to "Android 通用 · 通话记录；读取通话记录，敏感权限。",
            "android.permission.WRITE_EXTERNAL_STORAGE" to "Android 通用 · 存储；旧版外部存储写入权限。",
            "android.permission.READ_MEDIA_IMAGES" to "Android 13+ · 媒体；读取图片。",
            "android.permission.READ_MEDIA_VIDEO" to "Android 13+ · 媒体；读取视频。",
            "android.permission.READ_MEDIA_AUDIO" to "Android 13+ · 媒体；读取音频。",
            "android.permission.POST_NOTIFICATIONS" to "Android 13+ · 通知；允许发送通知。",
            "android.permission.SYSTEM_ALERT_WINDOW" to "Android 特殊访问 · 悬浮窗；可在其他应用上层显示窗口。",
            "android.permission.REQUEST_INSTALL_PACKAGES" to "Android 特殊访问 · 安装应用；允许请求安装 APK。",
            "android.permission.MANAGE_EXTERNAL_STORAGE" to "Android 特殊访问 · 所有文件访问；可广泛管理共享存储文件。",
            "android.permission.BIND_ACCESSIBILITY_SERVICE" to "Android 特殊权限 · 无障碍服务绑定；能力较强，需重点审查。",
            "android.permission.QUERY_ALL_PACKAGES" to "Android · 应用可见性；查询设备上较广泛的已安装应用。"
        )
        common[permission]?.let { return it }
        val vendor = when {
            permission.startsWith("com.huawei.") || permission.startsWith("com.hihonor.") ||
                permission.startsWith("com.honor.") || permission.startsWith("huawei.permission.") ||
                permission.startsWith("honor.permission.") -> "华为/荣耀厂商扩展权限"
            permission.startsWith("com.miui.") || permission.startsWith("miui.permission.") -> "小米/MIUI 厂商扩展权限"
            permission.startsWith("com.oppo.") || permission.startsWith("oplus.permission.") ||
                permission.startsWith("com.coloros.") || permission.startsWith("oppo.permission.") -> "OPPO/ColorOS/一加厂商扩展权限"
            permission.startsWith("com.vivo.") || permission.startsWith("com.iqoo.") || permission.startsWith("vivo.permission.") -> "vivo/iQOO 厂商扩展权限"
            permission.startsWith("com.samsung.") || permission.startsWith("com.sec.") || permission.startsWith("samsung.permission.") -> "三星厂商扩展权限"
            permission.startsWith("com.meizu.") -> "魅族厂商扩展权限"
            permission.startsWith("android.permission.") -> "Android 通用权限（当前权限说明库尚未收录具体释义）"
            else -> "第三方/厂商自定义权限（需结合定义方确认）"
        }
        return "$vendor：$permission"
    }

    private data class DisassemblyResult(val success: Boolean, val classes: Int, val error: String?)

    private fun disassemble(input: File, output: File): DisassemblyResult = try {
        output.mkdirs()
        val dex = DexFileFactory.loadDexFile(input, Opcodes.getDefault())
        val options = BaksmaliOptions().apply { apiLevel = 35 }
        val success = Baksmali.disassembleDexFile(dex, output, 2, options)
        val count = output.walkTopDown().count { it.isFile && it.extension == "smali" }
        DisassemblyResult(success, count, if (success) null else "Baksmali 返回失败状态")
    } catch (e: Exception) {
        DisassemblyResult(false, 0, e.message ?: e.javaClass.simpleName)
    }

    private fun inspectDex(context: Context, name: String, file: File): AnalysisResult {
        if (file.length() !in 112..(128L * 1024 * 1024)) {
            return AnalysisResult(name, emptyList(), "DEX 文件为空、头部不完整或超过 128 MiB 安全上限。")
        }
        val bytes = file.readBytes()
        val magic = bytes.take(8).toByteArray().toString(Charsets.US_ASCII)
        if (!magic.startsWith("dex\n") || bytes.size < 112) return AnalysisResult(name, emptyList(), "未识别为有效 DEX 文件。")
        val output = newOutputDirectory(context, name)
        val result = disassemble(file, output)
        val files = output.walkTopDown().filter { it.isFile && it.extension == "smali" }.toList()
        val endpoints = linkedSetOf<String>()
        collectEndpoints(bytes.toString(Charsets.ISO_8859_1), endpoints)
        val report = "DEX：$name\n版本：${magic.substringAfter("dex\n").trimEnd(0.toChar())}\n文件大小：${bytes.size} bytes\nSmali：${if (result.success) "成功，${result.classes} 个类" else "失败：${result.error}"}"
        return AnalysisResult(name, files.map { it.relativeTo(output).path }, report, endpoints.toList())
    }

    private fun newOutputDirectory(context: Context, name: String): File {
        val safe = name.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]"), "_").take(48)
        return File(context.filesDir, "analysis/${System.currentTimeMillis()}-$safe").apply { mkdirs() }
    }

    private fun inspectJson(name: String, file: File): AnalysisResult = try {
        val text = file.readText()
        val trimmed = text.trimStart()
        val pretty = when {
            trimmed.startsWith("{") -> JSONObject(text).toString(2)
            trimmed.startsWith("[") -> JSONArray(text).toString(2)
            else -> "不是有效的 JSON 对象或数组。"
        }
        val endpoints = linkedSetOf<String>()
        collectEndpoints(text, endpoints)
        AnalysisResult(name, listOf("JSON root"), pretty.take(12000), endpoints.toList())
    } catch (e: Exception) {
        AnalysisResult(name, emptyList(), "JSON 解析失败：${e.message}")
    }

    private fun inspectText(name: String, file: File): AnalysisResult {
        val text = file.readText()
        val endpoints = linkedSetOf<String>()
        collectEndpoints(text, endpoints)
        return AnalysisResult(name, listOf(name), text.take(12000), endpoints.toList())
    }
}
