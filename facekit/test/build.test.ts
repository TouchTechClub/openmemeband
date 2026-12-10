// End-to-end: build the examples and the starter template in Chromium, then check the built files.
// Needs Chromium: set FACEKIT_CHROMIUM, or run `facekit install-browser`. Skipped when neither is there.
import { createHash } from 'node:crypto'
import { existsSync } from 'node:fs'
import { cp, mkdtemp, readFile, rm, writeFile } from 'node:fs/promises'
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

const CASES = [
  { dir: 'examples/glacier-classic', id: '918407665', styles: ['Blue', 'Ember', 'Aurora', 'Sakura', 'Midnight'] },
  { dir: 'examples/orbit-bands', id: '918407662', styles: ['Green', 'Ember', 'Ice', 'Synthwave', 'Graphite'] },
  { dir: 'templates/basic', id: '712345678', styles: ['Mint', 'Coral'] },
]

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
        expect(r.report.files).toEqual(['face.face', ...c.styles.map((_, i) => `preview-${i}.png`), 'preview-aod.png', 'sheet.png', 'frames.png'])
      })

      it('writes the face file the report describes', async () => {
        const r = results.get(c.dir)!
        const face = await readFile(path.join(r.outDir, 'face.face'))
        expect(face.length).toBe(r.report.size)
        expect(face.length).toBeLessThanOrEqual(6 * 1024 * 1024)
        expect(createHash('sha256').update(face).digest('hex')).toBe(r.report.sha256)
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
        pillMasked(await readPng(path.join(r.outDir, 'preview-0.png')))
      })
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
    const preview = await readPng(path.join(tmp, 'lua-face', 'preview-0.png'))
    const px = (x: number, y: number) => Array.from(preview.rgba.subarray((y * 212 + x) * 4, (y * 212 + x) * 4 + 3))
    expect(px(106, 60)).toEqual([0x11, 0x22, 0x33]) // static background
    expect(px(45, 285)).toEqual([255, 0, 0]) // the script's box over it
    // The battery number sits on top of the box; the green square moved to x = the simulated second.
    const second = sourceValue('second', DEFAULT_SIMULATION)
    expect(px(second + 10, 110)).toEqual([0, 255, 0])
    const white = [...Array(40).keys()].some((dx) => px(62 + dx, 320).every((v) => v > 200))
    expect(white).toBe(true)
  })

  it('refuses a Lua face that subscribes to unconfirmed dataman topics, unless allowed', async () => {
    const dir = path.join(tmp, 'lua-topics-src')
    await cp(path.join(ROOT, 'test/fixtures/lua-face'), dir, { recursive: true })
    const script = path.join(dir, 'lua/main.lua')
    // One name the stand-in run sees (built in a loop), one only a literal in code that never runs.
    await writeFile(script, `${await readFile(script, 'utf8')}
for _, name in ipairs({ "weatherCurrentPressure" }) do dataman.subscribe(name, green, function() end) end
local function later() dataman.subscribe('weatherCondition', green, function() end) end
`)
    const refused = await buildProject(dir, { id: '712345683', out: path.join(tmp, 'lua-topics'), browser })
    expect(refused.ok).toBe(false)
    expect(refused.report.errors.join('\n')).toMatch(/"weatherCurrentPressure", "weatherCondition" \(the band rejects it\).*--allow-unconfirmed-topics/s)
    const allowed = await buildProject(dir, { id: '712345683', out: path.join(tmp, 'lua-topics'), browser, allowUnconfirmedTopics: true })
    expect(allowed.report.errors).toEqual([])
    expect(allowed.report.warnings.some((w) => w.includes('unconfirmed dataman topics "weatherCurrentPressure"'))).toBe(true)
  })

  it('builds editable slots from data-omb-slot and data-omb-option', async () => {
    const dir = path.join(tmp, 'slots-src')
    await cp(path.join(ROOT, 'test/fixtures/slots'), dir, { recursive: true })
    await cp(path.join(ROOT, 'templates/basic/assets'), path.join(dir, 'assets'), { recursive: true })
    const result = await buildProject(dir, { id: '712345680', out: path.join(tmp, 'slots'), browser })
    expect(result.report.errors).toEqual([])
    const face = await readFile(path.join(tmp, 'slots', 'face.face'))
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

  it('is deterministic: the same source and ID give the same bytes', async () => {
    const c = CASES[2]!
    const again = await buildProject(path.join(ROOT, c.dir), { id: c.id, out: path.join(tmp, 'again'), browser })
    expect(again.report.sha256).toBe(results.get(c.dir)!.report.sha256)
  })
})
