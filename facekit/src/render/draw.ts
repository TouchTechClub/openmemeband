// Draws a face the way the band does: base elements in order onto black, live values from a Simulation.
import type { RgbaImage } from '../format/image.ts'
import { sourceValue, type Simulation } from '../format/sources.ts'

export type Align = 'left' | 'right' | 'center'

export type DrawElement =
  | { kind: 'image'; x: number; y: number; image: RgbaImage }
  | { kind: 'number'; x: number; y: number; source: string; digits: number; align: Align; leadingZero: boolean; spacing: number; glyphs: RgbaImage[]; unit?: RgbaImage }
  | { kind: 'list'; x: number; y: number; source: string; values: number[]; frames: RgbaImage[] }
  | {
    kind: 'hand'; x: number; y: number; source: string; image: RgbaImage; pivotX: number; pivotY: number
    valueStart: number; valueEnd: number; angleStart: number; angleEnd: number
  }
  | {
    kind: 'arc'; x: number; y: number; source: string; image: RgbaImage; background: RgbaImage; pivotX: number; pivotY: number
    valueStart: number; valueEnd: number; angleStart: number; angleEnd: number; radius: number; width: number
  }
  | {
    kind: 'bar'; x: number; y: number; source: string; image: RgbaImage; background: RgbaImage
    valueStart: number; valueEnd: number; startX: number; startY: number; endX: number; endY: number; width: number
  }
  | {
    /** A tap area or flex row. Children of an absolute group carry screen positions; in a row the band places them. */
    kind: 'group'; x: number; y: number; width: number; height: number; tapApp?: number
    flex?: { justify: 'start' | 'center' | 'end'; gap: number }; children: DrawElement[]
    /** Lua app launcher: the packed script the band runs full screen when the box is tapped. */
    script?: string
  }
  | {
    /** A Lua script drawing as part of the face. Previews draw `image`, what the script drew for the simulation. */
    kind: 'lua'; x: number; y: number; script: string; image?: RgbaImage
  }
  | {
    /** A frame animation: the band plays `frames` every `intervalMs`, `repeat` times (0 = forever). Stills show frame 0. */
    kind: 'animation'; x: number; y: number; frames: RgbaImage[]; intervalMs: number; repeat: number
  }
  | {
    /** An editable slot: the band draws the option the user picked (the first by default). Children carry screen positions. */
    kind: 'slot'; x: number; y: number; width: number; height: number; options: SlotOptionDraw[]
  }

export interface SlotOptionDraw {
  name: string
  tapApp?: number
  icon: RgbaImage
  editFrame: RgbaImage
  children: DrawElement[]
}

export const WIDTH = 212
export const HEIGHT = 520

/** Straight-alpha "over" of src onto an opaque canvas. */
export function blit(dst: Uint8Array, src: RgbaImage, x0: number, y0: number, width = WIDTH, height = HEIGHT): void {
  const x = Math.round(x0)
  const y = Math.round(y0)
  for (let sy = 0; sy < src.height; sy++) {
    const dy = y + sy
    if (dy < 0 || dy >= height) continue
    for (let sx = 0; sx < src.width; sx++) {
      const dx = x + sx
      if (dx < 0 || dx >= width) continue
      const s = (sy * src.width + sx) * 4
      const a = src.rgba[s + 3]!
      if (a === 0) continue
      const d = (dy * width + dx) * 4
      if (a === 255) {
        dst[d] = src.rgba[s]!
        dst[d + 1] = src.rgba[s + 1]!
        dst[d + 2] = src.rgba[s + 2]!
      } else {
        const f = a / 255
        dst[d] = Math.round(src.rgba[s]! * f + dst[d]! * (1 - f))
        dst[d + 1] = Math.round(src.rgba[s + 1]! * f + dst[d + 1]! * (1 - f))
        dst[d + 2] = Math.round(src.rgba[s + 2]! * f + dst[d + 2]! * (1 - f))
      }
      dst[d + 3] = 255
    }
  }
}

export function formatNumber(value: number, digits: number, leadingZero: boolean): string {
  const negative = value < 0
  const abs = String(Math.abs(Math.trunc(value)))
  const padded = leadingZero ? abs.padStart(digits, '0') : abs
  return (negative ? '-' : '') + padded.slice(-digits)
}

/** Frame for a value: the exact one, else the closest lower one, else the first. */
export function pickFrame(values: number[], value: number): number {
  let best = -1
  for (let i = 0; i < values.length; i++) {
    if (values[i] === value) return i
    if (values[i]! <= value && (best < 0 || values[i]! > values[best]!)) best = i
  }
  return best < 0 ? 0 : best
}

