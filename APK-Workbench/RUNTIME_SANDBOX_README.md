# APK Workbench — Runtime Sandbox

This is the application-level virtualization and dynamic behavior analysis development track.

## Implemented host-side foundation

- APK import through the Android document picker; copied to app-private staging.
- Package/version metadata and signing-certificate SHA-256 fingerprints.
- Whole-file SHA-256 identity.
- Session workspaces under app-private no-backup storage.
- Network disabled by default in new sessions.
- Session quotas and preflight checks for identity, path containment, readable staged APK, storage and runtime limits.
- SQLite session/event persistence and a normalized event sink.
- JSONL and Markdown evidence exporters.
- Lifecycle coordinator with failure containment and unit tests.
- Host runtime capability probe: actual SDK, device identity, ABI list, process bitness, RAM and app-private storage.
- Session summary now reports target/host ABI intersection and conservative compatibility warnings.
- Android system API tracing contracts: classify platform/runtime/native providers, delegate platform calls to the device Android runtime rather than copying platform libraries, and record method signatures, argument metadata, return/exception, timing, stack, class-loader/code-source and native symbol/ABI/build-id fields.
- Bounded argument capture with credential redaction, truncation and an event mapper into the existing session report pipeline.
- Engine-facing `SystemApiInstrumentationBackend` contract and `SystemApiTracingCollector` bridge, with explicit capability checks and startup/stop lifecycle tests. A concrete ART/Native hook backend is still required before any real call interception occurs.
- Basic UI for importing an APK and creating/listing a prepared analysis session.

## Current limitation — important

The current app does **not** yet execute imported APK code inside a virtualized Android runtime. Creating a session only stages the APK and records its identity. The runtime adapter remains an integration boundary, not a functioning virtualization backend. The system API tracing classes are contracts/data plumbing for future hooks; they do not yet intercept real calls. The UI explicitly says the guest has not been launched.

Do not describe the current build as a working APK execution sandbox yet.

## Validation

Run from `APK-Workbench`: `gradle :app:testDebugUnitTest :app:assembleDebug`.

Unit tests cover preflight validation branches and coordinator lifecycle/failure paths. Android device tests are still required for document-provider import, SQLite persistence, and target OEM compatibility.

## Next engineering gate

VirtuAndroid is the leading proof-of-concept candidate, but its repository is GPL-3.0, includes LSPlant and xz-embedded submodules, and its README repeats a VirtualApp commercial-use restriction. Do not import or link it until project licensing and every submodule are reviewed. Then build a pinned, isolated proof-of-concept and test a self-owned APK on Android 17 / Honor firmware before implementing the concrete adapter.

## Explicit non-goals

- No claim of a complete Android OS VM.
- No transparent access to arbitrary target-process memory.
- No blanket bypass of Android sandboxing, signature checks or app integrity controls.
- No automatic HTTPS decryption.
