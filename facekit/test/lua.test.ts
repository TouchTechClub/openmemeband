import { describe, expect, it } from 'vitest'
import { checkLuaSource, LUA_STEP_BUDGET, runLua } from '../src/lua/run.ts'
import { BAND_MODULES, checkScript, luaTokens, LuaLexError } from '../src/lua/topics.ts'
import { DEFAULT_SIMULATION } from '../src/format/sources.ts'
import type { PackedFile } from '../src/format/pack.ts'

const file = (name: string, text: string): PackedFile => ({ name, body: new TextEncoder().encode(text) })
const SIM = { ...DEFAULT_SIMULATION, time: '2026-07-14T19:16:05', battery: 63 }
const run = (text: string, extra: PackedFile[] = [], options: Parameters<typeof runLua>[4] = {}, mode: 'face' | 'app' = 'face') =>
  runLua([file('_lua/main.lua', text), ...extra], '_lua/main.lua', SIM, mode, options)
/** Each run starts a Lua process, and the budget tests run 20 million steps. */
const SLOW = 60_000
const BUDGET_ERROR = new RegExp(`the script ran for more than ${LUA_STEP_BUDGET / 1_000_000} million steps`)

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
  }, SLOW)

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
  }, SLOW)

  it('reads and writes files next to the script, and keeps scripts inside the face folder', async () => {
    const result = await run(`
      local lvgl = require("lvgl")
      local f = io.open(SCRIPT_PATH .. "best.txt", "r")
      local best = f:read("a") f:close()
      local out = io.open(SCRIPT_PATH .. "best.txt", "w") out:write("9") out:close()
      local again = io.open(SCRIPT_PATH .. "best.txt", "r"):read("a")
      lvgl.Label(nil, { text = best .. again })
      io.open("/etc/passwd", "r")
      SCRIPT_PATH = "/"
      io.open("/etc/passwd", "r")
    `, [file('_lua/best.txt', '4')])
    expect(result.error).toBeUndefined()
    expect(result.roots[0]!.props.text).toBe('49')
    expect(result.notes.filter((n) => n.includes('reaches outside the face\'s own folder'))).toHaveLength(1)
  }, SLOW)

  it('reports errors with the script line, and notes APIs it does not know', async () => {
    const broken = await run('local lvgl = require("lvgl")\nlvgl.Object(nil, {})\nlocal x = nil\nx.y = 1\n')
    expect(broken.error).toBe('main.lua:4: attempt to index a nil value (local \'x\')')
    expect(broken.roots).toHaveLength(1)
    const unknown = await run('local lvgl = require("lvgl")\nlocal o = lvgl.Object(nil, {})\no:fly()\nlvgl.Teleport()\n')
    expect(unknown.error).toBeUndefined()
    expect(unknown.notes).toEqual(["obj:fly() isn't known to the preview; it does nothing there", "lvgl.Teleport isn't known to the preview"])
  }, SLOW)

  it('offers the band modules and nothing else to require, and keeps its own record out of reach', async () => {
    for (const name of BAND_MODULES) expect((await run(`assert(require("${name}"))`)).error).toBeUndefined()
    expect((await run('require("os")')).error).toMatch(/module os isn't available on the band/)
    expect((await run('assert(OMB == nil and OMB_CONFIG == nil and _G == nil and load == nil and rawget == nil and getmetatable == nil and debug == nil and package == nil and string.dump == nil)')).error).toBeUndefined()
    expect((await run('require("dataman").subscribe = function() end')).error).toMatch(/dataman can't be changed/)
  }, SLOW)

  it('caps the memory a script can take', async () => {
    expect((await run('local s = ("x"):rep(1e9)')).error).toMatch(/not enough memory/)
  }, SLOW)

  it('fails a run that hit the memory cap, even when the script caught the error and carried on', async () => {
    const caught = await run('local ok, err = pcall(string.rep, "x", 1e9)\nassert(not ok and err == "not enough memory")\nrequire("lvgl").Label(nil, { text = "fine" })')
    expect(caught.error).toBe('main.lua: the script ran out of memory (it asked for more than 256 MB in all); the band has far less')
    expect(caught.roots).toHaveLength(1)
    // Using plenty of memory within the cap is fine.
    expect((await run('local t = {} for i = 1, 100 do t[i] = ("x"):rep(1e6) end')).error).toBeUndefined()
  }, SLOW)

  it('counts an error with an empty message as an error', async () => {
    expect((await run('error("", 0)')).error).toBe('main.lua: the script stopped with an error that has no message')
    expect((await run('require("lvgl").Timer({ period = 100, cb = function() error("", 0) end })')).error).toBe('timer: an error with no message')
  }, SLOW)
})

