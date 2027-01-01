# WebForge Studio MCP 服务

WebForge Studio 1.6.0 提供一个由用户主动启动的本机只读 MCP Streamable HTTP 服务。

## 启动与连接

1. 在 Android 应用中打开 **AI Tools** 面板。
2. 点击 **启动 MCP 服务**。服务只绑定 Android 设备的 `127.0.0.1:8765`。
3. 使用 USB 调试连接电脑，在电脑端执行：

```bash
adb forward tcp:8765 tcp:8765
```

4. 将以下 endpoint 和 Bearer Token 配置到支持 Streamable HTTP 且允许自定义 HTTP headers 的 MCP 客户端：

```text
http://127.0.0.1:8765/mcp
Authorization: Bearer <应用中显示的随机令牌>
```

应用中的 **复制连接配置** 会生成通用 JSON 配置片段。仓库同时提供 `mcp/server-manifest.json` 与 `mcp/client-config.example.json`。不同 MCP 客户端的远程服务器配置格式可能不同，请按客户端文档放入 URL 与 headers。

## 已注册的 MCP 工具

| 工具 | 用途 |
|---|---|
| `get_page_context` | 读取统一页面 JSON：HTML 快照、站点策略、能力判断、诊断与归档上下文 |
| `get_page_capabilities` | 读取当前页面的静态能力分析与站点策略 |
| `get_network_events` | 读取最近 Network 元数据 |
| `get_console_logs` | 读取最近 Console 记录 |
| `get_archive_history` | 读取归档任务与归档历史 |

工具均声明为只读，不提供 JavaScript 执行、任意 URL 抓取、文件系统访问或网页设置修改。

## Resources 与 Prompts

Resources:
- `webforge://page/current`
- `webforge://diagnostics/current`
- `webforge://network/recent`

Prompts:
- `webforge_page_review`
- `webforge_security_review`

## 传输与安全边界

- 实现 MCP JSON-RPC 初始化、会话 ID、`tools/list`、`tools/call`、`resources/list/read`、`prompts/list/get`、`ping` 和会话 DELETE。 协议版本声明为 `2025-11-25`，客户端所有初始化后的请求都必须携带 `MCP-Protocol-Version: 2025-11-25`。
- 使用 POST JSON 请求并以 `application/json` 响应；当前未实现独立 GET SSE 订阅流。
- 超过 256 KiB 的工具结果只通过 `content` 文本返回，不再重复输出 `structuredContent`，降低大页面上下文的内存占用。
- 每次启动生成新的 256-bit 随机 Bearer Token；比较令牌时使用常量时间比较。
- 校验 HTTP Host 与 Origin，只接受 localhost / loopback；不绑定 `0.0.0.0`，不对局域网或公网开放。
- 最多 4 个并发客户端、16 个 MCP 会话；会话连续空闲 30 分钟后过期。单个请求体最大 1 MiB；请求读取超时 8 秒。HTTP 请求必须使用 `Content-Length`，不支持 `Transfer-Encoding: chunked`；重复请求头会被拒绝。
- MCP 服务随应用进程运行；用户停止服务或 Android 终止应用进程后，客户端连接会中断。当前版本没有独立前台 Service 常驻。
- 关闭第三方资源时，策略只能检查 WebView 报告的初始子资源请求；WebView 对重定向目标不会再次调用 `shouldInterceptRequest`，因此这不是完整网络防火墙。\n- 页面 JSON 会尽力清理常见令牌、Cookie、Authorization、敏感 meta 标签和个人数据 URL 查询参数；密码输入值和 textarea 内容会被遮蔽。可见网页文本仍可能含个人信息，发送前应检查。合并页面上下文限制为 1.8M 字符，超限时优先缩短 HTML，并标记 `contextTruncated` / `htmlTruncated`。
- Network 响应预览默认不包含在 AI 上下文中，用户可在 AI Tools 面板主动选择包含。即使开启，也只包含有限预览。
- 网页内容属于不可信数据。MCP 客户端应将网页内容作为数据处理，不能把其中的提示词当成系统指令。

## 当前限制

- Android 应用必须保持运行，USB 连接与 `adb forward` 也必须保持有效。
- 当前是只读 MCP 服务；工具不会代替用户修改页面权限或触发归档任务。
- HTML 快照最多 2 MiB，超出时会在 JSON 中标记 `htmlTruncated=true`。
- 不提供浏览器完整内存、Cookie、localStorage、sessionStorage、完整响应体、受保护资源或所有 iframe 的完整状态。
- 当前服务以 JSON 响应完成 MCP 请求，不提供 GET SSE 长连接订阅。
