// Решения на мостике (ЗАДАНИЕ-ДИСПУТ-И-DELPHI): диспут и оценки Delphi.
//
// Диспут: роли занимают позиции, ведущий даёт слово двум самым далёким
// ставкам (или критику, если все согласны), секретарь сводит — руководителю
// остаётся ответить «да» или «нет, потому что…». Delphi: специалисты
// оценивают раундами, чужие оценки скрыты до закрытия раунда. Ведущего,
// медиану, разброс и сходимость считает сервер; здесь они только показаны.
import { useCallback, useEffect, useState } from 'react'
import './bridge.css'
import { api, type KindSpec } from './api'
import { решенияApi, type Диспут, type Диспуты, type Оценка } from './decisions.api'

export function DecisionsPanel({ project, автор, фокус }: {
  project: string
  автор: string
  /** Код диспута или оценки, в который привёл следующий шаг. */
  фокус?: string | null
}) {
  const [диспуты, setДиспуты] = useState<Диспуты | null>(null)
  const [оценки, setОценки] = useState<Оценка[]>([])
  const [спец, setСпец] = useState<KindSpec | null>(null)
  const [отказ, setОтказ] = useState<string | null>(null)
  const [занято, setЗанято] = useState<string | null>(null)
  const [предмет, setПредмет] = useState('')
  const [варианты, setВарианты] = useState('')
  const [вопрос, setВопрос] = useState('')
  const [шкала, setШкала] = useState('trl')
  const [единица, setЕдиница] = useState('')
  const [запись, setЗапись] = useState('')
  const [поле, setПоле] = useState('')

  const кто = автор || 'руководитель проекта'
  const перечитать = useCallback(() => {
    решенияApi.диспуты(project).then(setДиспуты).catch((e) => setОтказ(String(e.message ?? e)))
    решенияApi.оценки(project, кто).then((о) => setОценки(о.delphi)).catch(() => setОценки([]))
  }, [project, кто])
  useEffect(перечитать, [перечитать])
  useEffect(() => { api.kind('delphi').then(setСпец).catch(() => setСпец(null)) }, [])
  useEffect(() => {
    if (фокус) document.getElementById(`v2-decision-${фокус}`)?.scrollIntoView({ block: 'center' })
  }, [фокус, диспуты, оценки])

  const шаг = (метка: string, что: () => Promise<unknown>) => {
    setЗанято(метка)
    setОтказ(null)
    что().then(() => перечитать())
      .catch((e) => setОтказ(String(e.message ?? e)))
      .finally(() => setЗанято(null))
  }
  // Завести и сразу провести: два запроса — повтор после подтверждения
  // бюджета не заводит второй диспут.
  const завестиИПровести = (завести: () => Promise<Диспут>) =>
    шаг('завожу', () => завести().then((д) => решенияApi.провести(project, д.code, кто)))

  return (
    <div className="v2-panel" data-why="работа" id="v2-decisions">
      <h3>Решения: диспут и оценки</h3>
      {отказ && <div className="v2-locked">{отказ}</div>}

      {диспуты && (
        <div className="v2-form__actions">
          <button type="button" disabled={занято !== null || !диспуты.variant_available}
            title={диспуты.variant_refusal ?? 'роли займут позиции по вариантам построения, секретарь сведёт; два живых вызова ИИ через бюджет'}
            onClick={() => завестиИПровести(() => решенияApi.изВариантов(project, кто))}>
            Диспут: базовый вариант
          </button>
          {диспуты.variant_refusal && <span className="v2-empty__why">{диспуты.variant_refusal}</span>}
        </div>
      )}

      <details className="v2-decision__new">
        <summary>Свой вопрос в диспут</summary>
        <div className="v2-form">
          <input placeholder="что решаем: «точность навигации 10 м или 50 м»" value={предмет} onChange={(e) => setПредмет(e.target.value)} />
          <textarea rows={3} placeholder="варианты — по одному в строке, не меньше двух" value={варианты} onChange={(e) => setВарианты(e.target.value)} />
          <div className="v2-form__actions">
            <button type="button" disabled={занято !== null || !предмет.trim() || варианты.split('\n').filter((с) => с.trim()).length < 2}
              title="два живых вызова ИИ через бюджет: позиции ролей и сводка"
              onClick={() => завестиИПровести(() => решенияApi.завести(project, {
                subject: предмет.trim(), type: 'free', options: варианты.split('\n').map((с) => с.trim()).filter(Boolean), author: кто,
              }).then((д) => { setПредмет(''); setВарианты(''); return д }))}>
              Завести и провести
            </button>
          </div>
        </div>
      </details>

      {диспуты?.disputes.map((д) => (
        <КарточкаДиспута key={д.code} д={д} project={project} кто={кто} занято={занято} шаг={шаг} выделен={фокус === д.code} />
      ))}

      <h4 className="v2-h4">Оценки специалистов (Delphi)</h4>
      <div className="v2-empty__why">
        TRL, риск, ROM: каждый оценивает сам, чужие оценки скрыты до закрытия раунда; сервер считает медиану и разброс.
      </div>
      <details className="v2-decision__new">
        <summary>Новая оценка</summary>
        <div className="v2-form">
          <input placeholder="что оцениваем: «TRL электрореактивного двигателя»" value={вопрос} onChange={(e) => setВопрос(e.target.value)} />
          <div className="v2-form__row">
            <select value={шкала} onChange={(e) => setШкала(e.target.value)} title={спец?.labels?.scale ?? ''}>
              {(спец?.enums?.scale ?? [шкала]).map((к) => <option key={к} value={к}>{спец?.enum_labels?.scale?.[к] ?? к}</option>)}
            </select>
            {шкала === 'number' && <input placeholder="единица: млн руб, кг, мес" value={единица} onChange={(e) => setЕдиница(e.target.value)} />}
            <input placeholder="код записи для итога (необязательно)" value={запись} onChange={(e) => setЗапись(e.target.value)} />
            {запись.trim() && <input placeholder="поле записи: trl_current" value={поле} onChange={(e) => setПоле(e.target.value)} />}
          </div>
          <div className="v2-form__actions">
            <button type="button" disabled={занято !== null || !вопрос.trim()}
              title={вопрос.trim() ? 'оценку увидят участники; каждый оценивает сам' : 'назовите, что оцениваем'}
              onClick={() => шаг('оценка', () => решенияApi.завестиОценку(project, {
                question: вопрос.trim(), scale: шкала, unit: единица.trim() || undefined,
                target: запись.trim() || undefined, field: поле.trim() || undefined, author: кто,
              }).then(() => { setВопрос(''); setЕдиница(''); setЗапись(''); setПоле('') }))}>
              Завести оценку
            </button>
          </div>
        </div>
      </details>
      {оценки.map((о) => (
        <КарточкаОценки key={о.code} о={о} project={project} кто={кто} занято={занято} шаг={шаг} выделен={фокус === о.code}
          шкала={спец?.enum_labels?.scale?.[о.scale] ?? о.scale} />
      ))}
    </div>
  )
}

