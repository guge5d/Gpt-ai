# Development Roadmap

## Phase 0 — Foundation
- [x] Independent project directory and branch
- [x] Architecture, security and bridge protocol baseline
- [ ] CI typecheck and production build

## Phase 1 — Workspace and editor
- [ ] Project open/create, file tree, tabs, search and diagnostics
- [ ] Monaco editor, settings and recent projects
- [ ] Git status/diff view

## Phase 2 — Policy and change engine
- [ ] Typed tool registry and JSON Schema validation
- [ ] File proposal/diff/apply separation
- [ ] Path confinement, hash conflict detection and snapshots
- [ ] Approval queue, audit history and rollback

## Phase 3 — Manual AI Bridge
- [ ] Context pack and prompt generator
- [ ] Strict batch parser and schema validator
- [ ] DAG scheduler, idempotency, cancellation and checkpoint recovery
- [ ] Result envelope for subsequent AI rounds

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
- [ ] Tauri 2 host and Rust core
- [ ] Process supervision and OS sandbox
- [ ] Accessibility, performance and large-project tests
- [ ] Release packaging and signed updates