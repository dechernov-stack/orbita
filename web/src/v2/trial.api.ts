// Замер прогона до KDP-B (ЗАДАНИЕ-ЗАМЕР) — вызовы своего экрана: форма ответа
// сервера рядом с адресами. Минуты, проценты и слова считает сервер.
import { вызов } from './api'

export interface Отметка { at: string; kind: 'question' | 'exit' | 'help' | 'silent' | 'note'; scene?: string; text?: string; by: string }
export interface Мера { key: string; label: string; target: string; value: number | null; words: string; ok: boolean | null }
export interface Прогон {
  code: string
  project: string
  path: 'current' | 'guided' | 'guide'
  mission: string
  tester: string
  observer: string
  stage: 'running' | 'paused' | 'finished'
  started_at: string
  finished_at?: string
  active_minutes: number
  active_words: string
  pauses: { from: string; to?: string; reason?: string }[]
  marks: Отметка[]
  counts: Record<Отметка['kind'], number>
  gates: { gate: string; title: string; at: string; minutes: number; words: string }[]
  unchecked_scenes: { scene: string; title: string }[]
  measures: Мера[]
  /** Состояние словами сервера. */
  words: string
}
export interface Прогоны { current: Прогон | null; trials: Прогон[] }
/** База — более ранний путь (нынешний → с ведением → с ведущим), проба — второй. */
export interface Сравнение {
  base: Прогон
  tried: Прогон
  base_label: string
  tried_label: string
  warnings: string[]
  gates: { gate: string; title: string; base: string; tried: string; words: string }[]
  measures: { key: string; label: string; target: string; base: string; tried: string; tried_ok: boolean | null }[]
  headline: string
  speedup_percent: number | null
}

const q = (project: string) => `?project=${encodeURIComponent(project)}`
const пост = (тело: object) => ({ method: 'POST', body: JSON.stringify(тело) })

export const замерApi = {
  прогоны: (project: string) => вызов<Прогоны>(`/trials${q(project)}`),
  начать: (project: string, тело: { path: string; mission: string; tester: string; author: string }) =>
    вызов<Прогон>(`/trials${q(project)}`, пост(тело)),
  отметить: (project: string, код: string, тело: { kind: string; text?: string; scene?: string; author: string }) =>
    вызов<Прогон>(`/trials/${код}/mark${q(project)}`, пост(тело)),
  перерыв: (project: string, код: string, author: string, reason?: string) =>
    вызов<Прогон>(`/trials/${код}/pause${q(project)}`, пост({ author, reason })),
  продолжить: (project: string, код: string, author: string) => вызов<Прогон>(`/trials/${код}/resume${q(project)}`, пост({ author })),
  завершить: (project: string, код: string, author: string) => вызов<Прогон>(`/trials/${код}/finish${q(project)}`, пост({ author })),
  сравнить: (project: string, другой: string) =>
    вызов<Сравнение>(`/trials/compare${q(project)}&other=${encodeURIComponent(другой)}`),
}
