// Fitting a 212×520 layout to another target, and checking layers against a target's screen shape.
import type { RgbaImage } from '../format/image.ts'
import { boxOnScreen, fitTransform, onScreen, type ScreenGeometry } from '../targets.ts'
import { maskToDisplay, resizeImage } from './colours.ts'
import type { Layer, SlotOptionLayer } from './html.ts'

/**
 * Scales layers rendered for `from` (a face's 212×520 layout) to fit `to`, centred: every picture is resampled and
 * every position, pivot, radius and gap scaled, so the face looks the same, only smaller. The background becomes a
 * full screen of `to`, black around the scaled layout.
 */
export async function fitLayers(layers: Layer[], from: ScreenGeometry, to: ScreenGeometry): Promise<Layer[]> {
  const { scale: s, dx, dy } = fitTransform(from, to)
  const X = (x: number) => Math.round(x * s + dx)
  const Y = (y: number) => Math.round(y * s + dy)
  const len = (v: number) => Math.max(1, Math.round(v * s))
  const size = (img: RgbaImage) => ({ width: len(img.width), height: len(img.height) })
  const resize = (img: RgbaImage, w = len(img.width), h = len(img.height)) => resizeImage(img, w, h)
  /** A picture placed at (x, y): its scaled edges are rounded, so neighbours keep meeting. */
  const place = async (img: RgbaImage, x: number, y: number) => {
    const l = X(x)
    const t = Y(y)
    const image = await resize(img, Math.max(1, X(x + img.width) - l), Math.max(1, Y(y + img.height) - t))
    return { x: l, y: t, image }
  }
  /** A point inside a picture placed at (x, y) whose screen position must stay put (a pivot). */
  const inner = (x: number, px: number, at: (v: number) => number, placed: number) => Math.round((x + px) * s + (at === X ? dx : dy)) - placed

  const one = async (layer: Layer): Promise<Layer> => {
    switch (layer.kind) {
      case 'image': {
        if (layer.x === 0 && layer.y === 0 && layer.image.width === from.width && layer.image.height === from.height) {
          // The background: the layout cut to its own screen shape, scaled, on a black screen.
          const placed = await place(await maskToDisplay(layer.image, from), 0, 0)
          return { ...layer, x: 0, y: 0, image: pasteOnBlack(placed.image, placed.x, placed.y, to.width, to.height) }
        }
        return { ...layer, ...(await place(layer.image, layer.x, layer.y)) }
      }
      case 'number': {
        const cw = layer.glyphs[0]!.width
        const ch = layer.glyphs[0]!.height
        const w = len(cw)
        const h = len(ch)
        const glyphs = await Promise.all(layer.glyphs.map((g) => resize(g, w, h)))
        // The unit keeps its own height: it can reach below the digits (the tail of "g").
        const unit = layer.unit ? await resize(layer.unit) : undefined
        // Keep the digit pitch (width + spacing) as close as rounding allows.
        const spacing = Math.max(-128, Math.min(127, Math.round((cw + layer.spacing) * s) - w))
        return { ...layer, x: X(layer.x), y: Y(layer.y), glyphs, spacing, ...(unit ? { unit } : {}) }
      }
      case 'list': {
        const { width, height } = size(layer.frames[0]!)
        return { ...layer, x: X(layer.x), y: Y(layer.y), frames: await Promise.all(layer.frames.map((f) => resize(f, width, height))) }
      }
      case 'animation': {
        const { width, height } = size(layer.frames[0]!)
        return { ...layer, x: X(layer.x), y: Y(layer.y), frames: await Promise.all(layer.frames.map((f) => resize(f, width, height))) }
      }
      case 'hand': {
        const x = X(layer.x)
        const y = Y(layer.y)
        return { ...layer, x, y, image: await resize(layer.image), pivotX: inner(layer.x, layer.pivotX, X, x), pivotY: inner(layer.y, layer.pivotY, Y, y) }
      }
      case 'arc': {
        const x = X(layer.x)
        const y = Y(layer.y)
        const { width, height } = size(layer.image)
        return {
          ...layer, x, y, image: await resize(layer.image, width, height), background: await resize(layer.background, width, height),
          pivotX: inner(layer.x, layer.pivotX, X, x), pivotY: inner(layer.y, layer.pivotY, Y, y), radius: len(layer.radius), width: len(layer.width),
        }
      }
      case 'bar': {
        const { width, height } = size(layer.image)
        const r = (v: number) => Math.round(v * s)
        return {
          ...layer, x: X(layer.x), y: Y(layer.y), image: await resize(layer.image, width, height), background: await resize(layer.background, width, height),
          startX: r(layer.startX), startY: r(layer.startY), endX: r(layer.endX), endY: r(layer.endY), width: len(layer.width),
        }
      }
      case 'tap':
      case 'row':
      case 'slot': {
        const x = X(layer.x)
        const y = Y(layer.y)
        const box = { x, y, width: Math.max(1, X(layer.x + layer.width) - x), height: Math.max(1, Y(layer.y + layer.height) - y) }
        if (layer.kind === 'tap') return { ...layer, ...box }
        if (layer.kind === 'row') return { ...layer, ...box, gap: Math.round(layer.gap * s), items: await Promise.all(layer.items.map(one)) }
        const options: SlotOptionLayer[] = await Promise.all(layer.options.map(async (o) => ({
          ...o, icon: await resize(o.icon), editFrame: await resize(o.editFrame), layers: await Promise.all(o.layers.map(one)),
        })))
        return { ...layer, ...box, options }
      }
    }
  }
  return Promise.all(layers.map(one))
}

