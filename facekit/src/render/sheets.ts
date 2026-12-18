// Contact sheet (sheet.png) and every-image grid (frames.png) for a built face.
import { createHash } from 'node:crypto'
import sharp from 'sharp'
import type { Browser } from 'playwright-core'
import type { RgbaImage } from '../format/image.ts'
import { DEFAULT_SIMULATION, type Simulation } from '../format/sources.ts'
import { maskToDisplay, toPng } from '../compile/colours.ts'
import { drawElements, type DrawElement } from './draw.ts'
import type { LuaPreview } from '../lua/preview.ts'
import type { DecodedFace } from './decode.ts'
import { assetPath } from '../paths.ts'
import { readFile } from 'node:fs/promises'
import { cornerRadius, DESIGN_SCREEN, type ScreenGeometry } from '../targets.ts'

export interface SheetCase { label: string; sim: Simulation }

export const SHEET_CASES: SheetCase[] = [
  { label: '12-hour, 7:16 PM', sim: { ...DEFAULT_SIMULATION, time: '2026-07-14T19:16:00', hour12: true } },
  { label: '24-hour, 19:16', sim: { ...DEFAULT_SIMULATION, time: '2026-07-14T19:16:00', hour12: false } },
  { label: '12-hour, 0:05 AM', sim: { ...DEFAULT_SIMULATION, time: '2026-07-14T00:05:00', hour12: true, battery: 9, steps: 0, calories: 0, sleepHours: 0, weather: 7, temperature: 3 } },
  { label: 'Big values', sim: { ...DEFAULT_SIMULATION, time: '2026-12-31T23:59:00', steps: 18432, heartRate: 142, temperature: -12, battery: 100, calories: 1234, sleepHours: 11, weather: 4 } },
]

/** Fills in what Lua scripts draw for this simulation (without a Lua preview they draw nothing). */
export async function withLua(elements: DrawElement[], sim: Simulation, lua?: LuaPreview): Promise<DrawElement[]> {
  if (!lua || !elements.some((e) => e.kind === 'lua')) return elements
  return Promise.all(elements.map(async (e) => (e.kind === 'lua' ? { ...e, image: (await lua.layer(e.script, sim)) ?? undefined } : e)))
}

/** One style or case as the device shows it: drawn on black and masked to the display shape. */
export async function renderTile(
  face: DecodedFace, styleIndex: number, kind: 'normal' | 'aod', sim: Simulation = DEFAULT_SIMULATION, lua?: LuaPreview, screen: ScreenGeometry = DESIGN_SCREEN,
): Promise<RgbaImage> {
  const style = face.styles[styleIndex]!
  const elements = kind === 'aod' ? style.aod ?? [] : style.normal
  return maskToDisplay(drawElements(await withLua(elements, sim, lua), sim, screen), screen)
}

