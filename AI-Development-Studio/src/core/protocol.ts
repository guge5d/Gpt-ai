export const PROTOCOL = 'ads.tool-batch' as const;
export const PROTOCOL_VERSION = '0.1' as const;
export type ToolOperation = { operation_id: string; tool: string; arguments: Record<string, unknown>; depends_on?: string[]; expected_revision?: string };
export type ToolBatch = { protocol: typeof PROTOCOL; protocol_version: typeof PROTOCOL_VERSION; task_id: string; batch_id: string; project: { project_id: string; revision: string }; operations: ToolOperation[] };
export type ValidationIssue = { code: string; message: string; operationId?: string };
const isRecord = (v: unknown): v is Record<string, unknown> => typeof v === 'object' && v !== null && !Array.isArray(v);
const isString = (v: unknown): v is string => typeof v === 'string' && v.trim().length > 0;

export function parseToolBatch(input: string): { batch?: ToolBatch; issues: ValidationIssue[] } {
  if (input.length > 1_000_000) return { issues: [{ code: 'PAYLOAD_TOO_LARGE', message: '请求超过 1 MB 限制。' }] };
  let raw: unknown;
  try { raw = JSON.parse(input); } catch { return { issues: [{ code: 'INVALID_JSON', message: '内容不是有效 JSON。' }] }; }
  if (!isRecord(raw)) return { issues: [{ code: 'INVALID_ENVELOPE', message: '顶层必须是 JSON 对象。' }] };
  const issues: ValidationIssue[] = [];
  if (raw.protocol !== PROTOCOL) issues.push({ code: 'PROTOCOL_MISMATCH', message: '协议标识不匹配。' });
  if (raw.protocol_version !== PROTOCOL_VERSION) issues.push({ code: 'UNSUPPORTED_VERSION', message: '暂不支持该协议版本。' });
  if (!isString(raw.task_id) || !isString(raw.batch_id)) issues.push({ code: 'MISSING_IDS', message: 'task_id 和 batch_id 必须是非空字符串。' });
  if (!isRecord(raw.project) || !isString(raw.project.project_id) || !isString(raw.project.revision)) issues.push({ code: 'INVALID_PROJECT', message: 'project 必须包含 project_id 与 revision。' });
  if (!Array.isArray(raw.operations) || raw.operations.length === 0 || raw.operations.length > 100) issues.push({ code: 'INVALID_OPERATIONS', message: 'operations 必须包含 1 至 100 个操作。' });
  if (issues.length) return { issues };
  const seen = new Set<string>(), operations: ToolOperation[] = [];
  for (const [i, item] of (raw.operations as unknown[]).entries()) {
    if (!isRecord(item) || !isString(item.operation_id) || !isString(item.tool) || !isRecord(item.arguments)) {
      issues.push({ code: 'INVALID_OPERATION', message: '第 ' + (i + 1) + ' 个操作结构无效。' });
      continue;
    }
    const id = item.operation_id;
    if (id.length > 128 || item.tool.length > 128) {
      issues.push({ code: 'FIELD_TOO_LONG', message: '操作 ID 或工具名称超过长度限制。', operationId: id });
      continue;
    }
    if (seen.has(id)) issues.push({ code: 'DUPLICATE_OPERATION_ID', message: '操作 ID 重复：' + id, operationId: id });
    seen.add(id);
    if (item.depends_on !== undefined && (!Array.isArray(item.depends_on) || !item.depends_on.every(isString)))
      issues.push({ code: 'INVALID_DEPENDENCIES', message: 'depends_on 必须是字符串数组。', operationId: id });
    if (item.expected_revision !== undefined && !isString(item.expected_revision))
      issues.push({ code: 'INVALID_REVISION', message: 'expected_revision 必须是非空字符串。', operationId: id });
    operations.push({
      operation_id: id, tool: item.tool, arguments: item.arguments,
      ...(Array.isArray(item.depends_on) ? { depends_on: item.depends_on as string[] } : {}),
      ...(isString(item.expected_revision) ? { expected_revision: item.expected_revision } : {}),
    });
  }
  const ids = new Set(operations.map(op => op.operation_id));
  for (const op of operations) for (const dep of op.depends_on ?? [])
    if (!ids.has(dep)) issues.push({ code: 'MISSING_DEPENDENCY', message: '依赖项不存在：' + dep, operationId: op.operation_id });
  if (issues.length) return { issues };
  return { batch: {
    protocol: PROTOCOL, protocol_version: PROTOCOL_VERSION,
    task_id: raw.task_id as string, batch_id: raw.batch_id as string,
    project: raw.project as ToolBatch['project'], operations,
  }, issues: [] };
}

export function topologicalOrder(operations: ToolOperation[]): { order: string[]; cycle: boolean } {
  const indegree = new Map(operations.map(op => [op.operation_id, 0]));
  const next = new Map<string, string[]>();
  for (const op of operations) for (const dep of op.depends_on ?? []) {
    indegree.set(op.operation_id, (indegree.get(op.operation_id) ?? 0) + 1);
    next.set(dep, [...(next.get(dep) ?? []), op.operation_id]);
  }
  const queue = [...indegree].filter(([, n]) => n === 0).map(([id]) => id);
  const order: string[] = [];
  while (queue.length) {
    const id = queue.shift()!;
    order.push(id);
    for (const child of next.get(id) ?? []) {
      const n = (indegree.get(child) ?? 1) - 1;
      indegree.set(child, n);
      if (n === 0) queue.push(child);
    }
  }
  return { order, cycle: order.length !== operations.length };
}
