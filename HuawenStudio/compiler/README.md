# Hua 编译器（实验性 0.1.0）

这是阶段 1 的第一个编译器实现切片，使用 Kotlin/JVM 编写，编译核心不依赖 Android UI。

## 当前实现范围

- UTF-8 文本扫描、Unicode 标识符、数字/字符串/布尔/空值词元。
- 四空格缩进、全角/半角冒号、注释和基础词法诊断。
- 变量/常量声明、表达式、函数调用语句、如果/否则。
- 基础静态类型检查、重复声明和未定义名称诊断。
- JavaScript 代码生成。
- 数字有限性、除零错误和 Unicode 码点文本比较的运行时辅助函数。
- 命令行输入 .hua 文件并生成 .js 文件。

## 暂未实现

循环、函数声明、模块、异常、字符串插值、数组/对象、统一 IR lowering、HTML/CSS/PHP 后端、Source Map、IDE、真实运行器和 APK 打包都尚未实现。Unicode NFC 标识符规范化与规范化冲突检测也尚未实现；当前仅完成 Unicode 标识符字符扫描。当前不应将 0.1.0 称为 Hua 1.0 完整编译器。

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
