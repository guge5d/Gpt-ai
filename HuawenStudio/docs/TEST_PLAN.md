# 华文编程工坊测试与验收计划

- 文档版本：1.0-draft
- 关联规范：LANGUAGE_SPEC.md、COMPILER_ARCHITECTURE.md、IR_SPEC.md
- 原则：测试实际行为，不以界面存在或代码已提交代替验收

## 1. 测试分层

1. 词法单元测试：Token 分类、值、位置和非法输入。
2. 语法单元测试：合法/非法程序、AST 结构、错误恢复。
3. 语义测试：符号、类型、作用域、控制流和后端能力。
4. IR 测试：结构、类型、符号引用、来源映射和验证器。
5. 后端测试：输出语法、确定性、格式和语义等价。
6. 运行时集成测试：生成代码由真实运行时执行。
7. 项目集成测试：多文件、导入、生成保护、保存与导出。
8. Android 测试：生命周期、权限、WebView、构建和真机运行。
9. 安全测试：路径穿越、桥接滥用、秘密泄漏和网络授权。

## 2. Lexer 测试集

必须覆盖中文/英文/下划线/中英混合标识符、关键字与普通标识符、NFC/NFD 规范化冲突、UTF-8 非法序列、数字格式/溢出、三种文本引号、转义和插值、中文/ASCII 运算符、注释、空行、缩进和 TAB（必须触发 HUA-L001）。
补充覆盖 ZWNJ/ZWJ 等不可见格式控制符、孤立 UTF-16 代理项、LF/CRLF/CR 三种行结束符、超量空行/注释行，以及行数上限触发时的诊断位置；不得让空白行绕过输入资源预算。

每个 Token 测试应断言 kind、lexeme、normalizedValue、byteOffset、line/column。

## 3. Parser 测试集

### 合法样例

- 单变量和常量声明。
- 类型标注与类型推导。
- 嵌套算术表达式和优先级。
- 数组/对象字面量与访问。
- if/else-if/else 多层分支。
- while、repeat、foreach 与嵌套 break/continue。
- 函数参数、返回和函数调用。
- import/export。
- async/await。
- try/catch/finally。
- 多行括号表达式和插值表达式。

### 非法样例

- 缺失表达式、括号或字符串终止符。
- 代码块缺失、缩进不一致、意外缩进。
- 同级块错误缩进。
- 否则前缺少如果。
- 函数参数缺少类型或分隔符。
- 重复捕获/最终块或空尝试块。
- 循环头缺少条件或次数。
- 表达式跨行但不在允许的分隔符中。

每个失败样例应断言诊断代码、源范围和恢复后的后续节点，不只断言“解析失败”。

## 4. Semantic / Type 测试集

覆盖同作用域重复定义、未定义变量/函数、作用域遮蔽、常量重复赋值、数字/文本混合运算、非布尔条件、函数实参数量与类型不符、缺失返回、不一致返回类型、循环外 break/continue、函数外 return、非异步上下文 await、导入路径越界、循环依赖和后端能力不足。

还必须验证：NaN 与任何值不相等、正零与负零相等、数组/对象按引用身份比较；文本长度按 Unicode 码点计数；数组越界和除零产生 HUA-R001；重复次数只接受有限非负整数；对象遍历按 Unicode 码点序排序；非文本插值必须要求显式转文本。 另外验证转数字的完整字符串匹配及溢出失败、转文本的稳定格式、转布尔的限定输入集合、文本转义序列和非插值对象键。

## 5. IR 测试集

- 每个 AST 节点映射到预期 IR kind。
- IdentifierReference 均解析到 symbolId。
- BinaryExpression 类型与 operator 一致。
- 嵌套循环跳转目标正确。
- 源范围从 AST 正确传递到 IR。
- synthetic 节点明确标记。
- 重复 nodeId、悬空 symbolId 和无效控制流被 Validator 拒绝。
- IR 序列化/反序列化后语义等价。

## 6. JavaScript 后端与真实执行

阶段 1 的核心验收必须真实执行生成 JavaScript，而不是只比较字符串。

