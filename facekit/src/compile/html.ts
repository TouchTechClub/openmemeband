// Renders a face's HTML in Chromium and slices it into band layers: one background image, plus a number or frame list
// for every element marked with data-omb. See README.md for the data-omb attributes.
import { realpathSync } from 'node:fs'
import { readFile } from 'node:fs/promises'
import path from 'node:path'
import sharp from 'sharp'
import type { Browser, Page } from 'playwright-core'
import { assetPath } from '../paths.ts'
import { resizeRgba, type RgbaImage } from '../format/image.ts'
import { APP_IDS, LUA_APP_ID } from '../format/pack.ts'
import { DEFAULT_SIMULATION, SOURCE_BY_NAME, SOURCES, sourceValue, sourceValues, type DataSource } from '../format/sources.ts'
import { formatNumber, type Align } from '../render/draw.ts'
import { compileTemplate, compileWhen, hasPlaceholder, parseValues, plainNumber } from './template.ts'
import { cornerRadius, DEFAULT_TARGET_ID, DESIGN_SCREEN, type ScreenGeometry } from '../targets.ts'

/** The screen a page is laid out for: its target ID (set as data-target on <html>) and its geometry. */
export interface PageScreen extends ScreenGeometry { id: string }

export const DESIGN_PAGE: PageScreen = { id: DEFAULT_TARGET_ID, ...DESIGN_SCREEN }

/** The CSS custom properties and <html> attributes a face can use to adapt to its target. */
export function screenCss(screen: PageScreen): string {
  return `:root{--omb-screen-width:${screen.width}px;--omb-screen-height:${screen.height}px;--omb-screen-radius:${cornerRadius(screen)}px;--omb-screen-shape:${screen.shape}}`
}

export const ORIGIN = 'https://face.invalid'
const MAX_FRAMES = 255

export type Layer =
  | { kind: 'image'; name: string; x: number; y: number; image: RgbaImage; smooth?: boolean }
  | { kind: 'number'; name: string; x: number; y: number; source: DataSource; digits: number; align: Align; leadingZero: boolean; spacing: number; glyphs: RgbaImage[]; unit?: RgbaImage; smooth?: boolean }
  | { kind: 'list'; name: string; x: number; y: number; source: DataSource; values: number[]; frames: RgbaImage[]; smooth?: boolean }
  | {
    kind: 'hand'; name: string; x: number; y: number; source: DataSource; image: RgbaImage; pivotX: number; pivotY: number
    valueStart: number; valueEnd: number; angleStart: number; angleEnd: number; smooth?: boolean
  }
  | {
    /** Arc progress: `background` is the empty ring, `image` the full one, which the band shows up to the value. */
    kind: 'arc'; name: string; x: number; y: number; source: DataSource; image: RgbaImage; background: RgbaImage; pivotX: number; pivotY: number
    valueStart: number; valueEnd: number; angleStart: number; angleEnd: number; radius: number; width: number; smooth?: boolean
  }
  | {
    /** Bar progress: `image` (full) is shown from (startX, startY) towards (endX, endY) as far as the value reaches. */
    kind: 'bar'; name: string; x: number; y: number; source: DataSource; image: RgbaImage; background: RgbaImage
    valueStart: number; valueEnd: number; startX: number; startY: number; endX: number; endY: number; width: number; smooth?: boolean
  }
  /** A GIF or animated WebP (data-omb-anim): the band plays the frames in place, `repeat` times (0 = forever). */
  | { kind: 'animation'; name: string; x: number; y: number; frames: RgbaImage[]; intervalMs: number; repeat: number; smooth?: boolean }
  /** A box that opens a band app when tapped. */
  | { kind: 'tap'; name: string; x: number; y: number; width: number; height: number; app: number }
  /** An editable slot: the user picks one option in the band's face editor; the first is the default. */
  | { kind: 'slot'; name: string; x: number; y: number; width: number; height: number; options: SlotOptionLayer[] }
  /** A flex row: the band lays the items out left to right, so they move up against each other as values change width. */
  | { kind: 'row'; name: string; x: number; y: number; width: number; height: number; justify: 'start' | 'center' | 'end'; gap: number; items: Layer[] }

export interface SlotOptionLayer {
  name: string
  app?: number
  /** Picker thumbnail: the option as drawn at the sample values, slot-sized. */
  icon: RgbaImage
  /** Outline the band draws around the slot while editing. */
  editFrame: RgbaImage
  /** The option's parts, at screen positions. */
  layers: Layer[]
}

export interface Screen {
  layers: Layer[]
  warnings: string[]
  /** Share of the screen that isn't black, for AOD checks. */
  litShare: number
}

export class FaceHtmlError extends Error {}

const CSP = `default-src 'none'; img-src ${ORIGIN} data:; font-src ${ORIGIN} data:; style-src 'unsafe-inline' ${ORIGIN}; media-src 'none'; script-src 'none'`

const MIME: Record<string, string> = {
  '.html': 'text/html', '.css': 'text/css', '.png': 'image/png', '.jpg': 'image/jpeg', '.jpeg': 'image/jpeg', '.webp': 'image/webp',
  '.gif': 'image/gif', '.svg': 'image/svg+xml', '.woff2': 'font/woff2', '.woff': 'font/woff', '.ttf': 'font/ttf', '.otf': 'font/otf',
}

const BASE_CSS = `
html,body{margin:0!important;padding:0!important}
html{background:#000}
html.omb-iso,html.omb-iso body{background:transparent!important}
html.omb-iso :not([data-omb-active],[data-omb-active] *){visibility:hidden!important}
html.omb-iso [data-omb-active]{visibility:visible!important}
html.omb-bg [data-omb],html.omb-bg [data-omb] *,html.omb-bg [data-omb-item],html.omb-bg [data-omb-item] *{visibility:hidden!important}
html.omb-bg [data-omb-slot],html.omb-bg [data-omb-slot] *{visibility:hidden!important}
html.omb-bg [data-omb-anim]{visibility:hidden!important}
html.omb-optbg [data-omb-active] [data-omb],html.omb-optbg [data-omb-active] [data-omb] *{visibility:hidden!important}
html.omb-fill [data-omb-active] [data-omb-track],html.omb-fill [data-omb-active] [data-omb-track] *{visibility:hidden!important}
html.omb-track [data-omb-active]{visibility:hidden!important}
html.omb-track [data-omb-active] [data-omb-track],html.omb-track [data-omb-active] [data-omb-track] *{visibility:visible!important}
[data-omb-off]{display:none!important}
*,*::before,*::after{animation:none!important;transition:none!important;caret-color:transparent!important}`

/** Starts Chromium: FACEKIT_CHROMIUM, else Playwright's own download (`facekit install-browser`). */
export async function launchBrowser(): Promise<Browser> {
  const { chromium } = await import('playwright-core')
  const executablePath = process.env.FACEKIT_CHROMIUM || undefined
  try {
    return await chromium.launch({ executablePath, args: ['--font-render-hinting=none', '--disable-lcd-text', '--force-color-profile=srgb'] })
  } catch (error) {
    throw new FaceHtmlError(`Couldn't start Chromium (${(error as Error).message.split('\n')[0]}). Run \`facekit install-browser\`, or set FACEKIT_CHROMIUM to a Chromium or Chrome binary.`)
  }
}

/** Fonts that come with Facekit, linked as `url(/@facekit/fonts/Barlow-Bold.woff2)` so projects needn't copy them. */
export const BUNDLED_FONTS = '/@facekit/fonts/'

/** The file a page URL path points at: in the project folder, or one of Facekit's fonts; null if neither. */
export function facePageFile(root: string, pathname: string): string | null {
  let name: string
  try {
    name = decodeURIComponent(pathname)
  } catch {
    return null // a malformed escape (a%ZZ.png) names no file
  }
  if (name.startsWith(BUNDLED_FONTS)) {
    const font = name.slice(BUNDLED_FONTS.length)
    return /^[\w-]+\.woff2$/.test(font) ? assetPath('fonts/' + font) : null
  }
  return projectFile(root, '.' + name)
}

/**
 * `rel` resolved inside the project folder `root`, or null if it lands outside it, also by way of a symbolic link.
 * A file that doesn't exist (yet) is checked by its path alone.
 */
export function projectFile(root: string, rel: string): string | null {
  const file = path.resolve(root, rel)
  if (!file.startsWith(root + path.sep)) return null
  let real: string
  try {
    real = realpathSync(file)
  } catch {
    return file
  }
  let realRoot: string
  try {
    realRoot = realpathSync(root)
  } catch {
    realRoot = root
  }
  return real.startsWith(realRoot + path.sep) ? file : null
}

/** Opens a page that can only load files from the project folder and Facekit's fonts: no network, no scripts. */
export async function openFacePage(browser: Browser, projectDir: string, screen: ScreenGeometry = DESIGN_SCREEN): Promise<Page> {
  const page = await browser.newPage({ viewport: { width: screen.width, height: screen.height }, deviceScaleFactor: 1 })
  const root = path.resolve(projectDir)
  await page.route('**/*', async (route) => {
    const url = new URL(route.request().url())
    if (url.origin !== ORIGIN) return route.abort('blockedbyclient')
    const file = facePageFile(root, url.pathname)
    if (file == null) return route.abort('accessdenied')
    try {
      const body = await readFile(file)
      return route.fulfill({ status: 200, body, contentType: MIME[path.extname(file).toLowerCase()] ?? 'application/octet-stream', headers: { 'content-security-policy': CSP } })
    } catch {
      return route.fulfill({ status: 404, body: '' })
    }
  })
  return page
}

