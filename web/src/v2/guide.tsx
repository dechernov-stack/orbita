// Ведущий по методике (КОНЦЕПЦИЯ-ВЕДУЩИЙ-И-ПРОФИЛИ-МИССИЙ §3.3, этап Э3).
//
// Разговор слева, справа — что ведущий предлагает записать: галки, «принять»,
// «отклонить». Принятое ложится той же ручной формой вида и получает
// допущение до ближайшей точки. Что поставить на экспертизу, ведущий только
// называет: решает РП. Где проект, ведущий берёт у сервера («Сейчас»).
import { useCallback, useEffect, useState } from 'react'
import './bridge.css'
import { ведущийApi, type НаЭкспертизу, type Разговор } from './guide.api'
import { экспертизаApi } from './expertise.api'
import { ЧерновикПрофиляПанель } from './profiledraft'

export function GuidePanel({ project, автор, onChanged }: { project: string; автор: string; onChanged?: () => void }) {
  const [разговор, setРазговор] = useState<Разговор | null>(null)
  const [реплика, setРеплика] = useState('')
  const [отмечены, setОтмечены] = useState<string[]>([])
  const [занято, setЗанято] = useState(false)
  const [отказ, setОтказ] = useState<string | null>(null)
  const кто = автор || 'руководитель проекта'

  const открытьПоследний = useCallback(() => {
    ведущийApi.разговоры(project)
      .then((о) => (о.items.length > 0 ? ведущийApi.открыть(project, о.items[0].code).then(setРазговор) : setРазговор(null)))
      .catch(() => setРазговор(null))
  }, [project])
  useEffect(открытьПоследний, [открытьПоследний])

  const ждут = (разговор?.proposals ?? []).filter((п) => п.state === 'pending')
  const выбраны = отмечены.filter((к) => ждут.some((п) => п.key === к))

  const получено = (р: Разговор) => {
    setРазговор(р)
    setОтмечены(р.proposals.filter((п) => п.state === 'pending').map((п) => п.key))
  }
  const сделать = (дело: Promise<Разговор>, изменилось = false) => {
    setЗанято(true); setОтказ(null)
    дело.then((р) => { получено(р); if (изменилось) onChanged?.() })
      .catch((e) => setОтказ(String(e.message ?? e)))
      .finally(() => setЗанято(false))
  }
  const сказать = () => {
    const текст = реплика.trim()
    const ход = (код: string) => ведущийApi.сказать(project, код, текст, кто)
    сделать(разговор ? ход(разговор.code) : ведущийApi.начать(project, кто).then((р) => ход(р.code)))
    setРеплика('')
  }

  const поставить = (э: НаЭкспертизу) => {
    setЗанято(true); setОтказ(null)
    экспертизаApi.поставить(project, { object: э.object, question_class: э.question_class, question: э.question, author: кто })
      .then(() => onChanged?.())
      .catch((e) => setОтказ(String(e.message ?? e)))
      .finally(() => setЗанято(false))
  }

  const помехаСказать = занято ? 'ведущий думает' : реплика.trim() === '' ? 'напишите, что хотите сделать или спросить' : null
  const помехаРешить = занято ? 'идёт запись' : выбраны.length === 0 ? 'отметьте предложения галками' : null

  return (
    <div className="v2-panel" data-why="работа" id="v2-guide">
      <h3>Ведущий по методике</h3>
      {отказ && <div className="v2-locked">{отказ}</div>}
      <div className="v2-guide">
        <div className="v2-guide__talk">
          {(разговор?.turns ?? []).length === 0 && (
            <div className="v2-empty__why">
              Спросите ведущего, что делать дальше, или расскажите о миссии: он поведёт по шагу, где сейчас проект,
              предложит записи и скажет, что стоит поставить на экспертизу.
            </div>
          )}
          {(разговор?.turns ?? []).map((х) => (
            <div key={х.n} className={х.role === 'pm' ? 'v2-guide__pm' : 'v2-guide__guide'}>
              <b>{х.role === 'pm' ? 'Вы' : 'Ведущий'}{х.scene ? ` · сцена ${х.scene}` : ''}</b>
              <div>{х.text}</div>
              {х.note && <div className="v2-dim">{х.note}</div>}
            </div>
          ))}
          <div className="v2-form__actions">
            <textarea value={реплика} rows={3} aria-label="реплика ведущему"
              onChange={(e) => setРеплика(e.target.value)} />
            <button type="button" className="v2-primary" disabled={Boolean(помехаСказать)}
              title={помехаСказать ?? 'один ход разговора: ведущий ответит и предложит записи; цена — по бюджету вызовов проекта'}
              onClick={сказать}>
              {занято ? 'Ведущий думает…' : 'Сказать'}
            </button>
          </div>
        </div>
        <div className="v2-guide__side" data-why="следующий-клик">
          {(разговор?.failed ?? []).map((о) => <div key={о.key} className="v2-locked">{о.key}: {о.error}</div>)}
          {(разговор?.accepted ?? []).map((о) => (
            <div key={о.key} className="v2-dim">{о.key} → {о.record}{о.basis ? ` · ${о.basis}` : ''}</div>
          ))}
          {(разговор?.proposals ?? []).length > 0 && (
            <table className="v2-table">
              <thead><tr><th /><th>Предложение</th><th>Допущения</th><th>Решение</th></tr></thead>
              <tbody>
                {разговор!.proposals.map((п) => (
                  <tr key={п.key}>
                    <td>
                      {п.state === 'pending' && (
                        <input type="checkbox" aria-label={`отметить ${п.title}`} checked={отмечены.includes(п.key)}
                          onChange={(e) => setОтмечены(e.target.checked ? [...отмечены, п.key] : отмечены.filter((к) => к !== п.key))} />
                      )}
                    </td>
                    <td>{п.title}{п.why ? <span className="v2-dim"> · {п.why}</span> : null}</td>
                    <td>{п.assumptions}</td>
                    <td>{п.state === 'accepted' ? `принято → ${п.record ?? ''}` : п.state === 'rejected' ? 'отклонено' : 'ждёт'}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
          {ждут.length > 0 && разговор && (
            <div className="v2-form__actions">
              <button type="button" disabled={Boolean(помехаРешить)}
                title={помехаРешить ?? 'записать отмеченное той же формой, что вручную; значению объявится допущение до ближайшей точки'}
                onClick={() => сделать(ведущийApi.принять(project, разговор.code, выбраны, кто), true)}>
                Принять отмеченное
              </button>
              <button type="button" className="v2-link" disabled={Boolean(помехаРешить)}
                title={помехаРешить ?? 'отклонить отмеченное: в проект не ляжет'}
                onClick={() => сделать(ведущийApi.отклонить(project, разговор.code, выбраны, кто))}>
                отклонить
              </button>
            </div>
          )}
          {(разговор?.expertise ?? []).length > 0 && (
            <div>
              <b>Стоит поставить на экспертизу</b>
              <ul>{разговор!.expertise!.map((э) => (
                <li key={`${э.turn}-${э.object}-${э.question}`}>
                  {э.object}: {э.question}{э.why ? ` — ${э.why}` : ''}{' '}
                  <button type="button" className="v2-link" disabled={занято}
                    title={занято ? 'идёт запись' : 'поставить на экспертизу foresight: решение ваше, ведущий только предложил'}
                    onClick={() => поставить(э)}>поставить</button>
                </li>
              ))}</ul>
            </div>
          )}
          {разговор && (
            <ЧерновикПрофиляПанель key={`${разговор.code}-${разговор.profile_draft?.parts.length ?? 0}`} project={project} разговор={разговор} кто={кто}
              onГотово={(р) => { получено(р); onChanged?.() }} onОтказ={setОтказ} />
          )}
          {(разговор?.refused ?? []).length > 0 && (
            <details>
              <summary className="v2-dim">машина отбила у ведущего: {разговор!.refused!.length}</summary>
              <ul>{разговор!.refused!.map((т) => <li key={т}>{т}</li>)}</ul>
            </details>
          )}
        </div>
      </div>
    </div>
  )
}
