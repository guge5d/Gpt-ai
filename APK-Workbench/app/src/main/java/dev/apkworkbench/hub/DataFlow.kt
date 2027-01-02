package dev.apkworkbench.hub

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.apkworkbench.core.Reports
import dev.apkworkbench.core.Share
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val COPY_FORMATS = listOf(Reports.Format.MARKDOWN, Reports.Format.TEXT, Reports.Format.AI, Reports.Format.JSON)

private fun HubActivity.put(label: String, text: String) {
    (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(label, text))
    message = "已复制 $label（${text.length} 字符）"
}

/** Returns a copy function that falls back to a part-by-part dialog for very long text. */
@Composable
internal fun rememberCopier(host: HubActivity): (String, String) -> Unit {
    var pending by remember { mutableStateOf<Pair<String, List<String>>?>(null) }
    var done by remember { mutableStateOf(emptySet<Int>()) }
    pending?.let { (label, parts) ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("内容较长，分 ${parts.size} 段复制") },
            text = {
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    Text("系统剪贴板放不下全部内容。按顺序复制、粘贴每一段即可拼成完整报告；也可以改用“保存”得到一个文件。")
                    parts.forEachIndexed { i, part ->
                        TextButton(onClick = { host.put("$label 第 ${i + 1}/${parts.size} 段", part); done = done + i }) {
                            Text("复制第 ${i + 1} 段${if (i in done) "（已复制）" else ""}")
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pending = null }) { Text("关闭") } }
        )
    }
    return { label, text ->
        val parts = Share.parts(text)
        when {
            text.isEmpty() -> host.message = "没有可复制的内容"
            parts.size == 1 -> host.put(label, text)
            else -> { done = emptySet(); pending = label to parts }
        }
    }
}

/** "Copy the whole report": pick a format, everything goes to the clipboard. */
@Composable
internal fun CopyReportButton(host: HubActivity, p: Loaded, modifier: Modifier = Modifier) {
    var menu by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val copy = rememberCopier(host)
    Box(modifier) {
        OutlinedButton(onClick = { menu = true }) { Text("复制全部报告") }
        DropdownMenu(menu, { menu = false }) {
            COPY_FORMATS.forEach { f ->
                DropdownMenuItem(text = { Text(f.label) }, onClick = {
                    menu = false
                    scope.launch {
                        val text = withContext(Dispatchers.Default) { Reports.render(f, p.analysis, p.evidence, p.notes) }
                        copy(f.label, text)
                    }
                })
            }
        }
    }
}

/** All data of the current project, whichever tool produced it, reachable from every section. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DataSheet(host: HubActivity, p: Loaded, close: () -> Unit) {
    val items = remember(p) { Share.items(p.analysis, p.evidence, p.notes) }
    val copy = rememberCopier(host)
    ModalBottomSheet(onDismissRequest = close) {
        LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 20.dp).heightIn(max = 520.dp)) {
            item {
                Text("当前项目的数据", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { host.collect() }, enabled = host.busy == null) { Text("拉取各工具最新数据") }
                    CopyReportButton(host, p)
                }
                if (host.message.isNotEmpty()) Text(host.message, style = MaterialTheme.typography.bodySmall)
            }
            items(items) { item ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("${item.title} · ${item.count}", Modifier.weight(1f).padding(vertical = 10.dp))
                    TextButton(onClick = { copy(item.title, item.text) }, enabled = item.count > 0) { Text("复制") }
                }
            }
        }
    }
}

/** Shown above the other tools: says which data they are using and supplies it in one tap. */
@Composable
internal fun ContextBar(host: HubActivity, section: Int, onImport: () -> Unit, onInstalled: () -> Unit) {
    val p = host.current
    var menu by remember { mutableStateOf(false) }
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (p == null) {
                Text("缺少目标数据", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                host.projects.firstOrNull()?.let { latest ->
                    TextButton(onClick = { host.open(latest.id, stay = true) }, enabled = host.busy == null) { Text("用最近项目") }
                }
                TextButton(onClick = onImport, enabled = host.busy == null) { Text("选文件") }
                TextButton(onClick = onInstalled, enabled = host.busy == null) { Text("已安装") }
            } else {
                Text("引用：${p.analysis.packageName.ifEmpty { p.analysis.name }} · 证据 ${p.evidence.size}",
                    Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, maxLines = 1)
                if (section == 2) Box {
                    TextButton(onClick = { menu = true }, enabled = p.analysis.endpoints.isNotEmpty()) { Text("项目网址") }
                    DropdownMenu(menu, { menu = false }) {
                        p.analysis.endpoints.take(60).forEach { e ->
                            DropdownMenuItem(text = { Text(e.host) }, onClick = { menu = false; host.openInWeb(e.host) })
                        }
                    }
                }
                TextButton(onClick = { host.collect() }, enabled = host.busy == null) { Text("收进项目") }
            }
        }
    }
}
