import { describe, expect, it } from 'vitest'
import { checkLuaSource, LUA_STEP_BUDGET, runLua } from '../src/lua/run.ts'
import { checkSubscriptions } from '../src/lua/topics.ts'
import { DEFAULT_SIMULATION } from '../src/format/sources.ts'
import type { PackedFile } from '../src/format/pack.ts'

const file = (name: string, text: string): PackedFile => ({ name, body: new TextEncoder().encode(text) })
const run = (text: string, extra: PackedFile[] = []) => runLua([file('_lua/main.lua', text), ...extra], '_lua/main.lua', { ...DEFAULT_SIMULATION, time: '2026-07-14T19:16:05', battery: 63 })

describe('Lua preview runtime', () => {
  it('records what the script draws, with band data ×256 and the simulated clock', async () => {
    const result = await run(`
      local lvgl = require("lvgl")
      local dataman = require("dataman")
      local root = lvgl.Object(nil, { w = 212, h = 520, bg_opa = 0 })
      local label = lvgl.Label(root, { x = 10, y = 20, text = "?" })
      local box = root:Object { x = 5, y = 6, w = 7, h = 8 }
      box:add_flag(lvgl.FLAG.HIDDEN)
      dataman.subscribe("systemStatusBattery", label, function(obj, value) obj:set { text = os.date("%H:%M") .. " " .. value // 256 } end)
    `)
    expect(result.error).toBeUndefined()
    expect(result.roots).toHaveLength(1)
    const [label, box] = result.roots[0]!.children
    expect(label).toMatchObject({ kind: 'label', props: { x: 10, y: 20, text: '19:16 63' } })
    expect(box).toMatchObject({ kind: 'obj', hidden: true, props: { w: 7 } })
  })

  it('runs timers for a second and reports the ones that never pause', async () => {
    const result = await run(`
      local lvgl = require("lvgl")
      local root = lvgl.Object(nil, {})
      local n = 0
      lvgl.Timer { period = 100, cb = function() n = n + 1 root:set { w = n } end }
    `)
    expect(result.roots[0]!.props.w).toBe(10)
    expect(result.timers).toBe(1)
    expect(result.screenCallback).toBe(false)
  })

  it('reads and writes files next to the script, and keeps scripts inside the face folder', async () => {
    const result = await run(`
      local lvgl = require("lvgl")
      local f = io.open(SCRIPT_PATH .. "best.txt", "r")
      local best = f:read("a") f:close()
      local out = io.open(SCRIPT_PATH .. "best.txt", "w") out:write("9") out:close()
      local again = io.open(SCRIPT_PATH .. "best.txt", "r"):read("a")
      lvgl.Label(nil, { text = best .. again })
      io.open("/etc/passwd", "r")
    `, [file('_lua/best.txt', '4')])
    expect(result.roots[0]!.props.text).toBe('49')
    expect(result.notes.join(' ')).toContain('reaches outside the face\'s own folder')
  })

  it('reports errors with the script line, and notes APIs it does not know', async () => {
    const broken = await run('local lvgl = require("lvgl")\nlvgl.Object(nil, {})\nlocal x = nil\nx.y = 1\n')
    expect(broken.error).toBe('main.lua:4: attempt to index a nil value (local \'x\')')
    expect(broken.roots).toHaveLength(1)
    const unknown = await run('local lvgl = require("lvgl")\nlocal o = lvgl.Object(nil, {})\no:fly()\nlvgl.Teleport()\n')
    expect(unknown.error).toBeUndefined()
    expect(unknown.notes).toEqual(["obj:fly() isn't known to the preview; it does nothing there", "lvgl.Teleport isn't known to the preview"])
  })
})