function pasteOnBlack(img: RgbaImage, x: number, y: number, width: number, height: number): RgbaImage {
  const rgba = new Uint8Array(width * height * 4)
  for (let i = 3; i < rgba.length; i += 4) rgba[i] = 255
  for (let row = 0; row < img.height; row++) {
    const ty = y + row
    if (ty < 0 || ty >= height) continue
    for (let col = 0; col < img.width; col++) {
      const tx = x + col
      if (tx < 0 || tx >= width) continue
      const s = (row * img.width + col) * 4
      const d = (ty * width + tx) * 4
      const a = img.rgba[s + 3]! / 255
      for (let k = 0; k < 3; k++) rgba[d + k] = Math.round(img.rgba[s + k]! * a)
    }
  }
  return { rgba, width, height }
}

/** Opaque pixels of a picture placed at (x, y) that fall off the screen. */
function pixelsOff(screen: ScreenGeometry, img: RgbaImage, x: number, y: number): number {
  let off = 0
  for (let row = 0; row < img.height; row++) {
    for (let col = 0; col < img.width; col++) {
      if (img.rgba[(row * img.width + col) * 4 + 3]! >= 128 && !onScreen(screen, x + col, y + row)) off++
    }
  }
  return off
}

/**
 * Names of live parts that draw outside the screen or into its rounded corners, where the device cuts them off.
 * The background isn't checked: a full-screen background is meant to be cut to the screen's shape.
 */
export function partsOffScreen(layers: Layer[], screen: ScreenGeometry): string[] {
  const out: string[] = []
  const MIN = 4
  const check = (layer: Layer) => {
    let off = false
    switch (layer.kind) {
      case 'image':
        if (layer.name === 'background') return
        off = pixelsOff(screen, layer.image, layer.x, layer.y) >= MIN
        break
      case 'list':
      case 'animation':
        off = layer.frames.some((f) => pixelsOff(screen, f, layer.x, layer.y) >= MIN)
        break
      case 'arc':
      case 'bar':
        off = pixelsOff(screen, layer.image, layer.x, layer.y) >= MIN || pixelsOff(screen, layer.background, layer.x, layer.y) >= MIN
        break
      case 'number': {
        // The widest value: every digit slot filled with each glyph in turn, plus the unit after the last one. Placed
        // as the band places it (src/render/draw.ts numberLayout): the anchor is the digits' left edge, middle or
        // right edge, and the unit follows the last digit's spacing.
        const g = layer.glyphs[0]!
        const pitch = g.width + layer.spacing
        const width = layer.digits * g.width + (layer.digits - 1) * layer.spacing
        const x0 = Math.round(layer.align === 'left' ? layer.x : layer.align === 'right' ? layer.x - width : layer.x - width / 2)
        for (let i = 0; i < layer.digits && !off; i++) off = layer.glyphs.some((glyph) => pixelsOff(screen, glyph, x0 + i * pitch, layer.y) >= MIN)
        if (layer.unit && !off) off = pixelsOff(screen, layer.unit, x0 + layer.digits * pitch, layer.y) >= MIN
        break
      }
      case 'row':
        off = !boxOnScreen(screen, layer)
        break
      case 'slot':
        off = !boxOnScreen(screen, layer)
        for (const o of layer.options) o.layers.forEach(check)
        break
      case 'hand':
      case 'tap':
        return
    }
    if (off && !out.includes(layer.name)) out.push(layer.name)
  }
  layers.forEach(check)
  return out
}
