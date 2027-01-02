package dev.apkworkbench.hub

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import dev.apkworkbench.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val TABS = listOf("概览", "发现", "代码", "网络", "结构", "搜索", "清单", "证据", "导出")

@Composable
internal fun ProjectScreen(host: HubActivity, p: Loaded) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    Column(Modifier.fillMaxSize()) {
        ScrollableTabRow(selectedTabIndex = tab, edgePadding = 8.dp) {
            TABS.forEachIndexed { i, t -> Tab(selected = i == tab, onClick = { tab = i; query = "" }, text = { Text(t) }) }
        }
        if (tab in listOf(1, 2, 3, 4, 6, 7)) OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(16.dp, 4.dp), label = { Text("筛选本页") }, singleLine = true)
        fun match(s: String) = query.isBlank() || s.contains(query, ignoreCase = true)
        when (tab) {
            0 -> Overview(host, p)
            1 -> Blocks(p.analysis.findings.map { "[${it.severity}] ${it.title}" to (listOf(it.detail) + it.locations).joinToString("\n") }
                .filter { match(it.first) || match(it.second) })
            2 -> Blocks(p.analysis.apiUses.map { u ->
                "${u.category} · ${u.api.substringBeforeLast('.').substringAfterLast('.')}.${u.api.substringAfterLast('.')} × ${u.count}" to (listOf(u.api) + u.callers).joinToString("\n")
            }.filter { match(it.first) || match(it.second) })
            3 -> Network(host, p, ::match)
            4 -> Blocks(p.analysis.insights.map { i -> i.title to i.rows.filter(::match).joinToString("\n") }.filter { it.second.isNotEmpty() })
            5 -> SearchTab(host, p)
            6 -> MonoLines(p.analysis.manifestXml.lines().filter(::match))
            7 -> EvidenceTab(host, p, ::match)
            8 -> ExportTab(host, p)
        }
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
                    if (!expanded && lines.size > 3) Text("点按展开（共 ${lines.size} 行）", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

@Composable
private fun MonoLines(lines: List<String>) {
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        items(lines) { Text(it, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun Network(host: HubActivity, p: Loaded, match: (String) -> Boolean) {
    val hits = remember(p) { p.correlations.associateBy { it.host } }
    val endpoints = p.analysis.endpoints.filter { e -> match(e.host) || e.urls.any(match) }
    if (endpoints.isEmpty()) { Text("没有匹配内容", Modifier.padding(16.dp)); return }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(endpoints, key = { it.host }) { e ->
            var expanded by remember { mutableStateOf(false) }
            Card(Modifier.fillMaxWidth().clickable { expanded = !expanded }) {
                Column(Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(e.host, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                        TextButton(onClick = { host.openInWeb(e.host) }) { Text("网页打开") }
                    }
                    hits[e.host]?.let { Text("运行时/网页证据 ${it.evidence.size} 条", color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.labelMedium) }
                    if (expanded) {
                        Text((e.urls + e.sources.map { "← $it" }).joinToString("\n"), style = MaterialTheme.typography.bodySmall)
                        hits[e.host]?.evidence?.take(10)?.forEach { Text("[${it.source}] ${it.title}", style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchTab(host: HubActivity, p: Loaded) {
    var text by rememberSaveable { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<SearchHit>?>(null) }
    Row(Modifier.padding(16.dp, 4.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(text, { text = it }, Modifier.weight(1f), label = { Text("类名、方法、字符串、文件名") }, singleLine = true)
        TextButton(enabled = text.trim().length >= 3, onClick = { host.job("搜索代码", { host.hubData.search(p.id, text.trim()) }) { hits = it } }) { Text("搜索") }
    }
    val found = hits
    if (found == null) Text("在全部 DEX 里查找谁调用了某个方法、哪里用了某个字符串。例如 getImei、token、.php", Modifier.padding(16.dp))
    else {
        Text(if (found.size >= Search.MAX_HITS) "结果过多，只显示前 ${found.size} 条" else "${found.size} 条结果", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.labelMedium)
        Blocks(found.groupBy { it.kind to it.target }.map { (key, list) -> "${key.first} · ${key.second}" to list.joinToString("\n") { it.where } })
    }
}

@Composable
private fun Overview(host: HubActivity, p: Loaded) {
    val a = p.analysis
    var notes by remember { mutableStateOf(p.notes) }
    var title by remember { mutableStateOf("") }
    var compare by remember { mutableStateOf<List<VersionDiff>?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    val others = host.projects.filter { it.id != p.id }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("${a.format} · ${a.size / 1024} KB · 版本 ${a.versionName} (${a.versionCode}) · SDK ${a.minSdk}/${a.targetSdk}")
                    Text("DEX ${a.dexCount} · 类 ${a.classCount} · 权限 ${a.permissions.size} · 组件 ${a.components.size} · 主机 ${a.endpoints.size}")
                    Text("发现：高 ${a.findings.count { it.severity == "high" }} · 中 ${a.findings.count { it.severity == "medium" }} · 证据 ${p.evidence.size}", color = MaterialTheme.colorScheme.primary)
                    Text("SHA-256 ${a.sha256}", style = MaterialTheme.typography.bodySmall)
                    a.signers.forEach { Text("签名 ${it.scheme}（未验证有效性）：${it.subject}", style = MaterialTheme.typography.bodySmall) }
                    if (a.sdks.isNotEmpty()) Text("SDK：${a.sdks.joinToString { it.name }}")
                    a.warnings.forEach { Text("注意：$it", color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { host.preview = Reports.Format.TEXT }) { Text("全部预览") }
                CopyReportButton(host, p)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { host.openSection(1) }) { Text("运行时取证") }
                OutlinedButton(onClick = { host.openSection(3) }) { Text("工具箱") }
            }
        }
        item {
            Text("权限", style = MaterialTheme.typography.titleMedium)
            a.permissions.forEach { Text("[${it.risk}] ${it.label} · ${it.name}", style = MaterialTheme.typography.bodySmall) }
        }
        item {
            OutlinedTextField(notes, { notes = it }, Modifier.fillMaxWidth(), label = { Text("备注") }, minLines = 3)
            TextButton(onClick = { host.job("保存备注", { host.hubData.store.saveNotes(p.id, notes) }) { host.current = p.copy(notes = notes); host.message = "备注已保存" } }) { Text("保存备注") }
        }
        item {
            OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), label = { Text("新项目名") }, singleLine = true)
            TextButton(enabled = title.isNotBlank(), onClick = { host.job("重命名", { host.hubData.store.rename(p.id, title) }) { host.message = "已重命名"; host.refresh() } }) { Text("重命名") }
        }
        if (others.isNotEmpty()) item { Text("版本对比：选择旧版本项目", style = MaterialTheme.typography.titleMedium) }
        items(others, key = { it.id }) { other ->
            TextButton(onClick = { host.job("对比", { Reports.diff(host.hubData.store.load(other.id), a) }) { compare = it } }) { Text("${other.title} ${other.versionName}") }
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
                host.job("删除", { host.hubData.store.delete(p.id); host.hubData.sourceFile(p.id).delete() }) { host.current = null; host.refresh(); host.message = "已删除" }
            }) { Text("删除") }
        },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } }
    )
}

@Composable
private fun EvidenceTab(host: HubActivity, p: Loaded, match: (String) -> Boolean) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) host.job("导入证据", { host.hubData.importEvidence(p.id, uri) to host.load(p.id) }) { (n, l) -> host.current = l; host.message = "新增 $n 条证据" }
    }
    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { host.job("同步", { host.hubData.sync(p.id) to host.load(p.id) }) { (summary, l) -> host.current = l; host.message = summary } }) { Text("同步三方数据") }
        OutlinedButton(onClick = { picker.launch(arrayOf("*/*")) }) { Text("导入证据文件") }
    }
    val shown = p.evidence.asReversed().filter { match(it.title) || match(it.detail) || match(it.source) }
    Blocks(shown.take(1000).map { "[${it.source}] ${it.title}" to "${it.category} · ${it.confidence}\n${it.detail}" })
}

