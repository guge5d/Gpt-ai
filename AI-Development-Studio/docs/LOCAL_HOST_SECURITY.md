# Local Host Security Boundary

The Tauri 2 host is the only component that may eventually access project files or start approved processes. The browser UI and external AI are untrusted clients.

## Current host scaffold
- Tauri command get_host_status reports host availability only.
- No filesystem, shell, dialog, network or process plugin is enabled.
- The default capability grants only core window/runtime permissions.
- Project access and execution readiness explicitly report false.

## Required before enabling project access
1. Select the project root through a native dialog; never accept an arbitrary root path from an AI request.
2. Canonicalize the root and every target path; reject symlinks that resolve outside the root.
3. Keep the canonical root in managed Rust state, not in model-controlled arguments.
4. Expose narrow commands (list, read, propose, inspect diff, apply approved proposal), not generic filesystem access.
5. Store proposal content and expected file hashes in host-managed state.
6. Require a host-issued, short-lived approval record bound to operation ID, canonical path, content hash, project revision and requested action.
7. Revalidate root, path, file hash and approval immediately before mutation.
8. Write through a temporary file and atomic rename where supported; snapshot before replacement and record rollback metadata.
9. Do not add a shell plugin until command allow-lists, working-directory confinement, timeouts, output caps and OS sandboxing are implemented.

A frontend state flag or model-supplied approved=true is never an authorization mechanism.
