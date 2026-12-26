package dev.apkworkbench

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { WorkbenchScreen() } }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun WorkbenchScreen() {
        var selectedName by remember { mutableStateOf("尚未打开 APK") }
        var entries by remember { mutableStateOf<List<String>>(emptyList()) }
        var report by remember { mutableStateOf("选择一个 APK、DEX、JSON 或 XML 文件开始分析。") }
        var endpoints by remember { mutableStateOf<List<String>>(emptyList()) }
        var busy by remember { mutableStateOf(false) }
        var testing by remember { mutableStateOf(false) }
        var agentTool by remember { mutableStateOf("get_analysis_summary") }
        var agentArgs by remember { mutableStateOf("{}") }
        var agentOutput by remember { mutableStateOf("工具执行结果会显示在这里。") }
        var dictionaryInput by remember { mutableStateOf("") }
        var dictionaryOutput by remember { mutableStateOf("") }
        var dictionaryDirection by remember { mutableStateOf("auto") }
        val endpointStatus = remember { mutableStateMapOf<String, String>() }
        val scope = rememberCoroutineScope()
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri != null) {
                busy = true
                endpointStatus.clear()
                scope.launch {
                    val result = withContext(Dispatchers.IO) { ApkAnalyzer.inspect(this@MainActivity, uri) }
                    selectedName = result.name
                    entries = result.entries
                    report = result.report
                    endpoints = result.endpoints
                    busy = false
                }
            }
        }
        Scaffold(topBar = { TopAppBar(title = { Text("APK Workbench · 0.2") }) }) { padding ->
            Column(
                Modifier.fillMaxSize().padding(padding).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("离线 Android 应用与游戏资源分析器", style = MaterialTheme.typography.titleMedium)
                Button(onClick = { picker.launch(arrayOf("*/*")) }, enabled = !busy) { Text("打开文件") }
                Text(selectedName, style = MaterialTheme.typography.titleSmall)
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                Card(Modifier.fillMaxWidth()) { Text(report, Modifier.padding(12.dp)) }

                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("AI Agent · 本地工具执行器", style = MaterialTheme.typography.titleMedium)
                        Text("已注册 \${AgentToolRegistry.toolNames().size} 个可调用工具；工具定义可导出为 OpenAI-compatible tools JSON。")
                        OutlinedTextField(value = agentTool, onValueChange = { agentTool = it },
                            label = { Text("工具名称") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        OutlinedTextField(value = agentArgs, onValueChange = { agentArgs = it },
                            label = { Text("JSON 参数") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                val context = AgentToolRegistry.Context(selectedName, report, entries, endpoints)
                                agentOutput = AgentToolRegistry.execute(agentTool.trim(), agentArgs, context).toString(2)
                            }) { Text("执行工具") }
                            OutlinedButton(onClick = {
                                agentOutput = AgentToolRegistry.openAiToolsJson().toString(2)
                            }) { Text("查看工具 Schema") }
                        }
                        Text(agentOutput, style = MaterialTheme.typography.bodySmall)
                        Text("可用工具：\${AgentToolRegistry.toolNames().joinToString(" · ")}", style = MaterialTheme.typography.bodySmall)
                    }
                }
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("离线中英词典 · \${LocalDictionary.termCount()} 个基础词条", style = MaterialTheme.typography.titleMedium)
                        OutlinedTextField(value = dictionaryInput, onValueChange = { dictionaryInput = it },
                            label = { Text("输入中文或英文术语") }, modifier = Modifier.fillMaxWidth())
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { dictionaryDirection = "auto" }) { Text("自动") }
                            OutlinedButton(onClick = { dictionaryDirection = "zh-en" }) { Text("中 → 英") }
                            OutlinedButton(onClick = { dictionaryDirection = "en-zh" }) { Text("英 → 中") }
                            Button(onClick = {
                                val translated = LocalDictionary.translate(dictionaryInput, dictionaryDirection)
                                dictionaryOutput = translated.text + "\n\n方向：" + translated.direction + " · 匹配词条：" + translated.matchedTerms
                            }) { Text("翻译") }
                        }
                        if (dictionaryOutput.isNotBlank()) Text(dictionaryOutput, style = MaterialTheme.typography.bodyMedium)
                        Text("完全离线；适合术语、词汇和短语，不承诺完整长句的自然语言翻译。", style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (endpoints.isNotEmpty()) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("网络端点 · ${endpoints.size}", style = MaterialTheme.typography.titleMedium)
                        Button(
                            onClick = {
                                testing = true
                                scope.launch {
                                    endpoints.forEach { host ->
                                        endpointStatus[host] = "检测中"
                                        val ok = withContext(Dispatchers.IO) {
                                            try {
                                                Socket().use { socket ->
                                                    socket.connect(InetSocketAddress(host, 443), 2500)
                                                }
                                                true
                                            } catch (_: Exception) { false }
                                        }
                                        endpointStatus[host] = if (ok) "连接成功" else "连接失败"
                                    }
                                    testing = false
                                }
                            },
                            enabled = !testing
                        ) { Text(if (testing) "检测中…" else "检测连接") }
                    }
                }
                LazyColumn(
                    Modifier.fillMaxWidth().weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (endpoints.isNotEmpty()) {
                        item { Text("网络端点 · ${endpoints.size}", style = MaterialTheme.typography.titleMedium) }
                        items(endpoints) { host ->
                            Text("$host    ${endpointStatus[host] ?: "未检测"}", Modifier.padding(vertical = 3.dp), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    item { Text("文件目录 · ${entries.size}", style = MaterialTheme.typography.titleMedium) }
                    items(entries) { entry ->
                        Text("• $entry", Modifier.padding(vertical = 3.dp), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}
