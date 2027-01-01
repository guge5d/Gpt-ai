const fromHash = new URLSearchParams(location.hash.slice(1)).get('token')
if (fromHash) {
  try { sessionStorage.setItem('studio-token', fromHash) } catch { /* 隐私模式 */ }
  history.replaceState(null, '', location.pathname)
}
let token = fromHash ?? ''
try { token ||= sessionStorage.getItem('studio-token') ?? '' } catch { /* 隐私模式 */ }

export async function api<T>(path: string, body?: unknown, method = body ? 'POST' : 'GET'): Promise<T> {
  const res = await fetch(`/api/${path}`, {
    method,
    headers: { 'x-studio-token': token, ...(body ? { 'content-type': 'application/json' } : {}) },
    body: body ? JSON.stringify(body) : undefined,
  })
  const text = await res.text()
  let data: any = {}
  try { data = JSON.parse(text) } catch { data = { error: text } }
  if (!res.ok) throw new Error(data.error || `请求失败 ${res.status}`)
  return data as T
}

export type Mode = 'patch_only' | 'direct'
export interface Patch { id: string; status: string; source: string; paths: string[]; diff: string }
export interface Audit { at: number; source: string; action: string; approved: boolean; outcome: string }
export interface Project {
  overview: { name: string; files: string[]; truncated: boolean; languages: Record<string, number>; build_systems: string[] }
  mode: Mode
  task: string
  last_result: string | null
  patches: Patch[]
  audit: Audit[]
}
export interface PlannedOp {
  operation_id: string; tool: string; risk: 'safe' | 'write' | 'high'
  summary: string; diff: string | null; error: string | null
}
export interface Plan { plan_id: string; batch_id: string; operations: PlannedOp[] }
