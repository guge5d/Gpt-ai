import { useEffect, useState } from 'react'
import { api, type Plan, type Project } from './api'
import { Diff } from './Diff'

interface Props {
  modeEpoch: number
  project: Project
  selected: Set<string>
  run: (f: () => Promise<void>) => Promise<void>
  busy: boolean
  onChanged: () => Promise<void>
}

const RISK = { safe: '安全', write: '写入', high: '高风险' }

export function CopyButton({ text, label }: { text: string; label: string }) {
  const [state, setState] = useState('')
  const copy = async () => {
    try {
      await navigator.clipboard.writeText(text)
      setState('已复制')
    } catch {
      setState('复制失败，请手动全选')
    }
    setTimeout(() => setState(''), 2000)
  }
  return <button className="primary" onClick={copy}>{state || label}</button>
}

export function Bridge({ modeEpoch, project, selected, run, busy, onChanged }: Props) {
  const [task, setTask] = useState(project.task)
  const [prompt, setPrompt] = useState('')
  const [response, setResponse] = useState('')
  const [plan, setPlan] = useState<Plan | null>(null)
  const [approved, setApproved] = useState<Set<string>>(new Set())
  const [result, setResult] = useState(project.last_result ?? '')

  // 权限模式变化后旧审批作废
  useEffect(() => { setPlan(null) }, [modeEpoch])

  const generate = () => run(async () => {
    const r = await api<{ prompt: string }>('prompt', { task, files: [...selected] })
    setPrompt(r.prompt)
    await onChanged()
  })
  const check = () => run(async () => {
    setPlan(null)
    setApproved(new Set())
    setPlan(await api<Plan>('plan', { response }))
  })
  const execute = () => run(async () => {
    const r = await api<{ result: string }>('execute', { plan_id: plan!.plan_id, approved: [...approved] })
    setResult(r.result)
    setPlan(null)
    setResponse('')
    await onChanged()
  })
  const toggle = (id: string) => {
    const next = new Set(approved)
    if (!next.delete(id)) next.add(id)
    setApproved(next)
  }

  return (
    <div className="bridge">
      <h3>1 · 任务</h3>
      <textarea rows={3} value={task} onChange={e => setTask(e.target.value)} placeholder="描述你要做的开发任务" />
      <small>附带文件 {selected.size} 个（在文件列表里勾选）</small>
      <button onClick={generate} disabled={busy || !task.trim()}>生成提示词</button>
      {prompt && (
        <>
          <textarea rows={5} readOnly value={prompt} />
          <CopyButton text={prompt} label="复制提示词" />
        </>
      )}

      <h3>2 · 粘贴 AI 回复</h3>
      <textarea rows={6} value={response} onChange={e => { setResponse(e.target.value); setPlan(null) }} placeholder="把外部 AI 的整段回复贴到这里" />
      <button onClick={check} disabled={busy || !response.trim()}>解析并校验</button>

      {plan && (
        <>
          <h3>3 · 审批（批次 {plan.batch_id}）</h3>
          {plan.operations.map(op => (
            <div key={op.operation_id} className={`op ${op.risk}`}>
              <label>
                {op.error ? <span>✕</span> : op.risk === 'safe' ? <span>✓</span> : (
                  <input type="checkbox" checked={approved.has(op.operation_id)} onChange={() => toggle(op.operation_id)} />
                )}
                <code>{op.summary}</code>
                <em>{RISK[op.risk]}</em>
              </label>
              {op.error && <p className="error">{op.error}</p>}
              {op.diff && <details open={op.risk !== 'safe'}><summary>变更预览</summary><Diff text={op.diff} /></details>}
              {!op.error && /^(build|test)\.run$/.test(op.tool) && (
                <p className="warn">会以你的系统权限运行项目代码，没有沙箱。请确认项目和本次改动可信。</p>
              )}
            </div>
          ))}
          <button className="primary" onClick={execute} disabled={busy}>
            {busy ? '执行中…' : `执行（已批准 ${approved.size} 项，未勾选的写操作会拒绝）`}
          </button>
        </>
      )}

      {result && (
        <>
          <h3>4 · 结果交还给 AI</h3>
          <textarea rows={8} readOnly value={result} />
          <CopyButton text={result} label="复制执行结果" />
        </>
      )}
    </div>
  )
}
