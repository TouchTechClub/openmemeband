// Static check of a face's Lua scripts. A face that subscribes to a dataman topic the band doesn't deliver can crash it
// as the face loads, at every boot, so the build only accepts code whose subscriptions it can read in full from the
// source. The check fails closed: rather than look for known tricks, it accepts dataman (and topic) only in a few
// written-out forms, and refuses everything that could reach code or modules some other way:
//
// - The source must read as Lua 5.4 from start to end; anything the lexer can't read fails the check.
// - No way to run code from text or to reach the global table or library internals: _ENV, _G, load, loadstring,
//   dofile, loadfile, rawget, rawset, rawequal, rawlen, getmetatable, debug, package, string.dump.
// - require only as require("name") / require "name", with a band module's name written out.
// - dataman and topic (their own names, and locals set once from require) only as `local dm = require("dataman")`
//   and `dm.subscribe("timeSecond", …)` with the topic written out as quoted text. Any other use of those names
//   (passed around, indexed, assigned, shadowed) is refused, as is the word subscribe anywhere else.
//
// The stand-in run (src/lua/run.ts) checks again whatever code does run: there, subscribing to an unconfirmed topic
// is an error.

/** A subscription whose topic is written out in the source. */
export interface LiteralTopic {
  name: string
  file: string
  line: number
}

export interface ScriptCheck {
  /** Topics passed as quoted text to a `.subscribe(…)` call, in source order. */
  topics: LiteralTopic[]
  /** Code that could run text as code or reach modules some other way, as "main.lua:12: …". Always fails the build. */
  errors: string[]
  /** Uses of dataman or topic the check can't follow, as "main.lua:12: …". Fails a face-mode build. */
  problems: string[]
}

export type Token =
  | { t: 'name'; v: string; line: number }
  | { t: 'string'; v: string; escaped: boolean; line: number }
  | { t: 'op'; v: string; line: number }
  | { t: 'number'; v: string; line: number }

/** Lua source the lexer can't read: the build refuses the script. */
export class LuaLexError extends Error {
  readonly line: number
  constructor(message: string, line: number) {
    super(message)
    this.line = line
  }
}

/** Modules a script may require: the band's own. */
export const BAND_MODULES: ReadonlySet<string> = new Set(['lvgl', 'dataman', 'topic', 'vibrator', 'navigator', 'screen', 'miwear', 'activity', 'animengine'])

/** Modules whose subscriptions are checked. */
const SUBSCRIBERS = new Set(['dataman', 'topic'])

/** Globals that run text as code or reach the global table or library internals. */
const BANNED = new Map<string, string>([
  ['_ENV', 'reaches globals by name'],
  ['_G', 'reaches globals by name'],
  ['load', 'runs text as code'],
  ['loadstring', 'runs text as code'],
  ['dofile', 'runs a file as code'],
  ['loadfile', 'runs a file as code'],
  ['rawget', 'reads tables around their metatables'],
  ['rawset', 'writes tables around their metatables'],
  ['rawequal', 'compares around metatables'],
  ['rawlen', 'measures around metatables'],
  ['getmetatable', 'reaches the metatables of strings and band objects'],
  ['debug', 'reaches the runtime\'s internals'],
  ['package', 'reaches loaded modules by name'],
  ['getfenv', 'reaches environments'],
  ['setfenv', 'replaces environments'],
  ['module', 'is an old module loader'],
])

const OPS3 = ['...']
const OPS2 = ['..', '==', '~=', '<=', '>=', '//', '::', '<<', '>>']
const OPS1 = new Set('+-*/%^#&~|<>=(){}[];:,.')

const isDigit = (c: string | undefined) => c !== undefined && c >= '0' && c <= '9'
const isHex = (c: string | undefined) => c !== undefined && /^[0-9a-fA-F]$/.test(c)
const isAlpha = (c: string | undefined) => c !== undefined && /^[A-Za-z_]$/.test(c)
const isAlnum = (c: string | undefined) => c !== undefined && /^[A-Za-z0-9_]$/.test(c)
const isSpace = (c: string | undefined) => c === ' ' || c === '\t' || c === '\n' || c === '\r' || c === '\v' || c === '\f'
const isNewline = (c: string | undefined) => c === '\n' || c === '\r'

const DECIMAL = /^(\d+\.?\d*|\.\d+)([eE][+-]?\d+)?$/
const HEX = /^0[xX]([0-9a-fA-F]+\.?[0-9a-fA-F]*|\.[0-9a-fA-F]+)([pP][+-]?\d+)?$/

