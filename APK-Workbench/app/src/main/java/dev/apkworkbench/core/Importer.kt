package dev.apkworkbench.core

import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

enum class PackageFormat(val label: String) {
    APK("APK"), APKS("APKS 分包集合"), XAPK("XAPK"), APKM("APKM"), AAB("Android App Bundle"),
    DEX("DEX"), ZIP_OF_APKS("ZIP 内含 APK"),
    ARCHIVE("ZIP / JAR / AAR"), SINGLE("单个文件（SO / XML）")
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

    private val renamed = Regex("(?i)\\.(apk|apks|xapk|apkm|aab|zip|dex|jar|aar|so|gz|tgz|tar|awproj)(?:[ _.\\-]*(?:\\(\\d{1,4}\\)|\\d{1,4}))+$")

    /**
     * Chat apps, browsers and download managers often save "x.apk" as "x.apk.1",
     * "x.apk.1.1" or "x.apk(2)". Restores the real extension; other names are unchanged.
     */
    fun cleanName(name: String): String = renamed.replace(name.trim()) { "." + it.groupValues[1] }

    fun open(source: File, displayName: String, workDir: File): ImportResult = detect(source, cleanName(displayName), workDir)

    private fun detect(source: File, displayName: String, workDir: File): ImportResult {
        if (!source.isFile || source.length() < 8) throw ImportException("文件为空或无法读取")
        val magic = ByteArray(8).also { head -> source.inputStream().use { it.read(head) } }
        if (magic[0] == 'd'.code.toByte() && magic[1] == 'e'.code.toByte() && magic[2] == 'x'.code.toByte() && magic[3] == '\n'.code.toByte())
            return ImportResult(PackageFormat.DEX, listOf(Part(displayName, source, true)), emptyList(), emptyList())
        if (magic[0] == 0x1f.toByte() && magic[1] == 0x8b.toByte()) return open(ungzip(source, workDir), displayName.removeSuffix(".gz").removeSuffix(".tgz"), File(workDir, "gz"))
        if (isTar(source)) return open(untar(source, workDir), "$displayName.apks", File(workDir, "tar"))
        val elf = magic[0] == 0x7f.toByte() && magic[1] == 'E'.code.toByte() && magic[2] == 'L'.code.toByte() && magic[3] == 'F'.code.toByte()
        if (elf || BinaryXml.isBinary(magic + byteArrayOf(0)) || String(magic).trimStart('\uFEFF', ' ', '\n', '\r').startsWith("<")) {
            // Wrap a lone library or manifest so the normal scanner handles it.
            val name = if (elf) "lib/unknown/" + displayName.substringAfterLast('/') else "AndroidManifest.xml"
            workDir.mkdirs()
            val wrapped = File(workDir, "single.zip")
            pack(listOf(name to source), wrapped)
            return ImportResult(PackageFormat.SINGLE, listOf(Part(displayName, wrapped, true)), emptyList(), emptyList())
        }
        if (magic[0] != 'P'.code.toByte() || magic[1] != 'K'.code.toByte()) {
            val hint = if (displayName.endsWith(".apkm", true)) "旧版 APKM 是加密容器，请先用 APKMirror Installer 导出为 APKS。" else "支持 APK / APKS / XAPK / APKM / AAB / ZIP / JAR / AAR / DEX / SO / XML / tar.gz。"
            throw ImportException("无法识别的文件格式。$hint")
        }
        val zip = try { ZipFile(source) } catch (e: Exception) { throw ImportException("压缩包损坏：${e.message}") }
        zip.use {
            if (zip.size() > MAX_ENTRIES) throw ImportException("条目数超过 $MAX_ENTRIES")
            val single = { format: PackageFormat -> ImportResult(format, listOf(Part(displayName, source, true)), emptyList(), emptyList()) }
            if (zip.getEntry("BundleConfig.pb") != null && zip.getEntry("base/manifest/AndroidManifest.xml") != null) return single(PackageFormat.AAB)
            if (zip.getEntry("AndroidManifest.xml") != null) return single(PackageFormat.APK)

            val all = zip.entries().asSequence().filter { !it.isDirectory }.toList()
            val apks = all.filter { cleanName(it.name).endsWith(".apk", true) }.sortedBy { it.name }
            if (apks.isEmpty()) {
                if (all.isEmpty()) throw ImportException("压缩包是空的")
                val parts = arrayListOf(Part(displayName, source, true))
                zip.getEntry("classes.jar")?.let { jar ->
                    workDir.mkdirs()
                    val out = File(workDir, "classes.jar")
                    extract(zip, jar, out, MAX_UNPACKED)
                    parts.add(Part("classes.jar", out, false))
                }
                return ImportResult(PackageFormat.ARCHIVE, parts, emptyList(), listOf("按普通压缩包扫描：Java .class 只做网址和密钥扫描，不解析字节码。"))
            }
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
            val extras = all.filter { !cleanName(it.name).endsWith(".apk", true) }.map { it.name }.take(500)
            val warnings = ArrayList<String>()
            if (extras.any { it.endsWith(".obb", true) }) warnings.add("包含 OBB 数据文件：仅列出，未分析内容。")
            if (files.count { it.first.contains("standalone", true) } > 1) warnings.add("包含多个 standalone APK 变体，结果是它们的并集。")
            return ImportResult(format, files.map { (n, f) -> Part(n, f, n == base) }.sortedByDescending { it.isBase }, extras, warnings)
        }
    }

