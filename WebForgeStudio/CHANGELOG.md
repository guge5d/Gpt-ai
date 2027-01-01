# Changelog

## 1.6.0
- Add per-Origin site controls for JavaScript, CSS, image loading, third-party resources, popups, DOM Storage, third-party cookies and media autoplay; keep sensitive permissions denied and mixed content blocked.
- Add bounded static page capability assessment for scripts, styles, forms, frames, third-party origins, WebSocket/WebAssembly/Service Worker/Worker, DOM Storage/IndexedDB, WebRTC/WebGL, BroadcastChannel, clipboard, geolocation/media/notification/payment, Bluetooth/USB/NFC and file-picker APIs, download links, eval/Function and sensitive permission/device API indicators.
- Add a shared, redacted page-context JSON schema combining bounded DOM serialization, site policy, capability findings, Network, Console, selected DOM and archive context; serialization is capped at 2 MiB / 100,000 nodes without materializing full `outerHTML` and reports truncation.
- Add AI-generated tool-request input with strict read-only allowlist validation, user-confirmed batch execution, 256 KiB input and 2 MiB output limits.
- Add user-started loopback MCP Streamable HTTP service with authenticated read-only tools, resources and preconfigured review prompts; no LAN/public binding and no arbitrary code execution.
- Bound the combined page-context JSON to 1.8M characters; trim HTML first, cap recent diagnostic/archive entries, and mark context/HTML truncation explicitly.
- Avoid duplicating MCP results larger than 256 KiB into both text and structured content; expire idle MCP sessions after 30 minutes without evicting active sessions.
- Harden MCP HTTP parsing: reject duplicate headers, Transfer-Encoding, malformed media types/content lengths, non-loopback Host/Origin values and mismatched loopback ports; synchronize accept/start/stop lifecycle.
- Fix popup policy inheritance for about:blank/blob documents, restore the effective parent policy after nested popup closure, and ensure permission denials run on the UI thread.
- Preserve inline-style nodes while CSS is disabled so re-enabling CSS can restore their previous styles; track removed inline-style nodes within a bounded set.
- Canonicalize IDN origins, scope native request deduplication to WebView/navigation/page, redact quoted JSON secrets and unquoted form values, and clear stale snapshots on capture failures.
- Remove three accidentally duplicated partial MainActivity source blocks; retain one complete class and one import section.
- Add/extend JVM coverage to 10 test classes / 44 test methods. Tests are added but have not yet been executed.
- Add MCP setup and AI tool request documentation. This branch is source-only and intentionally not compiled or merged.

## 1.5.9
- Add paginated browsing for Console, Sources, Elements, Network and archive/task details so long diagnostic lists remain navigable.
- Add copy-all actions for diagnostic panels and focused copy actions for selected Network requests and DOM elements, allowing complete available context to be shared with external AI tools.
- Attach the originating page URL to runtime Network events so popup and parent-page traffic can be distinguished, searched and copied with its page context.
- Make copy-all export independent of the current page/filter, including all retained Network events, native request lines, archive tasks and archive history.
- Expand the bounded HTML source snapshot from 30 KB / 300 lines to 256 KB / 3,000 lines while keeping the snapshot deferred until requested.
- Reduce large-archive UI churn by throttling progress persistence/refreshes, keep saved counters O(1), and stream stored-file SHA-256 checks instead of loading whole files into memory.

## 1.5.8
- Apply strict-origin-when-cross-origin referrer behavior to archive downloads: same-origin requests retain the page URL, cross-origin requests receive only the origin, and HTTPS-to-HTTP requests omit Referer.
- Add unit tests for same-origin, cross-origin, downgrade and non-default-port referrer handling.

## 1.5.7
- Bind archive progress and completion callbacks to the task ID that started the capture, preventing stale callbacks from updating a later task.
- Mark active archive tasks as interrupted during Activity teardown so they remain explicitly retryable after the app is closed or recreated.
- Ignore progress/completion UI callbacks after the Activity is finishing or destroyed.

## 1.5.6
- Make native request URL deduplication thread-safe across the main WebView and popup WebViews.
- Prevent queued archive tasks from starting against a page reached through an intervening navigation; verify the intended URL again immediately before capture.