/** UTF-8 bytes of a code point up to 2^31 (Lua's \u{…}), as a string of byte values. */
function utf8Bytes(cp: number): string {
  if (cp < 0x80) return String.fromCharCode(cp)
  const bytes: number[] = []
  let first = 0x3f
  while (cp > first) {
    bytes.unshift(0x80 | (cp & 0x3f))
    cp = Math.floor(cp / 64)
    first >>= 1
  }
  bytes.unshift(((~first << 1) & 0xff) | cp)
  return String.fromCharCode(...bytes)
}

/**
 * Splits Lua 5.4 source into tokens, leaving out comments, as Lua's own lexer does. Throws LuaLexError at anything Lua
 * wouldn't read, so no part of a script goes unchecked.
 */
export function luaTokens(src: string): Token[] {
  const out: Token[] = []
  let i = 0
  let line = 1
  const fail = (message: string): never => { throw new LuaLexError(message, line) }
  /** Skips one line break (\n, \r, \r\n or \n\r) at i, counting the line. */
  const newline = () => {
    const c = src[i]
    i++
    if (isNewline(src[i]) && src[i] !== c) i++
    line++
  }
  /**
   * At a long bracket `[==[` at i: its level, else -1. Outside comments, `[=` without the second bracket is an error,
   * as in Lua.
   */
  const longLevel = (strict: boolean): number => {
    let j = i + 1
    while (src[j] === '=') j++
    if (src[j] === '[') return j - i - 1
    if (strict && j > i + 1) fail('invalid long string delimiter')
    return -1
  }
  /** Reads a long bracket at i with `level`, normalising line breaks; returns its body. */
  const readLong = (level: number, what: string): string => {
    const startLine = line
    i += level + 2
    if (isNewline(src[i])) newline() // a line break straight after the opening bracket isn't part of the text
    let body = ''
    for (;;) {
      if (i >= src.length) throw new LuaLexError(`unfinished long ${what} (starting at line ${startLine})`, line)
      const c = src[i]!
      if (c === ']') {
        let j = i + 1
        while (src[j] === '=') j++
        if (src[j] === ']' && j - i - 1 === level) {
          i = j + 1
          return body
        }
        body += c
        i++
      } else if (isNewline(c)) {
        newline()
        body += '\n'
      } else {
        body += c
        i++
      }
    }
  }

  while (i < src.length) {
    const c = src[i]!
    if (isNewline(c)) { newline(); continue }
    if (isSpace(c)) { i++; continue }
    if (c === '-' && src[i + 1] === '-') {
      i += 2
      if (src[i] === '[') {
        const level = longLevel(false)
        if (level >= 0) { readLong(level, 'comment'); continue }
      }
      while (i < src.length && !isNewline(src[i])) i++
      continue
    }
    if (c === '[') {
      const level = longLevel(true)
      if (level >= 0) {
        const start = line
        out.push({ t: 'string', v: readLong(level, 'string'), escaped: false, line: start })
        continue
      }
    }
    if (c === '"' || c === "'") {
      const start = line
      i++
      let value = ''
      let escaped = false
      for (;;) {
        if (i >= src.length) fail('unfinished string')
        const s = src[i]!
        if (s === c) { i++; break }
        if (isNewline(s)) fail('unfinished string')
        if (s !== '\\') { value += s; i++; continue }
        escaped = true
        i++
        const e = src[i]
        const simple: Record<string, string> = { a: '\x07', b: '\b', f: '\f', n: '\n', r: '\r', t: '\t', v: '\v', '\\': '\\', '"': '"', "'": "'" }
        if (e !== undefined && e in simple) { value += simple[e]; i++; continue }
        if (isNewline(e)) { newline(); value += '\n'; continue }
        if (e === 'x') {
          if (!isHex(src[i + 1]) || !isHex(src[i + 2])) fail('hexadecimal digit expected in \\x escape')
          value += String.fromCharCode(parseInt(src.slice(i + 1, i + 3), 16))
          i += 3
          continue
        }
        if (e === 'z') {
          i++
          while (i < src.length && isSpace(src[i])) { if (isNewline(src[i])) newline(); else i++ }
          continue
        }
        if (e === 'u') {
          const m = /^\{([0-9a-fA-F]+)\}/.exec(src.slice(i + 1, i + 1 + 64))
          if (!m) fail('malformed \\u{…} escape')
          const cp = parseInt(m![1]!, 16)
          if (!(cp <= 0x7fffffff)) fail('UTF-8 value too large in \\u{…} escape')
          value += utf8Bytes(cp)
          i += 1 + m![0].length
          continue
        }
        if (isDigit(e)) {
          const d = /^\d{1,3}/.exec(src.slice(i, i + 3))![0]
          if (Number(d) > 255) fail('decimal escape too large')
          value += String.fromCharCode(Number(d))
          i += d.length
          continue
        }
        fail('invalid escape sequence')
      }
      out.push({ t: 'string', v: value, escaped, line: start })
      continue
    }
    if (isDigit(c) || (c === '.' && isDigit(src[i + 1]))) {
      // As Lua's read_numeral: hex digits and dots, a sign only straight after the exponent mark (e for decimal, p
      // for hex), and a letter touching the end makes the whole thing malformed.
      const start = i
      const expo = c === '0' && (src[i + 1] === 'x' || src[i + 1] === 'X') ? 'pP' : 'eE'
      i += expo === 'pP' ? 2 : 1
      for (;;) {
        const d = src[i]
        if (d !== undefined && expo.includes(d)) {
          i++
          if (src[i] === '+' || src[i] === '-') i++
        } else if (isHex(d) || d === '.') {
          i++
        } else {
          break
        }
      }
      if (isAlpha(src[i])) i++
      const text = src.slice(start, i)
      if (!(expo === 'pP' ? HEX : DECIMAL).test(text)) fail(`malformed number near '${text}'`)
      out.push({ t: 'number', v: text, line })
      continue
    }
    if (isAlpha(c)) {
      const start = i
      while (isAlnum(src[i])) i++
      out.push({ t: 'name', v: src.slice(start, i), line })
      continue
    }
    const op = OPS3.find((o) => src.startsWith(o, i)) ?? OPS2.find((o) => src.startsWith(o, i)) ?? (OPS1.has(c) ? c : undefined)
    if (!op) fail(`unexpected symbol '${c.charCodeAt(0) < 0x20 || c.charCodeAt(0) > 0x7e ? `\\u{${c.codePointAt(0)!.toString(16)}}` : c}'`)
    out.push({ t: 'op', v: op!, line })
    i += op!.length
  }
  return out
}

