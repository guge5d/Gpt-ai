# Hua 编译器（实验性 0.3.1）

这是阶段 1 的第一个编译器实现切片，使用 Kotlin/JVM 编写，编译核心不依赖 Android UI。

## 当前实现范围

- UTF-8 文本扫描；标识符按 Unicode 码点扫描，词元保留原始拼写并附带 NFC 规范化值；符号解析按 NFC 比较。
- 四空格缩进、全角/半角冒号、注释和基础词法诊断。
- 变量/常量声明、表达式、函数调用语句、如果/否则。
- 基础静态类型检查、重复声明和未定义名称诊断。
- Typed structured IR（hua-ir-1）模型、AST lowering、符号 ID 绑定和 IR 验证器；JavaScript 后端现消费 IR，不再直接消费 AST。
- JavaScript 代码生成，字符串字面量会转义控制字符及 U+2028/U+2029。
- JavaScript Source Map v3：后端按 IR 节点记录映射片段，使用 Base64 VLQ 编码，保存 `sourcesContent`，JavaScript 源列按 UTF-16 code units 计算。
- CLI 严格按 UTF-8 解码源文件，拒绝非法字节序列；检测 JavaScript/Source Map 输出与源文件的规范化路径冲突，先写临时文件再原子替换。
- Source Map 的 sources 使用相对于 map 文件目录的路径，不再只保留源文件 basename；CLI 生成 JS 与 map 并写入 sourceMappingURL。
- SourceSpan 映射严格检查范围，不再静默 clamp；UTF-8 字节偏移表按码点宽度计算，避免每个码点创建临时字符串和字节数组。
- 数字有限性、除零错误和 Unicode 码点文本比较的运行时辅助函数。
- 命令行输入 .hua 文件并生成 .js 文件。
- Source Manager 基础模型：不可变 SourceSnapshot、文件版本与 SHA-256 内容哈希、UTF-16 到 UTF-8 字节偏移映射、Unicode 码点列号及 CRLF 行定位；快照贯穿 Lexer，Token/Diagnostic/AST/IR 保留文件身份及双单位范围；SourceCompilation 校验 SourceSpan 与快照一致。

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

成功后生成 JavaScript 文件及同目录的 `.js.map` 文件，JavaScript 末尾包含 Source Map URL；源文件必须是合法 UTF-8，且任一输出路径不得指向源文件本身。失败时输出 HUA-* 诊断并以非零状态退出。

## 示例

见 samples/hello.hua。当前阶段以编译器核心和可重复测试为主，不触发云端构建。