## 1.5.5
- Scope diagnostics and inspection actions to the active popup WebView when one is open.
- Capture popup native request observations without collecting Cookie or Authorization values.
- Keep queued and retried archive tasks bound to the intended main-page URL.

## 1.5.4
- Keep `window.open` / `target=_blank` pages in real, attached child WebViews instead of redirecting the first popup URL into the parent tab and destroying the child.
- Preserve parent and nested popup WebViews (up to four levels), support popup close/back navigation, and keep each child page's own navigation history.
- Apply Google OAuth and external-scheme routing in every WebView layer, including pages opened by other pages and nested login popups.
- Restrict Google authorization detection to HTTPS `accounts.google.com` and `consent.google.com` hosts; add URL-policy unit tests for valid and spoofed hosts.
- Keep popup-page diagnostics scoped to the active WebView: runtime instrumentation, element highlighting, page snapshots, archive capture and MHTML export now target the visible popup when applicable.
- Capture native request observations from popup WebViews in the Network panel while continuing to omit Cookie and Authorization values.
- Keep queued/retried archive tasks explicitly bound to the main WebView URL so an open popup cannot silently change the task target.

## 1.5.3
- Route Google OAuth authorization pages to the system browser instead of the embedded WebView, including sign-in popups; ordinary browsing remains in-app.
- Collect native WebView request logs only while the Network panel is active, avoiding per-resource queue churn during normal browsing.
- Bound pending request and page-network event queues to prevent memory growth on high-traffic pages.

## 1.5.2
- Apply Android edge-to-edge system bars with safe-drawing insets so browser controls avoid status/navigation bars and display cutouts.
- Define explicit dark-scheme foreground, container, outline and error colors; improve contrast for the address field, navigation actions and tool tabs.
- Start page instrumentation only when Network or Elements diagnostics are requested instead of instrumenting every ordinary page load.
- Reduce initial resource and mutation scans, and batch native WebView request/resource log updates to avoid per-request UI-thread churn.

## 1.5.1
- Fix address-bar submission from both the Go button and the keyboard Go action; route plain-text queries to Bing search instead of treating them as failed URLs.
- Use a width-adaptive navigation layout: horizontally scrollable tabs on phones and a persistent side rail on wider screens/tablets.
- Preserve the browser activity across orientation and screen-size configuration changes.
- Defer expensive DOM snapshots until Sources or Elements is opened; bound DOM traversal and mutation scanning.
- Batch Network-panel events to reduce main-thread recomposition pressure and deduplicate native resource log entries.

## 1.5.0
- Normalize discovered HTTP(S) resource URLs by stripping fragments before deduplication.
- Keep the bounded 2,500-entry URL queue and its deduplication set synchronized during eviction.
- Observe open Shadow DOM roots and scan their existing and newly inserted resource-bearing nodes and inline CSS.
- Extend the runtime smoke test for open shadow roots, fragment normalization and queue/set eviction.


## 1.4.0
- Added runtime resource URL discovery using `PerformanceObserver` for loaded resources.
- Added `MutationObserver` scanning for dynamically inserted/updated images, scripts, frames, media, link resources, `srcset`, inline styles and CSS `url(...)`.
- Added direct URL discovery for page-side Fetch and XHR calls.
- Runtime discovery events are shown separately in the Network panel and are included in the existing archive collector's `window.__wfRequests` seed.
- Capped the in-page unique HTTP(S) URL queue at 2,500 entries; existing collector-side URL safety and archive-size limits still apply.
- Added a Node.js smoke test for Fetch, XHR, PerformanceObserver and MutationObserver discovery.

## 1.3.0
- Added static reference-integrity diagnostics for archived HTML, CSS and JavaScript.
- Checks HTML resource attributes, srcset candidates, inline styles/scripts, CSS url()/@import and statically written JS import/export-from/require/importScripts/import() references.
- Resolves relative references against the owning document/resource and honors HTML base href, including external base URLs.
- Integrates the new report into offline preview and explicit archive diagnostics.
- Reports dynamic/computed loading as outside the static inspection boundary; no page script is executed and no network request is made.