const isOp = (tok: Token | undefined, v: string) => tok?.t === 'op' && tok.v === v
const isName = (tok: Token | undefined, v?: string) => tok?.t === 'name' && (v === undefined || tok.v === v)
/** The name at `i` is a field (`x.name`, `x:name`), not a variable. */
const isField = (tokens: Token[], i: number) => isOp(tokens[i - 1], '.') || isOp(tokens[i - 1], ':')

/**
 * The call `require("name")` / `require "name"` starting at token `i` (the `require` name): the module's name and the
 * index of its last token, or null when the argument isn't one string written out without escapes.
 */
function requireCall(tokens: Token[], i: number): { module: string; end: number } | null {
  const a = tokens[i + 1]
  if (a?.t === 'string') return a.escaped ? null : { module: a.v, end: i + 1 }
  const s = tokens[i + 2]
  if (isOp(a, '(') && s?.t === 'string' && !s.escaped && isOp(tokens[i + 3], ')')) return { module: s.v, end: i + 3 }
  return null
}

/** The token after an expression ends the statement, so the expression is the whole value (not `x or y`, `x.y`, `x()`). */
const endsStatement = (next: Token | undefined) => !next || isOp(next, ';') || (next.t === 'name' && next.v !== 'and' && next.v !== 'or')

/**
 * `.subscribe("topic", …)` at token `i` (the `.`): the topic's string token index, or null when the call isn't
 * written out that way.
 */
function subscribeCall(tokens: Token[], i: number): number | null {
  if (!isOp(tokens[i], '.') || !isName(tokens[i + 1], 'subscribe') || !isOp(tokens[i + 2], '(')) return null
  const arg = tokens[i + 3]
  if (arg?.t !== 'string' || !(isOp(tokens[i + 4], ',') || isOp(tokens[i + 4], ')'))) return null
  return i + 3
}

