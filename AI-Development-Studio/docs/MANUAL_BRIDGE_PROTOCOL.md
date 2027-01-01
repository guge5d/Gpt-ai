# Manual AI Bridge Protocol v0.1

The bridge transports structured requests between an external AI and the local workstation. It is not a direct MCP connection: the workstation alone validates and executes tools.

## Batch envelope
```json
{
  "protocol": "ads.tool-batch",
  "protocol_version": "0.1",
  "task_id": "task_xxx",
  "batch_id": "batch_xxx",
  "project": {"project_id": "project_xxx", "revision": "git-or-snapshot-id"},
  "operations": [{
    "operation_id": "op_001",
    "tool": "project.inspect",
    "arguments": {},
    "depends_on": [],
    "expected_revision": "git-or-snapshot-id"
  }]
}
```

## Rules
- Reject unknown protocol versions, tools, malformed arguments and duplicate operation IDs.
- Validate each tool call against its registered JSON Schema.
- Resolve dependencies as a DAG; reject cycles and missing dependencies.
- Parallelize only independent read-only operations. Mutations execute in approved order.
- A failed prerequisite blocks dependent operations.
- Mutations create proposals first. The user approves the rendered diff and risk summary before application.
- Each operation has an idempotency key and explicit status.
- Return actual results, changed paths, hashes, diagnostics and errors. Never fabricate success.
- Bound batch size, payload bytes, file count and runtime.

## Initial tool families
- project.inspect, project.search, project.read_file
- file.propose_create, file.propose_update, file.propose_delete, file.diff, file.apply, file.rollback
- git.status, git.diff, git.snapshot
- language.detect, language.diagnostics
- build.propose, test.propose, process.run_approved
- mcp.list_servers, mcp.list_tools, mcp.propose_call

Proposal tools do not mutate files or execute commands. Apply/run tools require workstation-issued approval records.