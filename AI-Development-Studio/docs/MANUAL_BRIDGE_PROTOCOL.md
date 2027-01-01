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
    "tool": "project.inspect",
    "arguments": { "include": ["tree", "manifest"] },
    "depends_on": [],
    "expected_revision": "git-or-snapshot-id"
  }]
}
```

## Implemented preflight
- Reject malformed JSON, unknown protocol versions, missing envelope fields and batches outside 1–100 operations.
- Reject payloads larger than 1 MB, duplicate/oversized operation IDs, malformed dependencies and missing dependency IDs.
- Detect dependency cycles and provide a topological execution order.
- Validate arguments against a per-tool allow-list; unknown tools and unexpected arguments are blocked.
- Normalize relative paths and reject traversal, absolute paths, Windows paths and protected paths such as .git, node_modules, .ssh, .env variants and private keys.
- Classify each operation as read-only, approval-required or blocked.

## External AI tool catalogue
- project.inspect, project.search, project.read_file
- git.status, git.diff
- language.detect, language.diagnostics
- file.propose_create, file.propose_update, file.diff
- build.propose, test.propose

## Local-host-only capabilities
file.apply and file.rollback are not exposed to the external AI request protocol. They must be invoked only by the trusted local host after a separate approval record, matching diff hash, revision check and path revalidation. The model cannot create or supply its own approval token.

## Scheduling and execution rules
- Require project_id and revision to match the currently selected local project session. Reject stale requests before creating proposals.\n- file.propose_update must include the SHA-256 of the exact file content supplied to the AI; the host recomputes it before accepting the proposal.\n- Validate each operation against its registered argument schema.
- Resolve dependencies as a DAG; reject cycles and missing dependencies.
- Parallelize only independent read-only operations. Mutations execute in approved order.
- A failed prerequisite blocks dependent operations.
- Each operation needs a durable idempotency key and explicit status before execution is enabled.
- Return actual results, changed paths, hashes, diagnostics and errors. Never fabricate success.
- Bound payload bytes, batch size, file count, output and runtime.

## Important limitation
The current web UI performs preflight only. It does not read project files, call MCP, write files, run commands or persist approval grants. Passing preflight is not an execution grant. Those capabilities belong in the Tauri/Rust local host.
