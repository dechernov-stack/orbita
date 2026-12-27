// Диспут и Delphi на решениях — вызовы своего экрана (по образцу joint.api.ts):
// форма ответа сервера рядом с адресами.
import { вызов } from './api'

export interface ВариантДиспута { key: string; text: string; ref?: string }
export interface Позиция { role: string; role_name: string; option: string; confidence: number; arguments: string }
export interface Диспут {
  code: string
  subject: string
  type: 'variant' | 'measure' | 'claims' | 'free'
  stage: 'awaiting_run' | 'awaiting_verdict' | 'accepted' | 'rejected'
  author: string
  scene?: string
  source?: string
  options: ВариантДиспута[]
  positions: Позиция[]
  conductor?: { mode: 'farthest' | 'critic'; roles: string[]; option?: string; words: string }
  rebuttal: { role: string; text: string }[]
  synthesis?: {
    recommendation: string; confidence?: number; summary: string; dissent?: string
    signals: string[]; rejected: { option: string; reason: string }[]
  }
  models: string[]
  choice?: string
  verdict_reason?: string
  decision?: string
  decided_by?: string
  decided_at?: string
  /** Состояние словами сервера. */
  words: string
}
export interface Диспуты { variant_available: boolean; variant_refusal?: string; disputes: Диспут[] }

export interface Раунд {
  n: number; count: number; ai_count: number; closed: boolean
  median?: number; q1?: number; q3?: number; values: number[]; comments: string[]
}
export interface Оценка {
  code: string
  question: string
  scale: 'trl' | 'score5' | 'number'
  unit?: string
  target?: string
  field?: string
  stage: 'open' | 'closed'
  applied: boolean
  result: number | null
  mine: number | null
  next: string
  rounds: Раунд[]
}

const q = (project: string) => `?project=${encodeURIComponent(project)}`
const пост = (тело: object) => ({ method: 'POST', body: JSON.stringify(тело) })

export const решенияApi = {
  диспуты: (project: string) => вызов<Диспуты>(`/disputes${q(project)}`),
  завести: (project: string, тело: { subject: string; type: string; options: string[]; author: string }) =>
    вызов<Диспут>(`/disputes${q(project)}`, пост(тело)),
  изВариантов: (project: string, author: string) => вызов<Диспут>(`/disputes/from-variants${q(project)}`, пост({ author })),
  изИсследования: (project: string, task: string, номер: number, author: string) =>
    вызов<Диспут>(`/disputes/from-joint${q(project)}`, пост({ task, q: номер, author })),
  провести: (project: string, code: string, author: string) =>
    вызов<Диспут>(`/disputes/${encodeURIComponent(code)}/run${q(project)}`, пост({ author })),
  ответить: (project: string, code: string, тело: { accept: boolean; reason?: string; choice?: string; author: string }) =>
    вызов<Диспут>(`/disputes/${encodeURIComponent(code)}/decide${q(project)}`, пост(тело)),

  оценки: (project: string, author: string) =>
    вызов<{ delphi: Оценка[] }>(`/delphi${q(project)}&author=${encodeURIComponent(author)}`),
  завестиОценку: (project: string, тело: { question: string; scale: string; unit?: string; target?: string; field?: string; author: string }) =>
    вызов<Оценка>(`/delphi${q(project)}`, пост(тело)),
  оценить: (project: string, code: string, тело: { value: string; comment?: string; author: string }) =>
    вызов<Оценка>(`/delphi/${encodeURIComponent(code)}/estimate${q(project)}`, пост(тело)),
  ролиИИ: (project: string, code: string, author: string) =>
    вызов<Оценка>(`/delphi/${encodeURIComponent(code)}/lenses${q(project)}`, пост({ author })),
  закрыть: (project: string, code: string, author: string) =>
    вызов<Оценка>(`/delphi/${encodeURIComponent(code)}/close${q(project)}`, пост({ author })),
  перенести: (project: string, code: string, author: string) =>
    вызов<Оценка>(`/delphi/${encodeURIComponent(code)}/apply${q(project)}`, пост({ author })),
}
