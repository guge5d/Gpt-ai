# Development Roadmap

## Phase 0 — Foundation
- [x] Independent project directory and feature branch
- [x] Architecture, security and bridge protocol baseline
- [x] React + TypeScript + Vite workspace shell
- [ ] CI typecheck and production build (run only when explicitly requested)

## Phase 1 — Workspace and editor
- [x] Native project-folder open, bounded file listing/search and safe file read (Tauri desktop only)
- [ ] Full file tree, multi-tab workspace and diagnostics
- [x] Monaco editor integration with controlled buffer, nine-language mode mapping and desktop file loading
- [ ] Git status/diff view backed by a local project host

## Phase 2 — Policy and change engine
- [x] Initial tool allow-list and policy decisions
- [x] Relative path normalization and traversal/protected-path checks
- [x] Separate read-only, proposal, approval-required and blocked decisions
- [x] Per-tool argument allow-list and strict required/optional field validation (JSON Schema export still pending)
- [x] In-memory file proposals with diff preview and separate native-confirm apply command (create/update only)\n- [x] Manual Monaco buffer save through the same proposal, diff and native approval path
- [x] Canonical-path checks, symlink rejection and original-content revalidation in Rust host (race-resistant handle-relative access remains pending)
- [x] SHA-256-bound update proposals, project-session/revision checks, write-time original-byte conflict detection and update snapshots (hash index and rollback UI remain pending)
- [x] OS Yes/No confirmation, 10-minute expiry, exact-original-content conflict checks and update snapshots
- [ ] Persistent approval queue, audit history and user-facing rollback

## Phase 3 — Manual AI Bridge
- [x] Protocol envelope parser with version, size, ID and dependency checks
- [x] Dependency DAG ordering and cycle detection
- [x] Protocol-aware external prompt generator with constrained tool catalogue
- [x] UI preflight for imported JSON and per-operation policy display
- [x] Vitest unit tests added for protocol, DAG ordering, path safety and tool policy (not yet executed)
- [ ] Persistent task state, idempotency, cancellation and checkpoint recovery
- [ ] Approved execution and result envelope for subsequent AI rounds

## Phase 4 — Language adapters
- [ ] HTML/CSS/JavaScript
- [ ] PHP and Rust
- [ ] Java and C#
- [ ] C++ and Lua
- [ ] Language-specific diagnostics, build/test and sandbox policies

## Phase 5 — Model and MCP
- [ ] Provider-neutral API adapters
- [ ] MCP server registration and tool discovery
- [ ] Per-server/per-tool permissions and audit
- [ ] Secret storage and redaction

## Phase 6 — Desktop runtime and hardening
- [x] Tauri 2 Rust host with native folder selection, bounded project reads and approved create/update writes
- [ ] Process supervision and OS sandbox
- [ ] Symlink-safe filesystem boundary and resource quotas
- [ ] Accessibility, performance and large-project tests
- [ ] Release packaging and signed updates

## Current boundary
The browser UI can parse and preflight batches. In the Tauri desktop host, users can open a project, read bounded text files, generate create/update proposals tied to the active project revision and file SHA-256, inspect the diff, and approve a write through a native OS confirmation dialog. Terminal/process execution, delete, MCP, model-provider API integration, persistent audit and rollback UI are not implemented. A passing preflight is not an execution grant.
