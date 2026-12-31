# Android System API Delegation and Call Tracing

## Requirement

The target APK must not need private copies of Android's own framework/runtime/native system libraries. When a guest app calls a platform API, the virtualization engine should route the call through the Android runtime and platform libraries available on the host OS, then emit a structured observation describing the call.

This is a delegation model, not a second copy of the Android framework. Examples include framework APIs such as `android.content.*`, `android.location.*`, `android.net.*`, Java runtime APIs, and native platform libraries such as `libc.so`, `liblog.so`, `libandroid.so`, and graphics/media platform libraries.

## Required call record

For each observed call, preserve as much of the following as the hook layer can safely obtain:

- Timestamp, session ID, guest package, PID/TID and call sequence ID.
- API provider classification: Android framework, Android runtime, Android native system, guest-bundled, third-party, or unresolved.
- Java: declaring class, method name, full JVM method descriptor/signature, class loader identity, code source, boot-class-path membership, arguments in original order with declared types and parameter names when available.
- Native: SONAME, resolved mapped path, ELF build ID, exported symbol, ABI, calling thread, and arguments only when the hook has a reliable ABI-aware decoder.
- Return type/value, exception or errno, duration, and a bounded call stack.
- Observation coverage/confidence and explicit hook limitations.

## Delegation rules

1. Do not copy Android platform libraries into the guest APK or private app directory merely to satisfy a platform dependency.
2. Use the Android runtime/framework on the device through the virtualization engine's guest process and compatibility layer.
3. Keep guest-bundled and third-party libraries distinct from platform libraries. A library name or SONAME alone is insufficient proof: record the actual class loader/code source or mapped path. Unknown origin remains unresolved rather than being guessed. A guest can bundle a library with a familiar SONAME.
4. If the platform API is unavailable on the current Android version, record the failed resolution / exception. Do not silently substitute a random library.
5. Do not claim that every framework/native call is observable. Binder calls, hidden APIs, inlined methods, direct syscalls, ART internals and unsupported ABIs may bypass particular hook points.

## Parameter capture and privacy

- Record parameter index, declared type, safe textual representation, and whether the value was redacted or truncated.
- Redact values whose parameter names or types indicate passwords, tokens, secrets, authorization headers, cookies, credentials, private keys or API keys.
- Never call arbitrary guest-object `toString()` from a hook: it can execute guest code, mutate state, block, or crash the process. Use type-aware bounded serializers.
- Bound strings, arrays, byte buffers, object depth, stack depth and total event size. For binary payloads, record length and cryptographic hash by default; raw bytes require an explicit opt-in capture policy.
- Store sensitive capture under app-private session storage, with export controls and a clear capture-policy indicator in the report.

## Implementation status

The current branch adds the provider classifier, a bounded argument-capture policy, a structured Java/Native call record (including class-loader/code-source and symbol/ABI/build-id slots), an event mapper into the session event stream, and unit tests. Native libraries are only labeled as platform libraries when the resolved mapping path confirms a system partition; a familiar SONAME alone remains unresolved. These are the data and policy contracts for the future Java/Native hook adapters. They do not themselves intercept runtime calls. Actual interception and delegation become active only after a compatible virtualization engine and its instrumentation hooks are integrated and validated on-device.
