# APK Runtime Sandbox — Stage 6 lifecycle hardening

## Included changes

- Serialize collector start/stop transitions.
- Preserve the original session route when backend uninstall returns failure or throws.
- Reject a new session while an old hook set may remain installed.
- Bind each listener to immutable session/package values.
- Drop late callbacks only after successful unhook.
- Attempt rollback after partial installation; retain the route if rollback fails so stop can retry.
- Add five lifecycle regression tests.

## Build and source archive

The GitHub Actions workflow generates a Gradle Wrapper, runs unit tests and assembles the debug APK. It also uploads a complete Android Studio source archive containing the project and generated wrapper (excluding transient Gradle/build output).

## Current implementation boundary

This change hardens the collector lifecycle; it does not itself add a concrete LSPlant/Dobby runtime backend, guest process virtualization, or complete Android API coverage. Those remain separate implementation and device-validation stages. The current Android app must not report a real guest APK as running until a concrete virtualization adapter is installed.

## Validation limits

The five lifecycle tests were previously run in a local Kotlin/JVM stub harness. The repository's full Gradle test/build is delegated to the authorized GitHub Actions run. No Android device or Android 17 ART runtime test is implied by a successful CI build.
