// Ведущий по методике (Э3) — вызовы своего экрана: форма ответа сервера рядом
// с адресами. Контекст хода, ворота и слова пишет сервер.
import { вызов } from './api'

export interface ХодВедущего {
  n: number
  role: 'pm' | 'guide'
  text: string
  scene?: string
  at?: string
  note?: string
}
export interface ПредложениеВедущего {
  key: string
  turn: number
  title: string
  target_kind: string
  body: Record<string, unknown>
  why?: string
  assumptions?: string
  refs?: string[]
  state: 'pending' | 'accepted' | 'rejected'
  record?: string
}
export interface НаЭкспертизу {
  turn: number
  object: string
  question_class: string
  question: string
  why?: string
}
export interface Разговор {
  code: string
  author: string
  scene?: string
  turns: ХодВедущего[]
  proposals: ПредложениеВедущего[]
  expertise?: НаЭкспертизу[]
  refused?: string[]
  profile_draft?: ЧерновикПрофиля
  pending: number
  accepted?: { key: string; record: string; basis: string }[]
  failed?: { key: string; error: string }[]
}
export interface ЧастьПрофиля {
  key: string
  part: 'context' | 'trade_space' | 'analyses' | 'budgets' | 'expertise' | 'references'
    | 'composition' | 'work' | 'interfaces' | 'architecture' | 'models'
  words: string
  assumptions?: string
  state: 'pending' | 'accepted' | 'rejected'
}
export interface ЧерновикПрофиля { name: string; match?: string; note?: string; parts: ЧастьПрофиля[] }

export interface КраткоРазговор { code: string; author: string; scene: string; turns: number; pending: number; last: string }

const q = (project: string) => `?project=${encodeURIComponent(project)}`
const пост = (тело: object) => ({ method: 'POST', body: JSON.stringify(тело) })

export const ведущийApi = {
  разговоры: (project: string) => вызов<{ items: КраткоРазговор[] }>(`/guide/sessions${q(project)}`),
  открыть: (project: string, code: string) => вызов<Разговор>(`/guide/sessions/${code}${q(project)}`),
  начать: (project: string, author: string) => вызов<Разговор>(`/guide/sessions${q(project)}`, пост({ author })),
  сказать: (project: string, code: string, text: string, author: string) =>
    вызов<Разговор>(`/guide/sessions/${code}/say${q(project)}`, пост({ text, author })),
  принять: (project: string, code: string, keys: string[], author: string) =>
    вызов<Разговор>(`/guide/sessions/${code}/accept${q(project)}`, пост({ keys, author })),
  отклонить: (project: string, code: string, keys: string[], author: string) =>
    вызов<Разговор>(`/guide/sessions/${code}/reject${q(project)}`, пост({ keys, author, reason: '' })),
  собратьПрофиль: (project: string, code: string, author: string) =>
    вызов<Разговор>(`/guide/sessions/${code}/profile${q(project)}`, пост({ author })),
  принятьПрофиль: (project: string, code: string, keys: string[], author: string, replace: boolean) =>
    вызов<Разговор>(`/guide/sessions/${code}/profile/accept${q(project)}`, пост({ keys, author, replace })),
  отклонитьПрофиль: (project: string, code: string, keys: string[], author: string) =>
    вызов<Разговор>(`/guide/sessions/${code}/profile/reject${q(project)}`, пост({ keys, author })),
}
