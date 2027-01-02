package dev.apkworkbench.hub

import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CancellationException
import dev.apkworkbench.diag.CrashActivity
import dev.apkworkbench.diag.Diag
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.apkforge.livetrace.LiveTraceApp
import dev.apkworkbench.ToolboxController
import dev.apkworkbench.core.*
import dev.webforge.studio.WebForgeController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class Loaded(
    val id: String, val analysis: Analysis, val evidence: List<Evidence>,
    val correlations: List<Correlation>, val notes: String, val bookmarks: List<String>
)

private enum class Section(val label: String) { PROJECT("项目"), TRACE("取证"), WEB("网页"), TOOLS("工具") }

/**
 * The only activity. Every tool is a section of this screen sharing one theme and one
 * current project; sections stay alive when hidden so their work is not lost.
 */
class HubActivity : ComponentActivity() {
    private val data by lazy { HubData(applicationContext) }
    private lateinit var web: WebForgeController
    private lateinit var toolbox: ToolboxController

    internal var projects by mutableStateOf<List<ProjectInfo>>(emptyList())
    internal var current by mutableStateOf<Loaded?>(null)
    internal var message by mutableStateOf("")
    internal var preview by mutableStateOf<Reports.Format?>(null)
    private var section by mutableStateOf(Section.PROJECT)
    private var installed by mutableStateOf<List<HubData.Installed>?>(null)
    internal var pendingExport: String? = null

