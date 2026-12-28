// Экспертиза сервисом foresight (Эк) — вызовы своего экрана. Слова карточки,
// метку и роли пишет сервер.
import { вызов } from './api'

export interface ЗапросЭкспертизы {
  code: string
  object: string
  object_kind: string
  question_class: string
  question: string
  horizon: { gate: string; date?: string }
  level: 'L0' | 'L1' | 'L2'
  floor: number
  state: string
  note?: string
  card?: { version: number; status: string; summary: string; dissent?: string; check_first?: string; cost_usd?: number }
  applied?: { field: string; version: number; by: string; at: string }
  outcome?: { source: string; date: string; sent: boolean }
}

const q = (project: string) => `?project=${encodeURIComponent(project)}`
const пост = (тело: object) => ({ method: 'POST', body: JSON.stringify(тело) })

export const экспертизаApi = {
  перечень: (project: string) => вызов<{ connected: boolean; note?: string; items: ЗапросЭкспертизы[] }>(`/expertise${q(project)}`),
  поставить: (project: string, тело: { object: string; question_class: string; question: string; unit?: string; criterion?: string; author: string }) =>
    вызов<ЗапросЭкспертизы>(`/expertise${q(project)}`, пост(тело)),
  действие: (project: string, code: string, что: 'send' | 'refresh' | 'apply', author: string) =>
    вызов<ЗапросЭкспертизы>(`/expertise/${code}/${что}${q(project)}`, пост({ author })),
  исход: (project: string, code: string, value: string, source: string, author: string) =>
    вызов<ЗапросЭкспертизы>(`/expertise/${code}/outcome${q(project)}`, пост({ value, source, author })),
}
