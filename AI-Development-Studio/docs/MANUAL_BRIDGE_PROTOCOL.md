# Manual AI Bridge Protocol v0.1

The bridge transports structured requests between an external AI and the local workstation. It is not a direct MCP connection: the workstation alone validates and executes tools.

## Batch envelope
```json
{
  "protocol": "ads.tool-batch",
  "protocol_version": "0.1",
  "task_id": "task_xxx",
  "batch_id": "batch_xxx",
  "project": { "project_id": "project-session-id", "revision": "0" },
  "operations": [{
    "operation_id": "op_001",
    "tool": "file.propose_update",
    "arguments": {
      "path": "src/example.ts",
      "content": "complete proposed file contents",
      "reason": "Implement the requested change",
      "expected_hash": "64-character SHA-256 of the exact file provided in context"
    },
    "depends_on": []
  }]
}
```

## Implemented preflight
- Reject malformed JSON, unsupported protocol versions, missing envelope fields and batches outside 1–100 operations.
- Reject payloads larger than 1 MB, duplicate/oversized operation IDs, malformed dependencies and missing dependency IDs.
- Detect dependency cycles and provide a topological order.
- Validate tool names and arguments against a strict per-tool allow-list.
- Normalize relative paths and reject traversal, absolute paths, Windows paths and protected paths such as .git, node_modules, .ssh, .env variants and private keys.
- Classify each operation as read-only, approval-required or blocked.
- Require the batch project ID and revision to match the currently selected desktop project session.
- Require file updates to echo the SHA-256 of the exact file content supplied to the AI. The host recomputes this value before accepting the proposal.

## External AI tool catalogue
The prompt generator currently exposes only:
- file.propose_create(path, content, reason)
- file.propose_update(path, content, reason, expected_hash)

Project context is assembled locally from the selected project file list and the currently opened editor buffer. Update proposals are restricted to that opened file. If the editor buffer is dirty or the file context is truncated, update proposals are blocked.

## Local-host-only capabilities
The external AI cannot request file.apply, file.rollback, file deletion, shell commands, process execution or MCP calls. The user can review the generated diff and trigger a separate local apply command. The Rust host then revalidates project identity, path and original file bytes, displays a native OS Yes/No confirmation, saves an update snapshot and atomically applies the proposal.

## Current limitations
- The bridge currently creates file proposals only; it does not execute arbitrary read/search/build/test tool batches.
- Proposal state is in memory and expires after 10 minutes. A maximum of 20 proposals may be pending.
- Update snapshots are stored under the app data directory, but a snapshot browser and rollback UI are not yet implemented.
- Terminal/process execution, delete, MCP, API model adapters, persistent audit and task recovery are not implemented.
- The Tauri host uses canonical path checks and revalidation; race-resistant handle-relative filesystem operations remain a hardening task.

A passing preflight is not an execution grant. The external model never supplies approval tokens or writes files directly.