async function pngToRgba(png: Buffer): Promise<RgbaImage> {
  const { data, info } = await sharp(png).ensureAlpha().raw().toBuffer({ resolveWithObject: true })
  return { rgba: new Uint8Array(data), width: info.width, height: info.height }
}

interface Box { l: number; t: number; r: number; b: number }

function inkBox(img: RgbaImage, threshold = 2): Box | null {
  let l = img.width
  let t = img.height
  let r = -1
  let b = -1
  for (let y = 0; y < img.height; y++) {
    for (let x = 0; x < img.width; x++) {
      if (img.rgba[(y * img.width + x) * 4 + 3]! > threshold) {
        if (x < l) l = x
        if (x > r) r = x
        if (y < t) t = y
        if (y > b) b = y
      }
    }
  }
  return r < 0 ? null : { l, t, r: r + 1, b: b + 1 }
}

const union = (boxes: (Box | null)[]): Box | null => {
  const real = boxes.filter((b): b is Box => b !== null)
  if (!real.length) return null
  return { l: Math.min(...real.map((b) => b.l)), t: Math.min(...real.map((b) => b.t)), r: Math.max(...real.map((b) => b.r)), b: Math.max(...real.map((b) => b.b)) }
}

function crop(img: RgbaImage, box: Box): RgbaImage {
  const w = Math.max(1, box.r - box.l)
  const h = Math.max(1, box.b - box.t)
  const out = new Uint8Array(w * h * 4)
  for (let y = 0; y < h; y++) {
    const sy = box.t + y
    if (sy < 0 || sy >= img.height) continue
    for (let x = 0; x < w; x++) {
      const sx = box.l + x
      if (sx < 0 || sx >= img.width) continue
      out.set(img.rgba.subarray((sy * img.width + sx) * 4, (sy * img.width + sx) * 4 + 4), (y * w + x) * 4)
    }
  }
  return { rgba: out, width: w, height: h }
}

interface RowInfo {
  index: number
  label: string
  display: string
  direction: string
  wrap: string
  justify: string
  gap: number
  nested: boolean
  /** The content box, where items are laid out. */
  box: Box
  items: { pos: number; live: boolean; hidden: boolean }[]
  /** display: none at this screen size (a media query can hide a part on some targets): left out of the face. */
  hidden: boolean
}

interface LiveInfo {
  index: number
  source: string
  as: string | null
  values: string | null
  angle: string | null
  grow: string | null
  /** The data-omb-row this element is a direct child of, and its place in it. */
  row: number | null
  rowPos: number
  /** Inside a row, but not as a direct child. */
  deepInRow: boolean
  /** The data-omb-slot and option (index among the slot's options) this element belongs to. */
  slot: number | null
  option: number
  align: string | null
  digits: string | null
  smooth: string | null
  label: string
  texts: { id: string; text: string }[]
  whens: { id: string; when: string; group: string }[]
  hasUnit: boolean
  textAlign: string
  usesVar: boolean
  nested: boolean
  /** display: none at this screen size (a media query can hide a part on some targets): left out of the face. */
  hidden: boolean
}

interface AnimInfo {
  label: string
  tag: string
  src: string
  box: Box
  objectFit: string
  objectPosition: string
  fps: string | null
  repeat: string | null
  every: string | null
  smooth: string | null
  /** How many data-omb elements come before it in the page; it is drawn between those and the rest. */
  livesBefore: number
  nested: boolean
  effects: string[]
  /** display: none at this screen size (a media query can hide a part on some targets): left out of the face. */
  hidden: boolean
}

/** The band's image lists hold at most 255 frames. */
const MAX_ANIM_FRAMES = 255

/** The most pixels (all frames together) Facekit decodes from one animation: 256 MB of RGBA. */
const MAX_ANIM_PIXELS = 64 * 1024 * 1024

export class AnimationTooBig extends Error {}

/**
 * Reads every frame of a GIF or animated WebP at its own size, with the per-frame delays (ms) and loop count. Refuses
 * (before decoding) a file with more than `maxFrames` frames once every `every`th is kept, or too many pixels.
 */
export async function readAnimatedImage(file: string, every: number, maxFrames: number, maxPixels = MAX_ANIM_PIXELS): Promise<{ frames: RgbaImage[]; delays: number[]; loop: number }> {
  const img = sharp(file, { animated: true })
  const meta = await img.metadata()
  const pages = meta.pages ?? 1
  const kept = Math.ceil(pages / every)
  if (kept > maxFrames) throw new AnimationTooBig(`${kept} frames; the band allows ${maxFrames}. Keep fewer with data-omb-every="${Math.ceil(pages / maxFrames)}"`)
  const pixels = (meta.width ?? 0) * (meta.pageHeight ?? meta.height ?? 0) * pages
  if (pixels > maxPixels) throw new AnimationTooBig(`${meta.width}×${meta.pageHeight ?? meta.height} with ${pages} frames is too big to read; scale it down or use fewer frames`)
  const { data, info } = await img.ensureAlpha().raw().toBuffer({ resolveWithObject: true })
  const height = meta.pageHeight ?? info.height
  const size = info.width * height * 4
  const frames = Array.from({ length: pages }, (_, i) => ({ rgba: new Uint8Array(data.subarray(i * size, (i + 1) * size)), width: info.width, height }))
  return { frames, delays: meta.delay ?? [], loop: meta.loop ?? 0 }
}

/** Fits a frame into a w×h box the way CSS object-fit does (fill, contain or cover), centred. */
async function fitFrame(frame: RgbaImage, width: number, height: number, fit: 'fill' | 'contain' | 'cover'): Promise<RgbaImage> {
  if (frame.width === width && frame.height === height) return frame
  const { data } = await sharp(Buffer.from(frame.rgba), { raw: { width: frame.width, height: frame.height, channels: 4 } })
    .resize({ width, height, fit, background: { r: 0, g: 0, b: 0, alpha: 0 } })
    .raw().toBuffer({ resolveWithObject: true })
  return { rgba: new Uint8Array(data), width, height }
}

/** Turns one data-omb-anim element into an animation layer: frames fitted to its box and clipped to the screen. */
async function renderAnimation(projectDir: string, info: AnimInfo, name: string, warnings: string[], screen: ScreenGeometry): Promise<Layer | null> {
  if (info.nested) throw new FaceHtmlError(`${name}: data-omb-anim can't sit inside a data-omb element, row or slot`)
  if (info.tag !== 'IMG') throw new FaceHtmlError(`${name}: put data-omb-anim on an <img> whose src is a GIF or animated WebP`)
  const url = new URL(info.src || 'about:blank')
  if (url.origin !== ORIGIN) throw new FaceHtmlError(`${name}: the image must be a file in the project folder`)
  const root = path.resolve(projectDir)
  let file: string | null
  try {
    file = projectFile(root, '.' + decodeURIComponent(url.pathname))
  } catch {
    file = null
  }
  if (!file) throw new FaceHtmlError(`${name}: the image must be a file in the project folder`)
  const every = info.every === null ? 1 : Number(info.every)
  if (!Number.isInteger(every) || every < 1) throw new FaceHtmlError(`${name}: data-omb-every must be a whole number of 1 or more (2 keeps every second frame)`)
  let source: Awaited<ReturnType<typeof readAnimatedImage>>
  try {
    source = await readAnimatedImage(file, every, MAX_ANIM_FRAMES)
  } catch (error) {
    if (error instanceof AnimationTooBig) throw new FaceHtmlError(`${name}: ${path.relative(root, file)}: ${error.message}`)
    throw new FaceHtmlError(`${name}: couldn't read ${path.relative(root, file)} (${(error as Error).message.split('\n')[0]}); use a GIF or animated WebP`)
  }
  if (source.frames.length < 2) throw new FaceHtmlError(`${name}: ${path.relative(root, file)} has one frame; use a plain <img> for a still picture`)
  if (info.effects.length) warnings.push(`${name}: it or a wrapper sets ${info.effects.join(', ')}, which the band won't apply to the animation's frames`)

  // Browsers play GIF delays under 20 ms as 100 ms; the band would play them at the written speed.
  const delays = source.frames.map((_, i) => { const d = source.delays[i] ?? 100; return d < 20 ? 100 : d })
  let interval: number
  if (info.fps !== null) {
    const fps = Number(info.fps)
    if (!Number.isFinite(fps) || fps <= 0 || fps > 60) throw new FaceHtmlError(`${name}: data-omb-fps must be a number above 0, at most 60`)
    interval = Math.round(1000 / fps)
  } else {
    const sorted = [...delays].sort((a, b) => a - b)
    interval = sorted[Math.floor(sorted.length / 2)]!
    if (sorted[0] !== sorted.at(-1)) {
      warnings.push(`${name}: its frames last ${sorted[0]}–${sorted.at(-1)} ms, but the band shows every frame for the same time; using ${interval} ms (set data-omb-fps to choose)`)
    }
  }
  interval *= every

  let repeat: number
  const r = info.repeat?.trim().toLowerCase()
  if (r === undefined || r === '') repeat = Math.min(source.loop, 0xffff)
  else if (r === 'loop') repeat = 0
  else if (r === 'once') repeat = 1
  else if (/^\d+$/.test(r) && Number(r) >= 1 && Number(r) <= 0xffff) repeat = Number(r)
  else throw new FaceHtmlError(`${name}: data-omb-repeat must be "loop", "once" or a number of plays`)

  const kept = source.frames.filter((_, i) => i % every === 0)
  if (kept.length > MAX_ANIM_FRAMES) {
    throw new FaceHtmlError(`${name}: ${kept.length} frames; the band allows ${MAX_ANIM_FRAMES}. Keep fewer with data-omb-every="${Math.ceil(kept.length / MAX_ANIM_FRAMES)}"`)
  }

  const box = { l: Math.round(info.box.l), t: Math.round(info.box.t), r: Math.round(info.box.r), b: Math.round(info.box.b) }
  const width = box.r - box.l
  const height = box.b - box.t
  if (width < 1 || height < 1) throw new FaceHtmlError(`${name}: the image has no size`)
  const fits = { fill: 'fill', contain: 'contain', cover: 'cover', 'scale-down': 'contain', none: 'contain' } as const
  const fit = fits[info.objectFit as keyof typeof fits] ?? 'fill'
  if (info.objectFit === 'none' || info.objectFit === 'scale-down') warnings.push(`${name}: object-fit "${info.objectFit}" is drawn as "contain"`)
  if (info.objectFit !== 'fill' && info.objectPosition !== '50% 50%') warnings.push(`${name}: object-position is ignored; the frames are centred in the box`)
  const clip = { l: Math.max(0, box.l), t: Math.max(0, box.t), r: Math.min(screen.width, box.r), b: Math.min(screen.height, box.b) }
  if (clip.r <= clip.l || clip.b <= clip.t) {
    warnings.push(`${name}: the animation is off screen; skipped`)
    return null
  }
  if (clip.l !== box.l || clip.t !== box.t || clip.r !== box.r || clip.b !== box.b) warnings.push(`${name}: the animation reaches past the screen edge and is cut there`)
  const frames: RgbaImage[] = []
  for (const frame of kept) {
    const fitted = await fitFrame(frame, width, height, fit)
    frames.push(crop(fitted, { l: clip.l - box.l, t: clip.t - box.t, r: clip.r - box.l, b: clip.b - box.t }))
  }
  return { kind: 'animation', name, x: clip.l, y: clip.t, frames, intervalMs: Math.min(interval, 0xffff), repeat, smooth: smoothFlag(info.smooth) }
}

