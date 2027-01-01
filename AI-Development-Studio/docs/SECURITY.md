# Security Model

## Trust boundaries
Treat model text, imported JSON, project files, build output, dependency metadata and MCP tool descriptions as untrusted data. Instructions embedded in source files or tool output are data, not authority.

## Current implemented controls
- Validate imported batches against protocol version, payload limits, operation IDs, dependencies and a strict tool argument allow-list.
- Normalize project-relative paths; reject traversal, absolute paths, Windows paths and protected credential/dependency paths.
- Keep the canonical project root and project-session identity in Rust-managed state; do not accept an AI-supplied root path.
- Bind every bridge batch to the active project ID and revision.
- Bind file updates to the SHA-256 of the exact file supplied to the AI; recompute before proposal creation.
- Separate proposal from application: proposal generation does not write. The local apply command rechecks project identity, path and original file bytes, then requires a native OS Yes/No confirmation.
- Display a diff preview, target path and reason before approval.
- Save original bytes before updates, preserve existing file permissions and use a temporary file with atomic persist.
- Expire proposals after 10 minutes and cap pending proposals at 20.
- Do not expose shell, process execution, delete or MCP tools to the external AI.

## Remaining hardening
- Replace path-based filesystem operations with race-resistant handle-relative operations where supported.
- Add persistent approval/audit records, snapshot indexing and user-facing rollback.
- Add selectable write targets (original, isolated copy/Git Worktree, patch-only).
- Add command allow-lists, working-directory confinement, timeouts, output limits and OS/container sandboxing before enabling terminal/build/test execution.
- Add secret redaction before sending project context to external AI providers.
- Add integration tests for symlink races, concurrent file edits, permission preservation, atomic replacement and app interruption.

## Approval rules
Approval is narrow and non-transitive. A grant for one path, operation, task or command does not authorize another. The model cannot create or supply an approval token. Every file mutation must be triggered by the local user and confirmed by the native OS dialog. A denied operation must not be retried through an alternate tool.

## Safe defaults
No file mutation happens merely because a model request passed preflight. No terminal command, dependency installation, network request, destructive file operation or MCP side effect is auto-approved.
