// Colour handling tuned on a real Band 10 (docs/protocol/spec-face-rpk-formats.md §1.5):
// - the display is a 212×520 pill (radius 106): full-screen layers and previews are masked to it, or the band's face
//   carousel shows them as a square box;
// - the display draws in 16-bit colour, so smooth gradients show steps unless they are dithered to RGB565 first;
// - images with at most 256 colours are stored as palette images, which are far smaller.
// Other targets (src/targets.ts) have their own screen size and shape; every helper takes the screen, defaulting to
// the Band 10's.
import sharp from 'sharp'
import type { RgbaImage } from '../format/image.ts'
import { cornerRadius, DESIGN_SCREEN, type ScreenGeometry } from '../targets.ts'

export const WIDTH = DESIGN_SCREEN.width
export const HEIGHT = DESIGN_SCREEN.height
export const PILL_RADIUS = DESIGN_SCREEN.radius

const maskCache = new Map<string, Uint8Array>()
/** Alpha of the display shape, 0–255 per pixel. */
export async function displayMask(screen: ScreenGeometry = DESIGN_SCREEN): Promise<Uint8Array> {
  const { width, height } = screen
  const r = cornerRadius(screen)
  const key = `${width}x${height}r${r}`
  const cached = maskCache.get(key)
  if (cached) return cached
  const svg = `<svg xmlns="http://www.w3.org/2000/svg" width="${width}" height="${height}"><rect width="${width}" height="${height}" rx="${r}" ry="${r}" fill="#fff"/></svg>`
  const { data } = await sharp(Buffer.from(svg)).ensureAlpha().raw().toBuffer({ resolveWithObject: true })
  const mask = Uint8Array.from({ length: width * height }, (_, i) => data[i * 4 + 3]!)
  maskCache.set(key, mask)
  return mask
}

export const isFullScreen = (img: { width: number; height: number }, screen: ScreenGeometry = DESIGN_SCREEN): boolean =>
  img.width === screen.width && img.height === screen.height

export async function maskToDisplay(img: RgbaImage, screen: ScreenGeometry = DESIGN_SCREEN): Promise<RgbaImage> {
  if (!isFullScreen(img, screen)) return img
  const mask = await displayMask(screen)
  const rgba = new Uint8Array(img.rgba)
  for (let i = 0; i < mask.length; i++) rgba[i * 4 + 3] = Math.round((rgba[i * 4 + 3]! * mask[i]!) / 255)
  return { rgba, width: img.width, height: img.height }
}

/** Floyd–Steinberg dither to RGB565 levels; alpha is kept. */
export function dither565(rgba: Uint8Array, w: number, h: number): Uint8Array {
  const out = new Uint8Array(rgba)
  const err = new Float32Array(w * h * 3)
  const levels = [31, 63, 31]
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      const i = y * w + x
      if (out[i * 4 + 3] === 0) continue
      for (let k = 0; k < 3; k++) {
        const v = Math.max(0, Math.min(255, rgba[i * 4 + k]! + err[i * 3 + k]!))
        const lv = levels[k]!
        const q = Math.round((Math.round((v / 255) * lv) * 255) / lv)
        out[i * 4 + k] = q
        const e = v - q
        const add = (dx: number, dy: number, f: number) => {
          const xx = x + dx
          const yy = y + dy
          if (xx >= 0 && xx < w && yy < h) err[(yy * w + xx) * 3 + k]! += e * f
        }
        add(1, 0, 7 / 16)
        add(-1, 1, 3 / 16)
        add(0, 1, 5 / 16)
        add(1, 1, 1 / 16)
      }
    }
  }
  return out
}

async function raw(img: RgbaImage): Promise<sharp.Sharp> {
  return sharp(Buffer.from(img.rgba.buffer, img.rgba.byteOffset, img.rgba.byteLength), { raw: { width: img.width, height: img.height, channels: 4 } })
}

async function fromPng(png: Buffer): Promise<RgbaImage> {
  const { data, info } = await sharp(png).ensureAlpha().raw().toBuffer({ resolveWithObject: true })
  return { rgba: new Uint8Array(data), width: info.width, height: info.height }
}

