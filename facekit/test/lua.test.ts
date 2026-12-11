import { describe, expect, it } from 'vitest'
import { checkLuaSource, literalTopics, runLua } from '../src/lua/run.ts'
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

  it('finds literal topic names in code that may never run, but not in comments', () => {
    expect(literalTopics(`
      local dm = require("dataman")
      local function later() dm.subscribe("healthHeartRate", nil, f) end
      -- dataman.subscribe("commentedOut", nil, f)
      handle:unsubscribe()
    `)).toEqual(['healthHeartRate'])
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