describe('dataman topics', () => {
  it('lists the topics a script subscribes to, including names built at run time', async () => {
    const result = await run(`
      local dataman = require("dataman")
      for _, n in ipairs({ "timeSecond", "batteryLevel", "timeSecond" }) do dataman.subscribe(n, nil, function() end) end
      require("topic").subscribe("someTopic", 1000, function() end)
    `)
    expect(result.topics).toEqual(['timeSecond', 'batteryLevel', 'someTopic'])
  })

  it('fails dataman subscriptions in an app, as the band does', async () => {
    const files = [file('_lua/main.lua', 'local ok, err = pcall(require("dataman").subscribe, "timeSecond", nil, function() end)\nassert(not ok and err:find("null dataman"))')]
    const result = await runLua(files, '_lua/main.lua', DEFAULT_SIMULATION, 'app')
    expect(result.error).toBeUndefined()
    expect(result.notes.some((n) => n.includes('null dataman'))).toBe(true)
  })

  it('finds quoted topic names in code that may never run, but not in comments', () => {
    const check = checkSubscriptions('main.lua', `
      local dm = require("dataman")
      local function later() dm.subscribe("healthHeartRate", nil, f) end
      -- dataman.subscribe("commentedOut", nil, f)
      --[==[ dataman.subscribe(name, nil, f) ]==]
      dm:subscribe([[timeSecond]], nil, f)
      local h = require("topic").subscribe('sensor_accel', 0, function(topic, status, value) end)
      handle:unsubscribe()
    `)
    expect(check.problems).toEqual([])
    expect(check.topics.map((t) => [t.name, t.line])).toEqual([['healthHeartRate', 3], ['timeSecond', 6], ['sensor_accel', 7]])
  })

  it('refuses subscriptions whose topic it cannot read from the source', () => {
    const problems = (code: string) => checkSubscriptions('main.lua', `local dataman = require("dataman")\n${code}`).problems
    // A topic in a variable, only on an afternoon: the preview at 10:08 never runs it.
    expect(problems('if os.date("%H") == "14" then local t = "weatherCondition"; dataman.subscribe(t, nil, f) end')).toEqual([
      'main.lua:2: subscribe is used other than as .subscribe("topicName", …) with the topic written out in quotes, so the topic can\'t be checked',
    ])
    expect(problems('dataman.subscribe("weather" .. "Condition", nil, f)')).toHaveLength(1)
    expect(problems('local sub = dataman.subscribe\nsub("weatherCondition", nil, f)')).toHaveLength(1)
    expect(problems('dataman.subscribe("\\116imeSecond", nil, f)')).toEqual(['main.lua:2: write the topic name without escapes, like "timeSecond"'])
    expect(problems('dataman["sub" .. "scribe"]("weatherCondition", nil, f)')).toEqual([
      'main.lua:2: dataman is used other than as dataman.subscribe("topicName", …), so its subscriptions can\'t be checked',
    ])
    expect(problems('local d = dataman\nd.subscribe("timeSecond", nil, f)')).toHaveLength(1)
    expect(problems('local t = { dm = require("dataman") }\nt.dm[k](v)')).toHaveLength(1)
    expect(problems('local r = require\nlocal dm2 = r("dataman")')).toHaveLength(2)
    expect(problems('local m = require("data" .. "man")')).toHaveLength(1)
    expect(problems('_G.dataman[k](v)')).toHaveLength(1)
  })

  it('reads long strings as Lua does, so a long-string topic is checked by its real name', () => {
    const check = checkSubscriptions('main.lua', 'local dataman = require("dataman")\ndataman.subscribe([==[\nweatherCondition]==], nil, f)')
    expect(check.problems).toEqual([])
    expect(check.topics.map((t) => t.name)).toEqual(['weatherCondition'])
  })
})

describe('Lua step budget', () => {
  it('ends an endless loop with an error instead of hanging', async () => {
    const result = await run('while true do end')
    expect(result.error).toMatch(new RegExp(`^main\\.lua:1: the script ran for more than ${LUA_STEP_BUDGET / 1_000_000} million steps`))
  })

  it('is not swallowed by pcall, and covers timers', async () => {
    expect((await run('while true do pcall(function() while true do end end) end')).error).toMatch(/million steps/)
    const timer = await run('local lvgl = require("lvgl")\nlvgl.Timer({ period = 100, cb = function() while true do end end })')
    expect(timer.error).toMatch(/^timer: main\.lua:2: the script ran for more than/)
  })

  it('keeps the script away from debug, so it cannot lift the budget', async () => {
    expect((await run('debug.sethook()')).error).toMatch(/global 'debug'/)
  })
})

describe('Lua source checks', () => {
  it('rejects syntax errors with the line', async () => {
    expect((await checkLuaSource('main.lua', 'local x = = 1')).errors).toEqual(["lua/main.lua:1: unexpected symbol near '='"])
  })

  it('warns about calls a face should not make, but not in comments', async () => {
    const { errors, warnings } = await checkLuaSource('main.lua', '-- os.remove is not used\nos.execute("ls")\nlocal f = load("return 1")\nio.open("/tmp/x")\n')
    expect(errors).toEqual([])
    expect(warnings).toEqual([
      "lua/main.lua: os.execute isn't allowed in faces; the store will refuse it",
      "lua/main.lua: load isn't allowed in faces; the store will refuse it",
      'lua/main.lua: io.open with a literal path; open files as SCRIPT_PATH .. "name.txt" so they stay in the face\'s folder',
    ])
    expect((await checkLuaSource('main.lua', 'local t = lvgl.Image(root, {})\nobj:load()\n')).warnings).toEqual([])
  })
})
