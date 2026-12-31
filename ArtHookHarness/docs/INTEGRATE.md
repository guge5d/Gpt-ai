# 合并回 APK-Workbench

本工程验证通过的是进程内 Java Hook。合并时按下表处理。

| 内容 | 处理 |
|---|---|
| `runtime/systemapi/ArtMethodInvocationRecorder.kt`、`LsPlantArtHookBackend.kt`、`BehaviorCatalog.kt` | 覆盖或新增 |
| `runtime/systemapi/SystemApiTracingCollector.kt` 及单测 | 与 Stage 3 相同 |
| `src/main/cpp/`、`scripts/`（拉取依赖和 Dobby 补丁） | 复制 |
| `app/build.gradle.kts` 中的 `ndk`、`externalNativeBuild`、`prefab`、libcxx 依赖 | 合并到宿主模块 |
| `*Stubs.kt`、`*Stub.kt`、`runtime/probe/` | 不要复制 |

接口变化（相对 Stage 3）：
- `ArtMethodMetadata.method` 与 `methodPlan` 返回类型由 `Method` 放宽为 `Executable`，支持构造函数。
- 后端新增 `bestEffort` 参数和 `skipped` 列表。
- 新增 `ArtTrace.untraced { }`：宿主写事件库、导出报告时要包在里面，否则会被记成目标行为。它只对当前线程有效。

注意：
- 宿主若开启 R8，需保留 `LsPlantArtHookBackend$RecordingHooker.dispatch`，该类不能是 private。
- 只构建 arm64-v8a 和 x86_64。
- LSPlant 为 LGPL-3.0，分发前核对各依赖许可。
