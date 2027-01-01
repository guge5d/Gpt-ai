package dev.apkworkbench.core

import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

enum class PackageFormat(val label: String) {
    APK("APK"), APKS("APKS 分包集合"), XAPK("XAPK"), APKM("APKM"), AAB("Android App Bundle"),
    DEX("DEX"), ZIP_OF_APKS("ZIP 内含 APK")
}

/** One analysable unit: an APK/AAB zip, or a bare dex. [label] is the name inside the container. */
data class Part(val label: String, val file: File, val isBase: Boolean)

data class ImportResult(val format: PackageFormat, val parts: List<Part>, val extras: List<String>, val warnings: List<String>)

class ImportException(message: String) : Exception(message)

/**
 * Detects the container format by content (the extension is only a hint) and unpacks
 * split APKs into [workDir]. Entry names are never used as file names (no zip-slip).
 */
object Importer {
    const val MAX_PARTS = 128
    const val MAX_ENTRIES = 200_000
    const val MAX_UNPACKED = 4L * 1024 * 1024 * 1024

    fun open(source: File, displayName: String, workDir: File): ImportResult {
        if (!source.isFile || source.length() < 8) throw ImportException("文件为空或无法读取")
        val magic = ByteArray(8).also { head -> source.inputStream().use { it.read(head) } }
        if (magic[0] == 'd'.code.toByte() && magic[1] == 'e'.code.toByte() && magic[2] == 'x'.code.toByte() && magic[3] == '\n'.code.toByte())
            return ImportResult(PackageFormat.DEX, listOf(Part(displayName, source, true)), emptyList(), emptyList())
        if (magic[0] != 'P'.code.toByte() || magic[1] != 'K'.code.toByte()) {
            val hint = if (displayName.endsWith(".apkm", true)) "旧版 APKM 是加密容器，请先用 APKMirror Installer 导出为 APKS。" else "支持 APK / APKS / XAPK / APKM / AAB / ZIP / DEX。"
            throw ImportException("无法识别的文件格式。$hint")
        }
        val zip = try { ZipFile(source) } catch (e: Exception) { throw ImportException("压缩包损坏：${e.message}") }
        zip.use {
            if (zip.size() > MAX_ENTRIES) throw ImportException("条目数超过 $MAX_ENTRIES")
            val single = { format: PackageFormat -> ImportResult(format, listOf(Part(displayName, source, true)), emptyList(), emptyList()) }
            if (zip.getEntry("BundleConfig.pb") != null && zip.getEntry("base/manifest/AndroidManifest.xml") != null) return single(PackageFormat.AAB)
            if (zip.getEntry("AndroidManifest.xml") != null) return single(PackageFormat.APK)

            val all = zip.entries().asSequence().filter { !it.isDirectory }.toList()
            val apks = all.filter { it.name.endsWith(".apk", true) }.sortedBy { it.name }
            if (apks.isEmpty()) throw ImportException("压缩包里没有 AndroidManifest.xml，也没有任何 APK")
            if (apks.size > MAX_PARTS) throw ImportException("分包数量超过 $MAX_PARTS")

            val format = when {
                displayName.endsWith(".xapk", true) || (zip.getEntry("manifest.json") != null) -> PackageFormat.XAPK
                displayName.endsWith(".apkm", true) || zip.getEntry("info.json") != null -> PackageFormat.APKM
                displayName.endsWith(".apks", true) || zip.getEntry("toc.pb") != null -> PackageFormat.APKS
                else -> PackageFormat.ZIP_OF_APKS
            }
            workDir.mkdirs()
            var total = 0L
            val files = apks.mapIndexed { i, e ->
                val out = File(workDir, "part-$i.apk")
                total += extract(zip, e, out, MAX_UNPACKED - total)
                e.name to out
            }
            val base = files.maxByOrNull { (name, file) ->
                val n = name.substringAfterLast('/').lowercase()
                val score = when {
                    n == "base.apk" || n == "base-master.apk" -> 3L
                    !n.startsWith("split_") && !n.startsWith("config.") && hasDex(file) -> 2L
                    hasDex(file) -> 1L
                    else -> 0L
                }
                score * MAX_UNPACKED + file.length()
            }!!.first
            val extras = all.filter { !it.name.endsWith(".apk", true) }.map { it.name }.take(500)
            val warnings = ArrayList<String>()
            if (extras.any { it.endsWith(".obb", true) }) warnings.add("包含 OBB 数据文件：仅列出，未分析内容。")
            if (files.count { it.first.contains("standalone", true) } > 1) warnings.add("包含多个 standalone APK 变体，结果是它们的并集。")
            return ImportResult(format, files.map { (n, f) -> Part(n, f, n == base) }.sortedByDescending { it.isBase }, extras, warnings)
        }
    }

    private fun hasDex(file: File) = runCatching { ZipFile(file).use { it.getEntry("classes.dex") != null } }.getOrDefault(false)

    /** Streams an entry to disk, enforcing the real (not declared) size. */
    fun extract(zip: ZipFile, entry: ZipEntry, out: File, limit: Long): Long =
        zip.getInputStream(entry).use { input -> out.outputStream().use { output -> copyLimited(input, output, limit) } }

    fun copyLimited(input: InputStream, output: java.io.OutputStream, limit: Long): Long {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return total
            total += n
            if (total > limit) throw ImportException("内容超过大小上限，可能是压缩炸弹")
            output.write(buffer, 0, n)
        }
    }

    fun sha256(file: File): String {
        val d = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) { val n = input.read(buffer); if (n < 0) break; d.update(buffer, 0, n) }
        }
        return hex(d.digest())
    }

    fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
}
