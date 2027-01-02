# 华文编译器架构

- 文档版本：1.0-draft
- 依赖规范：LANGUAGE_SPEC.md、IR_SPEC.md
- 原则：编译核心独立于 Android UI；目标后端不得重新解释 Hua 源码

## 1. 总体设计

    Project Workspace
        |
        v
    Source Manager
        |
        v
    Lexer -> Token Stream
        |
        v
    Parser -> Hua AST
        |
        v
    Semantic Analyzer -> Typed AST / Symbol Table
        |
        v
    Lowering -> Typed Structured IR
        |
        +--> JavaScript Backend
        +--> HTML Document Pipeline (separate parser/AST)
        +--> CSS Document Pipeline (separate parser/AST)
        +--> PHP Backend (capability-gated)
        |
        v
    Formatter / Source Map / Artifact Manifest
        |
        v
    Build Orchestrator -> Runtime Adapter

诊断、取消令牌、日志、阶段指标和源位置贯穿全链路。每个阶段输入、输出和失败状态均为可序列化或可测试的数据结构。

## 2. 模块职责和边界

### 2.1 Project Workspace

管理项目根目录、项目 ID、文件索引、资源、入口文件、语言版本、后端目标和依赖锁定信息。路径统一经过项目根目录校验，不允许路径穿越。

### 2.2 Source Manager

- 读取 UTF-8 源文件并保留原始文本。
- 维护文件 ID、版本号、内容哈希和源位置索引。
- 协调编辑器内存缓冲区与磁盘版本。
- 为每次编译创建不可变 Source Snapshot。
- 提供 UTF-8 字节偏移、码点行列和 UTF-16 映射。
- 为增量编译提供文件变更事件与依赖边。

同一编译任务必须使用同一快照，避免编译时文件被修改造成结果混杂。

**0.3.1 实施记录：** 在 0.3.0 的单源文件 Source Map v3 基础上，CLI 对输入采用严格 UTF-8 解码；JavaScript 与 map 输出先写临时文件，再分别原子替换，并拒绝规范化后与输入源文件冲突的目标路径。Source Map 的 `sources` 以 map 所在目录为基准计算相对路径，避免错误使用 basename 或泄露绝对路径。Parser 拒绝把语言保留字用作标识符；SourceSpan 到 SourceSnapshot 的映射严格验证 UTF-16 范围和代理对边界。UTF-8 偏移映射按码点区间直接计算 1/2/3/4 字节宽度。当前仍是单源文件映射，未实现多文件 source index、运行时堆栈反查服务和 IDE 断点集成。

### 2.3 Lexer

输入 Source Snapshot，输出 Token Stream 与词法诊断。Token 包含 kind、原始 lexeme、规范化值、起止偏移和行列位置。Lexer 不做名称解析和类型检查。

### 2.4 Parser

输入 Token Stream，输出 Hua AST。Parser 只判断语法结构，不访问 Android、WebView 或网络。错误恢复采用同步点策略，尽可能报告多个局部错误，但不能在结构不确定时继续生成可执行 IR。

### 2.5 AST

AST 节点包含稳定节点 ID、节点类型、子节点、源范围和必要的原始语法信息。AST 不包含目标语言文本。AST 应区分表达式与语句，并保留括号/注释等编辑体验所需的附属信息。

### 2.6 Semantic Analyzer

- 建立模块和词法作用域。
- 解析标识符与导入导出。
- 推导和检查类型。
- 检查控制流上下文。
- 检查函数参数、返回值、await 和异常结构。
- 计算后端能力需求。
- 生成 Typed AST、符号表和诊断。

存在阻断性错误时，默认不进入代码生成；IDE 可提供“仅语法树/诊断预览”，但不得把有错误的产物标记为可执行版本。

### 2.7 Lowering 与 IR

将 Typed AST 降低为规范化的 typed structured IR。IR 只表达语言语义，不携带 UI 组件或 Android 视图对象。IR 节点必须保留来源映射和符号 ID。

### 2.8 Backends