    internal val hubData get() = data

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Motion.load(this)
        web = WebForgeController(this).also { it.create() }
        toolbox = ToolboxController(this) { importFiles(listOf(it), stay = true) }
        setContent { AppTheme { Surface(Modifier.fillMaxSize()) { Shell() } } }
        if (savedInstanceState == null) handle(intent)
    }

    override fun onDestroy() {
        web.destroy()
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onResume() {
        super.onResume()
        Diag.visible = true
        refresh()
    }

    override fun onPause() {
        Diag.visible = false
        super.onPause()
    }

    @Suppress("DEPRECATION")
    private fun handle(intent: Intent?) {
        val uris: List<Uri> = when (intent?.action) {
            Intent.ACTION_VIEW -> listOfNotNull(intent.data)
            Intent.ACTION_SEND -> listOfNotNull(
                if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else intent.getParcelableExtra(Intent.EXTRA_STREAM)
            )
            Intent.ACTION_SEND_MULTIPLE -> intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
            else -> emptyList()
        }
        // Only content URIs: a file:// URI from another app could point into our own private files.
        importFiles(uris.filter { it.scheme == "content" })
    }

    private class Job(label: String) {
        var label by mutableStateOf(label)
        /** Set for imports, which can take long enough to be worth cancelling. */
        var cancel by mutableStateOf<(() -> Unit)?>(null)
    }
    private val jobs = mutableStateListOf<Job>()
    /** Imports are memory-hungry and queue up behind each other; everything else runs alongside them. */
    private val heavyLane = Mutex()
    private var heavyJob: Job? = null

    internal val busy: String? get() = if (jobs.isEmpty()) null else jobs.joinToString("\n") { it.label }

    /** Runs a background job and reports failures instead of crashing. */
    internal fun <T> job(label: String, work: () -> T, done: (T) -> Unit) = launchJob(label, false, work, done)

    private fun <T> launchJob(label: String, heavy: Boolean, work: () -> T, done: (T) -> Unit) {
        if (!heavy && jobs.any { it.label == label }) { message = "$label 正在进行中"; return }
        val job = Job(if (heavy && heavyLane.isLocked) "$label（排队中）" else label)
        jobs.add(job)
        Diag.log("任务开始：$label")
        val started = System.currentTimeMillis()
        val handle = lifecycleScope.launch(start = CoroutineStart.LAZY) {
            suspend fun run() = withContext(Dispatchers.IO) {
                try { Result.success(if (heavy) runInterruptible { work() } else work()) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { Result.failure(e) }
                catch (e: OutOfMemoryError) { Result.failure(Exception("内存不足，文件过大", e)) }
            }
            val result = try {
                if (heavy) heavyLane.withLock { heavyJob = job; job.label = label; run() } else run()
            } catch (e: CancellationException) {
                jobs.remove(job)
                Diag.set("任务步骤", null)
                Diag.log("任务已取消：$label")
                message = "已取消 $label"
                throw e
            }
            jobs.remove(job)
            Diag.set("任务步骤", null)
            result.onSuccess { Diag.log("任务完成：$label（${System.currentTimeMillis() - started} 毫秒）"); done(it) }.onFailure {
                Diag.set("失败的任务", label)
                failure = Diag.report("任务失败：$label", it, job.label)
                Diag.set("失败的任务", null)
                message = "$label 失败：${it.message ?: it.javaClass.simpleName}"
            }
        }
        if (heavy) job.cancel = { handle.cancel() }
        handle.start()
    }

    internal fun refresh() {
        lifecycleScope.launch { projects = withContext(Dispatchers.IO) { data.store.list() } }
    }

    internal fun load(id: String): Loaded {
        val a = data.store.load(id)
        val evidence = data.store.evidence(id)
        return Loaded(id, a, evidence, Correlator.correlate(a.endpoints, evidence), data.store.notes(id), data.store.bookmarks(id))
    }

    /** Opening a project also pulls in whatever the other sections have recorded for it. */
    internal fun open(id: String, stay: Boolean = false) = job("打开项目", {
        val note = runCatching { data.sync(id) }.getOrElse { "自动同步失败：${it.message}" }
        load(id) to note
    }) { (loaded, note) -> current = loaded; preview = null; message = note; if (!stay) section = Section.PROJECT }

    private fun progress(step: String) {
        Diag.set("任务步骤", step)
        runOnUiThread { heavyJob?.label = step }
    }

    /** Report of the most recent failed job, offered next to its message. */
    private var failure by mutableStateOf<String?>(null)

    private fun showReports(name: String? = null) =
        startActivity(Intent(this, CrashActivity::class.java).putExtra(CrashActivity.REPORT, name))

    private fun imported(loaded: Loaded, stay: Boolean = false) {
        current = loaded; preview = null
        if (!stay) section = Section.PROJECT
        message = "已保存到项目：${loaded.analysis.name}"; refresh()
    }

    private fun importFiles(uris: List<Uri>, stay: Boolean = false) {
        if (uris.isEmpty()) return
        launchJob("导入", true, {
            val batch = data.importMany(uris, ::progress)
            load(batch.ids.last()) to batch
        }) { (loaded, batch) ->
            imported(loaded, stay)
            if (batch.ids.size > 1) message = "已导入 ${batch.ids.size} 个项目"
            if (batch.errors.isNotEmpty()) message = "部分文件失败：${batch.errors.joinToString("；")}"
        }
    }

    /** One tap: pull what every tool recorded, including what the browser has seen but not archived. */
    internal fun collect() {
        val id = current?.id ?: return
        val seen = web.captured()
        job("收集各工具数据", {
            val now = System.currentTimeMillis()
            val live = data.addEvidence(id, seen.map { Evidence.web(it.first, now, it.second) })
            val note = data.sync(id)
            load(id) to (if (live > 0) "网页请求新增 $live 条；$note" else note)
        }) { (loaded, note) -> if (current?.id == id) current = loaded; message = note }
    }

    /** Runtime data recorded elsewhere flows back without being asked for. */
    private suspend fun syncQuietly() {
        val id = current?.id ?: return
        val loaded = withContext(Dispatchers.IO) { runCatching { data.sync(id); load(id) }.getOrNull() } ?: return
        if (current?.id == id && loaded.evidence.size > (current?.evidence?.size ?: 0)) current = loaded
    }

    internal fun openInWeb(host: String) {
        web.open("https://$host")
        section = Section.WEB
    }

    internal fun openSection(index: Int) { section = Section.values()[index] }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun Shell() {
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { importFiles(it) }
        var menu by remember { mutableStateOf(false) }
        var switcher by remember { mutableStateOf(false) }
        val loaded = current
        // Status lines clear themselves; failures stay until tapped.
        LaunchedEffect(message) { if (message.isNotEmpty() && "失败" !in message) { delay(4000); message = "" } }
        var dataSheet by remember { mutableStateOf(false) }
        var more by remember { mutableStateOf(false) }
        var confirmCrash by remember { mutableStateOf(false) }
        var unseen by remember { mutableStateOf<String?>(null) }
        // Exit reasons are collected on a background thread right after start.
        LaunchedEffect(Unit) { delay(1200); unseen = Diag.pending() }
        LaunchedEffect(section, loaded?.id) {
            Diag.set("当前页面", section.label)
            Diag.set("当前项目", loaded?.let { "${it.analysis.name} ${it.analysis.packageName} ${it.analysis.versionName} sha256=${it.analysis.sha256}" })
            Diag.log("页面 ${section.label}${loaded?.let { " · ${it.analysis.packageName}" } ?: ""}")
        }
        LaunchedEffect(section) { if (section == Section.PROJECT) syncQuietly() }
        // Registered first so that project-level back handlers take precedence.
        BackHandler(enabled = section != Section.PROJECT) { section = Section.PROJECT }
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Box {
                            Column(Modifier.clickable { switcher = true }) {
                                Text(section.label, style = MaterialTheme.typography.titleMedium)
                                Text(loaded?.let { "当前：${it.analysis.packageName.ifEmpty { it.analysis.name }} ▾" } ?: "未选择项目 ▾",
                                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, maxLines = 1)
                            }
                            DropdownMenu(switcher, { switcher = false }) {
                                if (projects.isEmpty()) DropdownMenuItem(text = { Text("还没有项目") }, onClick = { switcher = false })
                                projects.take(30).forEach { p ->
                                    DropdownMenuItem(text = { Text("${p.title} ${p.versionName}") }, onClick = { switcher = false; open(p.id) })
                                }
                            }
                        }
                    },
                    navigationIcon = {
                        if (section == Section.PROJECT && loaded != null) IconButton(onClick = {
                            if (preview != null) preview = null else { current = null; refresh() }
                        }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
                    },
                    actions = {
                        TextButton(onClick = { dataSheet = true }, enabled = loaded != null) { Text("数据") }
                        Box {
                            TextButton(onClick = { menu = true }) { Text("导入") }
                            DropdownMenu(menu, { menu = false }) {
                                DropdownMenuItem(text = { Text("选择文件（可多选分包）") }, onClick = { menu = false; picker.launch(arrayOf("*/*")) })
                                DropdownMenuItem(text = { Text("从已安装的应用") }, onClick = {
                                    menu = false
                                    job("读取应用列表", { data.installedApps() }) { installed = it }
                                })
                            }
                        }
                        Box {
                            TextButton(onClick = { more = true }) { Text("更多") }
                            DropdownMenu(more, { more = false }) {
                                DropdownMenuItem(text = { Text("运行日志与故障") }, onClick = { more = false; showReports() })
                                Motion.Speed.values().forEach { speed ->
                                    DropdownMenuItem(
                                        text = { Text("动画：${speed.label}${if (Motion.speed == speed) "  ✓" else ""}") },
                                        onClick = { more = false; Motion.choose(this@HubActivity, speed) }
                                    )
                                }
                                DropdownMenuItem(text = { Text("测试闪退提示") }, onClick = {
                                    more = false
                                    confirmCrash = true
                                })
                            }
                        }
                    }
                )
            },
            bottomBar = {
                NavigationBar {
                    Section.values().forEach { s ->
                        val icon = when (s) {
                            Section.PROJECT -> Icons.Default.Folder
                            Section.TRACE -> Icons.Default.Timeline
                            Section.WEB -> Icons.Default.Language
                            Section.TOOLS -> Icons.Default.Build
                        }
                        NavigationBarItem(selected = section == s, onClick = { section = s }, icon = { Icon(icon, null) }, label = { Text(s.label) })
                    }
                }
            }
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
                // Status lines grow and shrink instead of making the page jump.
                Column(Modifier.fillMaxWidth().animateContentSize(tween(Motion.ms(200)))) {
                    busy?.let {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        jobs.forEach { job ->
                            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(job.label, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                job.cancel?.let { cancel -> TextButton(onClick = cancel) { Text("取消") } }
                            }
                        }
                    }
                    if (message.isNotEmpty()) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(message, Modifier.weight(1f).clickable { message = "" }.padding(16.dp, 4.dp), style = MaterialTheme.typography.bodySmall)
                        if ("失败" in message) failure?.let { name -> TextButton(onClick = { showReports(name) }) { Text("查看详情") } }
                    }
                }
                if (section != Section.PROJECT) ContextBar(
                    this@HubActivity, section.ordinal,
                    onImport = { picker.launch(arrayOf("*/*")) },
                    onInstalled = { job("读取应用列表", { data.installedApps() }) { installed = it } }
                )
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    Kept(Section.PROJECT) { ProjectArea(onImport = { picker.launch(arrayOf("*/*")) }) }
                    Kept(Section.TRACE) {
                        val report = remember(loaded?.id) { loaded?.let { Reports.liveTrace(it.analysis) } }
                        LiveTraceApp(loaded?.analysis?.packageName, report, section == Section.TRACE)
                    }
                    Kept(Section.WEB) { web.Content(section == Section.WEB) }
                    Kept(Section.TOOLS) { toolbox.WorkbenchScreen(loaded?.id) }
                }
            }
        }
        installed?.let { apps -> InstalledPicker(apps) }
        if (confirmCrash) AlertDialog(
            onDismissRequest = { confirmCrash = false },
            title = { Text("测试闪退提示") },
            text = { Text("应用会立即闪退一次，用来查看故障页长什么样。已保存的项目不受影响。") },
            confirmButton = { TextButton(onClick = { throw IllegalStateException("这是手动触发的测试闪退") }) { Text("让它闪退") } },
            dismissButton = { TextButton(onClick = { confirmCrash = false }) { Text("取消") } }
        )
        unseen?.let { name ->
            AlertDialog(
                onDismissRequest = { unseen = null; Diag.dismissPending() },
                title = { Text("上次运行出现问题") },
                text = { Text("已记录出错时的参数、文件和操作过程。") },
                confirmButton = { TextButton(onClick = { unseen = null; Diag.dismissPending(); showReports(name) }) { Text("查看详情") } },
                dismissButton = { TextButton(onClick = { unseen = null; Diag.dismissPending() }) { Text("忽略") } }
            )
        }
        if (dataSheet) loaded?.let { p -> DataSheet(this@HubActivity, p) { dataSheet = false } }
    }

    @Composable
    private fun ProjectArea(onImport: () -> Unit) {
        // Depth: 0 list, 1 project, 2 preview. Deeper screens slide in from the right.
        val loaded = current
        val depth = if (loaded == null) 0 else if (preview == null) 1 else 2
        AnimatedContent(
            targetState = depth,
            transitionSpec = {
                val direction = if (targetState > initialState) 1 else -1
                (fadeIn(tween(Motion.ms(220))) + slideInHorizontally(tween(Motion.ms(260))) { direction * it / 6 }) togetherWith
                    (fadeOut(tween(Motion.ms(160))) + slideOutHorizontally(tween(Motion.ms(260))) { -direction * it / 6 })
            },
            label = "project"
        ) { level ->
            val p = current
            val format = preview
            Box(Modifier.fillMaxSize()) {
                when {
                    level == 0 || p == null -> Home(onImport)
                    level == 2 && format != null -> PreviewScreen(this@HubActivity, p, format)
                    else -> key(p.id) { ProjectScreen(this@HubActivity, p) }
                }
            }
        }
        val active = section == Section.PROJECT
        BackHandler(enabled = active && loaded != null && preview == null) { current = null; refresh() }
        BackHandler(enabled = active && preview != null) { preview = null }
    }

    @Composable
    private fun Home(onImport: () -> Unit) {
        var query by rememberSaveable { mutableStateOf("") }
        /** Project id to the reasons it matched; null while not searching. */
        var matches by remember { mutableStateOf<Map<String, List<String>>?>(null) }
        LaunchedEffect(query, projects) {
            if (query.trim().length < 2) { matches = null; return@LaunchedEffect }
            delay(300)
            matches = withContext(Dispatchers.IO) {
                projects.mapNotNull { p ->
                    val found = runCatching { Library.match(data.store.load(p.id), query) }.getOrDefault(emptyList())
                    if (found.isEmpty()) null else p.id to found
                }.toMap()
            }
        }
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (projects.isEmpty()) item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("还没有项目", style = MaterialTheme.typography.titleMedium)
                        Text("支持 APK、分包（可多选）、APKS、XAPK、APKM、AAB、DEX、JAR、AAR、SO、ZIP、tar.gz 和项目包。只做静态读取，不执行其中代码。")
                        Button(onClick = onImport) { Text("选择文件") }
                    }
                }
            }
            if (projects.isNotEmpty()) item {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("在所有项目里查：域名、权限、SDK、能力") })
            }
            if (matches?.isEmpty() == true) item { Text("没有项目包含“${query.trim()}”。") }
            items(projects.filter { p -> matches?.containsKey(p.id) ?: true }, key = { it.id }) { p ->
                Card(Modifier.fillMaxWidth().clickable { open(p.id) }) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(p.title, style = MaterialTheme.typography.titleMedium)
                            Text("${p.packageName} ${p.versionName}", style = MaterialTheme.typography.bodySmall)
                            matches?.get(p.id)?.forEach { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary) }
                        }
                        Text("证据 ${p.evidenceCount}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }

    @Composable
    private fun InstalledPicker(apps: List<HubData.Installed>) {
        var query by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { installed = null },
            title = { Text("选择已安装的应用") },
            text = {
                Column {
                    OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text("筛选") }, singleLine = true)
                    LazyColumn(Modifier.heightIn(max = 360.dp)) {
                        items(apps.filter { it.label.contains(query, true) || it.packageName.contains(query, true) }, key = { it.packageName }) { app ->
                            Column(Modifier.fillMaxWidth().clickable {
                                installed = null
                                launchJob("导入 ${app.label}", true, { load(data.importInstalled(app, ::progress)) }) { imported(it, section != Section.PROJECT) }
                            }.padding(vertical = 8.dp)) {
                                Text(app.label)
                                Text(app.packageName, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { installed = null }) { Text("关闭") } }
        )
    }

    /**
     * Composes on first visit, then stays composed; hidden sections are neither drawn nor touchable.
     * The incoming section fades in while sliding from the side its tab is on.
     */
    @Composable
    private fun Kept(at: Section, content: @Composable () -> Unit) {
        val visible = section == at
        var visited by remember { mutableStateOf(false) }
        if (visible) visited = true
        if (!visited) return
        val progress = remember { Animatable(if (at == Section.PROJECT) 1f else 0f) }
        var from by remember { mutableStateOf(1) }
        LaunchedEffect(section) {
            if (visible) {
                if (progress.value < 1f) progress.animateTo(1f, tween(Motion.ms(240), easing = FastOutSlowInEasing))
            } else {
                // Remember which side to come back from, based on where the user went.
                from = if (at.ordinal > section.ordinal) 1 else -1
                progress.snapTo(0f)
            }
        }
        Box(Modifier.fillMaxSize().layout { measurable, constraints ->
            val placeable = measurable.measure(constraints)
            layout(placeable.width, placeable.height) {
                if (visible) placeable.placeWithLayer(0, 0) {
                    alpha = progress.value
                    translationX = (1f - progress.value) * from * 40.dp.toPx()
                }
            }
        }) { content() }
    }
}
