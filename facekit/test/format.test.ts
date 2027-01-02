import { describe, expect, it } from 'vitest'
import {
  cropTransparentBorder,
  decodeImageBlock,
  decodeImageListBlock,
  encodeRgbaBlock,
  encodeRgbaList,
  quantizeRgba,
  resizeRgba,
  type RgbaImage,
} from '../src/format/image.ts'
import { decodeRle, encodeRle } from '../src/format/rle.ts'
import { packFace, packMultiStyle, type FaceDefinition, type StyleInput } from '../src/format/pack.ts'
import { inspectFace, isBand10History } from '../src/format/binary.ts'
import { decodeFaceFile } from '../src/render/decode.ts'
import { drawElements } from '../src/render/draw.ts'
import { DEFAULT_SIMULATION } from '../src/format/sources.ts'

function solid(width: number, height: number, rgba: [number, number, number, number]): RgbaImage {
  const out = new Uint8Array(width * height * 4)
  for (let i = 0; i < width * height; i++) out.set(rgba, i * 4)
  return { rgba: out, width, height }
}

function stripes(width: number, height: number): RgbaImage {
  const out = new Uint8Array(width * height * 4)
  for (let y = 0; y < height; y++) for (let x = 0; x < width; x++) out.set([(x * 40) % 256, y * 10, 200, x % 3 === 0 ? 0 : 255], (y * width + x) * 4)
  return { rgba: out, width, height }
}

function assertVisuallyEqual(actual: RgbaImage, expected: RgbaImage): void {
  expect([actual.width, actual.height]).toEqual([expected.width, expected.height])
  expect(actual.rgba.length).toBe(expected.rgba.length)
  for (let i = 0; i < expected.rgba.length; i += 4) {
    expect(actual.rgba[i + 3]).toBe(expected.rgba[i + 3])
    if (expected.rgba[i + 3] !== 0) {
      expect([actual.rgba[i], actual.rgba[i + 1], actual.rgba[i + 2]]).toEqual([
        expected.rgba[i],
        expected.rgba[i + 1],
        expected.rgba[i + 2],
      ])
    }
  }
}

/** Reference decoder matching docs/protocol/face-previews.md §1.3 and FacePreview.kt. */
function specUnpackRle(encoded: Uint8Array, unit: number, rawLength: number): Uint8Array {
  const out = new Uint8Array(rawLength)
  let i = 0
  let o = 0
  while (i < encoded.length && o < rawLength) {
    const ctrl = encoded[i++]!
    const count = ctrl & 0x7f
    expect(count).toBeGreaterThan(0)
    if ((ctrl & 0x80) !== 0) {
      const len = count * unit
      expect(i + len).toBeLessThanOrEqual(encoded.length)
      expect(o + len).toBeLessThanOrEqual(rawLength)
      out.set(encoded.subarray(i, i + len), o)
      i += len
      o += len
    } else {
      expect(i + unit).toBeLessThanOrEqual(encoded.length)
      expect(o + count * unit).toBeLessThanOrEqual(rawLength)
      for (let r = 0; r < count; r++) {
        out.set(encoded.subarray(i, i + unit), o)
        o += unit
      }
      i += unit
    }
  }
  expect(i).toBe(encoded.length)
  expect(o).toBe(rawLength)
  return out
}

