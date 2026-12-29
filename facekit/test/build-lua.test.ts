// End-to-end: build Lua faces and apps in Chromium, then check the built files. Needs Chromium, as build.test.ts.
import { existsSync } from 'node:fs'
import { cp, readFile, writeFile } from 'node:fs/promises'
import path from 'node:path'
import type { Browser } from 'playwright-core'
import { afterAll, beforeAll, describe, expect, it } from 'vitest'
import { buildProject } from '../src/build.ts'
import { inspectFace } from '../src/format/binary.ts'
import { readPng } from '../src/compile/colours.ts'
import { DEFAULT_SIMULATION, sourceValue } from '../src/format/sources.ts'
import { haveChromium, ROOT, startBuilds, stopBuilds } from './examples.ts'

describe.skipIf(!haveChromium)('facekit build: Lua', () => {
  let browser: Browser
  let tmp: string

  beforeAll(async () => { ({ browser, tmp } = await startBuilds()) })
  afterAll(() => stopBuilds(browser, tmp))

  it('packs a Lua app: lua/ files under _lua/, PNGs as LVGL images, and a data-omb-tap="lua" launcher', async () => {
    const dir = path.join(tmp, 'lua-src')
    await cp(path.join(ROOT, 'test/fixtures/lua-app'), dir, { recursive: true })
    const result = await buildProject(dir, { id: '712345681', out: path.join(tmp, 'lua'), browser })
    expect(result.report.errors).toEqual([])
    const face = result.face!
    const defs = inspectFace(face).faces[0]!.definitions
    const name = (d: { offset: number }) => new TextDecoder().decode(face.subarray(d.offset + 20, d.offset + 20 + face[d.offset + 3]!))
    const files = defs.filter((d) => d.type === 5)
    // The entry script comes first; the band hands the app its reference.
    expect(files.map(name)).toEqual(['_lua/game.lua', '_lua/best.txt', '_lua/img/dot.bin'])
    const dot = files[2]!
    expect(face[dot.offset + 20 + 16]).toBe(0x19) // LVGL v9 image
    const group = defs.find((d) => d.type === 9)!
    expect(face[group.offset + 42]! | (face[group.offset + 43]! << 8)).toBe(0x3383)
    expect(Array.from(face.subarray(group.offset + group.length - 4, group.offset + group.length))).toEqual([0, 0, 0, 5])
    // Previews know the launcher's script, and the sheet gets a tile for the app.
    const launcher = result.decoded!.styles[0]!.normal.find((e) => e.kind === 'group')
    expect(launcher).toMatchObject({ kind: 'group', script: '_lua/game.lua' })
    expect(result.decoded!.files.map((f) => f.name)).toEqual(['_lua/game.lua', '_lua/best.txt', '_lua/img/dot.bin'])

    // App mode needs something to start it.
    await cp(path.join(ROOT, 'test/fixtures/widgets/main.html'), path.join(dir, 'main.html'))
    const broken = await buildProject(dir, { id: '712345681', out: path.join(tmp, 'lua-broken'), browser })
    expect(broken.report.errors.join(' ')).toContain('data-omb-tap="lua"')
  })

  it('previews a face-mode Lua script between the static art and the live elements', async () => {
    const dir = path.join(tmp, 'lua-face-src')
    await cp(path.join(ROOT, 'test/fixtures/lua-face'), dir, { recursive: true })
    const result = await buildProject(dir, { id: '712345682', out: path.join(tmp, 'lua-face'), browser })
    expect(result.report.errors).toEqual([])
    expect(result.decoded!.styles[0]!.normal.map((e) => e.kind)).toEqual(['image', 'lua', 'number'])
    const preview = await readPng(path.join(tmp, 'lua-face', 'band-212x520', 'preview-0.png'))
    const px = (x: number, y: number) => Array.from(preview.rgba.subarray((y * 212 + x) * 4, (y * 212 + x) * 4 + 3))
    expect(px(106, 60)).toEqual([0x11, 0x22, 0x33]) // static background
    expect(px(45, 285)).toEqual([255, 0, 0]) // the script's box over it
    // The battery number sits on top of the box; the green square moved to x = the simulated second.
    const second = sourceValue('second', DEFAULT_SIMULATION)
    expect(px(second + 10, 110)).toEqual([0, 255, 0])
    const white = [...Array(40).keys()].some((dx) => px(62 + dx, 320).every((v) => v > 200))
    expect(white).toBe(true)
  })

  it('refuses a Lua face that subscribes to unconfirmed dataman topics, and lets only quoted ones through when allowed', async () => {
    const dir = path.join(tmp, 'lua-topics-src')
    await cp(path.join(ROOT, 'test/fixtures/lua-face'), dir, { recursive: true })
    const script = path.join(dir, 'lua/main.lua')
    const base = await readFile(script, 'utf8')
    // A topic quoted in code that never runs.
    await writeFile(script, `${base}\nlocal function later() dataman.subscribe('weatherCondition', green, function() end) end\n`)
    const out = path.join(tmp, 'lua-topics')
    const refused = await buildProject(dir, { id: '712345683', out, browser })
    expect(refused.ok).toBe(false)
    expect(refused.report.errors.join('\n')).toMatch(/no band has confirmed yet: "weatherCondition" \(the band rejects it\).*--allow-unconfirmed-topics/s)
    expect(existsSync(path.join(out, 'band-212x520', 'face.face'))).toBe(false)
    const allowed = await buildProject(dir, { id: '712345683', out, browser, allowUnconfirmedTopics: true })
    expect(allowed.report.errors).toEqual([])
    expect(allowed.report.warnings.some((w) => w.includes('unconfirmed dataman topics "weatherCondition"'))).toBe(true)

    // A topic in a variable that only an afternoon reaches (the stand-in runs at 10:08): no option lets it through.
    await writeFile(script, `${base}\nif tonumber(os.date("%H")) == 14 then local name = "weatherCurrentPressure"; dataman.subscribe(name, green, function() end) end\n`)
    const unreadable = await buildProject(dir, { id: '712345683', out, browser, allowUnconfirmedTopics: true })
    expect(unreadable.ok).toBe(false)
    expect(unreadable.report.errors.join('\n')).toMatch(/can't tell which dataman topics the script subscribes to: lua\/main\.lua:9: subscribe is used other than/)

    // The same through globals by name, gated on the hour: refused before anything runs.
    await writeFile(script, `${base}\nif os.date("*t").hour == 14 then\n  local r = _ENV["requ" .. "ire"]\n  r("data" .. "man")["sub" .. "scribe"]("weatherCondition", green, function() end)\nend\n`)
    const hidden = await buildProject(dir, { id: '712345683', out, browser, allowUnconfirmedTopics: true })
    expect(hidden.ok).toBe(false)
    expect(hidden.report.errors.join('\n')).toMatch(/lua\/main\.lua:10: _ENV isn't allowed/)
    const report = JSON.parse(await readFile(path.join(out, 'report.json'), 'utf8'))
    expect(report.targets.map((t: { ok: boolean; sha256: string | null }) => [t.ok, t.sha256])).toEqual([[false, null]])

    // Code in a packed text file can't be run.
    await writeFile(path.join(dir, 'lua/more.txt'), 'require("dataman").subscribe("weatherCondition", nil, print)')
    await writeFile(script, `${base}\nlocal f = io.open(SCRIPT_PATH .. "more.txt") if f then load(f:read("a"))() end\n`)
    const fromText = await buildProject(dir, { id: '712345683', out, browser, allowUnconfirmedTopics: true })
    expect(fromText.ok).toBe(false)
    expect(fromText.report.errors.join('\n')).toMatch(/lua\/main\.lua:9: load isn't allowed in a face's script: it runs text as code/)
  })

  it('fails a Lua face whose script errors or never finishes in the stand-in run', async () => {
    const dir = path.join(tmp, 'lua-fail-src')
    await cp(path.join(ROOT, 'test/fixtures/lua-face'), dir, { recursive: true })
    const script = path.join(dir, 'lua/main.lua')
    const base = await readFile(script, 'utf8')
    const out = path.join(tmp, 'lua-fail')
    expect((await buildProject(dir, { id: '712345686', out, browser })).ok).toBe(true)
    await writeFile(script, `${base}\nerror("broken on purpose")\n`)
    const broken = await buildProject(dir, { id: '712345686', out, browser })
    expect(broken.ok).toBe(false)
    expect(broken.report.errors.join('\n')).toMatch(/lua: main\.lua:9: broken on purpose\. The script must load/)
    expect(existsSync(path.join(out, 'band-212x520', 'face.face'))).toBe(false)
    await writeFile(script, `${base}\ncoroutine.wrap(function() while true do end end)()\n`)
    const endless = await buildProject(dir, { id: '712345686', out, browser })
    expect(endless.ok).toBe(false)
    expect(endless.report.errors.join('\n')).toMatch(/million steps/)
    // An error with an empty message, and a memory refusal the script caught, fail it as well.
    await writeFile(script, `${base}\nerror("", 0)\n`)
    const silent = await buildProject(dir, { id: '712345686', out, browser })
    expect(silent.ok).toBe(false)
    expect(silent.report.errors.join('\n')).toMatch(/lua: main\.lua: the script stopped with an error that has no message\./)
    await writeFile(script, `${base}\nlocal ok, err = pcall(string.rep, "x", 1e9)\nassert(not ok and err == "not enough memory")\n`)
    const memory = await buildProject(dir, { id: '712345686', out, browser })
    expect(memory.ok).toBe(false)
    expect(memory.report.errors.join('\n')).toMatch(/lua: main\.lua: the script ran out of memory/)
    expect(existsSync(path.join(out, 'band-212x520', 'face.face'))).toBe(false)
    // An error only a preview reaches (the sheet's evening tiles; the stand-in run is at 10:08) fails the build too.
    await writeFile(script, `${base}\nlvgl.Timer({ period = 100, cb = function() if tonumber(os.date("%H")) ~= 10 then error("not in the morning") end end })\nfunction ScreenStateChangedCB() end\n`)
    const later = await buildProject(dir, { id: '712345686', out, browser })
    expect(later.ok).toBe(false)
    const report = JSON.parse(await readFile(path.join(out, 'report.json'), 'utf8'))
    expect(report.errors.join('\n')).toMatch(/not in the morning \(while previewing at 2026-07-14 19:16:00\)/)
    expect(existsSync(path.join(out, 'band-212x520', 'face.face'))).toBe(false)
    expect(report.targets[0]).toMatchObject({ ok: false, sha256: null })
  }, 180_000)

  it('reports what a Lua script does wrong in its previews', async () => {
    const dir = path.join(tmp, 'lua-warn-src')
    await cp(path.join(ROOT, 'test/fixtures/lua-face'), dir, { recursive: true })
    const script = path.join(dir, 'lua/main.lua')
    await writeFile(script, `${await readFile(script, 'utf8')}
lvgl.Timer({ period = 100, cb = function() end })
lvgl.Image(root, { src = SCRIPT_PATH .. "nope.bin" })
if false then os.execute("true") end
`)
    const result = await buildProject(dir, { id: '712345684', out: path.join(tmp, 'lua-warn'), browser })
    expect(result.ok).toBe(true)
    const warnings = result.report.warnings.join('\n')
    expect(warnings).toMatch(/starts timers but has no ScreenStateChangedCB/)
    expect(warnings).toMatch(/lua\/main\.lua: os\.execute isn't allowed in faces/)
    expect(warnings).toMatch(/the script loads "nope\.bin", which isn't in lua\//)
  })
})
