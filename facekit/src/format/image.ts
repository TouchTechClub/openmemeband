// Image blocks inside a face file: see docs/protocol/face-previews.md §1.2–1.3.
import { assertRange, readU16LE, readU32LE, writeU16LE, writeU32LE } from './bytes.ts'
import { decodeRleV1, decodeRleV2, encodeRleV1, encodeRleV2 } from './rle.ts'

export const COMPRESSED_IMAGE_MAGIC = Uint8Array.of(0xe0, 0x21, 0xa5, 0x5a)
export const IMAGE_HEADER_SIZE = 12
export const PALETTE_BYTES = 256 * 4

export interface EncodedImage {
  block: Uint8Array
  width: number
  height: number
  sign: number
  compressed: boolean
  colors: number
}

export interface RgbaImage {
  rgba: Uint8Array
  width: number
  height: number
}

export interface EncodeImageOptions {
  /** Use optimal shortest-path RLE instead of the legacy greedy encoder (default: true). */
  optimalRle?: boolean
  /** Normalise fully transparent pixels (alpha === 0) to RGBA (0,0,0,0) so they share one palette index and form RLE runs (default: true). */
  normalizeTransparent?: boolean
  /** Order palette entries to maximise RLE runs in the 1024-byte palette header and across byte 1023→1024 (default: true). */
  optimizePaletteOrder?: boolean
  /** When compressing, pick the smallest lossless representation among palette/32-bit and compressed/uncompressed (default: true). */
  autoFormat?: boolean
  /**
   * Store every image as a 256-colour palette image (sign 0x10), never as 32-bit pixels, for devices whose own faces
   * only use palettes. An image with more colours is reduced to 256 (dithered) first.
   */
  paletteOnly?: boolean
}

export interface CroppedImage {
  image: RgbaImage
  offsetX: number
  offsetY: number
}

export interface CroppedImageList {
  images: RgbaImage[]
  offsetX: number
  offsetY: number
}

function colorKey(data: Uint8Array, offset: number, normalizeTransparent: boolean): number {
  const alpha = data[offset + 3] ?? 0
  if (normalizeTransparent && alpha === 0) return 0
  return (
    (alpha << 24)
    | ((data[offset] ?? 0) << 16)
    | ((data[offset + 1] ?? 0) << 8)
    | (data[offset + 2] ?? 0)
  ) >>> 0
}

function rgbaToBgra(rgba: Uint8Array, normalizeTransparent: boolean): Uint8Array {
  const output = new Uint8Array(rgba.length)
  for (let offset = 0; offset < rgba.length; offset += 4) {
    const alpha = rgba[offset + 3] ?? 0
    if (normalizeTransparent && alpha === 0) continue
    output[offset] = rgba[offset + 2] ?? 0
    output[offset + 1] = rgba[offset + 1] ?? 0
    output[offset + 2] = rgba[offset] ?? 0
    output[offset + 3] = alpha
  }
  return output
}

function bgraLeadRun(key: number): number {
  const b = key & 0xff
  if (((key >>> 8) & 0xff) !== b) return 1
  if (((key >>> 16) & 0xff) !== b) return 2
  if (((key >>> 24) & 0xff) !== b) return 3
  return 4
}

function bgraTrailRun(key: number): number {
  const a = (key >>> 24) & 0xff
  if (((key >>> 16) & 0xff) !== a) return 1
  if (((key >>> 8) & 0xff) !== a) return 2
  if ((key & 0xff) !== a) return 3
  return 4
}

/**
 * Reorders palette entries to maximise byte runs inside the 1024-byte BGRA palette header:
 * - Keeps keys[0] at index 0 so pixel[0] === 0 merges into the trailing zero bytes of unused palette slots.
 * - Places 0x00000000 (transparent) at the end of used slots (if not already index 0) to merge with trailing zeros.
 * - Greedily chains remaining entries so adjacent entries share boundary bytes (especially runs >= 3).
 */
function orderPaletteKeys(keys: number[]): number[] {
  if (keys.length <= 2) return keys
  const first = keys[0]!
  const hasZeroTail = keys.length < 256
  let hasZero = false
  const pool: number[] = []
  for (let i = 1; i < keys.length; i += 1) {
    const key = keys[i]!
    if (key === 0) hasZero = true
    else pool.push(key)
  }

  const ordered: number[] = [first]
  const used = new Uint8Array(pool.length)
  let current = first
  for (let step = 0; step < pool.length; step += 1) {
    const tailByte = (current >>> 24) & 0xff
    const tailRun = bgraTrailRun(current)
    let bestIndex = -1
    let bestScore = -Infinity
    for (let i = 0; i < pool.length; i += 1) {
      if (used[i]) continue
      const candidate = pool[i]!
      let score = 0
      if ((candidate & 0xff) === tailByte) {
        const merged = tailRun + bgraLeadRun(candidate)
        score = merged >= 3 ? 100 + merged : 10 + merged
      }
      if (hasZeroTail && ((candidate >>> 24) & 0xff) === 0) score -= 5
      if (score > bestScore) {
        bestScore = score
        bestIndex = i
      }
    }
    used[bestIndex] = 1
    current = pool[bestIndex]!
    ordered.push(current)
  }
  if (hasZero) ordered.push(0)
  return ordered
}