/** Checks one .lua file (see the top of this file). */
export function checkScript(file: string, src: string): ScriptCheck {
  const topics: LiteralTopic[] = []
  const errors: string[] = []
  const problems: string[] = []
  let tokens: Token[]
  try {
    tokens = luaTokens(src)
  } catch (error) {
    if (!(error instanceof LuaLexError)) throw error
    errors.push(`${file}:${error.line}: ${error.message}; Facekit reads every script in full and refuses one it can't read`)
    return { topics, errors, problems }
  }
  const error = (tok: Token, text: string) => errors.push(`${file}:${tok.line}: ${text}`)
  const problem = (tok: Token, text: string) => problems.push(`${file}:${tok.line}: ${text}`)
  /** Tokens already accounted for: accepted bindings, require calls and subscriptions. */
  const handled = new Set<number>()
  const accept = (topicIndex: number) => {
    const arg = tokens[topicIndex] as Extract<Token, { t: 'string' }>
    handled.add(topicIndex - 2) // subscribe
    handled.add(topicIndex)
    if (arg.escaped) problem(arg, 'write the topic name without escapes, like "timeSecond"')
    else topics.push({ name: arg.v, file, line: arg.line })
  }

  // Names that hold dataman or topic: their own, and locals set from require("dataman") / require("topic").
  const modules = new Set(SUBSCRIBERS)
  for (let i = 0; i < tokens.length; i++) {
    if (!isName(tokens[i], 'require') || isField(tokens, i)) continue
    const call = requireCall(tokens, i)
    if (!call || !SUBSCRIBERS.has(call.module)) continue
    const bound = tokens[i - 2]
    if (isOp(tokens[i - 1], '=') && isName(bound) && isName(tokens[i - 3], 'local') && endsStatement(tokens[call.end + 1])) {
      modules.add((bound as { v: string }).v)
      handled.add(i - 2)
      handled.add(i)
    }
  }

  for (let i = 0; i < tokens.length; i++) {
    const tok = tokens[i]!
    if (tok.t === 'string') {
      // The names as text, to look them up some other way (t["subscribe"]).
      if (!handled.has(i) && (tok.v === 'subscribe' || SUBSCRIBERS.has(tok.v))) problem(tok, `the text "${tok.v}" could reach dataman in a way Facekit can't follow`)
      continue
    }
    if (tok.t !== 'name') continue
    if (isField(tokens, i)) {
      if (tok.v === 'dump') error(tok, 'string.dump isn\'t allowed: it turns functions into code to load')
      else if (tok.v === 'subscribe' && !handled.has(i)) problem(tok, 'subscribe is used other than as dataman.subscribe("topicName", …) with the topic written out in quotes, so the topic can\'t be checked')
      continue
    }
    const banned = BANNED.get(tok.v)
    if (banned) {
      error(tok, `${tok.v} isn't allowed in a face's script: it ${banned}, so Facekit couldn't tell what the script does`)
      continue
    }
    if (tok.v === 'require') {
      const call = requireCall(tokens, i)
      if (!call) {
        error(tok, 'require is used other than as require("module") with the module\'s name written out; write local lvgl = require("lvgl")')
        continue
      }
      for (let j = i + 1; j <= call.end; j++) handled.add(j)
      if (!BAND_MODULES.has(call.module)) {
        error(tok, `require("${call.module}"): only the band's modules can be required (${[...BAND_MODULES].join(', ')}); Lua's own libraries are already there as globals`)
        continue
      }
      if (!SUBSCRIBERS.has(call.module) || handled.has(i)) continue
      // `require("dataman").subscribe("timeSecond", …)`
      const topic = subscribeCall(tokens, call.end + 1)
      if (topic !== null) { accept(topic); continue }
      problem(tok, `require("${call.module}") is used in a way Facekit can't follow; write local ${call.module} = require("${call.module}") and call ${call.module}.subscribe("topicName", …)`)
      continue
    }
    if (tok.v === 'subscribe') {
      if (!handled.has(i)) problem(tok, 'subscribe is used other than as dataman.subscribe("topicName", …) with the topic written out in quotes, so the topic can\'t be checked')
      continue
    }
    if (modules.has(tok.v) && !handled.has(i)) {
      const topic = subscribeCall(tokens, i + 1)
      if (topic !== null) { accept(topic); continue }
      if (isField(tokens, i + 2) && isName(tokens[i + 2], 'subscribe')) continue // the subscribe is refused on its own
      problem(tok, `${tok.v} is used other than as ${tok.v}.subscribe("topicName", …), so its subscriptions can't be checked; set it once with local ${tok.v} = require("…") and don't pass it around, index it or reuse its name`)
    }
  }
  return { topics, errors, problems }
}
