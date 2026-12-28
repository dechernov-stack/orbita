// Экспертиза сервисом foresight (КОНЦЕПЦИЯ-ВЕДУЩИЙ-И-ПРОФИЛИ-МИССИЙ §3.5, Эк).
//
// Запросы проекта: что оценивается, к какой точке, на каком этаже карточка и
// что она говорит. «Перенести» кладёт значение карточки в запись с источником
// «экспертиза»; пока карточку не решили люди, это ещё допущение. Исход —
// когда факт наступил: он уходит в foresight для счёта.
import { useCallback, useEffect, useState } from 'react'
import './bridge.css'
import { экспертизаApi, type ЗапросЭкспертизы } from './expertise.api'

export function ExpertisePanel({ project, автор, onChanged }: { project: string; автор: string; onChanged?: () => void }) {
  const [запросы, setЗапросы] = useState<ЗапросЭкспертизы[]>([])
  const [подключён, setПодключён] = useState(true)
  const [слово, setСлово] = useState<string | null>(null)
  const [отказ, setОтказ] = useState<string | null>(null)
  const [занят, setЗанят] = useState<string | null>(null)
  const [исход, setИсход] = useState<Record<string, { value: string; source: string }>>({})
  const кто = автор || 'руководитель проекта'

  const перечитать = useCallback(() => {
    экспертизаApi.перечень(project)
      .then((о) => { setЗапросы(о.items); setПодключён(о.connected); setСлово(о.note ?? null) })
      .catch(() => setЗапросы([]))
  }, [project])
  useEffect(перечитать, [перечитать])

  if (запросы.length === 0) return null

  const сделать = (код: string, дело: Promise<ЗапросЭкспертизы>, изменилось = false) => {
    setЗанят(код); setОтказ(null)
    дело.then(() => { перечитать(); if (изменилось) onChanged?.() })
      .catch((e) => setОтказ(String(e.message ?? e)))
      .finally(() => setЗанят(null))
  }

  return (
    <div className="v2-panel" data-why="работа" id="v2-expertise">
      <h3>Экспертиза<span className="v2-cnt">{запросы.length}</span></h3>
      {!подключён && слово && <div className="v2-empty__why" data-why="почему-нельзя">{слово}</div>}
      {отказ && <div className="v2-locked">{отказ}</div>}
      <table className="v2-table">
        <thead><tr><th>Запрос</th><th>Что оценивается</th><th>Карточка</th><th>Дальше</th></tr></thead>
        <tbody>
          {запросы.map((з) => {
            const помеха = занят ? 'идёт запрос' : null
            const неОтправлен = з.state === 'draft' || з.state === 'declined'
            const есть = Boolean(з.card) && з.card!.status !== 'declined'
            const и = исход[з.code] ?? { value: '', source: '' }
            const помехаИсхода = помеха ?? (и.value.trim() === '' || и.source.trim() === '' ? 'назовите, что получилось на деле, и откуда это известно' : null)
            return (
              <tr key={з.code}>
                <td>{з.code}<div className="v2-dim">к {з.horizon.gate} · {з.level}</div></td>
                <td>{з.object}: {з.question}</td>
                <td>
                  {з.card ? з.card.summary : <span className="v2-dim">{з.note ?? 'ждёт'}</span>}
                  {з.card?.dissent && <div className="v2-dim">особое мнение: {з.card.dissent}</div>}
                  {з.card?.check_first && <div className="v2-dim">проверить первым: {з.card.check_first}</div>}
                  {з.applied && <div className="v2-dim">перенесено: версия {з.applied.version}</div>}
                </td>
                <td>
                  <div className="v2-form__actions">
                    {неОтправлен && (
                      <button type="button" disabled={Boolean(помеха) || !подключён}
                        title={помеха ?? (подключён ? 'отправить в foresight ещё раз' : 'foresight не подключён: отправлять некуда')}
                        onClick={() => сделать(з.code, экспертизаApi.действие(project, з.code, 'send', кто))}>Отправить</button>
                    )}
                    {!неОтправлен && (
                      <button type="button" disabled={Boolean(помеха)} title={помеха ?? 'спросить foresight о свежей карточке'}
                        onClick={() => сделать(з.code, экспертизаApi.действие(project, з.code, 'refresh', кто))}>Обновить</button>
                    )}
                    <button type="button" disabled={Boolean(помеха) || !есть}
                      title={помеха ?? (есть ? 'перенести значение карточки в запись: источник — экспертиза' : 'карточки ещё нет: переносить нечего')}
                      onClick={() => сделать(з.code, экспертизаApi.действие(project, з.code, 'apply', кто), true)}>Перенести</button>
                  </div>
                  {!з.outcome && з.applied && (
                    <div className="v2-form__actions">
                      <input value={и.value} aria-label="что получилось на деле" placeholder="исход"
                        onChange={(e) => setИсход({ ...исход, [з.code]: { ...и, value: e.target.value } })} />
                      <input value={и.source} aria-label="откуда известен исход" placeholder="источник"
                        onChange={(e) => setИсход({ ...исход, [з.code]: { ...и, source: e.target.value } })} />
                      <button type="button" className="v2-link" disabled={Boolean(помехаИсхода)}
                        title={помехаИсхода ?? 'записать исход: он уйдёт в foresight для счёта экспертов и ролей'}
                        onClick={() => сделать(з.code, экспертизаApi.исход(project, з.code, и.value.trim(), и.source.trim(), кто))}>Исход</button>
                    </div>
                  )}
                  {з.outcome && <div className="v2-dim">исход {з.outcome.date}{з.outcome.sent ? ' · отправлен' : ''}</div>}
                </td>
              </tr>
            )
          })}
        </tbody>
      </table>
    </div>
  )
}
