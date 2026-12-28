// Замер (Э5): три пути, сравнение любых двух. Подписи столбцов сравнения —
// слова сервера, а не «нынешний / с ведением» в коде экрана.
import { describe, expect, it } from 'vitest'
import экран from './trial.tsx?raw'
import вызовы from './trial.api.ts?raw'

describe('Замер прогона', () => {
  it('путь «с ведущим» — в форме ответа', () => {
    expect(вызовы).toContain("path: 'current' | 'guided' | 'guide'")
  })

  it('сравнение — база и проба со словами сервера', () => {
    expect(вызовы).toContain('base_label: string')
    expect(экран).toContain('{с.base_label}')
    expect(экран).toContain('{с.tried_label}')
    expect(экран).not.toContain('<th>С ведением</th>')
  })

  it('пути формы — из перечня вида, а не из кода', () => {
    expect(экран).toContain("спец?.enums?.path")
  })
})
