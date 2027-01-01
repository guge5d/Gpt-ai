import * as monaco from 'monaco-editor'
import EditorWorker from 'monaco-editor/editor/editor.worker?worker'
import { useEffect, useRef } from 'react'

// 目前只提供语法高亮与基础编辑；语言服务（LSP）在后续阶段接入
self.MonacoEnvironment = { getWorker: () => new EditorWorker() }

const LANGUAGES: Record<string, string> = {
  html: 'html', htm: 'html', css: 'css', js: 'javascript', mjs: 'javascript', cjs: 'javascript',
  jsx: 'javascript', ts: 'typescript', tsx: 'typescript', php: 'php', rs: 'rust', java: 'java',
  c: 'cpp', h: 'cpp', cpp: 'cpp', cc: 'cpp', hpp: 'cpp', cs: 'csharp', lua: 'lua', json: 'json',
  md: 'markdown', xml: 'xml', yml: 'yaml', yaml: 'yaml', py: 'python', kt: 'kotlin', sh: 'shell',
}

interface Props { path: string; value: string; onChange: (v: string) => void; onSave: () => void }

export default function Editor({ path, value, onChange, onSave }: Props) {
  const host = useRef<HTMLDivElement>(null)
  const editor = useRef<monaco.editor.IStandaloneCodeEditor | null>(null)
  const handlers = useRef({ onChange, onSave })
  handlers.current = { onChange, onSave }

  useEffect(() => {
    const e = monaco.editor.create(host.current!, {
      theme: 'vs-dark', automaticLayout: true, minimap: { enabled: false }, fontSize: 13,
      scrollBeyondLastLine: false,
    })
    e.onDidChangeModelContent(() => handlers.current.onChange(e.getValue()))
    e.addCommand(monaco.KeyMod.CtrlCmd | monaco.KeyCode.KeyS, () => handlers.current.onSave())
    editor.current = e
    return () => { e.getModel()?.dispose(); e.dispose() }
  }, [])

  useEffect(() => {
    const e = editor.current!
    const language = LANGUAGES[path.split('.').pop()!.toLowerCase()] ?? 'plaintext'
    const old = e.getModel()
    e.setModel(monaco.editor.createModel(value, language))
    old?.dispose()
    // 仅在切换文件时重建
  }, [path])

  useEffect(() => {
    const e = editor.current!
    if (e.getValue() !== value) e.setValue(value)
  }, [value])

  return <div className="monaco" ref={host} />
}
