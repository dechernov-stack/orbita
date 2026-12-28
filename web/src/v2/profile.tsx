// Профиль миссии проекта (КОНЦЕПЦИЯ-ВЕДУЩИЙ-И-ПРОФИЛИ-МИССИЙ §3.2): класс,
// анализы рода миссии, бюджеты, оси вариантов, роли экспертизы. Экран не
// решает, что у миссии есть, — он спрашивает профиль у сервера.
import { useEffect, useState, type ReactNode } from 'react'
import { вызов } from './api'

export interface ПрофильМиссии {
  mission_class: string | null
  name?: string
  note?: string
  analyses?: { key: string; name: string; gate: string }[]
}

/** Вид бюджета проекта: стандартный или свой из профиля миссии (Э2б). */
export interface ВидБюджета { kind: string; name: string; keys: string[]; from_profile: boolean }

export const видыБюджета = (project: string) =>
  вызов<{ items: ВидБюджета[] }>(`/budget/kinds?project=${encodeURIComponent(project)}`)

export const профильМиссии = (project: string) =>
  вызов<ПрофильМиссии>(`/profile?project=${encodeURIComponent(project)}`)

/** Есть ли у профиля анализ; без класса — есть всё, как прежде. */
export function естьАнализ(профиль: ПрофильМиссии, анализ: string): boolean {
  if (профиль.mission_class === null) return true
  return (профиль.analyses ?? []).some((а) => а.key === анализ)
}

/** Поверхность анализа рода миссии — только если профиль его называет. */
export function ЕслиАнализ({ project, анализ, children }: { project: string; анализ: string; children: ReactNode }) {
  const [профиль, setПрофиль] = useState<ПрофильМиссии | null>(null)
  useEffect(() => {
    let жив = true
    профильМиссии(project).then((п) => { if (жив) setПрофиль(п) }).catch(() => { if (жив) setПрофиль({ mission_class: null }) })
    return () => { жив = false }
  }, [project])
  if (профиль === null || !естьАнализ(профиль, анализ)) return null
  return <>{children}</>
}
