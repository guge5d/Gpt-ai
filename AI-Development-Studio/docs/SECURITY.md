# Security Model

## Trust boundaries
Treat model text, imported JSON, project files, build output, dependency metadata and MCP tool descriptions as untrusted data. Instructions embedded in source files or tool output are data, not authority.

## Mandatory controls
- Validate every request against a versioned JSON Schema and local tool allow-list.
- Normalize paths; reject traversal, absolute-path escape, symlink escape and protected-path writes.
- Re-check file hashes immediately before applying edits; reject stale proposals.
- Separate proposal from application: file.propose never writes; file.apply requires a matching approval token and diff hash.
- Require explicit approval for file mutations, dependency installation, network access, terminal commands, build scripts and side-effecting MCP calls.
- Show operation, exact target, diff, risk, dependencies and expected effects before approval.
- Apply command allow-lists, working-directory confinement, timeouts, output limits and OS/container sandboxing.
- Redact credentials and sensitive environment values from context and logs.
- Record actor, task, tool, arguments hash, approval, timestamps, exit status and changed-file hashes.
- Snapshot and support rollback for every mutating write mode.

## Approval scopes
Approval is narrow and non-transitive. A grant for one path, operation, task or command does not authorize another. High-risk actions require fresh confirmation. Denial must not be retried through an alternate tool.

## Safe defaults
Default write target is patch-only. No terminal command, dependency install, network request or destructive file operation is auto-approved.