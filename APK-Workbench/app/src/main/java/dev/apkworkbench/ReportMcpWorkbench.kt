package dev.apkworkbench

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.apkworkbench.agent.ParsedToolCall
import dev.apkworkbench.agent.ToolCallBatchParser
import dev.apkworkbench.runtime.model.RuntimeEvent
import dev.apkworkbench.runtime.report.SmartEventAggregator
import dev.apkworkbench.runtime.store.StoredSandboxSession
import dev.apkworkbench.runtime.store.StoredToolBatch
import kotlinx.coroutines.launch
import org.json.JSONArray

@Composable
fun ReportMcpWorkbench(
    selectedName: String,
    staticReport: String,
    entries: List<String>,
    endpoints: List<String>,
    runtimeEvents: List<RuntimeEvent>,
    eventTotalCount: Long,
    sessions: List<StoredSandboxSession>,
    batchHistory: List<StoredToolBatch>,
    batchHistoryReady: Boolean,
    activeSessionId: String?,
    mcpEndpoint: String?,
    mcpToken: String?,
    mcpStatus: String,
    toolSchemaJson: String,
    onCopy: (String) -> Unit,
    onExport: (String, Boolean, String, String) -> Unit,
    onStartMcp: () -> Unit,
    onStopMcp: () -> Unit,
    onExecuteBatch: suspend (List<ParsedToolCall>, String) -> String,
    onResumeBatch: suspend (String) -> String,
    onRefreshBatchHistory: () -> Unit
) {
    var otherReportName by rememberSaveable { mutableStateOf("Other tool") }
    var otherReport by rememberSaveable { mutableStateOf("") }
    var rawEventsIncluded by rememberSaveable { mutableStateOf(true) }
    var toolRequest by rememberSaveable { mutableStateOf("") }
    var parseMessage by rememberSaveable { mutableStateOf("粘贴 AI 返回的 OpenAI、Anthropic、Gemini 或 MCP 工具调用 JSON。") }
    var parsedCalls by remember { mutableStateOf<List<ParsedToolCall>>(emptyList()) }
    var executionResult by rememberSaveable { mutableStateOf("") }
    var executing by rememberSaveable { mutableStateOf(false) }
    var reviewed by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val groups = remember(runtimeEvents) { SmartEventAggregator.aggregate(runtimeEvents) }
    val readOnlyToolNames = remember(toolSchemaJson) {
        runCatching {
            val array = JSONArray(toolSchemaJson)
            (0 until array.length()).mapNotNull { array.optJSONObject(it)?.optString("name")?.takeIf { it.isNotBlank() } }.toSet()
        }.getOrDefault(emptySet())
    }
    val unsupportedCalls = parsedCalls.filter { it.name !in readOnlyToolNames }
    val prompt = """你是 APK Workbench 的分析助手。请先通过可用工具读取当前 APK 静态分析摘要和动态事件摘要；需要历史会话时先调用 list_runtime_sessions，再将 session_id 传给 get_runtime_event_summary 和 list_runtime_events；大量数据必须分页，不要一次请求全部事件。
对重复操作按完整参数判断：参数不同必须分开报告；不要把静态发现写成动态实测，不要把 PCAP/UID 统计/离线 Logcat 自动归因到目标进程。
如需调用工具，请只输出合法 JSON，格式为 OpenAI-compatible {"tool_calls":[{"id":"call-1","type":"function","function":{"name":"工具名","arguments":"{\"limit\":50}"}}]}。也可输出 Anthropic tool_use、Gemini functionCalls 或 MCP tools/call JSON。只调用 tools/list 中明确存在的只读工具，不要执行破坏性操作，不要猜测工具不存在的字段。对每条证据保留时间、来源、置信度和覆盖范围。"""

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("报告与 MCP 工作台", style = MaterialTheme.typography.titleLarge)
        Text("把静态分析、动态事件和其他工具报告合并到一个可追溯的导出包。压缩只折叠重复操作，不删除原始事件。", style = MaterialTheme.typography.bodySmall)

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("智能报告压缩", style = MaterialTheme.typography.titleMedium)
                Text("APK：$selectedName · 会话：${activeSessionId ?: "未选择"}")
                Text("静态报告：${staticReport.length} 字符 · 条目：${entries.size} · 端点：${endpoints.size} · 动态原始事件：$eventTotalCount · 当前预览：${runtimeEvents.size} 条 / ${groups.size} 组")
                Text("规则：同会话、同类别、同操作、同主体、同进程/线程、同采集器、同覆盖/置信度、完整参数完全相同，且相邻时间间隔不超过 1000ms 才合并。参数只要不同就分组；时间范围和原始事件 ID 保留。", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { onExport("md", rawEventsIncluded, otherReportName, otherReport) }) { Text("导出 Markdown") }
                    Button(onClick = { onExport("json", rawEventsIncluded, otherReportName, otherReport) }) { Text("导出完整 JSON") }
                }
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(checked = rawEventsIncluded, onCheckedChange = { rawEventsIncluded = it })
                    Text("JSON 同时包含完整原始事件（文件较大）")
                }
                OutlinedTextField(value = otherReportName, onValueChange = { otherReportName = it },
                    label = { Text("其他工具名称") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(value = otherReport, onValueChange = { otherReport = it },
                    label = { Text("粘贴其他工具生成的报告（可选）") }, modifier = Modifier.fillMaxWidth(), minLines = 3)
                Text("会话库：${sessions.size} 个；当前数据仍按 APK SHA-256 和会话 ID 关联。", style = MaterialTheme.typography.bodySmall)
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("MCP 服务", style = MaterialTheme.typography.titleMedium)
                Text("内置本地 MCP 服务（随应用进程运行），提供只读工具：分析摘要、权限/SDK/端点、历史会话、动态事件统计和分页事件。服务仅绑定 127.0.0.1，使用随机 Bearer Token；不会向局域网开放。", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onStartMcp, enabled = mcpEndpoint == null) { Text("启动本地 MCP") }
                    OutlinedButton(onClick = onStopMcp, enabled = mcpEndpoint != null) { Text("停止服务") }
                }
                Text(mcpStatus, style = MaterialTheme.typography.bodySmall)
                if (mcpEndpoint != null) {
                    OutlinedTextField(value = mcpEndpoint, onValueChange = {}, readOnly = true,
                        label = { Text("MCP Endpoint") }, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { onCopy("Endpoint: $mcpEndpoint\nAuthorization: Bearer ${mcpToken.orEmpty()}") }) {
                            Text("复制 Endpoint 与 Token")
                        }
                        OutlinedButton(onClick = {
                            onCopy("""{"mcpServers":{"apk-workbench":{"url":"$mcpEndpoint","headers":{"Authorization":"Bearer ${mcpToken.orEmpty()}"}}}}""")
                        }) { Text("复制 MCP 客户端配置") }
                    }
                    Text("Token 只在本次服务启动期间有效；停止服务或关闭进程后失效。", style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("批量调用历史 · 本地持久化", style = MaterialTheme.typography.titleMedium)
                    OutlinedButton(onClick = onRefreshBatchHistory) { Text("刷新") }
                }
                Text(
                    if (batchHistoryReady) "每条调用的参数、执行状态和结果会逐项保存。应用意外退出后，未完成项保留为待恢复状态；不会在启动时自动执行。"
                    else "正在检查并恢复上次未完成的批次状态…",
                    style = MaterialTheme.typography.bodySmall
                )
                if (batchHistory.isEmpty()) Text("暂无批量调用记录。", style = MaterialTheme.typography.bodySmall)
                batchHistory.forEach { batch ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("${batch.format} · ${batch.status} · ${batch.completedCount}/${batch.callCount}")
                            Text("批次 ${batch.batchId.take(12)} · ${batch.updatedAtEpochMs}", style = MaterialTheme.typography.bodySmall)
                            if (batch.status in setOf("INTERRUPTED", "PARTIAL", "FAILED")) {
                                OutlinedButton(onClick = {
                                    scope.launch {
                                        executing = true
                                        try {
                                            executionResult = onResumeBatch(batch.batchId)
                                        } catch (error: Exception) {
                                            executionResult = "恢复失败：${error.message ?: error.javaClass.simpleName}"
                                        } finally {
                                            executing = false
                                            onRefreshBatchHistory()
                                        }
                                    }
                                }, enabled = batchHistoryReady && !executing) { Text("恢复未完成 / 重试失败项") }
                            }
                        }
                    }
                }
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("AI 中间人 · 批量工具调用", style = MaterialTheme.typography.titleMedium)
                Text("粘贴外部 AI 返回的工具调用 JSON。支持 OpenAI、Chat Completions、Anthropic tool_use、Gemini functionCalls、MCP tools/call 和 fenced JSON。解析与执行分离；执行前会按当前 MCP 只读工具清单逐项校验。", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(value = toolRequest, onValueChange = { next ->
                    toolRequest = next
                    parsedCalls = emptyList()
                    reviewed = false
                    executionResult = ""
                    parseMessage = "输入已修改，请重新解析并审核后再执行。"
                },
                    label = { Text("AI 生成的批量工具调用 JSON") }, modifier = Modifier.fillMaxWidth(), minLines = 5)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        try {
                            val parsed = ToolCallBatchParser.parse(toolRequest)
                            parsedCalls = parsed.calls
                            reviewed = false
                            executionResult = ""
                            parseMessage = "解析成功：${parsed.format} · ${parsed.calls.size} 条调用。请检查每项工具名称和参数。"
                        } catch (e: Exception) {
                            parsedCalls = emptyList()
                            reviewed = false
                            parseMessage = "解析失败：${e.message ?: e.javaClass.simpleName}"
                        }
                    }) { Text("解析请求") }
                    OutlinedButton(onClick = { onCopy(prompt) }) { Text("复制 AI 提示词") }
                    OutlinedButton(onClick = { onCopy(toolSchemaJson) }) { Text("复制工具 Schema") }
                }
                Text(parseMessage, style = MaterialTheme.typography.bodySmall)
                parsedCalls.forEachIndexed { index, call ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(8.dp)) {
                            Text("${index + 1}. ${call.name} · id=${call.id}", style = MaterialTheme.typography.titleSmall)
                            Text(call.argumentsJson, style = MaterialTheme.typography.bodySmall)
                            if (call.name in unsupportedCalls.map { it.name }) {
                                Text("不在当前 MCP 只读工具清单中，禁止执行。", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
                if (unsupportedCalls.isNotEmpty()) {
                    Text("发现 ${unsupportedCalls.size} 项不允许或未知的工具调用：${unsupportedCalls.joinToString { it.name }}。请让 AI 重新生成，或删除这些调用。", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(checked = reviewed, onCheckedChange = { reviewed = it }, enabled = parsedCalls.isNotEmpty() && unsupportedCalls.isEmpty() && !executing)
                    Text("我已核对全部工具名称、参数和读取范围，确认执行这批只读请求。", style = MaterialTheme.typography.bodySmall)
                }
                Button(onClick = {
                    executing = true
                    scope.launch {
                        try {
                            executionResult = onExecuteBatch(parsedCalls, toolRequest)
                        } catch (e: Exception) {
                            executionResult = "批量执行中断：${e.message ?: e.javaClass.simpleName}"
                        } finally {
                            executing = false
                            reviewed = false
                        }
                    }
                }, enabled = batchHistoryReady && parsedCalls.isNotEmpty() && unsupportedCalls.isEmpty() && reviewed && !executing) {
                    Text(if (executing) "执行中…" else "执行已审核的批量请求")
                }
                if (executionResult.isNotBlank()) {
                    OutlinedTextField(value = executionResult, onValueChange = {}, readOnly = true,
                        label = { Text("工具调用执行结果") }, modifier = Modifier.fillMaxWidth(), minLines = 5)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { onCopy(executionResult) }) { Text("复制执行结果") }
                        Button(onClick = { onExport("tool-results", true, "AI tool call results", executionResult) }) { Text("导出执行结果") }
                    }
                }
                Text("内置 AI 提示词", style = MaterialTheme.typography.titleSmall)
                Text(prompt, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