function writePaletteHeader(target: Uint8Array, keys: number[]): void {
  for (let index = 0; index < keys.length; index += 1) {
    const key = keys[index]!
    const offset = index * 4
    target[offset] = key & 0xff
    target[offset + 1] = (key >>> 8) & 0xff
    target[offset + 2] = (key >>> 16) & 0xff
    target[offset + 3] = (key >>> 24) & 0xff
  }
}

function indexedPixels(
  rgba: Uint8Array,
  normalizeTransparent: boolean,
  optimizePaletteOrder: boolean,
  optimalRle: boolean,
): { data: Uint8Array; colors: number } | undefined {
  const palette = new Map<number, number>()
  const keys: number[] = []
  const indices = new Uint8Array(rgba.length / 4)

  for (let offset = 0, pixel = 0; offset < rgba.length; offset += 4, pixel += 1) {
    const key = colorKey(rgba, offset, normalizeTransparent)
    let index = palette.get(key)
    if (index === undefined) {
      if (palette.size === 256) return undefined
      index = palette.size
      palette.set(key, index)
      keys.push(key)
    }
    indices[pixel] = index
  }

  let finalKeys = keys
  if (optimizePaletteOrder && keys.length > 2) {
    const candidateKeys = orderPaletteKeys(keys)
    // Compare RLE size of the 1024-byte palette header (plus leading pixel run, which stays index 0 in both)
    // so palette reordering never regresses output size.
    const origHeader = new Uint8Array(PALETTE_BYTES)
    const candHeader = new Uint8Array(PALETTE_BYTES)
    writePaletteHeader(origHeader, keys)
    writePaletteHeader(candHeader, candidateKeys)
    if (encodeRleV2(candHeader, optimalRle).length < encodeRleV2(origHeader, optimalRle).length) {
      finalKeys = candidateKeys
      const remap = new Uint8Array(keys.length)
      const newIndex = new Map<number, number>()
      for (let i = 0; i < candidateKeys.length; i += 1) newIndex.set(candidateKeys[i]!, i)
      for (let i = 0; i < keys.length; i += 1) remap[i] = newIndex.get(keys[i]!) ?? i
      for (let pixel = 0; pixel < indices.length; pixel += 1) indices[pixel] = remap[indices[pixel]!] ?? 0
    }
  }

  const output = new Uint8Array(PALETTE_BYTES + indices.length)
  writePaletteHeader(output, finalKeys)
  output.set(indices, PALETTE_BYTES)
  return { data: output, colors: palette.size }
}

function compressedPayload(raw: Uint8Array, bytesPerPixel: number, palette: boolean, optimalRle: boolean): Uint8Array {
  const encoded = palette ? encodeRleV2(raw, optimalRle) : encodeRleV1(raw, bytesPerPixel, optimalRle)
  const payload = new Uint8Array(8 + encoded.length)
  payload.set(COMPRESSED_IMAGE_MAGIC)
  writeU32LE(payload, 4, (raw.length << 4) | bytesPerPixel)
  payload.set(encoded, 8)
  return payload
}

function makeSingleBlock(width: number, height: number, sign: number, compressed: boolean, payload: Uint8Array): Uint8Array {
  const block = new Uint8Array(IMAGE_HEADER_SIZE + payload.length)
  block[0] = sign
  if (compressed) block[1] = 4
  writeU16LE(block, 4, width)
  writeU16LE(block, 6, height)
  writeU32LE(block, 8, payload.length)
  block.set(payload, IMAGE_HEADER_SIZE)
  return block
}