export interface RenderOptions {
  /** The screen the page is laid out on (the page's viewport must match it). Default: the Band 10's 212×520. */
  screen?: PageScreen
  /** Warn about content that reaches past the screen's edges. */
  checkEdges?: boolean
}

/** Loads one HTML file of the project with the given style's CSS variables and returns its layers. */
export async function renderScreen(page: Page, projectDir: string, htmlFile: string, vars: Record<string, string>, label: string, options: RenderOptions = {}): Promise<Screen> {
  const warnings: string[] = []
  const screen = options.screen ?? DESIGN_PAGE
  const W = screen.width
  const H = screen.height
  const rel = path.relative(projectDir, htmlFile).split(path.sep).join('/')
  const response = await page.goto(`${ORIGIN}/${rel}`, { waitUntil: 'load' })
  if (!response?.ok()) throw new FaceHtmlError(`Couldn't load ${rel}`)
  const varCss = Object.entries(vars).map(([k, v]) => `${k}:${v}!important`).join(';')
  await page.addStyleTag({ content: `${BASE_CSS}\n${screenCss(screen)}\n:root{${varCss}}` })
  await page.evaluate(({ id, shape }) => {
    document.documentElement.setAttribute('data-target', id)
    document.documentElement.setAttribute('data-shape', shape)
  }, { id: screen.id, shape: screen.shape })
  await page.evaluate(async () => {
    await Promise.all([...document.fonts].map((f) => f.load().catch(() => undefined)))
    await document.fonts.ready
  })
  const fontIssues = await page.evaluate(() => {
    const loaded = new Set([...document.fonts].filter((f) => f.status === 'loaded').map((f) => f.family.replace(/^["']|["']$/g, '').toLowerCase()))
    const failed = [...document.fonts].filter((f) => f.status === 'error').map((f) => f.family)
    const generic = new Set(['serif', 'sans-serif', 'monospace', 'cursive', 'fantasy', 'system-ui', 'inherit', 'initial'])
    const unbundled = new Set<string>()
    const walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT)
    for (let n = walker.nextNode(); n; n = walker.nextNode()) {
      if (!n.textContent?.trim()) continue
      const family = getComputedStyle(n.parentElement!).fontFamily.split(',')[0]!.trim().replace(/^["']|["']$/g, '')
      if (!loaded.has(family.toLowerCase())) unbundled.add(generic.has(family.toLowerCase()) ? `${family} (system default)` : family)
    }
    return { failed, unbundled: [...unbundled] }
  })
  for (const f of fontIssues.failed) warnings.push(`${label}: font "${f}" failed to load; check its url() path`)
  for (const f of fontIssues.unbundled) warnings.push(`${label}: text uses ${f}, which isn't bundled with @font-face. It will look different on other machines (and in the store build).`)

  // Find live elements, wrap template text in spans and number the conditional children.
  const lives: LiveInfo[] = await page.evaluate(() => {
    const out: LiveInfo[] = []
    const els = [...document.querySelectorAll<HTMLElement>('[data-omb]')]
    // Selectors of the rules that use var(--v), as full selectors an element can be matched against: top-level rules,
    // rules in @media and @supports blocks that apply to this screen (and in @layer, @container and the like, which
    // count whatever they say), and nested rules, with & resolved to the rule around them. Pseudo-elements are left off,
    // so a ::before that uses var(--v) counts for its element.
    const varSelectors: string[] = []
    const bare = (sel: string) => sel.replace(/::?(before|after|marker|first-letter|first-line|placeholder|selection|backdrop)\b/g, '') || '*'
    const nest = (sel: string, parent: string | undefined) => {
      if (parent === undefined) return sel
      // Split the list at its own commas, not those inside :is(…) or :not(…).
      const parts: string[] = []
      let depth = 0
      let from = 0
      for (let i = 0; i < sel.length; i++) {
        if (sel[i] === '(') depth++
        else if (sel[i] === ')') depth--
        else if (sel[i] === ',' && depth === 0) { parts.push(sel.slice(from, i)); from = i + 1 }
      }
      parts.push(sel.slice(from))
      return parts.map((part) => (part.includes('&') ? part.replaceAll('&', `:is(${parent})`) : `:is(${parent}) ${part.trim()}`)).join(', ')
    }
    const walk = (rules: CSSRuleList, parent: string | undefined) => {
      for (const r of rules) {
        if (!r.cssText.includes('var(--v')) continue
        if (r instanceof CSSStyleRule) {
          const sel = nest(r.selectorText, parent)
          if (r.style.cssText.includes('var(--v')) varSelectors.push(bare(sel))
          if (r.cssRules.length) walk(r.cssRules, sel)
        } else if (r instanceof CSSMediaRule) {
          if (matchMedia(r.media.mediaText || 'all').matches) walk(r.cssRules, parent)
        } else if (r instanceof CSSSupportsRule) {
          if (CSS.supports(r.conditionText)) walk(r.cssRules, parent)
        } else if (r instanceof CSSImportRule) {
          if (r.styleSheet && matchMedia(r.media.mediaText || 'all').matches) { try { walk(r.styleSheet.cssRules, parent) } catch { /* not readable */ } }
        } else if (r instanceof CSSKeyframesRule) {
          continue
        } else if ('cssRules' in r) {
          walk((r as CSSGroupingRule).cssRules, parent)
        } else if (parent !== undefined && 'style' in r) {
          // Declarations nested in a block inside a style rule (CSSNestedDeclarations) apply to that rule's elements.
          varSelectors.push(bare(parent))
        }
      }
    }
    for (const sheet of document.styleSheets) { try { walk(sheet.cssRules, undefined) } catch { /* not readable */ } }
    els.forEach((el, index) => {
      el.setAttribute('data-omb-index', String(index))
      const texts: { id: string; text: string }[] = []
      const walker = document.createTreeWalker(el, NodeFilter.SHOW_TEXT)
      const nodes: Text[] = []
      for (let n = walker.nextNode(); n; n = walker.nextNode()) if (/\{[^{}]+\}/.test(n.textContent ?? '')) nodes.push(n as Text)
      nodes.forEach((n, j) => {
        const span = document.createElement('span')
        span.setAttribute('data-omb-text', `${index}:${j}`)
        span.textContent = n.textContent
        n.replaceWith(span)
        texts.push({ id: `${index}:${j}`, text: n.textContent ?? '' })
      })
      const whens: { id: string; when: string; group: string }[] = []
      el.querySelectorAll<HTMLElement>('[data-omb-when]').forEach((w, j) => {
        w.setAttribute('data-omb-wid', `${index}:${j}`)
        const parent = w.parentElement!
        if (!parent.hasAttribute('data-omb-group')) parent.setAttribute('data-omb-group', `${index}:${j}`)
        whens.push({ id: `${index}:${j}`, when: w.getAttribute('data-omb-when') ?? '', group: parent.getAttribute('data-omb-group')! })
      })
      const inside = [el, ...el.querySelectorAll<HTMLElement>('*')]
      const usesVar = inside.some((e) => (e.getAttribute('style') ?? '').includes('var(--v'))
        || varSelectors.some((sel) => inside.some((e) => { try { return e.matches(sel) } catch { return false } }))
      out.push({
        index, source: el.getAttribute('data-omb') ?? '', as: el.getAttribute('data-omb-as'), values: el.getAttribute('data-omb-values'), angle: el.getAttribute('data-omb-angle'), grow: el.getAttribute('data-omb-grow'),
        row: el.parentElement?.hasAttribute('data-omb-row') ? [...document.querySelectorAll('[data-omb-row]')].indexOf(el.parentElement) : null,
        rowPos: el.parentElement ? [...el.parentElement.children].indexOf(el) : 0,
        deepInRow: !el.parentElement?.hasAttribute('data-omb-row') && !!el.parentElement?.closest('[data-omb-row]'),
        slot: el.closest('[data-omb-option]')?.parentElement?.hasAttribute('data-omb-slot')
          ? [...document.querySelectorAll('[data-omb-slot]')].indexOf(el.closest('[data-omb-option]')!.parentElement!) : null,
        option: (() => {
          const o = el.closest('[data-omb-option]')
          return o?.parentElement ? [...o.parentElement.children].filter((c) => c.hasAttribute('data-omb-option')).indexOf(o) : 0
        })(),
        align: el.getAttribute('data-omb-align'), digits: el.getAttribute('data-omb-digits'), smooth: el.getAttribute('data-omb-smooth'),
        label: el.id || el.getAttribute('data-omb-name') || `${el.getAttribute('data-omb')}#${index}`,
        texts, whens, hasUnit: !!el.querySelector('[data-omb-unit]'), textAlign: getComputedStyle(el).textAlign, usesVar,
        nested: !!el.parentElement?.closest('[data-omb]'),
        // Nothing of Facekit's own is hidden yet, so this is the page's own CSS.
        hidden: el.getClientRects().length === 0,
      })
    })
    return out
  })

  // Editable slots: every option but the first is hidden while the page is laid out and rendered.
  await page.evaluate(() => document.querySelectorAll('[data-omb-slot]').forEach((slot) => {
    [...slot.children].filter((c) => c.hasAttribute('data-omb-option')).forEach((o, i) => { if (i > 0) o.setAttribute('data-omb-off', '') })
  }))

  const shot = async (iso: boolean): Promise<RgbaImage> => pngToRgba(await page.screenshot({ clip: { x: 0, y: 0, width: W, height: H }, omitBackground: iso, animations: 'disabled', caret: 'hide' }))

  // Lay the page out with sample values (not the raw {v} text), so static parts placed next to live ones (an icon
  // beside a number in a flex row) sit where they would on a real day. Every element goes back to its sample after
  // it has been rendered.
  const toSample = async (live: LiveInfo) => {
    const source = SOURCE_BY_NAME.get(live.source)
    if (!source) return
    const texts = new Map(live.texts.map((t) => [t.id, compileTemplate(t.text)]))
    const whens = new Map(live.whens.map((w) => [w.id, compileWhen(w.when)]))
    await setValue(page, live, sourceValue(source.name, DEFAULT_SIMULATION), texts, whens)
  }
  // A frame list draws each value at the same spot, so anything laid out after it (a day number after the weekday)
  // must clear its widest value, not just the sample's: "MON 7" would otherwise touch where "TUE 14" didn't.
  for (const live of lives) {
    const source = SOURCE_BY_NAME.get(live.source)
    if (!source || live.nested || live.hidden || modeOf(live, source) !== 'frames') continue
    const texts = new Map(live.texts.map((t) => [t.id, compileTemplate(t.text)]))
    const whens = new Map(live.whens.map((w) => [w.id, compileWhen(w.when)]))
    let widest = 0
    let values: number[]
    try { values = live.values ? parseValues(live.values) : sourceValues(source) } catch { continue }
    if (values.length > MAX_FRAMES) continue
    for (const v of values) {
      await setValue(page, live, v, texts, whens)
      widest = Math.max(widest, await page.evaluate((i) => document.querySelector(`[data-omb-index="${i}"]`)!.getBoundingClientRect().width, live.index))
    }
    await page.evaluate(({ i, w }) => {
      const el = document.querySelector<HTMLElement>(`[data-omb-index="${i}"]`)!
      const cs = getComputedStyle(el)
      if (cs.position === 'absolute' || cs.position === 'fixed') return
      if (cs.display === 'inline') el.style.display = 'inline-block'
      el.style.minWidth = `${w}px`
    }, { i: live.index, w: Math.ceil(widest) })
  }
  for (const live of lives) await toSample(live)

  // Rows, slots, tap areas and animations are measured as the page is laid out with the sample values (a
  // data-omb-when branch that isn't shown no longer takes up room above them).
  const rows: RowInfo[] = await page.evaluate(() => [...document.querySelectorAll<HTMLElement>('[data-omb-row]')].map((row, index) => {
    const cs = getComputedStyle(row)
    const r = row.getBoundingClientRect()
    const px = (v: string) => Number.parseFloat(v) || 0
    const items = [...row.children].map((c, pos) => {
      if (!c.hasAttribute('data-omb')) c.setAttribute('data-omb-item', `${index}:${pos}`)
      return { pos, live: c.hasAttribute('data-omb'), hidden: c.getClientRects().length === 0 }
    })
    return {
      index, label: row.id || row.getAttribute('data-omb-name') || `row#${index}`, display: cs.display, direction: cs.flexDirection, wrap: cs.flexWrap,
      justify: cs.justifyContent, gap: px(cs.columnGap), nested: !!row.parentElement?.closest('[data-omb-row],[data-omb]') || row.hasAttribute('data-omb'),
      box: { l: r.left + px(cs.borderLeftWidth) + px(cs.paddingLeft), t: r.top + px(cs.borderTopWidth) + px(cs.paddingTop), r: r.right - px(cs.borderRightWidth) - px(cs.paddingRight), b: r.bottom - px(cs.borderBottomWidth) - px(cs.paddingBottom) },
      items, hidden: row.getClientRects().length === 0 && !row.closest('[data-omb-off]'),
    }
  }))
  const slots = await page.evaluate(() => [...document.querySelectorAll<HTMLElement>('[data-omb-slot]')].map((slot, index) => {
    const r = slot.getBoundingClientRect()
    const corner = getComputedStyle(slot).borderTopLeftRadius.split(' ')[0] ?? '0'
    const side = Math.min(r.width, r.height)
    const radius = Math.min(side / 2, corner.endsWith('%') ? parseFloat(corner) / 100 * side : parseFloat(corner) || 0)
    const options = [...slot.children].filter((c) => c.hasAttribute('data-omb-option'))
    return {
      index, label: slot.id || slot.getAttribute('data-omb-name') || `slot#${index}`, box: { l: r.left, t: r.top, r: r.right, b: r.bottom }, radius,
      nested: !!slot.parentElement?.closest('[data-omb-slot],[data-omb],[data-omb-row]') || slot.hasAttribute('data-omb') || slot.hasAttribute('data-omb-row'),
      strays: [...slot.children].filter((c) => !c.hasAttribute('data-omb-option')).length,
      hasRow: !!slot.querySelector('[data-omb-row]'),
      options: options.map((o) => ({ name: o.getAttribute('data-omb-option') ?? '', tap: o.getAttribute('data-omb-tap') })),
      hidden: slot.getClientRects().length === 0 && !slot.closest('[data-omb-off]'),
    }
  }))
  const taps = await page.evaluate(() => [...document.querySelectorAll<HTMLElement>('[data-omb-tap]:not([data-omb-option])')].map((el, index) => {
    const r = el.getBoundingClientRect()
    return {
      label: el.id || el.getAttribute('data-omb-name') || `tap#${index}`, app: el.getAttribute('data-omb-tap') ?? '', box: { l: r.left, t: r.top, r: r.right, b: r.bottom },
      inSlot: !!el.closest('[data-omb-slot]'),
      hidden: el.getClientRects().length === 0 && !el.closest('[data-omb-off]'),
    }
  }))

  const anims: AnimInfo[] = await page.evaluate(() => {
    const lives = [...document.querySelectorAll('[data-omb]')]
    return [...document.querySelectorAll<HTMLElement>('[data-omb-anim]')].map((el, index) => {
      const cs = getComputedStyle(el)
      const r = el.getBoundingClientRect()
      const px = (v: string) => Number.parseFloat(v) || 0
      const effects: string[] = []
      for (let e: HTMLElement | null = el; e && e !== document.body; e = e.parentElement) {
        const s = getComputedStyle(e)
        if (s.transform !== 'none') effects.push('transform')
        if (Number(s.opacity) < 1) effects.push('opacity')
        if (s.filter !== 'none') effects.push('filter')
        if (s.maskImage && s.maskImage !== 'none') effects.push('mask')
        if (e === el && s.borderRadius !== '0px') effects.push('border-radius')
      }
      return {
        label: el.id || el.getAttribute('data-omb-name') || `animation#${index}`, tag: el.tagName, src: (el as HTMLImageElement).currentSrc || (el as HTMLImageElement).src || '',
        box: { l: r.left + px(cs.borderLeftWidth) + px(cs.paddingLeft), t: r.top + px(cs.borderTopWidth) + px(cs.paddingTop), r: r.right - px(cs.borderRightWidth) - px(cs.paddingRight), b: r.bottom - px(cs.borderBottomWidth) - px(cs.paddingBottom) },
        objectFit: cs.objectFit, objectPosition: cs.objectPosition,
        fps: el.getAttribute('data-omb-fps'), repeat: el.getAttribute('data-omb-repeat'), every: el.getAttribute('data-omb-every'), smooth: el.getAttribute('data-omb-smooth'),
        livesBefore: lives.filter((l) => l.compareDocumentPosition(el) & Node.DOCUMENT_POSITION_FOLLOWING).length,
        nested: el.hasAttribute('data-omb') || !!el.parentElement?.closest('[data-omb],[data-omb-row],[data-omb-slot]'),
        effects: [...new Set(effects)],
        hidden: el.getClientRects().length === 0 && !el.closest('[data-omb-off]'),
      }
    })
  })

  if (options.checkEdges) {
    const past = await offScreenElements(page)
    if (past.length) warnings.push(`${label}: ${past.slice(0, 5).join(', ')}${past.length > 5 ? ` and ${past.length - 5} more` : ''} reach${past.length === 1 ? 'es' : ''} past the ${W}×${H} screen's edge and ${past.length === 1 ? 'is' : 'are'} cut there`)
  }

  // Background: everything except the live elements, flattened onto black.
  await page.evaluate(() => document.documentElement.classList.add('omb-bg'))
  const bgShot = await shot(false)
  await page.evaluate(() => document.documentElement.classList.remove('omb-bg'))
  const bgPng = await sharp(Buffer.from(bgShot.rgba), { raw: { width: W, height: H, channels: 4 } }).flatten({ background: '#000' }).png().toBuffer()
  const background = await pngToRgba(bgPng)
  let lit = 0
  for (let i = 0; i < background.rgba.length; i += 4) if (background.rgba[i]! + background.rgba[i + 1]! + background.rgba[i + 2]! > 24) lit++
  const bodySmooth = await page.evaluate(() => document.body.getAttribute('data-omb-smooth') ?? document.documentElement.getAttribute('data-omb-smooth'))
  const layers: Layer[] = [{ kind: 'image', name: 'background', x: 0, y: 0, image: background, smooth: smoothFlag(bodySmooth) }]

  // Fill elements that ask for the background behind them (covers).
  const bgUrl = `data:image/png;base64,${bgPng.toString('base64')}`
  await page.evaluate(({ url, W, H }) => {
    document.querySelectorAll<HTMLElement>('[data-omb-fill="background"]').forEach((f) => {
      const r = f.getBoundingClientRect()
      Object.assign(f.style, { backgroundImage: `url(${url})`, backgroundSize: `${W}px ${H}px`, backgroundPosition: `${-r.left}px ${-r.top}px`, backgroundRepeat: 'no-repeat', backgroundOrigin: 'border-box' })
    })
  }, { url: bgUrl, W, H })

  await page.evaluate(() => document.documentElement.classList.add('omb-iso'))
  const rowItems = new Map<number, Map<number, Layer>>()
  /** Renders one live element (with everything else hidden) and puts it back at its sample value. */
  const renderLive = async (live: LiveInfo): Promise<Layer[]> => {
    const name = `${label} ${live.label}`
    if (live.nested) throw new FaceHtmlError(`${name}: a data-omb element can't sit inside another one`)
    const source = SOURCE_BY_NAME.get(live.source)
    if (!source) throw new FaceHtmlError(`${name}: unknown source "${live.source}". Known: ${SOURCES.map((s) => s.name).join(', ')}`)
    if (source.name === 'dnd') warnings.push(`${name}: "dnd" doesn't work on a Band 10: it stays 0 with Do Not Disturb on`)
    else if (!source.checked) warnings.push(`${name}: "${source.name}" hasn't been checked on a real band yet`)
    // Live parts are captured on their own, with everything around them hidden, so effects set on a wrapper
    // (a fade mask, opacity, a filter) don't reach their frames.
    const lost = await page.evaluate((i) => {
      const found: string[] = []
      for (let el = document.querySelector(`[data-omb-index="${i}"]`)!.parentElement; el && el !== document.body; el = el.parentElement) {
        const cs = getComputedStyle(el)
        if (cs.maskImage && cs.maskImage !== 'none') found.push('mask')
        if (cs.getPropertyValue('-webkit-mask-image') && cs.getPropertyValue('-webkit-mask-image') !== 'none') found.push('mask')
        if (Number(cs.opacity) < 1) found.push('opacity')
        if (cs.filter && cs.filter !== 'none') found.push('filter')
      }
      return [...new Set(found)]
    }, live.index)
    if (lost.length) warnings.push(`${name}: a wrapper around it sets ${lost.join(', ')}, which won't show in its frames; put it on the data-omb element itself`)
    await page.evaluate((i) => document.querySelector(`[data-omb-index="${i}"]`)!.setAttribute('data-omb-active', ''), live.index)
    const single = live.texts.length === 1 ? plainNumber(live.texts[0]!.text) : undefined
    const as = modeOf(live, source)
    if (live.deepInRow) throw new FaceHtmlError(`${name}: inside a data-omb-row, live elements must be direct children of the row`)
    const row = live.row === null ? undefined : rows[live.row]
    const vbox = row && { t: Math.round(row.box.t), b: Math.round(row.box.b) }
    if (row && as !== 'number' && as !== 'frames') throw new FaceHtmlError(`${name}: only numbers and frames can be items of a data-omb-row`)
    const out: Layer[] = []
    if (as === 'number') {
      if (!single || live.whens.length) throw new FaceHtmlError(`${name}: data-omb-as="number" needs exactly one {v} or {v:0N} text and no data-omb-when children`)
      out.push(await renderNumber(page, row ? { ...live, align: 'left' } : live, source, single.padTo, name, warnings, shot, vbox))
    } else if (as === 'frames') {
      out.push(...await renderFrames(page, live, source, name, warnings, shot, vbox))
    } else if (as === 'hand') {
      const hand = await renderHand(page, live, source, name, warnings, shot)
      if (hand) out.push(hand)
    } else if (as === 'arc' || as === 'bar') {
      const progress = await renderProgress(page, live, source, as, name, warnings, shot)
      if (progress) out.push(progress)
    } else {
      throw new FaceHtmlError(`${name}: data-omb-as must be "number", "frames", "hand", "arc" or "bar"`)
    }
    await toSample(live)
    await page.evaluate((i) => document.querySelector(`[data-omb-index="${i}"]`)!.removeAttribute('data-omb-active'), live.index)
    return out
  }
  // Animations are drawn in page order among the live parts: above those before them, below those after.
  const animLayers: { at: number; layer: Layer }[] = []
  for (const anim of anims) {
    if (anim.hidden) continue
    const layer = await renderAnimation(projectDir, anim, `${label} ${anim.label}`, warnings, screen)
    if (layer) animLayers.push({ at: anim.livesBefore, layer })
  }
  const animsAt = (i: number) => { for (const a of animLayers) if (a.at === i) layers.push(a.layer) }
  for (const live of lives) {
    animsAt(live.index)
    if (live.slot !== null || live.hidden) continue
    const out = await renderLive(live)
    if (live.row !== null) {
      if (out[0]) rowItems.set(live.row, (rowItems.get(live.row) ?? new Map<number, Layer>()).set(live.rowPos, out[0]))
    } else {
      layers.push(...out)
    }
  }
  animsAt(lives.length)
  for (const row of rows) {
    if (row.hidden) continue
    const name = `${label} ${row.label}`
    if (row.nested) throw new FaceHtmlError(`${name}: a data-omb-row can't sit inside another row or a data-omb element`)
    if (!row.display.includes('flex') || row.direction !== 'row' || row.wrap !== 'nowrap') {
      throw new FaceHtmlError(`${name}: a data-omb-row must be display: flex with flex-direction: row and no wrapping`)
    }
    const justify = ({
      normal: 'start', 'flex-start': 'start', 'flow-start': 'start', start: 'start', left: 'start', center: 'center', 'flex-end': 'end', 'flow-end': 'end', end: 'end', right: 'end',
    } as const)[row.justify.replace(/^(?:un)?safe /, '') as 'normal']
    if (!justify) throw new FaceHtmlError(`${name}: justify-content "${row.justify}" isn't supported; use flex-start, center or flex-end`)
    const box = { l: Math.round(row.box.l), t: Math.round(row.box.t), r: Math.round(row.box.r), b: Math.round(row.box.b) }
    const items: Layer[] = []
    for (const item of row.items) {
      if (item.hidden) continue
      if (item.live) {
        const layer = rowItems.get(row.index)?.get(item.pos)
        if (layer) items.push(layer)
        continue
      }
      const rect = await page.evaluate((id) => {
        const el = document.querySelector(`[data-omb-item="${id}"]`)!
        el.setAttribute('data-omb-active', '')
        const r = el.getBoundingClientRect()
        return { l: r.left, r: r.right }
      }, `${row.index}:${item.pos}`)
      const img = await shot(true)
      await page.evaluate((id) => document.querySelector(`[data-omb-item="${id}"]`)!.removeAttribute('data-omb-active'), `${row.index}:${item.pos}`)
      const ink = inkBox(img)
      const l = Math.round(rect.l)
      const r = Math.max(l + 1, Math.round(rect.r))
      if (ink && (ink.l < l - 1 || ink.r > r + 1 || ink.t < box.t - 1 || ink.b > box.b + 1)) warnings.push(`${name}: item ${item.pos + 1} draws outside its box and gets cut`)
      items.push({ kind: 'image', name: `${name} item ${item.pos + 1}`, x: l, y: box.t, image: crop(img, { l, t: box.t, r, b: box.b }) })
    }
    if (!items.length) {
      warnings.push(`${name}: the row has nothing in it; skipped`)
      continue
    }
    layers.push({ kind: 'row', name, x: box.l, y: box.t, width: box.r - box.l, height: box.b - box.t, justify, gap: Math.round(row.gap), items })
  }
  for (const slot of slots) {
    if (slot.hidden) continue
    const name = `${label} ${slot.label}`
    if (slot.nested) throw new FaceHtmlError(`${name}: a data-omb-slot can't sit inside a row, a live element or another slot`)
    if (slot.hasRow) throw new FaceHtmlError(`${name}: rows inside slots aren't supported yet`)
    if (slot.strays) throw new FaceHtmlError(`${name}: every child of a data-omb-slot must be a data-omb-option`)
    if (!slot.options.length) throw new FaceHtmlError(`${name}: a slot needs at least one data-omb-option`)
    const box = { l: Math.round(slot.box.l), t: Math.round(slot.box.t), r: Math.round(slot.box.r), b: Math.round(slot.box.b) }
    if (box.r - box.l < 1 || box.b - box.t < 1) throw new FaceHtmlError(`${name}: the slot has no size; give it a width and height`)
    // The band's face editor shows the whole face shrunk to EDIT_SCALE, with the chosen option's thumbnail in the
    // slot and the edit frame around it, so both are drawn at that scale.
    const thumb = { width: Math.max(1, Math.round((box.r - box.l) * EDIT_SCALE)), height: Math.max(1, Math.round((box.b - box.t) * EDIT_SCALE)) }
    const editFrame = slotFrame(thumb.width, thumb.height, slot.radius * EDIT_SCALE)
    const options: SlotOptionLayer[] = []
    for (const [k, option] of slot.options.entries()) {
      const optionName = `${name} "${option.name}"`
      if (!option.name.trim()) throw new FaceHtmlError(`${name}: option ${k + 1} needs a name: data-omb-option="Steps"`)
      if (new TextEncoder().encode(option.name.trim()).length > 35) throw new FaceHtmlError(`${optionName}: option names can be at most 35 bytes`)
      const app = option.tap === null ? undefined : APP_IDS[option.tap]
      if (option.tap !== null && app === undefined) throw new FaceHtmlError(`${optionName}: data-omb-tap="${option.tap}" isn't a band app. Known: ${Object.keys(APP_IDS).join(', ')}`)
      const show = (s: number, only: number) => page.evaluate(({ s, only }) => {
        const all = [...document.querySelectorAll('[data-omb-slot]')[s]!.children].filter((c) => c.hasAttribute('data-omb-option'))
        all.forEach((o, i) => { if (i === only) o.removeAttribute('data-omb-off'); else o.setAttribute('data-omb-off', '') })
      }, { s, only })
      await show(slot.index, k)
      const parts: Layer[] = []
      for (const live of lives) if (live.slot === slot.index && live.option === k && !live.hidden) parts.push(...await renderLive(live))
      const capture = async (withLive: boolean) => {
        await page.evaluate(({ s, k, withLive }) => {
          const o = [...document.querySelectorAll('[data-omb-slot]')[s]!.children].filter((c) => c.hasAttribute('data-omb-option'))[k]!
          o.setAttribute('data-omb-active', '')
          if (!withLive) document.documentElement.classList.add('omb-optbg')
        }, { s: slot.index, k, withLive })
        const img = await shot(true)
        await page.evaluate(({ s, k }) => {
          const o = [...document.querySelectorAll('[data-omb-slot]')[s]!.children].filter((c) => c.hasAttribute('data-omb-option'))[k]!
          o.removeAttribute('data-omb-active')
          document.documentElement.classList.remove('omb-optbg')
        }, { s: slot.index, k })
        return img
      }
      // The option's static art, cropped to its ink, under its live parts.
      const still = await capture(false)
      const ink = inkBox(crop(still, box))
      if (ink) {
        const at = { l: box.l + ink.l, t: box.t + ink.t, r: box.l + ink.r, b: box.t + ink.b }
        parts.unshift({ kind: 'image', name: `${optionName} background`, x: at.l, y: at.t, image: crop(still, at) })
      }
      const full = await capture(true)
      const drawn = inkBox(full)
      if (drawn && (drawn.l < box.l - 1 || drawn.t < box.t - 1 || drawn.r > box.r + 1 || drawn.b > box.b + 1)) {
        warnings.push(`${optionName}: draws outside the slot's box; the picker thumbnail and edit frame only cover the box`)
      }
      if (!parts.length) warnings.push(`${optionName}: draws nothing`)
      options.push({ name: option.name.trim(), ...(app !== undefined ? { app } : {}), icon: resizeRgba(crop(full, box), thumb.width, thumb.height), editFrame, layers: parts })
      if (k === slot.options.length - 1) await show(slot.index, 0)
    }
    layers.push({ kind: 'slot', name, x: box.l, y: box.t, width: box.r - box.l, height: box.b - box.t, options })
  }
  await page.evaluate(() => document.documentElement.classList.remove('omb-iso'))
  for (const tap of taps) {
    if (tap.hidden) continue
    const name = `${label} ${tap.label}`
    if (tap.inSlot) throw new FaceHtmlError(`${name}: inside a slot, put data-omb-tap on the data-omb-option itself`)
    // "lua" runs the face's Lua script as a full-screen app (face.json "lua": { "mode": "app" }).
    const app = tap.app === 'lua' ? LUA_APP_ID : APP_IDS[tap.app]
    if (app === undefined) throw new FaceHtmlError(`${name}: data-omb-tap="${tap.app}" isn't a band app. Known: ${Object.keys(APP_IDS).join(', ')}, lua`)
    const l = Math.max(0, Math.round(tap.box.l))
    const t = Math.max(0, Math.round(tap.box.t))
    const r = Math.min(W, Math.round(tap.box.r))
    const b = Math.min(H, Math.round(tap.box.b))
    if (r - l < 1 || b - t < 1) throw new FaceHtmlError(`${name}: the tap area is empty or off screen`)
    if (r - l < 40 || b - t < 40) warnings.push(`${name}: the tap area is ${r - l}×${b - t}px; make it at least 40×40 so a finger can hit it`)
    layers.push({ kind: 'tap', name, x: l, y: t, width: r - l, height: b - t, app })
  }
  return { layers, warnings, litShare: lit / (W * H) }
}

/**
 * Visible elements that draw something (text, a picture, a live part) and reach past the viewport, after cutting
 * them to their clipping ancestors. Named by id, data-omb-name, or tag and class.
 */
async function offScreenElements(page: Page): Promise<string[]> {
  return page.evaluate(() => {
    const W = window.innerWidth
    const H = window.innerHeight
    const out: string[] = []
    const draws = (el: Element) => ['IMG', 'SVG', 'svg', 'CANVAS', 'PICTURE'].includes(el.tagName)
      || [...el.attributes].some((a) => a.name === 'data-omb' || a.name === 'data-omb-anim' || a.name === 'data-omb-slot' || a.name === 'data-omb-row')
      || [...el.childNodes].some((n) => n.nodeType === Node.TEXT_NODE && !!n.textContent?.trim())
    for (const el of document.body.querySelectorAll('*')) {
      if (!draws(el) || el.closest('[data-omb-off]') || el.parentElement?.closest('svg')) continue
      const cs = getComputedStyle(el)
      if (cs.visibility === 'hidden' || cs.display === 'none' || Number(cs.opacity) === 0) continue
      const r = el.getBoundingClientRect()
      if (r.width === 0 || r.height === 0) continue
      let l = r.left
      let t = r.top
      let rr = r.right
      let b = r.bottom
      for (let a = el.parentElement; a && a !== document.documentElement; a = a.parentElement) {
        const s = getComputedStyle(a)
        if (s.overflow === 'visible' && s.overflowX === 'visible' && s.overflowY === 'visible' && s.clipPath === 'none') continue
        const ar = a.getBoundingClientRect()
        l = Math.max(l, ar.left)
        t = Math.max(t, ar.top)
        rr = Math.min(rr, ar.right)
        b = Math.min(b, ar.bottom)
      }
      if (rr <= l || b <= t) continue
      if (l < -1 || t < -1 || rr > W + 1 || b > H + 1) {
        const name = el.id || el.getAttribute('data-omb-name') || `<${el.tagName.toLowerCase()}${el.classList.length ? `.${[...el.classList].join('.')}` : ''}>`
        if (!out.includes(name)) out.push(name)
      }
    }
    return out
  })
}

/** Whether a live element becomes a digit set ('number') or one image per value ('frames'). */
function modeOf(live: LiveInfo, source: DataSource): string {
  const single = live.texts.length === 1 ? plainNumber(live.texts[0]!.text) : undefined
  const autoNumber = !!single && !live.whens.length && !live.usesVar && sourceValues(source).length > 12
  return live.as ?? (autoNumber ? 'number' : 'frames')
}

function smoothFlag(v: string | null | undefined): boolean | undefined {
  if (v === 'on' || v === 'true') return true
  if (v === 'off' || v === 'false') return false
  return undefined
}

async function setValue(page: Page, live: LiveInfo, v: number, texts: Map<string, (v: number) => string>, whens: Map<string, ((v: number) => boolean) | 'else'>): Promise<void> {
  const textValues = live.texts.map((t) => [t.id, texts.get(t.id)!(v)] as const)
  const shown: Record<string, boolean> = {}
  const groups = new Map<string, boolean>()
  for (const w of live.whens) {
    const f = whens.get(w.id)!
    if (f !== 'else') {
      const ok = f(v)
      shown[w.id] = ok
      if (ok) groups.set(w.group, true)
    }
  }
  for (const w of live.whens) if (whens.get(w.id) === 'else') shown[w.id] = !groups.get(w.group)
  await page.evaluate(({ i, v, textValues, shown }) => {
    const el = document.querySelector<HTMLElement>(`[data-omb-index="${i}"]`)!
    el.setAttribute('data-v', String(v))
    el.style.setProperty('--v', String(v))
    for (const [id, text] of textValues) el.querySelector(`[data-omb-text="${id}"]`)!.textContent = text
    for (const [id, on] of Object.entries(shown)) {
      const w = el.querySelector(`[data-omb-wid="${id}"]`)!
      if (on) w.removeAttribute('data-omb-off')
      else w.setAttribute('data-omb-off', '')
    }
  }, { i: live.index, v, textValues, shown })
}

async function renderFrames(page: Page, live: LiveInfo, source: DataSource, name: string, warnings: string[], shot: (iso: boolean) => Promise<RgbaImage>, vbox?: { t: number; b: number }): Promise<Layer[]> {
  const values = live.values ? parseValues(live.values) : sourceValues(source)
  if (!values.length) throw new FaceHtmlError(`${name}: no values to draw`)
  if (values.length > MAX_FRAMES) throw new FaceHtmlError(`${name}: ${values.length} frames; the band allows ${MAX_FRAMES}. Use data-omb-values (like 0..100/10) or data-omb-as="number"`)
  const texts = new Map(live.texts.map((t) => [t.id, compileTemplate(t.text)]))
  const whens = new Map(live.whens.map((w) => [w.id, compileWhen(w.when)]))
  const frames: RgbaImage[] = []
  for (const v of values) {
    await setValue(page, live, v, texts, whens)
    frames.push(await shot(true))
  }
  const ink = union(frames.map((f) => inkBox(f)))
  if (!ink) {
    warnings.push(`${name}: draws nothing for any value; skipped`)
    return []
  }
  // In a row every item spans the row's height, so the band's vertical placement can't move it.
  if (vbox && (ink.t < vbox.t - 1 || ink.b > vbox.b + 1)) warnings.push(`${name}: draws above or below its row and gets cut`)
  const box = vbox ? { ...ink, t: vbox.t, b: vbox.b } : ink
  if (values.length > 1 && frames.every((f, i) => i === 0 || Buffer.compare(Buffer.from(f.rgba), Buffer.from(frames[0]!.rgba)) === 0)) {
    warnings.push(`${name}: looks the same for every value; is it missing {v}, data-omb-when or var(--v)?`)
  }
  // The band shows the frame of the closest lower value when a value has none (checked on a Band 10), so a frame
  // that looks exactly like the one before it adds nothing: drop it and let the earlier frame cover its values.
  const order = values.map((v, i) => i).sort((a, b) => values[a]! - values[b]!)
  const keep: number[] = []
  for (const i of order) {
    const prev = keep[keep.length - 1]
    if (prev !== undefined && Buffer.compare(Buffer.from(frames[i]!.rgba), Buffer.from(frames[prev]!.rgba)) === 0) continue
    keep.push(i)
  }
  return [{ kind: 'list', name, x: box.l, y: box.t, source, values: keep.map((i) => values[i]!), frames: keep.map((i) => crop(frames[i]!, box)), smooth: smoothFlag(live.smooth) }]
}

/** Transparent margin around each digit glyph, in pixels. */
const PAD = 1

async function renderNumber(page: Page, live: LiveInfo, source: DataSource, padTo: number | undefined, name: string, warnings: string[], shot: (iso: boolean) => Promise<RgbaImage>, vbox?: { t: number; b: number }): Promise<Layer> {
  const textId = live.texts[0]!.id
  const align: Align = (live.align as Align | null) ?? (live.textAlign === 'center' ? 'center' : live.textAlign === 'right' || live.textAlign === 'end' ? 'right' : 'left')
  if (!['left', 'right', 'center'].includes(align)) throw new FaceHtmlError(`${name}: data-omb-align must be left, right or center`)
  const digits = live.digits ? Number(live.digits) : padTo ?? source.digits
  if (!Number.isInteger(digits) || digits < 1 || digits > 9) throw new FaceHtmlError(`${name}: data-omb-digits must be 1–9`)
  const leadingZero = padTo !== undefined
  if (live.hasUnit && align !== 'left') throw new FaceHtmlError(`${name}: a data-omb-unit only works with a left-aligned number. Draw the unit as static text instead.`)

  const chars = ['0', '1', '2', '3', '4', '5', '6', '7', '8', '9', '-']
  // Render each character where the element would draw it and measure its ink relative to the centre of its own
  // advance, so transforms and alignment don't matter. All glyphs then share one box centred in a slot as wide as the
  // widest digit, like tabular figures: a narrow "1" sits in the middle of its slot instead of hugging the left edge.
  await page.evaluate(({ id }) => {
    document.querySelectorAll<HTMLElement>(`[data-omb-index="${id.split(':')[0]}"] [data-omb-unit]`).forEach((u) => { u.style.visibility = 'hidden' })
  }, { id: textId })
  const shots: { img: RgbaImage; left: number; top: number; width: number; ink: Box | null }[] = []
  for (const c of chars) {
    const rect = await page.evaluate(({ id, c }) => {
      const s = document.querySelector<HTMLElement>(`[data-omb-text="${id}"]`)!
      s.textContent = c
      const r = s.getBoundingClientRect()
      return [r.left, r.top, r.width]
    }, { id: textId, c })
    const img = await shot(true)
    shots.push({ img, left: rect[0]!, top: rect[1]!, width: rect[2]!, ink: inkBox(img) })
  }
  const mid = (s: { left: number; width: number }) => s.left + s.width / 2
  const relBoxes = shots.map((s) => s.ink && { l: s.ink.l - mid(s), t: s.ink.t - s.top, r: s.ink.r - mid(s), b: s.ink.b - s.top })
  const ink = union(relBoxes)
  if (!ink) throw new FaceHtmlError(`${name}: digits draw nothing`)
  // Each glyph sits at its own fractional x, so its ink lands up to half a pixel off the shared box once the box is
  // rounded to whole pixels. A 1px transparent margin on every side keeps the anti-aliased edges: without it the
  // outer column was cut off and the band showed a hard vertical line at the end of numbers.
  const rb = { l: ink.l - PAD, t: ink.t - PAD, r: ink.r + PAD, b: ink.b + PAD }
  const W = Math.max(...shots.slice(0, 10).map((s) => s.width))
  // Where a glyph's box starts inside its slot.
  const rel = W / 2 + rb.l
  // Anchor from the element showing a real value.
  const sample = formatNumber(sourceValue(source.name, DEFAULT_SIMULATION), digits, leadingZero)
  const span = await page.evaluate(({ id, sample }) => {
    const s = document.querySelector<HTMLElement>(`[data-omb-text="${id}"]`)!
    s.textContent = sample
    const r = s.getBoundingClientRect()
    return { left: r.left, right: r.right, top: r.top }
  }, { id: textId, sample })

  // The unit hangs off the digits' box, so it can't reach above it: a box that starts lower than the unit's ink (a
  // degree sign above the digits) grows upward instead of cutting the unit's top off.
  let unitShot: { img: RgbaImage; ink: Box } | undefined
  if (live.hasUnit) {
    await page.evaluate(({ id }) => {
      const s = document.querySelector<HTMLElement>(`[data-omb-text="${id}"]`)!
      s.style.visibility = 'hidden'
      document.querySelectorAll<HTMLElement>(`[data-omb-index="${id.split(':')[0]}"] [data-omb-unit]`).forEach((u) => { u.style.visibility = '' })
    }, { id: textId })
    const img = await shot(true)
    const uink = inkBox(img)
    if (uink) {
      unitShot = { img, ink: uink }
      rb.t = Math.min(rb.t, uink.t - PAD - span.top)
    }
    await page.evaluate(({ id }) => { document.querySelector<HTMLElement>(`[data-omb-text="${id}"]`)!.style.visibility = '' }, { id: textId })
  }

  if (vbox) {
    if (span.top + rb.t < vbox.t - 1 || span.top + rb.b > vbox.b + 1) warnings.push(`${name}: draws above or below its row and gets cut`)
    rb.t = vbox.t - span.top
    rb.b = vbox.b - span.top
  }
  const cw = Math.ceil(rb.r - rb.l)
  const ch = Math.ceil(rb.b - rb.t)
  const glyphs = shots.map((s) => {
    const l = Math.round(mid(s) + rb.l)
    const t = Math.round(s.top + rb.t)
    return crop(s.img, { l, t, r: l + cw, b: t + ch })
  })
  const spacing = Math.round(W - cw)
  if (spacing < -128 || spacing > 127) throw new FaceHtmlError(`${name}: digit spacing ${spacing} is out of range`)
  const x = align === 'left' ? span.left + rel : align === 'right' ? span.right - W + rel + cw : (span.left + span.right) / 2 + rel + (cw - W) / 2
  const y = Math.round(span.top + rb.t)
  const ax = Math.round(x)

  let unit: RgbaImage | undefined
  if (unitShot) {
    const start = ax + sample.length * (cw + spacing)
    if (unitShot.ink.l < start - 1) warnings.push(`${name}: the unit starts ${start - unitShot.ink.l}px inside the number's last digit and gets cut; add margin-left to it or use tabular digits`)
    unit = crop(unitShot.img, { l: start, t: y, r: Math.max(start + 1, unitShot.ink.r + PAD), b: Math.max(y + ch, unitShot.ink.b + PAD) })
  }
  return { kind: 'number', name, x: ax, y, source, digits, align, leadingZero, spacing, glyphs, unit, smooth: smoothFlag(live.smooth) }
}

/** Static checks on the HTML source before rendering. */
export function lintHtml(html: string, file: string): { errors: string[]; warnings: string[] } {
  const errors: string[] = []
  const warnings: string[] = []
  if (/<script\b/i.test(html)) errors.push(`${file}: scripts aren't allowed; faces are static HTML and CSS`)
  if (/\son[a-z]+\s*=/i.test(html)) errors.push(`${file}: event handler attributes (onclick=…) aren't allowed`)
  if (/(?:src|href)\s*=\s*["']?\s*(?:https?:)?\/\//i.test(html) || /url\(\s*["']?\s*(?:https?:)?\/\//i.test(html)) errors.push(`${file}: everything must come from the project folder; remote URLs (http://, https://, //) are blocked`)
  if (/@import\s*["']\s*(?:https?:)?\/\//i.test(html)) errors.push(`${file}: remote @import isn't allowed`)
  if (/<(iframe|object|embed|video|audio|canvas)\b/i.test(html)) errors.push(`${file}: <iframe>, <object>, <embed>, <video>, <audio> and <canvas> aren't supported`)
  if (!/data-omb\s*=/.test(html)) warnings.push(`${file}: nothing is marked data-omb, so nothing on it changes (no time)`)
  if (hasPlaceholder(html.replace(/<style[\s\S]*?<\/style>/gi, '')) && !/data-omb\s*=/.test(html)) warnings.push(`${file}: {…} placeholders only work inside data-omb elements`)
  return { errors, warnings }
}

/** Default value and angle ranges for hands: a 24-hour hour hand turns twice a day, like a wall clock's. */
const HAND_DEFAULTS: Record<string, { values: [number, number]; angle: [number, number] }> = {
  hour: { values: [0, 24], angle: [0, 720] },
  hour12: { values: [0, 12], angle: [0, 360] },
  minute: { values: [0, 60], angle: [0, 360] },
  second: { values: [0, 60], angle: [0, 360] },
}

function parseRange(src: string, what: string, name: string): [number, number] {
  const m = /^\s*(-?\d+(?:\.\d+)?)\s*\.\.\s*(-?\d+(?:\.\d+)?)\s*$/.exec(src)
  if (!m) throw new FaceHtmlError(`${name}: ${what}="${src}" must look like "0..360"`)
  return [Number(m[1]), Number(m[2])]
}

/**
 * An analog hand or gauge needle: the element is drawn pointing at 12 o'clock and turns about its CSS
 * transform-origin (default: its centre). The image is padded so the pivot sits at its centre.
 */
async function renderHand(page: Page, live: LiveInfo, source: DataSource, name: string, warnings: string[], shot: (iso: boolean) => Promise<RgbaImage>): Promise<Layer | null> {
  const def = HAND_DEFAULTS[source.name]
  const values = live.values ? parseRange(live.values, 'data-omb-values', name) : def?.values ?? [source.min, source.max]
  const angle = live.angle ? parseRange(live.angle, 'data-omb-angle', name) : def?.angle ?? [0, 360]
  if (live.texts.length || live.whens.length) warnings.push(`${name}: a hand is one picture that turns; its {v} text and data-omb-when children are drawn as they are`)
  const geo = await page.evaluate((i) => {
    const el = document.querySelector<HTMLElement>(`[data-omb-index="${i}"]`)!
    el.setAttribute('data-omb-transform', el.style.transform)
    el.style.transform = 'none'
    const r = el.getBoundingClientRect()
    const [ox, oy] = getComputedStyle(el).transformOrigin.split(' ').map((v) => Number.parseFloat(v))
    return { cx: r.left + (ox ?? r.width / 2), cy: r.top + (oy ?? r.height / 2) }
  }, live.index)
  const img = await shot(true)
  await page.evaluate((i) => {
    const el = document.querySelector<HTMLElement>(`[data-omb-index="${i}"]`)!
    el.style.transform = el.getAttribute('data-omb-transform') ?? ''
    el.removeAttribute('data-omb-transform')
  }, live.index)
  const ink = inkBox(img)
  if (!ink) {
    warnings.push(`${name}: draws nothing; skipped`)
    return null
  }
  const cx = Math.round(geo.cx)
  const cy = Math.round(geo.cy)
  const hx = Math.max(1, cx - ink.l, ink.r - cx)
  const hy = Math.max(1, cy - ink.t, ink.b - cy)
  const box = { l: cx - hx, t: cy - hy, r: cx + hx, b: cy + hy }
  return {
    kind: 'hand', name, x: box.l, y: box.t, source, image: crop(img, box), pivotX: hx, pivotY: hy,
    valueStart: values[0], valueEnd: values[1], angleStart: angle[0], angleEnd: angle[1], smooth: smoothFlag(live.smooth),
  }
}

/**
 * Arc and bar progress. The element is drawn twice: full (its value at the top of data-omb-values, without its
 * data-omb-track children) and empty (only the data-omb-track children, at the bottom value). The band draws the empty
 * picture and the full one over it, cut at the value: an arc turns about the element's transform-origin from the start
 * angle, a bar grows from one edge (data-omb-grow).
 */
async function renderProgress(page: Page, live: LiveInfo, source: DataSource, as: 'arc' | 'bar', name: string, warnings: string[], shot: (iso: boolean) => Promise<RgbaImage>): Promise<Layer | null> {
  const values = live.values ? parseRange(live.values, 'data-omb-values', name) : [source.min, source.max]
  if (values[0] === values[1]) throw new FaceHtmlError(`${name}: data-omb-values needs two different ends`)
  const angle = live.angle ? parseRange(live.angle, 'data-omb-angle', name) : [0, 360]
  const grow = live.grow ?? 'right'
  if (as === 'bar' && !['right', 'left', 'up', 'down'].includes(grow)) throw new FaceHtmlError(`${name}: data-omb-grow must be right, left, up or down`)
  const texts = new Map(live.texts.map((t) => [t.id, compileTemplate(t.text)]))
  const whens = new Map(live.whens.map((w) => [w.id, compileWhen(w.when)]))
  const state = async (cls: 'omb-fill' | 'omb-track', v: number) => {
    await setValue(page, live, v, texts, whens)
    await page.evaluate((c) => document.documentElement.classList.add(c), cls)
    const img = await shot(true)
    await page.evaluate((c) => document.documentElement.classList.remove(c), cls)
    return img
  }
  const full = await state('omb-fill', values[1])
  const empty = await state('omb-track', values[0])
  const fullInk = inkBox(full)
  if (!fullInk) {
    warnings.push(`${name}: draws nothing when full; skipped`)
    return null
  }
  const box = union([fullInk, inkBox(empty)])!
  const image = crop(full, box)
  const background = crop(empty, box)
  const smooth = smoothFlag(live.smooth)
  const base = { name, x: box.l, y: box.t, source, image, background, valueStart: values[0], valueEnd: values[1], smooth }
  if (as === 'bar') {
    const w = box.r - box.l
    const h = box.b - box.t
    const across = grow === 'right' || grow === 'left' ? h : w
    const line = {
      right: [0, h / 2, w, h / 2], left: [w, h / 2, 0, h / 2], down: [w / 2, 0, w / 2, h], up: [w / 2, h, w / 2, 0],
    }[grow as 'right'].map(Math.round) as [number, number, number, number]
    return { kind: 'bar', ...base, startX: line[0], startY: line[1], endX: line[2], endY: line[3], width: Math.max(1, across) }
  }
  const origin = await page.evaluate((i) => {
    const el = document.querySelector<HTMLElement>(`[data-omb-index="${i}"]`)!
    const r = el.getBoundingClientRect()
    const [ox, oy] = getComputedStyle(el).transformOrigin.split(' ').map((v) => Number.parseFloat(v))
    return { cx: r.left + (ox ?? r.width / 2), cy: r.top + (oy ?? r.height / 2) }
  }, live.index)
  const px = Math.round(origin.cx) - box.l
  const py = Math.round(origin.cy) - box.t
  // The ring's inner and outer radius, from the full picture's solid pixels.
  let rMin = Infinity
  let rMax = 0
  for (let y = 0; y < image.height; y++) {
    for (let x = 0; x < image.width; x++) {
      if (image.rgba[(y * image.width + x) * 4 + 3]! < 128) continue
      const d = Math.hypot(x + 0.5 - px, y + 0.5 - py)
      rMin = Math.min(rMin, d)
      rMax = Math.max(rMax, d)
    }
  }
  if (rMin === Infinity) { rMin = 0; rMax = Math.max(image.width, image.height) / 2 }
  return {
    kind: 'arc', ...base, pivotX: px, pivotY: py, angleStart: angle[0], angleEnd: angle[1],
    radius: Math.round((rMin + rMax) / 2), width: Math.max(1, Math.round(rMax - rMin)),
  }
}

/** The outline the band draws around a slot while the user edits the face: 2 px, rounded, white. */
/** How much the band's face editor shrinks the face (official editable faces draw a 212-wide slot's thumbnail at 134). */
const EDIT_SCALE = 134 / 212
/** The edit frame: a blue outline of the slot's shape (its border-radius), like the band's own faces. */
function slotFrame(width: number, height: number, radius: number): RgbaImage {
  const rgba = new Uint8Array(width * height * 4)
  const r = Math.min(radius, (Math.min(width, height) - 1) / 2)
  // Inside the rounded rectangle shrunk by `inset` on every side (its corner radius shrinks with it).
  const inside = (x: number, y: number, inset: number) => {
    if (x < inset || y < inset || x > width - 1 - inset || y > height - 1 - inset) return false
    const ri = Math.max(0, r - inset)
    const cx = Math.min(Math.max(x, inset + ri), width - 1 - inset - ri)
    const cy = Math.min(Math.max(y, inset + ri), height - 1 - inset - ri)
    return Math.hypot(x - cx, y - cy) <= ri + 0.5
  }
  for (let y = 0; y < height; y++) {
    for (let x = 0; x < width; x++) {
      if (inside(x, y, 0) && !inside(x, y, 3)) rgba.set([13, 133, 255, 255], (y * width + x) * 4)
    }
  }
  return { rgba, width, height }
}
