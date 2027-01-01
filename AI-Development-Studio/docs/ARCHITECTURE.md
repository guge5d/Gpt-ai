# Architecture Overview

The workstation is the authority for project access and execution. AI providers are planners and proposal generators, never trusted executors. API mode and manual bridge mode share orchestration, policy, approval, execution and audit services.

## Modules
1. Workspace Host — project discovery, file index, Git state and isolation.
2. Language Services — detection, LSP/DAP adapters, formatters, linters, builds and tests.
3. Agent Orchestrator — planning, context assembly, model adapters and task state machine.
4. Tool Registry — stable tool IDs, JSON Schemas, capability declarations and MCP registration.
5. Policy Engine — allow/deny rules, path scope, command risk and secret filtering.
6. Change Manager — proposals, unified diffs, hash checks, snapshots, apply and rollback.
7. Execution Engine — allow-listed tools, process supervision, time/resource limits and sandbox.
8. Audit Store — append-only task, approval, tool-call and execution records.

## Modes
- API: provider adapter -> orchestrator -> proposal -> policy -> approval -> executor.
- Manual bridge: context export -> external AI -> JSON batch import -> same policy/approval/executor -> result export.
- Manual: editor and explicitly invoked local tools.

No mode may bypass policy or approval.

## Write targets
- patch-only: produce reviewable patches without changing the working tree.
- workspace-copy: use an isolated copy or Git worktree.
- original: modify the selected working tree only after explicit opt-in and required per-operation approval.

## Task lifecycle
draft -> planned -> awaiting_input -> validating -> awaiting_approval -> executing -> verifying -> completed. Failures transition to failed or cancelled; recoverable tasks retain checkpoints and idempotency keys.