/** Encodes one image. Uses the 256-colour palette form when the image has at most 256 distinct RGBA values, unless trueColor. */
export function encodeRgbaBlock(
  image: RgbaImage,
  compress: boolean,
  trueColor = false,
  options: EncodeImageOptions = {},
): EncodedImage {
  const paletteOnly = options.paletteOnly ?? false
  if (paletteOnly) trueColor = false
  const optimalRle = options.optimalRle ?? true
  const normalizeTransparent = options.normalizeTransparent ?? true
  const optimizePaletteOrder = options.optimizePaletteOrder ?? true
  const autoFormat = options.autoFormat ?? true

  let indexed = trueColor ? undefined : indexedPixels(image.rgba, normalizeTransparent, optimizePaletteOrder, optimalRle)
  if (paletteOnly && !indexed) {
    image = quantizeRgba(image, 256, true)
    indexed = indexedPixels(image.rgba, normalizeTransparent, optimizePaletteOrder, optimalRle)
    if (!indexed) throw new Error('internal: an image reduced to 256 colours still has more')
  }
  const { rgba, width, height } = image
  if (!compress || !autoFormat) {
    const sign = indexed ? 0x10 : 0
    const bytesPerPixel = indexed ? 1 : 4
    const raw = indexed?.data ?? rgbaToBgra(rgba, normalizeTransparent)
    const payload = compress ? compressedPayload(raw, bytesPerPixel, Boolean(indexed), optimalRle) : raw
    return {
      block: makeSingleBlock(width, height, sign, compress, payload),
      width,
      height,
      sign,
      compressed: compress,
      colors: indexed?.colors ?? 257,
    }
  }

  const pixelCount = width * height
  let bestSign = 0
  let bestCompressed = true
  let bestPayload: Uint8Array | undefined
  let bestColors = indexed?.colors ?? 257

  const consider = (sign: number, isCompressed: boolean, payload: Uint8Array, colors: number): void => {
    if (!bestPayload || payload.length < bestPayload.length) {
      bestSign = sign
      bestCompressed = isCompressed
      bestPayload = payload
      bestColors = colors
    }
  }

  if (indexed) {
    consider(0x10, true, compressedPayload(indexed.data, 1, true, optimalRle), indexed.colors)
    // Palette-only devices' own faces store every palette image RLE-compressed, so they get RLE even when raw is smaller.
    if (!paletteOnly && indexed.data.length < bestPayload!.length) consider(0x10, false, indexed.data, indexed.colors)
  }

  // Exact lower bounds avoid allocating/encoding 32-bit BGRA when it cannot beat the best palette payload.
  const minBgraRleLength = 8 + Math.ceil(pixelCount / 127) * 5
  const bgraRawLength = pixelCount * 4
  if (!paletteOnly && (!bestPayload || minBgraRleLength < bestPayload.length || bgraRawLength < bestPayload.length)) {
    const bgra = rgbaToBgra(rgba, normalizeTransparent)
    if (!bestPayload || minBgraRleLength < bestPayload.length) {
      consider(0, true, compressedPayload(bgra, 4, false, optimalRle), 257)
    }
    if (bgra.length < bestPayload!.length) {
      consider(0, false, bgra, 257)
    }
  }

  return {
    block: makeSingleBlock(width, height, bestSign, bestCompressed, bestPayload!),
    width,
    height,
    sign: bestSign,
    compressed: bestCompressed,
    colors: bestColors,
  }
}

function makeListBlock(width: number, height: number, sign: number, compressed: boolean, payloads: Uint8Array[]): Uint8Array {
  const tableLength = compressed ? payloads.length * 4 : 0
  const payloadLength = payloads.reduce((total, payload) => total + payload.length, tableLength)
  const block = new Uint8Array(IMAGE_HEADER_SIZE + payloadLength)
  block[0] = sign
  block[1] = payloads.length
  if (compressed) block[2] = 4
  writeU16LE(block, 4, width)
  writeU16LE(block, 6, height)
  writeU32LE(block, 8, payloadLength)
  let offset = IMAGE_HEADER_SIZE + tableLength
  for (const [index, payload] of payloads.entries()) {
    if (compressed) writeU32LE(block, IMAGE_HEADER_SIZE + index * 4, payload.length)
    block.set(payload, offset)
    offset += payload.length
  }
  return block
}

