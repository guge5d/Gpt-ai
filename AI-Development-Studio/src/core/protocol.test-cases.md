# Bridge Core Acceptance Cases

| Case | Input | Expected |
|---|---|---|
| Invalid JSON | truncated object | INVALID_JSON |
| Wrong protocol/version | unsupported envelope | reject |
| Empty/oversized operations | [] or more than 100 | reject |
| Duplicate IDs | same operation_id twice | reject |
| Missing dependency | dependency ID absent | reject |
| Dependency cycle | A depends B, B depends A | topologicalOrder reports cycle |
| Unknown tool | shell.exec | blocked |
| Path traversal | ../outside | blocked |
| Absolute/Windows path | /etc/passwd or C:\\Windows\\file | blocked |
| Secret file | .env.local | blocked |
| Protected folder | .ssh/key | blocked |
| Read-only tool | project.inspect | allowed_read |
| File proposal | file.propose_update | needs_approval |
| Direct apply | file.apply | high risk, approval required |
| Process execution | process.run_approved | high risk, approval required |

No test case grants execution rights. Approval must be a separate local host capability, never a field supplied by the model.
