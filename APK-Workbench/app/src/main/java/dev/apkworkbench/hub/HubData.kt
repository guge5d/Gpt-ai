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

    fun displayName(uri: Uri): String = Importer.cleanName(rawName(uri))

    private fun rawName(uri: Uri): String = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "file"

    private fun <T> withWork(block: (File) -> T): T {
        val work = File(context.cacheDir, "hub-${UUID.randomUUID()}").apply { mkdirs() }
        try {
            return block(work)
        } finally {
            work.deleteRecursively()
        }
    }

    private fun copyIn(uri: Uri, file: File): File {
        val input = context.contentResolver.openInputStream(uri) ?: throw ImportException("无法读取文件")
        input.use { src -> file.outputStream().use { Importer.copyLimited(src, it, Importer.MAX_UNPACKED) } }
        return file
    }

    private fun <T> staged(uri: Uri, block: (File, String, File) -> T): T =
        withWork { work -> block(copyIn(uri, File(work, "input")), displayName(uri), work) }

    /** One entry point for every package format and for .awproj project bundles. Returns the project id. */
    fun import(uri: Uri, progress: (String) -> Unit): String = staged(uri) { file, name, work ->
        if (isBundle(file)) store.import(file).also { republish(it) } else ingest(file, name, work, progress)
    }

    /** Base + split APKs picked together become one project. */
    fun importMany(uris: List<Uri>, progress: (String) -> Unit): String {
        if (uris.size == 1) return import(uris[0], progress)
        return withWork { work ->
            val files = uris.mapIndexed { i, uri -> displayName(uri) to copyIn(uri, File(work, "in-$i")) }
            val packed = File(work, "input")
            progress("合并 ${files.size} 个文件…")
            Importer.pack(files, packed)
            ingest(packed, "${files.first().first} 等 ${files.size} 个文件.apks", work, progress)
        }
    }

    data class Installed(val packageName: String, val label: String)

    fun installedApps(): List<Installed> {
        val pm = context.packageManager
        return pm.getInstalledApplications(0)
            .filter { it.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM == 0 }
            .map { Installed(it.packageName, pm.getApplicationLabel(it).toString()) }
            .sortedBy { it.label.lowercase() }
    }

    fun importInstalled(app: Installed, progress: (String) -> Unit): String = withWork { work ->
        val info = context.packageManager.getApplicationInfo(app.packageName, 0)
        val paths = listOf(info.sourceDir) + info.splitSourceDirs.orEmpty()
        progress("读取安装包…")
        val input = File(work, "input")
        if (paths.size == 1) File(paths[0]).copyTo(input)
        else Importer.pack(paths.map { File(it).name to File(it) }, input)
        ingest(input, "${app.label}${if (paths.size == 1) ".apk" else ".apks"}", work, progress)
    }

    private fun ingest(file: File, name: String, work: File, progress: (String) -> Unit): String {
        progress("识别格式…")
        val opened = Importer.open(file, name, File(work, "parts"))
        val analysis = analyzer.analyze(opened, file, name, progress)
        val id = store.save(analysis)
        val source = sourceFile(id)
        source.parentFile!!.mkdirs()
        if (!file.renameTo(source)) file.copyTo(source, overwrite = true)
        publishSnapshot(analysis)
        return id
    }

    /** The installable APK of a project; for split containers the base APK is unpacked into the cache. */
    fun baseApk(id: String): File? {
        val source = sourceFile(id)
        if (!source.isFile) return null
        val dir = File(context.cacheDir, "base/$id")
        val opened = runCatching { Importer.open(source, store.load(id).name, dir) }.getOrNull() ?: return null
        val apk = opened.format != PackageFormat.AAB && opened.format != PackageFormat.DEX && opened.format != PackageFormat.ARCHIVE && opened.format != PackageFormat.SINGLE
        return if (apk) opened.parts.firstOrNull { it.isBase }?.file else null
    }

    /** Keeps the toolbox, AI tools and MCP endpoint looking at the same data as the project screen. */
    private fun republish(id: String) = publishSnapshot(store.load(id), store.evidence(id), store.notes(id))

    fun addEvidence(id: String, items: List<Evidence>): Int {
        val added = store.addEvidence(id, items)
        if (added > 0) republish(id)
        return added
    }

    fun search(id: String, query: String): List<SearchHit> {
        val source = sourceFile(id)
        require(source.isFile) { "这个项目没有保存原始文件（例如从项目包导入的），无法搜索代码" }
        val name = store.load(id).name
        return withWork { work -> Search.run(source, name, query, work) }
    }

    private fun isBundle(file: File): Boolean = runCatching {
        ZipFile(file).use { it.getEntry("checksums.json") != null && it.getEntry("analysis.json") != null }
    }.getOrDefault(false)

    /** Makes the analysis visible to the toolbox, its AI tools and the local MCP endpoint. */
    fun publishSnapshot(a: Analysis, evidence: List<Evidence> = emptyList(), notes: String = "") {
        val db = RuntimeEventDatabase(context)
        try {
            db.saveAnalysisSnapshot(a.sha256, a.name, Reports.markdown(a, evidence, notes).take(400_000),
                a.entries.take(5000), a.endpoints.map { it.host })
        } finally {
            db.close()
        }
    }

    fun importEvidence(id: String, uri: Uri): Int = staged(uri) { file, name, _ -> addEvidence(id, Evidence.fromFile(file, name)) }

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
            db.listSessions(1000).filter {
                it.apkSha256.equals(a.sha256, true) || (a.packageName.isNotEmpty() && it.packageName == a.packageName)
            }.forEach { s ->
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

        val added = addEvidence(id, live + sandbox + web)
        return "新增 $added 条（LiveTrace ${live.size} · 沙箱会话 ${sandbox.size} · 网页归档 ${web.size}）"
    }
}
