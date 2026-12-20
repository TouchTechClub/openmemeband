import { describe, expect, it } from 'vitest'
import { compileExpression, compileTemplate, compileWhen, hasPlaceholder, parseValues, plainNumber } from '../src/compile/template.ts'

describe('templates', () => {
  it('formats values, padding and filters', () => {
    expect(compileTemplate('{v}')(7)).toBe('7')
    expect(compileTemplate('{v:02}')(7)).toBe('07')
    expect(compileTemplate('{(v+59)%60:02}')(0)).toBe('59')
    expect(compileTemplate('{(v+1)%60:02}')(59)).toBe('00')
    expect(compileTemplate('{v|wkd}')(2)).toBe('Tue')
    expect(compileTemplate('{v|weekday}')(0)).toBe('Sunday')
    expect(compileTemplate('{v|mon} {v}')(12)).toBe('Dec 12')
    expect(compileTemplate('{v|h12}')(0)).toBe('12')
    expect(compileTemplate('{v|h12}')(19)).toBe('7')
    expect(compileTemplate('{v|ampm}')(1)).toBe('PM')
    expect(compileTemplate('{v}°C')(-12)).toBe('-12°C')
    expect(() => compileTemplate('{v|nope}')).toThrow(/Unknown filter/)
  })

  it('evaluates expressions with floor division and non-negative modulo', () => {
    expect(compileExpression('v/10')(59)).toBe(5)
    expect(compileExpression('(v-1)%7')(0)).toBe(6)
    expect(compileExpression('v*6+1')(10)).toBe(61)
    expect(() => compileExpression('v^2')).toThrow()
  })

  it('recognises plain numbers', () => {
    expect(plainNumber('{v}')).toEqual({})
    expect(plainNumber('{v:03}')).toEqual({ padTo: 3 })
    expect(plainNumber('{v}%')).toBeUndefined()
    expect(plainNumber('{v|wkd}')).toBeUndefined()
    expect(hasPlaceholder('x {v} y')).toBe(true)
    expect(hasPlaceholder('static')).toBe(false)
  })

  it('reads data-omb-when', () => {
    const w = (s: string, v: number) => (compileWhen(s) as (v: number) => boolean)(v)
    expect(w('3', 3)).toBe(true)
    expect(w('1|2', 2)).toBe(true)
    expect(w('1|2', 3)).toBe(false)
    expect(w('10..19', 19)).toBe(true)
    expect(w('<=20', 21)).toBe(false)
    expect(w('>80', 81)).toBe(true)
    expect(compileWhen('else')).toBe('else')
    expect(() => compileWhen('sometimes')).toThrow()
  })

  it('reads data-omb-values', () => {
    expect(parseValues('0..3')).toEqual([0, 1, 2, 3])
    expect(parseValues('0..100/25')).toEqual([0, 25, 50, 75, 100])
    expect(parseValues('0, 1, 5')).toEqual([0, 1, 5])
    expect(parseValues('-10, 0, 70000')).toEqual([-10, 0, 70000])
  })

  it('refuses runaway ranges and values the face format cannot hold, before listing them', () => {
    const started = Date.now()
    expect(() => parseValues('0..1000000000')).toThrow(/more than 10000 values/)
    expect(() => parseValues('0..9007199254740993')).toThrow(/out of range/)
    expect(() => parseValues('2147483648')).toThrow(/out of range/)
    expect(() => parseValues('-2147483649..0')).toThrow(/out of range/)
    expect(Date.now() - started).toBeLessThan(1000)
    expect(parseValues('0..99999/10000')).toHaveLength(10)
  })

  it('refuses division by zero instead of drawing Infinity or NaN', () => {
    expect(() => compileTemplate('{100/v}')(0)).toThrow(/Division by zero in \{100\/v\} when v is 0/)
    expect(() => compileExpression('v%(v-3)')(3)).toThrow(/Division by zero/)
    expect(compileTemplate('{100/v}')(4)).toBe('25')
  })
})
