// `facekit build`: HTML project → face.face + previews decoded from it + report.json (docs/community-store.md §2).
import { createHash } from 'node:crypto'
import { mkdir, readFile, rm, writeFile } from 'node:fs/promises'
import path from 'node:path'
import type { Browser } from 'playwright-core'
import { LUA_APP_ID, packFace, packMultiStyle, type FaceDefinition, type FaceElement, type PackedFile, type StyleInput } from './format/pack.ts'
import { encodeLvglImage } from './format/lvgl.ts'
import { quantizeRgba, type RgbaImage } from './format/image.ts'
import { DEFAULT_SIMULATION } from './format/sources.ts'
import { readPng, reduceForBand, toPng, isFullScreen } from './compile/colours.ts'
import { launchBrowser, lintHtml, openFacePage, renderScreen, type Layer } from './compile/html.ts'
import { loadProject, MAX_FACE_BYTES, MAX_STYLES, randomFaceId, stylesOf, WARN_FACE_BYTES, type Project } from './project.ts'
import { decodeFaceFile, type DecodedFace } from './render/decode.ts'
import { drawElements, type DrawElement } from './render/draw.ts'
import { framesPng, renderTile, sheetPng } from './render/sheets.ts'
import { checkLuaSource, CONFIRMED_TOPICS, describeTopic, literalTopics, LUA_ROOT, runLua } from './lua/run.ts'
import { makeLuaPreview } from './lua/preview.ts'

export interface Report {
  formatVersion: 1
  id: string | null
  name: string | null
  version: string | null
  styles: string[]
  hasAod: boolean
  size: number
  sha256: string | null
  files: string[]
  warnings: string[]
  errors: string[]
}

export interface BuildOptions {
  id?: string
  out?: string
  log?: (line: string) => void
  /**
   * Build a face-mode Lua script that subscribes to dataman topics no band has confirmed (see CONFIRMED_TOPICS).
   * Off by default: a bad topic in the active face can crash the band at every boot.
   */
  allowUnconfirmedTopics?: boolean
  /** Reuse a running browser (tests, preview). */
  browser?: Browser
  /** Size savings; both are on unless set to false, and both are checked on a Band 10. */
  size?: {
    /** Embed a 106×260, 256-colour preview instead of a full-size one (saves ~80 KB per style). Default true. */
    smallPreview?: boolean
    /** Store identical images and records once across styles (file offsets shared between face records). Default true. */
    shareAcrossStyles?: boolean
  }
}

export interface BuildResult {
  ok: boolean
  outDir: string
  report: Report
  face?: Uint8Array
  decoded?: DecodedFace
}

const AOD_LIT_WARN = 0.3

interface PackedScreen { elements: FaceElement[]; images: Map<string, RgbaImage>; draw: DrawElement[] }