    /**
     * Files picked together: split APKs of one app build belong to one project, everything
     * else (different apps, other containers) is analysed separately.
     */
    fun groupSplits(files: List<Pair<String, File>>): List<List<Pair<String, File>>> {
        var other = 0
        return files.groupBy { (_, file) ->
            runCatching {
                ZipFile(file).use { zip ->
                    val manifest = zip.getEntry("AndroidManifest.xml")!!
                    require(manifest.size <= 8L * 1024 * 1024)
                    val attrs = BinaryXml.parse(zip.getInputStream(manifest).use { it.readBytes() }).attrs
                    "${attrs.getValue("package")}\u0000${attrs["versionCode"]}"
                }
            }.getOrElse { "file-${other++}" }
        }.values.toList()
    }

    /** Packs several files (base + split APKs picked together) into one deterministic container. */
    fun pack(files: List<Pair<String, File>>, out: File) {
        require(files.size in 1..MAX_PARTS) { "一次最多选择 $MAX_PARTS 个文件" }
        val used = HashSet<String>()
        java.util.zip.ZipOutputStream(out.outputStream()).use { zip ->
            var total = 0L
            files.sortedBy { it.first }.forEach { (name, file) ->
                var entry = name.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." && it != ".." }.joinToString("/").ifEmpty { "file" }
                var n = 1
                while (!used.add(entry)) entry = "${n++}-$entry"
                zip.putNextEntry(ZipEntry(entry).apply { time = 315532800000L })
                total += file.inputStream().use { copyLimited(it, zip, MAX_UNPACKED - total) }
                zip.closeEntry()
            }
        }
    }

    private fun ungzip(source: File, workDir: File): File {
        workDir.mkdirs()
        val out = File(workDir, "gunzipped")
        java.util.zip.GZIPInputStream(source.inputStream()).use { input -> out.outputStream().use { copyLimited(input, it, MAX_UNPACKED) } }
        if (out.length() < 8) throw ImportException("压缩内容为空")
        if (out.inputStream().use { it.read() == 0x1f && it.read() == 0x8b }) throw ImportException("不支持多层 gzip")
        return out
    }

    private fun isTar(f: File): Boolean = f.length() > 512 && java.io.RandomAccessFile(f, "r").use {
        val b = ByteArray(5); it.seek(257); it.readFully(b); String(b) == "ustar"
    }

    /** Extracts only package files from a tar and repacks them as one container. */
    private fun untar(source: File, workDir: File): File {
        workDir.mkdirs()
        val found = ArrayList<Pair<String, File>>()
        java.io.RandomAccessFile(source, "r").use { raf ->
            var pos = 0L
            val header = ByteArray(512)
            while (pos + 512 <= raf.length()) {
                raf.seek(pos); raf.readFully(header)
                if (header[0] == 0.toByte()) break
                val name = String(header, 0, 100).substringBefore('\u0000')
                val size = String(header, 124, 11).trim('\u0000', ' ').toLongOrNull(8) ?: throw ImportException("tar 头损坏")
                if (size < 0 || pos + 512 + size > raf.length()) throw ImportException("tar 条目越界")
                if (header[156].toInt().let { it == 0 || it == '0'.code } && cleanName(name).let { it.endsWith(".apk", true) || it.endsWith(".dex", true) }) {
                    if (found.size >= MAX_PARTS) throw ImportException("分包数量超过 $MAX_PARTS")
                    val out = File(workDir, "tar-${found.size}")
                    raf.seek(pos + 512)
                    out.outputStream().use { o ->
                        var left = size
                        val buf = ByteArray(65536)
                        while (left > 0) { val n = minOf(left, buf.size.toLong()).toInt(); raf.readFully(buf, 0, n); o.write(buf, 0, n); left -= n }
                    }
                    found.add(name to out)
                }
                pos += 512 + (size + 511) / 512 * 512
            }
        }
        if (found.isEmpty()) throw ImportException("tar 里没有 APK 或 DEX")
        return File(workDir, "from-tar.zip").also { pack(found, it) }
    }

    private fun hasDex(file: File) = runCatching { ZipFile(file).use { it.getEntry("classes.dex") != null } }.getOrDefault(false)

    /** Streams an entry to disk, enforcing the real (not declared) size. */
    fun extract(zip: ZipFile, entry: ZipEntry, out: File, limit: Long): Long =
        zip.getInputStream(entry).use { input -> out.outputStream().use { output -> copyLimited(input, output, limit) } }

    fun copyLimited(input: InputStream, output: java.io.OutputStream, limit: Long): Long {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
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
