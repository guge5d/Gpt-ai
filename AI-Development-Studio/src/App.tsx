import { useEffect, useState } from 'react';
import { invoke } from '@tauri-apps/api/core';
import BridgeConsole from './components/BridgeConsole';
import FileSaveApproval from './components/FileSaveApproval';
import Editor from '@monaco-editor/react';
import { Activity, Bot, Braces, ChevronDown, Code2, Command, FileCode2, FolderOpen, GitBranch, LockKeyhole, MessageSquareText, Plus, Search, ShieldCheck, Sparkles, Terminal, Workflow } from 'lucide-react';

type Mode = 'API 自动' | '人工中转' | '纯手动';
type HostStatus = { host: string; version: string; projectAttached: boolean; filesystemReady: boolean; fileWriteReady: boolean; processExecutionReady: boolean; projectId: string | null; revision: number };
type ProjectEntry = { path: string; name: string; kind: 'file' | 'directory' };
type ProjectSummary = { name: string; projectId: string; revision: number };
type ProjectTree = { entries: ProjectEntry[]; truncated: boolean };
type ProjectFile = { content: string; sha256: string };
const languageForPath = (path: string) => { const ext = path.split('.').pop()?.toLowerCase(); return ({ html:'HTML', htm:'HTML', css:'CSS', js:'JavaScript', jsx:'JavaScript', ts:'JavaScript', tsx:'JavaScript', php:'PHP', cpp:'C++', cc:'C++', c:'C++', h:'C++', hpp:'C++', cs:'C#', rs:'Rust', java:'Java', lua:'Lua' } as Record<string,string>)[ext ?? ''] ?? 'JavaScript'; };
const languages = ['HTML', 'CSS', 'JavaScript', 'PHP', 'C++', 'C#', 'Rust', 'Java', 'Lua'];
const monacoLanguages: Record<string,string> = { HTML:'html', CSS:'css', JavaScript:'javascript', PHP:'php', 'C++':'cpp', 'C#':'csharp', Rust:'rust', Java:'java', Lua:'lua' };
const sample = [
  '// AI Development Studio · workspace preview',
  '// The editor will be connected to the local project host.',
  '',
  'type WritePolicy = "original" | "workspace-copy" | "patch-only";',
  '',
  'interface ApprovalRequest {',
  '  id: string;',
  '  operation: "create" | "update" | "delete" | "command";',
  '  path?: string;',
  '  risk: "low" | "medium" | "high";',
  '  approved: boolean;',
  '  diffHash: string;',
  '  approvedDiffHash: string;',
  '}',
  '',
  'const policy: WritePolicy = "patch-only";',
  '',
  'export function canApply(request: ApprovalRequest): boolean {',
  '  return request.approved && request.diffHash === request.approvedDiffHash;',
  '}',
].join('\n');

