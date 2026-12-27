// Совместное исследование — вызовы своего экрана (по образцу bridge.api.ts):
// форма ответа сервера рядом с адресами.
import { вызов } from './api'

export interface Покрытие { q: number; claims: number; sourced: number; not_found: boolean }
export interface Ответ {
  code: string; executor: string; company: string; mode: 'live' | 'carried'; model?: string
  material: string; sourced_total: number; at: string; coverage: Покрытие[]
}
export interface Вопрос { q: number; text: string; covered: boolean; companies: string[]; not_found_by: string[] }
export interface Совместное {
  task: string
  covered_percent: number
  last_growth_percent: number | null
  enough: boolean
  signal: string
  next: string[]
  models: string[]
  questions: Вопрос[]
  answers: Ответ[]
}

const путь = (project: string, task: string, хвост: string) =>
  `/research/${encodeURIComponent(task)}/${хвост}?project=${encodeURIComponent(project)}`

export const совместноеApi = {
  вид: (project: string, task: string) => вызов<Совместное>(путь(project, task, 'joint')),
  спросить: (project: string, task: string, model: string, author: string) =>
    вызов<Совместное>(путь(project, task, 'answers/run'), { method: 'POST', body: JSON.stringify({ model, author }) }),
  принести: (project: string, task: string, тело: { executor: string; company: string; text: string; author: string }) =>
    вызов<Совместное>(путь(project, task, 'answers'), { method: 'POST', body: JSON.stringify(тело) }),
  промптUrl: (project: string, task: string) => `/api/v2${путь(project, task, 'joint/prompt.md')}`,
  изКачества: (project: string, scene: string, question: string, author: string) =>
    вызов<{ task: string }>(`/research/from-quality?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ scene, question, author }) }),
}

