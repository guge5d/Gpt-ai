# WebForge Studio 1.6.0

WebForge Studio is a native Android Kotlin + Jetpack Compose browser and best-effort website archiver. Minimum Android version: 9 (API 28). Project namespace: `dev.webforge.studio`.

## Included in this source snapshot

### Browser and inspection
- Android WebView browser shell with URL navigation, back/forward/reload.
- WebView console capture and a bounded request-observation panel (method, URL, main-frame/resource classification and header names; sensitive cookie/authorization header values are not shown).
- Page-side `fetch()` / `XMLHttpRequest` telemetry: status, elapsed time, selected response headers and a short XHR text preview; bounded event history. Runtime resource discovery also observes PerformanceResourceTiming entries and DOM mutations for dynamically inserted/updated resource elements and CSS URLs. The Network panel supports URL/type/status search, All/Fetch/XHR/Discovered/Failed filters, newest-first ordering and selectable request details. Native WebView resource requests remain URL/method observations because `shouldInterceptRequest` does not expose completed response bodies/status for normal pass-through requests.
- Elements inspection: tap an element in the page to inspect a generated CSS selector, bounded outerHTML/text summary, and jump back to the page with the selected element highlighted.
- Sources: read-only HTML snapshot with case-insensitive line search, limited to 256 KB / 3,000 rendered lines.
- Export: save the current bounded HTML snapshot as `.html`, save the current WebView page using Android WebView's MHTML archive facility, export a completed recursive ZIP archive, or generate a best-effort single-file HTML from the latest ZIP (local HTML attributes and nested CSS URLs are embedded as data URIs, with a 20 MiB default limit). HTML snapshot export may retain remote resource URLs; MHTML is best-effort WebView capture and cannot guarantee every cross-origin, protected, streaming or dynamically generated resource is embedded.

### Site security and capability assessment
- Per-Origin policy controls for JavaScript, CSS, images, third-party HTTP(S) resources, popups, DOM Storage, third-party cookies and media autoplay gesture requirements.
- Compatibility defaults retain JavaScript, CSS, images, third-party resources and DOM Storage; popup creation and third-party cookies default to denied, media requires a user gesture, and camera/microphone/geolocation permission requests are explicitly denied. File/content access stays disabled and mixed content remains blocked.
- Static bounded HTML capability scan reports inline/external scripts, style blocks, stylesheets, inline event handlers, forms, frames, third-party origins, WebSocket, WebAssembly, Service Worker, Worker APIs, DOM Storage, IndexedDB, WebRTC, WebGL, BroadcastChannel, clipboard, geolocation, media, notifications, payment, Bluetooth/USB/NFC and file-picker APIs, download links, eval/Function and sensitive permission/device API references.
- Capability findings are heuristic indicators only; they are not malware detection and cannot prove a site safe. JavaScript is configured per WebView, so it affects all frames in that WebView; CSS injection targets the inspected document, not every cross-origin frame. If JavaScript is disabled at the same time, external stylesheets are still blocked but some inline styles may remain.

### AI context and MCP
- Shared versioned page context JSON combines a bounded DOM serialization, per-site policy, capability report, Network metadata, Console messages, selected DOM node and archive history. Serialization stops at 2 MiB / 100,000 nodes without materializing a huge full `outerHTML`; JSON reports captured character count and truncation state.
- Common credential-bearing and personal-data URL parameters, URL userinfo, Cookie/Set-Cookie, Authorization values, sensitive meta tags, password input values and textarea contents are redacted on a best-effort basis. Visible page text may still contain personal data; users should review it before sharing. Network response previews are excluded by default and require explicit opt-in.
- The AI Tools panel accepts a batch of model-generated JSON tool requests, validates them against a strict read-only allowlist, requires a user click before execution, and caps input/output size.
- A user-started local MCP Streamable HTTP endpoint exposes read-only tools, resources and page/security review prompts. It binds only to 127.0.0.1, uses a fresh Bearer token, validates Origin, and limits request size/concurrency. See [MCP setup](docs/MCP_SETUP.md) and [AI tool requests](docs/AI_TOOL_REQUESTS.md).
- For desktop access over USB, use `adb forward tcp:8765 tcp:8765`; the app must remain running. The current MCP endpoint responds with JSON and does not implement a GET SSE subscription stream.

