// Runs a face's Lua script against Facekit's stand-in band runtime (lua/runtime.lua) and returns what it drew.
import { readFile } from 'node:fs/promises'
import { spawn } from 'node:child_process'
import { LuaFactory } from 'wasmoon'
import type { PackedFile } from '../format/pack.ts'
import { decodeLvglImage } from '../format/lvgl.ts'
import { sourceValue, type Simulation } from '../format/sources.ts'
import { assetPath } from '../paths.ts'
import { checkScript, luaTokens, type LiteralTopic, type Token } from './topics.ts'

/** One object the script created, with its properties as the script set them. */
export interface LuaNode {
  kind: string
  hidden: boolean
  props: Record<string, unknown>
  children: LuaNode[]
}

export interface LuaRun {
  /** Top-level objects (created with a nil parent), in creation order. */
  roots: LuaNode[]
  /** What the script did that the preview can't show or the band won't like. */
  notes: string[]
  /** Topic names the script subscribed to (dataman.subscribe, topic.subscribe), in order. */
  topics: string[]
  timers: number
  /** The script defines ScreenStateChangedCB. */
  screenCallback: boolean
  /** Load or runtime error, as "main.lua:12: message", or the limit the run hit. Never empty when present. */
  error?: string
}

/** Lua steps (VM instructions) a script's own code may take in one run, including its first second on screen. */
export const LUA_STEP_BUDGET = 20_000_000

/** Folder packed files sit in; scripts reach them through SCRIPT_PATH. */
export const LUA_ROOT = '_lua/'

const hour = (s: Simulation) => sourceValue('hour', s)
const minute = (s: Simulation) => sourceValue('minute', s)
const second = (s: Simulation) => sourceValue('second', s)

/**
 * dataman topics a Band 10 has been seen to deliver (checked 2026-12-10, subscribing in a face), with what the preview
 * sends for each. Values reach scripts ×256, as on the band. A face that subscribes to anything else can crash the band
 * as it loads, and because the active face loads at every boot, the band keeps rebooting until it is factory reset
 * (this happened on 2026-12-09). Add a name here only after a band has shown it working. Lua apps can't use any of
 * them: dataman isn't available to apps on the band (every subscribe fails with "null dataman").
 */
const TOPICS: Record<string, (s: Simulation) => number> = {
  timeSecond: second,
  timeSecondLow: (s) => second(s) % 10,
  timeMinute: (s) => minute(s) + second(s) / 60, // fractional: 46.7 at 46:42, for smooth hands
  timeMinuteHigh: (s) => Math.floor(minute(s) / 10),
  timeMinuteLow: (s) => minute(s) % 10,
  timeHour: (s) => hour(s) + minute(s) / 60, // fractional: 5.77 at 5:46
  timeHourHigh: (s) => Math.floor(hour(s) / 10),
  timeHourLow: (s) => hour(s) % 10,
  dateDay: (s) => sourceValue('day', s),
  dateWeek: (s) => sourceValue('weekday', s), // Thursday = 4
  dateMonth: (s) => sourceValue('month', s),
  dateYear: (s) => sourceValue('year', s),
  systemStatusBattery: (s) => s.battery,
  systemStatusCharge: (s) => sourceValue('charging', s),
  systemStatusBluetooth: (s) => Number(s.bluetooth),
  systemStatusDisturb: (s) => Number(s.dnd),
  healthStepCount: (s) => s.steps,
  healthStepTarget: (s) => sourceValue('stepGoal', s),
  healthStepProgress: (s) => Math.floor((s.steps * 100) / Math.max(1, sourceValue('stepGoal', s))),
  healthCalorieValue: (s) => s.calories,
  healthCalorieTarget: (s) => sourceValue('calorieGoal', s),
  healthHeartRate: (s) => s.heartRate,
  healthOxygenSpO2: (s) => sourceValue('spo2', s), // 0x7fffffff (8388608 after ÷256) when there's no reading
  healthPressureIndex: (s) => s.stress, // also 0x7fffffff without a reading
  healthStandCount: (s) => s.standCount,
  healthStandTarget: () => 12,
  healthSleepDuration: (s) => s.sleepHours, // hours, fractional
  healthExerciseDuration: (s) => sourceValue('exerciseMinutes', s),
  weatherCurrentTemperature: (s) => s.temperature,
  weatherTodayTemperatureMax: (s) => sourceValue('tempMax', s),
  weatherTodayTemperatureMin: (s) => sourceValue('tempMin', s),
  weatherTemperatureUnit: () => 0, // 0 = °C
  weatherCurrentHumidity: (s) => sourceValue('humidity', s),
  weatherCurrentUVIndex: (s) => sourceValue('uv', s),
  weatherCurrentAirQualityIndex: (s) => sourceValue('aqi', s),
  weatherCurrentSunRiseHour: (s) => sourceValue('sunriseHour', s),
  weatherCurrentSunSetHour: (s) => sourceValue('sunsetHour', s),
}

