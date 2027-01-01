import './bridge-console.css';
import { useMemo, useState } from 'react';
import { invoke } from '@tauri-apps/api/core';
import { AlertTriangle, CheckCircle2, Clipboard, FileJson2, ShieldAlert } from 'lucide-react';
import { parseToolBatch, topologicalOrder } from '../core/protocol';
import { validateBatchPolicy } from '../core/policy';
import { buildBridgePrompt } from '../core/prompt';

async function sha256Text(value: string): Promise<string> {
  const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(value));
  return Array.from(new Uint8Array(digest), byte => byte.toString(16).padStart(2, '0')).join('');
}

type Props = { prompt: string; projectName: string; projectId: string; revision: number; activeFile: string; activeFileHash: string; code: string; files: string[]; onApplied?: (path: string, content: string, sha256: string) => void };
type ProposalPreview = { id: string; path: string; action: 'create' | 'update'; reason: string; diffPreview: string; expiresInSeconds: number };
export default function BridgeConsole({ prompt, projectName, projectId, revision, activeFile, activeFileHash, code, files, onApplied }: Props) {
  const [payload, setPayload] = useState('');
  const [showSample, setShowSample] = useState(false);
  const [proposals, setProposals] = useState<ProposalPreview[]>([]);
  const [busy, setBusy] = useState(false);
  const [bridgeMessage, setBridgeMessage] = useState('');
  const parsed = useMemo(() => payload.trim() ? parseToolBatch(payload) : undefined, [payload]);
  const batch = parsed?.batch;
  const policy = useMemo(() => batch ? validateBatchPolicy(batch.operations) : undefined, [batch]);
  const schedule = useMemo(() => batch ? topologicalOrder(batch.operations) : undefined, [batch]);
  const projectMatches = !!batch && !!projectId && batch.project.project_id === projectId && batch.project.revision === String(revision);
  const valid = !!batch && !parsed?.issues.length && !policy?.issues.length && !schedule?.cycle && projectMatches;
  const makeProjectContext = (bufferHash: string) => [
    '项目文件列表（相对路径）：\n' + files.slice(0, 300).join('\n'),
    activeFile ? '当前打开文件：' + activeFile + '\n磁盘 SHA-256：' + activeFileHash + '\n当前编辑器缓冲区 SHA-256：' + bufferHash + '\n完整缓冲区长度：' + code.length + '；上下文是否截断：' + (code.length > 30000 ? '是' : '否') + '\n' + code.slice(0, 30000) : '当前没有打开文件内容。请先基于文件列表提出最小方案。',
  ].join('\n\n');
  const copyPrompt = async () => {
    try {
      const bufferHash = activeFile ? await sha256Text(code) : '';
      const fullPrompt = buildBridgePrompt(projectName, projectId, String(revision), prompt, makeProjectContext(bufferHash));
      await navigator.clipboard.writeText(fullPrompt);
      setBridgeMessage('已复制当前项目、文件版本与任务上下文。');
    } catch (error) { setBridgeMessage('复制提示词失败：' + String(error)); }
  };
  const copySample = () => { setPayload(JSON.stringify({ protocol: 'ads.tool-batch', protocol_version: '0.1', task_id: 'task_demo', batch_id: 'batch_demo', project: { project_id: projectId, revision: String(revision) }, operations: [{ operation_id: 'op_001', tool: 'file.propose_create', arguments: { path: 'docs/bridge-demo.md', content: '# Bridge proposal demo\\n\\nThis is only a preview.', reason: '演示提案，不会写入文件' } }] }, null, 2)); setShowSample(false); setBridgeMessage('已载入当前项目版本的示例；现有待审批提案仍保留在下方。'); };
  const proposalOperations = (batch?.operations ?? []).filter(op => op.tool === 'file.propose_create' || op.tool === 'file.propose_update');
  const proposalBatchSupported = !!batch && batch.operations.every(op => op.tool === 'file.propose_create' || op.tool === 'file.propose_update');
  const createProposals = async () => {
    if (!valid || !proposalOperations.length || !proposalBatchSupported) return;
    setBusy(true); setBridgeMessage('正在向本地宿主提交变更提案…');
    try {
      for (const op of proposalOperations) {
        if (op.tool === 'file.propose_update') {
          if (op.arguments.path !== activeFile) throw new Error('更新操作必须针对当前已打开的文件；请先打开目标文件并重新导出上下文。');
          if (code.length > 30000) throw new Error('当前文件上下文超过 30,000 字符，提示词未包含完整文件；请缩小目标或拆分任务后再更新。');
          const currentBufferHash = await sha256Text(code);
          if (currentBufferHash !== activeFileHash) throw new Error('编辑器缓冲区存在未保存修改。请先保存或放弃修改，再让 AI 生成更新提案。');
          if (op.arguments.expected_hash !== activeFileHash) throw new Error('AI 使用的文件版本已过期。请重新复制提示词。');
        }
        const preview = await invoke<ProposalPreview>('propose_file_write', { relativePath: op.arguments.path, expectedAction: op.tool === 'file.propose_create' ? 'create' : 'update', expectedHash: op.arguments.expected_hash, expectedProjectId: projectId, expectedRevision: revision, content: op.arguments.content, reason: op.arguments.reason });
        setProposals(previous => [...previous, preview]);
      }
      setBridgeMessage('本地 Diff 提案已生成；尚未写入任何文件。');
    } catch (error) { setBridgeMessage('提案生成失败：' + String(error)); }
    finally { setBusy(false); }
  };
  const applyProposal = async (id: string) => {
    setBusy(true); setBridgeMessage('等待本机确认…');
    try {
      const result = await invoke<{path:string;snapshotId:string|null}>('apply_file_proposal', { proposalId: id });
      setProposals(previous => previous.filter(item => item.id !== id));
      try {
        const refreshed = await invoke<{content:string;sha256:string}>('read_project_file', { relativePath: result.path });
        onApplied?.(result.path, refreshed.content, refreshed.sha256);
        setBridgeMessage('已写入 ' + result.path + (result.snapshotId ? '；写入前快照已保存。' : '。'));
      } catch (refreshError) {
        setBridgeMessage('文件已成功写入 ' + result.path + '，但编辑器刷新失败：' + String(refreshError));
      }
    } catch (error) { setBridgeMessage('未写入：' + String(error)); }
    finally { setBusy(false); }
  };
  return <section className="bridge-console">
    <div className="bridge-title"><div><FileJson2 size={15}/>人工中转 · 请求解析器</div><span>LOCAL VALIDATION</span></div>
    <p className="bridge-help">粘贴外部 AI 返回的 JSON。工作站会先做协议、依赖和安全预检；文件提案需先查看 Diff，再经本机原生确认后写入。</p>
    <div className="bridge-actions"><button className="secondary" onClick={copyPrompt}><Clipboard size={13}/>复制当前任务提示词</button><button className="text-button" disabled={!projectId} onClick={()=>setShowSample(v=>!v)}>示例请求</button></div>
    {showSample && <div className="sample-callout"><span>示例包含只读检查和文件提案，不会触发真实操作。</span><button onClick={copySample}>载入示例</button></div>}
    <textarea className="bridge-input" rows={7} spellCheck={false} value={payload} onChange={e=>setPayload(e.target.value)} placeholder="粘贴 ads.tool-batch JSON…"/>
    {!payload.trim() ? <div className="bridge-idle">等待粘贴工具请求</div> : <div className="validation-result">
      {valid ? <div className="validation-banner ok"><CheckCircle2 size={15}/>协议与本地策略预检通过 <span>{batch?.operations.length} 个操作</span></div> :
        <div className="validation-banner bad"><ShieldAlert size={15}/>请求未通过预检 <span>不可执行</span></div>}
      {parsed?.issues.map((issue,i)=><div className="issue" key={i}><AlertTriangle size={13}/><b>{issue.code}</b><span>{issue.message}</span></div>)}
      {batch && !projectMatches && <div className="issue"><AlertTriangle size={13}/><b>STALE_PROJECT_CONTEXT</b><span>请求中的项目 ID 或 revision 与当前工作区不一致。请重新复制提示词并让 AI 基于最新上下文生成请求。</span></div>}
      {schedule?.cycle && <div className="issue"><AlertTriangle size={13}/><b>DEPENDENCY_CYCLE</b><span>操作依赖形成循环，无法调度。</span></div>}
      {policy?.decisions.map(decision=><div className="decision" key={decision.operationId}>
        <div><b>{decision.operationId}</b><small>{batch?.operations.find(op=>op.operation_id===decision.operationId)?.tool}</small></div>
        <span className={'risk '+decision.status}>{decision.status==='allowed_read'?'只读':decision.status==='needs_approval'?'需审批':'已阻止'} · {decision.risk}</span>
        <p>{decision.reasons.join(' ')}</p>
      </div>)}
      {valid && <div className="schedule-line">依赖顺序：{schedule?.order.join(' → ')}</div>}
      {valid && proposalOperations.length > 0 && proposalBatchSupported && <button className="proposal-create" disabled={busy} onClick={()=>void createProposals()}>{busy ? '处理中…' : '生成本地文件变更提案'} · {proposalOperations.length} 项</button>}
      {valid && !proposalBatchSupported && <div className="bridge-message">当前宿主阶段只开放文件创建/修改提案。此批次含其他工具请求，尚不会执行；请先单独提交文件提案批次。</div>}
      {bridgeMessage && <div className="bridge-message">{bridgeMessage}</div>}
      {proposals.map(proposal=><div className="proposal-card" key={proposal.id}>
        <div className="proposal-card-head"><b>{proposal.path}</b><span>{proposal.action==='create'?'新建文件':'修改文件'} · {Math.floor(proposal.expiresInSeconds/60)} 分钟内有效</span></div>
        <p>{proposal.reason}</p>
        <pre>{proposal.diffPreview}</pre>
        <button disabled={busy} onClick={()=>void applyProposal(proposal.id)}>在本机确认并写入</button>
      </div>)}
      <div className="bridge-notice">安全边界：当前仅开放经 Diff 预览和本机原生确认的文件创建/修改；不开放删除、终端、构建执行或 MCP。预检通过本身不构成写入授权。</div>
    </div>}
  </section>;
}