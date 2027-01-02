package dev.apkworkbench.hub

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import dev.apkworkbench.core.Reports
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MAX_LINES = 60_000
private const val MAX_WIDTH = 400

private data class Preview(val lines: List<String>, val chapters: List<Pair<String, Int>>, val cut: Boolean)

private fun build(text: String, format: Reports.Format): Preview {
    val all = text.lineSequence().flatMap { if (it.length <= MAX_WIDTH) sequenceOf(it) else it.chunkedSequence(MAX_WIDTH) }
        .take(MAX_LINES + 1).toList()
    val lines = all.take(MAX_LINES)
    val chapters = lines.mapIndexedNotNull { i, line ->
        val title = when (format) {
            Reports.Format.TEXT -> if (line.startsWith("==== ")) line.trim('=', ' ') else null
            Reports.Format.MARKDOWN -> if (line.startsWith("## ")) line.removePrefix("## ") else null
            Reports.Format.AI, Reports.Format.JSON -> Regex("^ {2}(?: {2})?\"([A-Za-z]+)\": [\\[{]").find(line)?.groupValues?.get(1)
            Reports.Format.XML -> Regex("<section title=\"([^\"]*)\">").find(line)?.groupValues?.get(1)
            Reports.Format.HTML -> Regex("<h2 id=\"s\\d+\">([^<]*)</h2>").find(line)?.groupValues?.get(1)
            else -> null
        }
        title?.let { it to i }
    }
    return Preview(lines, chapters, all.size > MAX_LINES)
}

/** Full in-app preview of any export format, with chapter jumps and saved bookmarks (long-press a line). */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun PreviewScreen(host: HubActivity, p: Loaded, format: Reports.Format) {
    val preview by produceState<Preview?>(null, p.id, format) {
        value = withContext(Dispatchers.Default) {
            runCatching { build(Reports.render(format, p.analysis, p.evidence, p.notes), format) }
                .getOrElse { Preview(listOf("生成预览失败：${it.message}"), emptyList(), false) }
        }
    }
    val state = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var sheet by remember { mutableStateOf(false) }
    var marks by remember { mutableStateOf(p.bookmarks) }
    val prefix = "${format.name}\t"
    val mine = marks.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }
    val save = rememberExporter(host, p)
    val copy = rememberCopier(host)

    fun toggle(line: String) {
        if (line.isBlank()) return
        scope.launch {
            marks = withContext(Dispatchers.IO) { host.hubData.store.toggleBookmark(p.id, prefix + line) }
            host.current = host.current?.copy(bookmarks = marks)
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { host.preview = null }) { Text("返回") }
            Text(format.label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = {
                scope.launch { copy(format.label, withContext(Dispatchers.Default) { Reports.render(format, p.analysis, p.evidence, p.notes) }) }
            }) { Text("复制全部") }
            TextButton(onClick = { sheet = true }) { Text("书签") }
            TextButton(onClick = { save(format.name) }) { Text("保存") }
        }
        val shown = preview
        if (shown == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else {
            Text(if (shown.cut) "内容很长，只预览前 $MAX_LINES 行；保存的文件是完整的。长按某行添加书签。" else "长按某行添加或取消书签。",
                Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp), state = state) {
                itemsIndexed(shown.lines) { _, line ->
                    val marked = line.isNotBlank() && line.take(600) in mine
                    Text(
                        line,
                        Modifier.fillMaxWidth()
                            .background(if (marked) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.background)
                            .combinedClickable(onClick = {}, onLongClick = { toggle(line) }),
                        fontFamily = if (format == Reports.Format.TEXT) FontFamily.Default else FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }

    if (sheet) ModalBottomSheet(onDismissRequest = { sheet = false }) {
        val shown = preview
        fun jump(index: Int) { sheet = false; scope.launch { state.scrollToItem(index) } }
        LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 20.dp).heightIn(max = 460.dp)) {
            item { Text("我的书签", style = MaterialTheme.typography.titleMedium) }
            if (mine.isEmpty()) item { Text("还没有，长按预览里的行即可添加。", style = MaterialTheme.typography.bodySmall) }
            itemsIndexed(mine) { _, mark ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(mark.trim(), Modifier.weight(1f).clickable {
                        val index = shown?.lines?.indexOfFirst { it.take(600) == mark } ?: -1
                        if (index >= 0) jump(index) else host.message = "内容已变化，找不到这一行"
                    }.padding(vertical = 10.dp), maxLines = 2)
                    TextButton(onClick = { toggle(mark) }) { Text("删除") }
                }
            }
            if (shown != null && shown.chapters.isNotEmpty()) {
                item { Text("章节", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium) }
                itemsIndexed(shown.chapters) { _, (title, index) ->
                    Text(title, Modifier.fillMaxWidth().clickable { jump(index) }.padding(vertical = 10.dp))
                }
            }
        }
    }
}
