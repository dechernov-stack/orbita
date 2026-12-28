// Ведущий по методике (Э3): разговор на мостике, записи — галками через
// ручные формы, экспертизу ведущий только называет. Слова и ворота — сервера.
import { describe, expect, it } from 'vitest'
import мостик from './bridge.tsx?raw'
import ведущий from './guide.tsx?raw'
import вызовы from './guide.api.ts?raw'

describe('Ведущий по методике', () => {
  it('стоит на мостике рядом со следующим шагом', () => {
    expect(мостик).toContain('<GuidePanel project={project} автор={автор} onChanged={перечитать} />')
  })

  it('ход, принятие и отклонение — маршрутами сервера', () => {
    expect(вызовы).toContain('/guide/sessions/${code}/say')
    expect(вызовы).toContain('/guide/sessions/${code}/accept')
    expect(вызовы).toContain('/guide/sessions/${code}/reject')
  })

  it('запертые кнопки называют причину', () => {
    for (const м of ведущий.matchAll(/<button[^>]*disabled=\{[^}]*\}[^>]*>/g)) {
      expect(м[0]).toContain('title=')
    }
    expect(ведущий).toContain("'напишите, что хотите сделать или спросить'")
    expect(ведущий).toContain("'отметьте предложения галками'")
  })

  it('экспертизу ведущий называет, ставит её РП кнопкой', () => {
    expect(ведущий).toContain('Стоит поставить на экспертизу')
    expect(вызовы).not.toContain('/expertise')
    expect(ведущий).toContain('экспертизаApi.поставить(project')
  })
})

import черновик from './profiledraft.tsx?raw'

describe('Профиль новой миссии у ведущего', () => {
  it('собрать, принять галками, заменить класс — только явно', () => {
    expect(черновик).toContain('ведущийApi.собратьПрофиль(project')
    expect(черновик).toContain('ведущийApi.принятьПрофиль(project, разговор.code, выбраны, кто, заменить)')
    expect(черновик).toContain('заменить класс библиотеки профилем проекта')
    for (const м of черновик.matchAll(/<button[^>]*disabled=\{[^}]*\}[^>]*>/g)) expect(м[0]).toContain('title=')
  })
})
