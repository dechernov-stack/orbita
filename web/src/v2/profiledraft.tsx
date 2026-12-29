// Черновик профиля новой миссии (КОНЦЕПЦИЯ-ВЕДУЩИЙ-И-ПРОФИЛИ-МИССИЙ §3.4, Э4).
//
// Ведущий составляет профиль по частям: что за миссия, оси вариантов, анализы,
// бюджеты, роли экспертизы, аналоги. Машина отбила то, что не прошло; РП
// принимает части галками — и проект идёт по своему профилю. Заменить класс
// библиотеки профилем проекта можно только явно: это смена рода миссии.
import { useState } from 'react'
import { ведущийApi, type Разговор } from './guide.api'

const ЧАСТИ: Record<string, string> = {
  context: 'что за миссия', trade_space: 'оси вариантов', analyses: 'анализы рода миссии',
  budgets: 'бюджеты', expertise: 'роли экспертизы', references: 'аналоги',
  composition: 'каркас состава', work: 'каркас работ', interfaces: 'каркас стыков', architecture: 'каркас архитектуры', models: 'набор моделей',
}

export function ЧерновикПрофиляПанель({ project, разговор, кто, onГотово, onОтказ }: {
  project: string
  разговор: Разговор
  кто: string
  onГотово: (р: Разговор) => void
  onОтказ: (т: string) => void
}) {
  const черновик = разговор.profile_draft
  const ждут = (черновик?.parts ?? []).filter((ч) => ч.state === 'pending')
  const [отмечены, setОтмечены] = useState<string[]>(ждут.map((ч) => ч.key))
  const [заменить, setЗаменить] = useState(false)
  const [занято, setЗанято] = useState(false)
  const выбраны = отмечены.filter((к) => ждут.some((ч) => ч.key === к))

  const сделать = (дело: Promise<Разговор>) => {
    setЗанято(true)
    дело.then(onГотово).catch((e) => onОтказ(String(e.message ?? e))).finally(() => setЗанято(false))
  }
  const собрать = () => сделать(ведущийApi.собратьПрофиль(project, разговор.code, кто))
  const помехаСобрать = занято ? 'ведущий собирает профиль' : null
  const помехаРешить = занято ? 'идёт запись' : выбраны.length === 0 ? 'отметьте части профиля галками' : null

  return (
    <div className="v2-helper__run" data-why="следующий-клик">
      <div className="v2-form__actions">
        <button type="button" disabled={Boolean(помехаСобрать)}
          title={помехаСобрать ?? 'ведущий составит профиль рода миссии из замысла, сторон, нужд и целей: оси вариантов, анализы, бюджеты, роли, аналоги'}
          onClick={собрать}>
          {занято ? 'Собираю профиль…' : черновик ? 'Собрать профиль заново' : 'Собрать профиль миссии'}
        </button>
        {черновик?.note && <span className="v2-dim">{черновик.note}</span>}
      </div>
      {черновик && черновик.parts.length > 0 && (
        <>
          <table className="v2-table">
            <thead><tr><th /><th>Часть профиля</th><th>Что предложено</th><th>Решение</th></tr></thead>
            <tbody>
              {черновик.parts.map((ч) => (
                <tr key={ч.key}>
                  <td>
                    {ч.state === 'pending' && (
                      <input type="checkbox" aria-label={`отметить: ${ЧАСТИ[ч.part]}`} checked={отмечены.includes(ч.key)}
                        onChange={(e) => setОтмечены(e.target.checked ? [...отмечены, ч.key] : отмечены.filter((к) => к !== ч.key))} />
                    )}
                  </td>
                  <td>{ЧАСТИ[ч.part]}</td>
                  <td>{ч.words}</td>
                  <td>{ч.state === 'accepted' ? 'принято' : ч.state === 'rejected' ? 'отклонено' : 'ждёт'}</td>
                </tr>
              ))}
            </tbody>
          </table>
          {ждут.length > 0 && (
            <div className="v2-form__actions">
              <label className="v2-check">
                <input type="checkbox" checked={заменить} aria-label="заменить класс библиотеки профилем проекта"
                  onChange={(e) => setЗаменить(e.target.checked)} />
                заменить класс библиотеки профилем проекта
              </label>
              <button type="button" disabled={Boolean(помехаРешить)}
                title={помехаРешить ?? 'принять отмеченные части в профиль проекта: оси, анализы и роли сразу заработают'}
                onClick={() => сделать(ведущийApi.принятьПрофиль(project, разговор.code, выбраны, кто, заменить))}>
                Принять в профиль
              </button>
              <button type="button" className="v2-link" disabled={Boolean(помехаРешить)}
                title={помехаРешить ?? 'отклонить отмеченные части'}
                onClick={() => сделать(ведущийApi.отклонитьПрофиль(project, разговор.code, выбраны, кто))}>
                отклонить
              </button>
            </div>
          )}
        </>
      )}
    </div>
  )
}
