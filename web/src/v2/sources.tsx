// Источники значений (ЗАДАНИЕ-ИСТОЧНИК-РУЧНОГО-ВВОДА, пункт 5 карты маршрута).
//
// Панель на мостике: все записи маршрута с состоянием источника — сначала не
// разобранные. Значение без источника — допущение, и экран так его и
// называет. У строки — форма: абзац материала, слово специалиста или
// объявленное допущение. Якорь и цитату сверяет сервер по канону материала.
// «Мои слова» — специалисту: подтвердить слово, записанное с его слов.
import { useCallback, useEffect, useState } from 'react'
import './bridge.css'
import { api, type KindSpec } from './api'
import { источникиApi, type Основание, type Реестр, type СтрокаИсточника } from './sources.api'

export function SourcesPanel({ project, автор }: { project: string; автор: string }) {
  const [реестр, setРеестр] = useState<Реестр | null>(null)
  const [отбор, setОтбор] = useState('none')
  const [открыта, setОткрыта] = useState<string | null>(null)
  const [отказ, setОтказ] = useState<string | null>(null)
  const [спец, setСпец] = useState<KindSpec | null>(null)

  const перечитать = useCallback(() => {
    источникиApi.реестр(project).then(setРеестр).catch((e) => setОтказ(String(e.message ?? e)))
  }, [project])
  useEffect(перечитать, [перечитать])
  useEffect(() => { api.kind('basis').then(setСпец).catch(() => setСпец(null)) }, [])

  if (!реестр) return null
  const строки = реестр.items.filter((с) => !отбор || с.state === отбор)
  return (
    <details className="v2-panel" data-why="работа" id="v2-sources" open={реестр.counts.none > 0}>
      <summary><b>Источники значений</b> · {реестр.words}</summary>
      <div className="v2-empty__why">
        Значение без источника — допущение. Укажите абзац документа, слово специалиста или объявите допущение с владельцем и точкой.
      </div>
      {отказ && <div className="v2-locked">{отказ}</div>}
      <div className="v2-form__actions">
        <select value={отбор} onChange={(e) => setОтбор(e.target.value)} aria-label="какие записи показать" title="отбор по состоянию источника">
          <option value="">все · {реестр.total}</option>
          {реестр.states.map((с) => <option key={с.key} value={с.key}>{с.title} · {с.count}</option>)}
        </select>
      </div>
      {строки.length === 0 ? (
        <div className="v2-empty">Таких записей нет.</div>
      ) : (
        <table className="v2-table">
          <thead><tr><th>Запись</th><th>Источник</th><th /></tr></thead>
          <tbody>
            {строки.slice(0, 50).map((с) => (
              <СтрокаРеестра key={с.code} с={с} открыта={открыта === с.code} onОткрыть={() => setОткрыта(открыта === с.code ? null : с.code)} />
            ))}
          </tbody>
        </table>
      )}
      {(() => {
        const с = реестр.items.find((х) => х.code === открыта)
        return с && (
          <>
            <h4 className="v2-h4">Источник для {с.kind_title} {с.code} · {с.name}</h4>
            <ФормаИсточника key={с.code} project={project} автор={автор} с={с} реестр={реестр} спец={спец}
              onГотово={() => { setОткрыта(null); перечитать() }} onОтказ={setОтказ} />
          </>
        )
      })()}
      {строки.length > 50 && <div className="v2-empty__why">Показаны первые 50 из {строки.length}: уточните отбор.</div>}
    </details>
  )
}

function СтрокаРеестра({ с, открыта, onОткрыть }: { с: СтрокаИсточника; открыта: boolean; onОткрыть: () => void }) {
  const плохо = с.state === 'none' || с.state === 'expert_pending' || с.state === 'expertise_pending'
  return (
      <tr>
        <td>{с.kind_title} {с.code} · {с.name}</td>
        <td className={плохо ? 'v2-bad' : с.stale ? 'v2-dim' : undefined}>
          <b>{с.state_title}</b> — {с.words}
        </td>
        <td>
          <button type="button" className="v2-link" title={открыта ? 'скрыть форму' : 'указать источник этого значения — форма под таблицей'} onClick={onОткрыть}>
            {открыта ? 'скрыть' : с.basis ? 'заменить' : 'указать'}
          </button>
        </td>
      </tr>
  )
}