function КарточкаДиспута({ д, project, кто, занято, шаг, выделен }: {
  д: Диспут; project: string; кто: string; занято: string | null; выделен: boolean
  шаг: (метка: string, что: () => Promise<unknown>) => void
}) {
  const [причина, setПричина] = useState('')
  const [выбор, setВыбор] = useState('')
  const текст = (ключ?: string) => д.options.find((о) => о.key === ключ)?.text ?? ключ ?? ''
  return (
    <div className={`v2-decision${выделен ? ' v2-decision--focus' : ''}`} id={`v2-decision-${д.code}`}>
      <div className="v2-quality__head">
        <b>{д.code} · {д.subject}</b>{' '}
        <span className={д.stage === 'awaiting_verdict' ? 'v2-bad' : д.stage === 'accepted' ? 'v2-ok' : 'v2-empty__why'}>{д.words}</span>
        {д.stage === 'awaiting_run' && (
          <>
            {' '}
            <button type="button" className="v2-link" disabled={занято !== null} title="два живых вызова ИИ через бюджет"
              onClick={() => шаг(д.code, () => решенияApi.провести(project, д.code, кто))}>
              {занято === д.code ? 'роли спорят…' : 'провести'}
            </button>
          </>
        )}
      </div>
      <ul className="v2-decision__options">
        {д.options.map((о) => <li key={о.key}><b>{о.key}</b> — {о.text}</li>)}
      </ul>
      {д.positions.length > 0 && (
        <table className="v2-joint__table">
          <thead><tr><th>Роль</th><th>Вариант</th><th>Уверенность</th><th>Доводы</th></tr></thead>
          <tbody>
            {д.positions.map((п) => (
              <tr key={п.role} className={д.conductor?.roles.includes(п.role) ? 'v2-decision__voice' : ''}>
                <td>{п.role_name}</td><td>{п.option}</td><td>{п.confidence} из 100</td><td>{п.arguments}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
      {д.conductor && <div className="v2-empty__why">Ведущий: {д.conductor.words}</div>}
      {д.rebuttal.map((р, i) => <div key={i} className="v2-step__line"><b>{р.role}:</b> {р.text}</div>)}
      {д.synthesis && (
        <div className="v2-decision__synthesis">
          <div className="v2-step__line">
            <b>Рекомендация:</b> {текст(д.synthesis.recommendation)}
            {д.synthesis.confidence !== undefined && ` · уверенность ${д.synthesis.confidence} из 100`}
          </div>
          <div className="v2-step__line"><b>Обоснование:</b> {д.synthesis.summary}</div>
          {д.synthesis.dissent && <div className="v2-step__line"><b>Особое мнение:</b> {д.synthesis.dissent}</div>}
          {д.synthesis.signals.length > 0 && (
            <div className="v2-step__line"><b>Что изменит решение:</b> {д.synthesis.signals.join('; ')}</div>
          )}
          {д.synthesis.rejected.map((о) => (
            <div key={о.option} className="v2-empty__why">Отклонить «{о.option}»: {о.reason}</div>
          ))}
          {д.models.length > 0 && <div className="v2-empty__why">Модели: {д.models.join(', ')}</div>}
        </div>
      )}
      {д.stage === 'awaiting_verdict' && (
        <div className="v2-form" data-why="следующий-клик">
          <div className="v2-form__actions">
            <button type="button" className="v2-btn v2-btn--primary" disabled={занято !== null}
              title={д.type === 'variant' ? 'ответ заведёт базовую концепцию с отклонёнными и особым мнением' : 'решение запишется в диспут'}
              onClick={() => шаг(д.code, () => решенияApi.ответить(project, д.code, { accept: true, author: кто }))}>
              Да
            </button>
          </div>
          <textarea rows={2} placeholder="нет, потому что…" value={причина} onChange={(e) => setПричина(e.target.value)} />
          <div className="v2-form__actions">
            <select value={выбор} onChange={(e) => setВыбор(e.target.value)} title="свой вариант — необязательно">
              <option value="">свой вариант не выбран</option>
              {д.options.map((о) => <option key={о.key} value={о.key}>{о.key} — {о.text.slice(0, 80)}</option>)}
            </select>
            <button type="button" disabled={занято !== null || причина.trim().length < 5}
              title="«нет» — только с причиной; она станет обоснованием решения"
              onClick={() => шаг(д.code, () => решенияApi.ответить(project, д.code, {
                accept: false, reason: причина.trim(), choice: выбор || undefined, author: кто,
              }))}>
              Нет, потому что…
            </button>
          </div>
        </div>
      )}
    </div>
  )
}

function КарточкаОценки({ о, project, кто, занято, шаг, выделен, шкала }: {
  о: Оценка; project: string; кто: string; занято: string | null; выделен: boolean; шкала: string
  шаг: (метка: string, что: () => Promise<unknown>) => void
}) {
  const [значение, setЗначение] = useState('')
  const [довод, setДовод] = useState('')
  const текущий = о.rounds.find((р) => !р.closed)
  return (
    <div className={`v2-decision${выделен ? ' v2-decision--focus' : ''}`} id={`v2-decision-${о.code}`}>
      <div className="v2-quality__head">
        <b>{о.code} · {о.question}</b> <span className="v2-empty__why">{шкала}{о.unit ? `, ${о.unit}` : ''}</span>
      </div>
      <div className={о.stage === 'closed' ? 'v2-ok' : 'v2-note-line'}>{о.next}</div>
      {о.rounds.filter((р) => р.closed).map((р) => (
        <div key={р.n} className="v2-step__line">
          <b>Раунд {р.n}:</b> медиана {р.median}, разброс {р.q1}–{р.q3}; оценки {р.values.join(', ')}
          {р.ai_count > 0 && ` (ИИ: ${р.ai_count})`}
          {р.comments.length > 0 && <div className="v2-empty__why">Доводы: {р.comments.join(' · ')}</div>}
        </div>
      ))}
      {о.stage === 'open' && текущий && (
        <div className="v2-form">
          <div className="v2-empty__why">
            Раунд {текущий.n}: оценок {текущий.count}{текущий.ai_count > 0 ? `, из них ИИ ${текущий.ai_count}` : ''}
            {о.mine !== null ? ` · ваша оценка ${о.mine}` : ''}
          </div>
          <div className="v2-form__row">
            <input placeholder="ваша оценка" value={значение} onChange={(e) => setЗначение(e.target.value)} />
            <input placeholder="довод одной фразой (его увидят без имени)" value={довод} onChange={(e) => setДовод(e.target.value)} />
          </div>
          <div className="v2-form__actions">
            <button type="button" disabled={занято !== null || !значение.trim()}
              title={значение.trim() ? 'повторная оценка в том же раунде заменит прежнюю' : 'введите оценку по шкале'}
              onClick={() => шаг(о.code, () => решенияApi.оценить(project, о.code, { value: значение.trim(), comment: довод.trim() || undefined, author: кто })
                .then(() => { setЗначение(''); setДовод('') }))}>
              Оценить
            </button>
            <button type="button" disabled={занято !== null} title="роли ИИ оценят в этом раунде: один живой вызов через бюджет"
              onClick={() => шаг(о.code, () => решенияApi.ролиИИ(project, о.code, кто))}>
              Спросить роли ИИ
            </button>
            <button type="button" disabled={занято !== null || текущий.count < 3} title="раунд закрывается с трёх оценок; закрывает руководитель проекта"
              onClick={() => шаг(о.code, () => решенияApi.закрыть(project, о.code, кто))}>
              Закрыть раунд
            </button>
          </div>
        </div>
      )}
      {о.stage === 'closed' && о.target && !о.applied && (
        <div className="v2-form__actions" data-why="следующий-клик">
          <button type="button" disabled={занято !== null} title="итог ляжет новой версией записи"
            onClick={() => шаг(о.code, () => решенияApi.перенести(project, о.code, кто))}>
            Перенести итог в {о.target}
          </button>
        </div>
      )}
    </div>
  )
}
