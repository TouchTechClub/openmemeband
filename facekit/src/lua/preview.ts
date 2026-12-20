// Draws what a Lua script built (src/lua/run.ts) in Chromium, as absolutely placed boxes, text and images.
// Close to the band, not exact: the band draws with LVGL and its own fonts.
import type { Browser } from 'playwright-core'
import { readPng, toPng } from '../compile/colours.ts'
import type { RgbaImage } from '../format/image.ts'
import { decodeLvglImage } from '../format/lvgl.ts'
import type { PackedFile } from '../format/pack.ts'
import type { Simulation } from '../format/sources.ts'
import { LUA_ROOT, runLua, type LuaNode, type LuaRun } from './run.ts'

/** Lua drawing for previews: the layer a face-mode script adds, or the full screen of an app-mode script. */
export interface LuaPreview {
  layer(script: string, sim: Simulation): Promise<RgbaImage | null>
  app(script: string, sim: Simulation): Promise<RgbaImage | null>
}

const CENTER_ALIGNS: Record<number, [number, number]> = {
  // lvgl.ALIGN value → fraction of the free space left/top of the object (x, y).
  1: [0, 0], 2: [0.5, 0], 3: [1, 0], 4: [0, 1], 5: [0.5, 1], 6: [1, 1], 7: [0, 0.5], 8: [1, 0.5], 9: [0.5, 0.5],
}

const num = (v: unknown, fallback: number): number => (typeof v === 'number' && Number.isFinite(v) ? v : fallback)

