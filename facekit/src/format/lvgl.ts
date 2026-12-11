// LVGL v9 binary images (.bin), the image format Lua scripts on the band load with lvgl.Image { src = path }.
// Header (12 bytes, little-endian): u8 magic 0x19, u8 colour format, u16 flags, u16 width, u16 height, u16 stride,
// u16 reserved. Indexed formats are followed by a palette of 2^bpp BGRA entries (straight alpha) and then the rows,
// stride bytes each, leftmost pixel in the high bits. ARGB8888 rows are B, G, R, A per pixel.
// Compressed images (flags 0x08) put u32 method (1 = RLE), u32 compressed size and u32 decompressed size after the
// header, then the RLE stream over palette + rows + one zero byte.
import { readU16LE, readU32LE, writeU16LE, writeU32LE } from './bytes.ts'
import type { RgbaImage } from './image.ts'
import { decodeRleV1, encodeRleV1 } from './rle.ts'

export type LvglFormat = 'I1' | 'I4' | 'I8' | 'ARGB8888'

const FORMAT_CODE: Record<LvglFormat, number> = { I1: 0x07, I4: 0x09, I8: 0x0a, ARGB8888: 0x10 }
const FORMAT_BPP: Record<LvglFormat, number> = { I1: 1, I4: 4, I8: 8, ARGB8888: 32 }
const HEADER_SIZE = 12
const RLE_HEADER_SIZE = 12
const MAGIC = 0x19
const FLAG_COMPRESSED = 0x08

export interface LvglEncodeOptions {
  /** Pick a format instead of the smallest that holds every colour. */
  format?: LvglFormat
  /** RLE-compress: true, false, or 'auto' (default) to compress when it saves at least a quarter. */
  rle?: boolean | 'auto'
}

export interface LvglImage {
  bytes: Uint8Array
  format: LvglFormat
  compressed: boolean
  width: number
  height: number
}

/** Fully transparent pixels all become 0,0,0,0 so they share one palette entry. */
function colourKey(rgba: Uint8Array, i: number): number {
  const a = rgba[i + 3]!
  if (a === 0) return 0
  return ((rgba[i]! << 24) | (rgba[i + 1]! << 16) | (rgba[i + 2]! << 8) | a) >>> 0
}

/** Encodes RGBA pixels as an LVGL v9 image. Images with more than 256 colours use ARGB8888 unless a format is given
 * (quantize first to get an indexed image). */
