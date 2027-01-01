package com.apkforge.livetrace.data

import java.security.MessageDigest

/** SHA-256 inventory for evidence payloads. The inventory intentionally excludes itself. */
object EvidenceIntegrity {
    data class FileDigest(val path: String, val sha256: String, val sizeBytes: Long)

    fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it) }

    fun inventory(files: Map<String, ByteArray>): List<FileDigest> = files.toSortedMap().map { (path, bytes) ->
        FileDigest(path, sha256(bytes), bytes.size.toLong())
    }

    /** Returns human-readable problems; an empty list means all listed payloads match. */
    fun verify(expected: List<FileDigest>, actual: Map<String, ByteArray>): List<String> {
        val problems = mutableListOf<String>()
        expected.forEach { item ->
            val bytes = actual[item.path]
            if (bytes == null) problems += "缺少文件：${item.path}"
            else {
                if (bytes.size.toLong() != item.sizeBytes) problems += "文件大小不匹配：${item.path}"
                if (sha256(bytes) != item.sha256) problems += "SHA-256 不匹配：${item.path}"
            }
        }
        return problems
    }
}
