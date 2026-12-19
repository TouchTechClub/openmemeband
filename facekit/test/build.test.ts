// End-to-end: build the examples and the starter template in Chromium, then check the built files.
// Needs Chromium: set FACEKIT_CHROMIUM, or run `facekit install-browser`. Skipped when neither is there.
import { createHash } from 'node:crypto'
import { existsSync } from 'node:fs'
import { cp, mkdir, mkdtemp, readFile, rm, writeFile } from 'node:fs/promises'
import os from 'node:os'
import path from 'node:path'
import { chromium, type Browser } from 'playwright-core'
import { afterAll, beforeAll, describe, expect, it } from 'vitest'
import { buildProject, type BuildResult } from '../src/build.ts'
import { launchBrowser } from '../src/compile/html.ts'
import { inspectFace } from '../src/format/binary.ts'
import type { RgbaImage } from '../src/format/image.ts'
import { readPng } from '../src/compile/colours.ts'
import { DEFAULT_SIMULATION, sourceValue } from '../src/format/sources.ts'
import { targetById, type ScreenGeometry } from '../src/targets.ts'

const ROOT = path.resolve(import.meta.dirname, '..')
const haveChromium = !!process.env.FACEKIT_CHROMIUM || existsSync(chromium.executablePath())

const alpha = (img: RgbaImage, x: number, y: number) => img.rgba[(y * img.width + x) * 4 + 3]!
/** The pill shape at full size (212×520), or at the small embedded preview's 106×260. */
const pillMasked = (img: RgbaImage, size: [number, number] = [212, 520]) => {
  expect([img.width, img.height]).toEqual(size)
  const [w, h] = size
  const k = w / 212
  for (const [x, y] of [[0, 0], [w - 1, 0], [0, h - 1], [w - 1, h - 1], [Math.round(5 * k), Math.round(30 * k)]]) expect(alpha(img, x!, y!)).toBe(0)
  expect(alpha(img, w >> 1, h >> 1)).toBe(255)
}

/** A full-screen picture cut to a target's shape: transparent outside its corners, opaque in the middle. */
const shapeMasked = (img: RgbaImage, screen: ScreenGeometry) => {
  expect([img.width, img.height]).toEqual([screen.width, screen.height])
  const { width: w, height: h } = screen
  for (const [x, y] of [[0, 0], [w - 1, 0], [0, h - 1], [w - 1, h - 1]]) expect(alpha(img, x!, y!)).toBe(0)
  expect(alpha(img, w >> 1, h >> 1)).toBe(255)
}

const CASES = [
  { dir: 'examples/glacier-classic', id: '918407665', styles: ['Blue', 'Ember', 'Aurora', 'Sakura', 'Midnight'], targets: ['band-212x520', 'band-192x490'] },
  { dir: 'examples/orbit-bands', id: '918407662', styles: ['Green', 'Ember', 'Ice', 'Synthwave', 'Graphite'], targets: ['band-212x520'] },
  { dir: 'templates/basic', id: '712345678', styles: ['Mint', 'Coral'], targets: ['band-212x520', 'band-192x490', 'band-336x480', 'watch-432x514'] },
]
const targetFiles = (target: string, styles: string[]) => ['face.face', ...styles.map((_, i) => `preview-${i}.png`), 'preview-aod.png', 'sheet.png', 'frames.png'].map((f) => `${target}/${f}`)