describe('dataman topics at run time', () => {
  it('lists the topics a script subscribes to, including names built at run time', async () => {
    const result = await run(`
      local dataman = require("dataman")
      for _, n in ipairs({ "timeSecond", "batteryLevel", "timeSecond" }) do dataman.subscribe(n, nil, function() end) end
      require("topic").subscribe("someTopic", 1000, function() end)
    `, [], { allowedTopics: ['timeSecond', 'batteryLevel', 'someTopic'] })
    expect(result.error).toBeUndefined()
    expect(result.topics).toEqual(['timeSecond', 'batteryLevel', 'someTopic'])
  }, SLOW)

  it('makes a subscription to an unconfirmed topic an error, however the code reaches it', async () => {
    const built = await run('local d = require("dataman")\nlocal n = "weather" .. "Condition"\nd.subscribe(n, nil, function() end)')
    expect(built.error).toMatch(/^main\.lua:3: dataman\.subscribe\("weatherCondition"\): no band has confirmed this topic/)
    const hidden = await run('_ENV["requ" .. "ire"]("data" .. "man")["sub" .. "scribe"]("weatherCondition", nil, function() end)')
    expect(hidden.error).toMatch(/no band has confirmed this topic/)
    expect((await run('require("topic").subscribe("sensor_accel", 0, function() end)')).error).toMatch(/topic\.subscribe\("sensor_accel"\)/)
    expect((await run('require("dataman").subscribe({}, nil, function() end)')).error).toMatch(/dataman\.subscribe\(a table\)/)
    // A script can't catch its way past it: the topic is still refused, and it's still listed.
    const caught = await run('pcall(require("dataman").subscribe, "weatherCondition", nil, print)')
    expect(caught.topics).toEqual(['weatherCondition'])
  }, SLOW)

  it('fails dataman subscriptions in an app, as the band does', async () => {
    const result = await run('local ok, err = pcall(require("dataman").subscribe, "timeSecond", nil, function() end)\nassert(not ok and err:find("null dataman"))', [], {}, 'app')
    expect(result.error).toBeUndefined()
    expect(result.notes.some((n) => n.includes('null dataman'))).toBe(true)
  }, SLOW)
})