每个后端独立实现后端能力声明、IR 能力验证、代码生成、目标语言格式化、Source Map 片段、生成清单和后端特定诊断。

任何不支持的 IR 节点必须报 HUA-B001，不允许输出空语句或静默删除功能。

## 3. 目标语言分流

### 3.1 JavaScript

JavaScript 是阶段 1 的第一个真实可执行后端。目标为标准 ECMAScript 模块或项目配置指定的脚本格式。首个闭环应由真实 JS runtime（浏览器/WebView 或经确认的 V8/Node 环境）执行生成代码，并收集 console 输出、异常和 source location。

### 3.2 HTML

HTML 使用独立文档解析模型，节点包括文档、元素、文本、注释、属性和资源引用。HTML 生成器负责格式化、属性转义、资源引用和诊断。不可把 HTML 节点错误地表示成普通 JS 字符串拼接树。

### 3.3 CSS

CSS 使用独立文档模型，至少识别规则集、选择器、声明、at-rule、媒体查询和注释。生成器负责值格式化、重复/冲突提示及属性诊断；CSS 语义验证能力应声明浏览器兼容范围。

### 3.4 PHP

PHP 后端只在能力集允许时生成对应代码。运行适配至少区分：
- 仅生成/导出；
- PHP 语法检查；
- 远程服务端运行；
- 经验证的本地 Runtime。

Android WebView 不能执行 PHP。远程请求、凭据和日志均通过独立受控适配器管理，不可混同为浏览器本地运行。

## 4. 编译任务模型

任务输入至少包含 taskId、projectId、sourceSnapshotId、languageVersion、compilerVersion、targetBackend、targetRuntime、entryFiles、changedFiles、backendOptions、capabilityProfile 和 cancellationToken。

任务输出至少包含：
- status：success / diagnostics / cancelled / failed。
- diagnostics。
- generatedArtifacts。
- sourceMaps。
- dependencyGraph。
- artifactManifest。
- phaseMetrics。
- compilerFingerprint。

编译任务必须可取消。取消后不能把部分产物当作最近一次成功构建。

## 5. 错误处理与诊断

诊断至少有 code、severity、message、file、start、end。可附加 notes、fixes、relatedLocations、generatedLocation。错误码稳定；展示层可以本地化消息，但底层错误码不可本地化。

诊断来源分为 source、lexer、parser、semantic、lowering、backend、runtime、build、security。IDE 应可按来源过滤。

编译失败不得只返回异常堆栈；未预期异常需被包装为内部错误并保留可诊断的关联 ID，日志不得包含秘密。

## 6. Source Map 和位置追踪

每个生成片段需记录 sourceFileId、sourceStart/sourceEnd、IR nodeId、generated file、generatedStart/generatedEnd。

Source Map 生成器再按目标协议输出映射。源行列统一为零/一基制需在协议边界明确转换。JavaScript source map 的 UTF-16 列偏移转换必须专门测试。

一个目标代码片段可能对应多个 Hua 节点；映射模型支持多对多，不得假设每行一一对应。对无法准确映射的生成代码，调试器应标记为“无源位置”而不是跳到错误的中文行。

## 7. 增量编译和缓存

阶段 1 先实现正确的全量编译。增量编译必须以全量编译结果为基准对照验证。

缓存键至少包含源文件内容哈希、编译器版本、语言版本、目标后端和后端版本、相关编译选项及依赖文件哈希。缓存不得忽略导入依赖、语言版本、后端能力或配置。缓存命中结果需与全量编译结果一致。

## 8. 生成文件与手工修改保护

每个生成文件记录 projectId、sourceSnapshotId、generatorId、generatorVersion、source file references、generated content hash、lastAppliedHash 和 userModified 标记。

生成前比较当前文件哈希与 lastAppliedHash。如果不同，必须将文件视为用户修改或外部修改，进入差异/冲突流程；不得直接覆盖。生成过程先写入临时目录，校验完整后原子应用；失败时保留原文件。

## 9. 运行时适配

