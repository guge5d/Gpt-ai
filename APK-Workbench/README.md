# APK Workbench

An offline-first Android APK inspection and reverse-engineering workbench.

## Current modules
- Local SAF import; APK code is never executed.
- DEX extraction and Baksmali disassembly for multidex APKs.
- Binary AndroidManifest.xml decoding through apk-parser.
- Permission audit: Android permissions plus OEM namespace recognition for Huawei/Honor, Xiaomi/MIUI, OPPO/ColorOS/OnePlus, vivo/iQOO, Samsung and Meizu. Unknown vendor permissions remain visible rather than being silently discarded.
- Advertising SDK signature matching for common mediation/ad stacks (Google Mobile Ads, AppLovin, Unity Ads, Meta, LevelPlay/ironSource, Pangle, Mintegral, Huawei Ads, Baidu, Kuaishou and Xiaomi).
- Static domain/IP extraction from DEX and selected APK resources/configuration files.
- User-triggered TCP reachability check to port 443. The endpoint list displays only the address and connection result; it does not invent a purpose declaration.
- JSON pretty printing and text/Smali/XML preview.


## Local AI Agent tools

The app includes a model-independent local tool registry. It exports an OpenAI-compatible `tools` array through `AgentToolRegistry.openAiToolsJson()`, and executes returned calls through `AgentToolRegistry.execute(name, argumentsJson, context)` or `handleToolCall(toolCallJson, context)`.

Every advertised tool has a local implementation:

| Tool | Function |
|---|---|
| `get_analysis_summary` | Current file and analysis summary |
| `list_analyzed_files` | APK entry / generated Smali path listing |
| `search_analysis` | Search report text and file paths |
| `get_declared_permissions` | Permission audit section |
| `get_detected_ad_sdks` | Detected ad / mediation SDK signatures |
| `list_network_endpoints` | Static domain/IP list |
| `translate_local` | Offline Chinese-English glossary translation |
| `format_json` | Validate and pretty-print JSON |
| `run_apk_operation` | Dispatch safe APK/XML local operations through the host-provided operation executor |

A host application can pass the exported tool schemas to a custom model that supports function/tool calling, then dispatch each returned function name and JSON arguments to this registry. No model API key or network connection is needed by the registry itself. The app does not silently invent tools: unknown tool names and invalid arguments return structured errors.

## Offline bilingual dictionary

A bundled Chinese-English glossary covers Android, APK, DEX, Smali, reverse engineering, networking, permissions, advertising SDKs and common game-engine/resource terminology. It works without network access. It is a terminology and phrase matcher, not a neural machine translation engine; long free-form sentences may remain partly untranslated or read unnaturally.

## Interpretation limits
- A declared permission is not proof that the app actually exercised it; runtime grants and OS policy also matter.
- OEM permission namespaces are recognized heuristically. A permission name alone cannot establish its exact behavior on every firmware release.
- Ad SDK detection is signature-based and may miss obfuscated, dynamically loaded or custom SDKs; a match is not proof that an ad was displayed.
- Domains/IPs are static strings found in scanned files. They may be dead, unused, encrypted, assembled at runtime or unrelated. A failed TCP probe can reflect firewall, DNS, regional routing or server policy; it does not prove an endpoint is malicious.
- TCP probing is performed only after the user taps the check button. The app itself uses INTERNET solely for this optional check; file parsing remains local.

## Build
Targets Android API 35, min API 26, JDK 17, Gradle 8.9.
Run gradle :app:assembleDebug from this directory.

## Security
Only analyze files the user is authorized to inspect. Treat imported files as untrusted input and never execute APK code.


## APK 工程工具箱

工具箱提供以下本地操作入口。**“可执行处理”与“静态审计/映射计划”会明确区分**，不会把仅分析的功能标成已修改 APK。

| 功能 | 当前实现 |
|---|---|
| APK 签名 | 支持选择本地 JKS / PKCS12、别名和密码；通过 apksig 执行 v1/v2/v3 签名，并在导出前做签名验证。 |
| XML 翻译模式 | 解码 APK 内二进制 AndroidManifest.xml 并导出可读 XML；支持普通文本 XML 格式化。 |
| APK 优化 | ZIP 条目重新压缩；输出会清除旧 v1 签名块，必须重新签名。当前不是完整的资源表/DEX 优化器。 |
| XML 批量替换 | 对 APK 中可读的文本 XML 条目做批量查找替换；二进制 XML 会跳过。不会自动重建 resources.arsc。 |
| APK 共存 | 读取原 package 并生成改包检查清单；当前不直接改写已编译 APK。 |
| RES 资源混淆 | 输出确定性、可逆的资源路径映射 JSON；当前不直接改写已编译资源。 |
| RES 资源精简 | 扫描文本 XML 资源引用并生成候选审计；不自动删除资源，避免误删运行时动态引用。 |
| RES 反资源混淆 | 生成反向映射表；需要后续完整资源表重建器才能安全回写 APK。 |
| 去除签名校验 | 不提供绕过第三方应用签名/完整性保护的功能；以签名审计和签后验证替代。 |
| DEX 字符串解密 | 扫描 DEX 中可直接恢复的 Base64 字符串候选和常见解密 API 线索；不执行 APK，也不通用破解运行时密钥。 |
| 数据复用优化 | 按 SHA-256 扫描 APK 条目中的完全重复内容，估算理论空间收益；不删除需被资源表/代码引用的条目。 |
| DEX 混淆对抗 | 静态识别反射、动态加载、字符串保护、壳/混淆器特征；提供定位线索，不绕过反调试/反篡改。 |
| 注入日志记录 | 导出仅供自有应用 debug 源码使用的日志模板；不向任意第三方 APK 注入隐藏代码。 |
| DEX 重新划分 | 读取现有 multidex 容量与 method_ids 数量；当前不重写 DEX 索引图，不做伪拆分。 |
| 注入文件提供器 | 导出 exported=false、grantUriPermissions=true 且限定 files-path 的 FileProvider 模板；需集成到自有应用源码。 |

### 安全与格式边界

- 修改 ZIP 内的 XML/资源后，原 APK 签名会失效；必须使用用户自己控制的密钥重新签名。签名证书不同通常意味着不能覆盖安装原应用。
- Android APK 中的 Manifest 和多数资源 XML 是二进制格式；资源名、资源 ID 和 DEX 中的引用存在交叉关系。只改 ZIP 文件名或 Manifest package 不能得到可靠的 APK 共存包。
- 资源精简、资源重命名、DEX 重新划分需要基于 resources.arsc 和完整 DEX 索引关系构建器；在这些解析器尚未具备时，工具只输出分析报告或可逆映射文件。
- 日志与 FileProvider 模板只面向用户拥有/维护的应用源码工程。FileProvider 必须使用最小路径白名单，避免扩大文件暴露面。
- 密钥库只在本次签名操作中读取，密码不会写入项目文件；不要把 keystore 或密码上传到仓库。