@Composable
private fun ExportTab(host: HubActivity, p: Loaded) {
    val save = rememberExporter(host, p)
    val copy = rememberCopier(host)
    val scope = rememberCoroutineScope()
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { CopyReportButton(host, p) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { save("zip") }) { Text("全部格式打包") }
                OutlinedButton(onClick = { save("awproj") }) { Text("项目包（可再导入）") }
            }
        }
        items(Reports.Format.values().toList()) { f ->
            Card(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                        Text(f.label, style = MaterialTheme.typography.titleSmall)
                        Text(".${f.extension} · ${f.hint}", style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = { host.preview = f }) { Text("预览") }
                    TextButton(onClick = {
                        scope.launch { copy(f.label, withContext(Dispatchers.Default) { Reports.render(f, p.analysis, p.evidence, p.notes) }) }
                    }) { Text("复制") }
                    TextButton(onClick = { save(f.name) }) { Text("保存") }
                }
            }
        }
    }
}

/** Returns a function taking a [Reports.Format] name, "zip" or "awproj" that asks where to save. */
@Composable
internal fun rememberExporter(host: HubActivity, p: Loaded): (String) -> Unit {
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val kind = host.pendingExport
        host.pendingExport = null
        if (uri != null && kind != null) host.job("导出", {
            val out = host.contentResolver.openOutputStream(uri, "wt") ?: error("无法写入所选位置")
            out.use { stream ->
                val store = host.hubData.store
                val a = store.load(p.id)
                val evidence = store.evidence(p.id)
                val notes = store.notes(p.id)
                when (kind) {
                    "awproj" -> store.export(p.id, stream)
                    "zip" -> Reports.zipAll(a, evidence, notes, stream)
                    else -> stream.write(Reports.render(Reports.Format.valueOf(kind), a, evidence, notes).toByteArray())
                }
            }
        }) { host.message = "导出完成" }
    }
    return { kind ->
        host.pendingExport = kind
        fun safe(s: String) = s.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val extension = when (kind) { "zip", "awproj" -> kind; else -> Reports.Format.valueOf(kind).extension }
        saver.launch("${safe(p.analysis.packageName.ifEmpty { "analysis" })}-${safe(p.analysis.versionName)}.$extension")
    }
}