function ФормаИсточника({ project, автор, с, реестр, спец, onГотово, onОтказ }: {
  project: string
  автор: string
  с: СтрокаИсточника
  реестр: Реестр
  спец: KindSpec | null
  onГотово: () => void
  onОтказ: (т: string) => void
}) {
  const [путь, setПуть] = useState('document')
  const [материал, setМатериал] = useState(реестр.materials[0]?.code ?? '')
  const [якорь, setЯкорь] = useState('')
  const [цитата, setЦитата] = useState('')
  const [специалист, setСпециалист] = useState('')
  const [роль, setРоль] = useState('')
  const [слово, setСлово] = useState('')
  const [владелец, setВладелец] = useState(автор)
  const [точка, setТочка] = useState(реестр.gates[0]?.key ?? '')
  const [чем, setЧем] = useState('')
  const [занято, setЗанято] = useState(false)

  const помеха =
    путь === 'document' ? (!материал ? 'в проекте нет материалов' : !якорь.trim() ? 'назовите абзац (якорь) материала' : null)
      : путь === 'expert' ? (!специалист.trim() ? 'назовите специалиста — его учётку' : слово.trim().length < 10 ? 'запишите слово специалиста хотя бы одной фразой' : null)
        : (!владелец.trim() ? 'назовите владельца допущения' : !точка ? 'выберите точку, к которой допущение подтвердится' : null)

  const сдать = () => {
    setЗанято(true)
    const кто = автор || 'руководитель проекта'
    const тело = путь === 'document'
      ? { target: с.code, way: путь, author: кто, material: материал, anchor: якорь.trim(), quote: цитата.trim() || undefined }
      : путь === 'expert'
        ? { target: с.code, way: путь, author: кто, expert: специалист.trim(), role: роль.trim() || undefined, statement: слово.trim() }
        : { target: с.code, way: путь, author: кто, owner: владелец.trim(), confirm_by: точка, validation: чем.trim() || undefined }
    источникиApi.указать(project, тело).then(onГотово).catch((e) => onОтказ(String(e.message ?? e))).finally(() => setЗанято(false))
  }

  return (
    <div className="v2-form" data-why="работа">
      <select value={путь} onChange={(e) => setПуть(e.target.value)} aria-label={спец?.labels?.way ?? 'чем подтверждено'} title={спец?.notes?.way ?? ''}>
        {(спец?.enums?.way ?? [путь]).map((к) => <option key={к} value={к}>{спец?.enum_labels?.way?.[к] ?? к}</option>)}
      </select>
      {путь === 'document' && (
        <div className="v2-form__row">
          <select value={материал} onChange={(e) => setМатериал(e.target.value)} aria-label="материал">
            {реестр.materials.map((м) => <option key={м.code} value={м.code}>{м.title}</option>)}
          </select>
          <input value={якорь} onChange={(e) => setЯкорь(e.target.value)} placeholder="абзац — якорь канона, например p12" aria-label="якорь абзаца" />
          <input value={цитата} onChange={(e) => setЦитата(e.target.value)} placeholder="цитата из абзаца — по желанию, сервер сверит" aria-label="цитата" />
        </div>
      )}
      {путь === 'expert' && (
        <div className="v2-form__row">
          <input value={специалист} onChange={(e) => setСпециалист(e.target.value)} placeholder="учётка специалиста" aria-label="специалист" />
          <input value={роль} onChange={(e) => setРоль(e.target.value)} placeholder="его роль — по желанию" aria-label="роль специалиста" />
          <input value={слово} onChange={(e) => setСлово(e.target.value)} placeholder="его слово — формулировкой специалиста" aria-label="слово специалиста" />
        </div>
      )}
      {путь === 'assumption' && (
        <div className="v2-form__row">
          <input value={владелец} onChange={(e) => setВладелец(e.target.value)} placeholder="кто отвечает за допущение" aria-label="владелец допущения" />
          <select value={точка} onChange={(e) => setТочка(e.target.value)} aria-label="точка подтверждения" title="к какой точке допущение подтвердится">
            {реестр.gates.map((т) => <option key={т.key} value={т.key}>{т.title}</option>)}
          </select>
          <input value={чем} onChange={(e) => setЧем(e.target.value)} placeholder="чем подтвердится — по желанию" aria-label="чем подтвердится" />
        </div>
      )}
      <div className="v2-form__actions">
        <button type="button" disabled={занято || Boolean(помеха)} title={помеха ?? 'записать источник значения'} onClick={сдать}>
          Записать источник
        </button>
        {путь === 'expert' && <span className="v2-empty__why">Слово весит после того, как специалист подтвердит его в «Моей работе».</span>}
      </div>
    </div>
  )
}

/** Специалисту: слова, записанные с его слов, ждут подтверждения. */
export function МоиСлова({ project, логин }: { project: string; логин: string }) {
  const [слова, setСлова] = useState<Основание[]>([])
  const [отказ, setОтказ] = useState<string | null>(null)
  const перечитать = useCallback(() => {
    источникиApi.ждутМеня(project, логин).then((о) => setСлова(о.items)).catch(() => setСлова([]))
  }, [project, логин])
  useEffect(перечитать, [перечитать])
  if (слова.length === 0) return null
  return (
    <div className="v2-panel" data-why="следующий-клик">
      <h3>Подтвердите своё слово <span className="v2-cnt">{слова.length}</span></h3>
      <div className="v2-empty__why">С ваших слов записали источник значения. Основанием он станет, когда вы подтвердите формулировку.</div>
      {отказ && <div className="v2-locked">{отказ}</div>}
      <table className="v2-table">
        <thead><tr><th>Запись</th><th>Ваше слово</th><th>Записал</th><th /></tr></thead>
        <tbody>
          {слова.map((с) => (
            <tr key={с.code}>
              <td>{с.target}</td>
              <td>«{с.statement}»</td>
              <td>{с.author}</td>
              <td>
                <button type="button" title="подтвердить: формулировка верна, значение опирается на неё"
                  onClick={() => источникиApi.подтвердить(project, с.code, логин).then(перечитать).catch((e) => setОтказ(String(e.message ?? e)))}>
                  Подтверждаю
                </button>
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  )
}