/** Where each glyph of a number goes, matching the band's alignment rules. */
export function numberLayout(el: Extract<DrawElement, { kind: 'number' }>, value: number): { image: RgbaImage; x: number }[] {
  const text = formatNumber(value, el.digits, el.leadingZero)
  const glyphs = [...text].map((c) => (c === '-' ? el.glyphs[10] : el.glyphs[Number(c)]) ?? el.glyphs[0]!)
  const width = glyphs.reduce((t, g) => t + g.width, 0) + Math.max(0, glyphs.length - 1) * el.spacing
  let x = el.x
  if (el.align === 'center') x -= width / 2
  if (el.align === 'right') x -= width
  const out: { image: RgbaImage; x: number }[] = []
  for (const g of glyphs) {
    out.push({ image: g, x })
    x += g.width + el.spacing
  }
  if (el.unit) out.push({ image: el.unit, x })
  return out
}

/**
 * The value a hand points at. Like a wall clock on the band: the hour hand creeps on with the minutes, while the
 * minute and second hands jump once per minute and second.
 */
export function handValue(source: string, sim: Simulation): number {
  const d = new Date(sim.time)
  if (source === 'hour') return sourceValue('hour', sim) + d.getMinutes() / 60
  return sourceValue(source, sim)
}

/** Angle in degrees (0 = 12 o'clock, clockwise) of a hand for a value, clamped to its range like the band. */
export function handAngle(el: Extract<DrawElement, { kind: 'hand' }>, value: number): number {
  const span = el.valueEnd - el.valueStart
  const t = span === 0 ? 0 : Math.min(1, Math.max(0, (value - el.valueStart) / span))
  return el.angleStart + t * (el.angleEnd - el.angleStart)
}

/** Draws `src` rotated by `degrees` about (pivotX, pivotY) inside it, with that point landing on (cx, cy). */
export function blitRotated(dst: Uint8Array, src: RgbaImage, cx: number, cy: number, pivotX: number, pivotY: number, degrees: number, width = WIDTH, height = HEIGHT): void {
  const r = (degrees * Math.PI) / 180
  const cos = Math.cos(r)
  const sin = Math.sin(r)
  const corners = [[0, 0], [src.width, 0], [0, src.height], [src.width, src.height]].map(([x, y]) => {
    const dx = x! - pivotX
    const dy = y! - pivotY
    return [cx + dx * cos - dy * sin, cy + dx * sin + dy * cos]
  })
  const x0 = Math.max(0, Math.floor(Math.min(...corners.map((c) => c[0]!))))
  const x1 = Math.min(width - 1, Math.ceil(Math.max(...corners.map((c) => c[0]!))))
  const y0 = Math.max(0, Math.floor(Math.min(...corners.map((c) => c[1]!))))
  const y1 = Math.min(height - 1, Math.ceil(Math.max(...corners.map((c) => c[1]!))))
  const px = (x: number, y: number, k: number): number =>
    x < 0 || y < 0 || x >= src.width || y >= src.height ? 0 : src.rgba[(y * src.width + x) * 4 + k]!
  for (let y = y0; y <= y1; y++) {
    for (let x = x0; x <= x1; x++) {
      // Inverse-rotate the pixel centre back into the source.
      const dx = x + 0.5 - cx
      const dy = y + 0.5 - cy
      const sx = dx * cos + dy * sin + pivotX - 0.5
      const sy = -dx * sin + dy * cos + pivotY - 0.5
      const ix = Math.floor(sx)
      const iy = Math.floor(sy)
      const fx = sx - ix
      const fy = sy - iy
      const w = [(1 - fx) * (1 - fy), fx * (1 - fy), (1 - fx) * fy, fx * fy]
      const pts = [[ix, iy], [ix + 1, iy], [ix, iy + 1], [ix + 1, iy + 1]] as const
      let a = 0
      const c = [0, 0, 0]
      pts.forEach(([qx, qy], i) => {
        const pa = (px(qx, qy, 3) / 255) * w[i]!
        a += pa
        for (let k = 0; k < 3; k++) c[k]! += px(qx, qy, k) * pa
      })
      if (a <= 0.002) continue
      const d = (y * width + x) * 4
      for (let k = 0; k < 3; k++) dst[d + k] = Math.round((c[k]! / a) * a + dst[d + k]! * (1 - a))
      dst[d + 3] = 255
    }
  }
}

/** Share of a progress bar to fill for a value, clamped to 0–1. */
export function progressShare(valueStart: number, valueEnd: number, value: number): number {
  const span = valueEnd - valueStart
  return span === 0 ? 0 : Math.min(1, Math.max(0, (value - valueStart) / span))
}

/** Blits only the pixels of `src` for which keep(x, y) (image coordinates) is true. */
function blitWhere(dst: Canvas, src: RgbaImage, x0: number, y0: number, keep: (x: number, y: number) => boolean): void {
  const masked = new Uint8Array(src.rgba)
  for (let y = 0; y < src.height; y++) for (let x = 0; x < src.width; x++) if (!keep(x + 0.5, y + 0.5)) masked[(y * src.width + x) * 4 + 3] = 0
  blit(dst.rgba, { rgba: masked, width: src.width, height: src.height }, x0, y0, dst.width, dst.height)
}

/** An opaque drawing surface: the screen being drawn. */
type Canvas = RgbaImage

