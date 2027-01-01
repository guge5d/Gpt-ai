package dev.webforge.studio

import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

/** Safely extracts a bounded archive into app cache for file:// preview. */
object OfflineArchivePreview {
    private const val MAX_ENTRIES = 5000
    private const val MAX_TOTAL_BYTES = 350L * 1024L * 1024L

    fun extract(archive: File, destination: File): File {
        if (!archive.isFile) throw IOException("归档文件不存在")
        destination.deleteRecursively()
        if (!destination.mkdirs() && !destination.isDirectory) throw IOException("无法创建预览目录")
        var count = 0
        var total = 0L
        try {
            ZipFile(archive).use { zip ->
                val root = destination.canonicalFile
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    count++
                    if (count > MAX_ENTRIES) throw IOException("归档条目超过安全限制")
                    val output = File(root, entry.name).canonicalFile
                    if (output.path != root.path && !output.path.startsWith(root.path + File.separator)) {
                        throw IOException("归档包含越界路径")
                    }
                    if (entry.isDirectory) {
                        if (!output.mkdirs() && !output.isDirectory) throw IOException("无法创建目录")
                        continue
                    }
                    output.parentFile?.let { if (!it.mkdirs() && !it.isDirectory) throw IOException("无法创建资源目录") }
                    zip.getInputStream(entry).use { input ->
                        output.outputStream().buffered().use { stream ->
                            val buffer = ByteArray(16 * 1024)
                            while (true) {
                                val n = input.read(buffer)
                                if (n < 0) break
                                total += n
                                if (total > MAX_TOTAL_BYTES) throw IOException("解压总大小超过安全限制")
                                stream.write(buffer, 0, n)
                            }
                        }
                    }
                }
            }
            val index = File(destination.canonicalFile, "index.html")
            if (!index.isFile) throw IOException("归档缺少 index.html")
            return index
        } catch (error: Exception) {
            destination.deleteRecursively()
            throw error
        }
    }
}