export const CONFIRMED_TOPICS: ReadonlySet<string> = new Set(Object.keys(TOPICS))

/** What a Band 10 did with names it doesn't deliver, and what to use instead. */
const TOPIC_ADVICE: Record<string, string> = {
  batteryLevel: 'the band rejects it; use systemStatusBattery',
  weatherCondition: 'the band rejects it',
  healthCalorie: 'the band sends nothing; use healthCalorieValue',
  healthSleepScore: 'the band sends nothing',
}

/** Why a topic isn't confirmed, when a band has shown it, as "name (reason)". */
export function describeTopic(name: string): string {
  const advice = TOPIC_ADVICE[name] ?? (/String/.test(name) ? "text topics send a number that isn't text" : undefined)
  return advice ? `"${name}" (${advice})` : `"${name}"`
}

let runtime: string | undefined
let sandbox: string | undefined

/** Seconds a run may take in all, however it spends them (steps can't count time spent inside one library call). */
export const LUA_TIME_LIMIT_MS = 20_000

/** Memory a run's Lua state may allocate. */
const LUA_MEMORY_MAX = 256 * 1024 * 1024

/** The folder packed files sit under in a run's file system (SCRIPT_PATH is this plus the script's own folder). */
const RUN_DIR = '/face/'

/** What lua/run.mjs writes before its reply, after anything the script printed. */
const REPLY_MARK = '\n\u0000omb-reply\u0000'

const chunkName = (script: string) => script.slice(script.lastIndexOf('/') + 1)

export interface RunOptions {
  /** Simulated time to let timers run after the script loads, in ms. Default 1000. */
  settleMs?: number
  /**
   * Topics a face-mode script may subscribe to; subscribing to any other is a runtime error. Default: the confirmed
   * ones (CONFIRMED_TOPICS). App-mode scripts get dataman's "null dataman" instead.
   */
  allowedTopics?: Iterable<string>
  /** Wall-clock limit for the whole run. Default LUA_TIME_LIMIT_MS. */
  timeLimitMs?: number
}

/**
 * Runs `script` (a packed file's name) as the band would when the face appears (or, for 'app', when the app opens),
 * then lets it settle for 1 s. The script runs in a child process with a step budget, a memory cap and a wall-clock
 * limit, so whatever it does, the run ends; when it ends early, `error` says why.
 */
export async function runLua(files: PackedFile[], script: string, sim: Simulation, mode: 'face' | 'app' = 'face', options: RunOptions = {}): Promise<LuaRun> {
  const source = files.find((f) => f.name === script)
  if (!source) throw new Error(`No packed file is named "${script}"`)
  runtime ??= await readFile(assetPath('lua/runtime.lua'), 'utf8')
  sandbox ??= await readFile(assetPath('lua/sandbox.lua'), 'utf8')
  const sizes: Record<string, { w: number; h: number }> = {}
  for (const f of files) {
    if (!f.name.endsWith('.bin') || f.body[0] !== 0x19) continue
    try {
      const img = decodeLvglImage(f.body)
      sizes[f.name.slice(LUA_ROOT.length)] = { w: img.width, h: img.height }
    } catch { /* not an image */ }
  }
  const config = {
    runtime,
    source: new TextDecoder().decode(source.body),
    chunk: `@${chunkName(script)}`,
    settle: options.settleMs ?? 1000,
    budget: LUA_STEP_BUDGET,
    app: mode === 'app',
    topics: Object.fromEntries(Object.entries(TOPICS).map(([k, f]) => [k, f(sim)])),
    allowed: Object.fromEntries([...(options.allowedTopics ?? CONFIRMED_TOPICS)].map((t) => [t, true])),
    now: Math.floor(Date.parse(`${sim.time}Z`) / 1000),
    imageSizes: sizes,
    scriptPath: `${RUN_DIR}${script.slice(0, script.lastIndexOf('/') + 1)}`,
  }
  // The run's file system needs the script's folder even when nothing is packed beside it.
  const mounted = files.length ? files : [{ name: `${LUA_ROOT}.keep`, body: new Uint8Array() }]
  const limit = options.timeLimitMs ?? LUA_TIME_LIMIT_MS
  const stopped = (error: string): LuaRun => ({ roots: [], notes: [], topics: [], timers: 0, screenCallback: false, error })
  const request = JSON.stringify({
    files: mounted.map((f) => ({ name: f.name, base64: Buffer.from(f.body).toString('base64') })), dir: RUN_DIR, sandbox, config, memoryMax: LUA_MEMORY_MAX,
  })
  type Reply = { json?: string; failure?: string; memoryRefused?: boolean }
  const reply = await new Promise<Reply | 'timeout'>((resolve) => {
    const child = spawn(process.execPath, [assetPath('lua/run.mjs')], { stdio: ['pipe', 'pipe', 'pipe'] })
    let out = ''
    let err = ''
    const timer = setTimeout(() => { child.kill('SIGKILL'); resolve('timeout') }, limit)
    child.stdout.setEncoding('utf8').on('data', (d: string) => { out += d })
    child.stderr.setEncoding('utf8').on('data', (d: string) => { err += d })
    child.on('error', (e) => { clearTimeout(timer); resolve({ failure: `couldn't start the Lua run: ${e.message}` }) })
    child.on('close', (code) => {
      clearTimeout(timer)
      try {
        const at = out.lastIndexOf(REPLY_MARK)
        if (at < 0) throw new Error('no reply')
        resolve(JSON.parse(out.slice(at + REPLY_MARK.length)) as Reply)
      } catch {
        resolve({ failure: `the Lua run stopped (exit code ${code})${err.trim() ? `: ${err.trim().split('\n').slice(-3).join(' ')}` : ''}` })
      }
    })
    child.stdin.on('error', () => { /* the child exited early; reported on close */ })
    child.stdin.end(request)
  })
  if (reply === 'timeout') {
    return stopped(`${chunkName(script)}: the script ran for more than ${limit / 1000} seconds (an endless loop, or a very slow pattern match?); the band would hang on it too`)
  }
  const memory = `${chunkName(script)}: the script ran out of memory (it asked for more than ${LUA_MEMORY_MAX / 1024 / 1024} MB in all); the band has far less`
  if (reply.failure !== undefined) return stopped(`${chunkName(script)}: ${reply.failure}${reply.memoryRefused ? ` (${memory})` : ''}`)
  const result = JSON.parse(reply.json!) as LuaRun
  // error("", 0) stops a script with an empty message; it's an error all the same.
  if (result.error !== undefined && !result.error.trim()) result.error = `${chunkName(script)}: the script stopped with an error that has no message`
  // Hitting the memory cap fails the run even when the script caught the error and carried on.
  if (reply.memoryRefused && result.error === undefined) result.error = memory
  return result
}