async function packScreen(layers: Layer[], prefix: string, luaScript?: string): Promise<PackedScreen> {
  const elements: FaceElement[] = []
  const images = new Map<string, RgbaImage>()
  const draw: DrawElement[] = []
  // Images are named by their content, so identical images and identical lists (a digit set used by two numbers,
  // say) are stored once: the packer shares lists and singles with the same names.
  const named = (image: RgbaImage): string => {
    const hash = createHash('sha256').update(`${image.width}x${image.height}:`).update(image.rgba).digest('hex').slice(0, 24)
    const name = `${prefix}${hash}`
    images.set(name, image)
    return name
  }
  const packLayer = async (layer: Layer): Promise<{ element: FaceElement; draw: DrawElement }> => {
    if (layer.kind === 'image') {
      const { image } = await reduceForBand(layer.image, isFullScreen(layer.image) ? 'full' : 'part', { smooth: layer.smooth })
      return { element: { type: 'image', x: layer.x, y: layer.y, image: named(image) }, draw: { kind: 'image', x: layer.x, y: layer.y, image } }
    }
    if (layer.kind === 'hand') {
      const { image } = await reduceForBand(layer.image, 'part', { smooth: layer.smooth })
      return {
        element: {
          type: 'pointer', x: layer.x, y: layer.y, dataSrc: layer.source.code, image: named(image), pivotX: layer.pivotX, pivotY: layer.pivotY,
          valueStart: layer.valueStart, valueEnd: layer.valueEnd, angleStart: layer.angleStart, angleEnd: layer.angleEnd,
        },
        draw: {
          kind: 'hand', x: layer.x, y: layer.y, source: layer.source.name, image, pivotX: layer.pivotX, pivotY: layer.pivotY,
          valueStart: layer.valueStart, valueEnd: layer.valueEnd, angleStart: layer.angleStart, angleEnd: layer.angleEnd,
        },
      }
    }
    if (layer.kind === 'arc' || layer.kind === 'bar') {
      const { image, smooth } = await reduceForBand(layer.image, 'part', { smooth: layer.smooth })
      const background = (await reduceForBand(layer.background, 'part', { smooth })).image
      const common = { x: layer.x, y: layer.y, valueStart: layer.valueStart, valueEnd: layer.valueEnd }
      if (layer.kind === 'arc') {
        const geo = { pivotX: layer.pivotX, pivotY: layer.pivotY, angleStart: layer.angleStart, angleEnd: layer.angleEnd }
        return {
          element: { type: 'arc', ...common, ...geo, dataSrc: layer.source.code, image: named(image), background: named(background), barRadius: layer.radius, barWidth: layer.width },
          draw: { kind: 'arc', ...common, ...geo, source: layer.source.name, image, background, radius: layer.radius, width: layer.width },
        }
      }
      const geo = { startX: layer.startX, startY: layer.startY, endX: layer.endX, endY: layer.endY }
      return {
        element: { type: 'bar', ...common, ...geo, dataSrc: layer.source.code, image: named(image), background: named(background), barWidth: layer.width },
        draw: { kind: 'bar', ...common, ...geo, source: layer.source.name, image, background, width: layer.width },
      }
    }
    if (layer.kind === 'tap') {
      // The band needs something in a group; a clear picture the size of the box costs a few bytes.
      const clear = { width: layer.width, height: layer.height, rgba: new Uint8Array(layer.width * layer.height * 4) }
      const lua = layer.app === LUA_APP_ID
      if (lua && !luaScript) throw new Error(`${layer.name}: data-omb-tap="lua" needs "lua": { "mode": "app" } in face.json`)
      const box = { x: layer.x, y: layer.y, width: layer.width, height: layer.height }
      return {
        element: { type: 'group', ...box, ...(lua ? { script: luaScript } : { tapApp: layer.app }), children: [{ type: 'image', x: 0, y: 0, image: named(clear) }] },
        draw: { kind: 'group', ...box, tapApp: layer.app, children: [{ kind: 'image', x: layer.x, y: layer.y, image: clear }] },
      }
    }
    if (layer.kind === 'slot') {
      const options = await Promise.all(layer.options.map(async (option) => {
        const parts = await Promise.all(option.layers.map(packLayer))
        const icon = (await reduceForBand(option.icon, 'part')).image
        const editFrame = (await reduceForBand(option.editFrame, 'part')).image
        const tap = option.app !== undefined ? { tapApp: option.app } : {}
        return {
          element: {
            name: option.name, icon: named(icon), editFrame: named(editFrame), ...tap,
            // The band skips a child placed left of or above its slot, so a part that pokes out by its 1px padding
            // is nudged in.
            children: parts.map((p) => ({ ...p.element, x: Math.max(0, p.element.x - layer.x), y: Math.max(0, p.element.y - layer.y) })),
          },
          draw: { name: option.name, icon, editFrame, ...tap, children: parts.map((p) => p.draw) },
        }
      }))
      const box = { x: layer.x, y: layer.y, width: layer.width, height: layer.height }
      return {
        element: { type: 'slot', ...box, options: options.map((o) => o.element) },
        draw: { kind: 'slot', ...box, options: options.map((o) => o.draw) },
      }
    }
    if (layer.kind === 'row') {
      const items = await Promise.all(layer.items.map(packLayer))
      const box = { x: layer.x, y: layer.y, width: layer.width, height: layer.height, flex: { justify: layer.justify, gap: layer.gap } }
      return {
        element: { type: 'group', ...box, children: items.map((i) => ({ ...i.element, x: 0, y: 0 })) },
        draw: { kind: 'group', ...box, children: items.map((i) => i.draw) },
      }
    }
    if (layer.kind === 'list') {
      const smooth = layer.smooth ?? (await reduceForBand(layer.frames[Math.floor(layer.frames.length / 2)]!, 'part')).smooth
      const frames = await Promise.all(layer.frames.map(async (f) => (await reduceForBand(f, isFullScreen(f) ? 'full' : 'part', { smooth })).image))
      const names = frames.map(named)
      return {
        element: { type: 'list', x: layer.x, y: layer.y, dataSrc: layer.source.code, imageList: names, imageIndexList: layer.values },
        draw: { kind: 'list', x: layer.x, y: layer.y, source: layer.source.name, values: layer.values, frames },
      }
    }
    if (layer.kind === 'animation') {
      // Every frame is kept, even one identical to the one before: each one is a beat of the timing.
      const smooth = layer.smooth ?? (await reduceForBand(layer.frames[Math.floor(layer.frames.length / 2)]!, 'part')).smooth
      const frames = await Promise.all(layer.frames.map(async (f) => (await reduceForBand(f, isFullScreen(f) ? 'full' : 'part', { smooth })).image))
      return {
        element: { type: 'animation', x: layer.x, y: layer.y, imageList: frames.map(named), animInterval: layer.intervalMs, animRepeat: layer.repeat },
        draw: { kind: 'animation', x: layer.x, y: layer.y, frames, intervalMs: layer.intervalMs, repeat: layer.repeat },
      }
    }
    const smooth = layer.smooth ?? (await reduceForBand(layer.glyphs[8]!, 'part')).smooth
    const glyphs = await Promise.all(layer.glyphs.map(async (g) => (await reduceForBand(g, 'part', { smooth })).image))
    const names = glyphs.map(named)
    const unit = layer.unit ? (await reduceForBand(layer.unit, 'part', { smooth })).image : undefined
    return {
      element: {
        type: 'number', x: layer.x, y: layer.y, dataSrc: layer.source.code, imageList: names, showCount: layer.digits,
        align: { right: 0, left: 1, center: 2 }[layer.align], spacing: layer.spacing, showZero: layer.leadingZero, ...(unit ? { image: named(unit) } : {}),
      },
      draw: { kind: 'number', x: layer.x, y: layer.y, source: layer.source.name, digits: layer.digits, align: layer.align, leadingZero: layer.leadingZero, spacing: layer.spacing, glyphs, unit },
    }
  }
  for (const layer of layers) {
    const packed = await packLayer(layer)
    elements.push(packed.element)
    draw.push(packed.draw)
  }
  return { elements, images, draw }
}

