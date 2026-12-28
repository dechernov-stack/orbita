// Замер прогона до KDP-B (ЗАДАНИЕ-ЗАМЕР, пункт 8 карты маршрута).
//
// Полоса в шапке видна, пока идёт прогон: «Не знаю, что делать дальше» —
// одна кнопка, без формы, потому что сам вопрос и есть находка. Прочие
// отметки (выход из интерфейса, обращение к разработчику, отказ без причины)
// просят слов. Панель на мостике заводит прогон, завершает его и сравнивает
// с прогоном другим путём. Время, проценты и слова — сервера.
//
// Этап Э5: третий путь — «с ведущим»; сравниваются любые два разных пути,
// подписи столбцов сравнения — слова сервера.
import { useCallback, useEffect, useState } from 'react'
import './bridge.css'
import { api, type KindSpec } from './api'
import { портфель, type КарточкаПроекта } from './projects.api'
import { замерApi, type Прогон, type Сравнение } from './trial.api'

function useСпецПрогона(): KindSpec | null {
  const [спец, setСпец] = useState<KindSpec | null>(null)
  useEffect(() => { api.kind('trial').then(setСпец).catch(() => setСпец(null)) }, [])
  return спец
}

/** Полоса замера в шапке: только пока прогон не завершён. */
export function TrialStrip({ project, автор, где }: { project: string; автор: string | null; где: string }) {
  const [прогон, setПрогон] = useState<Прогон | null>(null)
  const [отказ, setОтказ] = useState<string | null>(null)
  const [открыта, setОткрыта] = useState(false)
  const [вид, setВид] = useState('exit')
  const [текст, setТекст] = useState('')
  const [занято, setЗанято] = useState(false)
  const спец = useСпецПрогона()
  const кто = автор || 'ведущий испытаний'

  const перечитать = useCallback(() => {
    замерApi.прогоны(project).then((п) => setПрогон(п.current)).catch(() => setПрогон(null))
  }, [project])
  useEffect(() => {
    перечитать()
    // Минуты идут и без действий: полоса перечитывает себя раз в минуту.
    const таймер = window.setInterval(перечитать, 60_000)
    return () => window.clearInterval(таймер)
  }, [перечитать])

  if (!прогон) return null
  const шаг = (что: () => Promise<Прогон>) => {
    setЗанято(true)
    setОтказ(null)
    что().then((п) => { setПрогон(п.stage === 'finished' ? null : п); setТекст(''); setОткрыта(false) })
      .catch((e) => setОтказ(String(e.message ?? e)))
      .finally(() => setЗанято(false))
  }
  const метки = спец?.enum_labels?.['marks.kind'] ?? {}
  const путь = спец?.enum_labels?.path?.[прогон.path] ?? ''
  const прочие = (спец?.enums?.['marks.kind'] ?? []).filter((к) => к !== 'question')

  return (
    <div className="v2-trial" data-why="работа" role="status">
      <span title={`прогон ${прогон.code} · ${путь} · миссия «${прогон.mission}» · проходит ${прогон.tester}`}>
        <b>Замер</b> · {прогон.words}
      </span>
      <span className="v2-chip" title="вопросы «что делать дальше?» — каждый считается дефектом ведения">
        {метки.question ?? 'вопросы'}: {прогон.counts.question}
      </span>
      <button type="button" disabled={занято || прогон.stage !== 'running'}
        title={прогон.stage !== 'running' ? 'прогон на перерыве: сначала продолжите' : `записать вопрос «что делать дальше?» — раздел «${где}»`}
        onClick={() => шаг(() => замерApi.отметить(project, прогон.code, { kind: 'question', scene: где, author: кто }))}>
        Не знаю, что делать дальше
      </button>
      <button type="button" className="v2-link" disabled={занято} onClick={() => setОткрыта((о) => !о)}
        title="выход из интерфейса, обращение к разработчику, отказ без причины, заметка">
        {открыта ? 'скрыть' : 'другая отметка'}
      </button>
      {прогон.stage === 'running' ? (
        <button type="button" className="v2-link" disabled={занято} title="время в перерыве из меры вычитается"
          onClick={() => шаг(() => замерApi.перерыв(project, прогон.code, кто))}>
          перерыв
        </button>
      ) : (
        <button type="button" className="v2-link" disabled={занято} title="время снова идёт"
          onClick={() => шаг(() => замерApi.продолжить(project, прогон.code, кто))}>
          продолжить
        </button>
      )}
      {открыта && (
        <span className="v2-trial__mark">
          <select value={вид} onChange={(e) => setВид(e.target.value)} aria-label="что случилось" title="что случилось">
            {прочие.map((к) => <option key={к} value={к}>{метки[к] ?? к}</option>)}
          </select>
          <input value={текст} onChange={(e) => setТекст(e.target.value)} placeholder="что случилось — словами" aria-label="что случилось словами" />
          <button type="button" disabled={занято || текст.trim().length < 3}
            title={текст.trim().length < 3 ? 'опишите, что случилось: без слов отметку не разобрать' : `записать — раздел «${где}»`}
            onClick={() => шаг(() => замерApi.отметить(project, прогон.code, { kind: вид, text: текст.trim(), scene: где, author: кто }))}>
            Записать
          </button>
        </span>
      )}
      {отказ && <span className="v2-bad">{отказ}</span>}
    </div>
  )
}

