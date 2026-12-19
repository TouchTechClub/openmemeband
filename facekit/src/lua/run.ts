// Runs a face's Lua script against Facekit's stand-in band runtime (lua/runtime.lua) and returns what it drew.
import { readFile } from 'node:fs/promises'
import { LuaFactory, type LuaEngine } from 'wasmoon'
import type { PackedFile } from '../format/pack.ts'
import { decodeLvglImage } from '../format/lvgl.ts'
import { sourceValue, type Simulation } from '../format/sources.ts'
import { assetPath } from '../paths.ts'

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
  /** Load or runtime error, as "main.lua:12: message". */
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

let factory: LuaFactory | undefined
let runtime: string | undefined
let runs = 0

async function engine(files: PackedFile[]): Promise<{ lua: LuaEngine; dir: string }> {
  factory ??= new LuaFactory()
  runtime ??= await readFile(assetPath('lua/runtime.lua'), 'utf8')
  // Each run gets its own folder in the shared in-memory file system, so files a script writes don't leak.
  const dir = `/run${++runs}/`
  for (const file of files) await factory.mountFile(`${dir}${file.name}`, file.body)
  if (!files.length) await factory.mountFile(`${dir}${LUA_ROOT}.keep`, new Uint8Array())
  return { lua: await factory.createEngine({ injectObjects: false, enableProxy: false, traceAllocations: false }), dir }
}

const chunkName = (script: string) => script.slice(script.lastIndexOf('/') + 1)

/**
 * Runs `script` (a packed file's name) as the band would when the face appears (or, for 'app', when the app opens),
 * then lets it settle for 1 s.
 */
export async function runLua(files: PackedFile[], script: string, sim: Simulation, mode: 'face' | 'app' = 'face', settleMs = 1000): Promise<LuaRun> {
  const source = files.find((f) => f.name === script)
  if (!source) throw new Error(`No packed file is named "${script}"`)
  const { lua, dir } = await engine(files)
  try {
    const topics = Object.fromEntries(Object.entries(TOPICS).map(([k, f]) => [k, f(sim)]))
    const sizes: Record<string, { w: number; h: number }> = {}
    for (const f of files) {
      if (!f.name.endsWith('.bin') || f.body[0] !== 0x19) continue
      try {
        const img = decodeLvglImage(f.body)
        sizes[f.name.slice(LUA_ROOT.length)] = { w: img.width, h: img.height }
      } catch { /* not an image */ }
    }
    lua.global.set('SCRIPT_PATH', `${dir}${script.slice(0, script.lastIndexOf('/') + 1)}`)
    lua.global.set('OMB_TOPICS', topics)
    lua.global.set('OMB_NOW', Math.floor(Date.parse(`${sim.time}Z`) / 1000))
    lua.global.set('OMB_IMAGE_SIZES', sizes)
    lua.global.set('OMB_SOURCE', new TextDecoder().decode(source.body))
    lua.global.set('OMB_CHUNK', `@${chunkName(script)}`)
    lua.global.set('OMB_SETTLE', settleMs)
    lua.global.set('OMB_APP', mode === 'app')
    lua.global.set('OMB_BUDGET', LUA_STEP_BUDGET)
    await lua.doString(runtime!)
    // The script's own code (chunks named "@…") runs on a step budget, so an endless loop ends with an error instead
    // of hanging the build. Past the budget the hook runs at every step, so a pcall around the loop can't swallow it.
    const json = await lua.doString(`
      local sethook, getinfo = debug.sethook, debug.getinfo
      debug = nil
      package.loaded.debug = nil
      local used, every = 0, 1000
      local function guard()
        used = used + every
        if used <= OMB_BUDGET then return end
        if every > 1 then every = 1 sethook(guard, "", 1) end
        if getinfo(2, "S").source:sub(1, 1) == "@" then
          error("the script ran for more than " .. OMB_BUDGET // 1000000 .. " million steps (an endless loop?); the band would hang on it too", 2)
        end
      end
      local chunk, err = load(OMB_SOURCE, OMB_CHUNK, "t")
      if not chunk then return OMB.snapshot(err) end
      sethook(guard, "", every)
      local ok, runErr = xpcall(chunk, function(e) return tostring(e) end)
      local settled, settleErr = true, nil
      if ok then settled, settleErr = pcall(OMB.settle, OMB_SETTLE) end
      sethook()
      if not ok then return OMB.snapshot(runErr) end
      return OMB.snapshot((not settled) and tostring(settleErr) or nil)
    `) as string
    return JSON.parse(json) as LuaRun
  } finally {
    lua.global.close()
  }
}

/** Static checks: the source must parse as Lua 5.4, and must not reach for things a face has no business using. */
export async function checkLuaSource(name: string, text: string): Promise<{ errors: string[]; warnings: string[] }> {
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
  const code = text.replace(/--\[(=*)\[[\s\S]*?\]\1\]/g, '').replace(/--[^\n]*/g, '')
  const banned: [RegExp, string][] = [
    [/\bos\.(remove|rename|execute|exit|getenv|tmpname)\b/, 'os.$1'],
    [/\b(loadstring|dofile|loadfile)\s*\(/, '$1'],
    [/(^|[^.:\w])load\s*\(/, 'load'],
    [/\b(debug|package)\.\w+/, '$&'],
    [/\bio\.(popen|lines|input|output)\b/, 'io.$1'],
  ]
  for (const [pattern, label] of banned) {
    const m = pattern.exec(code)
    if (m) warnings.push(`lua/${name}: ${m[0].trim().replace(pattern, label).replace(/\s*\($/, '')} isn't allowed in faces; the store will refuse it`)
  }
  if (/io\.open\s*\(\s*["']/.test(code)) warnings.push(`lua/${name}: io.open with a literal path; open files as SCRIPT_PATH .. "name.txt" so they stay in the face's folder`)
  return { errors, warnings }
}
