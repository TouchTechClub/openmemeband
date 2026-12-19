// Text templates inside live elements: `{v}`, `{v:02}`, `{(v+59)%60:02}`, `{v|wkd}`, `{v%12|h12}`.
// Expressions: v, whole numbers, + - * / % ( ). `/` rounds down; `%` is always 0 or positive.

const WEEKDAYS = ['Sunday', 'Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday']
const MONTHS = ['January', 'February', 'March', 'April', 'May', 'June', 'July', 'August', 'September', 'October', 'November', 'December']

export const FILTERS: Record<string, (n: number) => string> = {
  weekday: (n) => WEEKDAYS[((n % 7) + 7) % 7]!,
  wkd: (n) => WEEKDAYS[((n % 7) + 7) % 7]!.slice(0, 3),
  month: (n) => MONTHS[(((n - 1) % 12) + 12) % 12]!,
  mon: (n) => MONTHS[(((n - 1) % 12) + 12) % 12]!.slice(0, 3),
  ampm: (n) => (n ? 'PM' : 'AM'),
  /** 0–23 → 12, 1, …, 11 (for designs that take a 24-hour value and show 12-hour text). */
  h12: (n) => String(n % 12 === 0 ? 12 : n % 12),
}

export class TemplateError extends Error {}

type Token = { t: 'num'; n: number } | { t: 'v' } | { t: 'op'; c: string }

function tokenize(src: string): Token[] {
  const out: Token[] = []
  let i = 0
  while (i < src.length) {
    const c = src[i]!
    if (c === ' ') { i++; continue }
    if (/\d/.test(c)) {
      let j = i
      while (j < src.length && /\d/.test(src[j]!)) j++
      out.push({ t: 'num', n: Number(src.slice(i, j)) })
      i = j
      continue
    }
    if (c === 'v') { out.push({ t: 'v' }); i++; continue }
    if ('+-*/%()'.includes(c)) { out.push({ t: 'op', c }); i++; continue }
    throw new TemplateError(`Unexpected "${c}" in {${src}}`)
  }
  return out
}

/** Compiles an expression to a function of v. */
export function compileExpression(src: string): (v: number) => number {
  const tokens = tokenize(src)
  let pos = 0
  const peek = () => tokens[pos]
  const isOp = (c: string) => { const t = peek(); return t?.t === 'op' && t.c === c }
  type Node = (v: number) => number
  const primary = (): Node => {
    const t = tokens[pos++]
    if (!t) throw new TemplateError(`Unfinished expression {${src}}`)
    if (t.t === 'num') return () => t.n
    if (t.t === 'v') return (v) => v
    if (t.c === '-') { const inner = primary(); return (v) => -inner(v) }
    if (t.c === '(') {
      const inner = sum()
      if (!isOp(')')) throw new TemplateError(`Missing ) in {${src}}`)
      pos++
      return inner
    }
    throw new TemplateError(`Unexpected "${t.c}" in {${src}}`)
  }
  const product = (): Node => {
    let left = primary()
    while (isOp('*') || isOp('/') || isOp('%')) {
      const op = (tokens[pos++] as { c: string }).c
      const right = primary()
      const l = left
      const divisor = (v: number) => {
        const d = right(v)
        if (d === 0) throw new TemplateError(`Division by zero in {${src}} when v is ${v}`)
        return d
      }
      left = op === '*' ? (v) => l(v) * right(v)
        : op === '/' ? (v) => Math.floor(l(v) / divisor(v))
          : (v) => { const m = divisor(v); return ((l(v) % m) + m) % m }
    }
    return left
  }
  const sum = (): Node => {
    let left = product()
    while (isOp('+') || isOp('-')) {
      const op = (tokens[pos++] as { c: string }).c
      const right = product()
      const l = left
      left = op === '+' ? (v) => l(v) + right(v) : (v) => l(v) - right(v)
    }
    return left
  }
  const node = sum()
  if (pos !== tokens.length) throw new TemplateError(`Unexpected text in {${src}}`)
  return node
}

const PLACEHOLDER = /\{([^{}]+)\}/g

export function hasPlaceholder(text: string): boolean {
  return /\{[^{}]+\}/.test(text)
}

/** A placeholder that is exactly a plain number: `{v}` or `{v:0N}`. */
export function plainNumber(text: string): { padTo?: number } | undefined {
  const m = /^\s*\{\s*v\s*(?::\s*0(\d))?\s*\}\s*$/.exec(text)
  if (!m) return undefined
  return m[1] ? { padTo: Number(m[1]) } : {}
}

