# Local Host Security Boundary

The Tauri 2 host is the only component that may access project files or eventually start approved processes. The browser UI and external AI are untrusted clients.

## Current host capabilities
- Tauri command get_host_status reports actual host and workspace readiness.
- Native folder selection uses the OS folder picker; the canonical root is stored in Rust-managed state and is never returned to the frontend.
- list_project_files returns relative paths only, skips symlinks and protected folders, and caps traversal depth and entry count.
- read_project_file accepts only project-relative paths, canonicalizes the target, verifies it remains inside the canonical root, blocks protected paths and caps reads at 2 MiB.
- No shell, process, network, MCP or write command is enabled.
- The default Tauri capability grants only core runtime permissions; custom Rust commands expose the narrow read-only operations.
- execution_ready remains false even when a project is open.

## Required before enabling writes
1. Keep the canonical project root in managed Rust state, never in model-controlled arguments.
2. Create immutable file proposals bound to project revision, canonical path, original file hash and proposed content hash.
3. Render a real diff from the trusted host before requesting approval.
4. Require a host-issued, short-lived approval record bound to operation ID, canonical path, content hash, project revision and requested action.
5. Revalidate root, path, file hash and approval immediately before mutation.
6. Write through a temporary file and atomic rename where supported; snapshot before replacement and record rollback metadata.
7. Do not add a shell plugin until command allow-lists, working-directory confinement, timeouts, output caps and OS sandboxing are implemented.

A frontend state flag or model-supplied approved=true is never an authorization mechanism. Symlink checks in the Rust host are mandatory even though the frontend also performs lexical path validation.