### Recursive archive engine
- Uses the live DOM plus WebView-observed URLs as the discovery seed.
- Follows HTML dependencies such as scripts, stylesheets, images, media sources, iframe/frame URLs, object data, poster, `srcset`, inline styles and same-origin anchor links.
- Recursively follows CSS `url()` / `@import`, JavaScript static imports / `require()` / `importScripts()` / source maps and best-effort JSON web-manifest references.
- Uses the correct document base URL, including the page's `<base href>` when discovering and rewriting dependencies.
- Rewrites saved references in the entry document, nested HTML documents, CSS and common JavaScript module references. `srcset` density/width descriptors are retained.
- Deduplicates files by SHA-256 content hash; maintains source URL, final redirected URL, local path, MIME type, original byte count/hash, post-rewrite byte count/hash, status and `referencedBy` provenance in `manifest.json`.
- Streams response bodies with per-resource and total archive limits rather than blindly reading an unlimited response into memory.
- Writes `index.html`, assets, `manifest.json` and a Chinese `README.md` into a ZIP archive under app-scoped Documents/WebForge/archives (falls back to app internal files storage if needed).

### Security safeguards
- Only HTTP(S) resources are accepted by the archive collector.
- Localhost, private, loopback, link-local, multicast, reserved and non-public DNS targets are rejected. OkHttp uses a validating DNS resolver so the addresses used for the connection are checked as well.
- Redirect count is bounded and HTTPS-to-HTTP downgrade redirects are rejected.
- Cookies are read from Android WebView's CookieManager for each target URL; cookie and authorization header values are not put in the archive manifest or developer request panel.
- The WebView JavaScript bridge is limited to diagnostic strings and element summaries; it does not expose file or command execution. Do not load untrusted pages if you do not want page frames to invoke these diagnostic-only methods.

## Added in 1.5.0
- Runtime discovery now normalizes resource URLs by removing fragments before deduplication, matching how HTTP resource retrieval treats fragment identifiers.
- The 2,500-entry queue and deduplication set now evict together, so URLs removed from the queue can be rediscovered later without an ever-growing stale set.
- Open Shadow DOM roots are scanned and receive their own mutation observers; dynamically inserted resource nodes and inline CSS inside open roots are discovered. Closed shadow roots remain inaccessible by design.
- Added regression coverage for open Shadow DOM observation, fragment normalization and synchronized queue/set eviction.

## Added in 1.4.0
- Added runtime URL discovery through `PerformanceObserver` resource entries, `MutationObserver` changes to resource-bearing DOM elements, inline style changes and CSS `url(...)` references.
- Fetch and XHR URL targets are added to the runtime discovery queue as soon as their URL is resolved.
- Exposes discovered URL events in the Network panel and feeds the bounded URL queue into the existing archive collector.
- The in-page discovery queue is capped at 2,500 unique HTTP(S) URLs; collector-side public-network validation, per-resource limits and archive limits remain in force. Discovery means a URL was observed, not that it was fetched successfully or can be archived.

## Added in 1.3.0
- Static reference-integrity report for HTML, CSS and JavaScript resources. It checks HTML resource attributes and `srcset`, inline styles/scripts, CSS `url()` / `@import`, and statically written JavaScript module/loader references.
- Resolves relative paths from the owning document/resource and honors HTML `<base href>`, including external base URLs.
- Offline preview and the explicit diagnostics action append this report alongside the existing HTML/CSS scan and manifest mapping audit.
- The scanner does not execute page code or make network requests. Computed/dynamic references remain outside its coverage.

## Added in 1.2.0
- Manifest-to-file resource mapping audit detects missing files, unsafe paths, duplicate local paths, unresolved resources and missing provenance.

