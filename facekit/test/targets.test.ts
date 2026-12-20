// Device targets: the table, face.json's "targets", the scaled fallback, palette-only images and the device header.
import { describe, expect, it } from 'vitest'
import { fitLayers, partsOffScreen } from '../src/compile/fit.ts'
import type { Layer } from '../src/compile/html.ts'
import { decodeImageBlock, encodeRgbaBlock, encodeRgbaList, type RgbaImage } from '../src/format/image.ts'
import { packMultiStyle, type FaceDefinition, type StyleInput } from '../src/format/pack.ts'
import { inspectFace } from '../src/format/binary.ts'
import { decodeFaceFile } from '../src/render/decode.ts'
import { previewHtml } from '../src/render/previewHtml.ts'
import { faceJsonSchema, targetsOf } from '../src/project.ts'
import { DEFAULT_TARGET_ID, DESIGN_SCREEN, TARGETS, boxOnScreen, fitTransform, onScreen, targetById } from '../src/targets.ts'
import { SOURCES } from '../src/format/sources.ts'

const solid = (width: number, height: number, rgba: [number, number, number, number]): RgbaImage => {
  const out = new Uint8Array(width * height * 4)
  for (let i = 0; i < width * height; i++) out.set(rgba, i * 4)
  return { rgba: out, width, height }
}
const alpha = (img: RgbaImage, x: number, y: number) => img.rgba[(y * img.width + x) * 4 + 3]!

describe('target table', () => {
  it('lists the Band 10 first, as the default, and every target has a consistent shape', () => {
    expect(DEFAULT_TARGET_ID).toBe('band-212x520')
    expect(TARGETS[0]!.id).toBe(DEFAULT_TARGET_ID)
    expect(TARGETS.map((t) => t.id)).toEqual(['band-212x520', 'band-192x490', 'band-336x480', 'watch-432x514'])
    for (const t of TARGETS) {
      expect(t.id).toBe(`${t.kind}-${t.width}x${t.height}`)
      if (t.shape === 'capsule') expect(t.radius).toBe(t.width / 2)
      expect(t.preview.width).toBeLessThanOrEqual(t.width)
      expect(t.devices.length).toBeGreaterThan(0)
    }
    // Only the Band 10 layout has been checked on a device; it alone runs Lua and keeps true-colour images.
    expect(TARGETS.filter((t) => t.testedOnDevice).map((t) => t.id)).toEqual(['band-212x520'])
    expect(TARGETS.filter((t) => t.lua).map((t) => t.id)).toEqual(['band-212x520'])
    expect(TARGETS.filter((t) => !t.paletteOnly).map((t) => t.id)).toEqual(['band-212x520'])
    expect(() => targetById('band-1x1')).toThrow(/band-212x520/)
  })

  it('knows which pixels each screen shows', () => {
    const band = targetById('band-212x520')
    expect(onScreen(band, 106, 260)).toBe(true)
    expect(onScreen(band, 0, 0)).toBe(false)
    expect(onScreen(band, 0, 260)).toBe(true)
    expect(onScreen(band, 212, 260)).toBe(false)
    const pro = targetById('band-336x480')
    expect(onScreen(pro, 0, 0)).toBe(false)
    expect(onScreen(pro, 10, 30)).toBe(true) // a band's corner, inside the Pro's smaller radius
    expect(boxOnScreen(pro, { x: 20, y: 20, width: 296, height: 440 })).toBe(true)
    expect(boxOnScreen(band, { x: 0, y: 0, width: 212, height: 40 })).toBe(false)
  })

  it('fits the 212×520 layout inside another screen, centred', () => {
    expect(fitTransform(DESIGN_SCREEN, DESIGN_SCREEN)).toEqual({ scale: 1, dx: 0, dy: 0 })
    const band9 = fitTransform(DESIGN_SCREEN, targetById('band-192x490'))
    expect(band9.scale).toBeCloseTo(192 / 212)
    expect(band9.dx).toBeCloseTo(0)
    expect(band9.dy).toBeGreaterThan(0)
    const pro = fitTransform(DESIGN_SCREEN, targetById('band-336x480'))
    expect(pro.scale).toBeCloseTo(480 / 520)
    expect(pro.dx).toBeGreaterThan(60)
  })
})

describe('face.json targets', () => {
  const base = { formatVersion: 1, name: 'T', description: 'A test face.', author: 'Me', license: 'MIT', tags: [], version: '1.0.0' }

  it('defaults to the Band 10', () => {
    expect(targetsOf(faceJsonSchema.parse(base))).toEqual(['band-212x520'])
    expect(targetsOf(faceJsonSchema.parse({ ...base, targets: ['band-192x490', 'band-212x520'] }))).toEqual(['band-192x490', 'band-212x520'])
  })

  it('refuses unknown, duplicate and empty target lists', () => {
    expect(faceJsonSchema.safeParse({ ...base, targets: ['band-999x999'] }).success).toBe(false)
    expect(faceJsonSchema.safeParse({ ...base, targets: ['band-212x520', 'band-212x520'] }).success).toBe(false)
    expect(faceJsonSchema.safeParse({ ...base, targets: [] }).success).toBe(false)
    expect(faceJsonSchema.safeParse({ ...base, responsive: 'yes' }).success).toBe(false)
  })
})