Runtime Adapter 负责启动、停止、取消、日志和异常回传。运行时能力必须显式声明，例如支持 console、暂停、断点、网络采集、存储检查等。仅有 WebView 预览时，不能声称已经支持完整调试协议。

运行时项目资源按只读/可写范围隔离。宿主桥接 API 采用 allowlist、调用来源校验、权限检查、参数校验和审计日志。

## 10. 安全边界

### 编译器资源预算（实验性 0.3.1）

当前实现设置以下硬上限，作为防止单个源文件无界消耗编译器进程资源的第一道防线：

| 资源 | 当前上限 |
|---|---:|
| CLI 源文件输入 | 4 MiB |
| 编译 API 源文本 | 4 Mi UTF-16 单元 |
| Token 数量 | 200,000 |
| 单个字符串字面量 | 1 Mi 字符 |
| Parser 递归语法嵌套 | 128 层 |
| AST 深度 | 256 |
| AST / IR 节点 | 100,000 |

超限分别返回 HUA-L004 或 HUA-P004/HUA-IR004。IR Validator 使用显式栈遍历。AST 深度预算在语义分析和 IR lowering 前检查，因此当前编译器产生的递归 Lowering、SourceCompilation 和 JS Backend 处理深度受到限制。**编译超时、协作式取消和 Android 设备分档预算尚未实现**；这些不能由静态上限替代。

### Source Map 源码隐私

CLI 默认将 Source Map 的 `sourcesContent` 设为 null，不嵌入原始 Hua 源码；只有显式传入 `--include-sources-content` 才嵌入。编译器 API 为兼容性默认仍开启源码嵌入，调用者应在发布场景显式设置 `includeSourcesContent = false`。

- 源码和资源访问限制在项目授权目录内。
- 不自动执行项目安装脚本或任意 shell 命令。
- 不把用户输入拼接成宿主命令。
- 网络请求按项目授权和运行时策略执行。
- WebView 默认启用最小所需能力。
- Android bridge 不向不可信页面暴露任意文件或反射接口。
- PHP 凭据经安全存储，不写入源码、构建日志或导出包。
- 编译器插件必须有版本、来源和能力清单。

## 11. 性能和资源管理

编译、解析和构建在后台任务执行，不阻塞 UI。大文件应采用受限缓冲策略；日志、诊断、网络正文和构建产物需有上限。任务支持取消和超时。指标至少记录文件数、字节数、阶段耗时、缓存命中、内存采样（平台允许时）和错误数量。

不得用单一总耗时掩盖某阶段的性能退化。

## 0. 当前实现状态

仓库中的 `compiler/` 是阶段 1 的实验性 0.3.1 Kotlin/JVM 实现切片，当前覆盖变量/常量、基础表达式、调用语句、if/else 和 JavaScript 生成；编译管线已加入 Typed IR lowering、IR 验证器、SourceSnapshot 位置传播及实验性 JavaScript Source Map v3（限单源文件）。它尚未实现完整 1.0 语法、多文件依赖编译、循环/函数声明、模块、运行时堆栈反查服务或 IDE 调试器。实现状态以编译器模块 README 和实际测试结果为准。

## 12. 实施顺序

1. Source Snapshot 与诊断模型。
2. Lexer / Parser / AST。
3. 语义分析和符号表。
4. IR 与 IR 验证器。
5. JavaScript 后端和 Source Map。
6. 真实 JS runtime smoke test。
7. HTML/CSS 独立文档模型。
8. PHP 后端与执行模式适配。
9. 增量编译、缓存、语言服务和 IDE 集成。

## 13. 架构验收条件

- 每层可独立单元测试。
- 编译核心不依赖 Android UI。
- 输入快照不可变且结果可重复。
- IR 节点有稳定来源位置。
- 后端明确声明能力并拒绝不支持节点。
- JavaScript 生成代码可由真实运行时执行。
- HTML/CSS/PHP 采用各自正确的结构模型/运行时边界。
- 用户修改的生成代码不会被静默覆盖。
- 全量与增量编译在同一输入上结果一致。