覆盖变量、常量、字面量、运算符优先级、严格相等、短路求值、条件、循环、函数、作用域、数组、对象、插值、async/await、异常传播、显示函数、运行时异常定位和多次编译输出字节一致。

运行测试必须记录 runtime 名称/版本、平台、输入程序、stdout、异常和退出状态。运行时未启动或测试被跳过不得计为通过。

## 7. HTML / CSS / PHP 测试

### HTML

嵌套元素、文本、属性、转义、无效属性/引用、资源路径；生成文件由 WebView/浏览器真实渲染。

### CSS

规则、选择器、声明、媒体查询和 at-rule；非法语法与未知属性诊断；重复声明和冲突提示；生成 CSS 应用到实际页面，并断言 computed style 或视觉行为。

### PHP

变量、表达式、条件、循环、函数、数组/对象；标准 PHP 语法检查；目标运行环境版本明确记录；远程运行和本地 Runtime 分开测试。未安装/未验证 Runtime 时只验生成和静态检查，不得宣称执行通过。

## 8. Source Map / Debug 测试

测试单行/多行映射、中文 BMP 与非 BMP 字符列偏移、一个源节点生成多段目标代码、多个源节点生成同一目标代码段、synthetic 代码不错误指向用户行、编译错误与运行时异常定位一致，以及运行时协议列单位转换。

## 9. 项目与数据完整性测试

- 新建、打开、保存和关闭项目。
- 多文件相对路径导入。
- 文件重命名后的引用更新。
- 导入/导出后文件内容、编码和目录完整。
- 大文件和超长行编辑。
- 内存缓冲区与磁盘文件冲突检测。
- 生成前 hash 比较。
- 用户手改目标文件后进入冲突流程。
- 取消/失败生成不破坏原文件。
- 崩溃恢复后恢复最近有效快照。

## 10. 安全测试

测试项目相对路径 ../ 穿越、符号链接/URI 边界、未授权文件/网络/剪贴板/设备 API、WebView bridge 来源与参数校验、恶意页面访问宿主能力、凭据进入日志/导出物、超大日志/响应体导致资源耗尽，以及未经确认执行依赖安装脚本。

## 11. Android 验收

覆盖手机/平板、横屏/竖屏、深浅色、安装启动、权限授予/撤销、Activity/Compose/WebView 生命周期恢复、运行任务取消、WebView 崩溃恢复、Debug APK 包名/版本/签名/SHA-256 校验，以及 APK 在实际设备安装并运行示例项目。

CI、APK 构建与真机验证状态分别报告。

## 12. 性能基准

基准报告记录设备型号、Android 版本、CPU/内存条件、项目文件数、总字节数和测试步骤。指标包括冷启动、项目打开/保存、Lexer/Parser/Semantic/IR/Backend 各阶段耗时、全量/增量编译、Web 预览启动、内存峰值、日志量、后台任务取消时间、APK 构建耗时和产物大小。

不得只使用单次测量宣称性能达标；应使用多次采样报告中位数和离散程度。

## 13. 阶段门禁

### 阶段 0：规范
- [ ] 产品边界和优先级明确。
- [ ] 语言规范关键语法无歧义。
- [ ] IR 覆盖阶段 1 核心语法。
- [ ] 架构明确模块边界和运行时边界。
- [ ] 测试计划覆盖关键语法及风险。

### 阶段 1：最小编译闭环
- [ ] Lexer/Parser/AST/semantic/IR/JS 后端单元测试通过。
- [ ] 固定正反例测试集通过。
- [ ] JS 生成结果通过真实 runtime 执行。
- [ ] 错误与运行异常可定位回 Hua 源位置。
- [ ] 同输入产生确定性输出。

阶段门禁只在所有必需项通过后关闭。未通过项应记录原因，不得通过降低验收标准来标记完成。

## 追加：compiler 0.1.0 当前切片测试

- 中文变量/常量声明及 if/else 编译成功。
- 未定义标识符必须产生 HUA-S002。
- 非布尔条件必须产生 HUA-S003。
- TAB 缩进必须产生 HUA-L001。
- 链式比较必须产生 HUA-P001。
- 文本 + 文本应调用运行时拼接 helper；数字 + 文本必须产生 HUA-S003。
- 除零 helper 必须抛出 HUA-R001；生成代码还需在后续 Node/WebView 集成测试中验证。