export function encodeRgbaList(images: RgbaImage[], compress: boolean, options: EncodeImageOptions = {}): EncodedImage {
  const paletteOnly = options.paletteOnly ?? false
  if (images.length === 0 || images.length > 255) throw new Error('Image lists must contain 1–255 images')
  const first = images[0]
  if (!first) throw new Error('Image list is empty')
  for (const [index, image] of images.entries()) {
    if (image.width !== first.width || image.height !== first.height) {
      throw new Error(`Image list item ${index} is ${image.width}×${image.height}; expected ${first.width}×${first.height}`)
    }
  }

  const optimalRle = options.optimalRle ?? true
  const normalizeTransparent = options.normalizeTransparent ?? true
  const optimizePaletteOrder = options.optimizePaletteOrder ?? true
  const autoFormat = options.autoFormat ?? true

  if (paletteOnly) images = images.map((image) => indexedPixels(image.rgba, normalizeTransparent, optimizePaletteOrder, optimalRle) ? image : quantizeRgba(image, 256, true))
  const palettes = images.map((image) => indexedPixels(image.rgba, normalizeTransparent, optimizePaletteOrder, optimalRle))
  const indexed = palettes.every((palette) => palette !== undefined)
  const maxPaletteColors = indexed ? Math.max(...palettes.map((palette) => palette?.colors ?? 0)) : 257

  if (!compress || !autoFormat) {
    const sign = indexed ? 0x10 : 0
    const payloads = images.map((image, index) => {
      const raw = indexed ? palettes[index]!.data : rgbaToBgra(image.rgba, normalizeTransparent)
      return compress ? compressedPayload(raw, indexed ? 1 : 4, indexed, optimalRle) : raw
    })
    return {
      block: makeListBlock(first.width, first.height, sign, compress, payloads),
      width: first.width,
      height: first.height,
      sign,
      compressed: compress,
      colors: maxPaletteColors,
    }
  }

  const pixelCount = first.width * first.height
  const frameCount = images.length
  let bestSign = 0
  let bestCompressed = true
  let bestPayloads: Uint8Array[] | undefined
  let bestTotalLength = Infinity
  let bestColors = maxPaletteColors

  const considerList = (sign: number, isCompressed: boolean, payloads: Uint8Array[], colors: number): void => {
    const tableLength = isCompressed ? payloads.length * 4 : 0
    const totalLength = payloads.reduce((sum, p) => sum + p.length, tableLength)
    if (totalLength < bestTotalLength) {
      bestSign = sign
      bestCompressed = isCompressed
      bestPayloads = payloads
      bestTotalLength = totalLength
      bestColors = colors
    }
  }

  if (indexed) {
    const rawPayloads = palettes.map((palette) => palette!.data)
    const rlePayloads = rawPayloads.map((raw) => compressedPayload(raw, 1, true, optimalRle))
    considerList(0x10, true, rlePayloads, maxPaletteColors)
    const rawTotal = frameCount * (PALETTE_BYTES + pixelCount)
    if (!paletteOnly && rawTotal < bestTotalLength) considerList(0x10, false, rawPayloads, maxPaletteColors)
  }

  const minBgraRleTotal = frameCount * (4 + 8 + Math.ceil(pixelCount / 127) * 5)
  const bgraRawTotal = frameCount * pixelCount * 4
  if (!paletteOnly && (!bestPayloads || minBgraRleTotal < bestTotalLength || bgraRawTotal < bestTotalLength)) {
    const bgras = images.map((image) => rgbaToBgra(image.rgba, normalizeTransparent))
    if (!bestPayloads || minBgraRleTotal < bestTotalLength) {
      const rlePayloads = bgras.map((raw) => compressedPayload(raw, 4, false, optimalRle))
      considerList(0, true, rlePayloads, 257)
    }
    if (bgraRawTotal < bestTotalLength) {
      considerList(0, false, bgras, 257)
    }
  }

  return {
    block: makeListBlock(first.width, first.height, bestSign, bestCompressed, bestPayloads!),
    width: first.width,
    height: first.height,
    sign: bestSign,
    compressed: bestCompressed,
    colors: bestColors,
  }
}

function nonTransparentBounds(image: RgbaImage): { minX: number; minY: number; maxX: number; maxY: number } {
  const { rgba, width, height } = image
  let minX = width
  let minY = height
  let maxX = -1
  let maxY = -1
  for (let y = 0; y < height; y += 1) {
    const rowOffset = y * width * 4
    for (let x = 0; x < width; x += 1) {
      if ((rgba[rowOffset + x * 4 + 3] ?? 0) !== 0) {
        if (x < minX) minX = x
        if (x > maxX) maxX = x
        if (y < minY) minY = y
        if (y > maxY) maxY = y
      }
    }
  }
  return { minX, minY, maxX, maxY }
}

function sliceRgba(image: RgbaImage, x: number, y: number, width: number, height: number): RgbaImage {
  const output = new Uint8Array(width * height * 4)
  for (let row = 0; row < height; row += 1) {
    const srcStart = ((y + row) * image.width + x) * 4
    output.set(image.rgba.subarray(srcStart, srcStart + width * 4), row * width * 4)
  }
  return { rgba: output, width, height }
}