export function compileTemplate(text: string): (v: number) => string {
  const parts: (string | ((v: number) => string))[] = []
  let last = 0
  for (const m of text.matchAll(PLACEHOLDER)) {
    parts.push(text.slice(last, m.index))
    let body = m[1]!
    let pad: number | undefined
    const fmt = /:\s*0(\d)\s*$/.exec(body)
    if (fmt) { pad = Number(fmt[1]); body = body.slice(0, fmt.index) }
    const [exprSrc, filterName] = body.split('|').map((s) => s.trim())
    const expr = compileExpression(exprSrc ?? '')
    const filter = filterName ? FILTERS[filterName] : undefined
    if (filterName && !filter) throw new TemplateError(`Unknown filter "${filterName}" in {${m[1]}}. Known: ${Object.keys(FILTERS).join(', ')}`)
    parts.push((v) => {
      const n = expr(v)
      if (filter) return filter(n)
      const s = String(Math.abs(n))
      return (n < 0 ? '-' : '') + (pad ? s.padStart(pad, '0') : s)
    })
    last = m.index + m[0].length
  }
  parts.push(text.slice(last))
  return (v) => parts.map((p) => (typeof p === 'string' ? p : p(v))).join('')
}

/** `data-omb-when` conditions: "3", "1|2|5", "10..19", "<=20", ">80", "else". */
export function compileWhen(src: string): ((v: number) => boolean) | 'else' {
  const s = src.trim()
  if (s === 'else') return 'else'
  const alts = s.split('|').map((a) => a.trim()).filter(Boolean).map((a): ((v: number) => boolean) => {
    let m = /^(-?\d+)\s*\.\.\s*(-?\d+)$/.exec(a)
    if (m) { const lo = Number(m[1]); const hi = Number(m[2]); return (v) => v >= lo && v <= hi }
    m = /^(<=|>=|<|>|=)?\s*(-?\d+)$/.exec(a)
    if (m) {
      const n = Number(m[2])
      switch (m[1]) {
        case '<=': return (v) => v <= n
        case '>=': return (v) => v >= n
        case '<': return (v) => v < n
        case '>': return (v) => v > n
        default: return (v) => v === n
      }
    }
    throw new TemplateError(`Can't read data-omb-when="${src}". Use 3, 1|2|5, 10..19, <=20, >80 or else.`)
  })
  if (!alts.length) throw new TemplateError(`Empty data-omb-when="${src}"`)
  return (v) => alts.some((f) => f(v))
}

/** The most values data-omb-values may list (the band's lists hold far fewer frames; this only stops runaway ranges). */
export const MAX_VALUES = 10_000
/** Frame values are stored as signed 32-bit numbers. */
const MIN_VALUE = -0x8000_0000
const MAX_VALUE = 0x7fff_ffff

/** `data-omb-values`: "0..59", "0..100/10", "0,1,2,3". */
export function parseValues(src: string): number[] {
  const out: number[] = []
  const number = (text: string) => {
    const n = Number(text)
    if (n < MIN_VALUE || n > MAX_VALUE) throw new TemplateError(`${text} in data-omb-values="${src}" is out of range; values go from ${MIN_VALUE} to ${MAX_VALUE}`)
    return n
  }
  for (const part of src.split(',').map((p) => p.trim()).filter(Boolean)) {
    const m = /^(-?\d+)\s*\.\.\s*(-?\d+)(?:\s*\/\s*(\d+))?$/.exec(part)
    if (m) {
      const step = Number(m[3] ?? 1)
      if (step <= 0) throw new TemplateError(`Step must be positive in data-omb-values="${src}"`)
      const from = number(m[1]!)
      const to = number(m[2]!)
      if (to >= from && Math.floor((to - from) / step) + 1 + out.length > MAX_VALUES) {
        throw new TemplateError(`data-omb-values="${src}" lists more than ${MAX_VALUES} values; use a step, like 0..100/10`)
      }
      for (let v = from; v <= to; v += step) out.push(v)
    } else if (/^-?\d+$/.test(part)) {
      if (out.length >= MAX_VALUES) throw new TemplateError(`data-omb-values="${src}" lists more than ${MAX_VALUES} values`)
      out.push(number(part))
    } else throw new TemplateError(`Can't read data-omb-values="${src}". Use 0..59, 0..100/10 or 0,1,2.`)
  }
  return [...new Set(out)].sort((a, b) => a - b)
}
