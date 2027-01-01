# ads-bridge 1.0

```json
{
  "protocol": "ads-bridge", "version": "1.0",
  "task_id": "t-xxxx", "batch_id": "b-1", "expected_project": "目录名",
  "operations": [
    { "operation_id": "c1", "tool": "file.propose",
      "arguments": { "path": "src/lib.rs", "edits": [{ "old": "a - b", "new": "a + b" }] },
      "depends_on": [], "expected_file_hash": null }
  ]
}
```

| 工具 | 参数 | 审批 |
|---|---|---|
| project.inspect / project.search | – / query | 否 |
| file.read | path, start_line?, end_line? | 否 |
| file.propose | path, content 或 edits | 否（不写盘） |
| file.diff | patch | 否 |
| file.create / apply / rename | path+content / patch / from+to | 是，且需直接修改模式 |
| file.delete / rollback | path / patch | 是（高风险），且需直接修改模式 |
| build.run / test.run | system? | 是（高风险） |
| git.status / git.diff | – | 是（高风险） |

`debug.start`、`terminal.execute` 尚未实现，会返回错误。

规则：

- 操作按依赖顺序串行执行；依赖未成功则跳过。
- 一个批次对同一文件只能修改一次；执行过的 `task_id`+`batch_id` 拒绝重放。
- `operation_id` 不能以 `p-` 开头（保留给补丁 id）。
- `edits.old` 按脱敏后的内容匹配，必须唯一，且不能触及脱敏部分。
- `expected_file_hash` 使用工作站返回的 `hash`（加盐值，不是文件的裸 SHA-256）。
