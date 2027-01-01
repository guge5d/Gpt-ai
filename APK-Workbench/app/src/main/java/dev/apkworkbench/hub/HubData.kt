package dev.apkworkbench.hub

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import dev.apkworkbench.core.*
import dev.apkworkbench.runtime.store.RuntimeEventDatabase
import java.io.File
import java.util.UUID
import java.util.zip.ZipFile

/** Bridges the pure core to Android storage and to the data the three tools already keep. */
internal class HubData(private val context: Context) {
    val store = ProjectStore(File(context.filesDir, "hub/projects"))
    private val analyzer by lazy {
        fun asset(n: String) = context.assets.open("knowledge/$n").bufferedReader().use { it.readText() }
        Analyzer(Knowledge(asset("permissions.json"), asset("ads.json")))
    }

    fun sourceFile(id: String) = File(context.filesDir, "hub/sources/$id.bin")

    private fun displayName(uri: Uri): String = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "file"

    private fun <T> staged(uri: Uri, block: (File, String, File) -> T): T {
        val work = File(context.cacheDir, "hub-${UUID.randomUUID()}").apply { mkdirs() }
        try {
            val file = File(work, "input")
            val input = context.contentResolver.openInputStream(uri) ?: throw ImportException("无法读取文件")
            input.use { src -> file.outputStream().use { Importer.copyLimited(src, it, Importer.MAX_UNPACKED) } }
            return block(file, displayName(uri), work)
        } finally {
            work.deleteRecursively()
        }
    }

    /** One entry point for every package format and for .awproj project bundles. Returns the project id. */
    fun import(uri: Uri, progress: (String) -> Unit): String = staged(uri) { file, name, work ->
        if (isBundle(file)) return@staged store.import(file)
        progress("识别格式…")
        val opened = Importer.open(file, name, File(work, "parts"))
        val analysis = analyzer.analyze(opened, file, name, progress)
        val id = store.save(analysis)
        val source = sourceFile(id)
        source.parentFile!!.mkdirs()
        if (!file.renameTo(source)) file.copyTo(source, overwrite = true)
        publishSnapshot(analysis)
        id
    }

    private fun isBundle(file: File): Boolean = runCatching {
        ZipFile(file).use { it.getEntry("checksums.json") != null && it.getEntry("analysis.json") != null }
    }.getOrDefault(false)

    /** Makes the analysis visible to the toolbox, its AI tools and the local MCP endpoint. */
    fun publishSnapshot(a: Analysis) {
        val db = RuntimeEventDatabase(context)
        try {
            db.saveAnalysisSnapshot(a.sha256, a.name, Reports.markdown(a, emptyList(), "").take(400_000),
                a.entries.take(5000), a.endpoints.map { it.host })
        } finally {
            db.close()
        }
    }

    fun importEvidence(id: String, uri: Uri): Int = staged(uri) { file, name, _ -> store.addEvidence(id, Evidence.fromFile(file, name)) }

    /** Pulls what LiveTrace, the sandbox sessions and WebForge already recorded for this target. */
    fun sync(id: String): String {
        val a = store.load(id)
        val hosts = a.endpoints.map { it.host }.toSet()

        val liveFiles = listOf(File(context.filesDir, "events.jsonl")) +
            File(context.filesDir, "investigation-projects").listFiles().orEmpty().map { File(it, "events.jsonl") }
        val live = liveFiles.filter { it.isFile }.flatMap { f ->
            f.bufferedReader().use { Evidence.fromJsonLines(it.lineSequence(), "livetrace") }
        }.filter { a.packageName.isNotEmpty() && it.packageName == a.packageName }

        val sandbox = ArrayList<Evidence>()
        val db = RuntimeEventDatabase(context)
        try {
            db.listSessions(1000).filter { it.apkSha256.equals(a.sha256, true) }.forEach { s ->
                db.listEvents(s.sessionId, 5000).forEach { e ->
                    sandbox.add(Evidence(e.id, e.timestampEpochMs, "workbench:${e.collector}", e.category.name,
                        "${e.action} ${e.subject.orEmpty()}".trim(), e.attributes.entries.joinToString("; ") { "${it.key}=${it.value}" },
                        e.packageName.orEmpty(), e.confidence.name))
                }
            }
        } finally {
            db.close()
        }

        // Web captures have no package name, so only resources on hosts this APK mentions are linked.
        val web = dev.webforge.studio.ArchiveLibrary(context).list().take(20).flatMap { entry ->
            runCatching { Evidence.fromFile(File(entry.filePath), entry.fileName) }.getOrDefault(emptyList())
        }.filter { Uri.parse(it.title).host?.lowercase() in hosts }

        val added = store.addEvidence(id, live + sandbox + web)
        return "新增 $added 条（LiveTrace ${live.size} · 沙箱会话 ${sandbox.size} · 网页归档 ${web.size}）"
    }

    /** Preselects this package as LiveTrace's capture target. */
    fun targetLiveTrace(a: Analysis) {
        if (a.packageName.isEmpty()) return
        context.getSharedPreferences("livetrace", 0).edit()
            .putString("target_package", a.packageName).putString("target_label", a.packageName).apply()
    }
}
