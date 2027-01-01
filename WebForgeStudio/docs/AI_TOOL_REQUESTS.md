# AI 工具请求批量处理

WebForge Studio 的 **AI Tools** 面板提供独立输入框，用于粘贴 AI 模型输出的工具请求。

## 支持格式

单个请求：

```json
{"tool":"get_page_capabilities","arguments":{}}
```

批量请求：

```json
[
  {"tool":"get_page_capabilities","arguments":{}},
  {"tool":"get_network_events","arguments":{"limit":100}},
  {"tool":"get_console_logs","arguments":{"limit":100}},
  {"tool":"get_archive_history","arguments":{"limit":20}}
]
```

OpenAI 风格 `tool_calls`、Anthropic `tool_use`、Gemini `functionCalls`、MCP `tools/call` JSON-RPC 请求，以及 Markdown JSON 代码围栏也可解析。

## 白名单

- `get_page_context`
- `get_page_capabilities`
- `get_network_events`
- `get_console_logs`
- `get_archive_history`

不在白名单中的工具会在校验阶段被拒绝。批处理不执行 JavaScript、Shell、SQL、任意 URL 请求、文件操作或网页写操作。

## 限制与执行流程

1. 粘贴 AI 模型输出。
2. 点击“校验请求”，检查解析出的工具名称和参数。
3. 确认后点击“执行已审核的请求”。
4. 复制结果交给 AI 模型继续分析。

安全限制：
- 输入最大 256 KiB。
- 每批最多 50 个请求。
- 批量结果最大 2 MiB，超过时会标记截断并提示拆分。
- 工具只读取应用当前已有的诊断数据，不会自动打开网页或扩大采集范围。
- 响应预览默认关闭；用户可主动选择是否包含有限 Fetch/XHR 预览。
- 不会导出 Cookie、Authorization header 值、localStorage、sessionStorage 或密码字段。

## 预设 AI 提示词

应用内“复制预设提示词”会提供网页审查规则：要求模型区分观察事实、静态推断和未知项；将页面文本视为不可信数据；不请求凭据或任意代码执行；只输出白名单工具请求；最终报告必须包含证据、置信度、风险、缓解措施和无法验证事项。
