// `facekit build`: HTML project → one face file per target + previews decoded from it + report.json
// (docs/community-store.md §2).
import { createHash } from 'node:crypto'
import { lstat, mkdir, readFile, realpath, rm, writeFile } from 'node:fs/promises'
import path from 'node:path'
import type { Browser } from 'playwright-core'
import { LUA_APP_ID, packFace, packMultiStyle, type FaceDefinition, type FaceElement, type PackedFile, type StyleInput } from './format/pack.ts'
import { encodeLvglImage } from './format/lvgl.ts'
import { quantizeRgba, type RgbaImage } from './format/image.ts'
import { DEFAULT_SIMULATION } from './format/sources.ts'
import { readPng, reduceForBand, toPng, isFullScreen } from './compile/colours.ts'
import { fitLayers, partsOffScreen } from './compile/fit.ts'
import { DESIGN_PAGE, launchBrowser, lintHtml, openFacePage, renderScreen, type Layer, type Screen } from './compile/html.ts'
import { exists, loadProject, MAX_FACE_BYTES, MAX_STYLES, randomFaceId, stylesOf, targetsOf, WARN_FACE_BYTES, type Project } from './project.ts'
import { decodeFaceFile, type DecodedFace } from './render/decode.ts'
import { drawElements, type DrawElement } from './render/draw.ts'
import { framesPng, renderTile, sheetPng } from './render/sheets.ts'
import { checkLuaSource, CONFIRMED_TOPICS, describeTopic, LUA_ROOT, runLua } from './lua/run.ts'
import { makeLuaPreview, type LuaPreview } from './lua/preview.ts'
import { DEFAULT_TARGET_ID, DESIGN_SCREEN, fitTransform, TARGETS, targetById, type ScreenGeometry, type Target } from './targets.ts'

/** One target's result in report.json. */
export interface TargetReport {
  id: string
  /** Whether `<target>/face.face` was written. */
  ok: boolean
  errors: string[]
  warnings: string[]
  size: number
  sha256: string | null
}

export interface Report {
  formatVersion: 2
  id: string | null
  name: string | null
  version: string | null
  styles: string[]
  hasAod: boolean
  /** Size and SHA-256 of the first target that built (in `targets` order). */
  size: number
  sha256: string | null
  /** Every file written, relative to the output folder: `<target>/face.face`, `<target>/preview-0.png`, … */
  files: string[]
  /** Problems with the project, plus every target's own (prefixed "<target>: " when there are several targets). */
  warnings: string[]
  errors: string[]
  targets: TargetReport[]
}

export interface BuildOptions {
  id?: string
  out?: string
  log?: (line: string) => void
  /** Build only this target (it must be one of face.json "targets"). Default: every target. */
  target?: string
  /**
   * Build a face-mode Lua script that subscribes to dataman topics no band has confirmed (see CONFIRMED_TOPICS), to try
   * them on a band. Only topics written out in quotes are let through: code whose topics Facekit can't read still
   * fails, and the stand-in run still refuses any other topic. Off by default: a bad topic in the active face can crash
   * the band at every boot.
   */
  allowUnconfirmedTopics?: boolean
  /** Reuse a running browser (tests, preview). */
  browser?: Browser
  /** The largest face file to write, in bytes. Default MAX_FACE_BYTES (lowered in tests). */
  maxFaceBytes?: number
  /** Size savings; both are on unless set to false, and both are checked on a Band 10. */
  size?: {
    /** Embed the target's small 256-colour preview (106×260 on the Band 10) instead of a full-screen one. Default true. */
    smallPreview?: boolean
    /** Store identical images and records once across styles (file offsets shared between face records). Default true. */
    shareAcrossStyles?: boolean
  }
}

export interface TargetResult {
  id: string
  ok: boolean
  /** `<out>/<target>`. */
  outDir: string
  face?: Uint8Array
  decoded?: DecodedFace
}

