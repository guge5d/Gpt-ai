package com.apkforge.livetrace.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Human review is stored separately from immutable runtime event records. */
data class EvidenceAnnotation(
    val eventId: String,
    val verdict: String,
    val note: String,
    val updatedAt: Long
) {
    fun toJson() = JSONObject().apply {
        put("eventId", eventId); put("verdict", verdict); put("note", note); put("updatedAt", updatedAt)
    }
}

class EvidenceAnnotations(context: Context, projectId: String? = null) {
    private val root = if (projectId.isNullOrBlank()) context.filesDir else File(File(context.filesDir, "investigation-projects"), projectId)
    private val file = File(root, "evidence-annotations.jsonl")

    init {
        if (projectId == "default") {
            val legacy = File(context.filesDir, "evidence-annotations.jsonl")
            val marker = File(root, "legacy-annotations-migrated.flag")
            if (!marker.exists()) {
                if (!file.exists() && legacy.isFile && legacy.absolutePath != file.absolutePath) {
                    file.parentFile?.mkdirs()
                    runCatching { legacy.copyTo(file, overwrite = false) }
                }
                marker.parentFile?.mkdirs()
                marker.writeText("checked\n", Charsets.UTF_8)
            }
        }
    }

    @Synchronized fun readAll(): List<EvidenceAnnotation> {
        if (!file.exists()) return emptyList()
        return file.useLines { lines -> lines.mapNotNull { line -> runCatching {
            val o = JSONObject(line)
            EvidenceAnnotation(o.getString("eventId"), o.optString("verdict", "unreviewed"), o.optString("note"), o.optLong("updatedAt"))
        }.getOrNull() }.toList() }
    }

    @Synchronized fun upsert(annotation: EvidenceAnnotation) {
        require(annotation.eventId.isNotBlank() && annotation.eventId.length <= 128) { "无效事件 ID" }
        require(annotation.verdict in setOf("重要", "误匹配", "待确认", "已排除")) { "不支持的复核状态" }
        require(annotation.note.length <= 2000) { "调查备注不能超过 2000 字" }
        val all = readAll().associateBy { it.eventId }.toMutableMap()
        all[annotation.eventId] = annotation.copy(note = annotation.note.trim())
        file.parentFile?.mkdirs()
        val content = all.values.sortedBy { it.eventId }.joinToString("\n", postfix = if (all.isEmpty()) "" else "\n") { it.toJson().toString() }
        val temp = File(file.parentFile, file.name + ".tmp")
        temp.writeText(content, Charsets.UTF_8)
        if (!temp.renameTo(file)) { file.writeText(content, Charsets.UTF_8); temp.delete() }
    }

    /** Replaces the annotation ledger in one atomic write; used for verified project restore. */
    @Synchronized fun replaceAll(items: List<EvidenceAnnotation>) {
        require(items.size <= 100_000) { "人工标注数量超过 100,000 条限制" }
        val normalized = linkedMapOf<String, EvidenceAnnotation>()
        items.forEach { annotation ->
            require(annotation.eventId.isNotBlank() && annotation.eventId.length <= 128) { "无效事件 ID" }
            require(annotation.verdict in setOf("重要", "误匹配", "待确认", "已排除")) { "不支持的复核状态" }
            require(annotation.note.length <= 2000) { "调查备注不能超过 2000 字" }
            normalized[annotation.eventId] = annotation.copy(note = annotation.note.trim())
        }
        val content = normalized.values.sortedBy { it.eventId }
            .joinToString("\n", postfix = if (normalized.isEmpty()) "" else "\n") { it.toJson().toString() }
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, file.name + ".tmp")
        temp.writeText(content, Charsets.UTF_8)
        if (!temp.renameTo(file)) { file.writeText(content, Charsets.UTF_8); temp.delete() }
    }

    @Synchronized fun remove(eventId: String) {
        val remaining = readAll().filterNot { it.eventId == eventId }
        file.parentFile?.mkdirs()
        val content = remaining.joinToString("\n", postfix = if (remaining.isEmpty()) "" else "\n") { it.toJson().toString() }
        val temp = File(file.parentFile, file.name + ".tmp")
        temp.writeText(content, Charsets.UTF_8)
        if (!temp.renameTo(file)) { file.writeText(content, Charsets.UTF_8); temp.delete() }
    }

    fun toJson(): String = JSONObject().apply {
        put("schema", "apkforge.livetrace.annotations.v1")
        put("items", JSONArray().apply { readAll().forEach { put(it.toJson()) } })
        put("note", "Human review metadata; does not modify original runtime events.")
    }.toString(2)
}
