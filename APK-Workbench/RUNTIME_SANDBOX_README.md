# APK Workbench — Runtime Sandbox

This is the development track for application-level virtualization and dynamic behavior analysis.

The current commit adds architecture contracts only. It does not yet embed a virtualization framework or execute imported APKs. The next milestone is a compatibility and licensing evaluation of candidate frameworks, followed by a self-owned sample-app proof of concept.

See [docs/APPLICATION_SANDBOX_ARCHITECTURE.md](docs/APPLICATION_SANDBOX_ARCHITECTURE.md) for architecture, coverage, trust boundaries and milestones.

## Current code
- runtime/model/RuntimeEvent.kt: normalized event schema with provenance and coverage.
- runtime/engine/SandboxContracts.kt: virtualization adapter, session and collector contracts.
- runtime/engine/SandboxCoordinator.kt: lifecycle coordinator with collector failure reporting.

## Explicit non-goals
- No claim of a complete Android OS VM.
- No transparent access to arbitrary target-process memory.
- No blanket bypass of Android sandboxing, signature checks or app integrity controls.
- No automatic HTTPS decryption.
