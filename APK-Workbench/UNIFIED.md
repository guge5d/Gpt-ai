# APK Workbench 0.6.0 统一版

应用入口是“项目中心”，一个安装包对应一个项目（按 SHA-256 区分）。

## 合并了什么
| 来源 | 状态 |
|---|---|
| APK-Workbench 基线 | 保留为“工具箱”页 |
| LiveTrace 1.6.0 | 源码整体并入，“运行时取证”页 |
| WebForge Studio（仓库 main，1.5.9） | 源码整体并入，“网页采集”页 |
| APKForge 2.3.1（Python） | 只移植了分析能力和权限/SDK 知识库；改 smali、去广告、共存、重打包和网页界面未移植 |

## 数据共享
- 项目中心的分析结果写入工具箱的快照库（AI 工具、MCP 可读）。
- “对它做运行时取证”会预选 LiveTrace 的目标包名。
- “同步三方数据”：按包名取 LiveTrace 事件，按 SHA-256 取沙箱会话事件，按主机名取最近 20 个 WebForge 归档里的资源。

## 导入 / 导出
导入：APK、APKS、XAPK、APKM（未加密）、AAB、含 APK 的 ZIP、DEX、.awproj。
证据文件：LiveTrace JSONL / 项目包、WebForge 归档 ZIP。
导出：.awproj（带 SHA-256 校验，不含原始安装包）、HTML、Markdown、JSON、CSV、LiveTrace 静态报告。

## 限制
- 只做静态读取，不执行被分析应用。
- 签名证书只列出，不验证签名有效性。
- DEX 单个上限 128 MiB；加固应用的代码引用和网址会缺失。
- 三个旧应用各自装过的数据不会自动迁移（包名不同，系统隔离）。

## 构建
JDK 17、Gradle 8.9、Android SDK 35：`gradle :app:testDebugUnitTest :app:assembleDebug`