本轮只提交测试代码，未执行 Gradle/JUnit，因此这些项目仍标记为待运行。

## 追加：compiler 0.1.1 Unicode 与字符串回归

- NFC/NFD 规范等价标识符解析到相同名称。
- 同作用域中规范化后相同的标识符必须产生 HUA-S001。
- 补充平面 Unicode 字母可作为标识符起始字符和后续字符。
- 源列号按 Unicode 码点计数；start/end 偏移明确为 JVM UTF-16 索引，并用补充平面字符前置的诊断位置验证。
- JavaScript 字符串中的 C0 控制字符、U+2028 和 U+2029 必须安全转义。
- 以上测试代码已补充；尚待 Gradle/JUnit 实际执行。

## 追加：compiler 0.2.0 Typed IR

- 编译成功结果必须携带 hua-ir-1 模块。
- 声明符号必须包含原始名称、NFC 名称、类型、可变性、作用域 ID 和声明源位置。
- 标识符引用必须绑定到已存在 symbolId。
- IR nodeId 在单个模块内唯一。
- IR 验证器必须拒绝悬空 symbolId。
- JavaScript 后端必须消费 IR，而不是 AST。
- 当前 IR 只覆盖变量/常量、基础表达式、调用和 if/else；多文件 Source Manager 生命周期和多文件 Source Map 仍待实现。单源文件 Source Map v3 已在 compiler 0.3.0 接入。
- 新增 IR 测试代码已提交；Gradle/JUnit 尚未执行。

## 追加：Source Manager 基础模型

- SourceSnapshot 必须保留 UTF-8 字节偏移、UTF-16 偏移、Unicode 码点列号和 UTF-16 列号。
- 必须覆盖中文 BMP 字符、补充平面字符、LF/CRLF 和跨行位置；拒绝拆分代理对的偏移及非法孤立代理项。
- 文件重新注册后版本递增，旧快照内容不得被修改。
- 内容哈希必须随源文本变化。
- 已新增 SourceModelTest 与 SourceCompilationTest，覆盖文件快照、UTF-8/UTF-16 映射、诊断范围映射、IR 节点与符号来源范围，以及 AST nodeId 经 Lowering 写入 IR originNodeIds；测试尚未执行。HuaSourceCompiler 已将同一 SourceSnapshot 传入 Lexer；Token/Diagnostic/AST/IR 的 SourceSpan 保留文件身份与 UTF-8/UTF-16 边界，Parser 已为当前语法子集生成完整复合范围。多文件工程级 Source Manager、跨文件 Source Map 与调试器反查服务仍待实现。


## 追加：SourceSnapshot 贯穿 Lexer 的位置回归

- HuaSourceCompiler 必须把不可变 SourceSnapshot 传入 HuaCompiler/Lexer。
- Lexer 产生的 Token/Diagnostic SourceSpan 必须携带 fileId，并保留 UTF-16 start/end 与 UTF-8 字节 start/end。
- AST 表达式与语句 nodeId 必须包含源文件身份，避免不同文件相同偏移产生相同 ID。
- Parser 合成声明、条件、单目/双目表达式和调用范围时必须覆盖完整语法片段，并保留首尾 Token 的文件身份与 UTF-8 字节边界。
- 词法错误、语义错误和 IR 节点必须能从 SourceSpan 映射回同一 SourceSnapshot。
- 测试覆盖中文和补充平面字符前置、TAB 词法错误、CRLF、调用表达式和跨文件 nodeId 身份。
- 本轮测试代码已补充；Gradle/JUnit 尚未实际执行，不代表通过。

## 追加：JavaScript Source Map v3（compiler 0.3.0）

