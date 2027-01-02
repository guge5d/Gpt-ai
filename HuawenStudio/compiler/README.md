# Hua 编译器（实验性 0.3.1）

这是阶段 1 的第一个编译器实现切片，使用 Kotlin/JVM 编写，编译核心不依赖 Android UI。

## 当前实现范围

- UTF-8 文本扫描；标识符按 Unicode 码点扫描，词元保留原始拼写并附带 NFC 规范化值；符号解析按 NFC 比较。
- 四空格缩进、全角/半角冒号、注释和基础词法诊断。
- 标识符后续字符严格限制为 Unicode 字母、组合标记、十进制数字和下划线；拒绝 ZWNJ/ZWJ 等不可见格式控制符。直接编译 API 也会拒绝不成对的 UTF-16 代理项。
- Lexer 以范围方式扫描 LF、CRLF 和 CR 行边界；最多 200,000 行；边扫描边检查行数并停止超限输入，避免大量空行绕过 Token 预算。
- 变量/常量声明、表达式、函数调用语句、如果/否则。
- 基础静态类型检查、重复声明和未定义名称诊断。
- Typed structured IR（hua-ir-1）模型、AST lowering、符号 ID 绑定和 IR 验证器；JavaScript 后端现消费 IR，不再直接消费 AST。
- JavaScript 代码生成，字符串字面量会转义控制字符及 U+2028/U+2029。
- JavaScript Source Map v3：后端按 IR 节点记录映射片段，使用 Base64 VLQ 编码，保存 `sourcesContent`，JavaScript 源列按 UTF-16 code units 计算。
- CLI 使用有界流读取，源文件最大 4 MiB；严格按 UTF-8 解码，拒绝非法字节序列；检测 JavaScript/Source Map 输出与源文件的规范化路径冲突。
- 编译器资源预算：源文本最多 4 Mi UTF-16 单元、词元最多 200,000（包含 NL、INDENT、DEDENT 和 EOF 等结构 Token）、词法诊断总数最多 10,000 条（含最终 HUA-L004 上限诊断）、单个字符串字面量最多 1 Mi 字符、语法递归嵌套最多 128 层、AST 深度最多 256、AST/IR 节点最多 100,000；超限返回 HUA-L004/HUA-P004，而不是继续无限分配或递归。
- IR Validator 使用显式栈遍历；在构建符号索引和入队前检查根节点/符号数量，并在每次入队前执行节点预算检查，避免外部 IR 的超大参数/分支列表先造成队列膨胀；同时按对象身份检测重复展开，拒绝通过调用参数/条件分支可变列表构造的循环 IR 对象图，避免重复遍历直至耗尽节点预算；校验外部 IR 的调用目标名称，仅允许当前语义层和后端实际实现的内置函数“显示”，拒绝任意 JavaScript 全局函数入口，非法名称返回 HUA-IR005；Parser 对递归语法入口设置深度上限，AST 复杂度在语义分析前迭代检查。 验证器同时检查变量声明节点和标识符引用的 symbolId，拒绝悬空声明符号引用；外部 IR 的符号名称必须符合 NFC 规范化后的 Hua 标识符规则，且一元/二元运算符必须属于后端明确支持的集合；字面量必须满足类型和值域约束（数字必须有限、文本必须是合法 Unicode、布尔必须是 Boolean、空值必须为 null），避免不可信对象的 toString() 或非法值进入生成代码。字面量校验失败返回 HUA-IR009；标识符、运算符表达式及当前内置函数调用的结果类型必须符合其 IR 语义签名，不一致时返回 HUA-IR010。IR 验证器还拒绝同一 scopeId 下重复的 NFC 规范化符号名（HUA-IR011），要求变量声明/表达式语句/条件语句节点自身类型为 VOID，并对模块元数据、符号字符串、nodeId、originNodeIds 和 sourceFiles 设置单项/总量预算（超限返回 HUA-IR004）。
- CLI 默认不把原始 Hua 源码嵌入 Source Map；需要显式传入 `--include-sources-content` 才会写入 `sourcesContent`。编译器 API 为兼容性默认仍允许嵌入，调用者可传 `includeSourcesContent = false`。
- Source Map 的 sources 使用相对于 map 文件目录的路径；SourceSpan 映射严格检查范围；UTF-8 字节偏移表按码点宽度计算。
- SourceManager 对相对项目路径统一分隔符、折叠重复分隔符和 `.`/`..` 段，并拒绝绝对路径、越出项目根目录的路径及控制字符；register/latest/unregister 使用同一规范化规则，保留路径大小写。SourceManager 提供 `unregister(path)` 与 `clear()`，宿主关闭项目时必须释放管理器持有的引用。
- JS/Source Map 双产物写入失败时分别尝试回滚；临时文件清理逐项执行，单项失败不阻断其他清理，清理异常不会遮蔽原始写入异常。相关回滚和清理失败路径已加入可注入故障测试。
- 数字有限性、除零错误和 Unicode 码点文本比较的运行时辅助函数。
- JavaScript 运行时 helper 使用与用户符号隔离的动态名称；Number、Error、Array、Math、console 等宿主全局名被保护，避免用户变量遮蔽生成代码依赖。
- 文本大小比较通过 codePointAt 按 Unicode 码点逐项比较，避免创建完整码点数组。
- 命令行输入 .hua 文件并生成 .js 文件。
- Source Manager 基础模型：不可变 SourceSnapshot、文件版本与 SHA-256 内容哈希、UTF-16 到 UTF-8 字节偏移映射、Unicode 码点列号及 LF/CRLF/CR 行定位；快照贯穿 Lexer，Token/Diagnostic/AST/IR 保留文件身份及双单位范围；SourceCompilation 校验 SourceSpan 与快照一致。