export default function App() {
  const [mode, setMode] = useState<Mode>('人工中转');
  const [hostStatus, setHostStatus] = useState<HostStatus | null>(null);
  const [projectName, setProjectName] = useState('Untitled Project');
  const [files, setFiles] = useState<ProjectEntry[]>([]);
  const [treeTruncated, setTreeTruncated] = useState(false);
  const [activeFile, setActiveFile] = useState('');
  const [activeFileHash, setActiveFileHash] = useState('');
  const [fileFilter, setFileFilter] = useState('');
  const [hostError, setHostError] = useState('');
  const [workspaceSession, setWorkspaceSession] = useState(0);
  const [language, setLanguage] = useState('JavaScript');
  const [code, setCode] = useState(sample);
  const [loadedCode, setLoadedCode] = useState(sample);
  const [prompt, setPrompt] = useState('请先理解当前项目结构，提出实现计划。未经审批不要写入文件或执行命令。');
  const [showLanguages, setShowLanguages] = useState(false);
  const [showApproval, setShowApproval] = useState(true);
  useEffect(() => {
    let active = true;
    invoke<HostStatus>('get_host_status').then(status => { if (active) setHostStatus(status); })
      .catch(() => { if (active) setHostStatus(null); });
    return () => { active = false; };
  }, []);
  const openProject = async () => {
    try {
      const selected = await invoke<ProjectSummary | null>('select_project_root');
      if (!selected) return;
      setProjectName(selected.name); setFiles([]); setTreeTruncated(false); setActiveFile(''); setActiveFileHash(''); setFileFilter(''); setCode(sample); setLoadedCode(sample); setLanguage('JavaScript'); setHostError('');
      setWorkspaceSession(value => value + 1);
      setHostStatus(await invoke<HostStatus>('get_host_status'));
      const tree = await invoke<ProjectTree>('list_project_files');
      setFiles(tree.entries); setTreeTruncated(tree.truncated);
    } catch (error) { setHostError(String(error)); }
  };
  const openFile = async (path: string) => {
    if (!path) return;
    try {
      const value = await invoke<ProjectFile>('read_project_file', { relativePath: path });
      setCode(value.content); setLoadedCode(value.content); setActiveFile(path); setActiveFileHash(value.sha256); setLanguage(languageForPath(path)); setHostError('');
    } catch (error) { setHostError(String(error)); }
  };
  return <main className="shell">
    <aside className="sidebar">
      <div className="brand"><div className="brand-icon"><Braces size={19}/></div><div><b>DEV STUDIO</b><small>AI DEVELOPMENT WORKSPACE</small></div></div>
      <button className="project" onClick={openProject}><FolderOpen size={16}/><span><b>My Workspace</b><small>{hostStatus?.projectAttached ? projectName : '未连接项目'}</small></span><ChevronDown size={14}/></button>
      <div className="nav-caption">WORKSPACE</div>
      <button className="nav active"><Code2/>代码工作区</button><button className="nav"><Bot/>AI 工作台</button><button className="nav"><Workflow/>任务与执行流</button><button className="nav"><ShieldCheck/>审批中心 <i>2</i></button>
      <div className="nav-caption">DEVELOPMENT</div>
      <button className="nav"><Terminal/>终端与构建</button><button className="nav"><GitBranch/>Git 变更</button><button className="nav"><Activity/>运行与诊断</button>
      <div className="nav-caption">INTEGRATIONS</div>
      <button className="nav"><Command/>MCP 工具注册</button><button className="nav"><LockKeyhole/>权限与安全策略</button>
      <div className="sidebar-bottom"><div className="connection"><span/>{hostStatus?.projectAttached ? '项目已打开 · 审批保护读写' : hostStatus ? '桌面宿主已连接 · 等待项目' : '本地工作站待连接'}</div><div className="profile"><div className="avatar">AI</div><div><b>Developer</b><small>安全模式已启用</small></div></div></div>
    </aside>
    <section className="main">
      <header className="topbar"><div>Workspace <span>/</span> <b>{projectName}</b><em><GitBranch size={12}/> main</em></div><div className="top-right"><label><ShieldCheck size={14}/>审批保护开启</label><button><Search size={17}/></button><div className="avatar">G</div></div></header>
      <div className="content">
        <section className="hero"><div><div className="eyebrow"><Sparkles size={13}/> AI-NATIVE DEVELOPMENT ENVIRONMENT</div><h1>Build with intelligence<span>.</span></h1><p>让 AI 理解工程，让工作站守住边界。每一次写入都先审查和确认；快照恢复与完整审计仍在开发中。</p></div><button className="primary" onClick={openProject}><Plus size={16}/>打开项目</button></section>
        <section className="stats"><article><small>SUPPORTED LANGUAGES</small><b>09</b><label>语言专属工具链策略</label></article><article><small>AI EXECUTION MODES</small><b>03</b><label>API · 人工中转 · 手动</label></article><article><small>WRITE POLICY</small><b className="medium">审批优先</b><label>默认不直接改动原项目</label></article><article><small>MCP STATUS</small><b className="medium muted">未连接</b><label>等待注册工具服务</label></article></section>
        <section className="work-grid">
          <article className="panel editor"><div className="panel-head"><div><FileCode2 size={16}/>编辑器 <span className="file-tag">{activeFile || "playground.ts"}</span></div><div className="head-actions"><button onClick={()=>setShowLanguages(!showLanguages)}>{language}<ChevronDown size={13}/></button><button><Search size={15}/></button></div></div>
            {showLanguages&&<div className="language-menu">{languages.map(item=><button key={item} onClick={()=>{setLanguage(item);setShowLanguages(false)}}>{item}</button>)}</div>}
            {files.length > 0 && <div className="file-picker"><span><FolderOpen size={13}/>{files.filter(file=>file.kind==='file').length} 个可读文件{treeTruncated ? ' · 列表已截断' : ''} · 最多显示 300 项</span><input aria-label="筛选项目文件" value={fileFilter} onChange={event=>setFileFilter(event.target.value)} placeholder="筛选文件路径…"/><select value={activeFile} onChange={event=>void openFile(event.target.value)}><option value="">选择项目文件…</option>{files.filter(file=>file.kind==='file' && file.path.toLowerCase().includes(fileFilter.toLowerCase())).slice(0,300).map(file=><option key={file.path} value={file.path}>{file.path}</option>)}</select></div>}
            {hostError && <div className="host-error">{hostError}</div>}
            <div className="monaco-wrap"><Editor height="360px" theme="vs-dark" language={monacoLanguages[language] ?? 'plaintext'} value={code} onChange={value=>setCode(value ?? '')} options={{ minimap:{enabled:false}, fontSize:12, lineHeight:21, padding:{top:14,bottom:14}, scrollBeyondLastLine:false, automaticLayout:true, roundedSelection:false, wordWrap:'on', tabSize:2, renderLineHighlight:'gutter', overviewRulerBorder:false, scrollbar:{verticalScrollbarSize:8,horizontalScrollbarSize:8} }} /></div><div className="editor-foot"><span>◉ {activeFile ? '项目文件已打开' : '本地编辑缓冲区'}</span><span>UTF-8　 Spaces: 2　 {language}　{code.split('\n').length} lines</span></div>
            {activeFile && code !== loadedCode && <FileSaveApproval key={activeFile} path={activeFile} content={code} diskHash={activeFileHash} projectId={hostStatus?.projectId ?? ''} revision={hostStatus?.revision ?? 0} onSaved={async (content, sha256) => { setCode(content); setLoadedCode(content); setActiveFileHash(sha256); const tree = await invoke<ProjectTree>('list_project_files'); setFiles(tree.entries); setTreeTruncated(tree.truncated); setHostStatus(await invoke<HostStatus>('get_host_status')); }} />}

          </article>
          <article className="panel assistant"><div className="panel-head"><div><Bot size={17}/>AI 工作台</div><small>PREVIEW</small></div>
            <div className="mode-tabs">{(['API 自动','人工中转','纯手动'] as Mode[]).map(item=><button key={item} className={mode===item?'chosen':''} onClick={()=>setMode(item)}>{item}</button>)}</div>
            <div className="ai-intro"><div className="ai-icon"><Sparkles size={18}/></div><div><b>{mode}模式</b><p>{mode==='人工中转'?'由你把提示词交给外部 AI，再将工具请求带回工作站。':mode==='API 自动'?'连接模型 API，由工作站编排任务并执行审批流程。':'使用编辑器、终端和项目工具手动完成开发。'}</p></div></div>
            <label className="field-label">给 AI 的任务指令</label><textarea rows={4} value={prompt} onChange={e=>setPrompt(e.target.value)}/>
            <div className="actions"><button className="secondary" onClick={()=>navigator.clipboard?.writeText(prompt)}><MessageSquareText size={14}/>复制提示词</button><button className="primary small" onClick={()=>setPrompt(prompt+'\n\n请输出符合工作站工具协议的 JSON 请求，不要直接输出 shell 脚本。')}><Sparkles size={14}/>生成工具请求规范</button></div>
            <BridgeConsole key={workspaceSession} prompt={prompt} projectName={projectName} projectId={hostStatus?.projectId ?? ''} revision={hostStatus?.revision ?? 0} activeFile={activeFile} activeFileHash={activeFileHash} code={code} files={files.filter(file => file.kind === 'file').map(file => file.path)} onApplied={async (path, content, sha256) => { if (path === activeFile) { setCode(content); setLoadedCode(content); setActiveFileHash(sha256); } const tree = await invoke<ProjectTree>('list_project_files'); setFiles(tree.entries); setTreeTruncated(tree.truncated); setHostStatus(await invoke<HostStatus>('get_host_status')); }} />
          </article>
        </section>
        {showApproval&&<section className="approval panel"><div className="approval-icon"><ShieldCheck size={18}/></div><div><b>写入审批保护已就绪</b><p>AI 请求不会直接修改项目。工作站将在执行前展示文件 Diff、目标路径、风险等级与影响范围。</p></div><div className="policy"><small>默认策略</small><b>审批后写入</b></div><button className="close" onClick={()=>setShowApproval(false)}>×</button></section>}
        <section className="bottom-grid"><article className="panel"><div className="panel-head"><div><Workflow size={16}/>最近任务</div><button className="link">查看全部 →</button></div><div className="empty"><Activity size={20}/><b>还没有执行记录</b><span>连接项目后，AI 任务、审批和构建记录会显示在这里。</span></div></article><article className="panel"><div className="panel-head"><div><LockKeyhole size={16}/>安全检查</div><small className="safe">保护已开启</small></div><div className="checks">{[['工具白名单与参数校验','已接入'],['路径穿越与敏感文件防护','已接入'],['Diff 审批与写入前快照','部分完成']].map(([name,status])=><div key={name}><ShieldCheck size={14}/>{name}<b>{status}</b></div>)}</div></article></section>
        <footer>AI DEVELOPMENT STUDIO　·　FOUNDATION 0.1　·　LOCAL-FIRST, APPROVAL-FIRST</footer>
      </div>
    </section>
  </main>;
}