let factory: LuaFactory | undefined

export interface SourceCheck {
  /** Syntax errors and code Facekit refuses (src/lua/topics.ts), as "lua/main.lua:12: …". */
  errors: string[]
  warnings: string[]
  /** Topics written out in subscriptions. */
  topics: LiteralTopic[]
  /** Uses of dataman or topic the check can't follow, as "main.lua:12: …" (fatal in a face). */
  problems: string[]
}

const OS_BANNED = new Set(['remove', 'rename', 'execute', 'exit', 'getenv', 'tmpname'])
const IO_BANNED = new Set(['popen', 'lines', 'input', 'output'])

/**
 * Static checks of one .lua file: it must parse as Lua 5.4, must pass the fail-closed check of src/lua/topics.ts, and
 * gets warnings for calls a face has no business making. Nothing in the file runs.
 */
export async function checkLuaSource(name: string, text: string): Promise<SourceCheck> {
  const errors: string[] = []
  const warnings: string[] = []
  factory ??= new LuaFactory()
  const lua = await factory.createEngine()
  try {
    lua.global.set('SRC', text)
    lua.global.set('CHUNK', `@${name}`)
    const err = await lua.doString('local _, err = load(SRC, CHUNK, "t") return err') as string | null
    if (err) errors.push(`lua/${err}`)
  } finally {
    lua.global.close()
  }
  const check = checkScript(name, text)
  errors.push(...check.errors.map((e) => `lua/${e}`))
  let tokens: Token[] = []
  try { tokens = luaTokens(text) } catch { /* reported above */ }
  const seen = new Set<string>()
  const warn = (text: string) => { if (!seen.has(text)) { seen.add(text); warnings.push(text) } }
  for (let i = 0; i + 2 < tokens.length; i++) {
    const [a, dot, b] = [tokens[i]!, tokens[i + 1]!, tokens[i + 2]!]
    if (a.t !== 'name' || b.t !== 'name' || dot.t !== 'op' || dot.v !== '.' || (i > 0 && tokens[i - 1]!.t === 'op' && ['.', ':'].includes((tokens[i - 1] as { v: string }).v))) continue
    if ((a.v === 'os' && OS_BANNED.has(b.v)) || (a.v === 'io' && IO_BANNED.has(b.v))) warn(`lua/${name}: ${a.v}.${b.v} isn't allowed in faces; the store will refuse it`)
    const arg = tokens[i + 4]
    if (a.v === 'io' && b.v === 'open' && tokens[i + 3]?.t === 'op' && (tokens[i + 3] as { v: string }).v === '(' && arg?.t === 'string') {
      warn(`lua/${name}: io.open with a literal path; open files as SCRIPT_PATH .. "name.txt" so they stay in the face's folder`)
    }
  }
  return { errors, warnings, topics: check.topics, problems: check.problems }
}
