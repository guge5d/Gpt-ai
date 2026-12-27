# Virtualization Framework Feasibility Evaluation

Evaluation date: 2026-12-27

## Decision

Do not hard-wire a virtualization framework into the app yet. Keep the adapter boundary and run a compatibility spike first. The host target currently uses Android API 35 / min API 26; the user's primary test tablet is reported as Android 17, so API 36-class behavior and OEM framework differences matter.

## Candidate: VirtuAndroid

Repository: https://github.com/virtuandroid/VirtuAndroid

Signals from its upstream README and repository metadata:
- Claims support for Android 5–17.
- Based on VirtualXposed / VirtualApp and Vector.
- Lists improved file sandboxing, service hardening, guest-action logging, and configurable security profiles.
- Build requires submodules, CMake 3.31.6 and NDK 29.0.14206865.
- Repository metadata reports GPL-3.0; its README also states that VirtualApp's upstream declaration forbids commercial usage.

Assessment:
- Best current candidate for a proof-of-concept because its stated Android range includes the target generation and it already has guest-action logging.
- Not yet validated on Honor firmware or the user's tablet. The Android 5–17 claim is an upstream claim, not our test result.
- GPL-3.0 and the upstream commercial-use declaration require a license/provenance review before copying, linking, modifying, or distributing it. Do not import source code or binaries until this review is complete.
- Its recent activity does not establish production stability. We must build it independently, inspect submodules and licenses, and test a self-owned sample APK before adoption.

## Other candidates considered

### VirtualXposed
The upstream project is based on VirtualApp and Epic. Its published releases/documentation are older, with Android 12 support being the latest clearly documented milestone. It is not the preferred baseline for a current Android 17 target.

### ISEKHON/VirtualApp
A fork advertises Android 14 compatibility but explicitly warns that it is highly unstable and not recommended for production. It is useful as a reference, not the first integration target.

### Android Virtualization Framework (AVF / Microdroid)
AOSP's AVF runs a VM with a native payload. The framework APIs are SystemApi and require MANAGE_VIRTUAL_MACHINE; they are not generally available to ordinary third-party apps. This does not directly meet the selected app-level virtualization approach.

## Required proof-of-concept test matrix

Use only a self-owned sample application. Test on emulator and the target Honor tablet where possible.

| Test | Required observation |
|---|---|
| APK install / package identity | Guest package is visible only in virtual manager |
| Activity lifecycle | Launch, pause, resume, stop |
| Service / receiver / provider | Component callbacks and failure reasons |
| Java file APIs | Open/read/write/delete with guest path mapping |
| Native file APIs | libc open/read/write and known blind spots |
| Java networking | DNS/socket events |
| Native networking | connect/send/recv observation |
| Dynamic code | DexClassLoader / InMemoryDexClassLoader |
| Native loading | System.loadLibrary and native dlopen |
| ABI | arm64-v8a and, if supported, armeabi-v7a |
| Isolation | No unintended host-private file or Binder access |
| Resource limits | Stop session after quota / timeout |
| Crash behavior | Host remains responsive; guest failure is recorded |

## Integration gate

Only integrate a candidate if:
1. The license and all submodule licenses are compatible with the intended distribution.
2. A clean build is reproducible.
3. The self-owned sample app passes the critical lifecycle and isolation tests.
4. Runtime hooks expose their blind spots and can be disabled independently.
5. The host APK can recover from guest crashes without corrupting session evidence.
