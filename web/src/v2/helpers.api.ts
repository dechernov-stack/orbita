// Помощники на шагах (ЗАДАНИЕ-ПОМОЩНИКИ-НА-ШАГАХ) — вызовы своего экрана:
// форма ответа сервера рядом с адресами. Сводку, ворота и слова пишет сервер.
import { вызов } from './api'

export interface ПредложениеПомощника {
  key: string
  title: string
  target_kind: string
  body: Record<string, unknown>
  why?: string
  assumptions?: string
  refs?: string[]
  state: 'pending' | 'accepted' | 'rejected'
  record?: string
  reason?: string
  by?: string
}
export interface ПрогонПомощника {
  code: string
  helper: string
  title: string
  scene: string
  author: string
  summary?: string
  note?: string
  proposals: ПредложениеПомощника[]
  refused?: string[]
  pending: number
  accepted_count: number
  accepted?: { key: string; record: string; basis: string }[]
  failed?: { key: string; error: string }[]
}
export interface Помощник {
  key: string
  title: string
  what: string
  kind: string
  summary: string
  ready: boolean
  why_not?: string
  estimate?: { usd: number | null; words: string }
  last?: ПрогонПомощника
}

const q = (project: string) => `?project=${encodeURIComponent(project)}`
const пост = (тело: object) => ({ method: 'POST', body: JSON.stringify(тело) })

export const помощникиApi = {
  перечень: (project: string, scene: string) =>
    вызов<{ items: Помощник[] }>(`/helpers${q(project)}&scene=${encodeURIComponent(scene)}`),
  позвать: (project: string, key: string, scene: string, author: string) =>
    вызов<ПрогонПомощника>(`/helpers/${key}/run${q(project)}`, пост({ scene, author })),
  принять: (project: string, code: string, keys: string[], author: string) =>
    вызов<ПрогонПомощника>(`/helpers/runs/${code}/accept${q(project)}`, пост({ keys, author })),
  отклонить: (project: string, code: string, keys: string[], author: string, reason: string) =>
    вызов<ПрогонПомощника>(`/helpers/runs/${code}/reject${q(project)}`, пост({ keys, author, reason })),
}