export function encodeLvglImage(image: RgbaImage, options: LvglEncodeOptions = {}): LvglImage {
  const { width, height, rgba } = image
  if (width < 1 || height < 1 || width > 0xffff || height > 0xffff) throw new Error(`Invalid LVGL image size ${width}×${height}`)
  const colours = new Map<number, number>()
  for (let i = 0; i < rgba.length && colours.size <= 256; i += 4) {
    const key = colourKey(rgba, i)
    if (!colours.has(key)) colours.set(key, colours.size)
  }
  const format = options.format ?? (colours.size <= 2 ? 'I1' : colours.size <= 16 ? 'I4' : colours.size <= 256 ? 'I8' : 'ARGB8888')
  const bpp = FORMAT_BPP[format]
  const stride = Math.ceil((width * bpp) / 8)
  let data: Uint8Array
  if (format === 'ARGB8888') {
    data = new Uint8Array(stride * height)
    for (let p = 0; p < width * height; p++) {
      const a = rgba[p * 4 + 3]!
      if (a === 0) continue
      data[p * 4] = rgba[p * 4 + 2]!
      data[p * 4 + 1] = rgba[p * 4 + 1]!
      data[p * 4 + 2] = rgba[p * 4]!
      data[p * 4 + 3] = a
    }
  } else {
    const entries = 1 << bpp
    if (colours.size > entries) throw new Error(`The image has ${colours.size > 256 ? 'more than 256' : colours.size} colours; ${format} holds ${entries}`)
    const palette = new Uint8Array(entries * 4)
    for (const [key, index] of colours) {
      palette[index * 4] = (key >>> 8) & 0xff
      palette[index * 4 + 1] = (key >>> 16) & 0xff
      palette[index * 4 + 2] = (key >>> 24) & 0xff
      palette[index * 4 + 3] = key & 0xff
    }
    const pixels = new Uint8Array(stride * height)
    const perByte = 8 / bpp
    for (let y = 0; y < height; y++) {
      for (let x = 0; x < width; x++) {
        const index = colours.get(colourKey(rgba, (y * width + x) * 4))!
        const at = y * stride + Math.floor(x / perByte)
        const shift = 8 - bpp * ((x % perByte) + 1)
        pixels[at]! |= index << shift
      }
    }
    data = new Uint8Array(palette.length + pixels.length)
    data.set(palette)
    data.set(pixels, palette.length)
  }

  const header = new Uint8Array(HEADER_SIZE)
  header[0] = MAGIC
  header[1] = FORMAT_CODE[format]
  writeU16LE(header, 4, width)
  writeU16LE(header, 6, height)
  writeU16LE(header, 8, stride)

  const block = format === 'ARGB8888' ? 4 : 1
  let compressed: Uint8Array | undefined
  if (options.rle !== false) {
    // The band's own images compress palette + rows + a trailing zero byte.
    const padded = new Uint8Array(data.length + block)
    padded.set(data)
    const stream = encodeRleV1(padded, block)
    if (options.rle === true || stream.length + RLE_HEADER_SIZE <= data.length * 0.75) {
      compressed = new Uint8Array(HEADER_SIZE + RLE_HEADER_SIZE + stream.length)
      compressed.set(header)
      writeU16LE(compressed, 2, FLAG_COMPRESSED)
      writeU32LE(compressed, 12, 1)
      writeU32LE(compressed, 16, stream.length)
      writeU32LE(compressed, 20, padded.length)
      compressed.set(stream, HEADER_SIZE + RLE_HEADER_SIZE)
    }
  }
  if (compressed) return { bytes: compressed, format, compressed: true, width, height }
  const bytes = new Uint8Array(HEADER_SIZE + data.length)
  bytes.set(header)
  bytes.set(data, HEADER_SIZE)
  return { bytes, format, compressed: false, width, height }
}

/** Decodes an LVGL v9 image written by encodeLvglImage (I1, I4, I8, ARGB8888; raw or RLE). */
export function decodeLvglImage(bytes: Uint8Array): RgbaImage {
  if (bytes[0] !== MAGIC) throw new Error('Not an LVGL v9 image')
  const format = (Object.keys(FORMAT_CODE) as LvglFormat[]).find((f) => FORMAT_CODE[f] === bytes[1])
  if (!format) throw new Error(`Unsupported LVGL colour format 0x${bytes[1]!.toString(16)}`)
  const flags = readU16LE(bytes, 2)
  const width = readU16LE(bytes, 4)
  const height = readU16LE(bytes, 6)
  const stride = readU16LE(bytes, 8)
  const bpp = FORMAT_BPP[format]
  let data: Uint8Array
  if (flags & FLAG_COMPRESSED) {
    if (readU32LE(bytes, 12) !== 1) throw new Error('Only RLE-compressed LVGL images are supported')
    const size = readU32LE(bytes, 16)
    data = decodeRleV1(bytes.subarray(24, 24 + size), readU32LE(bytes, 20), format === 'ARGB8888' ? 4 : 1)
  } else {
    data = bytes.subarray(HEADER_SIZE)
  }
  const rgba = new Uint8Array(width * height * 4)
  if (format === 'ARGB8888') {
    for (let y = 0; y < height; y++) {
      for (let x = 0; x < width; x++) {
        const s = y * stride + x * 4
        const d = (y * width + x) * 4
        rgba.set([data[s + 2]!, data[s + 1]!, data[s]!, data[s + 3]!], d)
      }
    }
    return { width, height, rgba }
  }
  const paletteSize = (1 << bpp) * 4
  const perByte = 8 / bpp
  const mask = (1 << bpp) - 1
  for (let y = 0; y < height; y++) {
    for (let x = 0; x < width; x++) {
      const byte = data[paletteSize + y * stride + Math.floor(x / perByte)]!
      const index = (byte >> (8 - bpp * ((x % perByte) + 1))) & mask
      const d = (y * width + x) * 4
      rgba.set([data[index * 4 + 2]!, data[index * 4 + 1]!, data[index * 4]!, data[index * 4 + 3]!], d)
    }
  }
  return { width, height, rgba }
}
