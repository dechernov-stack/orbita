// Н3 (репетиция 28.12): типовое ограничение класса, которого РП не принял и
// не правил, видно как «не просмотрено» — оно не закрывает сцену 5.
import { describe, expect, it } from 'vitest'
import type { EntityRow } from '../api'
import { непросмотрено, происхождениеСловами } from './constraints'

const строка = (channel: string, status: string): EntityRow => ({ id: '1', code: 'EO-C-01', status, channel, doc: {} } as EntityRow)

describe('реестр ограничений — типовое и своё', () => {
  it('типовое черновиком — не просмотрено', () => {
    expect(непросмотрено(строка('shelf', 'draft'))).toBe(true)
    expect(происхождениеСловами(строка('shelf', 'draft'))).toBe('типовое · не просмотрено')
  })
  it('принятое типовое остаётся типовым', () => {
    expect(непросмотрено(строка('shelf', 'accepted'))).toBe(false)
    expect(происхождениеСловами(строка('shelf', 'accepted'))).toBe('типовое · принято')
  })
  it('своё — своё', () => {
    expect(непросмотрено(строка('manual', 'draft'))).toBe(false)
    expect(происхождениеСловами(строка('manual', 'draft'))).toBe('своё')
  })
})