describe('scaled fallback', () => {
  const to = targetById('band-336x480')
  const { scale, dx, dy } = fitTransform(DESIGN_SCREEN, to)

  it('scales and moves every part, and draws the background on a black screen of the target size', async () => {
    const layers: Layer[] = [
      { kind: 'image', name: 'background', x: 0, y: 0, image: solid(212, 520, [40, 80, 160, 255]) },
      { kind: 'image', name: 'logo', x: 100, y: 200, image: solid(20, 10, [255, 255, 255, 255]) },
      { kind: 'tap', name: 'tap', x: 50, y: 300, width: 100, height: 60, app: 0x05 } as Layer,
    ]
    const [bg, logo, tap] = await fitLayers(layers, DESIGN_SCREEN, to)
    if (bg?.kind !== 'image' || logo?.kind !== 'image') throw new Error('images missing')
    expect([bg.x, bg.y, bg.image.width, bg.image.height]).toEqual([0, 0, 336, 480])
    // Black bars beside the scaled layout, the layout's own capsule corners cut, the middle kept.
    expect(Array.from(bg.image.rgba.subarray(0, 4))).toEqual([0, 0, 0, 255])
    const mid = ((240 * 336) + 168) * 4
    expect(bg.image.rgba[mid + 2]).toBeGreaterThan(140)
    const corner = ((Math.round(dy) + 2) * 336 + Math.round(dx) + 2) * 4
    expect(bg.image.rgba[corner + 2]).toBeLessThan(20)
    expect(logo.x).toBe(Math.round(100 * scale + dx))
    expect(logo.y).toBe(Math.round(200 * scale + dy))
    expect(logo.image.width).toBe(Math.round(120 * scale + dx) - Math.round(100 * scale + dx)) // edges rounded, so parts stay flush
    expect(tap).toMatchObject({ x: Math.round(50 * scale + dx), y: Math.round(300 * scale + dy) })
  })

  it('names live parts that reach into the corners, but not the background', () => {
    const band = targetById('band-212x520')
    const layers: Layer[] = [
      { kind: 'image', name: 'background', x: 0, y: 0, image: solid(212, 520, [255, 255, 255, 255]) },
      { kind: 'image', name: 'corner', x: 0, y: 0, image: solid(30, 30, [255, 255, 255, 255]) },
      { kind: 'image', name: 'middle', x: 80, y: 240, image: solid(30, 30, [255, 255, 255, 255]) },
    ]
    expect(partsOffScreen(layers, band)).toEqual(['corner'])
  })

  it('places numbers as the band draws them when checking the screen edges', () => {
    const band9 = targetById('band-192x490')
    const glyphs = Array.from({ length: 10 }, () => solid(20, 30, [255, 255, 255, 255]))
    const number = (name: string, x: number, align: 'left' | 'right' | 'center', extra: Partial<Layer> = {}) =>
      ({ kind: 'number', name, x, y: 200, source: SOURCES[0]!, digits: 1, align, leadingZero: false, spacing: 0, glyphs, ...extra }) as Layer
    expect(partsOffScreen([
      number('right edge', 188, 'right'), // draws at 168–188
      number('centred', 96, 'center'),
      number('left', 0, 'left'),
    ], band9)).toEqual([])
    expect(partsOffScreen([
      number('right past left edge', 10, 'right'), // draws at -10–10
      number('centred past left edge', 5, 'center'), // draws at -5–15
    ], band9)).toEqual(['right past left edge', 'centred past left edge'])
    // The unit follows the last digit's spacing: 150 + 2 × (10 + 5) = 180, so a 15 px unit reaches past 192.
    const unit = number('unit', 150, 'left', { digits: 2, spacing: 5, glyphs: Array.from({ length: 10 }, () => solid(10, 30, [255, 255, 255, 255])), unit: solid(15, 30, [255, 255, 255, 255]) })
    expect(partsOffScreen([unit], band9)).toEqual(['unit'])
  })

  it("keeps a number's unit at its own height when scaling, below the digits too", async () => {
    const layer = {
      kind: 'number', name: 'hr', x: 50, y: 200, source: SOURCES[0]!, digits: 3, align: 'left', leadingZero: false, spacing: 2,
      glyphs: Array.from({ length: 10 }, () => solid(20, 30, [255, 255, 255, 255])), unit: solid(40, 42, [255, 255, 255, 255]),
    } as Layer
    const [scaled] = await fitLayers([layer], DESIGN_SCREEN, to)
    if (scaled?.kind !== 'number' || !scaled.unit) throw new Error('number missing')
    expect(scaled.glyphs[0]!.height).toBe(Math.round(30 * scale))
    expect([scaled.unit.width, scaled.unit.height]).toEqual([Math.round(40 * scale), Math.round(42 * scale)])
  })
})

