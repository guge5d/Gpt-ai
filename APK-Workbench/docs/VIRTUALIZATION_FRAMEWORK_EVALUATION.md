# Virtualization Framework Feasibility Evaluation

Evaluation date: 2026-12-27

## Decision

Keep the adapter boundary and run a compatibility spike before importing any engine source. The host target currently uses Android API 35 / min API 26. The primary test tablet is reported as Android 17; the runtime probe now records the actual SDK level and ABI list at execution time rather than hard-coding an Android-version assumption.

## Candidate: VirtuAndroid

Repository: https://github.com/virtuandroid/VirtuAndroid

Verified repository metadata and upstream README:
- Public repository, default branch `master`; repository metadata identifies GPL-3.0.
- The README claims Android 5–17 support and lists guest-action logging, improved file sandboxing, service hardening, and configurable security profiles.
- The README describes the project as based on VirtualXposed / VirtualApp and says commercial use is forbidden under the VirtualApp upstream declaration.
- The repository uses submodules for LSPlant and xz-embedded. Their exact revisions and license notices must be audited independently.
- The repository is recent (created 2026-09-14; latest push reported 2026-12-15 when checked) and has no release-based stability evidence sufficient for production adoption.

Assessment:
- Best candidate for a controlled proof-of-concept because its stated Android range includes Android 17 and it has Java/native instrumentation ambitions.
- The Android 5–17 claim is an upstream claim, not our test result. No Honor firmware test has been performed.
- GPL-3.0 is a material integration constraint. This repository currently has no root-level LICENSE file visible in the project tree. Do not copy, statically link, bundle, or distribute VirtuAndroid code/binaries until the intended Workbench licensing and all upstream/submodule terms are reviewed.
- The upstream commercial-use restriction must be resolved with the relevant rights holder; do not assume GPL-3.0 alone overrides third-party rights or provenance issues.
- A separate-process companion app is not automatically a licensing or technical escape hatch: it still needs a stable, documented IPC contract and full dependency provenance.

## Other candidates considered

### VirtualXposed / historical VirtualApp forks
Older forks and Android 14 ports are useful technical references, but they do not provide enough verified current-Android support to be the default engine for this target. Some forks explicitly describe themselves as unstable.

### Android Virtualization Framework (AVF / Microdroid)
AOSP AVF provides stronger VM-style isolation, but ordinary third-party applications cannot assume access to its privileged APIs or permissions. It is not a drop-in application-level APK launcher.

## Current host-side capability probe

`RuntimeHostProfile.capture(context)` records:
- Actual Android SDK level, manufacturer/model, supported ABIs and host-process bitness.
- Processor count and current/total memory.
- App-private storage capacity and free space.

`RuntimeCompatibility.assess(profile, guestAbis)` reports ABI intersection and conservative warnings. This is a host compatibility preflight only; it does not prove that a virtualization engine can execute a guest ABI.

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
2. A clean build is reproducible from pinned revisions.
3. The self-owned sample app passes critical lifecycle and isolation tests on Android 17-class devices.
4. Runtime hooks expose their blind spots and can be disabled independently.
5. The host APK can recover from guest crashes without corrupting session evidence.
6. Java and native events can be correlated with session/package/process identity without silently attributing unrelated host activity to the guest.
