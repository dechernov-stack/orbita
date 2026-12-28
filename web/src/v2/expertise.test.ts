// Экспертиза сервисом foresight (Эк): запросы на мостике, перенос карточки и
// исход — маршрутами сервера; запертые кнопки называют причину.
import { describe, expect, it } from 'vitest'
import мостик from './bridge.tsx?raw'
import экран from './expertise.tsx?raw'
import вызовы from './expertise.api.ts?raw'

describe('Экспертиза', () => {
  it('стоит на мостике рядом с ведущим', () => {
    expect(мостик).toContain('<ExpertisePanel project={project} автор={автор} onChanged={перечитать} />')
  })
  it('отправка, обновление, перенос и исход — маршрутами сервера', () => {
    expect(вызовы).toContain('/expertise/${code}/${что}')
    expect(вызовы).toContain('/expertise/${code}/outcome')
  })
  it('запертые кнопки называют причину', () => {
    for (const м of экран.matchAll(/<button[^>]*disabled=\{[^}]*\}[^>]*>/g)) expect(м[0]).toContain('title=')
    expect(экран).toContain("'карточки ещё нет: переносить нечего'")
    expect(экран).toContain("'foresight не подключён: отправлять некуда'")
  })
})
