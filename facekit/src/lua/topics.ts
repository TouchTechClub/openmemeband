// Static check of a face's dataman subscriptions. A face that subscribes to a topic the band doesn't deliver can crash
// it as the face loads, at every boot, so the build only accepts subscriptions it can read in full from the source:
// `dataman.subscribe("timeSecond", …)` with the topic written out as quoted text. Anything it can't follow (a topic
// in a variable or built from pieces, dataman passed around or indexed, require with a computed name) is refused,
// whether or not the code would ever run.

/** A subscription whose topic is written out in the source. */
export interface LiteralTopic {
  name: string
  file: string
  line: number
}

export interface SubscriptionCheck {
  /** Topics passed as quoted text to a `.subscribe(…)` call, in source order. */
  topics: LiteralTopic[]
  /** Uses the check can't follow, as "main.lua:12: …". */
  problems: string[]
}

type Token =
  | { t: 'name'; v: string; line: number }
  | { t: 'string'; v: string; escaped: boolean; line: number }
  | { t: 'op'; v: string; line: number }
  | { t: 'number'; line: number }

const MODULES = new Set(['dataman', 'topic'])
const OPS = ['...', '..', '==', '~=', '<=', '>=', '//', '::', '<<', '>>']

/** Splits Lua source into tokens, leaving out comments. Stops quietly at text it can't read (the load check reports that). */
export function luaTokens(src: string): Token[] {
  const out: Token[] = []
  let i = 0
  let line = 1
  const count = (text: string) => { for (const c of text) if (c === '\n') line++ }
  /** At a long bracket `[==[`: its level, else -1. */
  const longLevel = (at: number) => {
    if (src[at] !== '[') return -1
    let j = at + 1
    while (src[j] === '=') j++
    return src[j] === '[' ? j - at - 1 : -1
  }
  /** Reads a long bracket at `at` with `level`; returns its body and the index after it, or null if unclosed. */
  const readLong = (at: number, level: number): { body: string; end: number } | null => {
    const open = at + level + 2
    const close = `]${'='.repeat(level)}]`
    const end = src.indexOf(close, open)
    if (end < 0) return null
    return { body: src.slice(open, end), end: end + close.length }
  }
  while (i < src.length) {
    const c = src[i]!
    if (c === '\n') { line++; i++; continue }
    if (/\s/.test(c)) { i++; continue }
    if (src.startsWith('--', i)) {
      const level = longLevel(i + 2)
      if (level >= 0) {
        const long = readLong(i + 2, level)
        if (!long) return out
        count(src.slice(i, long.end))
        i = long.end
      } else {
        while (i < src.length && src[i] !== '\n') i++
      }
      continue
    }
    if (c === '[') {
      const level = longLevel(i)
      if (level >= 0) {
        const long = readLong(i, level)
        if (!long) return out
        const start = line
        count(src.slice(i, long.end))
        // A newline straight after the opening bracket isn't part of the string.
        out.push({ t: 'string', v: long.body.replace(/^\r?\n/, ''), escaped: false, line: start })
        i = long.end
        continue
      }
    }
    if (c === '"' || c === "'") {
      const start = line
      let j = i + 1
      let value = ''
      let escaped = false
      while (j < src.length && src[j] !== c) {
        if (src[j] === '\n') return out
        if (src[j] === '\\') {
          escaped = true
          const e = src[j + 1] ?? ''
          const simple: Record<string, string> = { n: '\n', t: '\t', r: '\r', a: '\x07', b: '\b', f: '\f', v: '\v', '\\': '\\', '"': '"', "'": "'", '\n': '\n' }
          if (e in simple) { value += simple[e]; if (e === '\n') line++; j += 2; continue }
          if (e === 'x') { value += String.fromCharCode(parseInt(src.slice(j + 2, j + 4), 16)); j += 4; continue }
          if (e === 'z') { j += 2; while (j < src.length && /\s/.test(src[j]!)) { if (src[j] === '\n') line++; j++ } continue }
          if (e === 'u') {
            const m = /^\{([0-9a-fA-F]+)\}/.exec(src.slice(j + 2))
            if (!m) return out
            value += String.fromCodePoint(Math.min(parseInt(m[1]!, 16), 0x10ffff))
            j += 2 + m[0].length
            continue
          }
          const d = /^\d{1,3}/.exec(src.slice(j + 1))
          if (d) { value += String.fromCharCode(Number(d[0])); j += 1 + d[0].length; continue }
          return out
        }
        value += src[j]
        j++
      }
      if (j >= src.length) return out
      out.push({ t: 'string', v: value, escaped, line: start })
      i = j + 1
      continue
    }
    if (/\d/.test(c) || (c === '.' && /\d/.test(src[i + 1] ?? ''))) {
      let j = i + 1
      while (j < src.length && (/[\w.]/.test(src[j]!) || ((src[j] === '+' || src[j] === '-') && /[eEpP]/.test(src[j - 1]!)))) j++
      out.push({ t: 'number', line })
      i = j
      continue
    }
    if (/[A-Za-z_]/.test(c)) {
      let j = i + 1
      while (j < src.length && /\w/.test(src[j]!)) j++
      out.push({ t: 'name', v: src.slice(i, j), line })
      i = j
      continue
    }
    const op = OPS.find((o) => src.startsWith(o, i)) ?? c
    out.push({ t: 'op', v: op, line })
    i += op.length
  }
  return out
}

const isOp = (tok: Token | undefined, v: string) => tok?.t === 'op' && tok.v === v
const isName = (tok: Token | undefined, v?: string) => tok?.t === 'name' && (v === undefined || tok.v === v)