describe.skipIf(!haveChromium)('facekit build', () => {
  let browser: Browser
  let tmp: string
  const results = new Map<string, BuildResult>()

  beforeAll(async () => {
    browser = await launchBrowser()
    tmp = await mkdtemp(path.join(os.tmpdir(), 'facekit-test-'))
    for (const c of CASES) results.set(c.dir, await buildProject(path.join(ROOT, c.dir), { id: c.id, out: path.join(tmp, c.dir), browser }))
  })
  afterAll(async () => {
    await browser?.close()
    if (tmp) await rm(tmp, { recursive: true, force: true })
  })

  for (const c of CASES) {
    describe(c.dir, () => {
      it('builds without errors', () => {
        const r = results.get(c.dir)!
        expect(r.report.errors).toEqual([])
        expect(r.ok).toBe(true)
        expect(r.report.styles).toEqual(c.styles)
        expect(r.report.hasAod).toBe(true)
        expect(r.report.warnings).toEqual([])
        expect(r.report.formatVersion).toBe(2)
        expect(r.report.files).toEqual(c.targets.flatMap((t) => targetFiles(t, c.styles)))
        expect(r.report.targets.map((t) => [t.id, t.ok, t.errors, t.warnings])).toEqual(c.targets.map((t) => [t, true, [], []]))
        // No face file outside the target folders: each one only suits its own devices.
        expect(existsSync(path.join(r.outDir, 'face.face'))).toBe(false)
      })

      it('writes the face files the report describes', async () => {
        const r = results.get(c.dir)!
        for (const t of r.report.targets) {
          const face = await readFile(path.join(r.outDir, t.id, 'face.face'))
          expect(face.length).toBe(t.size)
          expect(face.length).toBeLessThanOrEqual(6 * 1024 * 1024)
          expect(createHash('sha256').update(face).digest('hex')).toBe(t.sha256)
        }
        expect([r.report.size, r.report.sha256]).toEqual([r.report.targets[0]!.size, r.report.targets[0]!.sha256])
      })

      it('has the ID, the styles and the style-picker header', async () => {
        const r = results.get(c.dir)!
        const face = r.face!
        const view = new DataView(face.buffer, face.byteOffset, face.byteLength)
        expect(view.getUint16(0x1e, true)).toBe(Math.max(14, 2 * c.styles.length + 2))
        const inspection = inspectFace(face)
        expect(inspection.warnings).toEqual([])
        expect(r.decoded!.id).toBe(c.id)
        expect(r.decoded!.styles.map((s) => s.name)).toEqual(c.styles)
        expect(r.decoded!.warnings).toEqual([])
      })

      it('decodes every image', () => {
        const d = results.get(c.dir)!.decoded!
        expect(d.images.length).toBeGreaterThan(10)
        for (const img of d.images) {
          expect(img.width).toBeGreaterThan(0)
          expect(img.height).toBeGreaterThan(0)
          expect(img.rgba.length).toBe(img.width * img.height * 4)
        }
        for (const s of d.styles) {
          expect(s.normal.length).toBeGreaterThan(1)
          expect(s.aod?.length).toBeGreaterThan(0)
        }
      })

      it('masks full-screen layers and previews to the pill', async () => {
        const r = results.get(c.dir)!
        for (const s of r.decoded!.styles) {
          pillMasked(s.preview!, [106, 260])
          const bg = s.normal[0]!
          expect(bg.kind).toBe('image')
          if (bg.kind === 'image') pillMasked(bg.image)
        }
        pillMasked(await readPng(path.join(r.outDir, 'band-212x520', 'preview-0.png')))
      })

      if (c.targets.length > 1) {
        it('builds the other targets at their own size, in the layout their devices use', () => {
          const r = results.get(c.dir)!
          for (const t of r.targets.slice(1)) {
            const target = targetById(t.id)
            const face = t.face!
            const view = new DataView(face.buffer, face.byteOffset, face.byteLength)
            expect(view.getUint32(0x04, true)).toBe(0x10000)
            expect(view.getUint32(0x14, true)).toBe(0x10000)
            expect(view.getUint16(0x1e, true)).toBe(6) // styles + always-on
            const inspection = inspectFace(face)
            expect(inspection.warnings).toEqual([])
            expect(inspection.header.namedFaces).toBe(true)
            // Palette images only, as these devices' own faces.
            const images = inspection.faces.flatMap((f) => f.definitions).filter((d) => d.type === 2 || d.type === 3)
            expect(images.length).toBeGreaterThan(0)
            expect(images.every((d) => face[d.offset] === 0x10)).toBe(true)
            expect(t.decoded!.styles.map((s) => s.name)).toEqual(c.styles)
            for (const s of t.decoded!.styles) {
              expect([s.preview!.width, s.preview!.height]).toEqual([target.preview.width, target.preview.height])
              const bg = s.normal[0]!
              if (bg.kind === 'image') shapeMasked(bg.image, target)
            }
          }
        })
      }
    })
  }

  it('builds tap areas, flex rows, arc and bar progress from data-omb attributes', async () => {
    const dir = path.join(tmp, 'widgets-src')
    await cp(path.join(ROOT, 'test/fixtures/widgets'), dir, { recursive: true })
    await cp(path.join(ROOT, 'templates/basic/assets'), path.join(dir, 'assets'), { recursive: true })
    const result = await buildProject(dir, { id: '712345679', out: path.join(tmp, 'widgets'), browser })
    expect(result.report.errors).toEqual([])
    expect(result.report.warnings).toEqual([])
    const els = result.decoded!.styles[0]!.normal
    const groups = els.filter((e) => e.kind === 'group')
    expect(groups.filter((g) => g.tapApp !== undefined).map((g) => g.tapApp)).toEqual([0x16, 0x05, 0x21, 0x28, 0x20])
    expect(groups.find((g) => g.tapApp === 0x05)).toMatchObject({ x: 22, y: 350, width: 80, height: 52 })
    const rows = groups.filter((g) => g.flex)
    expect(rows.map((r) => r.flex!.justify)).toEqual(['center', 'center', 'start'])
    expect(rows.map((r) => r.children.map((c) => c.kind))).toEqual([['number', 'image'], ['image', 'number', 'image'], ['image', 'number', 'image']])
    const arc = els.find((e) => e.kind === 'arc')!
    expect(arc).toMatchObject({ source: 'battery', valueStart: 0, valueEnd: 100, angleStart: 0, angleEnd: 360, pivotX: 60, pivotY: 60, width: 10 })
    expect(arc.kind === 'arc' && Math.abs(arc.radius - 55)).toBeLessThanOrEqual(1)
    expect(els.find((e) => e.kind === 'bar')).toMatchObject({ source: 'steps', valueStart: 0, valueEnd: 10000, startX: 0, startY: 6, endX: 160, endY: 6, width: 12 })
  })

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

  it('builds editable slots from data-omb-slot and data-omb-option', async () => {
    const dir = path.join(tmp, 'slots-src')
    await cp(path.join(ROOT, 'test/fixtures/slots'), dir, { recursive: true })
    await cp(path.join(ROOT, 'templates/basic/assets'), path.join(dir, 'assets'), { recursive: true })
    const result = await buildProject(dir, { id: '712345680', out: path.join(tmp, 'slots'), browser })
    expect(result.report.errors).toEqual([])
    const face = await readFile(path.join(tmp, 'slots', 'band-212x520', 'face.face'))
    // The band only offers its face editor for the multi-style layout: normal + always-on records, flags 14.
    expect(face[0x1e]).toBe(14)
    const slots = result.decoded!.styles[0]!.normal.filter((e) => e.kind === 'slot')
    expect(slots.map((s) => s.kind === 'slot' && [s.x, s.y, s.width, s.height])).toEqual([[29, 112, 154, 154], [21, 300, 170, 64]])
    const [ring, line] = slots
    if (ring?.kind !== 'slot' || line?.kind !== 'slot') throw new Error('slots missing')
    expect(ring.options.map((o) => [o.name, o.tapApp])).toEqual([['Steps', 0x13], ['Battery', 0x16], ['Heart rate', 0x05], ['Stress', 0x03]])
    expect(line.options.map((o) => o.name)).toEqual(['Date', 'Weather', 'Calories'])
    // Each ring option: its label (static), the arc and the number.
    expect(ring.options.map((o) => o.children.map((c) => c.kind))).toEqual(Array(4).fill(['image', 'arc', 'number']))
    expect(ring.options[1]!.children[1]).toMatchObject({ kind: 'arc', source: 'battery' })
    // Thumbnails and edit frames are drawn at the face editor's scale (154 × 134/212).
    expect(ring.options.every((o) => o.icon.width === 97 && o.editFrame.width === 97)).toBe(true)
    // The band skips slot children left of or above the slot; the 1px padding of a left-aligned number is nudged in.
    expect(line.options.every((o) => o.children.every((c) => c.x >= line.x && c.y >= line.y))).toBe(true)
  })

  describe('animations (data-omb-anim)', () => {
    const COLOURS = ['#ff0000', '#00ff00', '#0000ff', '#ffff00']
    const gif = async (frames: number, delay: number, loop: number) => {
      const pngs = await Promise.all(COLOURS.slice(0, frames).map((c) => sharpFrame(c)))
      return (await import('sharp')).default(pngs, { join: { animated: true } }).gif({ delay: Array(frames).fill(delay), loop }).toBuffer()
    }
    const sharpFrame = async (background: string) => (await import('sharp')).default({ create: { width: 20, height: 20, channels: 4, background } }).png().toBuffer()
    const project = async (name: string, body: string, files: Record<string, Buffer>) => {
      const dir = path.join(tmp, `${name}-src`)
      await cp(path.join(ROOT, 'test/fixtures/widgets/face.json'), path.join(dir, 'face.json'))
      for (const [file, data] of Object.entries(files)) await writeFile(path.join(dir, file), data)
      await writeFile(path.join(dir, 'main.html'), `<!doctype html><html><head><meta charset="utf-8"><style>
        body { width: 212px; height: 520px; margin: 0; position: relative; overflow: hidden; background: #000; color: #fff; font: 700 40px/1 sans-serif; }
        img, .t { position: absolute; }
      </style></head><body>${body}</body></html>`)
      return dir
    }

    it('packs GIFs as band animations, in page order among the live parts', async () => {
      const dir = await project('anim', `
        <img data-omb-anim data-omb-repeat="once" data-omb-fps="5" src="once.gif" style="left: 10px; top: 300px; width: 40px; height: 40px">
        <div class="t" style="top: 40px; left: 20px" data-omb="hour" data-omb-as="number">{v:02}</div>
        <img data-omb-anim src="loop.gif" style="left: 190px; top: 400px; width: 40px; height: 40px">
      `, { 'once.gif': await gif(4, 100, 0), 'loop.gif': await gif(3, 80, 0) })
      const result = await buildProject(dir, { id: '712345681', out: path.join(tmp, 'anim'), browser })
      expect(result.report.errors).toEqual([])
      expect(result.report.warnings.filter((w) => !w.includes('bundled'))).toEqual(['main animation#1: the animation reaches past the screen edge and is cut there'])
      const els = result.decoded!.styles[0]!.normal
      expect(els.map((e) => e.kind)).toEqual(['image', 'animation', 'number', 'animation'])
      const [once, loop] = els.filter((e) => e.kind === 'animation')
      if (once?.kind !== 'animation' || loop?.kind !== 'animation') throw new Error('animations missing')
      // 20×20 frames stretched to the 40×40 box; the loop is cut at the right edge (190 + 40 > 212).
      expect(once).toMatchObject({ x: 10, y: 300, intervalMs: 200, repeat: 1 })
      expect(once.frames.map((f) => [f.width, f.height])).toEqual(Array(4).fill([40, 40]))
      expect(loop).toMatchObject({ x: 190, y: 400, intervalMs: 80, repeat: 0 })
      expect(loop.frames.map((f) => f.width)).toEqual([22, 22, 22])
      // Frame order and colours survive (red, green, blue, yellow).
      const px = (img: RgbaImage) => [...img.rgba.subarray(((img.height >> 1) * img.width + (img.width >> 1)) * 4, ((img.height >> 1) * img.width + (img.width >> 1)) * 4 + 3)]
      expect(once.frames.map(px).map(([r, g, b]) => [r! > 128, g! > 128, b! > 128])).toEqual([[true, false, false], [false, true, false], [false, false, true], [true, true, false]])
      // The background doesn't contain the GIF.
      const bg = els[0]!
      if (bg.kind !== 'image') throw new Error('no background')
      expect(bg.image.rgba[((320 * bg.image.width) + 30) * 4]).toBeLessThan(16)
    })

    it('keeps every Nth frame with data-omb-every, and refuses stills and the always-on screen', async () => {
      const every = await project('anim-every', `<div class="t" data-omb="hour" data-omb-as="number">{v:02}</div>
        <img data-omb-anim data-omb-every="2" data-omb-repeat="3" src="a.gif" style="left: 0; top: 200px; width: 20px; height: 20px">`, { 'a.gif': await gif(4, 50, 0) })
      const r1 = await buildProject(every, { id: '712345682', out: path.join(tmp, 'anim-every'), browser })
      expect(r1.report.errors).toEqual([])
      expect(r1.decoded!.styles[0]!.normal.find((e) => e.kind === 'animation')).toMatchObject({ intervalMs: 100, repeat: 3, frames: { length: 2 } })

      const still = await project('anim-still', `<div class="t" data-omb="hour" data-omb-as="number">{v:02}</div>
        <img data-omb-anim src="still.png" style="left: 0; top: 200px">`, { 'still.png': await sharpFrame('#fff') })
      const r2 = await buildProject(still, { id: '712345683', out: path.join(tmp, 'anim-still'), browser })
      expect(r2.report.errors.join('\n')).toMatch(/has one frame/)

      const aod = await project('anim-aod', `<div class="t" data-omb="hour" data-omb-as="number">{v:02}</div>`, { 'a.gif': await gif(2, 100, 0) })
      await writeFile(path.join(aod, 'aod.html'), `<!doctype html><html><body style="margin:0;width:212px;height:520px;background:#000">
        <div data-omb="hour" data-omb-as="number" style="color:#fff">{v:02}</div><img data-omb-anim src="a.gif"></body></html>`)
      const r3 = await buildProject(aod, { id: '712345684', out: path.join(tmp, 'anim-aod'), browser })
      expect(r3.report.errors.join('\n')).toMatch(/always-on screen can't animate/)
    })

    it('answers a malformed image address with a clean error', async () => {
      const dir = await project('bad-url', `<div class="t" data-omb="hour" data-omb-as="number">{v:02}</div><img src="a%ZZ.png">
        <img data-omb-anim src="b%ZZ.gif" style="left: 0; top: 100px; width: 20px; height: 20px">`, {})
      const result = await buildProject(dir, { id: '712345693', out: path.join(tmp, 'bad-url'), browser })
      expect(result.report.errors.join('\n')).toMatch(/the image must be a file in the project folder/)
    })
  })

  describe('pages it must read with care', () => {
    const page = async (name: string, body: string, json: Record<string, unknown> = {}) => {
      const dir = path.join(tmp, `${name}-src`)
      await mkdir(dir, { recursive: true })
      await writeFile(path.join(dir, 'face.json'), JSON.stringify({ formatVersion: 1, name, author: 'Facekit tests', license: 'CC0-1.0', version: '1.0.0', ...json }))
      await writeFile(path.join(dir, 'main.html'), `<!doctype html><html><head><meta charset="utf-8"><style>
        body { width: var(--omb-screen-width, 212px); height: var(--omb-screen-height, 520px); margin: 0; position: relative; overflow: hidden; background: #000; color: #fff; font: 700 30px/1 sans-serif; }
      </style></head><body>${body}</body></html>`)
      return dir
    }

    it('stores below-zero and large frame values, and the preview picks the right frame', async () => {
      const dir = await page('thresholds', `
        <div style="position:absolute;left:20px;top:100px" data-omb="temperature" data-omb-values="-10,0,20">
          <span data-omb-when="-10">A</span><span data-omb-when="0">B</span><span data-omb-when="20">C</span></div>
        <div style="position:absolute;left:20px;top:200px" data-omb="steps" data-omb-values="0,50000,90000">
          <span data-omb-when="0">D</span><span data-omb-when="50000">E</span><span data-omb-when="90000">F</span></div>`)
      const result = await buildProject(dir, { id: '712345690', out: path.join(tmp, 'thresholds'), browser })
      expect(result.report.errors).toEqual([])
      const lists = result.decoded!.styles[0]!.normal.filter((e) => e.kind === 'list')
      expect(lists.map((l) => l.kind === 'list' && l.values)).toEqual([[-10, 0, 20], [0, 50000, 90000]])
    })

    it("leaves out parts the page's CSS hides on a screen, and fails nothing for it", async () => {
      // A watch-only tap area and number, hidden on the bands with a media query.
      const dir = await page('hidden', `<style>@media (max-width: 300px) { .watch { display: none } }</style>
        <div style="position:absolute;left:20px;top:100px" data-omb="hour" data-omb-as="number">{v:02}</div>
        <div class="watch" style="position:absolute;left:250px;top:300px;width:100px;height:100px" data-omb-tap="heartRate"></div>
        <div class="watch" style="position:absolute;left:250px;top:100px" data-omb="steps" data-omb-as="number">{v}</div>`,
      { targets: ['band-212x520', 'watch-432x514'], responsive: true })
      const result = await buildProject(dir, { id: '712345691', out: path.join(tmp, 'hidden'), browser })
      expect(result.report.errors).toEqual([])
      expect(result.report.targets.map((t) => t.ok)).toEqual([true, true])
      const kinds = (i: number) => result.targets[i]!.decoded!.styles[0]!.normal.map((e) => e.kind === 'group' && e.tapApp !== undefined ? 'tap' : e.kind)
      expect(kinds(0)).toEqual(['image', 'number'])
      expect(kinds(1)).toEqual(['image', 'number', 'number', 'tap'])
    })

    it('draws frames for a part whose CSS uses var(--v) in an active @media, @supports or nested rule', async () => {
      // Plain {v} text would become a digit set; these parts change colour with the value, so each needs frames. The
      // @media rule applies on the watch only, so on the band its part stays a number.
      const dir = await page('var-rules', `<style>
          @media (min-width: 300px) { .wide { color: rgb(calc(var(--v) * 2.5) 0 0) } }
          @media (max-width: 1px) { .never { color: rgb(calc(var(--v) * 2.5) 0 0) } }
          @supports (display: grid) { .sup { color: rgb(0 calc(var(--v) * 2.5) 0) } }
          .nest { & .inner { color: rgb(0 0 calc(var(--v) * 2.5)) } }
        </style>
        <div class="wide" style="position:absolute;left:10px;top:40px" data-omb="battery" data-omb-values="0..100/5">{v}</div>
        <div class="never" style="position:absolute;left:10px;top:120px" data-omb="battery" data-omb-values="0..100/5">{v}</div>
        <div class="sup" style="position:absolute;left:10px;top:200px" data-omb="battery" data-omb-values="0..100/5">{v}</div>
        <div class="nest" style="position:absolute;left:10px;top:280px" data-omb="battery" data-omb-values="0..100/5"><span class="inner">{v}</span></div>`,
      { targets: ['band-212x520', 'watch-432x514'], responsive: true })
      const result = await buildProject(dir, { id: '712345693', out: path.join(tmp, 'var-rules'), browser })
      expect(result.report.errors).toEqual([])
      const kinds = (i: number) => result.targets[i]!.decoded!.styles[0]!.normal.map((e) => e.kind)
      expect(kinds(0)).toEqual(['image', 'number', 'number', 'list', 'list'])
      expect(kinds(1)).toEqual(['image', 'list', 'number', 'list', 'list'])
    })

    it('measures tap areas where the page puts them with its sample values', async () => {
      // Three stacked data-omb-when lines, of which only one shows (MID, for the sample's 82% battery): the tap
      // below moves up by two lines.
      const dir = await page('settle', `
        <div data-omb="battery" data-omb-values="0,50,100" style="height:auto">
          <div data-omb-when="0..49">LOW</div><div data-omb-when="50..99">MID</div><div data-omb-when="100">FULL</div></div>
        <div data-omb-tap="heartRate" style="width:100px;height:60px"></div>`)
      const result = await buildProject(dir, { id: '712345692', out: path.join(tmp, 'settle'), browser })
      expect(result.report.errors).toEqual([])
      const tap = result.decoded!.styles[0]!.normal.find((e) => e.kind === 'group' && e.tapApp !== undefined)
      expect(tap).toMatchObject({ x: 0, y: 30, width: 100, height: 60 })
    })
  })

  it('is deterministic: the same source and ID give the same bytes', async () => {
    const c = CASES[2]!
    const again = await buildProject(path.join(ROOT, c.dir), { id: c.id, out: path.join(tmp, 'again'), browser })
    expect(again.report.targets.map((t) => t.sha256)).toEqual(results.get(c.dir)!.report.targets.map((t) => t.sha256))
  }, 180_000)

  it('builds one target with --target, and refuses targets a face cannot use', async () => {
    const one = await buildProject(path.join(ROOT, 'templates/basic'), { id: '712345678', out: path.join(tmp, 'one'), browser, target: 'band-192x490' })
    expect(one.report.targets.map((t) => t.id)).toEqual(['band-192x490'])
    expect(one.report.files).toEqual(targetFiles('band-192x490', ['Mint', 'Coral']))
    expect(one.report.sha256).toBe(results.get('templates/basic')!.report.targets[1]!.sha256)
    const missing = await buildProject(path.join(ROOT, 'examples/orbit-bands'), { id: '712345678', out: path.join(tmp, 'missing'), browser, target: 'band-192x490' })
    expect(missing.ok).toBe(false)
    expect(missing.report.errors.join(' ')).toMatch(/band-192x490/)

    // A fixed 212×520 layout doesn't go on a watch, and Lua only runs on the Band 10.
    const dir = path.join(tmp, 'targets-src')
    await cp(path.join(ROOT, 'test/fixtures/lua-face'), dir, { recursive: true })
    const json = JSON.parse(await readFile(path.join(dir, 'face.json'), 'utf8'))
    await writeFile(path.join(dir, 'face.json'), JSON.stringify({ ...json, targets: ['band-212x520', 'band-192x490'] }))
    const mixed = await buildProject(dir, { id: '712345684', out: path.join(tmp, 'targets'), browser })
    expect(mixed.ok).toBe(true)
    expect(mixed.report.targets.map((t) => t.ok)).toEqual([true, false])
    expect(mixed.report.targets[1]!.errors.join(' ')).toMatch(/Lua faces build only for band-212x520/)
    expect(mixed.report.files.every((f) => f.startsWith('band-212x520/'))).toBe(true)

    const watch = path.join(tmp, 'watch-src')
    await cp(path.join(ROOT, 'test/fixtures/widgets'), watch, { recursive: true })
    const widgets = JSON.parse(await readFile(path.join(watch, 'face.json'), 'utf8'))
    await writeFile(path.join(watch, 'face.json'), JSON.stringify({ ...widgets, targets: ['watch-432x514'] }))
    const fixed = await buildProject(watch, { id: '712345685', out: path.join(tmp, 'watch'), browser })
    expect(fixed.ok).toBe(false)
    expect(fixed.report.targets[0]!.errors.join(' ')).toMatch(/"responsive": true/)
  }, 180_000)

  it('clears old outputs even when the project no longer loads, and reports a browser that does not start', async () => {
    const dir = path.join(tmp, 'stale-src')
    await cp(path.join(ROOT, 'test/fixtures/widgets'), dir, { recursive: true })
    await cp(path.join(ROOT, 'templates/basic/assets'), path.join(dir, 'assets'), { recursive: true })
    const out = path.join(tmp, 'stale')
    expect((await buildProject(dir, { id: '712345694', out, browser })).ok).toBe(true)
    expect(existsSync(path.join(out, 'band-212x520', 'face.face'))).toBe(true)
    await writeFile(path.join(dir, 'face.json'), '{ broken')
    const broken = await buildProject(dir, { id: '712345694', out, browser })
    expect(broken.ok).toBe(false)
    expect(existsSync(path.join(out, 'band-212x520', 'face.face'))).toBe(false)
    expect(existsSync(path.join(out, 'band-212x520', 'sheet.png'))).toBe(false)

    await cp(path.join(ROOT, 'test/fixtures/widgets/face.json'), path.join(dir, 'face.json'))
    const saved = process.env.FACEKIT_CHROMIUM
    process.env.FACEKIT_CHROMIUM = path.join(tmp, 'no-such-chromium')
    try {
      const noBrowser = await buildProject(dir, { id: '712345694', out })
      expect(noBrowser.ok).toBe(false)
      expect(noBrowser.report.errors.join('\n')).toMatch(/Couldn't start Chromium/)
      const report = JSON.parse(await readFile(path.join(out, 'report.json'), 'utf8'))
      expect(report.targets.map((t: { ok: boolean; size: number; sha256: string | null }) => [t.ok, t.size, t.sha256])).toEqual([[false, 0, null]])
    } finally {
      if (saved === undefined) delete process.env.FACEKIT_CHROMIUM
      else process.env.FACEKIT_CHROMIUM = saved
    }
  }, 180_000)
})