## Added in 0.3.0
- Persistent app-private archive history (last 100 archives; stale file entries are filtered).
- Archive integrity checker: validates ZIP members/CRC by draining entries, verifies `index.html` and `manifest.json`, checks every saved asset's post-rewrite SHA-256, and reports missing files and unresolved resources.
- Android Storage Access Framework export via the system Create Document picker; exports the selected latest ZIP without broad storage permissions.
- Archive history panel with latest archive details plus Verify and Export actions.
- Unit tests for valid archives, missing saved files, and post-rewrite hash mismatches.
- Live archive progress callback (processed/saved/pending counts, bytes, current URL).

## Added in 0.4.0
- Cooperative archive task controls: pause, resume and cancel. Controls take effect at safe checkpoints between resource requests and archive-writing entries; cancellation also calls OkHttp's active-call cancel hook so an in-flight HTTP request can be interrupted.
- Cancelled/failed archive work directories are cleaned up; incomplete ZIP output is deleted rather than added to history.
- Offline preview for the latest archive: extracts into an app-cache directory and opens `index.html` in a separate WebView.
- ZIP extraction guards against path traversal, excessive entry counts and oversized expanded content. The preview WebView has no JavaScript bridge, disables content access, blocks file-URL cross-origin access and disables network loads so missing remote dependencies remain visible instead of silently loading from the internet.
- Unit tests added for pause/resume/cancel control and safe offline extraction, including ZIP-slip rejection.

## Not implemented / not verified

- The 1.6.0 feature branch is source-only at this stage: it has intentionally **not been submitted to Android Gradle compilation or installed on a device**. No 1.6.0 APK is included. Build and device verification are pending explicit approval.
- Page-side Fetch/XHR telemetry captures status and elapsed time, but does not capture complete response bodies, full timing breakdowns, initiator stacks or arbitrary request/response headers. Native WebView subresource response status/body are not available through the current pass-through observer. Runtime discovery is best-effort: closed shadow roots, service-worker internals, CSSOM-only changes, worker contexts and browser-internal requests may be missed; discovered URLs are not proof of successful transfer.
- Elements is a summary, not an interactive inspector; Sources is read-only, not an editor. CDP breakpoints, live editing, device emulation and full DevTools are not implemented.
- Service-worker cache capture and background scheduling are not implemented. Task controls are in-memory and do not survive process death. The HTML export is a bounded source snapshot, not a self-contained offline package; use recursive ZIP or best-effort MHTML when local resource capture is needed.
- JavaScript parsing is best-effort regex-based, not AST/module-bundler analysis. Runtime-created URLs, complex `srcset` syntax, signed URLs, POST-created data, service-worker state, DRM/encrypted media, Blob/Data URLs, protected cross-origin resources and authentication flows that do not use CookieManager may remain incomplete.
- A successful ZIP creation means the collected files were packaged, not that the original website is guaranteed to behave identically offline. Check `manifest.json` for blocked, failed, skipped and unattempted resources.

## Runtime resource tracking smoke test

With Node.js 18+ installed, run `node tools/runtime-resource-tracking-smoke.js` from the project root. The script extracts the actual WebView instrumentation and exercises PerformanceObserver, MutationObserver, Fetch and XHR discovery with a lightweight browser mock. This does not replace Android WebView/device testing.

## Build

Open the `WebForgeStudio` folder in Android Studio with JDK 17 and Android SDK 35 installed, then run `:app:assembleDebug`. This snapshot does not include a Gradle wrapper; use Android Studio's configured Gradle installation. Unit tests are under `app/src/test`.

## Current milestone

1.5.0 strengthens runtime resource discovery with open Shadow DOM observation and synchronized bounded deduplication. 1.4.0 introduced best-effort runtime URL discovery as an additional recursive archive seed.

0.9.0 adds current-page HTML snapshot and WebView MHTML export alongside recursive ZIP export. MHTML uses Android WebView's saveWebArchive API and is best-effort. This is a source-level milestone only; full Android build and device verification remain outstanding.

