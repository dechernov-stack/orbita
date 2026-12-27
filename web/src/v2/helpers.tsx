// Помощник шага (ЗАДАНИЕ-ПОМОЩНИКИ-НА-ШАГАХ, пункт 3 карты маршрута).
//
// Панель на экране сцены: сводка машины (бесплатно), кнопка «Позвать» с ценой
// вызова, предложения галками. Принятое ложится той же записью, что у ручной
// формы, и получает объявленное допущение — оценка модели не факт. Что машина
// отбила у модели, видно поимённо. Сводку, ворота и слова пишет сервер.
import { useCallback, useEffect, useState } from 'react'
import './bridge.css'
import { useАвтор } from './research'
import { помощникиApi, type Помощник, type ПрогонПомощника } from './helpers.api'

export function HelperPanel({ project, scene, onChanged }: { project: string; scene: string; onChanged?: () => void }) {
  const [помощники, setПомощники] = useState<Помощник[]>([])
  const [прогоны, setПрогоны] = useState<Record<string, ПрогонПомощника>>({})
  const [отказ, setОтказ] = useState<string | null>(null)
  const [занят, setЗанят] = useState<string | null>(null)
  const [автор] = useАвтор()

  const перечитать = useCallback(() => {
    помощникиApi.перечень(project, scene).then((о) => setПомощники(о.items)).catch(() => setПомощники([]))
  }, [project, scene])
  useEffect(перечитать, [перечитать])

  if (помощники.length === 0) return null
  const кто = автор || 'руководитель проекта'

  const позвать = (п: Помощник) => {
    setЗанят(п.key)
    setОтказ(null)
    помощникиApi.позвать(project, п.key, scene, кто)
      .then((р) => { setПрогоны({ ...прогоны, [п.key]: р }); перечитать() })
      .catch((e) => setОтказ(String(e.message ?? e)))
      .finally(() => setЗанят(null))
  }

  return (
    <div className="v2-panel" data-why="работа" id="v2-helpers">
      <h3>Помощник шага</h3>
      {отказ && <div className="v2-locked">{отказ}</div>}
      {помощники.map((п) => {
        const прогон = прогоны[п.key] ?? (п.last && п.last.pending > 0 ? п.last : undefined)
        const помеха = занят ? 'помощник уже работает' : п.why_not ?? null
        return (
          <div key={п.key} className="v2-helper">
            <div className="v2-form__actions">
              <b>{п.title}</b>
              <span className="v2-dim">{п.what}</span>
            </div>
            <div className="v2-empty__why">{п.summary}</div>
            <div className="v2-form__actions">
              <button type="button" disabled={Boolean(помеха)} title={помеха ?? `один вызов модели${п.estimate ? `, ${п.estimate.words}` : ''}; повтор на том же срезе — из журнала, бесплатно`}
                onClick={() => позвать(п)}>
                {занят === п.key ? 'помощник думает…' : 'Позвать помощника'}
              </button>
              {п.estimate && <span className="v2-dim">{п.estimate.words}</span>}
              {п.why_not && <span className="v2-dim">{п.why_not}</span>}
            </div>
            {прогон && (
              <ПрогонПанель key={прогон.code} project={project} прогон={прогон} автор={кто}
                onГотово={(р) => { setПрогоны({ ...прогоны, [п.key]: р }); перечитать(); onChanged?.() }} onОтказ={setОтказ} />
            )}
          </div>
        )
      })}
    </div>
  )
}

function ПрогонПанель({ project, прогон, автор, onГотово, onОтказ }: {
  project: string
  прогон: ПрогонПомощника
  автор: string
  onГотово: (р: ПрогонПомощника) => void
  onОтказ: (т: string) => void
}) {
  const ждут = прогон.proposals.filter((п) => п.state === 'pending')
  const [отмечены, setОтмечены] = useState<string[]>(ждут.map((п) => п.key))
  const [занято, setЗанято] = useState(false)

  // Решённое в отметках не участвует: после приёма прогон тот же, а галки остались.
  const выбраны = отмечены.filter((к) => ждут.some((п) => п.key === к))
  const сделать = (как: 'принять' | 'отклонить') => {
    setЗанято(true)
    const вызов = как === 'принять'
      ? помощникиApi.принять(project, прогон.code, выбраны, автор)
      : помощникиApi.отклонить(project, прогон.code, выбраны, автор, '')
    вызов.then(onГотово).catch((e) => onОтказ(String(e.message ?? e))).finally(() => setЗанято(false))
  }
  const помеха = занято ? 'идёт запись' : выбраны.length === 0 ? 'отметьте предложения галками' : null

  return (
    <div className="v2-helper__run" data-why="следующий-клик">
      {прогон.note && <div className="v2-empty__why">{прогон.code}: {прогон.note}</div>}
      {(прогон.failed ?? []).map((о) => <div key={о.key} className="v2-locked">{о.key}: {о.error}</div>)}
      {(прогон.accepted ?? []).map((о) => (
        <div key={о.key} className="v2-dim">{о.key} → {о.record}{о.basis ? ` · ${о.basis}` : ''}</div>
      ))}
      {прогон.proposals.length > 0 && (
        <table className="v2-table">
          <thead><tr><th /><th>Предложение</th><th>Почему</th><th>Допущения</th><th>Решение</th></tr></thead>
          <tbody>
            {прогон.proposals.map((п) => (
              <tr key={п.key}>
                <td>
                  {п.state === 'pending' && (
                    <input type="checkbox" aria-label={`отметить ${п.title}`} checked={отмечены.includes(п.key)}
                      onChange={(e) => setОтмечены(e.target.checked ? [...отмечены, п.key] : отмечены.filter((к) => к !== п.key))} />
                  )}
                </td>
                <td>{п.title}{п.refs && п.refs.length > 0 && <span className="v2-dim"> · из {п.refs.join(', ')}</span>}</td>
                <td>{п.why}</td>
                <td>{п.assumptions}</td>
                <td>{п.state === 'accepted' ? `принято → ${п.record ?? ''}` : п.state === 'rejected' ? 'отклонено' : 'ждёт'}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
      {ждут.length > 0 && (
        <div className="v2-form__actions">
          <button type="button" disabled={Boolean(помеха)} title={помеха ?? 'записать отмеченное той же формой, что вручную; значению объявится допущение до ближайшей точки'}
            onClick={() => сделать('принять')}>
            Принять отмеченное
          </button>
          <button type="button" className="v2-link" disabled={Boolean(помеха)} title={помеха ?? 'отклонить отмеченное: в проект не ляжет'}
            onClick={() => сделать('отклонить')}>
            отклонить
          </button>
        </div>
      )}
      {(прогон.refused ?? []).length > 0 && (
        <details>
          <summary className="v2-dim">машина отбила у модели: {прогон.refused!.length}</summary>
          <ul>{прогон.refused!.map((т) => <li key={т}>{т}</li>)}</ul>
        </details>
      )}
    </div>
  )
}