- 输出 JSON 的 version 必须为 3，包含 sources、names、mappings 和 sourcesContent；可选 file 指向生成的 JavaScript 文件名。
- mappings 使用 Base64 VLQ；generated column 每条生成行重置，source index/original line/original column 使用全局增量。
- JavaScript 生成列和 Hua 原始列均按 UTF-16 code units、零基计算；不得用 Unicode 码点列代替 Source Map 列。
- 每个映射点必须关联正确的 sourceIndex、IR nodeId 和 AST originNodeIds；单个 IR 节点可在生成代码多个位置产生映射。
- SourceSnapshot 与 IR SourceSpan 的文件身份必须一致；错配必须失败，不得静默丢弃映射。
- sourcesContent 必须与 sources 顺序一一对应；CLI 默认使用 null，不嵌入源码，只有显式启用 `--include-sources-content` 才写入原始文本。编译器 API 的默认行为仍为兼容性保留源码嵌入，调用者可显式关闭。
- CLI 必须同时写出 JavaScript 和同目录 .js.map，且 JavaScript 末尾 sourceMappingURL 与 map 文件名一致。
- 测试覆盖 VLQ 增量编码、空映射/多行、中文与补充平面字符列、确定性输出、无 SourceSnapshot 时不伪造映射。
- SourceMapTest 当前 9 项；覆盖 UTF-16 孤立代理项 JSON 转义与合法代理项对保留。五个测试文件当前静态计数为 69 项，尚未执行 Gradle/JUnit，CI 与真实运行时验证均未执行。


## 追加：compiler 0.3.1 稳定性回归

- 声明位置拒绝 LANGUAGE_SPEC.md 定义的保留字和字面量名；布尔/空值字面量仍可正常出现在表达式中。
- CLI 严格拒绝非法 UTF-8 输入并返回明确 HUA-L002，不允许解码器静默替换字节。
- CLI 拒绝 JavaScript 输出或 .js.map 输出与源文件规范化后相同的路径；覆盖检查包括已存在的符号链接/硬链接目标。
- Source Map sources 使用 map 文件目录到源文件的相对路径；跨目录输出必须有回归测试。
- SourceSpan 范围拒绝负数、超出文件长度、start 大于 end、拆分 UTF-16 代理对的偏移。
- UTF-8 偏移映射覆盖 1/2/3/4 字节码点，并避免逐码点临时 String/ByteArray 分配。
- 本轮新增 8 项回归测试代码；全套 54 项测试仍待 Gradle/JUnit 实际执行。Node.js 运行时和 CI 尚未执行，不计为通过。


## 追加：错误报告修复回归（compiler 0.3.1）

- CLI 使用最多读取 4 MiB + 1 字节的有界流；超限返回 HUA-L004，不调用无界 readAllBytes。
- 编译 API/SourceManager 限制源文本长度；Lexer 限制 Token 数与字符串字面量长度；Parser 限制递归语法深度；AST 在语义分析前以迭代方式检查最大深度和节点数。
- IR Validator 使用显式栈迭代遍历，并限制验证节点数；由编译器产生的 Lowering、SourceCompilation 和 JS Backend 输入受 AST 深度预算约束。
- CLI 默认 Source Map 不包含 sourcesContent；显式传入 --include-sources-content 才允许嵌入源码。
- JavaScript 后端对 ECMAScript 保留标识符使用按 symbolId 稳定生成的安全目标名称，声明与引用使用同一映射。
- SourceManager 提供 unregister/clear，测试验证清理管理器引用不影响已被调用者持有的不可变快照。
- JS/map 写入失败时尝试恢复两份旧产物；第二次临时文件创建失败时必须清理第一个临时文件。
- 故障注入测试覆盖第二次原子替换失败与第二个临时文件创建失败。
- 本轮新增 17 项回归测试代码；全套 54 项测试仍待 Gradle/JUnit 实际执行。未执行压力测试、Node.js 完整语法验证或 CI。


## 追加：compiler 0.3.1 产物回滚与清理故障注入

- 第二次产物移动失败后，map 与 JavaScript 必须分别尝试恢复；map 恢复失败不得阻断 JavaScript 恢复。
- 每个恢复异常必须保留为原始写入异常的 suppressed exception，并标明失败产物。
- 第一个临时文件创建后，目标文件状态检查和后续临时文件创建均必须处于 try/finally 保护区。
- 单个临时文件删除失败不得阻断其他临时文件/备份的清理。
- 主操作失败时，清理异常不得遮蔽主错误；主操作成功但清理失败时，必须明确提示产物已写入但临时资源清理不完整。
- 以上新增 3 项故障注入测试，测试源码总计 54 项；尚未实际运行 Gradle/JUnit，不计为通过。


