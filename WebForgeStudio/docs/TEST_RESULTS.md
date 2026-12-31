## 1.5.0
- `node tools/runtime-resource-tracking-smoke.js`: PASS. Covers Fetch, XHR, PerformanceObserver, normal DOM mutations, inline CSS, open Shadow DOM mutation observation, 2,500-entry queue cap, synchronized dedupe-set eviction and fragment stripping.
- `node --check tools/runtime-resource-tracking-smoke.js`: PASS.
- Android Gradle build / APK / device test: NOT RUN (Gradle and Android SDK 35 are unavailable in this environment).
- Kotlin full project compile: NOT RUN (Android/Compose dependencies are unavailable locally).

# Test results

## 1.4.0
- `node tools/runtime-resource-tracking-smoke.js`: PASS. The test extracts the actual JavaScript instrumentation from `MainActivity.kt` and verifies discovery from initial resource timing entries, later PerformanceObserver entries, dynamically inserted image elements, Fetch URLs and XHR URLs.
- The smoke test observed 2,606 discovery events across its fixtures and verified the retained in-page URL queue remains bounded at 2,500 entries.
- Static integration checks: PASS for runtime discovery bridge method, resource queue consumption by `WebArchiveCollector`, discovery filter, bounded history and version metadata.
- Android Gradle build, APK assembly, Android JUnit execution and physical-device verification: NOT RUN (Gradle/Android SDK unavailable in this environment).

## 0.8.0 source checks
- Static integration checks confirm structured NetworkEntry parsing, bounded retention (500 entries), URL/type/status search, All/Fetch/XHR/Failed filters, newest-first display, and selectable request details.
- Static checks confirm native WebView resource request logs remain separate from page-side Fetch/XHR events.
- Confirmed no Cookie or Authorization header values are added to the request detail model; only the pre-existing selected response-header allowlist is displayed.
- Kotlin compiler parser pass is recorded separately from dependency resolution; Android symbols cannot resolve without Android/Compose classpaths.
- Full Android Gradle build, APK assembly, and device runtime tests were not run because Gradle/Android SDK are unavailable in this environment.

## 0.7.0 source checks
- JavaScript instrumentation extracted from the Kotlin raw string and passed `node --check` (syntax validation).
- Static integration checks confirm fetch/XHR telemetry bridge methods, click-to-inspect element reporting, element highlight action, source search control, bounded UI event lists, and no Cookie/Authorization value collection in telemetry.
- The instrumentation reports only selected response headers (`content-type`, `content-length`, `cache-control`, `last-modified`); XHR text preview is capped at 240 characters and UI detail is further bounded.
- Full Android Gradle build and device runtime tests were not run because Gradle/Android SDK are unavailable in this environment.
- Limitations: service-worker-internal traffic, WebSocket frames, native subresource response bodies/status, cross-origin response headers blocked by CORS, and page requests made before instrumentation injection are not comprehensively captured. Fetch response bodies are intentionally not cloned/read to avoid changing page behavior.

## 0.6.0 source checks
- `OfflineResourceDiagnostics.kt` compiled with the installed Kotlin compiler.
- Runtime smoke checks passed for missing HTML/CSS references, external network references, existing local assets, ignored data/fragment URLs, and parent-directory traversal references.
- Added three JUnit tests for those diagnostic cases; the Android/JUnit test task itself was not run because Gradle/Android SDK are unavailable.
- Static integration checks confirm the diagnostics action is wired into the archive panel and offline-preview flow, and writes `offline-diagnostics.md`.
- Android Gradle build and device test were not run.

## 0.5.0 source checks
- `ArchiveTaskStore.kt` compiled with the installed Kotlin compiler against minimal Android API stubs.
- Runtime smoke test passed: task creation, persisted Unicode URL, progress fields, re-instantiation of the store, RUNNING/PAUSED -> INTERRUPTED recovery, FIFO queue ordering, completed state, and 100-record retention cap.
- Static integration checks passed: startup recovery, progress persistence, terminal-state persistence, queue controls, and retry wiring are present in `MainActivity`.
- ZIP package structure and CRC/decompression check passed.
- Android Gradle build: not run; Gradle and Android SDK are unavailable in the current environment.
- Device test and actual Android process-kill/relaunch test: not run.

