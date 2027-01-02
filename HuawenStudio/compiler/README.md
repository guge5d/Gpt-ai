# Hua 编译器（实验性 0.2.0）

这是阶段 1 的第一个编译器实现切片，使用 Kotlin/JVM 编写，编译核心不依赖 Android UI。

## 当前实现范围

- UTF-8 文本扫描；标识符按 Unicode 码点扫描，词元保留原始拼写并附带 NFC 规范化值；符号解析按 NFC 比较。
- 四空格缩进、全角/半角冒号、注释和基础词法诊断。
- 变量/常量声明、表达式、函数调用语句、如果/否则。
- 基础静态类型检查、重复声明和未定义名称诊断。
- Typed structured IR（hua-ir-1）模型、AST lowering、符号 ID 绑定和 IR 验证器；JavaScript 后端现消费 IR，不再直接消费 AST。
- JavaScript 代码生成，字符串字面量会转义控制字符及 U+2028/U+2029。
- 数字有限性、除零错误和 Unicode 码点文本比较的运行时辅助函数。
- 命令行输入 .hua 文件并生成 .js 文件。
- Source Manager 基础模型：不可变 SourceSnapshot、文件版本与 SHA-256 内容哈希、UTF-16 到 UTF-8 字节偏移映射、Unicode 码点列号及 CRLF 行定位；HuaSourceCompiler 适配入口可为现有诊断、IR 节点和符号声明附加源文件身份与双单位范围。

## 暂未实现

循环、函数声明、模块、异常、字符串插值、数组/对象、完整 Source Map、HTML/CSS/PHP 后端、IDE、真实运行器和 APK 打包都尚未实现。当前 IR 只覆盖现有编译器子集；AST 节点现通过节点类型与源范围生成快照内 nodeId，Lowering 会把对应 AST nodeId 写入 IR originNodeIds；SourceManager 与 HuaSourceCompiler 已形成源感知编译入口，但 Lexer/Parser 内部仍使用原有 UTF-16 SourceSpan；源范围是在编译结果边界映射，尚未由 SourceSnapshot 贯穿每个 Token/AST 节点。标识符的现有 start/end 偏移仍使用 JVM UTF-16 索引，column 使用 Unicode 码点计数；新 SourceSnapshot 可提供 UTF-8 byte offset，但尚未贯穿所有诊断和 IR 节点。NFC 等价标识符会统一解析，并在同一作用域重复定义时给出诊断。当前不应将 0.2.0 称为 Hua 1.0 完整编译器。

## 构建与使用

需要 JDK 21 和 Gradle。编译器使用 JDK 21 工具链，但生成 JVM 17 字节码，便于后续接入 Android 宿主。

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

成功后生成 JavaScript 文件；失败时输出 HUA-* 诊断并以非零状态退出。

## 示例

见 samples/hello.hua。当前阶段以编译器核心和可重复测试为主，不触发云端构建。