/** Reduces an image to at most `colours` colours (so it is stored as a palette image). */
export async function quantize(img: RgbaImage, colours: number, dither: boolean): Promise<RgbaImage> {
  // Palettes under 17 colours are packed several pixels per byte, and the encoder copies the last pixel of a row
  // into the padding of a width that doesn't fill whole bytes: an odd-width digit came back with its last column
  // doubled, which the band drew as a thin vertical line after the number. Quantise a copy padded with transparent
  // columns to a multiple of 8 pixels, then cut the padding off again.
  const w = Math.ceil(img.width / 8) * 8
  const padded = w === img.width ? img : padRight(img, w)
  const png = await (await raw(padded)).png({ palette: true, colours, dither: dither ? 1 : 0 }).toBuffer()
  const out = await fromPng(png)
  return w === img.width ? out : cropWidth(out, img.width)
}

function padRight(img: RgbaImage, width: number): RgbaImage {
  const rgba = new Uint8Array(width * img.height * 4)
  for (let y = 0; y < img.height; y++) rgba.set(img.rgba.subarray(y * img.width * 4, (y + 1) * img.width * 4), y * width * 4)
  return { rgba, width, height: img.height }
}

function cropWidth(img: RgbaImage, width: number): RgbaImage {
  const rgba = new Uint8Array(width * img.height * 4)
  for (let y = 0; y < img.height; y++) rgba.set(img.rgba.subarray(y * img.width * 4, y * img.width * 4 + width * 4), y * width * 4)
  return { rgba, width, height: img.height }
}

/** 16-bit dither, then 256 dithered colours: for smooth gradients. */
export async function smooth256(img: RgbaImage): Promise<RgbaImage> {
  return quantize({ rgba: dither565(img.rgba, img.width, img.height), width: img.width, height: img.height }, 256, true)
}

/**
 * How much of an image is smooth gradient: the share of neighbouring opaque pixel pairs whose colours differ only
 * slightly. Flat art and antialiased text score low; gradients score high.
 */
export function gradientScore(img: RgbaImage): number {
  const { rgba, width, height } = img
  let pairs = 0
  let smooth = 0
  const step = Math.max(1, Math.floor((width * height) / 60000))
  for (let p = 0; p < width * height; p += step) {
    const x = p % width
    if (x + 1 >= width) continue
    const a = p * 4
    const b = a + 4
    if (rgba[a + 3]! < 250 || rgba[b + 3]! < 250) continue
    const d = Math.max(Math.abs(rgba[a]! - rgba[b]!), Math.abs(rgba[a + 1]! - rgba[b + 1]!), Math.abs(rgba[a + 2]! - rgba[b + 2]!))
    pairs++
    if (d > 0 && d <= 6) smooth++
  }
  return pairs < 50 ? 0 : smooth / pairs
}

export const SMOOTH_THRESHOLD = 0.08

export type ImageRole = 'preview' | 'full' | 'part'

export interface ReduceOptions {
  /** true/false forces 16-bit dithering; undefined decides from gradientScore. */
  smooth?: boolean
  /** Colours for parts (default 64). */
  partColours?: number
  /** The screen full-screen layers and previews are masked to (default: the Band 10's). */
  screen?: ScreenGeometry
}

/** Prepares an image for packing: masks full-screen layers and reduces colours the way that looked right on a band. */
export async function reduceForBand(img: RgbaImage, role: ImageRole, options: ReduceOptions = {}): Promise<{ image: RgbaImage; smooth: boolean }> {
  if (role === 'preview') return { image: await quantize(await maskToDisplay(img, options.screen), 256, true), smooth: false }
  const masked = role === 'full' ? await maskToDisplay(img, options.screen) : img
  const smooth = options.smooth ?? gradientScore(masked) >= SMOOTH_THRESHOLD
  if (smooth) return { image: await smooth256(masked), smooth }
  if (role === 'full') return { image: await quantize(masked, 256, true), smooth }
  return { image: await quantize(masked, options.partColours ?? 64, false), smooth }
}

export async function readPng(file: string | Buffer): Promise<RgbaImage> {
  const { data, info } = await sharp(file).ensureAlpha().raw().toBuffer({ resolveWithObject: true })
  return { rgba: new Uint8Array(data), width: info.width, height: info.height }
}

/** High-quality resize (alpha-aware), for scaling a 212×520 layout's pictures to another screen. */
export async function resizeImage(img: RgbaImage, width: number, height: number): Promise<RgbaImage> {
  if (img.width === width && img.height === height) return img
  const { data } = await (await raw(img)).resize({ width, height, fit: 'fill', kernel: 'lanczos3' }).raw().toBuffer({ resolveWithObject: true })
  return { rgba: new Uint8Array(data), width, height }
}

export async function toPng(img: RgbaImage): Promise<Buffer> {
  return (await raw(img)).png({ compressionLevel: 9 }).toBuffer()
}
