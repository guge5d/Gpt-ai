# Application-Level Runtime Sandbox Architecture

## Product decision

The APK Workbench remains a single installable Android host APK. It combines offline APK inspection, an application-level virtualization adapter, runtime collectors, and a normalized event pipeline.

The target APK is selected by the user and launched only inside a managed sandbox session. Imported APK code is untrusted. The sandbox must not silently grant host permissions, expose host files, or forward privileged host Binder handles.

## Feasibility boundary

An application-level virtualization framework is not a complete Android OS virtual machine. It typically virtualizes package identity, component lifecycle, class loading, selected framework services, and process hosting. It cannot emulate every Android API or safely contain arbitrary hostile native code by itself.

The implementation is capability-driven:
- SUPPORTED: reliably observable by the current adapter.
- PARTIAL: documented blind spots exist.
- UNAVAILABLE: the current device/framework cannot provide it.

Never label an event stream complete unless the collector can prove its coverage. Every event records its source and confidence.

## Layered architecture

```
APK Workbench Host APK
  ├── Static Analysis (existing)
  ├── Sandbox Manager
  │    ├── Virtualization Adapter
  │    ├── Session / Package / Component Manager
  │    └── Isolation Policy
  ├── Runtime Instrumentation
  │    ├── Java / Framework hooks
  │    ├── ClassLoader / DEX observation
  │    ├── Native loader / JNI observation
  │    ├── File API observation
  │    └── Socket / DNS / HTTP observation
  ├── System-side Observers
  │    ├── Optional VPNService flow metadata
  │    ├── Usage / process metadata (permission gated)
  │    └── User-selected diagnostics
  └── Event Pipeline
       ├── Normalized RuntimeEvent
       ├── SQLite persistence
       ├── Correlation / evidence graph
       └── JSONL / Markdown / HTML reports
```

## Monitoring coverage matrix

| Domain | Observation point | Expected coverage |
|---|---|---|
| Java methods | Instrumented runtime / framework bridge | Partial; app-private methods need a supported instrumentation backend |
| Reflection | Reflection API interception | Partial; hidden/native paths may bypass |
| DEX / class loading | ClassLoader and DEX loading boundaries | Partial; custom/native loaders need separate adapters |
| SO loading | System.load* and linker instrumentation | Partial; native linker calls can bypass Java hooks |
| File operations | Java file APIs plus native instrumentation | Partial; direct syscalls and external storage need separate coverage |
| Network | Socket APIs plus optional local VPN metadata | Partial; VPN sees flows, not automatic HTTPS plaintext |
| DNS | Resolver APIs and VPN-visible DNS where applicable | Partial; encrypted DNS and custom resolvers may bypass |
| WebView | WebView callbacks where controllable | Partial |
| Process / thread / CPU / memory | Host-visible and in-sandbox metrics | Device/API dependent |
| Binder / system services | Explicit proxy adapters only | Partial; no universal transparent interception promise |

## Isolation and safety requirements

1. Default-deny host file access. Use per-session private directories and explicit SAF grants only.
2. Do not pass host Context, file descriptors, Binder objects, or privileged service handles to target code unless explicitly wrapped.
3. Network access is disabled by default for a new session; the user can enable it and see the policy.
4. Never silently install certificates or intercept/decrypt TLS. HTTPS plaintext inspection is not implied by VPN capture.
5. Apply CPU, memory, storage, execution-time, and event-volume limits.
6. Keep target APKs and generated files in a session-scoped workspace. Cleanup is explicit and auditable.
7. Treat APKs, manifests, DEX, native libraries, and runtime strings as untrusted data.
8. Every observation includes timestamp, session ID, package, PID/TID when known, collector, coverage, and confidence.
9. Do not use exploit-based privilege escalation or bypass device security boundaries.

## Milestones

### M0 — Architecture contracts
- Define normalized event and capability contracts.
- Define virtualization and monitor interfaces.
- Document coverage, trust boundaries, and limitations.

### M1 — Host-side session shell
- APK import and SHA-256 identity.
- Session creation, lifecycle, storage quota, event database.
- No target execution yet.

### M2 — Virtualization feasibility spike
- Evaluate a maintained application-virtualization framework and its license.
- Run a self-owned sample APK.
- Verify activities, services, providers, broadcasts, resources, JNI and native libraries.
- Reject integration if it requires weakening host security or cannot support current Android releases.

### M3 — First runtime collectors
- Framework-level hooks for supported Java APIs.
- ClassLoader and Java library load events.
- Socket/DNS metadata.
- Explicit coverage labels and tests.

### M4 — Native and file instrumentation
- Native linker / file / socket observation for supported ABIs.
- Cross-check Java and native event duplication.
- Device-specific compatibility matrix.

### M5 — Evidence correlation and reports
- Correlate download → file creation → DEX/SO load → network activity.
- Export JSONL and human-readable reports.

## Acceptance criteria

- A self-owned sample APK runs in a sandbox session without normal host installation.
- A session can be stopped and all session artifacts are accounted for.
- Every event has provenance and a coverage/confidence label.
- Tests demonstrate captured operations and known blind spots.
- Unsupported behavior is reported as unavailable, never fabricated.
