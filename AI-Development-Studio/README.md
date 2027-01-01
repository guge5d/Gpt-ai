# AI Development Studio

AI 原生多语言开发工作站。AI 负责理解、规划和提出修改；本地工作站负责文件访问、工具执行、权限与审计。

## 核心能力
- 九种语言：HTML、CSS、JavaScript、PHP、C++、C#、Rust、Java、Lua。
- 三种模式：API 自动、人工中转、纯手动。
- 安全写入：原项目、隔离副本/Git Worktree、仅生成 Patch。
- 人工中转：提示词生成、结构化批量请求解析、依赖排序、逐工具参数校验与安全预检；真实执行器仍在开发中。
- MCP：工具发现、Schema、权限控制和调用审计。
- 语言感知：专属格式化、诊断、构建与测试。

## 当前状态
独立工程目录。当前阶段提供产品文档与 Web UI 起点；桌面容器、语言服务、MCP 执行器和沙箱按路线接入。

## 开发
要求 Node.js 20+。

```bash
npm install
npm run dev
npm run typecheck
npm run build
```

模型输出始终是不可信输入。模型不能自行授予权限，也不能绕过策略引擎直接写文件或执行命令。