const BLANK: RgbaImage = { rgba: Uint8Array.of(0, 0, 0, 255), width: 1, height: 1 }

export async function buildProject(dir: string, options: BuildOptions = {}): Promise<BuildResult> {
  const log = options.log ?? (() => undefined)
  const outDir = path.resolve(options.out ?? path.join(dir, 'dist'))
  const report: Report = { formatVersion: 1, id: null, name: null, version: null, styles: [], hasAod: false, size: 0, sha256: null, files: [], warnings: [], errors: [] }
  await mkdir(outDir, { recursive: true })
  for (const f of ['face.face', 'sheet.png', 'frames.png', 'preview-aod.png', ...Array.from({ length: MAX_STYLES }, (_, i) => `preview-${i}.png`)]) await rm(path.join(outDir, f), { force: true })
  const finish = async (result: Omit<BuildResult, 'outDir' | 'report'>): Promise<BuildResult> => {
    report.files.sort((a, b) => order(a) - order(b))
    await writeFile(path.join(outDir, 'report.json'), `${JSON.stringify(report, null, 2)}\n`)
    return { ...result, outDir, report }
  }
  let project: Project
  try {
    project = await loadProject(dir)
  } catch (error) {
    report.errors.push((error as Error).message)
    return finish({ ok: false })
  }
  const { face } = project
  report.name = face.name
  report.version = face.version
  const styles = stylesOf(face)
  report.styles = styles.map((s) => s.name)
  report.hasAod = !!project.aod
  if (styles.length > MAX_STYLES) report.errors.push(`${styles.length} styles; at most ${MAX_STYLES}`)
  const id = options.id ?? face.id ?? randomFaceId()
  if (!/^[1-9]\d{8}$/.test(id)) report.errors.push(`ID "${id}" must be 9 digits, not starting with 0`)
  report.id = id
  if (!options.id && face.id) report.warnings.push(`Using the fixed ID ${face.id} from face.json. The band won't replace a face it already has with the same ID: delete the old copy first, or remove "id" so each build gets a fresh one.`)
  for (const file of [project.main, project.aod].filter((f): f is string => !!f)) {
    const lint = lintHtml(await readFile(file, 'utf8'), path.basename(file))
    report.errors.push(...lint.errors)
    report.warnings.push(...lint.warnings)
  }
  if (report.errors.length) return finish({ ok: false })

  // Lua: every file under lua/ is packed under _lua/ (PNGs as LVGL images, renamed .bin), the entry script first.
  let luaFiles: PackedFile[] = []
  const luaScript = face.lua ? `${LUA_ROOT}${face.lua.entry}` : undefined
  if (face.lua && project.luaFiles) {
    try {
      luaFiles = await packLuaFiles(project, report.warnings)
    } catch (error) {
      report.errors.push((error as Error).message)
      return finish({ ok: false })
    }
    for (const file of luaFiles.filter((f) => f.name.endsWith('.lua'))) {
      const check = await checkLuaSource(file.name.slice(LUA_ROOT.length), new TextDecoder().decode(file.body))
      report.errors.push(...check.errors)
      report.warnings.push(...check.warnings)
    }
    if (report.errors.length) return finish({ ok: false })
    const topics = await subscribedTopics(luaFiles, luaScript!)
    const unconfirmed = topics.filter((t) => !CONFIRMED_TOPICS.has(t))
    const list = (names: string[]) => names.slice(0, 8).map(describeTopic).join(', ') + (names.length > 8 ? ` and ${names.length - 8} more` : '')
    if (face.lua.mode === 'app') {
      if (topics.length) report.warnings.push(`lua: the script subscribes to dataman (${topics.slice(0, 8).map((t) => `"${t}"`).join(', ')}${topics.length > 8 ? '…' : ''}), but a Lua app gets no band data: on a Band 10, dataman.subscribe fails in apps with "null dataman". Use "mode": "face" for band data.`)
    } else if (unconfirmed.length) {
      if (!options.allowUnconfirmedTopics) {
        report.errors.push(`lua: the script subscribes to dataman topics no band has confirmed yet: ${list(unconfirmed)}. A bad topic in the active face can crash the band as it loads, at every boot, until it is factory reset. Use confirmed topics (os.date covers the time and date), or, to try a name, subscribe to it only after a tap so a crash reboots the band once, and build with --allow-unconfirmed-topics.`)
        return finish({ ok: false })
      }
      report.warnings.push(`lua: unconfirmed dataman topics ${list(unconfirmed)}; if one crashes the band as the face loads, it reboots at every boot until it is factory reset`)
    }
  }

  const browser = options.browser ?? await launchBrowser()
  try {
    const lua = luaFiles.length ? makeLuaPreview(browser, luaFiles, report.warnings) : undefined
    const page = await openFacePage(browser, project.dir)
    const inputs: StyleInput[] = []
    for (const [si, style] of styles.entries()) {
      log(`Rendering ${style.name}…`)
      const main = await renderScreen(page, project.dir, project.main, style.vars, styles.length > 1 ? `${style.name}/main` : 'main')
      report.warnings.push(...main.warnings)
      const normal = await packScreen(main.layers, `s${si}n`, face.lua?.mode === 'app' ? luaScript : undefined)
      if (face.lua?.mode === 'app' && !main.layers.some((l) => l.kind === 'tap' && l.app === LUA_APP_ID)) {
        throw new Error('"lua": { "mode": "app" } needs an element with data-omb-tap="lua" to start it')
      }
      if (face.lua?.mode === 'face') {
        // The script draws above the face's static art and below its live elements.
        const at = normal.elements[0]?.type === 'image' && normal.elements[0].x === 0 && normal.elements[0].y === 0 ? 1 : 0
        normal.elements.splice(at, 0, { type: 'lua', x: 0, y: 0, script: luaScript })
        const image = (await lua!.layer(luaScript!, DEFAULT_SIMULATION)) ?? undefined
        normal.draw.splice(at, 0, { kind: 'lua', x: 0, y: 0, script: luaScript!, ...(image ? { image } : {}) })
      }
      let aod: PackedScreen = { elements: [], images: new Map(), draw: [] }
      if (project.aod) {
        const screen = await renderScreen(page, project.dir, project.aod, style.vars, styles.length > 1 ? `${style.name}/aod` : 'aod')
        report.warnings.push(...screen.warnings)
        if (screen.layers.some((l) => l.kind === 'animation')) throw new Error('aod.html: the always-on screen can\'t animate; use a still picture there')
        if (si === 0 && screen.litShare > AOD_LIT_WARN) report.warnings.push(`The always-on screen lights ${(screen.litShare * 100).toFixed(0)}% of the display; keep it mostly black (under ${AOD_LIT_WARN * 100}%) to save battery and avoid burn-in`)
        aod = await packScreen(screen.layers, `s${si}a`)
      } else if (styles.length > 1 || main.layers.some((l) => l.kind === 'slot')) {
        // Every style record needs an always-on record; without aod.html it is a blank (black) screen.
        aod.images.set('blank', BLANK)
        aod.elements.push({ type: 'image', x: 0, y: 0, image: 'blank' })
      }
      const preview = (await reduceForBand(drawElements(normal.draw, DEFAULT_SIMULATION), 'preview')).image
      const definition: FaceDefinition = { name: face.name, id, previewImg: 'preview', elementsNormal: normal.elements, elementsAod: aod.elements, files: luaFiles }
      const lookup = (map: Map<string, RgbaImage>) => async (key: string) => {
        if (key === 'preview') return preview
        const img = map.get(key)
        if (!img) throw new Error(`internal: image ${key} missing`)
        return img
      }
      inputs.push({ name: style.name, definition, images: { normal: lookup(normal.images), aod: lookup(aod.images) } })
    }
    await page.close()

    log('Packing…')
    const size = options.size ?? {}
    const packExtras = {
      ...(size.smallPreview !== false ? { preview: { width: 106, height: 260, colors: 256, dither: true } } : {}),
      ...(size.shareAcrossStyles !== false ? { dedupeAcrossRecords: true } : {}),
    }
    // Several styles, or editable slots: the named-record layout, which the band needs to offer its face editor.
    const editable = inputs.some((i) => i.definition.elementsNormal.some((e) => e.type === 'slot'))
    const binary = inputs.length > 1 || editable
      ? await packMultiStyle(id, face.name, inputs, true, { order: 'interleaved', oneBasedSingles: true, indexedPreviews: true, ...packExtras })
      : await packFace(inputs[0]!.definition, inputs[0]!.images, true, packExtras)
    report.size = binary.length
    report.sha256 = createHash('sha256').update(binary).digest('hex')
    if (binary.length > MAX_FACE_BYTES) report.errors.push(`The face is ${mb(binary.length)}; the limit is ${mb(MAX_FACE_BYTES)}. Use fewer styles or frames, smaller images, or flatter colours.`)
    else if (binary.length > WARN_FACE_BYTES) report.warnings.push(`The face is ${mb(binary.length)}; aim for under ${mb(WARN_FACE_BYTES)}, because the band's face storage is small. Use data-omb-as="number" for times and counters instead of frames, fewer frames (data-omb-values with a step), and fewer styles`)
    // A face over the limit isn't written (it can't be installed or published), but its previews still are, to help trim it.
    if (report.errors.length === 0) {
      await writeFile(path.join(outDir, 'face.face'), binary)
      report.files.push('face.face')
    }

    log('Rendering previews from the built file…')
    const decoded = decodeFaceFile(binary)
    report.warnings.push(...decoded.warnings.map((w) => `built file: ${w}`))
    for (const [i] of decoded.styles.entries()) {
      await writeFile(path.join(outDir, `preview-${i}.png`), await toPng(await renderTile(decoded, i, 'normal', DEFAULT_SIMULATION, lua)))
      report.files.push(`preview-${i}.png`)
    }
    if (project.aod) {
      await writeFile(path.join(outDir, 'preview-aod.png'), await toPng(await renderTile(decoded, 0, 'aod')))
      report.files.push('preview-aod.png')
    }
    await writeFile(path.join(outDir, 'sheet.png'), await sheetPng(browser, decoded, !!project.aod, lua))
    await writeFile(path.join(outDir, 'frames.png'), await framesPng(decoded.images))
    report.files.push('sheet.png', 'frames.png')
    return finish({ ok: report.errors.length === 0, face: binary, decoded })
  } catch (error) {
    report.errors.push((error as Error).message)
    return finish({ ok: false })
  } finally {
    if (!options.browser) await browser.close()
  }
}

