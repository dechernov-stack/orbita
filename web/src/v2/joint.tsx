// Совместное исследование (ЗАДАНИЕ-СОВМЕСТНОЕ-ИССЛЕДОВАНИЕ): на вопросы одной
// задачи отвечают исполнители разных компаний — система спрашивает модели
// сама (живой вызов через бюджет) или человек приносит ответ ассистента в
// чате, Deep Research, специалиста. Покрытие двумя компаниями, сигнал
// «хватит» и что делать дальше считает сервер; здесь они только названы.
import { useCallback, useEffect, useState } from 'react'
import './bridge.css'
import { совместноеApi, type Совместное } from './joint.api'
import { решенияApi } from './decisions.api'

export function JointPanel({ project, task, автор, onChanged }: {
  project: string
  task: string
  автор: string
  onChanged?: () => void
}) {
  const [вид, setВид] = useState<Совместное | null>(null)
  const [отказ, setОтказ] = useState<string | null>(null)
  const [занято, setЗанято] = useState(false)
  const [модель, setМодель] = useState('')
  const [исполнитель, setИсполнитель] = useState('')
  const [компания, setКомпания] = useState('')
  const [текст, setТекст] = useState('')
  const [сверка, setСверка] = useState<string | null>(null)

  const перечитать = useCallback(() => {
    совместноеApi.вид(project, task).then(setВид).catch((e) => setОтказ(String(e.message ?? e)))
  }, [project, task])
  useEffect(перечитать, [перечитать])

  const шаг = (что: () => Promise<Совместное>) => {
    setЗанято(true)
    setОтказ(null)
    что().then((в) => { setВид(в); onChanged?.() })
      .catch((e) => setОтказ(String(e.message ?? e)))
      .finally(() => setЗанято(false))
  }
  const безАвтора = !автор.trim()
  // Две компании ответили на вопрос — их утверждения сверяет диспут: роли
  // займут позиции, секретарь сведёт, решение — на мостике.
  const сверить = (номер: number) => {
    setЗанято(true)
    setОтказ(null)
    решенияApi.изИсследования(project, task, номер, автор)
      .then((д) => решенияApi.провести(project, д.code, автор))
      .then((д) => setСверка(`${д.code}: ${д.words} — ответ на мостике, панель «Решения»`))
      .catch((e) => setОтказ(String(e.message ?? e)))
      .finally(() => setЗанято(false))
  }

  return (
    <div className="v2-joint" data-why="работа">
      <h4 className="v2-h4">
        Совместное исследование
        {вид && <span className="v2-cnt"> покрыто двумя компаниями {вид.covered_percent} %</span>}
      </h4>
      {отказ && <div className="v2-locked">{отказ}</div>}
      {вид && (
        <>
          <div className={вид.enough ? 'v2-ok' : 'v2-note-line'}>{вид.signal}</div>
          {вид.next.map((н, i) => <div key={i} className="v2-empty__why">{н}</div>)}

          <table className="v2-joint__table">
            <thead><tr><th>Вопрос</th><th>Ответили со ссылкой</th><th>«Не найдено»</th></tr></thead>
            <tbody>
              {вид.questions.map((в) => (
                <tr key={в.q}>
                  <td><b>Q-{в.q}</b> {в.text}</td>
                  <td className={в.covered ? 'v2-ok' : ''}>
                    {в.companies.join(', ') || '—'}
                    {в.covered && (
                      <>
                        {' '}
                        <button type="button" className="v2-link" disabled={занято || безАвтора}
                          title="сверить утверждения компаний: диспут ролей, два живых вызова ИИ через бюджет"
                          onClick={() => сверить(в.q)}>сверить</button>
                      </>
                    )}
                  </td>
                  <td>{в.not_found_by.join(', ') || '—'}</td>
                </tr>
              ))}
            </tbody>
          </table>

          {сверка && <div className="v2-ok">{сверка}</div>}
          {вид.answers.length > 0 && (
            <div className="v2-empty__why">
              Ответы: {вид.answers.map((о) => `${о.executor} (${о.company}${о.mode === 'live' ? ', спросила система' : ''}) — со ссылкой ${о.sourced_total}`).join(' · ')}
            </div>
          )}

          <div className="v2-form__actions">
            {вид.models.length > 0 && (
              <>
                <select value={модель} onChange={(e) => setМодель(e.target.value)} title="модель стенда: система спросит её сама">
                  <option value="">модель…</option>
                  {вид.models.map((м) => <option key={м} value={м}>{м}</option>)}
                </select>
                <button type="button" disabled={занято || безАвтора || !модель}
                  title={безАвтора ? 'назовите себя: спрашивает человек' : 'живой вызов ИИ через бюджет проекта'}
                  onClick={() => шаг(() => совместноеApi.спросить(project, task, модель, автор))}>
                  {занято ? 'спрашиваю…' : 'Спросить модель'}
                </button>
              </>
            )}
            <a className="v2-link" href={совместноеApi.промптUrl(project, task)}
              title="промпт с форматом ответа: отдайте его ассистенту в чате или Deep Research">Промпт для ассистента</a>
          </div>

          <div className="v2-form">
            <div className="v2-form__row">
              <input placeholder="кто ответил: ChatGPT, Kimi, Петров…" value={исполнитель} onChange={(e) => setИсполнитель(e.target.value)} />
              <input placeholder="компания: openai, moonshot, наш отдел…" value={компания} onChange={(e) => setКомпания(e.target.value)} />
            </div>
            <textarea rows={5} placeholder="ответ целиком: разделы ## Q-1 …, маркеры [1], раздел «Источники»"
              value={текст} onChange={(e) => setТекст(e.target.value)} />
            <div className="v2-form__actions">
              <button type="button" disabled={занято || безАвтора || !исполнитель.trim() || !компания.trim() || !текст.trim()}
                title={безАвтора ? 'назовите себя: ответ вносит человек' : 'ответ ляжет материалом «сомнительно» и войдёт в покрытие'}
                onClick={() => шаг(() => совместноеApi.принести(project, task, { executor: исполнитель.trim(), company: компания.trim(), text: текст, author: автор })
                  .then((в) => { setТекст(''); return в }))}>
                Принести ответ
              </button>
            </div>
          </div>
        </>
      )}
    </div>
  )
}