describe('palette-only images', () => {
  it('quantises images with more than 256 colours instead of storing true colour', () => {
    const img: RgbaImage = { rgba: new Uint8Array(64 * 64 * 4), width: 64, height: 64 }
    for (let i = 0; i < 64 * 64; i++) img.rgba.set([i & 0xff, (i >> 4) & 0xff, (i * 7) & 0xff, 255], i * 4)
    expect(encodeRgbaBlock(img, true).sign).toBe(0x00)
    const only = encodeRgbaBlock(img, true, false, { paletteOnly: true })
    expect(only.sign).toBe(0x10)
    const back = decodeImageBlock(only.block, 0)
    expect([back.width, back.height]).toEqual([64, 64])
    expect(alpha(back, 10, 10)).toBe(255)
  })

  it('compresses every palette image, as those devices\' own faces do, even when raw would be smaller', () => {
    // Noise in 256 colours (mulberry32): raw palette pixels are smaller than RLE.
    let seed = 7
    const random = () => {
      seed = (seed + 0x6d2b79f5) | 0
      let t = Math.imul(seed ^ (seed >>> 15), 1 | seed)
      t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t
      return (t ^ (t >>> 14)) >>> 0
    }
    const palette = Array.from({ length: 256 }, () => [random() & 255, random() & 255, random() & 255, 255])
    const img: RgbaImage = { rgba: new Uint8Array(64 * 64 * 4), width: 64, height: 64 }
    for (let i = 0; i < 64 * 64; i++) img.rgba.set(palette[random() & 255]!, i * 4)
    expect(encodeRgbaBlock(img, true).compressed).toBe(false)
    expect(encodeRgbaBlock(img, true, false, { paletteOnly: true })).toMatchObject({ sign: 0x10, compressed: true })
    expect(encodeRgbaList([img, img], true).compressed).toBe(false)
    expect(encodeRgbaList([img, img], true, { paletteOnly: true })).toMatchObject({ sign: 0x10, compressed: true })
  })
})

describe('device header (records: "device")', () => {
  const definition = (name: string, aod: boolean): FaceDefinition => ({
    name, id: '712345678', previewImg: 'preview',
    elementsNormal: [{ type: 'image', x: 0, y: 0, image: 'bg' }],
    elementsAod: aod ? [{ type: 'image', x: 0, y: 0, image: 'bg' }] : [],
  })
  const loader = async (key: string): Promise<RgbaImage> => (key === 'preview' ? solid(122, 310, [10, 20, 30, 255]) : solid(192, 490, [0, 0, 0, 255]))
  const pack = (count: number, aod: boolean) => {
    const styles: StyleInput[] = Array.from({ length: count }, (_, i) => ({ name: `S${i}`, definition: definition(`S${i}`, aod), images: { normal: loader, aod: loader } }))
    return packMultiStyle('712345678', 'Multi', styles, true, { order: 'interleaved', oneBasedSingles: true, indexedPreviews: true, records: 'device' })
  }
  const header = (bin: Uint8Array) => {
    const view = new DataView(bin.buffer, bin.byteOffset, bin.byteLength)
    return { version: view.getUint32(0x04, true), x14: view.getUint32(0x14, true), records: view.getUint16(0x1c, true), flags: view.getUint16(0x1e, true) }
  }

  it('writes named records with the header values of the devices\' own faces', async () => {
    const bin = await pack(3, true)
    expect(header(bin)).toEqual({ version: 0x10000, x14: 0x10000, records: 6, flags: 6 })
    expect(inspectFace(bin).header.namedFaces).toBe(true)
    expect(inspectFace(bin).warnings).toEqual([])
    expect(decodeFaceFile(bin).styles.map((s) => s.name)).toEqual(['S0', 'S1', 'S2'])
  })

  it('leaves out always-on records when no style has an always-on screen', async () => {
    expect(header(await pack(1, false))).toMatchObject({ records: 1, flags: 0 })
    expect(header(await pack(2, false))).toMatchObject({ records: 2, flags: 2 })
    expect(header(await pack(1, true))).toMatchObject({ records: 2, flags: 4 })
  })
})

describe('preview page', () => {
  it('offers a switcher when there are several targets', async () => {
    const bin = await packMultiStyle('712345678', 'Multi', [{
      name: 'A',
      definition: { name: 'A', id: '712345678', previewImg: 'preview', elementsNormal: [{ type: 'image', x: 0, y: 0, image: 'bg' }], elementsAod: [] },
      images: { normal: async (k) => (k === 'preview' ? solid(106, 260, [1, 2, 3, 255]) : solid(212, 520, [0, 0, 0, 255])), aod: async () => solid(1, 1, [0, 0, 0, 0]) },
    }], true, { records: 'device' })
    const face = decodeFaceFile(bin)
    const html = await previewHtml(TARGETS.slice(0, 2).map((t) => ({ id: t.id, label: t.devices.join(', '), screen: t, face })))
    expect(html).toContain('band-212x520')
    expect(html).toContain('band-192x490')
  })
})
