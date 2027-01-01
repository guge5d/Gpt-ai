# WebForge Studio architecture (1.6.0)

## Runtime layers

- **Browser shell:** Android WebView hosted by a Jetpack Compose Activity.
- **Observation:** WebView console callbacks, `shouldInterceptRequest` metadata (observation only), page-side Fetch/XHR telemetry, PerformanceObserver resource entries, MutationObserver resource-bearing DOM changes and DOM snapshots.
- **Discovery:** DOM parsing with Jsoup; CSS, JavaScript and web-manifest reference scanning; canonical HTTP(S) URL identity.
- **Transport:** OkHttp with bounded timeouts, manual redirect handling, CookieManager lookup and validating DNS resolution.
- **Archive:** SHA-256 duplicate detection for binary assets; text resources use URL-salted paths when relative references are base-sensitive, URL/final-URL mapping, parent-reference provenance, local reference rewriting and ZIP packaging.

## Shared page context and site policy

- `SitePolicyStore` persists a separate policy for each HTTP(S) Origin. The policy covers JavaScript, CSS, image loading, third-party resources, popups, DOM Storage, third-party cookies and media autoplay gesture requirements.
- Compatibility defaults keep JavaScript/CSS/images/third-party resources/DOM Storage enabled; popups and third-party cookies default off, and media playback requires a user gesture. Users can override each control per Origin.
- Static capability scans report scripts, frames, third-party hosts, forms, inline styles/events, password fields, download links, DOM Storage/IndexedDB, workers, WebRTC/WebGL, WebSocket/WebAssembly, BroadcastChannel, clipboard, geolocation, media, notification and payment APIs. Findings are heuristic, not a malware verdict.
- Navigation callbacks apply the destination Origin policy before page load where possible; redirects are re-evaluated on page start. CSS is applied after the document commits.
- JavaScript is a WebView-level setting and therefore applies to all frames in that WebView. CSS toggling targets the inspected document; cross-origin frame styles are not individually controlled. If JavaScript is also disabled, request interception still blocks external stylesheets, but inline style post-processing may be unavailable.
- Third-party resource blocking compares the request Origin to the top-level WebView Origin. It does not constitute a complete network firewall; redirects, browser-internal traffic and some worker/service-worker behavior are outside the current observer.
- WebView file/content access remains disabled, mixed content is blocked, Safe Browsing is enabled, and camera/microphone/geolocation permission prompts are explicitly denied.
- `PageContextBuilder` is the shared serialization path for JSON export, the AI request processor and MCP reads. It labels the schema version and capture time, includes bounded HTML and diagnostics, tracks truncation, and applies common redaction.
- Page JSON includes a DOM serialization capped at 2 MiB / 100,000 nodes (without materializing full `outerHTML`), 500 recent Network events, 500 Console messages and 500 native request records. Sensitive URL query keys/userinfo, common credential headers, sensitive meta tags, password input values and textarea contents are redacted on a best-effort basis. Visible page text may still contain personal data; response previews are opt-in.

## AI request processing and MCP

- `AiToolRequestProcessor` accepts a single JSON object, JSON arrays, `requests`, OpenAI-style `tool_calls`, MCP `tools/call` envelopes and fenced JSON. It accepts only five read-only tool names, at most 50 requests and 256 KiB input.
- Batch results share the same `readMcpTool` path as MCP, have a 2 MiB output budget and do not execute arbitrary code or mutate browser state.
- `LocalMcpServer` implements a loopback-only JSON-RPC Streamable HTTP endpoint at `127.0.0.1:8765/mcp`, with random Bearer authentication, Origin validation, MCP session IDs, a 1 MiB request cap, four concurrent clients and a bounded session set.
- Registered primitives: five read-only tools, three resources and two review prompts. Responses use JSON; GET SSE subscription is not implemented. The endpoint is user-started and runs only while the application process remains alive.
- Desktop access over USB uses `adb forward tcp:8765 tcp:8765`. The app UI provides the endpoint and a generated client configuration fragment.

## Archive flow

1. Snapshot the visible DOM and the page's effective `document.baseURI`.
2. Seed a queue from DOM attributes, `srcset`, inline CSS, linked assets and observed runtime requests.
3. Canonicalize HTTP(S) URLs, remove fragments for identity, reject local/private targets and deduplicate queued requests.
4. Download with redirect, per-file and total-size limits. Store the final URL and each referring URL.
5. Parse downloaded HTML, CSS, JS and JSON manifests for additional dependencies. Same-origin anchor destinations are followed as pages; external hosts are treated as dependencies, not arbitrary crawl targets.
6. Build the complete URL-to-local-path map, then rewrite the entry HTML, recursively downloaded HTML, CSS and supported JavaScript module references.
7. Write a manifest that distinguishes saved, blocked, skipped, failed and not-attempted resources, then package the archive.

## Important boundaries

- Runtime resource discovery is best-effort and only adds observed HTTP(S) URLs to the archive seed; it does not capture response bodies or prove that a resource can be fetched by the collector. The in-page discovery queue is bounded to 2,500 unique URLs.
- This is an offline snapshot, not a browser-runtime emulator. Network calls, server state, POST responses, DRM, signed expiring links, service workers and runtime-generated content can prevent equivalence.
- A request observed by WebView does not imply that its response body is available to the application. The current Network panel is metadata-only.
- CookieManager cookies are looked up per URL. Authorization implemented through custom headers, client certificates, local storage tokens or application-level signatures may not be reproduced.
- The archive collector rejects non-public network addresses and uses a validating OkHttp DNS resolver to reduce SSRF and DNS-rebinding risk.
- No downloaded HTML is opened with privileged JavaScript bridges. Local offline preview is not yet implemented.

## Verification state

Pure URL utilities have executable Kotlin checks for normalization, relative resolution, origin comparison, `srcset` descriptors and local-target rejection. The archive collector has been syntax/type-checked against lightweight compile stubs. A full Android Gradle build and device test have not been run because the environment lacks the Android SDK / Gradle toolchain.

## 0.5.0 task ledger

`ArchiveTaskStore` persists bounded task metadata in app-private SharedPreferences. States are `QUEUED`, `RUNNING`, `PAUSED`, `COMPLETED`, `FAILED`, `CANCELLED`, and `INTERRUPTED`. The queue is FIFO and runs one WebView capture at a time. Startup recovery converts stale `RUNNING`/`PAUSED` entries to `INTERRUPTED`; queued entries remain queued. Since the capture source is the live WebView DOM, process-death recovery cannot continue the same capture stream; retry navigates to the saved page URL and starts a new capture after `onPageFinished`.