## 暂未实现

当前 IR 仍只覆盖变量/常量、基础表达式、具名调用和 if/else；循环、函数声明、模块、异常、字符串插值、数组/对象、HTML/CSS/PHP 后端、IDE、完整运行器和 APK 打包尚未实现。Source Map v3 已接入单文件 JavaScript 后端与 CLI，但多文件 sources 索引、运行时堆栈反查/断点服务、调试器集成和增量 map 更新仍未实现。AST nodeId 由源文件 ID、节点类型和源范围派生，Lowering 写入 IR originNodeIds；SourceSnapshot 贯穿当前 Lexer/Parser/IR 子集，SourceSpan.start/end 仍是 JVM UTF-16 索引，UTF-8 字节偏移独立保存，语言诊断列按 Unicode 码点计数。当前不应将 0.3.1 称为 Hua 1.0 完整编译器。

## 构建与使用

需要 JDK 21 和已安装的 Gradle。当前仓库尚未提交 Gradle Wrapper，也尚未配置 Gradle 依赖锁定；编译器使用 JDK 21 工具链，但生成 JVM 17 字节码，便于后续接入 Android 宿主。

运行单元测试：

```bash
gradle test
```

编译示例：

```bash
gradle run --args="samples/hello.hua"
```

运行生成代码的 Node.js 冒烟测试：

```bash
bash scripts/smoke-test.sh
```

也可以指定输出路径：

```bash
gradle run --args="samples/hello.hua build/hello.js"
```

成功后生成 JavaScript 文件及同目录的 `.js.map` 文件，JavaScript 末尾包含 Source Map URL；源文件必须是合法 UTF-8，且任一输出路径不得指向源文件本身。CLI 默认不嵌入原始源码；只有明确指定 `--include-sources-content` 才将源码写入 map。两份产物在写入异常时会尝试回滚到旧版本，但进程被强制终止或回滚本身失败时仍不具备跨文件崩溃原子性。失败时输出 HUA-* 诊断并以非零状态退出。

## 示例

见 samples/hello.hua。当前阶段以编译器核心和可重复测试为主，不触发云端构建。


## 当前测试与验证状态

当前五个 JUnit 测试文件共 **85 项 `@Test` 方法**：`HuaCompilerTest.kt` 49 项、`HuaCompilerCliTest.kt` 12 项、`SourceCompilationTest.kt` 5 项、`SourceMapTest.kt` 9 项、`SourceModelTest.kt` 10 项。该数字仅为源码静态计数；Gradle/JUnit 尚未实际执行，不代表通过。Node.js 冒烟测试、压力测试、CI 和 Android 真机验证也尚未执行。

词法诊断总数上限为 10,000 条，包含最终 HUA-L004 上限诊断；达到上限后立即停止扫描。Lexer 的普通 Token 扫描循环和字符串字面量内部扫描循环均检查 `limitReached`，字符串中的非法转义达到上限后不会继续遍历剩余字符。结构 Token（换行、缩进、反缩进和 EOF）也计入同一 Token 预算，不允许通过文件尾部标记突破上限。


## BUG-30：外部 IR 作用域、语句类型与元数据预算校验

- 同一 scopeId 下不允许出现重复的 nameNormalized，返回 HUA-IR011；不同作用域允许同名。
- HuaIrVariableDeclaration、HuaIrExpressionStatement、HuaIrIf 的节点类型必须为 VOID，违规返回 HUA-IR010。
- 模块元数据、符号字段、nodeId、originNodeIds 和 sourceFiles 均有长度/总量/数量预算，违规返回 HUA-IR004。
- 新增重复作用域名称、跨作用域同名、语句类型错误及外部元数据/来源映射超限回归测试。

## BUG-29：外部 IR 操作数、条件与变量初始化类型校验

- 一元逻辑非只接受 BOOLEAN/ANY；一元正负只接受 NUMBER/ANY。
- 数值运算只接受 NUMBER/ANY；文本加法只接受 TEXT/TEXT；逻辑运算只接受 BOOLEAN/ANY。
- 相等比较要求类型相同或至少一侧为 ANY；关系比较只接受 NUMBER/TEXT/ANY 且已知类型必须兼容。
- if 条件只接受 BOOLEAN/ANY，拒绝依赖 JavaScript truthy 规则的非布尔条件。
- 变量声明必须满足 initializer.type 与 symbol.inferredType 一致，并检查 declaredType 与 inferredType/initializer 的赋值兼容性。
- 类型违规统一返回 HUA-IR010 并保留对应 nodeId。
- 新增 irValidatorRejectsOperandConditionAndInitializerTypeMismatches，覆盖一元错误操作数、文本减法、数字逻辑运算、非布尔 if 条件和变量初始化类型不兼容。
- 当前五个 JUnit 测试文件共 81 项源码测试；尚未执行 Gradle/JUnit、Node.js、CI 或 Android 真机验证。