## 追加：JavaScript 运行时名称空间回归（RUNTIME-07/08）

- 用户声明 __huaFinite、__huaAdd、__huaDiv、__huaMod、__huaCompare 不得与编译器内部 helper 重复声明。
- 用户声明与内部 helper 新命名空间候选名相同的标识符时，helper 必须继续分配唯一名称，且所有调用点使用同一名称。
- 用户声明 Number、Error、Array、Math、console 时，生成代码中的内建 helper 与 显示 仍必须绑定宿主全局对象。
- Node.js 集成回归应真实编译并执行同时包含上述冲突名称的 Hua 程序，断言 stdout 与退出码；仅检查生成文本不计为运行时通过。
- 新增 2 项 JUnit 结构回归测试和 smoke-test.sh Node 执行场景；本地尚未运行，不计为通过。


## 当前测试计数校正（2027-01-02）

五个 JUnit 测试文件当前静态计数为 59 项：HuaCompilerTest 27、HuaCompilerCliTest 12、SourceCompilationTest 5、SourceMapTest 8、SourceModelTest 7。历史追加记录中的 51/54 项是对应旧提交时的快照，不代表当前总数。59 项均尚未在本轮实际运行。


## 追加：外部 IR 验证器资源边界（2027-01-02）

- 验证器必须在构建符号索引和遍历队列前限制根声明数量与符号数量。
- 遍历外部构造的 IR 时，必须在每个子节点入队前检查累计节点预算；不能先将超大参数列表或分支列表全部复制到队列，再检查已访问数量。
- 必须覆盖超大根声明列表、超大符号列表和单节点超大参数扇出。
- 超限返回 HUA-IR004；测试只验证拒绝路径，不把未执行的测试源码计为通过。
- 新增 2 项 JUnit 回归测试；当前五个测试文件共 64 项源码测试，仍待本地 Gradle/JUnit 执行。


## 追加：Lexer 密集长行列号复杂度回归（2027-01-02）

- Lexer 在扫描单行多个 Token 时，应维护增量 Unicode 码点列号；不得对每个 Token 重复扫描从行首到 Token 起点的前缀。
- 长行中包含补充平面 Unicode 标识符时，后续诊断列号仍按 Unicode 码点计数。
- 新增密集长行回归用例，覆盖 5,000 个算术 Token 前缀后的非法字符列号。
- 当前五个测试文件静态计数为 64 项：HuaCompilerTest 32、HuaCompilerCliTest 12、SourceCompilationTest 5、SourceMapTest 8、SourceModelTest 7。所有测试仍待实际运行。


## 追加：SourceManager 路径身份与项目根目录边界（2027-01-02）

- `src/main.hua`、`src//./main.hua`、`src/nested/../main.hua` 与 Windows 分隔符写法必须规范化为同一相对路径身份。
- register、latest、unregister 必须调用同一规范化逻辑，文件 ID 和版本号不能因路径别名分裂。
- 拒绝 POSIX 绝对路径、Windows 盘符路径、越出项目根目录的 `..` 和路径控制字符。
- 路径大小写保持原样；本层不擅自实施大小写折叠。
- 新增 3 项 SourceModelTest，覆盖路径别名、绝对/越界路径和查找/注销一致性。
- 当前五个测试文件静态计数为 67 项；测试尚未执行。


## 追加：外部 IR 循环对象图拒绝（2027-01-02）

- 外部调用者可通过可变参数/分支列表构造循环 IR 对象图；显式栈遍历若只按 nodeId 报重复但仍继续展开，会重复调度节点直至耗尽全局节点预算。
- 验证器必须额外按对象身份跟踪已展开节点；同一对象再次出现时保留 HUA-IR001 重复节点诊断，但不再次展开其子节点。
- 新增循环 HuaIrCall.arguments 与 HuaIrIf.thenBranch 回归测试；两类循环都应快速返回 HUA-IR001，而不是 HUA-IR004 资源预算错误。
- 当前五个测试文件静态计数为 69 项：HuaCompilerTest 33、HuaCompilerCliTest 12、SourceCompilationTest 5、SourceMapTest 9、SourceModelTest 10。尚未执行 Gradle/JUnit。