## Recovery semantics
Task persistence is not resumable network transfer. If Android kills the process during capture, the task is marked `INTERRUPTED` on next launch. A retry starts a new capture from the original URL because the original live DOM, JavaScript state, cookies/session mutations, and in-flight responses cannot be reconstructed from task metadata. Queued tasks remain queued and can be run after restart.

## Earlier checks retained
- 0.4.0: task-control and offline-extraction Kotlin smoke checks passed; full Android build/device preview was not run.
- 0.3.0: URL utility smoke checks passed; full Android build/device validation was not run.


## 0.9.0 source-level checks
- Added HTML snapshot export through the Storage Access Framework (`text/html`).
- Added WebView `saveWebArchive` MHTML export through the Storage Access Framework (`application/x-mimearchive`).
- Added cleanup of the temporary MHTML file after export or destination-picker cancellation.
- Static checks should confirm both launchers are registered before `setContent`, both export actions are reachable from Archives, and the version metadata is 0.9.0.
- Not verified in this environment: Android Gradle compilation, actual WebView MHTML output on-device, cross-origin resource completeness, and SAF behavior on device.

## 1.0.0 单文件 HTML 导出增量验证
- `SingleFileHtmlExporter.kt` 使用本机 `kotlinc` 独立编译通过。
- JVM fixture 验证通过：HTML 本地图片、脚本、样式表及 CSS 嵌套 SVG 资源内嵌；缺失资源被跳过；4 字节上限会阻止资源内嵌。
- 新增 `SingleFileHtmlExporterTest.kt` 两项 JUnit 测试；由于当前环境没有 Android/Gradle 构建环境，未运行 Gradle JUnit 任务。
- 未执行 Android 完整编译、APK assemble 或真机测试。


## 1.1.0 单文件 HTML 导出增强验证
- `SingleFileHtmlExporter.kt` 使用本机 `kotlinc` 独立编译通过。
- JVM smoke test 验证本地 `srcset` 两个候选项、HTML 内联 style、`<style>` 块、CSS `@import` 递归样式表、CSS `url()` SVG、脚本和图片内嵌；同时验证原有 Data URL / 外部缺失链接不被错误改写。
- 4 字节上限测试通过：fixture 中所有候选资源均超过上限，嵌入数量为 0。
- 新增 JUnit 回归测试：原有 Data URL `srcset` 保持原样；本环境未运行 Gradle/JUnit 任务。
- 未执行 Android 完整构建、APK assemble 或真机测试。


## 1.2.0 source-level checks
- Added `ArchiveResourceMapDiagnostics` to audit manifest asset records against extracted files without executing page scripts or making network requests.
- Added JUnit coverage for missing manifest, malformed manifest JSON, missing mapped file, duplicate local path, path traversal, unresolved asset status and missing provenance.
- The new diagnostics source passed Kotlin compilation against API-shape stubs for the existing Gson dependency; this verifies Kotlin syntax/API usage shape only, not a real Gson runtime test.
- Static integration check confirms both offline preview and the explicit diagnostics action append the mapping audit to `offline-diagnostics.md` and surface mapping failures in status text.
- Full Gradle/JUnit execution, Android build, APK assembly and device tests remain unavailable in this environment.


## 1.3.0 source-level checks
- Added `ArchiveReferenceIntegrityDiagnostics` for static HTML, CSS and JavaScript reference checks, including HTML `base href`, `srcset`, inline style/script blocks, CSS `url()` / `@import`, and static JavaScript module/loader references.
- New diagnostics source compiled with the installed Kotlin compiler.
- JVM smoke fixtures passed for nested relative HTML/CSS/JS references, static module imports, computed fetch URL warning detection, missing local references, external URLs, and HTML base URL resolution.
- Wired the report into both offline preview and explicit archive diagnostics; status text now includes the reference-integrity missing count.
- Added three JUnit regression tests; Gradle/JUnit execution was not possible in this environment.
- Full Android Gradle build, APK assembly and device tests remain unperformed.