describe('image codec', () => {
  it('writes the shortest RLE, and reads it back, matching face-previews.md §1.3', () => {
    const cases: [Uint8Array, number][] = [
      [Uint8Array.of(42), 2],
      [Uint8Array.of(7, 7, 8, 8, 9, 9), 6], // three repeats, not one 7-byte literal
      [Uint8Array.from({ length: 300 }, (_, i) => (i < 120 ? 7 : i % 5)), 184],
      [Uint8Array.from({ length: 257 }, (_, i) => (i === 128 ? 99 : i < 128 ? 1 : 2)), 8],
      [Uint8Array.from({ length: 512 }, (_, i) => (i * 37 + 13) & 0xff), 517],
    ]
    for (const [data, length] of cases) {
      const encoded = encodeRle(data, 1)
      expect(decodeRle(encoded, data.length, 1)).toEqual(data)
      expect(specUnpackRle(encoded, 1, data.length)).toEqual(data)
      expect(encoded.length).toBe(length)
    }

    // 32-bit pixels: a repeat of 20 (5 bytes), then 80 literal pixels (321 bytes).
    const pixels32 = Uint8Array.from({ length: 400 }, (_, i) => (i < 80 ? i % 4 : (i * 17) & 0xff))
    const encoded32 = encodeRle(pixels32, 4)
    expect(decodeRle(encoded32, pixels32.length, 4)).toEqual(pixels32)
    expect(specUnpackRle(encoded32, 4, pixels32.length)).toEqual(pixels32)
    expect(encoded32.length).toBe(326)
    expect(encodeRle(new Uint8Array(0), 1)).toEqual(new Uint8Array(0))
  })

  it('round-trips palette images, compressed and not', () => {
    const img = stripes(23, 11)
    for (const compress of [true, false]) {
      const block = encodeRgbaBlock(img, compress)
      const back = decodeImageBlock(block.block, 0)
      assertVisuallyEqual(back, img)
    }
  })

  it('normalises fully transparent pixels so they share one palette index', () => {
    // 300 distinct transparent RGB colours + 4 opaque colours: without normalisation this overflows 256 colours.
    const width = 20
    const height = 20
    const rgba = new Uint8Array(width * height * 4)
    for (let i = 0; i < width * height; i++) {
      const o = i * 4
      if (i < 300) {
        rgba[o] = i & 0xff
        rgba[o + 1] = (i * 3) & 0xff
        rgba[o + 2] = (i * 7) & 0xff
        rgba[o + 3] = 0
      } else {
        rgba[o] = (i % 4) * 60
        rgba[o + 1] = 120
        rgba[o + 2] = 200
        rgba[o + 3] = 255
      }
    }
    const img: RgbaImage = { rgba, width, height }
    const normalized = encodeRgbaBlock(img, true)
    expect(normalized.sign).toBe(0x10)
    expect(normalized.colors).toBe(5)
    assertVisuallyEqual(decodeImageBlock(normalized.block, 0), img)
  })

  it('auto-selects uncompressed or 32-bit when smaller than compressed palette', () => {
    // 1x1 pixel: 32-bit raw is 16 bytes vs palette RLE ~37 bytes.
    const tiny = solid(1, 1, [10, 20, 30, 255])
    const tinyEncoded = encodeRgbaBlock(tiny, true)
    expect(tinyEncoded.sign).toBe(0)
    expect(tinyEncoded.compressed).toBe(false)
    expect(tinyEncoded.block.length).toBe(16)
    assertVisuallyEqual(decodeImageBlock(tinyEncoded.block, 0), tiny)

    // Incompressible 256-colour pattern (no runs): palette uncompressed beats palette RLE overhead.
    const width = 64
    const height = 32
    const noisy = new Uint8Array(width * height * 4)
    for (let i = 0; i < width * height; i++) {
      const c = (i * 73 + Math.floor(i / 256) * 19) & 0xff
      noisy.set([c, (c * 3) & 0xff, (c * 5) & 0xff, 255], i * 4)
    }
    const noisyImg: RgbaImage = { rgba: noisy, width, height }
    const autoNoisy = encodeRgbaBlock(noisyImg, true)
    expect(autoNoisy).toMatchObject({ sign: 0x10, compressed: false })
    assertVisuallyEqual(decodeImageBlock(autoNoisy.block, 0), noisyImg)
  })

  it('round-trips image lists pixel-identically across formats', () => {
    const frames = [stripes(16, 12), solid(16, 12, [40, 80, 120, 255]), stripes(16, 12)]
    for (const compress of [true, false]) {
      const encoded = encodeRgbaList(frames, compress)
      const decoded = decodeImageListBlock(encoded.block, 0)
      expect(decoded).toHaveLength(frames.length)
      for (let i = 0; i < frames.length; i++) assertVisuallyEqual(decoded[i]!, frames[i]!)
    }
  })

  it('crops transparent borders cleanly and preserves fully transparent images as 1×1', () => {
    const padded = new Uint8Array(20 * 16 * 4)
    for (let y = 3; y <= 10; y++) {
      for (let x = 5; x <= 14; x++) {
        padded.set([200, 100, 50, 255], (y * 20 + x) * 4)
      }
    }
    const cropped = cropTransparentBorder({ rgba: padded, width: 20, height: 16 })
    expect([cropped.offsetX, cropped.offsetY, cropped.image.width, cropped.image.height]).toEqual([5, 3, 10, 8])

    const empty = cropTransparentBorder({ rgba: new Uint8Array(10 * 10 * 4), width: 10, height: 10 })
    expect([empty.offsetX, empty.offsetY, empty.image.width, empty.image.height]).toEqual([0, 0, 1, 1])
  })

  it('resizes and quantises images deterministically', () => {
    const src = stripes(212, 520)
    const resized = resizeRgba(src, 106, 260)
    expect([resized.width, resized.height]).toEqual([106, 260])
    const quantized = quantizeRgba(resized, 64, false)
    const encoded = encodeRgbaBlock(quantized, true)
    expect(encoded.sign).toBe(0x10)
    expect(encoded.colors).toBeLessThanOrEqual(64)
    assertVisuallyEqual(decodeImageBlock(encoded.block, 0), quantized)
  })
})

const definition = (name: string): FaceDefinition => ({
  name, id: '712345678', previewImg: 'preview',
  elementsNormal: [
    { type: 'image', x: 0, y: 0, image: 'bg' },
    { type: 'number', x: 100, y: 200, dataSrc: '0821', imageList: Array.from({ length: 10 }, (_, i) => `d${i}`), showCount: 5, align: 1, spacing: 2, showZero: false },
    { type: 'list', x: 10, y: 20, dataSrc: '0841', imageList: ['b0', 'b1'], imageIndexList: [0, 50] },
  ],
  elementsAod: [{ type: 'image', x: 0, y: 0, image: 'bg' }],
})
const loader = async (key: string): Promise<RgbaImage> => {
  if (key === 'preview') return solid(212, 520, [10, 20, 30, 255])
  if (key === 'bg') return solid(212, 520, [0, 0, 0, 255])
  return stripes(12, 16)
}