/** Панель замера на мостике: завести прогон, завершить, сравнить с другим путём. */
export function TrialPanel({ project, автор }: { project: string; автор: string }) {
  const [прогоны, setПрогоны] = useState<Прогон[]>([])
  const [проекты, setПроекты] = useState<КарточкаПроекта[]>([])
  const [отказ, setОтказ] = useState<string | null>(null)
  const [занято, setЗанято] = useState(false)
  const [путь, setПуть] = useState('guided')
  const [миссия, setМиссия] = useState('')
  const [кто, setКто] = useState('')
  const [другой, setДругой] = useState('')
  const [сравнение, setСравнение] = useState<Сравнение | null>(null)
  const спец = useСпецПрогона()
  const ведущий = автор || 'ведущий испытаний'

  const перечитать = useCallback(() => {
    замерApi.прогоны(project).then((п) => setПрогоны(п.trials)).catch((e) => setОтказ(String(e.message ?? e)))
  }, [project])
  useEffect(перечитать, [перечитать])
  useEffect(() => { портфель().then((п) => setПроекты(п.items.filter((к) => к.code !== project))).catch(() => setПроекты([])) }, [project])

  const шаг = (что: () => Promise<unknown>) => {
    setЗанято(true)
    setОтказ(null)
    что().then(() => перечитать()).catch((e) => setОтказ(String(e.message ?? e))).finally(() => setЗанято(false))
  }
  const идёт = прогоны.find((п) => п.stage !== 'finished')
  const последний = прогоны[0]
  const метки = спец?.enum_labels ?? {}

  return (
    <details className="v2-panel v2-trial__panel" data-why="работа" id="v2-trial">
      <summary><b>Замер прогона</b> — для ведущего испытаний</summary>
      <div className="v2-empty__why">
        Одна миссия проходится дважды разными путями: нынешним, с ведением или с ведущим. Время идёт
        от создания проекта, перерывы вычитаются, точки — по решениям точек.
      </div>
      {отказ && <div className="v2-locked">{отказ}</div>}

      {!идёт && (
        <div className="v2-form">
          <div className="v2-form__row">
            <select value={путь} onChange={(e) => setПуть(e.target.value)} aria-label={спец?.labels?.path ?? 'путь'} title={спец?.notes?.path ?? ''}>
              {(спец?.enums?.path ?? [путь]).map((к) => <option key={к} value={к}>{метки.path?.[к] ?? к}</option>)}
            </select>
            <input value={миссия} onChange={(e) => setМиссия(e.target.value)} placeholder="миссия — так же, как во втором прогоне" aria-label="миссия" />
            <input value={кто} onChange={(e) => setКто(e.target.value)} placeholder="кто проходит — руководитель проекта" aria-label="кто проходит" />
          </div>
          <div className="v2-form__actions">
            <button type="button" disabled={занято || !миссия.trim() || !кто.trim()}
              title={!миссия.trim() || !кто.trim() ? 'назовите миссию и того, кто проходит маршрут' : 'время пойдёт от создания проекта'}
              onClick={() => шаг(() => замерApi.начать(project, { path: путь, mission: миссия.trim(), tester: кто.trim(), author: ведущий })
                .then(() => { setМиссия(''); setКто('') }))}>
              Начать замер
            </button>
          </div>
        </div>
      )}

      {идёт && (
        <div className="v2-form__actions">
          <span>{идёт.code} · {метки.path?.[идёт.path] ?? ''} · {идёт.words}</span>
          <button type="button" disabled={занято} title="меры снимаются в запись: позднейшие правки проекта их не меняют"
            onClick={() => шаг(() => замерApi.завершить(project, идёт.code, ведущий))}>
            Завершить прогон
          </button>
        </div>
      )}

      {последний && <ТаблицаМер п={последний} путь={метки.path?.[последний.path] ?? ''} />}

      {последний && (
        <div className="v2-form__actions">
          <select value={другой} onChange={(e) => setДругой(e.target.value)} aria-label="проект второго прогона" title="проект, где миссию прошли другим путём">
            <option value="">— проект второго прогона —</option>
            {проекты.map((к) => <option key={к.code} value={к.code}>{к.name}</option>)}
          </select>
          <button type="button" disabled={занято || !другой} title={!другой ? 'выберите проект второго прогона' : 'сравнить по последней общей точке'}
            onClick={() => { setОтказ(null); замерApi.сравнить(project, другой).then(setСравнение).catch((e) => { setСравнение(null); setОтказ(String(e.message ?? e)) }) }}>
            Сравнить
          </button>
        </div>
      )}
      {сравнение && <ТаблицаСравнения с={сравнение} />}
    </details>
  )
}