/** Topics the script subscribes to: from a run in the stand-in runtime (as a face), plus literal names in any .lua file. */
async function subscribedTopics(files: PackedFile[], script: string): Promise<string[]> {
  const run = await runLua(files, script, DEFAULT_SIMULATION)
  const names = new Set(run.topics)
  for (const file of files.filter((f) => f.name.endsWith('.lua'))) {
    for (const name of literalTopics(new TextDecoder().decode(file.body))) names.add(name)
  }
  return [...names]
}

const LUA_TEXT = /\.(lua|txt|json|csv)$/i

/** Reads lua/: the entry script first, PNGs encoded as LVGL images (x.png → x.bin), text files as they are. */
async function packLuaFiles(project: Project, warnings: string[]): Promise<PackedFile[]> {
  const entry = project.face.lua!.entry
  const files: PackedFile[] = []
  for (const rel of [entry, ...project.luaFiles!.filter((f) => f !== entry)]) {
    const src = path.join(project.dir, 'lua', rel)
    if (/\.png$/i.test(rel)) {
      let image = await readPng(src)
      const encoded = encodeLvglImage(image)
      if (encoded.format === 'ARGB8888') {
        // Over 256 colours: dither down to 256 rather than store 4 bytes a pixel.
        image = quantizeRgba(image, 256, true)
        warnings.push(`lua/${rel} has more than 256 colours; it was reduced to 256`)
      }
      files.push({ name: `${LUA_ROOT}${rel.replace(/\.png$/i, '.bin')}`, body: encodeLvglImage(image).bytes })
    } else if (LUA_TEXT.test(rel)) {
      files.push({ name: `${LUA_ROOT}${rel}`, body: new Uint8Array(await readFile(src)) })
    } else {
      throw new Error(`lua/${rel}: only .lua, .png, .txt, .json and .csv files can be packed`)
    }
  }
  return files
}

const mb = (n: number) => `${(n / 1024 / 1024).toFixed(2)} MB`

function order(file: string): number {
  if (file === 'face.face') return 0
  const m = /^preview-(\d+)\.png$/.exec(file)
  if (m) return 1 + Number(m[1])
  return { 'preview-aod.png': 20, 'sheet.png': 21, 'frames.png': 22 }[file] ?? 30
}

