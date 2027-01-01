import { lazy, Suspense, useCallback, useEffect, useRef, useState } from 'react'
import { api, type Mode, type Project } from './api'
import { Bridge } from './Bridge'
import { Diff } from './Diff'

const Editor = lazy(() => import('./Editor'))
type Pane = 'files' | 'editor' | 'bridge'
type Tab = 'bridge' | 'patches' | 'audit'
interface Open { path: string; content: string; saved: string; hash: string }

const STATUS: Record<string, string> = { proposed: '待应用', applying: '写入中断', applied: '已应用', rolled_back: '已回滚' }

export function App() {
  const [project, setProject] = useState<Project | null>(null)
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const [open, setOpen] = useState<Open | null>(null)
  const [selected, setSelected] = useState<Set<string>>(new Set())
  const [pane, setPane] = useState<Pane>('bridge')
  const [tab, setTab] = useState<Tab>('bridge')
  const [filter, setFilter] = useState('')
  const [modeEpoch, setModeEpoch] = useState(0)

  const openRef = useRef(open)
  openRef.current = open

  const reload = useCallback(async () => setProject(await api<Project>('project')), [])
  const run = useCallback(async (f: () => Promise<void>) => {
    setBusy(true)
    setError('')
    try { await f() } catch (e) { setError((e as Error).message) } finally { setBusy(false) }
  }, [])
  useEffect(() => { run(reload) }, [run, reload])

  const dirty = !!open && open.content !== open.saved
  const load = async (path: string) => {
    const f = await api<{ content: string; hash: string }>(`file?path=${encodeURIComponent(path)}`)
    setOpen({ path, content: f.content, saved: f.content, hash: f.hash })
  }
  const openFile = (path: string) => {
    if (dirty && !confirm('当前文件有未保存的修改，放弃吗？')) return
    run(async () => { await load(path); setPane('editor') })
  }
  const save = () => open && run(async () => {
    const { path, content, hash } = open
    const r = await api<{ hash: string }>('file', { path, content, base_hash: hash }, 'PUT')
    setOpen(o => o && o.path === path ? { ...o, saved: content, hash: r.hash } : o)
    await reload()
  })
  // 补丁或批次改动文件后，刷新未被编辑过的当前文件
  const changed = async () => {
    await reload()
    // 执行可能耗时很久：以当前编辑器状态为准，绝不覆盖期间的输入
    const path = openRef.current?.path
    if (!path) return
    const f = await api<{ content: string; hash: string }>(`file?path=${encodeURIComponent(path)}`).catch(() => null)
    setOpen(o => !o || o.path !== path || o.content !== o.saved ? o
      : f ? { path, content: f.content, saved: f.content, hash: f.hash } : null)
  }
  const patchAction = (id: string, action: string) =>
    run(async () => { await api(`patches/${id}/${action}`, undefined, 'POST'); await changed() })
  const setMode = (mode: Mode) => {
    if (mode === 'direct' && !confirm('允许 AI 在你逐项审批后直接修改原项目文件？')) return
    run(async () => { await api('mode', { mode }); setModeEpoch(n => n + 1); await reload() })
  }
  const toggleFile = (path: string) => {
    const next = new Set(selected)
    if (!next.delete(path)) next.add(path)
    setSelected(next)
  }

  if (!project) return <div className="empty">{error || '加载中…'}</div>
  const { overview } = project

  return (
    <div className="app" data-pane={pane}>
      <header>
        <strong>{overview.name}</strong>
        <span className="langs">{Object.keys(overview.languages).join(' · ')}</span>
        <select value={project.mode} onChange={e => setMode(e.target.value as Mode)} aria-label="AI 写入模式">
          <option value="patch_only">仅生成补丁</option>
          <option value="direct">审批后直接修改</option>
        </select>
        <button onClick={() => run(changed)}>刷新</button>
      </header>
      {error && <div className="banner" onClick={() => setError('')}>{error}</div>}

      <aside>
        <input value={filter} onChange={e => setFilter(e.target.value)} placeholder="筛选文件" />
        <ul>
          {overview.files.filter(f => f.toLowerCase().includes(filter.toLowerCase())).map(f => (
            <li key={f} className={open?.path === f ? 'active' : ''}>
              <input type="checkbox" checked={selected.has(f)} onChange={() => toggleFile(f)} aria-label={`附带 ${f}`} />
              <button onClick={() => openFile(f)}>{f}</button>
            </li>
          ))}
        </ul>
        {overview.truncated && <small>文件过多，清单已截断</small>}
      </aside>

      <main>
        {open ? (
          <>
            <div className="filebar">
              <span>{open.path}{dirty && ' ●'}</span>
              <button onClick={save} disabled={!dirty || busy}>保存</button>
            </div>
            <Suspense fallback={<div className="empty">编辑器加载中…</div>}>
              <Editor path={open.path} value={open.content} onSave={save}
                onChange={content => setOpen(o => o && { ...o, content })} />
            </Suspense>
          </>
        ) : <div className="empty">从文件列表打开一个文件</div>}
      </main>

      <section>
        <nav className="tabs">
          {([['bridge', '人工中转'], ['patches', `补丁 ${project.patches.length}`], ['audit', '审计']] as const).map(([id, name]) => (
            <button key={id} className={tab === id ? 'active' : ''} onClick={() => setTab(id)}>{name}</button>
          ))}
        </nav>
        {/* 保持挂载，切换标签不丢失已粘贴内容 */}
        <div hidden={tab !== 'bridge'}>
          <Bridge modeEpoch={modeEpoch} project={project} selected={selected} run={run} busy={busy} onChanged={changed} />
        </div>
        {tab === 'patches' && project.patches.map(p => (
          <div key={p.id} className="op">
            <label><code>{p.paths.join(', ')}</code><em>{STATUS[p.status]}</em></label>
            <small>{p.id} · {p.source}</small>
            <details><summary>Diff</summary><Diff text={p.diff} /></details>
            {p.status === 'proposed' && <button onClick={() => patchAction(p.id, 'apply')} disabled={busy}>应用</button>}
            {(p.status === 'applied' || p.status === 'applying') && <button onClick={() => patchAction(p.id, 'rollback')} disabled={busy}>回滚</button>}
          </div>
        ))}
        {tab === 'audit' && project.audit.map((a, i) => (
          <div key={i} className="log">
            <small>{new Date(a.at * 1000).toLocaleString()} · {a.source}{a.approved ? ' · 已批准' : ''}</small>
            <code>{a.action}</code> <em>{a.outcome}</em>
          </div>
        ))}
      </section>

      <nav className="mobile-nav">
        {([['files', '文件'], ['editor', '编辑器'], ['bridge', 'AI']] as const).map(([id, name]) => (
          <button key={id} className={pane === id ? 'active' : ''} onClick={() => setPane(id)}>{name}</button>
        ))}
      </nav>
    </div>
  )
}