## 1.2.0
- Added manifest-to-file resource mapping audit, including missing mapped files, unsafe paths, duplicate local paths, unresolved statuses and missing provenance.
- Integrated mapping audit into offline preview and archive diagnostics.

## 1.1.0
- Extend single-file HTML export to local `srcset`, inline styles, `<style>` blocks and quoted CSS `@import`.
- Preserve existing Data-URL `srcset` attributes to avoid corrupting comma-containing URLs.
- Keep rewritten CSS URLs safe inside quoted HTML attributes.

## 0.8.0
- Reworked the Network panel into structured, bounded request entries instead of flattened text lines.
- Added case-insensitive search across request URL, type and status code.
- Added request filters for all, Fetch, XHR and failed requests; newest page-side entries appear first.
- Added selectable request details with status, duration, selected response headers and bounded response preview.
- Kept native WebView resource observations in a separate section and retained the explicit limitation that their completed response status/body are unavailable through the current pass-through callback.
- Kept the diagnostic bridge free of Cookie/Authorization value collection.

## 0.7.0
- Added page-side fetch/XHR telemetry with HTTP status, elapsed time, selected response headers and a bounded XHR text preview.
- Added click-to-inspect Elements workflow with selector and bounded node summary; selected nodes can be highlighted in the page.
- Added case-insensitive search over the current read-only HTML source snapshot.
- Kept native WebView request observation explicitly separate: pass-through `shouldInterceptRequest` does not provide completed response status/body.
- Diagnostic bridge remains limited to logging/inspection data and does not expose filesystem or command operations.

## 0.5.0
- Added an app-private persistent archive task ledger (up to 100 task records).
- Persisted task state and progress: processed/saved/pending counts and bytes.
- Detects RUNNING/PAUSED tasks left by process death and marks them INTERRUPTED on next launch.
- Added explicit retry for FAILED/INTERRUPTED tasks; it reloads the original URL and waits for page-finished before starting a fresh capture.
- Added a persistent FIFO archive queue with sequential execution; queued tasks survive app restarts.
- Task history is shown in the Archives panel.
- Clarified recovery semantics: live DOM capture cannot resume byte-for-byte after process death; retry starts a new capture.

## 0.4.0
- Added cooperative pause/resume/cancel controls for an active capture.
- Added bounded ZIP extraction and network-blocked offline preview.

## 0.3.0
- Added archive integrity checks, archive history, SAF ZIP export, and capture progress display.

## 0.6.0
- 新增离线 HTML/CSS 静态资源引用诊断，识别缺失本地文件、仍指向网络的引用及被忽略的 data/blob/fragment 等引用。
- 离线预览前自动生成 `offline-diagnostics.md`，并在界面显示扫描摘要。
- 新增独立“资源诊断”入口，可对最近归档生成诊断报告。
- 报告明确标注静态扫描边界，不将动态运行时完整性误判为已验证。


## 0.9.0
- Added Storage Access Framework export of the current bounded HTML source snapshot.
- Added best-effort WebView MHTML archive generation and SAF destination selection. Temporary MHTML files are removed after export or cancellation.
- Kept recursive ZIP export as the complete archive workflow; documented that HTML snapshots may retain remote URLs and MHTML cannot guarantee protected/dynamic resources.

## 1.0.0
- Added best-effort single-file HTML export from the latest ZIP archive.
- Embeds local `src` / `href` / `poster` resources as data URIs and recursively inlines CSS `url(...)` references (bounded recursion).
- Enforces a 20 MiB default embedded-payload limit and reports embedded/skipped reference counts before saving.
- Added JVM tests for local asset embedding, nested CSS resources, missing references, and size-limit behavior.
- Explicitly documents limitations for runtime-generated requests, external resources, iframe documents, and JavaScript module-relative imports.

## 1.2.0
- Add manifest-to-file resource mapping audit to offline preview and diagnostics report.
- Detect missing mapped files, unsafe paths, duplicate local paths, unresolved assets and saved assets without `referencedBy` provenance.
- Add unit tests for mapping audit edge cases.
