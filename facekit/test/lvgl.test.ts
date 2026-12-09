import { describe, expect, it } from 'vitest'
import { decodeLvglImage, encodeLvglImage } from '../src/format/lvgl.ts'
import type { RgbaImage } from '../src/format/image.ts'

function image(width: number, height: number, px: (x: number, y: number) => [number, number, number, number]): RgbaImage {
  const rgba = new Uint8Array(width * height * 4)
  for (let y = 0; y < height; y++) for (let x = 0; x < width; x++) rgba.set(px(x, y), (y * width + x) * 4)
  return { width, height, rgba }
}

const u16 = (b: Uint8Array, at: number) => b[at]! | (b[at + 1]! << 8)
const u32 = (b: Uint8Array, at: number) => (b[at]! | (b[at + 1]! << 8) | (b[at + 2]! << 16) | (b[at + 3]! << 24)) >>> 0

describe('LVGL v9 images', () => {
  it('picks the smallest indexed format that holds the colours', () => {
    const two = image(9, 3, (x) => x === 0 ? [255, 255, 255, 255] : [0, 0, 0, 0])
    const sixteen = image(16, 2, (x) => [x * 16, 0, 0, 255])
    const many = image(16, 16, (x, y) => [x * 16, y * 16, 0, 255])
    const lots = image(32, 16, (x, y) => [x * 8, y * 16, 7, 255])
    expect([two, sixteen, many, lots].map((i) => encodeLvglImage(i, { rle: false }).format)).toEqual(['I1', 'I4', 'I8', 'ARGB8888'])
  })

  it('writes the header, a BGRA palette and rows with the leftmost pixel in the high bits', () => {
    // 9 pixels wide in I1: two bytes per row; only the first pixel is white.
    const { bytes, format } = encodeLvglImage(image(9, 3, (x) => x === 0 ? [255, 128, 0, 255] : [0, 0, 0, 0]), { rle: false })
    expect(format).toBe('I1')
    expect(Array.from(bytes.subarray(0, 12))).toEqual([0x19, 0x07, 0, 0, 9, 0, 3, 0, 2, 0, 0, 0])
    // Palette: entry 0 is the first colour met (orange, BGRA), entry 1 transparent.
    expect(Array.from(bytes.subarray(12, 20))).toEqual([0, 128, 255, 255, 0, 0, 0, 0])
    expect(Array.from(bytes.subarray(20, 22))).toEqual([0b01111111, 0b10000000])
    expect(bytes.length).toBe(12 + 8 + 2 * 3)
  })

  it('compresses palette, rows and one padding byte with RLE', () => {
    const flat = image(100, 50, (x, y) => (y < 25 ? [0, 0, 255, 255] : [255, 0, 0, 255]))
    const { bytes, compressed, format } = encodeLvglImage({ ...flat, rgba: flat.rgba.map((v, i) => (i % 4 === 1 ? (i >> 9) % 32 : v)) })
    expect(format).toBe('I8')
    expect(compressed).toBe(true)
    expect(u16(bytes, 2)).toBe(0x08)
    expect(u32(bytes, 12)).toBe(1)
    expect(u32(bytes, 16)).toBe(bytes.length - 24)
    expect(u32(bytes, 20)).toBe(1024 + 100 * 50 + 1)
  })

  it.each([
    ['I1', image(13, 7, (x, y) => ((x + y) % 3 ? [255, 255, 255, 255] : [0, 0, 0, 0]))],
    ['I4', image(13, 7, (x) => [x * 19, 255 - x * 19, 80, 255])],
    ['I8', image(40, 9, (x, y) => [x * 6, (y % 4) * 60, 30, x % 5 ? 255 : 120])],
    ['ARGB8888', image(30, 20, (x, y) => [x * 8, y * 12, 99, 30 + x])],
  ] as const)('round-trips %s, raw and compressed', (format, img) => {
    for (const rle of [false, true]) {
      const encoded = encodeLvglImage(img, { format, rle })
      expect(encoded.format).toBe(format)
      expect(Array.from(decodeLvglImage(encoded.bytes).rgba)).toEqual(Array.from(img.rgba))
    }
  })
})
