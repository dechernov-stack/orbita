// Вариант концепции по осям профиля миссии (КОНЦЕПЦИЯ-ВЕДУЩИЙ-И-ПРОФИЛИ-МИССИЙ
// §3.2, этап Э2). В чём варианты различаются, говорит сервер из профиля
// проекта: у группировки — строй, у полигона лунохода — грунт, достоверность,
// площадь. Сверку осей, перечней и единиц делает маршрут вариантов.
import { useEffect, useState } from 'react'
import { api, вызов } from './api'

export interface ОсьВарианта {
  axis: string
  name: string
  unit: string
  values?: string[]
}

export interface ОсиВарианта {
  from_profile: boolean
  mission_class?: string
  axes: ОсьВарианта[]
}

/** Орбитальные оси — у них своя форма строя (ЛВУ у ССО вместо наклонения). */
const ОРБИТА = ['pattern', 'altitude', 'inclination', 'planes', 'per_plane']

export const осиВарианта = (project: string) =>
  вызов<ОсиВарианта>(`/variants/axes?project=${encodeURIComponent(project)}`)

export function орбитальные(оси: ОсиВарианта): boolean {
  const ключи = оси.axes.map((о) => о.axis)
  return ключи.length === ОРБИТА.length && ОРБИТА.every((к) => ключи.includes(к))
}

/** Оси проекта; null — читаю. */
export function useОсиВарианта(project: string): ОсиВарианта | null {
  const [оси, setОси] = useState<ОсиВарианта | null>(null)
  useEffect(() => {
    let жив = true
    осиВарианта(project).then((о) => { if (жив) setОси(о) }).catch(() => { if (жив) setОси({ from_profile: false, axes: [] }) })
    return () => { жив = false }
  }, [project])
  return оси
}

/** Форма варианта по осям профиля: поле на ось, выбор — у оси с перечнем. */
export function ФормаПоОсям({ project, оси, onЗаведён }: {
  project: string
  оси: ОсиВарианта
  onЗаведён: () => void
}) {
  const [имя, setИмя] = useState('')
  const [значения, setЗначения] = useState<Record<string, string>>({})
  const [показатель, setПоказатель] = useState({ key: '', value: '' })
  const [занято, setЗанято] = useState(false)
  const [отказ, setОтказ] = useState<string | null>(null)

  const пустые = оси.axes.filter((о) => (значения[о.axis] ?? '').trim() === '')
  const готов = имя.trim() !== '' && пустые.length === 0

  const завести = () => {
    setЗанято(true); setОтказ(null)
    const тело: Record<string, unknown> = {
      name: имя.trim(), working: true, author: 'инженер',
      parameters: оси.axes.map((о) => ({
        axis: о.axis,
        value: о.values && о.values.length > 0 ? значения[о.axis] : Number(значения[о.axis]),
      })),
    }
    if (показатель.key.trim() && показатель.value.trim()) {
      тело.metrics = [{ key: показатель.key.trim(), value: Number(показатель.value) }]
    }
    api.addVariant(project, тело)
      .then(() => { setИмя(''); setЗначения({}); setПоказатель({ key: '', value: '' }); onЗаведён() })
      .catch((e) => setОтказ(String(e.message ?? e)))
      .finally(() => setЗанято(false))
  }

  return (
    <div className="v2-form">
      {отказ && <div className="v2-locked">{отказ}</div>}
      <div className="v2-form v2-form--row">
        <label>Имя варианта
          <input value={имя} aria-label="имя варианта концепции" onChange={(e) => setИмя(e.target.value)} />
        </label>
      </div>
      <div className="v2-form v2-form--row">
        {оси.axes.map((о) => (
          <label key={о.axis}>{о.name}{о.unit && о.unit !== '1' ? `, ${о.unit}` : ''}
            {о.values && о.values.length > 0 ? (
              <select value={значения[о.axis] ?? ''} aria-label={о.name}
                onChange={(e) => setЗначения({ ...значения, [о.axis]: e.target.value })}>
                <option value="">—</option>
                {о.values.map((в) => <option key={в} value={в}>{в}</option>)}
              </select>
            ) : (
              <input value={значения[о.axis] ?? ''} inputMode="decimal" aria-label={о.name}
                onChange={(e) => setЗначения({ ...значения, [о.axis]: e.target.value })} />
            )}
          </label>
        ))}
      </div>
      <div className="v2-form v2-form--row">
        <label title="показатель нужен сравнению вариантов, документу — нет">показатель (если есть)
          <input value={показатель.key} aria-label="ключ показателя варианта"
            onChange={(e) => setПоказатель({ ...показатель, key: e.target.value })} />
        </label>
        <label>значение
          <input value={показатель.value} inputMode="decimal" aria-label="значение показателя варианта"
            onChange={(e) => setПоказатель({ ...показатель, value: e.target.value })} />
        </label>
        <button type="button" className="v2-primary" disabled={занято || !готов}
          title={готов
            ? 'записать вариант концепции'
            : `вариант описывается осями профиля миссии: имя и ${пустые.map((о) => о.name).join(', ') || 'все оси'}`}
          onClick={завести}>
          {занято ? 'Завожу…' : 'Завести вариант'}
        </button>
      </div>
      {!готов && (
        <div className="v2-empty__why" data-why="почему-нельзя">
          Нажать нельзя, пока не названы имя и значения всех осей профиля миссии
          {оси.mission_class ? ` (${оси.mission_class})` : ''}: вариант описывается тем, чем он отличается от других.
        </div>
      )}
    </div>
  )
}
