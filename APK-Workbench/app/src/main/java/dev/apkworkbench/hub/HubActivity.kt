package dev.apkworkbench.hub

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import dev.apkworkbench.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val TABS = listOf("概览", "发现", "代码引用", "网络", "清单", "证据", "导出")

private data class Loaded(
    val id: String, val analysis: Analysis, val evidence: List<Evidence>,
    val correlations: List<Correlation>, val notes: String
)

private data class Export(val label: String, val extension: String, val mime: String)

private val EXPORTS = listOf(
    Export("项目包（含证据和备注，可再导入）", "awproj", "application/zip"),
    Export("HTML 报告", "html", "text/html"),
    Export("Markdown 报告", "md", "text/markdown"),
    Export("JSON 全量数据", "json", "application/json"),
    Export("CSV 表格", "csv", "text/csv"),
    Export("LiveTrace 静态报告", "livetrace.json", "application/json")
)

/** Home of the merged app: one project per analysed package, shared by all tools. */
class HubActivity : ComponentActivity() {
    private val data by lazy { HubData(applicationContext) }
    private var projects by mutableStateOf<List<ProjectInfo>>(emptyList())
    private var current by mutableStateOf<Loaded?>(null)
    private var busy by mutableStateOf<String?>(null)
    private var message by mutableStateOf("")
    private var pendingExport: Export? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                Surface(Modifier.fillMaxSize()) { Screen() }
            }
        }
        if (savedInstanceState == null) handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun handle(intent: Intent?) {
        val uri = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
            else -> null
        }
        // Only content URIs: a file:// URI from another app could point into our own private files.
        if (uri?.scheme == "content") importFile(uri)
    }

    /** Runs one background job at a time and reports failures instead of crashing. */
    private fun <T> job(label: String, work: () -> T, done: (T) -> Unit) {
        if (busy != null) { message = "请等待当前任务完成"; return }
        busy = label
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                try { Result.success(work()) }
                catch (e: Exception) { Result.failure(e) }
                catch (e: OutOfMemoryError) { Result.failure(Exception("内存不足，文件过大")) }
            }
            busy = null
            result.onSuccess(done).onFailure { message = "$label 失败：${it.message ?: it.javaClass.simpleName}" }
        }
    }

    private fun refresh() {
        lifecycleScope.launch { projects = withContext(Dispatchers.IO) { data.store.list() } }
    }

    private fun load(id: String): Loaded {
        val a = data.store.load(id)
        val evidence = data.store.evidence(id)
        return Loaded(id, a, evidence, Correlator.correlate(a.endpoints, evidence), data.store.notes(id))
    }

    private fun open(id: String) = job("打开项目", { load(id) }) { current = it; message = "" }

    private fun importFile(uri: Uri) = job("导入", {
        load(data.import(uri) { step -> runOnUiThread { if (busy != null) busy = step } })
    }) { current = it; message = "已保存到项目：${it.analysis.name}"; refresh() }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun Screen() {
        val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(::importFile) }
        val loaded = current
        BackHandler(enabled = loaded != null) { current = null; refresh() }
        Scaffold(topBar = {
            TopAppBar(
                title = { Text(loaded?.analysis?.packageName?.ifEmpty { loaded.analysis.name } ?: "APK Workbench", maxLines = 1) },
                navigationIcon = { if (loaded != null) TextButton(onClick = { current = null; refresh() }) { Text("返回") } },
                actions = { TextButton(onClick = { importer.launch(arrayOf("*/*")) }, enabled = busy == null) { Text("导入") } }
            )
        }) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                busy?.let {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(it, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
                }
                if (message.isNotEmpty()) Text(message, Modifier.padding(16.dp, 4.dp), style = MaterialTheme.typography.bodySmall)
                if (loaded == null) Home { importer.launch(arrayOf("*/*")) } else key(loaded.id) { Project(loaded) }
            }
        }
    }

    @Composable
    private fun Home(onImport: () -> Unit) {
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { launch(com.apkforge.livetrace.MainActivity::class.java) }) { Text("运行时取证") }
                    OutlinedButton(onClick = { launch(dev.webforge.studio.MainActivity::class.java) }) { Text("网页采集") }
                    OutlinedButton(onClick = { launch(dev.apkworkbench.MainActivity::class.java) }) { Text("工具箱") }
                }
            }
            if (projects.isEmpty()) item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("还没有项目", style = MaterialTheme.typography.titleMedium)
                        Text("支持 APK、APKS、XAPK、APKM、AAB、含 APK 的 ZIP、DEX，以及导出的项目包（.awproj）。只做静态读取，不执行其中代码。")
                        Button(onClick = onImport) { Text("选择文件") }
                    }
                }
            }
            items(projects, key = { it.id }) { p ->
                Card(Modifier.fillMaxWidth().clickable { open(p.id) }) {
                    Column(Modifier.padding(12.dp)) {
                        Text(p.title, style = MaterialTheme.typography.titleMedium)
                        Text("${p.packageName} ${p.versionName}", style = MaterialTheme.typography.bodySmall)
                        Text("证据 ${p.evidenceCount} 条", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }

    private fun launch(target: Class<*>) = startActivity(Intent(this, target))

    @Composable
    private fun Project(p: Loaded) {
        var tab by remember { mutableIntStateOf(0) }
        var query by remember { mutableStateOf("") }
        ScrollableTabRow(selectedTabIndex = tab, edgePadding = 8.dp) {
            TABS.forEachIndexed { i, t -> Tab(selected = i == tab, onClick = { tab = i; query = "" }, text = { Text(t) }) }
        }
        if (tab in 2..5) OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(16.dp, 4.dp), label = { Text("筛选") }, singleLine = true)
        fun match(s: String) = query.isBlank() || s.contains(query, ignoreCase = true)
        when (tab) {
            0 -> Overview(p)
            1 -> Blocks(p.analysis.findings.map { "[${it.severity}] ${it.title}" to (listOf(it.detail) + it.locations).joinToString("\n") })
            2 -> Blocks(p.analysis.apiUses.map { u ->
                "${u.category} · ${u.api.substringBeforeLast('.').substringAfterLast('.')}.${u.api.substringAfterLast('.')} × ${u.count}" to u.callers.joinToString("\n")
            }.filter { match(it.first) || match(it.second) })
            3 -> {
                val hits = p.correlations.associateBy { it.host }
                Blocks(p.analysis.endpoints.filter { e -> match(e.host) || e.urls.any(::match) }.map { e ->
                    val seen = hits[e.host]?.let { " · 证据 ${it.evidence.size}" }.orEmpty()
                    (e.host + seen) to (e.urls + e.sources.map { "← $it" }).joinToString("\n")
                })
            }
            4 -> Lines(p.analysis.manifestXml.lines().filter(::match))
            5 -> EvidenceTab(p, ::match)
            6 -> ExportTab(p)
        }
    }

    @Composable
    private fun Blocks(blocks: List<Pair<String, String>>) {
        if (blocks.isEmpty()) { Text("没有匹配内容", Modifier.padding(16.dp)); return }
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(blocks) { (title, body) ->
                var expanded by remember(title) { mutableStateOf(false) }
                Card(Modifier.fillMaxWidth().clickable { expanded = !expanded }) {
                    Column(Modifier.padding(12.dp)) {
                        Text(title, style = MaterialTheme.typography.titleSmall)
                        val lines = body.lines()
                        Text(lines.take(if (expanded) 200 else 3).joinToString("\n"), style = MaterialTheme.typography.bodySmall)
                        if (!expanded && lines.size > 3) Text("点按展开（共 ${lines.size} 行）", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }

    @Composable
    private fun Lines(lines: List<String>) {
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            items(lines) { Text(it, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
        }
    }

    @Composable
    private fun Overview(p: Loaded) {
        val a = p.analysis
        var notes by remember { mutableStateOf(p.notes) }
        var title by remember { mutableStateOf("") }
        var compare by remember { mutableStateOf<List<VersionDiff>?>(null) }
        var confirmDelete by remember { mutableStateOf(false) }
        LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Text("${a.format} · ${a.size / 1024} KB · 版本 ${a.versionName} (${a.versionCode}) · SDK ${a.minSdk}/${a.targetSdk}")
                Text("DEX ${a.dexCount} · 类 ${a.classCount} · 权限 ${a.permissions.size} · 组件 ${a.components.size} · 主机 ${a.endpoints.size}")
                Text("SHA-256 ${a.sha256}", style = MaterialTheme.typography.bodySmall)
                a.signers.forEach { Text("签名 ${it.scheme}（未验证有效性）：${it.subject}", style = MaterialTheme.typography.bodySmall) }
                if (a.sdks.isNotEmpty()) Text("SDK：${a.sdks.joinToString { it.name }}")
                a.warnings.forEach { Text("注意：$it", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { data.targetLiveTrace(a); launch(com.apkforge.livetrace.MainActivity::class.java) }) { Text("对它做运行时取证") }
                    OutlinedButton(onClick = {
                        job("准备工具箱", { data.publishSnapshot(a) }) {
                            startActivity(Intent(this@HubActivity, dev.apkworkbench.MainActivity::class.java)
                                .putExtra(dev.apkworkbench.MainActivity.EXTRA_PROJECT_ID, p.id))
                        }
                    }) { Text("在工具箱打开") }
                }
            }
            item {
                Text("权限", style = MaterialTheme.typography.titleMedium)
                a.permissions.forEach { Text("[${it.risk}] ${it.label} · ${it.name}", style = MaterialTheme.typography.bodySmall) }
            }
            item {
                OutlinedTextField(notes, { notes = it }, Modifier.fillMaxWidth(), label = { Text("备注") }, minLines = 3)
                Button(onClick = { job("保存备注", { data.store.saveNotes(p.id, notes) }) { current = p.copy(notes = notes); message = "备注已保存" } }) { Text("保存备注") }
            }
            item {
                OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), label = { Text("新项目名") }, singleLine = true)
                TextButton(enabled = title.isNotBlank(), onClick = { job("重命名", { data.store.rename(p.id, title) }) { message = "已重命名"; refresh() } }) { Text("重命名") }
            }
            val others = projects.filter { it.id != p.id }
            if (others.isNotEmpty()) item { Text("版本对比：选择旧版本项目", style = MaterialTheme.typography.titleMedium) }
            items(others, key = { it.id }) { other ->
                TextButton(onClick = { job("对比", { Reports.diff(data.store.load(other.id), a) }) { compare = it } }) { Text("${other.title} ${other.versionName}") }
            }
            compare?.let { diffs ->
                items(diffs.filter { it.added.isNotEmpty() || it.removed.isNotEmpty() }) { d ->
                    Text("${d.title}：新增 ${d.added.size}，移除 ${d.removed.size}", style = MaterialTheme.typography.titleSmall)
                    Text((d.added.take(30).map { "+ $it" } + d.removed.take(30).map { "- $it" }).joinToString("\n"), style = MaterialTheme.typography.bodySmall)
                }
            }
            item { TextButton(onClick = { confirmDelete = true }) { Text("删除项目", color = MaterialTheme.colorScheme.error) } }
        }
        if (confirmDelete) AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除这个项目？") },
            text = { Text("分析结果、证据、备注和保存的原始文件都会删除，无法恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    job("删除", { data.store.delete(p.id); data.sourceFile(p.id).delete() }) { current = null; refresh(); message = "已删除" }
                }) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } }
        )
    }

    @Composable
    private fun EvidenceTab(p: Loaded, match: (String) -> Boolean) {
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) job("导入证据", { data.importEvidence(p.id, uri) to load(p.id) }) { (n, l) -> current = l; message = "新增 $n 条证据" }
        }
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { job("同步", { data.sync(p.id) to load(p.id) }) { (summary, l) -> current = l; message = summary } }) { Text("同步三方数据") }
            OutlinedButton(onClick = { picker.launch(arrayOf("*/*")) }) { Text("导入证据文件") }
        }
        val shown = p.evidence.asReversed().filter { match(it.title) || match(it.detail) || match(it.source) }
        Blocks(shown.take(1000).map { "[${it.source}] ${it.title}" to "${it.category} · ${it.confidence}\n${it.detail}" })
    }

    @Composable
    private fun ExportTab(p: Loaded) {
        val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
            val export = pendingExport
            pendingExport = null
            if (uri != null && export != null) job("导出", {
                val out = contentResolver.openOutputStream(uri, "wt") ?: error("无法写入所选位置")
                out.use { stream ->
                    val a = data.store.load(p.id)
                    val ev = data.store.evidence(p.id)
                    val notes = data.store.notes(p.id)
                    if (export.extension == "awproj") data.store.export(p.id, stream)
                    else stream.write(when (export.extension) {
                        "html" -> Reports.html(a, ev, notes)
                        "md" -> Reports.markdown(a, ev, notes)
                        "json" -> Reports.json(a, ev, notes)
                        "csv" -> Reports.csv(a, ev)
                        else -> Reports.liveTrace(a)
                    }.toByteArray())
                }
            }) { message = "导出完成" }
        }
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            EXPORTS.forEach { e ->
                Button(modifier = Modifier.fillMaxWidth(), onClick = {
                    pendingExport = e
                    val base = p.analysis.packageName.ifEmpty { "analysis" }.replace(Regex("[^A-Za-z0-9._-]"), "_")
                    saver.launch("$base-${p.analysis.versionName.replace(Regex("[^A-Za-z0-9._-]"), "_")}.${e.extension}")
                }) { Text(e.label) }
            }
        }
    }
}
