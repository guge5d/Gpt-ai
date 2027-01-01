# APK Workbench 0.7.0 统一版

单一界面：底部“项目 / 取证 / 网页 / 工具”四栏，同一套主题，顶部的当前项目在四栏间共享。

## 数据流转
- 导入即保存为项目；工具箱快照库（AI 工具、MCP 可读）同步写入。
- 切到“取证”：当前项目的包名成为采集目标，静态分析自动载入做关联。
- 切到“工具”：直接接着处理当前项目的安装包。
- “网络”页的主机可直接在“网页”栏打开。
- 打开项目时自动同步取证事件、沙箱会话和网页归档；证据页可手动再同步。

## 导入
APK、多选分包、已安装应用、APKS、XAPK、APKM（未加密）、AAB、DEX、JAR、AAR、SO、XML、ZIP、tar / tar.gz / gz、.awproj。
证据文件：LiveTrace JSONL / 项目包、WebForge 归档 ZIP。

## 分析
敏感 API 调用点、网络主机与引用位置、权限与代码对照、深链接、硬编码 IP、包结构与混淆程度、体积构成、加固识别、版本对比、全量代码搜索。

## 导出与预览
TXT、Markdown、AI 用 JSON、HTML、完整 JSON、JSONL、XML、CSV、清单 XML、取证静态报告、全部打包 ZIP、.awproj。
每种格式可在应用内预览，支持章节跳转和书签（随项目包一起导出）。

## 限制
- 只做静态读取，不执行被分析应用；签名证书只列出，不验证。
- DEX 单个上限 128 MiB；加固应用的结果会缺失；JAR/AAR 的 Java 字节码只做文本扫描。
- APKForge 的改 smali、去广告、共存、重打包未移植。
- 旧版三个独立应用的数据不会自动迁移。

## 构建
JDK 17、Gradle 8.9、Android SDK 35：`gradle :app:testDebugUnitTest :app:assembleDebug`
