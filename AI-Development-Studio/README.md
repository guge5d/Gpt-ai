# AI Development Studio

AI 原生多语言开发工作站。AI 负责理解上下文并提出变更；本地 Tauri/Rust 宿主负责项目访问、版本校验、审批和文件写入。

## 目标能力
- 九种语言：HTML、CSS、JavaScript、PHP、C++、C#、Rust、Java、Lua。
- 三种工作模式：API 自动、人工中转、纯手动（当前已落地桌面项目工作区与人工中转基础流程）。
- 安全写入策略：原项目、隔离副本/Git Worktree、仅生成 Patch（策略选择器仍在开发）。
- MCP 工具注册、语言服务、构建/测试执行、沙箱和审计（尚未接入）。

## 当前已实现
- React + TypeScript + Vite 工作站界面与 Monaco 编辑器。
- Tauri 2 Rust 桌面宿主；原生选择项目目录、受限文件列表/搜索和 UTF-8 文件读取。
- 九种语言的 Monaco 语言模式映射。
- 人工中转协议解析、操作依赖排序、逐工具参数校验、路径安全预检。
- 提示词包含当前项目会话、revision、文件列表、打开文件内容及 SHA-256。
- 文件创建/更新提案、Diff 预览、本机原生 Yes/No 确认、更新前快照和原子写入。
- Monaco 手动编辑也必须经过同一 Diff 与本机确认流程。
- 更新请求绑定项目 ID、revision 和文件 SHA-256；过期上下文、未保存缓冲区和冲突文件会被拒绝。

## 尚未实现
API 模型适配、MCP 服务注册与调用、删除/回滚 UI、终端/构建/测试执行器、语言服务器、Git Worktree 写入目标选择、持久化任务/审计、完整沙箱和发布打包。

## 开发
要求 Node.js 20+ 与 Rust 工具链。

```bash
npm install
npm run dev
npm run tauri:dev
npm run typecheck
npm test
npm run build
```

注意：Tauri 项目读写能力只在桌面宿主中可用。浏览器预览模式不具备本地项目访问权限。所有外部 AI 输出均视为不可信数据；模型不能自行授予权限，也不能绕过本机确认直接写文件或执行命令。