describe('Lua step budget and time limit', () => {
  it('ends an endless loop with an error instead of hanging', async () => {
    const result = await run('while true do end')
    expect(result.error).toMatch(new RegExp(`^main\\.lua:1: ${BUDGET_ERROR.source}`))
  }, SLOW)

  it('is not swallowed by pcall, and covers timers', async () => {
    expect((await run('while true do pcall(function() while true do end end) end')).error).toMatch(BUDGET_ERROR)
    const timer = await run('local lvgl = require("lvgl")\nlvgl.Timer({ period = 100, cb = function() while true do end end })')
    expect(timer.error).toMatch(/^timer: main\.lua:2: the script ran for more than/)
  }, SLOW)

  it('covers coroutines, even when the script ignores the error', async () => {
    expect((await run('coroutine.wrap(function() while true do end end)()')).error).toMatch(BUDGET_ERROR)
    expect((await run('coroutine.resume(coroutine.create(function() while true do end end))')).error).toMatch(BUDGET_ERROR)
    expect((await run('local co = coroutine.wrap(function() for i = 1, 3 do coroutine.yield(i) end end)\nassert(co() + co() + co() == 6)')).error).toBeUndefined()
  }, SLOW)

  it('counts the work of coroutines too short to reach a check of their own', async () => {
    // 40,000 workers of about 530 steps each: over 21 million steps in all, though no worker alone gets near a check.
    const many = 'for _ = 1, 40000 do coroutine.wrap(function() local s = 0 for i = 1, 260 do s = s + i end return s end)() end'
    expect((await run(many)).error).toMatch(BUDGET_ERROR)
    const abandoned = 'for _ = 1, 40000 do local co = coroutine.create(function() local s = 0 for i = 1, 260 do s = s + i end coroutine.yield(s) end) coroutine.resume(co) end'
    expect((await run(abandoned)).error).toMatch(BUDGET_ERROR)
    // A tenth of that is well inside the budget.
    expect((await run(many.replace('40000', '4000'))).error).toBeUndefined()
  }, SLOW)

  it('cannot be lifted or switched off by the script', async () => {
    expect((await run('debug.sethook()')).error).toMatch(/global 'debug'/)
    expect((await run('load("while true do end")()')).error).toMatch(/global 'load'/)
    for (const tamper of ['OMB_BUDGET = math.huge', 'error = function() end', 'string.sub = function() return "!" end', 'tostring = nil; string.find = nil']) {
      expect((await run(`${tamper}\nwhile true do end`)).error, tamper).toMatch(BUDGET_ERROR)
    }
  }, SLOW)

  it('stops what the steps cannot count, like one long pattern match, at the time limit', async () => {
    const slow = await run('string.find(("a"):rep(40), ("a*"):rep(20) .. "b")', [], { timeLimitMs: 2000 })
    expect(slow.error).toMatch(/^main\.lua: the script ran for more than 2 seconds/)
  }, SLOW)
})

describe('Lua lexer', () => {
  const values = (src: string) => luaTokens(src).map((t) => (t.t === 'op' ? t.v : t.t === 'number' ? `#${t.v}` : t.t === 'string' ? JSON.stringify(t.v) : t.v))

  it('reads strings with every escape Lua has, including line continuations with CR and CRLF', () => {
    expect(values('x = "a\\\nb" .. "a\\\r\nb" .. "a\\\rb" .. "a\\\n\rb" .. \'\\z\n   c\\x41\\65\\u{48}\\u{20AC}\\\\\\"\'')).toEqual([
      'x', '=', '"a\\nb"', '..', '"a\\nb"', '..', '"a\\nb"', '..', '"a\\nb"', '..', JSON.stringify('cAAH\u00e2\u0082\u00ac\\"'),
    ])
    const tokens = luaTokens('local s = "a\\\r\nb"\r\nlocal t = 1\r\n')
    expect(tokens.at(-1)).toMatchObject({ t: 'number', line: 3 })
  })

  it('reads long strings and comments at every level, normalising line breaks', () => {
    expect(values('--[==[ ]] dataman ]=] ]==] a = [[\r\nx]] .. [=[]]]=] -- [[ not long\nb')).toEqual(['a', '=', '"x"', '..', '"]]"', 'b'])
    expect(values('--[= short comment\nc')).toEqual(['c'])
    expect(luaTokens('a = [[\n\n\n]]\nb').at(-1)).toMatchObject({ v: 'b', line: 5 })
  })

  it('reads numbers as Lua does, so a sign after a hex e is an operator', () => {
    expect(values('0xe+dataman 1e+5 0x1p4 0x.8P-1 3. .5 0xA.8p0 1E-2')).toEqual(['#0xe', '+', 'dataman', '#1e+5', '#0x1p4', '#0x.8P-1', '#3.', '#.5', '#0xA.8p0', '#1E-2'])
  })

  it('refuses whatever Lua would not read', () => {
    for (const bad of ['"\\q"', '"open', '"a\nb"', '[[open', '--[[open', '[=x', 'a @ b', 'a = 1..2', '0xg', '12abc', '1_000', '"\\256"', '"\\xZZ"', '"\\u{110000000}"', 'é = 1', 'x = `y`']) {
      expect(() => luaTokens(bad), bad).toThrow(LuaLexError)
    }
  })
})