/** Width an element takes in a flex row for the current values. */
function itemWidth(el: DrawElement, sim: Simulation): number {
  if (el.kind === 'image') return el.image.width
  if (el.kind === 'list') return el.frames[pickFrame(el.values, sourceValue(el.source, sim))]?.width ?? 0
  if (el.kind === 'number') {
    const parts = numberLayout({ ...el, x: 0, align: 'left' }, sourceValue(el.source, sim))
    const last = parts[parts.length - 1]
    return last ? last.x + last.image.width : 0
  }
  if (el.kind === 'hand' || el.kind === 'arc' || el.kind === 'bar') return el.image.width
  if (el.kind === 'lua') return el.image?.width ?? 0
  if (el.kind === 'animation') return el.frames[0]?.width ?? 0
  return el.width
}

function itemHeight(el: DrawElement): number {
  if (el.kind === 'list') return el.frames[0]?.height ?? 0
  if (el.kind === 'number') return el.glyphs[0]?.height ?? 0
  if (el.kind === 'group' || el.kind === 'slot') return el.height
  if (el.kind === 'lua') return el.image?.height ?? 0
  if (el.kind === 'animation') return el.frames[0]?.height ?? 0
  return el.image.height
}

/** Places a flex row's children for the current values (left to right, centred vertically). */
export function flexLayout(group: Extract<DrawElement, { kind: 'group' }>, sim: Simulation): DrawElement[] {
  const flex = group.flex ?? { justify: 'start' as const, gap: 0 }
  const widths = group.children.map((c) => itemWidth(c, sim))
  const total = widths.reduce((t, w) => t + w, 0) + Math.max(0, widths.length - 1) * flex.gap
  let x = group.x + (flex.justify === 'center' ? (group.width - total) / 2 : flex.justify === 'end' ? group.width - total : 0)
  return group.children.map((c, i) => {
    const placed = { ...c, x: Math.round(x), y: Math.round(group.y + (group.height - itemHeight(c)) / 2) } as DrawElement
    if (placed.kind === 'number') placed.align = 'left'
    x += widths[i]! + flex.gap
    return placed
  })
}

function drawOne(c: Canvas, el: DrawElement, sim: Simulation): void {
  const put = (img: RgbaImage, x: number, y: number) => blit(c.rgba, img, x, y, c.width, c.height)
  if (el.kind === 'image') put(el.image, el.x, el.y)
  else if (el.kind === 'animation') {
    if (el.frames[0]) put(el.frames[0], el.x, el.y)
  } else if (el.kind === 'lua') {
    if (el.image) put(el.image, el.x, el.y)
  } else if (el.kind === 'hand') {
    blitRotated(c.rgba, el.image, el.x + el.pivotX, el.y + el.pivotY, el.pivotX, el.pivotY, handAngle(el, handValue(el.source, sim)), c.width, c.height)
  } else if (el.kind === 'arc') {
    put(el.background, el.x, el.y)
    const share = progressShare(el.valueStart, el.valueEnd, sourceValue(el.source, sim))
    const sweep = share * (el.angleEnd - el.angleStart)
    blitWhere(c, el.image, el.x, el.y, (x, y) => {
      // Clockwise from 12 o'clock, measured from the start angle.
      let a = (Math.atan2(x - el.pivotX, el.pivotY - y) * 180) / Math.PI - el.angleStart
      a = ((a % 360) + 360) % 360
      return sweep >= 0 ? a <= sweep : a >= 360 + sweep
    })
  } else if (el.kind === 'bar') {
    put(el.background, el.x, el.y)
    const share = progressShare(el.valueStart, el.valueEnd, sourceValue(el.source, sim))
    const dx = el.endX - el.startX
    const dy = el.endY - el.startY
    const len2 = dx * dx + dy * dy || 1
    blitWhere(c, el.image, el.x, el.y, (x, y) => ((x - el.startX) * dx + (y - el.startY) * dy) / len2 <= share)
  } else if (el.kind === 'group') {
    for (const child of el.flex ? flexLayout(el, sim) : el.children) drawOne(c, child, sim)
  } else if (el.kind === 'slot') {
    const option = el.options[Math.min(sim.slotOption ?? 0, el.options.length - 1)]
    for (const child of option?.children ?? []) drawOne(c, child, sim)
  } else if (el.kind === 'list') {
    const frame = el.frames[pickFrame(el.values, sourceValue(el.source, sim))]
    if (frame) put(frame, el.x, el.y)
  } else {
    for (const g of numberLayout(el, sourceValue(el.source, sim))) put(g.image, g.x, el.y)
  }
}

/** Draws a screen of `size` (default: the Band 10's 212×520). */
export function drawElements(elements: DrawElement[], sim: Simulation, size: { width: number; height: number } = { width: WIDTH, height: HEIGHT }): RgbaImage {
  const canvas: Canvas = { rgba: new Uint8Array(size.width * size.height * 4), width: size.width, height: size.height }
  for (let i = 3; i < canvas.rgba.length; i += 4) canvas.rgba[i] = 255
  for (const el of elements) drawOne(canvas, el, sim)
  return canvas
}
