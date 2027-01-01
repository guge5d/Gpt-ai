# Local Host Security Boundary

The Tauri 2 host is the authority for project access and file mutations. The browser UI and external AI are untrusted clients.

## Current host capabilities
- Native folder selection uses the OS folder picker; the canonical root and a fresh project-session ID are stored in Rust-managed state. The absolute path is never returned to the frontend.\n- The host exposes a monotonically increasing in-session revision; every successful file write increments it. Bridge batches must match the active project ID and revision.
- list_project_files returns relative paths only, skips symlinks and protected folders, caps traversal depth and reports truncation.
- read_project_file accepts project-relative paths, canonicalizes the target, verifies it remains inside the canonical root, blocks protected paths and caps reads at 2 MiB.
- read_project_file returns the text content and SHA-256. Update proposals must echo the exact SHA-256 supplied with the editor context; the host recomputes it before accepting the proposal.\n- propose_file_write stores an in-memory proposal bound to the project root, project-session ID, project-relative path, original bytes, proposed bytes, reason and a 10-minute expiry.
- Proposal generation rejects symlinks, out-of-root parents, protected paths, binary files, files over 2 MiB and duplicate pending proposals for the same path.
- apply_file_proposal rechecks the project root and original bytes before and after a native OS Yes/No confirmation. It writes through a temporary file and atomic persist; updates first save the original bytes under the app data snapshots directory and preserve existing file permissions.
- Pending proposals are capped at 20 and disappear when the desktop process exits.
- Process execution, shell, MCP and file deletion remain disabled. processExecutionReady remains false.

## Security limitations still to close
- Filesystem checks use canonical paths and revalidation, but do not yet use handle-relative openat/NT native handle operations; a hostile local process racing directory replacement is outside the current guarantee.
- Snapshot metadata and a user-facing rollback browser are not yet implemented. Update snapshots are stored, but rollback is not exposed.
- The native confirmation dialog summarizes path, reason and a content excerpt; the full proposed diff must be reviewed in the workstation before invoking approval.
- The proposal store is in memory and is not crash-resilient.
- Directory traversal is bounded by depth and entry count; very large projects may show a truncated list.

## Required before production release
1. Replace path-based filesystem operations with handle-relative operations where supported, or equivalent race-resistant APIs.
2. Persist proposal/audit metadata safely and implement snapshot indexing, restore and rollback verification.
3. Add file delete only as a separate high-risk proposal type with dedicated confirmation and recovery.
4. Do not add a shell plugin until command allow-lists, working-directory confinement, timeouts, output caps and OS sandboxing are implemented.
5. Add integration tests for symlink escapes, concurrent file edits, permission preservation, atomic replacement and app interruption.

A frontend state flag or model-supplied approved=true is never an authorization mechanism. The model cannot provide an approval token; the user must trigger the local confirmation flow.