describe('Lua source check', () => {
  const check = (code: string) => checkScript('main.lua', code)
  const errors = (code: string) => check(code).errors
  const problems = (code: string) => check(`local dataman = require("dataman")\n${code}`).problems

  it('finds quoted topic names in code that may never run, but not in comments', () => {
    const result = check(`
      local dm = require("dataman")
      local function later() dm.subscribe("healthHeartRate", nil, f) end
      -- dataman.subscribe("commentedOut", nil, f)
      --[==[ dataman.subscribe(name, nil, f) ]==]
      dm.subscribe([[timeSecond]], nil, f)
      local h = require("topic").subscribe('sensor_accel', 0, function(t, status, value) end)
      require "dataman".subscribe("timeMinute", nil, f)
      handle:unsubscribe()
      local vibrator = require("vibrator")
    `)
    expect(result.errors).toEqual([])
    expect(result.problems).toEqual([])
    expect(result.topics.map((t) => [t.name, t.line])).toEqual([['healthHeartRate', 3], ['timeSecond', 6], ['sensor_accel', 7], ['timeMinute', 8]])
  })

  it('reads long strings as Lua does, so a long-string topic is checked by its real name', () => {
    const result = check('local dataman = require("dataman")\ndataman.subscribe([==[\nweatherCondition]==], nil, f)')
    expect(result.problems).toEqual([])
    expect(result.topics.map((t) => t.name)).toEqual(['weatherCondition'])
  })

  it('refuses every way to run text as code or reach globals by name', () => {
    const gated = (code: string) => errors(`if os.date("*t").hour == 14 then\n${code}\nend`)
    expect(gated('local r = _ENV["requ" .. "ire"]\nr("data" .. "man")["sub" .. "scribe"]("weatherCondition", root, function() end)')).toEqual([
      "main.lua:2: _ENV isn't allowed in a face's script: it reaches globals by name, so Facekit couldn't tell what the script does",
    ])
    expect(gated('local dm = _G.require("data" .. "man")\ndm["sub" .. "scribe"]("weatherCondition", obj, cb)')[0]).toMatch(/^main\.lua:2: _G isn't allowed/)
    expect(gated('_G["data" .. "man"]["sub" .. "scribe"]("weatherCondition", obj, cb)')).toHaveLength(1)
    expect(gated('rawget(_G, "data" .. "man").subscribe(x)')[0]).toMatch(/rawget isn't allowed/)
    expect(gated('load(io.open(SCRIPT_PATH .. "x.txt"):read("a"))()')[0]).toMatch(/load isn't allowed in a face's script: it runs text as code/)
    for (const name of ['dofile', 'loadfile', 'loadstring', 'rawset', 'rawequal', 'rawlen', 'getmetatable', 'debug', 'package', 'setfenv', 'getfenv', 'module']) {
      expect(errors(`${name}(x)`), name).toHaveLength(1)
    }
    expect(errors('package.loaded["data" .. "man"].subscribe(x)')).toHaveLength(1)
    expect(errors('getmetatable("").__index.sub = nil')).toHaveLength(1)
    expect(errors('local f = string.dump(function() end)')[0]).toMatch(/string\.dump isn't allowed/)
  })

  it('accepts require only with a band module\'s name written out', () => {
    expect(errors('local r = require\nlocal dm2 = r("dataman")')).toHaveLength(1)
    expect(errors('local m = require("data" .. "man")')).toHaveLength(1)
    expect(errors('local m = require(("namatad"):reverse())')).toHaveLength(1)
    expect(errors('local m = require(name)')).toHaveLength(1)
    expect(errors('local m = require("\\100ataman")')).toHaveLength(1)
    expect(errors('local os2 = require("os")')[0]).toMatch(/only the band's modules can be required/)
    expect(errors('require = nil')).toHaveLength(1)
    expect(errors('local lvgl = require("lvgl")\nlocal v = require "vibrator"\nrequire("vibrator").start {}')).toEqual([])
  })

  it('refuses any use of dataman and topic other than .subscribe with a quoted topic', () => {
    const single = (code: string) => expect(problems(code), code).toHaveLength(1)
    // A topic in a variable, only on an afternoon: the stand-in run at 10:08 never reaches it.
    expect(problems('if os.date("%H") == "14" then local t = "weatherCondition"; dataman.subscribe(t, nil, f) end')).toEqual([
      'main.lua:2: subscribe is used other than as dataman.subscribe("topicName", …) with the topic written out in quotes, so the topic can\'t be checked',
    ])
    single('dataman.subscribe("weather" .. "Condition", nil, f)')
    single('local sub = dataman.subscribe\nsub("weatherCondition", nil, f)')
    expect(problems('dataman.subscribe("\\116imeSecond", nil, f)')).toEqual(['main.lua:2: write the topic name without escapes, like "timeSecond"'])
    expect(problems('dataman["sub" .. "scribe"]("weatherCondition", nil, f)')[0]).toMatch(/^main\.lua:2: dataman is used other than as dataman\.subscribe/)
    expect(problems('local d = dataman\nd.subscribe("timeSecond", nil, f)')).toHaveLength(2) // the alias, and its subscribe
    expect(problems('local t = { dm = require("dataman") }\nt.dm[k](v)')).toHaveLength(1)
    single('dataman:subscribe("timeSecond", nil, f)')
    single('dataman.subscribe(("timeSecond"), nil, f)')
    single('dataman.subscribe "timeSecond"')
    single('dataman.subscribe = print')
    expect(problems('function f(dataman) dataman.subscribe("timeSecond") end')).toHaveLength(1) // shadowing the module's name
    single('dm2 = require("dataman")')
    single('local dm2 = require("dataman") or {}')
    single('local dm2 <const> = require("dataman")')
    single('local dm2, x = require("dataman"), 1')
    single('local dm2 = require("dataman")\n(print)(dm2)')
    single('t["subscribe"](x)')
    single('local name = "dataman"')
    single('local s = other.subscribe')
    single('topic[k](v)')
    single('topic.subscribe(t, 0, f)')
    single('local n = 0xe+dataman.subscribe(t, root, f)')
    // A name set from require once is the module everywhere in the file; setting it again is refused.
    expect(check('local dm = require("dataman")\ndm.subscribe("timeSecond", o, f)\ndm = {}').problems).toHaveLength(1)
    expect(check('local dm = 5\nlocal dm = require("dataman")').problems).toHaveLength(1)
  })

  it('keeps checking after a string continued over a CRLF line break', () => {
    const src = 'local dataman = require("dataman")\r\nlocal note = "two\\\r\nlines"\r\nlocal name = "weatherCondition"\r\nroot:onClicked(function() dataman.subscribe(name, root, function() end) end)\r\n'
    expect(check(src).problems).toEqual([expect.stringMatching(/^main\.lua:5: subscribe is used other than/)])
    expect(check('local s = "a\\\rb"\ndataman.subscribe(x)').problems).toHaveLength(1)
  })

  it('refuses a script it cannot read in full', () => {
    expect(check('local s = "\\q"\ndataman.subscribe(x)')).toEqual({
      topics: [], problems: [], errors: ['main.lua:1: invalid escape sequence; Facekit reads every script in full and refuses one it can\'t read'],
    })
  })
})

describe('Lua source checks', () => {
  it('rejects syntax errors with the line', async () => {
    expect((await checkLuaSource('main.lua', 'local x = = 1')).errors).toEqual(["lua/main.lua:1: unexpected symbol near '='"])
  }, SLOW)

  it('refuses code from text, and warns about calls a face should not make, but not in comments', async () => {
    const { errors, warnings } = await checkLuaSource('main.lua', '-- os.remove is not used\nos.execute("ls")\nlocal f = load("return 1")\nio.open("/tmp/x")\n')
    expect(errors).toEqual(["lua/main.lua:3: load isn't allowed in a face's script: it runs text as code, so Facekit couldn't tell what the script does"])
    expect(warnings).toEqual([
      "lua/main.lua: os.execute isn't allowed in faces; the store will refuse it",
      'lua/main.lua: io.open with a literal path; open files as SCRIPT_PATH .. "name.txt" so they stay in the face\'s folder',
    ])
    expect(await checkLuaSource('main.lua', 'local t = lvgl.Image(root, {})\nobj:load()\n')).toMatchObject({ errors: [], warnings: [] })
  }, SLOW)
})
