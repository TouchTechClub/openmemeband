// End-to-end: build test pages in Chromium, then check the built files. Needs Chromium, as build.test.ts.
import { existsSync } from 'node:fs'
import { cp, mkdir, readFile, writeFile } from 'node:fs/promises'
import path from 'node:path'
import type { Browser } from 'playwright-core'
import { afterAll, beforeAll, describe, expect, it } from 'vitest'
import { buildProject } from '../src/build.ts'
import type { RgbaImage } from '../src/format/image.ts'
import { haveChromium, ROOT, startBuilds, stopBuilds } from './examples.ts'

describe.skipIf(!haveChromium)('facekit build: pages', () => {
  let browser: Browser
  let tmp: string

  beforeAll(async () => { ({ browser, tmp } = await startBuilds()) })
  afterAll(() => stopBuilds(browser, tmp))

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
    // A triangular edit path leaves the lower corners clear.
    const frame = line.options[0]!.editFrame
    const alpha = (x: number, y: number) => frame.rgba[(y * frame.width + x) * 4 + 3]!
    expect(alpha(54, 2)).toBeGreaterThan(0)
    expect(alpha(2, 30)).toBe(0)
    expect(alpha(54, 37)).toBeGreaterThan(0)
    // The band skips slot children left of or above the slot; the 1px padding of a left-aligned number is nudged in.
    expect(line.options.every((o) => o.children.every((c) => c.x >= line.x && c.y >= line.y))).toBe(true)

    // The Band 11 editor scales the full-size images on the device.
    const band11 = result.targets.find((t) => t.id === 'band11-212x520')!
    const full = band11.decoded!.styles[0]!.normal.filter((e) => e.kind === 'slot')
    expect(full).toHaveLength(2)
    for (const slot of full) {
      for (const option of slot.options) {
        expect([option.icon.width, option.icon.height]).toEqual([slot.width, slot.height])
        expect([option.editFrame.width, option.editFrame.height]).toEqual([slot.width, slot.height])
      }
    }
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
