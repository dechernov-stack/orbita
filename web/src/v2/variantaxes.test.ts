// Форма варианта по профилю миссии (Э2): орбитальные оси — форма строя,
// другие — поле на ось профиля. Выбор формы — по осям, которые назвал сервер.
import { describe, expect, it } from 'vitest'
import { орбитальные } from './variantaxes'

const ось = (axis: string) => ({ axis, name: axis, unit: '1' })

describe('оси варианта концепции', () => {
  it('пять орбитальных осей — форма строя', () => {
    expect(орбитальные({ from_profile: false, axes: ['pattern', 'altitude', 'inclination', 'planes', 'per_plane'].map(ось) })).toBe(true)
  })
  it('оси полигона лунохода — поле на ось профиля', () => {
    expect(орбитальные({ from_profile: true, axes: ['terrain', 'fidelity', 'area'].map(ось) })).toBe(false)
  })
  it('орбитальные оси плюс своя — уже не строй', () => {
    expect(орбитальные({ from_profile: true, axes: ['pattern', 'altitude', 'inclination', 'planes', 'per_plane', 'payload'].map(ось) })).toBe(false)
  })
})