/** Crops fully transparent outer rows and columns from a single image, returning the cropped image and x/y offset delta. */
export function cropTransparentBorder(image: RgbaImage): CroppedImage {
  const { minX, minY, maxX, maxY } = nonTransparentBounds(image)
  if (maxX < minX) {
    if (image.width === 1 && image.height === 1) return { image, offsetX: 0, offsetY: 0 }
    return { image: { rgba: new Uint8Array(4), width: 1, height: 1 }, offsetX: 0, offsetY: 0 }
  }
  if (minX === 0 && minY === 0 && maxX === image.width - 1 && maxY === image.height - 1) {
    return { image, offsetX: 0, offsetY: 0 }
  }
  return {
    image: sliceRgba(image, minX, minY, maxX - minX + 1, maxY - minY + 1),
    offsetX: minX,
    offsetY: minY,
  }
}

/** Crops the shared transparent border across all frames of an image list (keeping uniform dimensions). */
export function cropTransparentBorderList(images: RgbaImage[]): CroppedImageList {
  const first = images[0]
  if (!first) return { images, offsetX: 0, offsetY: 0 }
  let minX = first.width
  let minY = first.height
  let maxX = -1
  let maxY = -1
  for (const image of images) {
    const bounds = nonTransparentBounds(image)
    if (bounds.maxX >= bounds.minX) {
      if (bounds.minX < minX) minX = bounds.minX
      if (bounds.minY < minY) minY = bounds.minY
      if (bounds.maxX > maxX) maxX = bounds.maxX
      if (bounds.maxY > maxY) maxY = bounds.maxY
    }
  }
  if (maxX < minX) {
    if (first.width === 1 && first.height === 1) return { images, offsetX: 0, offsetY: 0 }
    return { images: images.map(() => ({ rgba: new Uint8Array(4), width: 1, height: 1 })), offsetX: 0, offsetY: 0 }
  }
  if (minX === 0 && minY === 0 && maxX === first.width - 1 && maxY === first.height - 1) {
    return { images, offsetX: 0, offsetY: 0 }
  }
  const width = maxX - minX + 1
  const height = maxY - minY + 1
  return {
    images: images.map((image) => sliceRgba(image, minX, minY, width, height)),
    offsetX: minX,
    offsetY: minY,
  }
}

/** Alpha-aware area-averaging resizer (pure TypeScript, straight alpha). */
export function resizeRgba(image: RgbaImage, width: number, height: number): RgbaImage {
  if (!Number.isInteger(width) || !Number.isInteger(height) || width < 1 || height < 1) {
    throw new Error(`Invalid target dimensions ${width}×${height}`)
  }
  if (image.width === width && image.height === height) return image
  const output = new Uint8Array(width * height * 4)
  const scaleX = image.width / width
  const scaleY = image.height / height
  for (let dy = 0; dy < height; dy += 1) {
    const sy0 = dy * scaleY
    const sy1 = (dy + 1) * scaleY
    const iy0 = Math.floor(sy0)
    const iy1 = Math.min(image.height, Math.ceil(sy1))
    for (let dx = 0; dx < width; dx += 1) {
      const sx0 = dx * scaleX
      const sx1 = (dx + 1) * scaleX
      const ix0 = Math.floor(sx0)
      const ix1 = Math.min(image.width, Math.ceil(sx1))
      let r = 0
      let g = 0
      let b = 0
      let a = 0
      let weightSum = 0
      let alphaWeightSum = 0
      for (let sy = iy0; sy < iy1; sy += 1) {
        const wy = Math.min(sy + 1, sy1) - Math.max(sy, sy0)
        for (let sx = ix0; sx < ix1; sx += 1) {
          const wx = Math.min(sx + 1, sx1) - Math.max(sx, sx0)
          const weight = wx * wy
          const src = (sy * image.width + sx) * 4
          const alpha = image.rgba[src + 3] ?? 0
          const alphaWeight = weight * alpha
          r += (image.rgba[src] ?? 0) * alphaWeight
          g += (image.rgba[src + 1] ?? 0) * alphaWeight
          b += (image.rgba[src + 2] ?? 0) * alphaWeight
          a += alphaWeight
          alphaWeightSum += alphaWeight
          weightSum += weight
        }
      }
      const dst = (dy * width + dx) * 4
      const outAlpha = weightSum > 0 ? Math.round(a / weightSum) : 0
      if (outAlpha === 0 || alphaWeightSum === 0) {
        output[dst] = 0
        output[dst + 1] = 0
        output[dst + 2] = 0
        output[dst + 3] = 0
      } else {
        output[dst] = Math.round(r / alphaWeightSum)
        output[dst + 1] = Math.round(g / alphaWeightSum)
        output[dst + 2] = Math.round(b / alphaWeightSum)
        output[dst + 3] = outAlpha
      }
    }
  }
  return { rgba: output, width, height }
}