## 追加：外部 IR 变量声明符号引用完整性（2027-01-02）

- HuaIrVariableDeclaration.symbolId 必须指向当前模块 symbols 中存在的符号。
- 标识符引用和变量声明均使用 HUA-IR002 拒绝悬空 symbolId，并在诊断中保留对应 nodeId。
- 回归测试构造缺少符号表项的变量声明，断言验证失败且产生 HUA-IR002。
- 当前五个测试文件静态计数为 **70 项**：HuaCompilerTest 34、HuaCompilerCliTest 12、SourceCompilationTest 5、SourceMapTest 9、SourceModelTest 10。测试尚未实际运行。


## 追加：词法诊断洪泛预算

- 对单行连续非法字符和单个字符串内重复非法转义执行诊断洪泛测试。
- 词法诊断总数最多 10,000 条（包含最终 HUA-L004 上限诊断）；达到上限后应立即停止扫描。
- 测试断言诊断列表恰好不超过 10,000 条，且最后一条明确表示资源预算超限。
- 测试代码已提交，尚未执行 Gradle/JUnit。


## 当前测试源码计数校正（2027-01-02）

当前五个 JUnit 测试文件静态计数为 **72 项**：
- `HuaCompilerTest.kt`：36
- `HuaCompilerCliTest.kt`：12
- `SourceCompilationTest.kt`：5
- `SourceMapTest.kt`：9
- `SourceModelTest.kt`：10

该数字是源码中 `@Test` 方法数量，不代表测试通过。当前尚未执行 Gradle/JUnit、Node.js 冒烟测试、压力测试、CI 或 Android 真机验证。历史追加记录中的 69/70 项均为对应旧提交时的快照。


## 追加：词法诊断总数边界校正

- `MAX_DIAGNOSTICS` 表示最终诊断列表的总数上限，包含 HUA-L004 上限诊断本身。
- 两项洪泛测试必须断言结果诊断数量等于上限 10,000，而不是 10,001。
- 达到预算时不得先累计 10,000 条普通诊断再追加第 10,001 条上限诊断。
- 本项测试代码已更新，仍待 Gradle/JUnit 实际执行。


## 追加：Lexer 结构 Token 预算边界（2027-01-02）

- Token 总预算必须包含普通 Token、NL、INDENT、DEDENT 和 EOF，不得只限制普通词法单元。
- 在普通 Token 恰好填满预算、但仍需追加行尾或 EOF 的输入上，必须返回 HUA-L004，不能让最终 Token 列表超过 200,000。
- 新增一项回归测试：通过 39,999 条五 Token 声明行填充预算，再以含非法字符的末行触发 EOF 边界，断言出现 HUA-L004。
- 当前五个 JUnit 测试文件静态计数为 **73 项**：HuaCompilerTest 37、HuaCompilerCliTest 12、SourceCompilationTest 5、SourceMapTest 9、SourceModelTest 10。测试尚未实际运行。


## 追加：外部 IR 调用目标名称安全性（2027-01-02）

- HuaIrCall.functionName 是外部 IR 可控字符串，后端会将其作为 JavaScript 调用目标直接输出。
- Validator 必须限制调用目标为当前语言支持的安全标识符；拒绝空名称、过长名称、标点/空白/语句分隔符、JavaScript 保留字及宿主运行时保留名称。当前仅内置函数“显示”作为显式特例。
- 新增恶意调用名称回归测试，尝试注入分号和 globalThis 赋值，必须返回 HUA-IR005，且保留调用节点 nodeId。
- 当前五个 JUnit 测试文件静态计数为 **74 项**：HuaCompilerTest 38、HuaCompilerCliTest 12、SourceCompilationTest 5、SourceMapTest 9、SourceModelTest 10。测试尚未实际运行。


## 追加：外部 IR 字面量载荷验证（2027-01-02）

