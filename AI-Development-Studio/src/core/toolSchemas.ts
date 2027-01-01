import type { ToolOperation, ValidationIssue } from './protocol';

type Rule = { required?: string[]; strings?: string[]; optionalStrings?: string[]; stringArrays?: string[] };
const RULES: Record<string, Rule> = {
  'project.inspect': { stringArrays: ['include'] },
  'project.search': { required: ['query'], strings: ['query'] },
  'project.read_file': { required: ['path'], strings: ['path'] },
  'git.status': {}, 'git.diff': {}, 'language.detect': {},
  'language.diagnostics': { optionalStrings: ['path'] },
  'file.propose_create': { required: ['path','content','reason'], strings: ['path','content','reason'] },
  'file.propose_update': { required: ['path','content','reason'], strings: ['path','content','reason'], optionalStrings: ['expected_hash'] },
  'file.propose_delete': { required: ['path','reason'], strings: ['path','reason'] },
  'file.diff': { required: ['path'], strings: ['path'] },
  'build.propose': { required: ['reason'], strings: ['reason'], optionalStrings: ['target'] },
  'test.propose': { required: ['reason'], strings: ['reason'], optionalStrings: ['target'] },
};
export function validateToolArguments(op: ToolOperation): ValidationIssue[] {
  const rule = RULES[op.tool];
  if (!rule) return [{ code: 'UNKNOWN_TOOL', message: '工具未注册或不允许由外部 AI 调用。', operationId: op.operation_id }];
  const issues: ValidationIssue[] = [];
  for (const key of rule.required ?? []) if (!(key in op.arguments)) issues.push({ code: 'MISSING_ARGUMENT', message: '缺少必需参数：' + key, operationId: op.operation_id });
  for (const key of [...(rule.strings ?? []), ...(rule.optionalStrings ?? [])]) {
    if (key in op.arguments && (typeof op.arguments[key] !== 'string' || !(op.arguments[key] as string).trim()))
      issues.push({ code: 'INVALID_ARGUMENT', message: key + ' 必须是非空字符串。', operationId: op.operation_id });
  }
  for (const key of rule.stringArrays ?? []) if (key in op.arguments && (!Array.isArray(op.arguments[key]) || !(op.arguments[key] as unknown[]).every(x => typeof x === 'string')))
    issues.push({ code: 'INVALID_ARGUMENT', message: key + ' 必须是字符串数组。', operationId: op.operation_id });
  const allowed = new Set([...(rule.required ?? []), ...(rule.strings ?? []), ...(rule.optionalStrings ?? []), ...(rule.stringArrays ?? [])]);
  for (const key of Object.keys(op.arguments)) if (!allowed.has(key)) issues.push({ code: 'UNEXPECTED_ARGUMENT', message: '不允许的参数：' + key, operationId: op.operation_id });
  return issues;
}