function ТаблицаМер({ п, путь }: { п: Прогон; путь: string }) {
  return (
    <>
      <h4 className="v2-h4">{п.code} · {путь} · {п.mission}</h4>
      <table className="v2-table">
        <thead><tr><th>Мера</th><th>Цель</th><th>Факт</th></tr></thead>
        <tbody>
          {п.measures.map((м) => (
            <tr key={м.key}>
              <td>{м.label}</td>
              <td>{м.target}</td>
              <td className={м.ok === false ? 'v2-bad' : м.ok ? 'v2-ok' : undefined}>{м.words}</td>
            </tr>
          ))}
        </tbody>
      </table>
      {п.gates.length > 0 && <ul className="v2-decision__options">{п.gates.map((т) => <li key={т.gate}>{т.words}</li>)}</ul>}
      {п.unchecked_scenes.length > 0 && (
        <div className="v2-empty__why">Без проверки качества: {п.unchecked_scenes.map((с) => с.title).join(', ')}</div>
      )}
    </>
  )
}

function ТаблицаСравнения({ с }: { с: Сравнение }) {
  return (
    <>
      <h4 className="v2-h4">{с.headline}</h4>
      {с.warnings.map((п) => <div key={п} className="v2-locked">{п}</div>)}
      {с.gates.length > 0 && (
        <table className="v2-table">
          <thead><tr><th>Точка</th><th>{с.base_label}</th><th>{с.tried_label}</th><th>Разница</th></tr></thead>
          <tbody>{с.gates.map((т) => <tr key={т.gate}><td>{т.title}</td><td>{т.base}</td><td>{т.tried}</td><td>{т.words}</td></tr>)}</tbody>
        </table>
      )}
      <table className="v2-table">
        <thead><tr><th>Мера</th><th>Цель</th><th>{с.base_label}</th><th>{с.tried_label}</th></tr></thead>
        <tbody>
          {с.measures.map((м) => (
            <tr key={м.key}>
              <td>{м.label}</td><td>{м.target}</td><td>{м.base}</td>
              <td className={м.tried_ok === false ? 'v2-bad' : м.tried_ok ? 'v2-ok' : undefined}>{м.tried}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </>
  )
}