- NUMBER 字面量必须携带有限 Double；拒绝 NaN 和正负 Infinity。
- TEXT 字面量必须携带 String，并拒绝孤立 UTF-16 代理项。
- BOOLEAN 字面量必须携带 Boolean；NULL 字面量必须携带 null。
- ANY/VOID 不允许直接作为字面量输出。
- 不匹配时返回 HUA-IR009，诊断必须保留字面量 nodeId；后端不得对外部值调用任意 toString() 并拼入 JavaScript。
- 回归测试覆盖恶意 Boolean 字符串载荷、NaN 和不支持的 ANY 字面量。
- 当前五个测试文件静态计数为 **78 项**：HuaCompilerTest 42、HuaCompilerCliTest 12、SourceCompilationTest 5、SourceMapTest 9、SourceModelTest 10。测试尚未实际运行。

## 追加：外部 IR 安全验证回归（BUG-24 至 BUG-27）

- 符号名称必须符合 Hua 标识符字符规则、NFC 规范化和长度限制；拒绝可注入 JavaScript 语句片段的符号名称。
- 一元/二元运算符必须属于当前 JS 后端实际实现的白名单；未知运算符不得进入代码生成。
- 字面量 payload 必须与 IR 类型一致：NUMBER 仅接受有限 Double，TEXT 仅接受合法 UTF-16 String，BOOLEAN 仅接受 Boolean，NULL 仅接受 null；ANY/VOID 字面量必须拒绝。
- 调用目标必须属于当前已实现的内置函数白名单；当前只允许“显示”，必须拒绝 Function、eval、fetch、require、setTimeout、globalThis 等任意宿主全局入口。
- 所有拒绝路径必须返回稳定 HUA-IR 诊断代码并保留对应 nodeId；不得让不可信 IR 进入 JS 后端后才抛出类型转换或代码生成异常。
- 当前已添加相应回归测试源码；Gradle/JUnit 与真实 JS runtime 验证尚未执行。



## 追加：外部 IR 表达式结果类型一致性（2027-01-02）

- 标识符节点的 `type` 必须与其引用符号的 `declaredType` 一致。
- 一元表达式结果类型必须符合运算符语义：逻辑非为 BOOLEAN，数值正负为 NUMBER。
- 二元表达式结果类型必须符合当前 IR 语义：逻辑/比较/相等运算为 BOOLEAN；数值运算为 NUMBER；两个 TEXT 相加为 TEXT。
- 当前内置函数 `显示` 的 IR 返回类型必须为 NULL。
- 不一致时返回 `HUA-IR010`，诊断保留对应节点 ID。
- 新增回归测试覆盖错误标识符类型、一元结果类型、二元结果类型和内置函数返回类型。
- 当前五个 JUnit 测试文件静态计数为 **80 项**：HuaCompilerTest 44、HuaCompilerCliTest 12、SourceCompilationTest 5、SourceMapTest 9、SourceModelTest 10。测试尚未实际运行。


## 追加：BUG-29 外部 IR 类型约束回归（2027-01-02）

- 一元运算必须同时验证操作数与结果类型：逻辑非要求 BOOLEAN/ANY，数值正负要求 NUMBER/ANY。
- 数值运算要求两侧 NUMBER/ANY；文本加法只接受 TEXT/TEXT；逻辑运算要求 BOOLEAN/ANY。
- 相等比较只允许相同类型或至少一侧为 ANY；关系比较只允许 NUMBER/TEXT/ANY，且两侧已知类型必须相同。
- if 条件必须为 BOOLEAN/ANY，避免 JavaScript truthy 语义绕过 Hua 条件约束。
- 变量声明检查 initializer.type、symbol.inferredType、symbol.declaredType 的一致性和可赋值性。
- 不兼容类型返回 HUA-IR010，并保留对应 nodeId。
- 新增一项组合回归测试，当前五个测试文件静态计数为 81 项（HuaCompilerTest 45、HuaCompilerCliTest 12、SourceCompilationTest 5、SourceMapTest 9、SourceModelTest 10）。
- 测试源码已提交，尚未实际执行 Gradle/JUnit；Node.js、CI 和真机验证也未执行。