interface ColorEntry {
  r: number
  g: number
  b: number
  a: number
  count: number
}

interface ColorBox {
  entries: ColorEntry[]
  total: number
  rSpan: number
  gSpan: number
  bSpan: number
  aSpan: number
  score: number
}

function makeColorBox(entries: ColorEntry[]): ColorBox {
  let rMin = 255
  let rMax = 0
  let gMin = 255
  let gMax = 0
  let bMin = 255
  let bMax = 0
  let aMin = 255
  let aMax = 0
  let total = 0
  for (const entry of entries) {
    if (entry.r < rMin) rMin = entry.r
    if (entry.r > rMax) rMax = entry.r
    if (entry.g < gMin) gMin = entry.g
    if (entry.g > gMax) gMax = entry.g
    if (entry.b < bMin) bMin = entry.b
    if (entry.b > bMax) bMax = entry.b
    if (entry.a < aMin) aMin = entry.a
    if (entry.a > aMax) aMax = entry.a
    total += entry.count
  }
  const rSpan = rMax - rMin
  const gSpan = gMax - gMin
  const bSpan = bMax - bMin
  const aSpan = aMax - aMin
  const maxSpan = Math.max(rSpan, gSpan, bSpan, aSpan)
  return { entries, total, rSpan, gSpan, bSpan, aSpan, score: maxSpan * Math.sqrt(total) }
}

