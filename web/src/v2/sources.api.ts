// Источники значений (ЗАДАНИЕ-ИСТОЧНИК-РУЧНОГО-ВВОДА) — вызовы своего экрана:
// форма ответа сервера рядом с адресами. Состояния и их подписи — сервера.
import { вызов } from './api'

export interface Основание {
  code: string
  target: string
  target_kind: string
  target_version: number
  way: 'document' | 'expert' | 'assumption'
  material?: string
  anchor?: string
  quote?: string
  expert?: string
  role?: string
  statement?: string
  confirmed_at?: string
  owner?: string
  confirm_by?: string
  validation?: string
  author: string
  at: string
  words: string
}
export interface СтрокаИсточника {
  code: string
  kind: string
  kind_title: string
  name: string
  version: number
  state: string
  state_title: string
  stale: boolean
  basis?: Основание
  words: string
}
export interface Реестр {
  counts: Record<string, number>
  total: number
  ungrounded: number
  words: string
  states: { key: string; title: string; count: number }[]
  materials: { code: string; title: string }[]
  gates: { key: string; title: string }[]
  items: СтрокаИсточника[]
}
export interface ТелоИсточника {
  target: string
  way: string
  author: string
  material?: string
  anchor?: string
  quote?: string
  expert?: string
  role?: string
  statement?: string
  owner?: string
  confirm_by?: string
  validation?: string
}

const q = (project: string) => `?project=${encodeURIComponent(project)}`
const пост = (тело: object) => ({ method: 'POST', body: JSON.stringify(тело) })

export const источникиApi = {
  реестр: (project: string) => вызов<Реестр>(`/sources${q(project)}`),
  указать: (project: string, тело: ТелоИсточника) => вызов<Основание>(`/sources${q(project)}`, пост(тело)),
  ждутМеня: (project: string, login: string) =>
    вызов<{ items: Основание[] }>(`/sources/pending${q(project)}&login=${encodeURIComponent(login)}`),
  подтвердить: (project: string, код: string, author: string) =>
    вызов<Основание>(`/sources/${код}/confirm${q(project)}`, пост({ author })),
}