describe('packer', () => {
  it('packs a single-style face that decodes back', async () => {
    const bin = await packFace(definition('Single'), { normal: loader, aod: loader })
    const face = decodeFaceFile(bin)
    expect(face.id).toBe('712345678')
    expect(face.styles).toHaveLength(1)
    expect(face.styles[0]!.normal.map((e) => e.kind)).toEqual(['image', 'number', 'list'])
    expect(face.warnings).toEqual([])
  })

  it('packs multi-style faces with the style-picker header', async () => {
    for (const n of [2, 5, 8]) {
      const styles: StyleInput[] = Array.from({ length: n }, (_, i) => ({ name: `S${i}`, definition: definition(`S${i}`), images: { normal: loader, aod: loader } }))
      const bin = await packMultiStyle('712345678', 'Multi', styles, true, { oneBasedSingles: true, indexedPreviews: true })
      const view = new DataView(bin.buffer, bin.byteOffset, bin.byteLength)
      expect(view.getUint16(0x1e, true)).toBe(Math.max(14, 2 * n + 2))
      const face = decodeFaceFile(bin)
      expect(face.styles.map((s) => s.name)).toEqual(styles.map((s) => s.name))
      expect(inspectFace(bin).warnings).toEqual([])
    }
  })

  it('deduplicates identical resources within a face without altering decoded output', async () => {
    const def: FaceDefinition = {
      name: 'DupWithin',
      id: '712345678',
      previewImg: 'preview',
      elementsNormal: [
        { type: 'image', x: 0, y: 0, image: 'bg' },
        { type: 'number', x: 20, y: 100, dataSrc: '0811', imageList: Array.from({ length: 10 }, (_, i) => `h${i}`), showCount: 2, align: 1, spacing: 0, showZero: true },
        { type: 'number', x: 20, y: 200, dataSrc: '1011', imageList: Array.from({ length: 10 }, (_, i) => `m${i}`), showCount: 2, align: 1, spacing: 0, showZero: true },
      ],
      elementsAod: [{ type: 'image', x: 0, y: 0, image: 'bg' }],
    }
    const withDedupe = await packFace(def, { normal: loader, aod: loader }, true, { dedupeWithinFace: true })
    const withoutDedupe = await packFace(def, { normal: loader, aod: loader }, true, { dedupeWithinFace: false })
    expect(withDedupe.length).toBeLessThan(withoutDedupe.length)
    expect(inspectFace(withDedupe).faces[0]!.header.sections[3].count).toBe(1)
    expect(inspectFace(withoutDedupe).faces[0]!.header.sections[3].count).toBe(2)

    const a = drawElements(decodeFaceFile(withDedupe).styles[0]!.normal, DEFAULT_SIMULATION)
    const b = drawElements(decodeFaceFile(withoutDedupe).styles[0]!.normal, DEFAULT_SIMULATION)
    expect(Buffer.compare(Buffer.from(a.rgba), Buffer.from(b.rgba))).toBe(0)
  })

  it('crops padded single images and list widgets while preserving exact rendered pixels', async () => {
    const padded = new Uint8Array(40 * 30 * 4)
    for (let y = 6; y < 20; y++) {
      for (let x = 8; x < 30; x++) {
        padded.set([255, 80, 40, 255], (y * 40 + x) * 4)
      }
    }
    const paddedImg: RgbaImage = { rgba: padded, width: 40, height: 30 }
    const def: FaceDefinition = {
      name: 'Crop',
      id: '712345678',
      previewImg: 'preview',
      elementsNormal: [
        { type: 'image', x: 0, y: 0, image: 'bg' },
        { type: 'image', x: 50, y: 60, image: 'badge' },
        { type: 'list', x: 10, y: 120, dataSrc: '0841', imageList: ['badge', 'badge'], imageIndexList: [0, 50] },
        { type: 'number', x: 20, y: 240, dataSrc: '0811', imageList: Array.from({ length: 10 }, () => 'badge'), showCount: 2, align: 1, spacing: 2, showZero: true },
      ],
      elementsAod: [],
    }
    const load = async (key: string): Promise<RgbaImage> => (key === 'badge' ? paddedImg : loader(key))
    const croppedBin = await packFace(def, { normal: load, aod: load }, true, { cropTransparent: true })
    const uncroppedBin = await packFace(def, { normal: load, aod: load }, true, { cropTransparent: false })
    expect(croppedBin.length).toBeLessThan(uncroppedBin.length)

    const decodedCropped = decodeFaceFile(croppedBin).styles[0]!.normal
    const decodedUncropped = decodeFaceFile(uncroppedBin).styles[0]!.normal
    // Standalone image & list are cropped and shifted; number widget glyphs keep their uncropped advance width.
    expect(decodedCropped[1]!.kind === 'image' && [decodedCropped[1]!.x, decodedCropped[1]!.y, decodedCropped[1]!.image.width, decodedCropped[1]!.image.height]).toEqual([58, 66, 22, 14])
    expect(decodedCropped[2]!.kind === 'list' && [decodedCropped[2]!.x, decodedCropped[2]!.y, decodedCropped[2]!.frames[0]!.width, decodedCropped[2]!.frames[0]!.height]).toEqual([18, 126, 22, 14])
    expect(decodedCropped[3]!.kind === 'number' && [decodedCropped[3]!.glyphs[0]!.width, decodedCropped[3]!.glyphs[0]!.height]).toEqual([40, 30])
    // Original input elements were not mutated.
    expect([def.elementsNormal[1]!.x, def.elementsNormal[1]!.y]).toEqual([50, 60])
    // Rendered canvases are pixel-identical.
    expect(
      Buffer.compare(
        Buffer.from(drawElements(decodedCropped, DEFAULT_SIMULATION).rgba),
        Buffer.from(drawElements(decodedUncropped, DEFAULT_SIMULATION).rgba),
      ),
    ).toBe(0)
  })

  it('supports opt-in cross-record deduplication', async () => {
    const styles: StyleInput[] = [0, 1, 2].map((i) => ({
      name: `S${i}`,
      definition: definition(`S${i}`),
      images: {
        normal: async (key) => (key === 'bg' ? solid(212, 520, [i * 30, 10, 20, 255]) : loader(key)),
        aod: loader,
      },
    }))
    const base = await packMultiStyle('712345678', 'Multi', styles, true, {
      oneBasedSingles: true,
      indexedPreviews: true,
    })
    const shared = await packMultiStyle('712345678', 'Multi', styles, true, {
      oneBasedSingles: true,
      indexedPreviews: true,
      dedupeAcrossRecords: true,
    })
    expect(shared.length).toBeLessThan(base.length)
    const view = new DataView(shared.buffer, shared.byteOffset, shared.byteLength)
    expect(view.getUint16(0x1e, true)).toBe(14)

    const inspection = inspectFace(shared)
    expect(inspection.warnings).toEqual([])
    // All 3 identical AOD face records share the same definition table offset.
    expect(inspection.faces[3]!.header.sections[0].offset).toBe(inspection.faces[1]!.header.sections[0].offset)
    expect(inspection.faces[5]!.header.sections[0].offset).toBe(inspection.faces[1]!.header.sections[0].offset)

    const decodedBase = decodeFaceFile(base)
    const decodedShared = decodeFaceFile(shared)
    expect(decodedShared.warnings).toEqual([])
    expect(decodedShared.styles).toHaveLength(3)
    for (let i = 0; i < 3; i++) {
      expect(
        Buffer.compare(
          Buffer.from(drawElements(decodedShared.styles[i]!.normal, DEFAULT_SIMULATION).rgba),
          Buffer.from(drawElements(decodedBase.styles[i]!.normal, DEFAULT_SIMULATION).rgba),
        ),
      ).toBe(0)
      expect(
        Buffer.compare(
          Buffer.from(drawElements(decodedShared.styles[i]!.aod!, DEFAULT_SIMULATION).rgba),
          Buffer.from(drawElements(decodedBase.styles[i]!.aod!, DEFAULT_SIMULATION).rgba),
        ),
      ).toBe(0)
    }
  })

  it('supports optional preview resizing and colour reduction without changing defaults', async () => {
    const previewImg = stripes(212, 520)
    const load = async (key: string): Promise<RgbaImage> => (key === 'preview' ? previewImg : loader(key))

    const defBin = await packFace(definition('Prev'), { normal: load, aod: load })
    const smallBin = await packFace(definition('Prev'), { normal: load, aod: load }, true, {
      preview: { width: 106, height: 260, colors: 64 },
    })

    const defPreview = decodeFaceFile(defBin).styles[0]!.preview!
    const smallPreview = decodeFaceFile(smallBin).styles[0]!.preview!
    expect([defPreview.width, defPreview.height]).toEqual([212, 520])
    expect([smallPreview.width, smallPreview.height]).toEqual([106, 260])
    expect(smallBin.length).toBeLessThan(defBin.length)
  })

  it('writes analog hands (pointer widgets) and draws them rotated', async () => {
    // A 4×20 hand pointing up: opaque top half, transparent bottom half, pivot at its centre.
    const hand: RgbaImage = { rgba: new Uint8Array(4 * 20 * 4), width: 4, height: 20 }
    for (let y = 0; y < 10; y++) for (let x = 0; x < 4; x++) hand.rgba.set([255, 255, 255, 255], (y * 4 + x) * 4)
    const def: FaceDefinition = {
      name: 'Hands', id: '712345678', previewImg: 'preview',
      elementsNormal: [
        { type: 'image', x: 0, y: 0, image: 'bg' },
        { type: 'pointer', x: 104, y: 250, dataSrc: '1011', image: 'hand', pivotX: 2, pivotY: 10, valueStart: 0, valueEnd: 60, angleStart: 0, angleEnd: 360 },
        { type: 'pointer', x: 104, y: 250, dataSrc: '0841', image: 'hand', pivotX: 2, pivotY: 10, valueStart: 0, valueEnd: 100, angleStart: -120, angleEnd: 120 },
      ],
      elementsAod: [{ type: 'image', x: 0, y: 0, image: 'bg' }],
    }
    const load = async (key: string): Promise<RgbaImage> => (key === 'hand' ? hand : loader(key))
    const bin = await packFace(def, { normal: load, aod: load })
    const info = inspectFace(bin)
    const widgets = info.faces[0]!.definitions.filter((d) => d.type === 7)
    expect(widgets.map((d) => d.length)).toEqual([32, 32])
    const gauge = bin.subarray(widgets[1]!.offset, widgets[1]!.offset + 32)
    expect(Buffer.from(gauge).toString('hex')).toBe('08410030' + '0000e803' + '01000002' + '00000000' + '00640000' + '02000a00' + '50fb6009' + '00000000')

    const face = decodeFaceFile(bin)
    const minute = face.styles[0]!.normal[1]!
    expect(minute).toMatchObject({ kind: 'hand', source: 'minute', x: 104, y: 250, pivotX: 2, pivotY: 10, valueStart: 0, valueEnd: 60, angleStart: 0, angleEnd: 360 })
    // At :15 the minute hand points right: lit pixels east of the pivot (106, 260), none above it.
    const img = drawElements([face.styles[0]!.normal[0]!, minute], { ...DEFAULT_SIMULATION, time: '2026-07-14T10:15:00' })
    const lit = (x: number, y: number) => img.rgba[(y * 212 + x) * 4]! > 128
    expect(lit(112, 260)).toBe(true)
    expect(lit(106, 254)).toBe(false)
  })

  it('writes the frame count into animation records', async () => {
    const def: FaceDefinition = {
      name: 'Anim', id: '712345678', previewImg: 'preview',
      elementsNormal: [{ type: 'animation', x: 0, y: 0, imageList: ['a0', 'a1', 'a2'], animInterval: 100, animRepeat: 1 }],
      elementsAod: [{ type: 'image', x: 0, y: 0, image: 'bg' }],
    }
    const load = async (key: string): Promise<RgbaImage> => (key.startsWith('a') ? solid(10, 10, [Number(key[1]) * 80, 0, 0, 255]) : loader(key))
    const bin = await packFace(def, { normal: load, aod: load })
    const anim = inspectFace(bin).faces[0]!.definitions.find((d) => d.type === 4)!
    expect(Array.from(bin.subarray(anim.offset + 4, anim.offset + 10))).toEqual([3, 0, 100, 0, 1, 0])
  })

  it('writes tap areas and flex rows as type-9 groups and decodes them back', async () => {
    const def: FaceDefinition = {
      name: 'Groups', id: '712345678', previewImg: 'preview',
      elementsNormal: [
        { type: 'image', x: 0, y: 0, image: 'bg' },
        { type: 'group', x: 20, y: 30, width: 60, height: 40, tapApp: 0x05, children: [{ type: 'image', x: 0, y: 0, image: 'clear' }] },
        {
          type: 'group', x: 10, y: 300, width: 190, height: 16, flex: { justify: 'center', gap: 4 },
          children: [
            { type: 'number', x: 0, y: 0, dataSrc: '0821', imageList: Array.from({ length: 10 }, (_, i) => `d${i}`), showCount: 5, align: 1, spacing: 0, showZero: false },
            { type: 'image', x: 0, y: 0, image: 'slash' },
          ],
        },
      ],
      elementsAod: [{ type: 'image', x: 0, y: 0, image: 'bg' }],
    }
    const load = async (key: string): Promise<RgbaImage> => {
      if (key === 'clear') return solid(60, 40, [0, 0, 0, 0])
      if (key === 'slash') return solid(6, 16, [255, 255, 255, 255])
      if (key.startsWith('d')) return solid(12, 16, [255, 255, 255, 255])
      return loader(key)
    }
    const bin = await packFace(def, { normal: load, aod: load })
    const groups = inspectFace(bin).faces[0]!.definitions.filter((d) => d.type === 9)
    expect(groups).toHaveLength(2)
    const word = (g: (typeof groups)[number], at: number) => bin[g.offset + at]! | (bin[g.offset + at + 1]! << 8)
    // Tap box: layout 1, app 5, flags 3; then height before width.
    expect(bin[groups[0]!.offset + 40]).toBe(1)
    expect(word(groups[0]!, 42)).toBe(0x1053)
    expect([word(groups[0]!, 52), word(groups[0]!, 54)]).toEqual([40, 60])
    // Flex row: layout 5, two parts, then h, w and the flex word (centre, gap 4).
    expect(bin[groups[1]!.offset + 40]).toBe(2)
    expect(word(groups[1]!, 42) >> 12).toBe(5)
    expect([word(groups[1]!, 60), word(groups[1]!, 62)]).toEqual([16, 190])
    expect(Array.from(bin.subarray(groups[1]!.offset + 64, groups[1]!.offset + 68))).toEqual([0x24, (4 << 3) | 1, 0, 0])

    const face = decodeFaceFile(bin)
    const [, tap, row] = face.styles[0]!.normal
    expect(tap).toMatchObject({ kind: 'group', x: 20, y: 30, width: 60, height: 40, tapApp: 5 })
    expect(row).toMatchObject({ kind: 'group', x: 10, y: 300, width: 190, height: 16, flex: { justify: 'center', gap: 4 } })
    // 7645 steps + slash: 4×12 + 4 + 6 = 58px wide, centred in the 190px row from x = 10.
    const img = drawElements(face.styles[0]!.normal, DEFAULT_SIMULATION)
    const lit = (x: number, y: number) => img.rgba[(y * 212 + x) * 4]! > 128
    expect(lit(10 + 66, 305)).toBe(true)
    expect(lit(10 + 66 + 58, 305)).toBe(false)
    expect(lit(10 + 65, 305)).toBe(false)
  })

  it('writes arc and bar progress widgets and draws them cut at the value', async () => {
    const def: FaceDefinition = {
      name: 'Progress', id: '712345678', previewImg: 'preview',
      elementsNormal: [
        { type: 'image', x: 0, y: 0, image: 'bg' },
        {
          type: 'arc', x: 56, y: 100, dataSrc: '0841', image: 'full', background: 'empty', pivotX: 50, pivotY: 50,
          valueStart: 0, valueEnd: 100, angleStart: 0, angleEnd: 360, barRadius: 45, barWidth: 10,
        },
        { type: 'bar', x: 6, y: 400, dataSrc: '0841', image: 'line', background: 'track', startX: 0, startY: 5, endX: 200, endY: 5, valueStart: 0, valueEnd: 100, barWidth: 10 },
      ],
      elementsAod: [{ type: 'image', x: 0, y: 0, image: 'bg' }],
    }
    const load = async (key: string): Promise<RgbaImage> => {
      if (key === 'full') return solid(100, 100, [255, 255, 255, 255])
      if (key === 'empty') return solid(100, 100, [0, 0, 255, 255])
      if (key === 'line') return solid(200, 10, [255, 255, 255, 255])
      if (key === 'track') return solid(200, 10, [0, 0, 255, 255])
      return loader(key)
    }
    const bin = await packFace(def, { normal: load, aod: load })
    const widgets = inspectFace(bin).faces[0]!.definitions.filter((d) => d.type === 7)
    expect(widgets.map((d) => bin[d.offset + 3])).toEqual([0x40, 0x50])
    const arcAt = widgets[0]!.offset
    const u16 = (at: number) => bin[at]! | (bin[at + 1]! << 8)
    expect([u16(arcAt + 28), u16(arcAt + 30), u16(arcAt + 34), u16(arcAt + 36), u16(arcAt + 38)]).toEqual([50, 50, 3600, 45, 10])

    const face = decodeFaceFile(bin)
    const [, arc, bar] = face.styles[0]!.normal
    expect(arc).toMatchObject({ kind: 'arc', source: 'battery', pivotX: 50, pivotY: 50, valueStart: 0, valueEnd: 100, angleStart: 0, angleEnd: 360, radius: 45, width: 10 })
    expect(bar).toMatchObject({ kind: 'bar', source: 'battery', startX: 0, startY: 5, endX: 200, endY: 5, width: 10 })
    // Battery 82%: the arc is full clockwise from 12 o'clock to about 10 o'clock, the bar to x = 6 + 164.
    const img = drawElements(face.styles[0]!.normal, { ...DEFAULT_SIMULATION, battery: 82 })
    const px = (x: number, y: number) => Array.from(img.rgba.subarray((y * 212 + x) * 4, (y * 212 + x) * 4 + 3))
    expect(px(106 + 30, 150)).toEqual([255, 255, 255]) // 3 o'clock: filled
    expect(px(106 - 30, 150 - 20)).toEqual([0, 0, 255]) // about 10 o'clock: past 82%
    expect(px(6 + 150, 405)).toEqual([255, 255, 255])
    expect(px(6 + 180, 405)).toEqual([0, 0, 255])
  })

  it('assigns distinct resource IDs across styles and shares the always-on record', async () => {
    const native = definition('Native')
    native.elementsNormal.push({ type: 'slot', x: 0, y: 100, band10History: true })
    const custom = definition('Custom')
    custom.elementsNormal.push({
      type: 'slot', x: 10, y: 100, width: 100, height: 50,
      options: [{ name: 'Badge', icon: 'b0', editFrame: 'b1', children: [{ type: 'image', x: 0, y: 0, image: 'b0' }] }],
    })
    const styles = [native, custom].map((def) => ({ name: def.name, definition: def, images: { normal: loader, aod: loader } }))
    const bin = await packMultiStyle('712345678', 'Dual', styles, true, { dedupeAcrossRecords: true, oneBasedSingles: true })
    const { faces } = inspectFace(bin)
    expect(faces[3]!.header.sections[0].offset).toBe(faces[1]!.header.sections[0].offset)
    const ids = faces.slice(0, 3).flatMap((f) => f.definitions.filter((d) => d.type !== 0).map((d) => [d.type, d.index].join(':')))
    expect(new Set(ids).size).toBe(ids.length)
    expect(decodeFaceFile(bin).styles[1]!.normal.at(-1)).toMatchObject({ kind: 'slot', options: [{ name: 'Badge' }] })
  })

  it('sets the no-data flag only for AQI lists ending at the maximum threshold', async () => {
    const def = definition('AQI')
    def.elementsNormal = [
      { type: 'list', x: 0, y: 0, dataSrc: '5031', imageList: ['b0', 'b1'], imageIndexList: [0, 2147483647] },
      { type: 'list', x: 0, y: 20, dataSrc: '5031', imageList: ['b0', 'b1'], imageIndexList: [0, 50] },
      { type: 'list', x: 0, y: 40, dataSrc: '0841', imageList: ['b0', 'b1'], imageIndexList: [0, 2147483647] },
    ]
    const bin = await packFace(def, { normal: loader, aod: loader })
    const view = new DataView(bin.buffer, bin.byteOffset, bin.byteLength)
    const widgets = inspectFace(bin).faces[0]!.definitions.filter((d) => d.type === 7)
    expect(widgets.map((d) => view.getUint32(d.offset + 12, true))).toEqual([0x600, 0x200, 0x200])
  })

  it('packs the system history slot and leaves it out of previews', async () => {
    const def: FaceDefinition = {
      name: 'System slot', id: '712345678', previewImg: 'preview',
      elementsNormal: [{ type: 'slot', x: 0, y: 309, band10History: true }],
      elementsAod: [],
    }
    const bin = await packFace(def, { normal: loader, aod: loader })
    const face = inspectFace(bin).faces[0]!
    const slot = face.definitions.find((d) => d.type === 8)!
    expect(slot.length).toBe(12)
    const view = new DataView(bin.buffer, bin.byteOffset + slot.offset, slot.length)
    expect(view.getUint16(0, true)).toBe(0)
    expect(view.getUint16(2, true)).toBe(3 << 4)
    expect(view.getUint16(4, true)).toBe(0x0c92)
    expect(view.getUint16(6, true)).toBe(0)
    expect(view.getUint32(8, true)).toBe(0)
    expect(face.elements[0]).toMatchObject({ kind: 'band10-history', x: 0, y: 309 })
    expect(decodeFaceFile(bin).warnings.join(' ')).toContain('history slot omitted')
    expect(isBand10History(bin.subarray(0, slot.offset + 11), slot)).toBe(false)
    for (const at of [0, 2, 4, 6, 8]) {
      const other = bin.slice()
      other[slot.offset + at] ^= 1
      expect(isBand10History(other, slot)).toBe(false)
    }
  })

  it('writes editable slots (type 8) with named options, picker icons and edit frames, and decodes them back', async () => {
    const digits = Array.from({ length: 10 }, (_, i) => `d${i}`)
    const def: FaceDefinition = {
      name: 'Slots', id: '712345678', previewImg: 'preview',
      elementsNormal: [
        { type: 'image', x: 0, y: 0, image: 'bg' },
        {
          type: 'slot', x: 30, y: 100, width: 150, height: 60,
          options: [
            { name: 'Steps', icon: 'icon-a', editFrame: 'frame', tapApp: 0x13, children: [{ type: 'number', x: 10, y: 20, dataSrc: '0821', imageList: digits, showCount: 5, align: 1, spacing: 0, showZero: false }] },
            { name: 'Battery', icon: 'icon-b', editFrame: 'frame', children: [{ type: 'image', x: 0, y: 0, image: 'mark' }] },
          ],
        },
      ],
      elementsAod: [{ type: 'image', x: 0, y: 0, image: 'bg' }],
    }
    const load = async (key: string): Promise<RgbaImage> => {
      if (key === 'icon-a') return solid(150, 60, [255, 0, 0, 255])
      if (key === 'icon-b') return solid(150, 60, [0, 255, 0, 255])
      if (key === 'frame') return solid(150, 60, [255, 255, 255, 128])
      if (key === 'mark') return solid(20, 20, [0, 0, 255, 255])
      if (key.startsWith('d')) return solid(12, 16, [255, 255, 255, 255])
      return loader(key)
    }
    const bin = await packFace(def, { normal: load, aod: load })
    // Main header flags: has an always-on record (0x04) and is editable (0x02).
    expect(bin[0x1e]).toBe(6)
    const defs = inspectFace(bin).faces[0]!.definitions
    const slot = defs.find((d) => d.type === 8)!
    expect(Array.from(bin.subarray(slot.offset, slot.offset + 12))).toEqual([2, 0, 0, 0, 0, 0, 0, 9, 1, 0, 0, 9])
    const [steps, battery] = defs.filter((d) => d.type === 9)
    const u16 = (at: number) => bin[at]! | (bin[at + 1]! << 8)
    expect(new TextDecoder().decode(bin.subarray(steps!.offset, steps!.offset + 5))).toBe('Steps')
    expect(bin[steps!.offset + 39]).toBe(2) // icon is an image
    expect(u16(steps!.offset + 42)).toBe(0x1137) // tap box, activities, editable option that opens an app
    expect(u16(battery!.offset + 42)).toBe(0x0004) // plain editable option
    expect(steps!.length).toBe(44 + 8 + 4 + 4) // one child, edit frame, h,w
    expect(battery!.length).toBe(44 + 8 + 4) // one child, edit frame
    expect([u16(steps!.offset + 56), u16(steps!.offset + 58)]).toEqual([60, 150])

    const face = decodeFaceFile(bin)
    const decoded = face.styles[0]!.normal[1]!
    expect(decoded).toMatchObject({ kind: 'slot', x: 30, y: 100, width: 150, height: 60 })
    if (decoded.kind !== 'slot') throw new Error('not a slot')
    expect(decoded.options.map((o) => [o.name, o.tapApp, o.icon.width, o.editFrame.height])).toEqual([['Steps', 0x13, 150, 60], ['Battery', undefined, 150, 60]])
    expect(decoded.options[0]!.children[0]).toMatchObject({ kind: 'number', x: 40, y: 120, source: 'steps' })
    expect(decoded.options[1]!.children[0]).toMatchObject({ kind: 'image', x: 30, y: 100 })
    // Previews draw the default option, or the one the simulation picks.
    const px = (img: RgbaImage, x: number, y: number) => Array.from(img.rgba.subarray((y * 212 + x) * 4, (y * 212 + x) * 4 + 3))
    expect(px(drawElements(face.styles[0]!.normal, DEFAULT_SIMULATION), 35, 105)).toEqual([0, 0, 0])
    expect(px(drawElements(face.styles[0]!.normal, { ...DEFAULT_SIMULATION, slotOption: 1 }), 35, 105)).toEqual([0, 0, 255])
  })

  it('packs Lua files (type 5), a Lua script in the face and a Lua app launcher', async () => {
    const script = new TextEncoder().encode('local lvgl = require("lvgl")\n')
    const def: FaceDefinition = {
      name: 'Lua', id: '712345679', previewImg: 'preview',
      elementsNormal: [
        { type: 'image', x: 0, y: 0, image: 'bg' },
        { type: 'lua', x: 0, y: 0, script: '_lua/main.lua' },
        { type: 'group', x: 40, y: 400, width: 132, height: 66, script: '_lua/main.lua', children: [{ type: 'image', x: 0, y: 0, image: 'mark' }] },
      ],
      elementsAod: [],
      files: [{ name: '_lua/main.lua', body: script }, { name: '_lua/best.txt', body: new Uint8Array() }],
    }
    const load = async (key: string): Promise<RgbaImage> => key === 'mark' ? solid(132, 66, [255, 0, 0, 255]) : loader(key)
    const bin = await packFace(def, { normal: load, aod: load })
    const defs = inspectFace(bin).faces[0]!.definitions
    const files = defs.filter((d) => d.type === 5)
    expect(files.map((d) => d.index)).toEqual([0, 1])
    // u24 body length, u8 name length, 16 zero bytes, the name, the body.
    const main = files[0]!
    expect(main.length).toBe(20 + 13 + script.length)
    expect(Array.from(bin.subarray(main.offset, main.offset + 4))).toEqual([script.length, 0, 0, 13])
    expect(Array.from(bin.subarray(main.offset + 4, main.offset + 20))).toEqual(Array(16).fill(0))
    expect(new TextDecoder().decode(bin.subarray(main.offset + 20, main.offset + main.length))).toBe('_lua/main.lua' + 'local lvgl = require("lvgl")\n')
    expect(files[1]!.length).toBe(20 + 13)
    // The script sits in the face as base element ref 5:0 at (0,0), after the background.
    const bases = defs.filter((d) => d.type === 0)
    expect(Array.from(bin.subarray(bases[1]!.offset, bases[1]!.offset + 8))).toEqual([0, 0, 0, 5, 0, 0, 0, 0])
    // The launcher: kind 0x3383 (layout 3, Lua app 0x38, opens an app), one child, then h, w and ref 5:0.
    const group = defs.find((d) => d.type === 9)!
    const u16 = (at: number) => bin[at]! | (bin[at + 1]! << 8)
    expect(group.length).toBe(60)
    expect(u16(group.offset + 42)).toBe(0x3383)
    expect([u16(group.offset + 52), u16(group.offset + 54)]).toEqual([66, 132])
    expect(Array.from(bin.subarray(group.offset + 56, group.offset + 60))).toEqual([0, 0, 0, 5])
    // Decoding gives the script's place, the launcher's script and the packed files back.
    const decoded = decodeFaceFile(bin)
    expect(decoded.styles[0]!.normal.map((e) => e.kind)).toEqual(['image', 'lua', 'group'])
    expect(decoded.styles[0]!.normal[2]).toMatchObject({ kind: 'group', script: '_lua/main.lua' })
    expect(decoded.files.map((f) => [f.name, f.body.length])).toEqual([['_lua/main.lua', script.length], ['_lua/best.txt', 0]])
  })

  it('rejects Lua elements that name a file the face does not pack', async () => {
    const def: FaceDefinition = { name: 'Lua', id: '712345679', previewImg: 'preview', elementsNormal: [{ type: 'lua', x: 0, y: 0, script: '_lua/nope.lua' }], elementsAod: [] }
    await expect(packFace(def, { normal: loader, aod: loader })).rejects.toThrow('No packed file is named "_lua/nope.lua"')
  })

  it('stores frame values as signed 32-bit numbers: below zero and past 65535', async () => {
    const values = [-40, -10, 0, 50000, 90000, 2147483647]
    const def: FaceDefinition = {
      ...definition('Thresholds'),
      elementsNormal: [{ type: 'list', x: 10, y: 20, dataSrc: '2031', imageList: values.map((_, i) => `t${i}`), imageIndexList: values }],
    }
    const face = decodeFaceFile(await packFace(def, { normal: loader, aod: loader }))
    const list = face.styles[0]!.normal[0]!
    expect(list.kind === 'list' && list.values).toEqual(values)
    // A small value keeps its old bytes: the upper half of each field stays zero.
    const plain = await packFace(definition('Plain'), { normal: loader, aod: loader })
    const decoded = decodeFaceFile(plain).styles[0]!.normal[2]!
    expect(decoded.kind === 'list' && decoded.values).toEqual([0, 50])
  })

  it('refuses frame values the format cannot hold instead of wrapping them', async () => {
    for (const bad of [2147483648, -2147483649, 1.5]) {
      const def: FaceDefinition = { ...definition('Too big'), elementsNormal: [{ type: 'list', x: 0, y: 0, dataSrc: '0821', imageList: ['a', 'b'], imageIndexList: [0, bad] }] }
      await expect(packFace(def, { normal: loader, aod: loader })).rejects.toThrow(`Frame value ${bad} doesn't fit the face format`)
    }
  })
})