/** Deterministic median-cut colour quantiser (2–256 colours, preserving exact alpha=0 transparency). */
export function quantizeRgba(image: RgbaImage, maxColors: number, dither = false): RgbaImage {
  if (!Number.isInteger(maxColors) || maxColors < 2 || maxColors > 256) {
    throw new Error(`maxColors must be an integer between 2 and 256; got ${maxColors}`)
  }
  const { rgba, width, height } = image
  const counts = new Map<number, number>()
  let hasTransparent = false
  for (let offset = 0; offset < rgba.length; offset += 4) {
    const alpha = rgba[offset + 3] ?? 0
    if (alpha === 0) {
      hasTransparent = true
      continue
    }
    const key = ((alpha << 24) | ((rgba[offset] ?? 0) << 16) | ((rgba[offset + 1] ?? 0) << 8) | (rgba[offset + 2] ?? 0)) >>> 0
    counts.set(key, (counts.get(key) ?? 0) + 1)
  }

  const budget = Math.max(1, maxColors - (hasTransparent ? 1 : 0))
  if (counts.size <= budget) {
    const out = new Uint8Array(rgba)
    for (let offset = 0; offset < out.length; offset += 4) {
      if (out[offset + 3] === 0) {
        out[offset] = 0
        out[offset + 1] = 0
        out[offset + 2] = 0
      }
    }
    return { rgba: out, width, height }
  }

  const entries: ColorEntry[] = []
  for (const [key, count] of counts) {
    entries.push({
      r: (key >>> 16) & 0xff,
      g: (key >>> 8) & 0xff,
      b: key & 0xff,
      a: (key >>> 24) & 0xff,
      count,
    })
  }
  const boxes: ColorBox[] = [makeColorBox(entries)]
  while (boxes.length < budget) {
    let bestIndex = -1
    let bestScore = 0
    for (let i = 0; i < boxes.length; i += 1) {
      const box = boxes[i]!
      if (box.entries.length > 1 && box.score > bestScore) {
        bestScore = box.score
        bestIndex = i
      }
    }
    if (bestIndex === -1) break
    const box = boxes.splice(bestIndex, 1)[0]!
    const channel: 'r' | 'g' | 'b' | 'a' =
      box.rSpan >= box.gSpan && box.rSpan >= box.bSpan && box.rSpan >= box.aSpan ? 'r'
      : box.gSpan >= box.bSpan && box.gSpan >= box.aSpan ? 'g'
      : box.bSpan >= box.aSpan ? 'b' : 'a'
    box.entries.sort((left, right) => left[channel] - right[channel])
    let accumulated = 0
    let split = 1
    const half = box.total / 2
    for (let i = 0; i < box.entries.length - 1; i += 1) {
      accumulated += box.entries[i]!.count
      if (accumulated >= half) {
        split = i + 1
        break
      }
    }
    boxes.push(makeColorBox(box.entries.slice(0, split)), makeColorBox(box.entries.slice(split)))
  }

  const palette: [number, number, number, number][] = boxes.map((box) => {
    let r = 0
    let g = 0
    let b = 0
    let a = 0
    for (const entry of box.entries) {
      r += entry.r * entry.count
      g += entry.g * entry.count
      b += entry.b * entry.count
      a += entry.a * entry.count
    }
    return [Math.round(r / box.total), Math.round(g / box.total), Math.round(b / box.total), Math.round(a / box.total)]
  })

  const nearestCache = new Map<number, [number, number, number, number]>()
  const nearest = (r: number, g: number, b: number, a: number): [number, number, number, number] => {
    const key = ((a << 24) | (r << 16) | (g << 8) | b) >>> 0
    const cached = nearestCache.get(key)
    if (cached) return cached
    let best = palette[0]!
    let bestDistance = Infinity
    for (const color of palette) {
      const dr = r - color[0]
      const dg = g - color[1]
      const db = b - color[2]
      const da = a - color[3]
      const distance = dr * dr + dg * dg + db * db + da * da * 2
      if (distance < bestDistance) {
        bestDistance = distance
        best = color
      }
    }
    nearestCache.set(key, best)
    return best
  }

  const output = new Uint8Array(rgba.length)
  if (!dither) {
    for (let offset = 0; offset < rgba.length; offset += 4) {
      const alpha = rgba[offset + 3] ?? 0
      if (alpha === 0) continue
      const color = nearest(rgba[offset] ?? 0, rgba[offset + 1] ?? 0, rgba[offset + 2] ?? 0, alpha)
      output[offset] = color[0]
      output[offset + 1] = color[1]
      output[offset + 2] = color[2]
      output[offset + 3] = color[3]
    }
    return { rgba: output, width, height }
  }

  const errors = new Float32Array(width * height * 4)
  for (let y = 0; y < height; y += 1) {
    for (let x = 0; x < width; x += 1) {
      const offset = (y * width + x) * 4
      if ((rgba[offset + 3] ?? 0) === 0) continue
      const r = Math.max(0, Math.min(255, Math.round((rgba[offset] ?? 0) + errors[offset]!)))
      const g = Math.max(0, Math.min(255, Math.round((rgba[offset + 1] ?? 0) + errors[offset + 1]!)))
      const b = Math.max(0, Math.min(255, Math.round((rgba[offset + 2] ?? 0) + errors[offset + 2]!)))
      const a = Math.max(0, Math.min(255, Math.round((rgba[offset + 3] ?? 0) + errors[offset + 3]!)))
      const color = nearest(r, g, b, a)
      output[offset] = color[0]
      output[offset + 1] = color[1]
      output[offset + 2] = color[2]
      output[offset + 3] = color[3]
      const er = r - color[0]
      const eg = g - color[1]
      const eb = b - color[2]
      const ea = a - color[3]
      const diffuse = (dx: number, dy: number, factor: number): void => {
        const nx = x + dx
        const ny = y + dy
        if (nx < 0 || nx >= width || ny >= height) return
        const nextOffset = (ny * width + nx) * 4
        if ((rgba[nextOffset + 3] ?? 0) === 0) return
        errors[nextOffset]! += er * factor
        errors[nextOffset + 1]! += eg * factor
        errors[nextOffset + 2]! += eb * factor
        errors[nextOffset + 3]! += ea * factor
      }
      diffuse(1, 0, 7 / 16)
      diffuse(-1, 1, 3 / 16)
      diffuse(0, 1, 5 / 16)
      diffuse(1, 1, 1 / 16)
    }
  }
  return { rgba: output, width, height }
}

export interface DecodedImage {
  rgba: Uint8Array
  width: number
  height: number
  sign: number
  encodedLength: number
  compressed: boolean
}

function hasCompressedMagic(buffer: Uint8Array, offset: number): boolean {
  return COMPRESSED_IMAGE_MAGIC.every((value, index) => buffer[offset + index] === value)
}