function colour(v: unknown, fallback: string): string {
  if (typeof v === 'number') return `#${(v & 0xffffff).toString(16).padStart(6, '0')}`
  if (typeof v === 'string' && /^#[0-9a-f]{3,8}$/i.test(v)) return v
  return fallback
}

function rgba(v: unknown, opa: number, fallback: string): string {
  const hex = colour(v, fallback).slice(1)
  const full = hex.length === 3 ? hex.split('').map((c) => c + c).join('') : hex.slice(0, 6)
  const n = parseInt(full, 16)
  return `rgba(${(n >> 16) & 255},${(n >> 8) & 255},${n & 255},${(Math.max(0, Math.min(255, opa)) / 255).toFixed(3)})`
}

const escapeHtml = (s: string) => s.replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' })[c]!)

/** Size in pixels, or 'auto' for lvgl.SIZE_CONTENT, or a percentage of the parent. */
function size(v: unknown, fallback: string): string {
  if (typeof v === 'number') return v >= 0x7fff ? 'auto' : `${v}px`
  if (v && typeof v === 'object' && 'pct' in v) return `${num((v as { pct: unknown }).pct, 100)}%`
  return fallback
}

/** Where a node sits: x,y inside its parent's content area, shifted by `align`. */
function place(p: Record<string, unknown>): string {
  const x = num(p.x, 0)
  const y = num(p.y, 0)
  const align = CENTER_ALIGNS[num(p.align, 0)]
  if (!align || (align[0] === 0 && align[1] === 0)) return `left:${x}px;top:${y}px;`
  const [ax, ay] = align
  return `left:calc(${ax * 100}% + ${x}px);top:calc(${ay * 100}% + ${y}px);translate:${-ax * 100}% ${-ay * 100}%;`
}

function transform(p: Record<string, unknown>): string {
  const angle = num(p.angle ?? p.transform_angle ?? p.rotation, 0) / 10
  const zoom = num(p.scale ?? p.transform_zoom ?? p.zoom, 256) / 256
  const parts: string[] = []
  if (angle) parts.push(`rotate(${angle}deg)`)
  if (zoom !== 1) parts.push(`scale(${zoom})`)
  if (!parts.length) return ''
  const pivot = p.pivot as { x?: unknown; y?: unknown } | undefined
  const origin = pivot ? `${num(pivot.x, 0)}px ${num(pivot.y, 0)}px` : `${num(p.transform_pivot_x, 50)}${p.transform_pivot_x === undefined ? '%' : 'px'} ${num(p.transform_pivot_y, 50)}${p.transform_pivot_y === undefined ? '%' : 'px'}`
  return `transform:${parts.join(' ')};transform-origin:${origin};`
}

function nodeHtml(node: LuaNode, image: (src: unknown) => string | null): string {
  if (node.hidden) return ''
  const p = node.props
  const opacity = p.opa === undefined ? '' : `opacity:${(num(p.opa, 255) / 255).toFixed(3)};`
  const children = node.children.map((c) => nodeHtml(c, image)).join('')
  if (node.kind === 'label') {
    const font = p.text_font as { size?: unknown } | undefined
    const fontSize = num(font?.size, 14)
    const width = p.w === undefined ? 'white-space:pre;' : `width:${size(p.w, 'auto')};white-space:pre-wrap;overflow-wrap:anywhere;`
    return `<div style="position:absolute;${place(p)}${width}color:${colour(p.text_color, '#212121')};font-size:${fontSize}px;line-height:${Math.round(fontSize * 1.25)}px;${opacity}${transform(p)}">${escapeHtml(String(p.text ?? ''))}</div>`
  }
  if (node.kind === 'image') {
    const url = image(p.src)
    if (!url) return ''
    return `<img src="${url}" style="position:absolute;${place(p)}${opacity}${transform(p)}">`
  }
  if (node.kind !== 'obj') return ''
  // LVGL's default look for a plain object: a white box with a light grey border and rounded corners.
  const border = num(p.border_width, 2)
  const radius = num(p.radius, 8)
  const pad = num(p.pad_all, 0)
  const pads = [p.pad_top, p.pad_right, p.pad_bottom, p.pad_left].map((v) => num(v, pad))
  const outline = num(p.outline_width, 0)
  return `<div style="position:absolute;box-sizing:border-box;overflow:hidden;${place(p)}width:${size(p.w, '100px')};height:${size(p.h, '100px')};`
    + `background:${rgba(p.bg_color, num(p.bg_opa, 255), '#ffffff')};border:${border}px solid ${rgba(p.border_color, num(p.border_opa, 255), '#e0e0e0')};`
    + `border-radius:${radius >= 0x7fff ? '50%' : `${radius}px`};${outline ? `outline:${outline}px solid ${colour(p.outline_color, '#2196f3')};` : ''}${opacity}${transform(p)}">`
    + `<div style="position:absolute;inset:${pads[0]}px ${pads[1]}px ${pads[2]}px ${pads[3]}px">${children}</div></div>`
}

export interface LuaPreviewOptions {
  /** Where runtime errors go (a build fails on them). Without it they are warnings, as for a face file someone sent. */
  errors?: string[]
  /** Topics the script may subscribe to (see RunOptions). */
  allowedTopics?: Iterable<string>
}

/** One preview per face build: runs are cached by script and simulation, and their notes collected once. */
export function makeLuaPreview(browser: Browser, files: PackedFile[], warnings: string[], options: LuaPreviewOptions = {}): LuaPreview {
  const runs = new Map<string, Promise<LuaRun>>()
  const urls = new Map<string, Promise<string | null>>()
  const seen = new Set<string>()
  const warn = (text: string) => { if (!seen.has(text)) { seen.add(text); warnings.push(text) } }

  const run = (script: string, sim: Simulation, mode: 'face' | 'app') => {
    const key = `${mode}|${script}|${JSON.stringify(sim)}`
    let r = runs.get(key)
    if (!r) {
      r = runLua(files, script, sim, mode, { allowedTopics: options.allowedTopics }).then((result) => {
        if (result.error != null) {
          const text = `lua: ${result.error.trim() || 'the script stopped with an error that has no message'} (while previewing at ${sim.time.replace('T', ' ')})`
          if (!options.errors) warn(text)
          else if (!options.errors.includes(text)) options.errors.push(text)
        }
        for (const note of result.notes) warn(`lua: ${note}`)
        if (result.timers > 0 && !result.screenCallback) warn('lua: the script starts timers but has no ScreenStateChangedCB; pause them when the screen goes off ("OFF") and resume on "ON", or they keep using battery')
        return result
      })
      runs.set(key, r)
    }
    return r
  }

  const imageUrl = (src: unknown): Promise<string | null> => {
    if (typeof src !== 'string') return Promise.resolve(null)
    const rel = src.replace(/^.*?_lua\//, '').replace(/^\/+/, '').replace(/\/{2,}/g, '/')
    let url = urls.get(rel)
    if (!url) {
      const file = files.find((f) => f.name === `${LUA_ROOT}${rel}`)
      url = (async () => {
        if (!file) {
          warn(`lua: the script loads "${rel}", which isn't in lua/`)
          return null
        }
        try {
          return `data:image/png;base64,${(await toPng(decodeLvglImage(file.body))).toString('base64')}`
        } catch {
          warn(`lua: "${rel}" isn't an image Facekit packed`)
          return null
        }
      })()
      urls.set(rel, url)
    }
    return url
  }

  const draw = async (script: string, sim: Simulation, opaque: boolean): Promise<RgbaImage | null> => {
    const result = await run(script, sim, opaque ? 'app' : 'face')
    if (!result.roots.length) return null
    const sources = new Set<string>()
    const collect = (n: LuaNode) => { if (n.kind === 'image' && typeof n.props.src === 'string') sources.add(n.props.src); n.children.forEach(collect) }
    result.roots.forEach(collect)
    const resolved = new Map<string, string | null>()
    for (const src of sources) resolved.set(src, await imageUrl(src))
    const body = result.roots.map((r) => nodeHtml(r, (src) => (typeof src === 'string' ? resolved.get(src) ?? null : null))).join('')
    const html = `<!doctype html><html><head><style>html,body{margin:0;width:212px;height:520px;overflow:hidden;background:${opaque ? '#000' : 'transparent'};font-family:'Noto Sans','DejaVu Sans',Arial,sans-serif}</style></head><body>${body}</body></html>`
    const page = await browser.newPage({ viewport: { width: 212, height: 520 }, deviceScaleFactor: 1 })
    try {
      await page.setContent(html, { waitUntil: 'load' })
      return await readPng(await page.screenshot({ omitBackground: !opaque, clip: { x: 0, y: 0, width: 212, height: 520 } }))
    } finally {
      await page.close()
    }
  }

  return {
    layer: (script, sim) => draw(script, sim, false),
    app: (script, sim) => draw(script, sim, true),
  }
}
