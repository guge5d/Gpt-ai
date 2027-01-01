import type { ToolOperation, ValidationIssue } from './protocol';
import { validateToolArguments } from './toolSchemas';
export type Risk = 'read' | 'low' | 'medium' | 'high';
export type PolicyDecision = { operationId: string; risk: Risk; status: 'allowed_read' | 'needs_approval' | 'blocked'; reasons: string[] };
const READ_TOOLS = new Set(['project.inspect','project.search','project.read_file','git.status','git.diff','language.detect','language.diagnostics','file.diff']);
const MUTATION_TOOLS = new Set(['file.propose_create','file.propose_update','file.propose_delete']);
const LOCAL_ONLY_TOOLS = new Set(['file.apply','file.rollback']);
const COMMAND_TOOLS = new Set(['build.propose','test.propose']);
const PROTECTED = /(^|\/)(\.git|node_modules|\.ssh|\.aws|\.config|\.kube|\.docker|\.azure|secrets?)(\/|$)|(^|\/)(\.env(?:\.[^/]*)?|\.npmrc|\.pypirc|\.netrc|\.git-credentials|credentials|id_rsa|id_ecdsa|id_ed25519|.*\.(pem|key|p12|pfx|keystore))$/i;
export function normalizeProjectPath(input: string): { path?: string; error?: string } {
  if (!input.trim()) return { error: '文件路径不能为空。' };
  if (input.includes('\\') || input.startsWith('/') || /^[a-zA-Z]:/.test(input)) return { error: '只允许使用项目内相对路径。' };
  const parts: string[] = [];
  for (const part of input.split('/')) { if (!part || part === '.') continue; if (part === '..') return { error: '检测到路径穿越，已阻止。' }; if (part.includes('\0')) return { error: '路径包含非法字符。' }; parts.push(part); }
  if (!parts.length) return { error: '路径指向项目根目录，不能作为文件目标。' };
  const path = parts.join('/');
  if (PROTECTED.test(path)) return { error: '目标属于受保护路径或敏感文件。' };
  return { path };
}
export function assessOperation(op: ToolOperation): PolicyDecision {
  if (LOCAL_ONLY_TOOLS.has(op.tool)) return { operationId: op.operation_id, risk: 'high', status: 'blocked', reasons: ['该能力仅供本地工作站内部调用，外部 AI 无权请求。'] };
  const schemaIssues = validateToolArguments(op);
  if (schemaIssues.length) return { operationId: op.operation_id, risk: 'high', status: 'blocked', reasons: schemaIssues.map(x => x.message) };
  const needsPath = MUTATION_TOOLS.has(op.tool) || op.tool === 'project.read_file';
  if (needsPath && typeof op.arguments.path !== 'string') return { operationId: op.operation_id, risk: 'high', status: 'blocked', reasons: ['文件操作缺少 path 参数。'] };
  const path = typeof op.arguments.path === 'string' ? normalizeProjectPath(op.arguments.path) : undefined;
  if (path?.error) return { operationId: op.operation_id, risk: 'high', status: 'blocked', reasons: [path.error] };
  if (READ_TOOLS.has(op.tool)) return { operationId: op.operation_id, risk: 'read', status: 'allowed_read', reasons: ['只读工具，可在本地权限范围内执行。'] };
  if (MUTATION_TOOLS.has(op.tool)) return { operationId: op.operation_id, risk: op.tool === 'file.propose_delete' ? 'high' : 'medium', status: 'needs_approval', reasons: ['文件变更必须展示 Diff，并由本地用户审批。'] };
  if (COMMAND_TOOLS.has(op.tool)) return { operationId: op.operation_id, risk: 'high', status: 'needs_approval', reasons: ['构建或测试可能触发项目脚本和外部副作用。'] };
  return { operationId: op.operation_id, risk: 'high', status: 'blocked', reasons: ['工具不在本地白名单中。'] };
}
export function validateBatchPolicy(operations: ToolOperation[]): { decisions: PolicyDecision[]; issues: ValidationIssue[] } {
  const decisions = operations.map(assessOperation);
  return { decisions, issues: decisions.filter(x => x.status === 'blocked').map(x => ({ code: 'POLICY_BLOCKED', message: x.reasons.join(' '), operationId: x.operationId })) };
}
