# Development Roadmap

## Phase 0 — Foundation
- [x] Independent project directory and feature branch
- [x] Architecture, security and bridge protocol baseline
- [x] React + TypeScript + Vite workspace shell
- [ ] CI typecheck and production build (run only when explicitly requested)

## Phase 1 — Workspace and editor
- [x] Native project-folder open, bounded file listing/search and safe file read (Tauri desktop only)\n- [ ] Full file tree, multi-tab workspace and diagnostics
- [x] Monaco editor integration with controlled buffer, nine-language mode mapping and desktop file loading
- [ ] Git status/diff view backed by a local project host

## Phase 2 — Policy and change engine
- [x] Initial tool allow-list and policy decisions
- [x] Relative path normalization and traversal/protected-path checks
- [x] Separate read-only, proposal, approval-required and blocked decisions
- [x] Per-tool argument allow-list and strict required/optional field validation (JSON Schema export still pending)
- [x] In-memory file proposals with diff preview and separate native-confirm apply command (create/update only)
- [x] Canonical-path checks, symlink rejection and original-content revalidation in Rust host (race-resistant handle-relative access remains pending)\n- [ ] Write-time hash conflict detection and snapshots
- [x] OS Yes/No confirmation, 10-minute expiry, exact-original-content conflict checks and update snapshots\n- [ ] Persistent approval queue, audit history and user-facing rollback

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
- [x] Tauri 2 host and Rust core scaffold (status command only; no filesystem or process permissions)
- [ ] Process supervision and OS sandbox
- [ ] Symlink-safe filesystem boundary and resource quotas
- [ ] Accessibility, performance and large-project tests
- [ ] Release packaging and signed updates

## Current boundary
The current browser UI can parse and preflight a pasted batch only. It has no filesystem, terminal, MCP or model-provider executor. A passing preflight is not an execution grant. All real operations must move into a trusted local host with fresh user approval.
