# WebForge Studio architecture (1.4.0)

## Runtime layers

- **Browser shell:** Android WebView hosted by a Jetpack Compose Activity.
- **Observation:** WebView console callbacks, `shouldInterceptRequest` metadata (observation only), page-side Fetch/XHR telemetry, PerformanceObserver resource entries, MutationObserver resource-bearing DOM changes and DOM snapshots.
- **Discovery:** DOM parsing with Jsoup; CSS, JavaScript and web-manifest reference scanning; canonical HTTP(S) URL identity.
- **Transport:** OkHttp with bounded timeouts, manual redirect handling, CookieManager lookup and validating DNS resolution.
- **Archive:** SHA-256 duplicate detection for binary assets; text resources use URL-salted paths when relative references are base-sensitive, URL/final-URL mapping, parent-reference provenance, local reference rewriting and ZIP packaging.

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
