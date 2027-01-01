import { describe, expect, it } from 'vitest';
import { parseToolBatch, topologicalOrder, type ToolOperation } from './protocol';
import { assessOperation, normalizeProjectPath } from './policy';

const makeBatch = (operations: unknown[]) => JSON.stringify({
  protocol: 'ads.tool-batch', protocol_version: '0.1', task_id: 't1', batch_id: 'b1',
  project: { project_id: 'p1', revision: 'r1' }, operations,
});
const op = (id: string, tool: string, args: Record<string, unknown> = {}, deps?: string[]): ToolOperation => ({
  operation_id: id, tool, arguments: args, ...(deps ? { depends_on: deps } : {}),
});

describe('manual bridge protocol', () => {
  it('rejects malformed JSON and unsupported protocol', () => {
    expect(parseToolBatch('{').issues[0]?.code).toBe('INVALID_JSON');
    expect(parseToolBatch(JSON.stringify({ protocol: 'other' })).issues[0]?.code).toBe('PROTOCOL_MISMATCH');
  });
  it('rejects duplicate IDs and missing dependencies', () => {
    const duplicate = parseToolBatch(makeBatch([op('x','project.inspect'), op('x','project.search')]));
    expect(duplicate.issues.some(x => x.code === 'DUPLICATE_OPERATION_ID')).toBe(true);
    const missing = parseToolBatch(makeBatch([op('y','project.search',{},['absent'])]));
    expect(missing.issues.some(x => x.code === 'MISSING_DEPENDENCY')).toBe(true);
  });
  it('rejects oversized payloads, empty and oversized batches', () => {
    expect(parseToolBatch(' '.repeat(1_000_001)).issues[0]?.code).toBe('PAYLOAD_TOO_LARGE');
    expect(parseToolBatch(makeBatch([])).issues.some(x => x.code === 'INVALID_OPERATIONS')).toBe(true);
    expect(parseToolBatch(makeBatch(Array.from({length:101},(_,i)=>op(String(i),'project.inspect')))).issues.some(x=>x.code==='INVALID_OPERATIONS')).toBe(true);
  });
  it('detects dependency cycles and orders valid dependencies', () => {
    expect(topologicalOrder([op('a','project.inspect',{},['b']),op('b','project.inspect',{},['a'])]).cycle).toBe(true);
    expect(topologicalOrder([op('a','project.inspect'),op('b','project.search',{},['a'])]).order).toEqual(['a','b']);
  });
});
describe('local policy', () => {
  it('normalizes safe relative paths', () => expect(normalizeProjectPath('./src/main.ts').path).toBe('src/main.ts'));
  it.each(['../outside','/etc/passwd','C:/Windows/file','src/../../secret','.env.local','config/.ssh/key','certs/private.pem'])('blocks unsafe path %s', path => expect(normalizeProjectPath(path).error).toBeTruthy());
  it('allows read-only tools but requires approval for mutations', () => {
    expect(assessOperation(op('r','project.inspect')).status).toBe('allowed_read');
    expect(assessOperation(op('w','file.propose_update',{path:'src/app.ts',content:'updated',reason:'test',expected_hash:'a'.repeat(64)})).status).toBe('needs_approval');
    expect(assessOperation(op('a','file.apply',{path:'src/app.ts'})).risk).toBe('high');
  });
  it('blocks unknown tools, malformed schemas and mutations without paths', () => {
    expect(assessOperation(op('x','shell.exec')).status).toBe('blocked');
    expect(assessOperation(op('y','file.propose_delete')).status).toBe('blocked');
    expect(assessOperation(op('z','file.propose_update',{path:'src/a.ts'})).status).toBe('blocked');
    expect(assessOperation(op('h','file.propose_update',{path:'src/a.ts',content:'x',reason:'test',expected_hash:'not-a-hash'})).status).toBe('blocked');
    expect(assessOperation(op('q','file.apply',{path:'src/a.ts'})).status).toBe('blocked');
  });
});