## 0.5.0 task persistence

Archive task metadata is stored privately in app SharedPreferences (maximum 100 records). Progress and terminal states survive app restarts. Pages can be added to a persistent FIFO queue and processed sequentially. If Android kills the process during capture, the next launch marks the task `INTERRUPTED`; queued tasks remain queued. The original live WebView DOM and in-flight HTTP responses cannot be reconstructed, so retry performs a new capture from the original page URL after the page finishes loading. This is task recovery, not byte-level download resumption.

## 0.6.0 离线资源诊断

在归档管理区域点击“资源诊断”，应用会安全解压最近归档并扫描 HTML/CSS 中可静态识别的本地引用。诊断结果写入预览缓存目录的 `offline-diagnostics.md`，包含缺失本地资源和仍指向网络的引用。打开离线预览时也会自动生成该报告。

该扫描不执行网页脚本，不联网补资源；无法证明运行时动态加载、Service Worker、媒体流或需认证资源完整。

### 1.0.0 单文件 HTML 导出
在归档页可将最近一次 ZIP 归档转换为单文件 HTML：常见本地 `src`、`href`、`poster` 资源转为 data URI，CSS `url(...)` 引用会递归内嵌（有限递归深度）。默认限制嵌入负载为 20 MiB。该模式是尽力而为的便携快照，不等同于完整浏览器运行环境：运行时请求、外部资源、iframe 文档、JavaScript 模块相对导入及超出大小限制的资源可能无法工作。完整离线保存仍优先使用 ZIP 归档。

## Added in 1.0.0
- Best-effort single-file HTML conversion from the latest recursive ZIP archive.
- Embeds local `src` / `href` / `poster` resources and nested CSS `url(...)` references as data URIs, with a 20 MiB default payload limit.
- This is not a full runtime snapshot: dynamic requests, remote assets, iframe documents, JavaScript module-relative imports and resources over the limit may remain unavailable.


### 1.1.0 单文件 HTML 资源覆盖增强
- 单文件 HTML 导出现在也会处理 `srcset` 中的本地资源候选项，并保留宽度/密度描述符。若属性中已有 Data URL，则保持整个属性不变，避免逗号分隔误伤 Data URL。
- 处理 HTML 内联 `style` 属性与 `<style>` 块中的 CSS `url(...)` / `@import`，并按 CSS 文件所在目录解析相对路径。
- CSS `@import` 的本地样式表会递归内嵌，递归深度受限；外部/缺失资源仍保留原引用。
- 内嵌 CSS URL 使用单引号，避免破坏双引号包裹的 HTML `style` 属性。
- 仍属于静态尽力处理；复杂 `srcset`、CSS 转义、运行时动态引用和 JS 模块相对导入不保证完整。

## Added in 1.1.0
- Expanded single-file export to local `srcset` candidates, inline `style` attributes, `<style>` blocks and quoted CSS `@import` dependencies.
- Preserved existing Data-URL `srcset` attributes intact to avoid splitting their embedded commas.
- CSS embedded references use single-quoted URLs so HTML double-quoted style attributes remain valid.
- Added regression tests for these cases; see `docs/TEST_RESULTS.md`.


### 1.2.0 归档资源映射审计
- 离线预览和“资源诊断”现在除扫描 HTML/CSS 引用外，还会读取 `manifest.json`，核对已保存资源的来源 URL、本地路径和文件是否对应。
- 新报告统计已保存/未成功资源，识别本地映射文件缺失、路径穿越/绝对路径、多个来源映射到同一路径，以及缺少 `referencedBy` 来源关系的记录。
- 报告仍是静态清单审计，不执行网页脚本、不联网，也不证明动态运行时功能完整。

## Added in 1.2.0
- Added manifest-to-file resource mapping audit to offline preview and archive diagnostics.
- Detects missing mapped files, unsafe local paths, duplicate local paths, unresolved assets and saved assets without provenance.
- Added regression tests for healthy/missing/duplicate/traversal mappings and absent manifests.