export interface BuildResult {
  /** At least one target built. */
  ok: boolean
  outDir: string
  report: Report
  /** The first target that built (see `targets` for the others). */
  face?: Uint8Array
  decoded?: DecodedFace
  targets: TargetResult[]
}

/** Files a build writes into each target's folder (and, before targets, into the output folder itself). */
const OUTPUT_FILES = ['face.face', 'sheet.png', 'frames.png', 'preview-aod.png', ...Array.from({ length: MAX_STYLES }, (_, i) => `preview-${i}.png`)]

const AOD_LIT_WARN = 0.3

interface PackedScreen { elements: FaceElement[]; images: Map<string, RgbaImage>; draw: DrawElement[] }

async function packScreen(layers: Layer[], prefix: string, screen: ScreenGeometry, luaScript?: string): Promise<PackedScreen> {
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
      const { image } = await reduceForBand(layer.image, isFullScreen(layer.image, screen) ? 'full' : 'part', { smooth: layer.smooth, screen })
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
      const frames = await Promise.all(layer.frames.map(async (f) => (await reduceForBand(f, isFullScreen(f, screen) ? 'full' : 'part', { smooth, screen })).image))
      const names = frames.map(named)
      return {
        element: { type: 'list', x: layer.x, y: layer.y, dataSrc: layer.source.code, imageList: names, imageIndexList: layer.values },
        draw: { kind: 'list', x: layer.x, y: layer.y, source: layer.source.name, values: layer.values, frames },
      }
    }
    if (layer.kind === 'animation') {
      // Every frame is kept, even one identical to the one before: each one is a beat of the timing.
      const smooth = layer.smooth ?? (await reduceForBand(layer.frames[Math.floor(layer.frames.length / 2)]!, 'part')).smooth
      const frames = await Promise.all(layer.frames.map(async (f) => (await reduceForBand(f, isFullScreen(f, screen) ? 'full' : 'part', { smooth, screen })).image))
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

/** One style rendered from the HTML: its layers for the normal and always-on screens. */
interface RenderedStyle {
  name: string
  main: Screen
  aod?: Screen
}

/** What a target needs from the shared part of the build. */
interface BuildContext {
  project: Project
  id: string
  outDir: string
  browser: Browser
  options: BuildOptions
  luaFiles: PackedFile[]
  luaScript?: string
  lua?: LuaPreview
  /** Runtime errors from the script's preview runs. */
  luaErrors?: string[]
  /** Several targets: name the target in sheet titles and prefix its messages in the report. */
  several: boolean
}

export async function buildProject(dir: string, options: BuildOptions = {}): Promise<BuildResult> {
  const log = options.log ?? (() => undefined)
  const outDir = path.resolve(options.out ?? path.join(dir, 'dist'))
  const report: Report = {
    formatVersion: 2, id: null, name: null, version: null, styles: [], hasAod: false, size: 0, sha256: null, files: [], warnings: [], errors: [], targets: [],
  }
  const results: TargetResult[] = []
  // A build deletes and writes files in the output folder and its target folders, so none of them may lead somewhere
  // else by way of a link: the default dist/ stays inside the project, and each target folder inside the output
  // folder. An output folder the caller picks may be anywhere. With nowhere safe to write a report, a bad output
  // folder throws.
  if (options.out === undefined && await leadsOutside(outDir, path.resolve(dir))) {
    throw new Error(`${path.basename(outDir)} is a link to somewhere outside the project folder, and a build deletes and writes files in it; remove the link, or pick an output folder (--out)`)
  }
  await mkdir(outDir, { recursive: true })
  const known = TARGETS.find((t) => t.id === options.target)
  const linked: string[] = []
  for (const t of options.target !== undefined ? (known ? [known] : []) : TARGETS) {
    if (await leadsOutside(path.join(outDir, t.id), outDir)) linked.push(t.id)
  }
  // Outputs of builds from before targets (the face file sat in the output folder itself) would only mislead, and so
  // would the last build's report if this one stopped before writing its own.
  for (const f of [...OUTPUT_FILES, 'report.json']) await rm(path.join(outDir, f), { force: true })
  const finish = async (): Promise<BuildResult> => {
    const several = report.targets.length > 1
    for (const t of report.targets) {
      report.warnings.push(...t.warnings.filter((w) => !shared.has(w)).map((w) => (several ? `${t.id}: ${w}` : w)))
      report.errors.push(...t.errors.filter((e) => !shared.has(e)).map((e) => (several ? `${t.id}: ${e}` : e)))
    }
    const first = report.targets.find((t) => t.ok)
    report.size = first?.size ?? 0
    report.sha256 = first?.sha256 ?? null
    const rank = (f: string) => {
      const [target, file] = f.includes('/') ? f.split('/') as [string, string] : ['', f]
      return report.targets.findIndex((t) => t.id === target) * 100 + order(file)
    }
    report.files.sort((a, b) => rank(a) - rank(b))
    await writeFile(path.join(outDir, 'report.json'), `${JSON.stringify(report, null, 2)}\n`)
    const built = results.find((r) => r.ok)
    return { ok: !!built, outDir, report, face: built?.face, decoded: built?.decoded, targets: results }
  }
  /** Messages that every target shares (from the project or the shared render): listed once at the top. */
  const shared = new Set<string>()
  const addShared = (list: 'warnings' | 'errors', messages: string[]) => {
    for (const m of messages) {
      if (shared.has(m)) continue
      shared.add(m)
      report[list].push(m)
    }
  }

  if (linked.length) {
    for (const id of linked) report.errors.push(`${path.join(outDir, id)} is a link to somewhere outside the output folder, and a build deletes and writes files in it; remove the link`)
    return finish()
  }

  try {
    return await buildInto(dir, outDir, options, log, report, results, addShared, finish)
  } catch (error) {
    // Anything that throws on the way (an unreadable file, a failed run) still ends in a report that says so, and no
    // face file is left that the report doesn't vouch for.
    const message = (error as Error).message
    for (const t of report.targets) {
      t.errors.push(message)
      if (t.ok) await rm(path.join(outDir, t.id, 'face.face'), { force: true })
      Object.assign(t, { ok: false, size: 0, sha256: null })
    }
    for (const r of results) r.ok = false
    report.files = report.files.filter((f) => !f.endsWith('face.face'))
    addShared('errors', [message])
    return finish()
  }
}

/**
 * Whether `p` leads somewhere outside the folder `root` by way of a link (a broken link counts). A path that doesn't
 * exist yet doesn't: the build makes it a real folder.
 */
async function leadsOutside(p: string, root: string): Promise<boolean> {
  try {
    await lstat(p)
  } catch {
    return false
  }
  let real: string
  try {
    real = await realpath(p)
  } catch {
    return true
  }
  return !real.startsWith((await realpath(root)) + path.sep)
}

async function buildInto(
  dir: string, outDir: string, options: BuildOptions, log: (line: string) => void, report: Report, results: TargetResult[],
  addShared: (list: 'warnings' | 'errors', messages: string[]) => void, finish: () => Promise<BuildResult>,
): Promise<BuildResult> {
  // Each target's folder starts empty (of build outputs), so a failed build leaves nothing stale behind, even when it
  // fails before it knows its targets. Building one target leaves the others' outputs alone.
  const known = TARGETS.find((t) => t.id === options.target)
  for (const t of options.target !== undefined ? (known ? [known] : []) : TARGETS) {
    for (const f of OUTPUT_FILES) await rm(path.join(outDir, t.id, f), { force: true })
  }

  let project: Project
  try {
    project = await loadProject(dir)
  } catch (error) {
    report.errors.push((error as Error).message)
    return finish()
  }
  const { face } = project
  report.name = face.name
  report.version = face.version
  const styles = stylesOf(face)
  report.styles = styles.map((s) => s.name)
  report.hasAod = !!project.aod
  const listed = targetsOf(face)
  if (options.target !== undefined && !listed.includes(options.target)) {
    report.errors.push(TARGETS.some((t) => t.id === options.target)
      ? `face.json "targets" doesn't list ${options.target}; add it to build for ${targetById(options.target).devices.join(', ')}`
      : `Unknown target "${options.target}". Known: ${TARGETS.map((t) => t.id).join(', ')}`)
    return finish()
  }
  const targets = (options.target !== undefined ? [options.target] : listed).map(targetById)
  const reports = new Map(targets.map((t) => [t.id, { id: t.id, ok: false, errors: [] as string[], warnings: [] as string[], size: 0, sha256: null as string | null }]))
  report.targets = [...reports.values()]
  const failAll = (message: string) => { for (const t of reports.values()) t.errors.push(message); addShared('errors', [message]) }

  if (styles.length > MAX_STYLES) failAll(`${styles.length} styles; at most ${MAX_STYLES}`)
  const id = options.id ?? face.id ?? randomFaceId()
  if (!/^[1-9]\d{8}$/.test(id)) failAll(`ID "${id}" must be 9 digits, not starting with 0`)
  report.id = id
  const projectWarnings: string[] = []
  if (!options.id && face.id) projectWarnings.push(`Using the fixed ID ${face.id} from face.json. The band won't replace a face it already has with the same ID: delete the old copy first, or remove "id" so each build gets a fresh one.`)
  for (const file of [project.main, project.aod].filter((f): f is string => !!f)) {
    const lint = lintHtml(await readFile(file, 'utf8'), path.basename(file))
    for (const e of lint.errors) failAll(e)
    projectWarnings.push(...lint.warnings)
  }
  const sharedWarnings = (messages: string[]) => {
    addShared('warnings', messages)
    for (const t of reports.values()) t.warnings.push(...messages)
  }
  sharedWarnings(projectWarnings)
  if (report.errors.length) return finish()

  // Lua: every file under lua/ is packed under _lua/ (PNGs as LVGL images, renamed .bin), the entry script first.
  let luaFiles: PackedFile[] = []
  let luaTopics: Set<string> | undefined
  const luaScript = face.lua ? `${LUA_ROOT}${face.lua.entry}` : undefined
  if (face.lua && project.luaFiles) {
    const luaWarnings: string[] = []
    try {
      luaFiles = await packLuaFiles(project, luaWarnings)
    } catch (error) {
      failAll((error as Error).message)
      return finish()
    }
    // Every .lua file is read in full (src/lua/topics.ts), so code that never runs in the stand-in counts too.
    const topics: string[] = []
    const problems: string[] = []
    for (const file of luaFiles.filter((f) => f.name.endsWith('.lua'))) {
      const check = await checkLuaSource(file.name.slice(LUA_ROOT.length), new TextDecoder().decode(file.body))
      for (const e of check.errors) failAll(e)
      luaWarnings.push(...check.warnings)
      for (const t of check.topics) if (!topics.includes(t.name)) topics.push(t.name)
      problems.push(...check.problems)
    }
    sharedWarnings(luaWarnings)
    if (report.errors.length) return finish()
    const unconfirmed = topics.filter((t) => !CONFIRMED_TOPICS.has(t))
    const list = (names: string[]) => names.slice(0, 8).map(describeTopic).join(', ') + (names.length > 8 ? ` and ${names.length - 8} more` : '')
    const lines = (texts: string[]) => texts.slice(0, 5).map((p) => `lua/${p}`).join('; ') + (texts.length > 5 ? ` and ${texts.length - 5} more` : '')
    if (face.lua.mode === 'face') {
      // No option lets these through: a subscription Facekit can't read could name any topic.
      if (problems.length) failAll(`lua: Facekit can't tell which dataman topics the script subscribes to: ${lines(problems)}. A bad topic in the active face can crash the band as it loads, at every boot, until it is factory reset, so every subscription must name a topic in quotes, like dataman.subscribe("timeSecond", obj, cb), with dataman set once by local dataman = require("dataman").`)
      if (unconfirmed.length && !options.allowUnconfirmedTopics) failAll(`lua: the script subscribes to dataman topics no band has confirmed yet: ${list(unconfirmed)}. A bad topic in the active face can crash the band as it loads, at every boot, until it is factory reset. Use confirmed topics (os.date covers the time and date), or, to try a name, subscribe to it only after a tap so a crash reboots the band once, and build with --allow-unconfirmed-topics.`)
      if (report.errors.length) return finish()
      if (unconfirmed.length) sharedWarnings([`lua: unconfirmed dataman topics ${list(unconfirmed)}; if one crashes the band as the face loads, it reboots at every boot until it is factory reset`])
    }
    // The stand-in run: the script must load and settle without an error, within its limits, and may subscribe only to
    // confirmed topics (and, when allowed, the unconfirmed ones written out above), whatever code reaches the call.
    luaTopics = new Set([...CONFIRMED_TOPICS, ...(options.allowUnconfirmedTopics ? unconfirmed : [])])
    const run = await runLua(luaFiles, luaScript!, DEFAULT_SIMULATION, face.lua.mode, { allowedTopics: luaTopics })
    // An empty message is still an error (run.ts fills one in; this makes sure).
    if (run.error != null) {
      failAll(`lua: ${run.error.trim() || 'the script stopped with an error that has no message'}. The script must load and run its first second without an error and within its limits; on the band it would stop or hang there.`)
      return finish()
    }
    const seen = [...new Set([...topics, ...run.topics])]
    if (face.lua.mode === 'app' && seen.length) sharedWarnings([`lua: the script subscribes to dataman (${seen.slice(0, 8).map((t) => `"${t}"`).join(', ')}${seen.length > 8 ? '…' : ''}), but a Lua app gets no band data: on a Band 10, dataman.subscribe fails in apps with "null dataman". Use "mode": "face" for band data.`])
  }

  // Targets that can't take this face fail on their own; the others still build.
  const buildable = targets.filter((t) => {
    const r = reports.get(t.id)!
    if (face.lua && !t.lua) r.errors.push(`Lua faces build only for ${TARGETS.filter((x) => x.lua).map((x) => x.id).join(', ')}; ${t.id} (${t.devices.join(', ')}) can't run the script`)
    else if (t.kind === 'watch' && !face.responsive) r.errors.push(`${t.id} is a watch screen, where a scaled ${DESIGN_SCREEN.width}×${DESIGN_SCREEN.height} layout would fill under half the width. Set "responsive": true in face.json and lay the face out for this screen (see "Targets" in the README)`)
    return r.errors.length === 0
  })
  if (!buildable.length) return finish()

  let browser: Browser
  try {
    browser = options.browser ?? await launchBrowser()
  } catch (error) {
    failAll((error as Error).message)
    return finish()
  }
  const ctx: BuildContext = { project, id, outDir, browser, options, luaFiles, luaScript, several: targets.length > 1 }
  try {
    // What the script does in its previews (notes from the stand-in runtime): reported once the targets are built,
    // since the previews run while they build. A runtime error in any preview fails the target (see buildTarget).
    const previewWarnings: string[] = []
    ctx.luaErrors = []
    ctx.lua = luaFiles.length ? makeLuaPreview(browser, luaFiles, previewWarnings, { errors: ctx.luaErrors, allowedTopics: luaTopics }) : undefined
    if (face.responsive) {
      // Each target renders the HTML at its own size.
      for (const target of buildable) {
        const r = reports.get(target.id)!
        log(`${ctx.several ? `[${target.id}] ` : ''}Rendering at ${target.width}×${target.height}…`)
        let rendered: RenderedStyle[]
        try {
          rendered = await renderStyles(ctx, { ...target }, true, log)
        } catch (error) {
          r.errors.push((error as Error).message)
          continue
        }
        for (const s of rendered) r.warnings.push(...s.main.warnings, ...(s.aod?.warnings ?? []))
        results.push(await buildTarget(ctx, target, rendered, false, r, log))
      }
    } else {
      // One render at 212×520, scaled to fit every other target.
      let rendered: RenderedStyle[]
      try {
        rendered = await renderStyles(ctx, DESIGN_PAGE, false, log)
      } catch (error) {
        for (const t of buildable) reports.get(t.id)!.errors.push((error as Error).message)
        addShared('errors', [(error as Error).message])
        return finish()
      }
      sharedWarnings(rendered.flatMap((s) => [...s.main.warnings, ...(s.aod?.warnings ?? [])]).filter((w, i, all) => all.indexOf(w) === i))
      for (const target of buildable) results.push(await buildTarget(ctx, target, rendered, target.id !== DEFAULT_TARGET_ID, reports.get(target.id)!, log))
    }
    for (const r of results) reports.get(r.id)!.warnings.push(...previewWarnings)
    for (const r of results) for (const f of await targetFiles(r.outDir)) report.files.push(`${r.id}/${f}`)
    return finish()
  } finally {
    if (!options.browser) await browser.close()
  }
}

/** Renders every style's main.html (and aod.html) on `screen`. Throws on errors in the HTML. */
async function renderStyles(ctx: BuildContext, screen: typeof DESIGN_PAGE, responsive: boolean, log: (line: string) => void): Promise<RenderedStyle[]> {
  const { project } = ctx
  const styles = stylesOf(project.face)
  const page = await openFacePage(ctx.browser, project.dir, screen)
  try {
    const out: RenderedStyle[] = []
    for (const [si, style] of styles.entries()) {
      log(`Rendering ${style.name}…`)
      const renderOptions = { screen, checkEdges: responsive }
      const main = await renderScreen(page, project.dir, project.main, style.vars, styles.length > 1 ? `${style.name}/main` : 'main', renderOptions)
      if (project.face.lua?.mode === 'app' && !main.layers.some((l) => l.kind === 'tap' && l.app === LUA_APP_ID)) {
        throw new Error('"lua": { "mode": "app" } needs an element with data-omb-tap="lua" to start it')
      }
      let aod: Screen | undefined
      if (project.aod) {
        aod = await renderScreen(page, project.dir, project.aod, style.vars, styles.length > 1 ? `${style.name}/aod` : 'aod', renderOptions)
        if (aod.layers.some((l) => l.kind === 'animation')) throw new Error('aod.html: the always-on screen can\'t animate; use a still picture there')
        if (si === 0 && aod.litShare > AOD_LIT_WARN) aod.warnings.push(`The always-on screen lights ${(aod.litShare * 100).toFixed(0)}% of the display; keep it mostly black (under ${AOD_LIT_WARN * 100}%) to save battery and avoid burn-in`)
      }
      out.push({ name: style.name, main, ...(aod ? { aod } : {}) })
    }
    return out
  } finally {
    await page.close()
  }
}

/** Packs one target from the rendered styles (scaled to fit when `fit`), then decodes it for its previews. */
async function buildTarget(ctx: BuildContext, target: Target, rendered: RenderedStyle[], fit: boolean, r: TargetReport, log: (line: string) => void): Promise<TargetResult> {
  const { project, id } = ctx
  const { face } = project
  const outDir = path.join(ctx.outDir, target.id)
  const tag = ctx.several ? `[${target.id}] ` : ''
  try {
    await mkdir(outDir, { recursive: true })
    if (fit) {
      const { scale, dx } = fitTransform(DESIGN_SCREEN, target)
      const w = Math.round(DESIGN_SCREEN.width * scale)
      if (dx >= target.width * 0.1) r.warnings.push(`The ${DESIGN_SCREEN.width}×${DESIGN_SCREEN.height} layout is scaled to ${w}×${Math.round(DESIGN_SCREEN.height * scale)} and centred, leaving ${Math.round(dx)} px of black on each side. Set "responsive": true in face.json to lay the face out for the whole ${target.width}×${target.height} screen`)
    }
    const inputs: StyleInput[] = []
    // Parts that reach into another screen's corners. On the 212×520 screen itself the render already warns about
    // anything past its edge, as it always has.
    const checkCorners = target.width !== DESIGN_SCREEN.width || target.height !== DESIGN_SCREEN.height
    const offScreen = new Set<string>()
    for (const [si, style] of rendered.entries()) {
      const layersFor = async (screen: Screen) => (fit ? fitLayers(screen.layers, DESIGN_SCREEN, target) : screen.layers)
      const mainLayers = await layersFor(style.main)
      if (checkCorners) for (const name of partsOffScreen(mainLayers, target)) offScreen.add(name)
      const normal = await packScreen(mainLayers, `s${si}n`, target, face.lua?.mode === 'app' ? ctx.luaScript : undefined)
      if (face.lua?.mode === 'face') {
        // The script draws above the face's static art and below its live elements.
        const at = normal.elements[0]?.type === 'image' && normal.elements[0].x === 0 && normal.elements[0].y === 0 ? 1 : 0
        normal.elements.splice(at, 0, { type: 'lua', x: 0, y: 0, script: ctx.luaScript })
        const image = (await ctx.lua!.layer(ctx.luaScript!, DEFAULT_SIMULATION)) ?? undefined
        normal.draw.splice(at, 0, { kind: 'lua', x: 0, y: 0, script: ctx.luaScript!, ...(image ? { image } : {}) })
      }
      let aod: PackedScreen = { elements: [], images: new Map(), draw: [] }
      if (style.aod) {
        const aodLayers = await layersFor(style.aod)
        if (checkCorners) for (const name of partsOffScreen(aodLayers, target)) offScreen.add(name)
        aod = await packScreen(aodLayers, `s${si}a`, target)
      } else if (target.records === 'band10' && (rendered.length > 1 || mainLayers.some((l) => l.kind === 'slot'))) {
        // On the Band 10 every style record needs an always-on record; without aod.html it is a blank (black) screen.
        // The other targets' own faces leave the always-on record out instead.
        aod.images.set('blank', BLANK)
        aod.elements.push({ type: 'image', x: 0, y: 0, image: 'blank' })
      }
      const preview = (await reduceForBand(drawElements(normal.draw, DEFAULT_SIMULATION, target), 'preview', { screen: target })).image
      const definition: FaceDefinition = { name: face.name, id, previewImg: 'preview', elementsNormal: normal.elements, elementsAod: aod.elements, files: ctx.luaFiles }
      const lookup = (map: Map<string, RgbaImage>) => async (key: string) => {
        if (key === 'preview') return preview
        const img = map.get(key)
        if (!img) throw new Error(`internal: image ${key} missing`)
        return img
      }
      inputs.push({ name: style.name, definition, images: { normal: lookup(normal.images), aod: lookup(aod.images) } })
    }
    if (offScreen.size) {
      const names = [...offScreen]
      r.warnings.push(`${names.slice(0, 5).join(', ')}${names.length > 5 ? ` and ${names.length - 5} more` : ''} draw${names.length === 1 ? 's' : ''} outside the ${target.width}×${target.height} screen or into its rounded corners, where ${target.devices.length > 1 ? 'these devices cut' : 'the device cuts'} ${names.length === 1 ? 'it' : 'them'} off`)
    }

    log(`${tag}Packing…`)
    const size = ctx.options.size ?? {}
    const packExtras = {
      ...(size.smallPreview !== false ? { preview: { width: target.preview.width, height: target.preview.height, colors: 256, dither: true } } : {}),
      ...(size.shareAcrossStyles !== false ? { dedupeAcrossRecords: true } : {}),
      ...(target.paletteOnly ? { image: { paletteOnly: true } } : {}),
    }
    let binary: Uint8Array
    if (target.records === 'named') {
      // Every face in named records, as the device's own faces are.
      binary = await packMultiStyle(id, face.name, inputs, true, { order: 'interleaved', oneBasedSingles: true, indexedPreviews: true, records: 'device', ...packExtras })
    } else {
      // Several styles, or editable slots: the named-record layout, which the band needs to offer its face editor.
      const editable = inputs.some((i) => i.definition.elementsNormal.some((e) => e.type === 'slot'))
      binary = inputs.length > 1 || editable
        ? await packMultiStyle(id, face.name, inputs, true, { order: 'interleaved', oneBasedSingles: true, indexedPreviews: true, ...packExtras })
        : await packFace(inputs[0]!.definition, inputs[0]!.images, true, packExtras)
    }
    const maxBytes = ctx.options.maxFaceBytes ?? MAX_FACE_BYTES
    if (binary.length > maxBytes) r.errors.push(`The face is ${mb(binary.length)}; the limit is ${mb(maxBytes)}. Use fewer styles or frames, smaller images, or flatter colours.`)
    else if (binary.length > WARN_FACE_BYTES) r.warnings.push(`The face is ${mb(binary.length)}; aim for under ${mb(WARN_FACE_BYTES)}, because the band's face storage is small. Use data-omb-as="number" for times and counters instead of frames, fewer frames (data-omb-values with a step), and fewer styles`)

    log(`${tag}Rendering previews from the built file…`)
    const decoded = decodeFaceFile(binary)
    r.warnings.push(...decoded.warnings.map((w) => `built file: ${w}`))
    for (const [i] of decoded.styles.entries()) {
      await writeFile(path.join(outDir, `preview-${i}.png`), await toPng(await renderTile(decoded, i, 'normal', DEFAULT_SIMULATION, ctx.lua, target)))
    }
    if (project.aod) await writeFile(path.join(outDir, 'preview-aod.png'), await toPng(await renderTile(decoded, 0, 'aod', DEFAULT_SIMULATION, undefined, target)))
    const title = ctx.several || target.id !== DEFAULT_TARGET_ID ? `${target.id} (${target.devices.join(', ')})` : ''
    await writeFile(path.join(outDir, 'sheet.png'), await sheetPng(ctx.browser, decoded, !!project.aod, ctx.lua, target, title))
    await writeFile(path.join(outDir, 'frames.png'), await framesPng(decoded.images))
    // The face file goes last, once everything else has worked: report.json's ok, size and sha256 describe it, and a
    // face over the limit isn't written at all (it can't be installed or published), though its previews are, to
    // help trim it.
    for (const e of ctx.luaErrors ?? []) if (!r.errors.includes(e)) r.errors.push(e)
    if (r.errors.length === 0) {
      await writeFile(path.join(outDir, 'face.face'), binary)
      r.size = binary.length
      r.sha256 = createHash('sha256').update(binary).digest('hex')
      r.ok = true
    }
    return { id: target.id, ok: r.ok, outDir, face: binary, decoded }
  } catch (error) {
    r.errors.push((error as Error).message)
    r.ok = false
    r.size = 0
    r.sha256 = null
    await rm(path.join(outDir, 'face.face'), { force: true })
    return { id: target.id, ok: false, outDir }
  }
}

/** The build outputs present in a target's folder. */
async function targetFiles(dir: string): Promise<string[]> {
  const out: string[] = []
  for (const f of OUTPUT_FILES) if (await exists(path.join(dir, f))) out.push(f)
  return out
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

