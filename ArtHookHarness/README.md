# ART Hook 独立验证工程（Stage 4）

目的：回答一个问题——LSPlant + Dobby + xDL 能否真实编译，并在 Android 上完成进程内 Java 方法 Hook。
这不是 Guest 沙箱，也不是 APK-Workbench 全仓库。

## 运行

1. 把本目录内容放到一个 GitHub 仓库根目录（必须包含隐藏目录 `.github`）。
2. Actions 页面运行 `ART Hook build and device test`（push 时也会自动运行）。
3. `build` 任务产出 arm64-v8a / x86_64 的 APK（artifact: arthook-apks）。
4. `emulator` 任务在 API 30 / 34 / 36 的 x86_64 模拟器上跑设备测试。
5. 真机：安装 app-debug.apk，点“运行 ART Hook 自检”，再点“复制结果”。
   若应用闪退，重新打开，末行 STEP 即崩溃位置。

本地构建：`bash scripts/fetch-deps.sh && gradle :app:assembleDebug`（Gradle 8.11.1、JDK 17、NDK 30.0.16248370、CMake 3.31.6）。

## 相对 Stage 3 的改动

| 改动 | 原因 |
|---|---|
| 增加线程级递归防护 | Hook 到记录器自身使用的方法时会无限递归直至栈溢出 |
| 拒绝 Hook ThreadLocal / Method / CountDownLatch | 分发器自身依赖它们 |
| `import lsplant;` 改为 `#include <lsplant.hpp>` | 该模块只是转导出此头文件；避开跨目标模块编译的不确定性 |
| 显式设置 `ANDROID_STL=c++_shared` | 与 LSPlant 上游配置一致；原配置未设置 |
| Dobby 加 `EXCLUDE_FROM_ALL` | 不构建用不到的动态库 |
| Dobby 换为 `c82d31d` | 原提交 `5dfc854` 的 `ProcessRuntime.cc` 引用不存在的字段,无法编译 |
| `scripts/dobby-android.patch` | Dobby 在 Android 下头文件循环包含，`OSMemory` 未声明（首次 CI 发现） |
| 链接加 `-Wl,-Bsymbolic`，Gradle 只构建 `arttrace` | Dobby arm64 汇编的重定位否则链接失败 |
| x86_64 增加汇编预处理参数 | 否则 arm64 汇编文件被原样汇编而失败 |
| 移除 armeabi-v7a | 新旧两个 Dobby 提交的 32 位 ARM 均不能编译 |
| 依赖改为脚本按固定 commit 拉取 | 原 `.gitmodules` 路径绑定完整仓库 |
| 宿主类型用占位实现（`*Stubs.kt`） | 源码包未包含它们，无法独立编译 |

`*Stubs.kt` / `*Stub.kt` 不要合并回正式项目。`SystemApiTracingCollector` 及其单测已纳入（代码同 Stage 3）。

## 行为追踪（实验性）

`BehaviorCatalog.kt` 列出少量 Java 入口：文件打开/删除/改名/建目录、Socket 连接、URL.openConnection、DNS 解析、进程启动、三种 DexClassLoader。
后端为此支持构造函数 Hook，以及 `bestEffort` 安装（装不上的列在 `skipped`）。记录时 URL 去掉查询串和账号信息。
界面上单独一个按钮，设备测试单独一个用例。

看不到的：native 调用、SO 加载、NIO/`android.system.Os` 直接调用、被 AOT 内联的调用点、其他进程。没有记录不代表没有发生。

## 验证状态

已做：
- 五个依赖按锁定 commit 拉取成功
- `native-lib.cpp` 对照上游真实头文件通过语法检查（宿主 clang + JDK jni.h）
- `xdl.c` 包装层通过语法检查（使用占位 Android 头）
- 记录器、后端、SelfTest 用 Kotlin JVM 编译；递归防护和异常透传冒烟测试通过
- workflow YAML 可解析
- JVM：清单解析、构造函数记录、URL 脱敏、不触发 DNS、不执行子类代码；采集器 2 个单测通过
- `MainActivity` 和设备测试代码对 android.jar (API 23) 加 AndroidX 占位通过编译
- Dobby `c82d31d` 在 Linux x86_64 与 arm64(qemu,4KB/16KB 页)实际执行 200 次 Hook/还原,结果全部正确。这是 glibc 环境,不等于 Android

未做：
- NDK 编译与链接、Gradle 构建
- 任何模拟器或真机运行

首次 CI 很可能暴露构建错误，属预期，把失败日志发回即可。风险最高处：NDK 30 能否经 sdkmanager 安装、libcxx Prefab 与 LSPlant 源码构建的配合、Dobby 在 Android NDK 下的编译。
API 37（Android 17）未放入模拟器矩阵，只能靠真机自检。