function decodeRawPixels(raw: Uint8Array, sign: number, width: number, height: number, bytesPerPixel: number): Uint8Array {
  const pixelCount = width * height
  const rgba = new Uint8Array(pixelCount * 4)

  if (sign === 0x10 || bytesPerPixel === 1) {
    if (raw.length < PALETTE_BYTES + pixelCount) throw new Error('Indexed image payload is shorter than its palette and pixels')
    for (let pixel = 0; pixel < pixelCount; pixel += 1) {
      const paletteOffset = (raw[PALETTE_BYTES + pixel] ?? 0) * 4
      const output = pixel * 4
      rgba[output] = raw[paletteOffset + 2] ?? 0
      rgba[output + 1] = raw[paletteOffset + 1] ?? 0
      rgba[output + 2] = raw[paletteOffset] ?? 0
      rgba[output + 3] = raw[paletteOffset + 3] ?? 0
    }
    return rgba
  }

  if (bytesPerPixel === 4) {
    if (raw.length < pixelCount * 4) throw new Error('BGRA image payload is truncated')
    for (let pixel = 0; pixel < pixelCount; pixel += 1) {
      const input = pixel * 4
      rgba[input] = raw[input + 2] ?? 0
      rgba[input + 1] = raw[input + 1] ?? 0
      rgba[input + 2] = raw[input] ?? 0
      rgba[input + 3] = raw[input + 3] ?? 0
    }
    return rgba
  }

  if (bytesPerPixel === 3 || bytesPerPixel === 2) {
    for (let pixel = 0; pixel < pixelCount; pixel += 1) {
      const input = pixel * bytesPerPixel
      const low = raw[input] ?? 0
      const high = raw[input + 1] ?? 0
      const output = pixel * 4
      rgba[output] = high & 0xf8
      rgba[output + 1] = (((high & 0x07) << 5) | ((low & 0xe0) >>> 3)) & 0xfc
      rgba[output + 2] = (low & 0x1f) << 3
      rgba[output + 3] = bytesPerPixel === 3 ? (raw[input + 2] ?? 255) : 255
    }
    return rgba
  }

  throw new Error(`Unsupported image bytes-per-pixel value ${bytesPerPixel}`)
}

function decodePayload(buffer: Uint8Array, offset: number, length: number, sign: number, width: number, height: number): { rgba: Uint8Array; compressed: boolean } {
  assertRange(buffer, offset, length, 'image payload')
  let raw: Uint8Array
  let bytesPerPixel: number
  let compressed = false

  if (length >= 8 && hasCompressedMagic(buffer, offset)) {
    const info = readU32LE(buffer, offset + 4)
    bytesPerPixel = info & 0x0f
    const expectedLength = info >>> 4
    const encoded = buffer.subarray(offset + 8, offset + length)
    raw = sign === 0x10 || bytesPerPixel === 1
      ? decodeRleV2(encoded, expectedLength)
      : decodeRleV1(encoded, expectedLength, bytesPerPixel)
    compressed = true
  } else {
    raw = buffer.subarray(offset, offset + length)
    bytesPerPixel = sign === 6 ? 3 : sign === 3 ? 2 : sign === 0x10 ? 1 : 4
  }

  return { rgba: decodeRawPixels(raw, sign, width, height, bytesPerPixel), compressed }
}

export function decodeImageBlock(buffer: Uint8Array, offset: number): DecodedImage {
  assertRange(buffer, offset, IMAGE_HEADER_SIZE, 'image header')
  const sign = buffer[offset] ?? 0
  const width = readU16LE(buffer, offset + 4)
  const height = readU16LE(buffer, offset + 6)
  const encodedLength = readU32LE(buffer, offset + 8)
  if (width === 0 || height === 0) throw new Error(`Invalid image dimensions ${width}×${height} at offset ${offset}`)
  const decoded = decodePayload(buffer, offset + IMAGE_HEADER_SIZE, encodedLength, sign, width, height)
  return { ...decoded, width, height, sign, encodedLength: IMAGE_HEADER_SIZE + encodedLength }
}

export function decodeImageListBlock(buffer: Uint8Array, offset: number): DecodedImage[] {
  assertRange(buffer, offset, IMAGE_HEADER_SIZE, 'image-list header')
  const sign = buffer[offset] ?? 0
  const count = buffer[offset + 1] ?? 0
  const compressed = buffer[offset + 2] === 4 || buffer[offset + 2] === 8
  const width = readU16LE(buffer, offset + 4)
  const height = readU16LE(buffer, offset + 6)
  const totalLength = readU32LE(buffer, offset + 8)
  if (count === 0 || width === 0 || height === 0) throw new Error(`Invalid image list at offset ${offset}`)
  assertRange(buffer, offset + IMAGE_HEADER_SIZE, totalLength, 'image-list payload')

  const lengths = compressed
    ? Array.from({ length: count }, (_, index) => readU32LE(buffer, offset + IMAGE_HEADER_SIZE + index * 4))
    : Array.from({ length: count }, () => Math.floor(totalLength / count))
  let payloadOffset = offset + IMAGE_HEADER_SIZE + (compressed ? count * 4 : 0)
  return lengths.map((length) => {
    const decoded = decodePayload(buffer, payloadOffset, length, sign, width, height)
    payloadOffset += length
    return { ...decoded, width, height, sign, encodedLength: length }
  })
}