/**
 * The call `require("dataman")` / `require "dataman"` starting at token `i` (the `require` name): the module's name
 * and the index of its last token, or null when the argument isn't one quoted name.
 */
function requireCall(tokens: Token[], i: number): { module: string; end: number } | null {
  const a = tokens[i + 1]
  if (a?.t === 'string') return { module: a.v, end: i + 1 }
  const s = tokens[i + 2]
  if (isOp(a, '(') && s?.t === 'string' && isOp(tokens[i + 3], ')')) return { module: s.v, end: i + 3 }
  return null
}

/**
 * Whether the name at token `i` declares a new variable (a function parameter, a local or a for variable) rather than
 * using one. A declaration that shares the module's name can't receive the module without the module being used as
 * a value somewhere, which is refused on its own.
 */
function declares(tokens: Token[], i: number): boolean {
  let j = i - 1
  while (isOp(tokens[j], ',') && isName(tokens[j - 1])) j -= 2
  if (isOp(tokens[j], ',') && isOp(tokens[j - 1], '...')) j -= 2
  const before = tokens[j]
  if (isName(before, 'local') || isName(before, 'for')) return true
  if (!isOp(before, '(')) return false
  // function (a, b) / function name.field:method (a, b)
  let k = j - 1
  if (isName(tokens[k], 'function')) return true
  while (isName(tokens[k]) && (isOp(tokens[k - 1], '.') || isOp(tokens[k - 1], ':'))) k -= 2
  return isName(tokens[k]) && isName(tokens[k - 1], 'function')
}

/** Whether the token after an expression ends it (so the expression is the whole value, not the start of a longer one). */
const wholeValue = (next: Token | undefined) => !next || next.t === 'name' || (next.t === 'op' && (next.v === ';' || next.v === ')'))

/** Checks every subscription in one .lua file (see the top of this file). */
export function checkSubscriptions(file: string, src: string): SubscriptionCheck {
  const tokens = luaTokens(src)
  const topics: LiteralTopic[] = []
  const problems: string[] = []
  const problem = (tok: Token, text: string) => problems.push(`${file}:${tok.line}: ${text}`)
  /** Names that hold the dataman or topic module: their own names, and locals set from require. */
  const modules = new Set(['dataman'])
  /** Tokens already accounted for: topic names of accepted calls, require arguments, module bindings. */
  const handled = new Set<number>()

  for (let i = 0; i < tokens.length; i++) {
    const tok = tokens[i]!
    if (!isName(tok, 'require') || isOp(tokens[i - 1], '.') || isOp(tokens[i - 1], ':')) continue
    const call = requireCall(tokens, i)
    if (!call) {
      problem(tok, 'require is used without a quoted module name, so its subscriptions can\'t be checked; write require("dataman")')
      continue
    }
    handled.add(call.end)
    if (call.end === i + 3) handled.add(i + 2)
    if (!MODULES.has(call.module)) continue
    // `local dm = require("dataman")`: dm is the module from here on.
    const bound = tokens[i - 2]
    if (isOp(tokens[i - 1], '=') && isName(bound) && isName(tokens[i - 3], 'local') && wholeValue(tokens[call.end + 1])) {
      modules.add((bound as { v: string }).v)
      handled.add(i - 2)
      continue
    }
    // `require("dataman").subscribe(…)` is checked with the other calls below.
    if ((isOp(tokens[call.end + 1], '.') || isOp(tokens[call.end + 1], ':')) && isName(tokens[call.end + 2], 'subscribe')) continue
    problem(tok, `require("${call.module}") is used in a way the check can't follow; write local ${call.module} = require("${call.module}") and call ${call.module}.subscribe("topicName", …)`)
  }

  for (let i = 0; i < tokens.length; i++) {
    const tok = tokens[i]!
    if (isName(tok, 'subscribe')) {
      const member = isOp(tokens[i - 1], '.') || isOp(tokens[i - 1], ':')
      const arg = tokens[i + 2]
      if (member && isOp(tokens[i + 1], '(') && arg?.t === 'string' && (isOp(tokens[i + 3], ',') || isOp(tokens[i + 3], ')'))) {
        handled.add(i + 2)
        if (arg.escaped) problem(arg, 'write the topic name without escapes, like "timeSecond"')
        else topics.push({ name: arg.v, file, line: arg.line })
      } else {
        problem(tok, 'subscribe is used other than as .subscribe("topicName", …) with the topic written out in quotes, so the topic can\'t be checked')
      }
      continue
    }
    if (tok.t === 'name' && modules.has(tok.v) && !handled.has(i)) {
      // A field that happens to share the name (t.dataman) isn't the module, unless it is the global one (_G.dataman).
      const field = isOp(tokens[i - 1], '.') || isOp(tokens[i - 1], ':')
      if (field && !isName(tokens[i - 2], '_G') && !isName(tokens[i - 2], '_ENV')) continue
      const next = tokens[i + 1]
      if ((isOp(next, '.') || isOp(next, ':')) && isName(tokens[i + 2], 'subscribe')) continue
      if (declares(tokens, i)) continue
      problem(tok, `${tok.v} is used other than as ${tok.v}.subscribe("topicName", …), so its subscriptions can't be checked`)
      continue
    }
    // The names as text, to look them up some other way (rawget(dm, "subscribe"), package.loaded["dataman"]).
    if (tok.t === 'string' && !handled.has(i) && (tok.v === 'subscribe' || MODULES.has(tok.v))) {
      problem(tok, `the text "${tok.v}" could reach dataman in a way the check can't follow`)
    }
  }
  return { topics, problems }
}
