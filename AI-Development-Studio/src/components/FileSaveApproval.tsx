import { useState } from 'react';
import { invoke } from '@tauri-apps/api/core';
import { Save, ShieldCheck } from 'lucide-react';
import './file-save-approval.css';

type Proposal = { id: string; path: string; action: 'create' | 'update'; reason: string; diffPreview: string; expiresInSeconds: number };
type ProjectFile = { content: string; sha256: string };
type Props = { path: string; content: string; diskHash: string; projectId: string; revision: number; onSaved: (content: string, sha256: string) => void };

async function hashText(value: string): Promise<string> {
  const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(value));
  return Array.from(new Uint8Array(digest), byte => byte.toString(16).padStart(2, '0')).join('');
}

export default function FileSaveApproval({ path, content, diskHash, projectId, revision, onSaved }: Props) {
  const [proposal, setProposal] = useState<Proposal | null>(null);
  const [proposalBufferHash, setProposalBufferHash] = useState('');
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState('');
  const createProposal = async () => {
    setBusy(true);
    try {
      const bufferHash = await hashText(content);
      const preview = await invoke<Proposal>('propose_file_write', {
        relativePath: path, expectedAction: 'update', expectedHash: diskHash,
        expectedProjectId: projectId, expectedRevision: revision,
        content, reason: '用户在 Monaco 编辑器中手动修改并请求保存。',
      });
      setProposal(preview); setProposalBufferHash(bufferHash);
      setMessage('已生成 Diff 提案，文件尚未写入。');
    } catch (error) { setMessage('无法生成保存提案：' + String(error)); }
    finally { setBusy(false); }
  };
  const approve = async () => {
    if (!proposal) return;
    setBusy(true);
    try {
      if (await hashText(content) !== proposalBufferHash) throw new Error('编辑器内容在提案生成后又发生变化，请重新生成 Diff。');
      const result = await invoke<{path:string;snapshotId:string|null}>('apply_file_proposal', { proposalId: proposal.id });
      const saved = await invoke<ProjectFile>('read_project_file', { relativePath: result.path });
      onSaved(saved.content, saved.sha256);
      setProposal(null); setMessage('已保存 ' + result.path + (result.snapshotId ? '；写入前快照已保存。' : '。'));
    } catch (error) { setMessage('未完成保存：' + String(error)); }
    finally { setBusy(false); }
  };
  if (!path || !diskHash || content.length === 0) return null;
  return <div className="file-save-approval">
    <div className="save-row">
      <span>{content.length > 0 ? '编辑器缓冲区' : '空文件'} · {content === '' ? '0' : content.split('\n').length} 行</span>
      {!proposal && <button disabled={busy || !projectId} onClick={()=>void createProposal()}><Save size={13}/>提出保存</button>}
    </div>
    {proposal && <div className="save-proposal">
      <div className="save-proposal-title"><ShieldCheck size={14}/><b>{proposal.path}</b><span>10 分钟内有效</span></div>
      <pre>{proposal.diffPreview}</pre>
      <div className="save-proposal-actions"><button className="cancel" disabled={busy} onClick={()=>{setProposal(null);setMessage('已放弃当前提案；项目文件未改变。');}}>放弃提案</button><button disabled={busy} onClick={()=>void approve()}>{busy?'处理中…':'本机确认并保存'}</button></div>
    </div>}
    {message && <div className="save-message">{message}</div>}
  </div>;
}