export async function sheetPng(browser: Browser, face: DecodedFace, hasAod: boolean, lua?: LuaPreview, screen: ScreenGeometry = DESIGN_SCREEN, title = ''): Promise<Buffer> {
  const tiles: { label: string; png: Buffer }[] = []
  const tile = async (i: number, kind: 'normal' | 'aod', sim: Simulation, withScript = true) => toPng(await renderTile(face, i, kind, sim, withScript ? lua : undefined, screen))
  for (const [i, s] of face.styles.entries()) tiles.push({ label: face.styles.length > 1 ? s.name : 'Default', png: await tile(i, 'normal', DEFAULT_SIMULATION) })
  if (hasAod) for (const [i, s] of face.styles.entries()) tiles.push({ label: `Always-on${face.styles.length > 1 ? ` · ${s.name}` : ''}`, png: await tile(i, 'aod', DEFAULT_SIMULATION, false) })
  for (const c of SHEET_CASES) tiles.push({ label: c.label, png: await tile(0, 'normal', c.sim) })
  // Lua apps: the screen a launcher opens, as it first appears.
  const launchers = new Set<string>()
  for (const el of face.styles[0]?.normal ?? []) if (el.kind === 'group' && el.script) launchers.add(el.script)
  for (const script of launchers) {
    const app = lua ? await lua.app(script, DEFAULT_SIMULATION) : null
    if (app) tiles.push({ label: `Lua app (${script.slice(script.lastIndexOf('/') + 1)})`, png: await toPng(await maskToDisplay(app, screen)) })
  }
  // Editable slots: one tile per extra option (every slot switched to its option n at once).
  const slotNames: string[][] = []
  for (const el of face.styles[0]?.normal ?? []) if (el.kind === 'slot') el.options.forEach((o, i) => { (slotNames[i] ??= []).push(o.name) })
  for (let i = 1; i < slotNames.length; i++) {
    tiles.push({ label: `Slots: ${slotNames[i]!.join(' / ')}`, png: await tile(0, 'normal', { ...DEFAULT_SIMULATION, slotOption: i }, false) })
  }
  const font = (await readFile(assetPath('fonts/Barlow-SemiBold.woff2'))).toString('base64')
  const perRow = Math.min(screen.width > 300 ? 4 : 6, tiles.length)
  const { width: w, height: h } = screen
  const html = `<!doctype html><html><head><style>
@font-face{font-family:Label;src:url(data:font/woff2;base64,${font}) format('woff2')}
body{margin:0;background:#16171b;font-family:Label,sans-serif;color:#d7dae0}
.h{padding:14px 18px 0;font-size:18px;color:#fff}
.g{display:grid;grid-template-columns:repeat(${perRow},${w}px);gap:18px;padding:14px 18px 18px}
.t{display:flex;flex-direction:column;gap:6px;font-size:13px}
img{display:block;width:${w}px;height:${h}px;outline:1px solid #2b2d33;border-radius:${cornerRadius(screen)}px}
</style></head><body><div class="h">${escapeHtml(face.name)} · ID ${face.id}${title ? ` · ${escapeHtml(title)}` : ''}</div><div class="g">${tiles.map((t) => `<div class="t"><div>${escapeHtml(t.label)}</div><img src="data:image/png;base64,${t.png.toString('base64')}"></div>`).join('')}</div></body></html>`
  const page = await browser.newPage({ viewport: { width: 18 + perRow * (w + 18), height: 800 }, deviceScaleFactor: 1 })
  try {
    await page.setContent(html, { waitUntil: 'load' })
    await page.evaluate(async () => { await document.fonts.ready })
    return await page.screenshot({ fullPage: true })
  } finally {
    await page.close()
  }
}

function escapeHtml(s: string): string {
  return s.replaceAll('&', '&amp;').replaceAll('<', '&lt;').replaceAll('>', '&gt;').replaceAll('"', '&quot;')
}

/** Every distinct image in the file on one grid, on mid-grey so dark and light art both show. */
export async function framesPng(images: RgbaImage[]): Promise<Buffer> {
  const seen = new Set<string>()
  const unique: RgbaImage[] = []
  for (const img of images) {
    const key = createHash('sha1').update(img.rgba).update(`${img.width}x${img.height}`).digest('hex')
    if (seen.has(key)) continue
    seen.add(key)
    unique.push(img)
  }
  const maxWidth = 1280
  const gap = 6
  let x = gap
  let y = gap
  let rowH = 0
  const placed: { img: RgbaImage; left: number; top: number }[] = []
  for (const img of unique) {
    if (x + img.width + gap > maxWidth && x > gap) { x = gap; y += rowH + gap; rowH = 0 }
    placed.push({ img, left: x, top: y })
    x += img.width + gap
    rowH = Math.max(rowH, img.height)
  }
  const width = maxWidth
  const height = Math.max(1, y + rowH + gap)
  const composites = await Promise.all(placed.map(async (p) => ({ input: await toPng(p.img), left: p.left, top: p.top })))
  let out = sharp({ create: { width, height, channels: 4, background: { r: 110, g: 112, b: 118, alpha: 1 } } }).composite(composites).png()
  const buf = await out.toBuffer()
  if (height > 8000) out = sharp(buf).resize({ height: 8000 }).png()
  return height > 8000 ? out.toBuffer() : buf
}
