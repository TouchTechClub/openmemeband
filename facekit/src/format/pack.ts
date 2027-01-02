// Writes Band 10 face files. Layout: docs/protocol/spec-face-rpk-formats.md §1 (single style) and §1.6 (multi-style).
import { createHash } from 'node:crypto'
import { DEFINITION_SIZE, FACE_HEADER_SIZE, MAIN_HEADER_SIZE, NAMED_FACE_BLOCK_SIZE, STEP_HISTORY_ID, SYSTEM_SLOT_SIZE, SYSTEM_SLOT_TYPE, inspectFace } from './binary.ts'
import { writeFixedString, writeI32LE, writeU16LE, writeU24LE, writeU32LE } from './bytes.ts'
import {
  cropTransparentBorder,
  cropTransparentBorderList,
  encodeRgbaBlock,
  encodeRgbaList,
  quantizeRgba,
  resizeRgba,
  type EncodeImageOptions,
  type RgbaImage,
} from './image.ts'

/** Resolves an image key to RGBA pixels. */
export type ImageLoader = (name: string) => Promise<RgbaImage>

export interface PreviewOptions {
  /** Target preview width (e.g. 106 or 141). Omit to keep the input width (212). */
  width?: number
  /** Target preview height (e.g. 260 or 346). Omit to keep the input height (520). */
  height?: number
  /** Maximum palette colours for the preview (2–256). When resized without setting colors, defaults to 256. */
  colors?: number
  /** Apply Floyd–Steinberg dithering when re-quantising the preview (default: false). */
  dither?: boolean
}

export interface PackOptions {
  /** Per-image encoding options. */
  image?: EncodeImageOptions
  /** Deduplicate byte-identical single images and image lists within each face record (default: true). */
  dedupeWithinFace?: boolean
  /** Crop fully transparent borders of standalone single images and non-number image lists, adjusting element x/y (default: true). */
  cropTransparent?: boolean
  /**
   * Share byte-identical image/list/preview blocks and identical face records across face records via absolute file offsets.
   * Default false here; `facekit build` turns it on. Checked on a Band 10 (multi-style faces, 2026-12).
   */
  dedupeAcrossRecords?: boolean
  /** Optional preview resizing / colour reduction. Default leaves previews unchanged (212×520). */
  preview?: PreviewOptions
}

export interface FaceDefinition {
  name: string
  id: string
  previewImg: string
  elementsNormal: FaceElement[]
  elementsAod: FaceElement[]
  /** Files packed with the normal face (type 5): Lua scripts, their LVGL images and seed data. The band unpacks them
   * next to each other, so a script finds the others at SCRIPT_PATH .. name. */
  files?: PackedFile[]
}

/** A file packed into the face: `name` is its path relative to the face root (e.g. "_lua/main.lua"). */
export interface PackedFile {
  name: string
  body: Uint8Array
}

export interface FaceElement {
  type: 'image' | 'animation' | 'number' | 'list' | 'pointer' | 'arc' | 'bar' | 'group' | 'slot' | 'lua'
  x: number
  y: number
  image?: string
  imageList?: string[]
  imageIndexList?: number[]
  dataSrc?: string
  showCount?: number
  align?: number
  spacing?: number
  showZero?: boolean
  animInterval?: number
  animRepeat?: number
  /** Pointer (analog hand): rotation centre inside `image`, in pixels. */
  pivotX?: number
  pivotY?: number
  /** Pointer: the value range mapped onto the angle range (degrees, 0 = 12 o'clock, clockwise). */
  valueStart?: number
  valueEnd?: number
  angleStart?: number
  angleEnd?: number
  /** Arc and bar progress: the empty-state image drawn under `image` (the full-state image the band clips to the value). */
  background?: string
  /** Arc and bar progress: bar thickness in pixels. */
  barWidth?: number
  /** Arc progress: radius of the bar's centre line, around (pivotX, pivotY). */
  barRadius?: number
  /** Bar progress: the line the bar grows along, inside the image (from start towards end). */
  startX?: number
  startY?: number
  endX?: number
  endY?: number
  /** Group: its parts, with x,y relative to the group (ignored in a flex row). */
  children?: FaceElement[]
  /** Group: its box (the tap area, or the row the parts are laid out in). */
  width?: number
  height?: number
  /** Group: tapping the box opens this band app (APP_IDS). */
  tapApp?: number
  /** Group: lay the parts out left to right, like a CSS flex row with align-items: center. */
  flex?: { justify: 'start' | 'center' | 'end'; gap: number }
  /** Lua (the face's script, drawn in place) or group (tapping the box runs the script as a full-screen app): a
   * packed file's name. */
  script?: string
  /** Slot: what the user can pick from in the band's face editor; the first is the default. Box = width × height. */
  options?: SlotOption[]
  band10History?: boolean
}

/** One choice of an editable slot. Its children's x,y are relative to the slot. */
export interface SlotOption {
  /** Shown in the band's face editor (at most 35 bytes of UTF-8). */
  name: string
  /** Picker thumbnail. */
  icon: string
  /** Frame drawn around the slot while editing. */
  editFrame: string
  /** Tapping the slot opens this band app (APP_IDS). */
  tapApp?: number
  children: FaceElement[]
}

/** Band apps a tap area can open. */
export const APP_IDS: Record<string, number> = {
  stress: 0x03, heartRate: 0x05, activities: 0x13, music: 0x15, settings: 0x16, stopwatch: 0x20, weather: 0x21,
  countdown: 0x26, findPhone: 0x27, alarm: 0x28, worldClock: 0x3b, calendar: 0x45,
}

interface BinaryResource {
  index: number
  block: Uint8Array
}

interface PreparedElement {
  source: FaceElement
  referenceType: 2 | 4 | 5 | 7 | 8 | 9
  referenceIndex: number
}

interface PreparedGroup {
  /** layout<<12 | app<<4 | flags */
  kind: number
  children: { x: number; y: number; referenceType: 2 | 7; referenceIndex: number }[]
  width: number
  height: number
  flexWord?: number
  /** Slot options: the name the face editor shows, the picker thumbnail and the edit frame (single indices). */
  name?: string
  icon?: number
  editFrame?: number
  /** Lua app launcher: the script (type-5 index) the band's Lua app runs. */
  script?: number
}

interface PreparedAnimation {
  listIndex: number
  frameCount: number
  intervalMs: number
  repeat: number
}

interface PreparedWidget {
  source: FaceElement
  type: 'number' | 'image-list' | 'pointer' | 'arc' | 'bar'
  listIndex?: number
  singleIndex?: number
  /** Arc/bar: the background image. */
  backgroundIndex?: number
}

type PreparedSlot = number[] | { widgetId: number; parameter: number }

interface PreparedFace {
  elements: PreparedElement[]
  singles: BinaryResource[]
  lists: BinaryResource[]
  animations: PreparedAnimation[]
  /** Packed files (type 5), each already laid out as its record. */
  files: BinaryResource[]
  widgets: PreparedWidget[]
  /** Groups (type 9): tap areas, flex rows and slot options. */
  groups: PreparedGroup[]
  /** Editable slots (type 8): local group indices (default first) or a system widget. */
  editables: PreparedSlot[]
  definitionSize: number
  propertySize: number
}

/** Number and pointer widgets carry a refresh period; the band redraws them every 1000 ms. */
const NUMBER_REFRESH_MS = 1000
/** Image-list thresholds are signed 32-bit values. */
export const MIN_THRESHOLD = -0x8000_0000
export const MAX_THRESHOLD = 0x7fff_ffff

function imageListKey(names: string[]): string {
  return names.join('\u0000')
}

function editablePropertySize(editable: PreparedSlot): number {
  return Array.isArray(editable) ? 4 + editable.length * 4 : SYSTEM_SLOT_SIZE
}

function widgetPropertySize(widget: PreparedWidget): number {
  if (widget.type === 'image-list') return 16 + (widget.source.imageIndexList?.length ?? 0) * 4
  if (widget.type === 'pointer') return 32
  if (widget.type === 'arc' || widget.type === 'bar') return 40
  return 20
}

function groupPropertySize(group: PreparedGroup): number {
  const layout = group.kind >> 12
  return 44 + group.children.length * 8 + (group.editFrame !== undefined ? 4 : 0) + (layout ? 4 : 0) + (group.flexWord !== undefined ? 4 : 0) + (group.script !== undefined ? 4 : 0)
}

/** The band's Lua app; a tap box with this app passes its script to it. */
export const LUA_APP_ID = 0x38

/** A type-5 file record: u24 body length, u8 name length, 16 zero bytes, the name, the body. */
export function fileRecord(file: PackedFile): Uint8Array {
  const name = new TextEncoder().encode(file.name)
  if (name.length === 0 || name.length > 255) throw new Error(`Packed file names must be 1–255 bytes: "${file.name}"`)
  if (file.body.length > 0xffffff) throw new Error(`${file.name} is too big to pack (at most 16 MB)`)
  const record = new Uint8Array(20 + name.length + file.body.length)
  writeU24LE(record, 0, file.body.length)
  record[3] = name.length
  record.set(name, 20)
  record.set(file.body, 20 + name.length)
  return record
}

function flexWord(flex: { justify: 'start' | 'center' | 'end'; gap: number }): number {
  // Row, align-items: center. One justify byte value for each of the three layouts.
  const a = { start: 0x40, center: 0x24, end: 0x28 }[flex.justify]
  const gap = Math.max(-31, Math.min(31, Math.round(flex.gap)))
  return a | (((Math.abs(gap) << 3) | 1) << 8) | ((gap < 0 ? 0x10 : 0) << 16)
}

/** A map keyed by the content of byte arrays. */
function createByteMap<T>() {
  const values = new Map<string, T>()
  const keyOf = (bytes: Uint8Array) => createHash('sha256').update(bytes).digest('hex')
  return {
    get: (bytes: Uint8Array): T | undefined => values.get(keyOf(bytes)),
    set: (bytes: Uint8Array, value: T): void => { values.set(keyOf(bytes), value) },
  }
}

/** Keeps one of each set of identical resources; `remap` gives an old index its new one. */
function dedupe(resources: BinaryResource[]): { unique: BinaryResource[]; remap: number[] } {
  const indexes = createByteMap<number>()
  const unique: BinaryResource[] = []
  const remap = resources.map(({ block }) => {
    let index = indexes.get(block)
    if (index === undefined) {
      index = unique.length
      indexes.set(block, index)
      unique.push({ index, block })
    }
    return index
  })
  return { unique, remap }
}

async function preparePreviewBlock(
  load: ImageLoader,
  key: string,
  compress: boolean,
  trueColor: boolean,
  options: PackOptions,
): Promise<Uint8Array> {
  let img = await load(key || 'preview')
  const previewOpts = options.preview
  if (previewOpts) {
    const { width, height } = previewOpts
    // With only one side given, the other keeps the proportions.
    const targetW = width ?? (height === undefined ? img.width : Math.max(1, Math.round((img.width * height) / img.height)))
    const targetH = height ?? (width === undefined ? img.height : Math.max(1, Math.round((img.height * width) / img.width)))
    const resized = targetW !== img.width || targetH !== img.height
    if (resized) img = resizeRgba(img, targetW, targetH)
    if (previewOpts.colors !== undefined) {
      img = quantizeRgba(img, previewOpts.colors, previewOpts.dither ?? false)
    } else if (resized && !trueColor) {
      img = quantizeRgba(img, 256, previewOpts.dither ?? false)
    }
  }
  return encodeRgbaBlock(img, compress, trueColor, options.image).block
}

async function prepareFace(elements: FaceElement[], load: ImageLoader, compress: boolean, options: PackOptions = {}, packedFiles: PackedFile[] = []): Promise<PreparedFace> {
  const fileIndex = new Map<string, number>()
  const files: BinaryResource[] = packedFiles.map((file, index) => {
    if (fileIndex.has(file.name)) throw new Error(`Two packed files are named "${file.name}"`)
    fileIndex.set(file.name, index)
    return { index, block: fileRecord(file) }
  })
  const useFile = (name: string | undefined): number => {
    const index = name === undefined ? undefined : fileIndex.get(name)
    if (index === undefined) throw new Error(`No packed file is named "${name}"`)
    return index
  }
  const singleNames: string[] = []
  const listNames: string[][] = []
  const singleIndex = new Map<string, number>()
  const listIndex = new Map<string, number>()
  const animations: PreparedAnimation[] = []
  const widgets: PreparedWidget[] = []
  const preparedElements: PreparedElement[] = []
  const nonCroppableSingles = new Set<number>()
  const nonCroppableLists = new Set<number>()

  const useSingle = (name: string): number => {
    const existing = singleIndex.get(name)
    if (existing !== undefined) return existing
    const index = singleNames.length
    singleNames.push(name)
    singleIndex.set(name, index)
    return index
  }
  const useList = (names: string[]): number => {
    const key = imageListKey(names)
    const existing = listIndex.get(key)
    if (existing !== undefined) return existing
    const index = listNames.length
    listNames.push(names)
    listIndex.set(key, index)
    return index
  }

  const groups: PreparedGroup[] = []
  const editables: PreparedSlot[] = []

  /** Adds an element's resources and widget; returns what a base element or group child points at. */
  const prepare = (element: FaceElement, inGroup: boolean): { referenceType: 2 | 4 | 5 | 7 | 8 | 9; referenceIndex: number } => {
    if (element.type === 'lua') {
      if (inGroup) throw new Error('A Lua script can\'t sit inside a group')
      return { referenceType: 5, referenceIndex: useFile(element.script) }
    }
    if (element.type === 'image') {
      if (!element.image) throw new Error('Static element is missing its image')
      const index = useSingle(element.image)
      if (inGroup) nonCroppableSingles.add(index)
      return { referenceType: 2, referenceIndex: index }
    }
    if (element.type === 'animation') {
      if (inGroup) throw new Error('Animations can\'t sit inside a group')
      if (!element.imageList?.length) throw new Error('Animation is missing frames')
      const animationIndex = animations.length
      animations.push({
        listIndex: useList(element.imageList),
        frameCount: element.imageList.length,
        intervalMs: element.animInterval ?? 72,
        repeat: element.animRepeat ?? 0,
      })
      return { referenceType: 4, referenceIndex: animationIndex }
    }
    if (element.type === 'group') {
      if (inGroup) throw new Error('Groups can\'t be nested')
      const children = (element.children ?? []).map((child) => {
        const ref = prepare(child, true)
        if (ref.referenceType !== 2 && ref.referenceType !== 7) throw new Error('A group can only hold images and widgets')
        return { x: element.flex ? 0 : child.x, y: element.flex ? 0 : child.y, referenceType: ref.referenceType, referenceIndex: ref.referenceIndex }
      })
      if (element.script !== undefined) {
        // Layout 3: tapping the box opens the band's Lua app with the script.
        if (element.flex || element.tapApp !== undefined) throw new Error('A Lua launcher can\'t also be a row or open another app')
        groups.push({ kind: (3 << 12) | (LUA_APP_ID << 4) | 3, children, width: element.width ?? 0, height: element.height ?? 0, script: useFile(element.script) })
        return { referenceType: 9, referenceIndex: groups.length - 1 }
      }
      const app = element.tapApp
      const layout = element.flex ? 5 : 1
      groups.push({
        kind: (layout << 12) | ((app ?? 0) << 4) | (app !== undefined ? 3 : 0),
        children, width: element.width ?? 0, height: element.height ?? 0,
        ...(element.flex ? { flexWord: flexWord(element.flex) } : {}),
      })
      return { referenceType: 9, referenceIndex: groups.length - 1 }
    }
    if (element.type === 'slot') {
      if (inGroup) throw new Error('Slots can\'t sit inside a group')
      if (element.band10History) {
        if (element.options?.length) throw new Error('The firmware supplies the history slot options')
        editables.push({ widgetId: STEP_HISTORY_ID, parameter: 0 })
        return { referenceType: 8, referenceIndex: editables.length - 1 }
      }
      if (!element.options?.length) throw new Error('A slot needs at least one option')
      const options = element.options.map((option) => {
        const children = option.children.map((child) => {
          const ref = prepare(child, true)
          if (ref.referenceType !== 2 && ref.referenceType !== 7) throw new Error('A slot option can only hold images and widgets')
          return { x: child.x, y: child.y, referenceType: ref.referenceType, referenceIndex: ref.referenceIndex }
        })
        const icon = useSingle(option.icon)
        const editFrame = useSingle(option.editFrame)
        nonCroppableSingles.add(icon)
        nonCroppableSingles.add(editFrame)
        // An option that opens an app is a tap box (layout 1, flags 7); otherwise plain (flags 4).
        const app = option.tapApp
        groups.push({
          kind: app !== undefined ? (1 << 12) | (app << 4) | 7 : 4,
          children, width: element.width ?? 0, height: element.height ?? 0, name: option.name, icon, editFrame,
        })
        return groups.length - 1
      })
      editables.push(options)
      return { referenceType: 8, referenceIndex: editables.length - 1 }
    }

    const widgetIndex = widgets.length
    if (element.type === 'number') {
      if (!element.imageList?.length) throw new Error('Digital number is missing its digit images')
      const listIdx = useList(element.imageList)
      nonCroppableLists.add(listIdx)
      const singleIdx = element.image ? useSingle(element.image) : undefined
      if (singleIdx !== undefined) nonCroppableSingles.add(singleIdx)
      widgets.push({ source: element, type: 'number', listIndex: listIdx, singleIndex: singleIdx })
    } else if (element.type === 'list') {
      if (!element.imageList?.length) throw new Error('Image-list widget is missing images')
      const listIdx = useList(element.imageList)
      if (inGroup) nonCroppableLists.add(listIdx)
      widgets.push({ source: element, type: 'image-list', listIndex: listIdx })
    } else if (element.type === 'pointer') {
      if (!element.image) throw new Error('Pointer widget is missing its hand image')
      // The pivot is measured inside the image, so it must not be cropped.
      const singleIdx = useSingle(element.image)
      nonCroppableSingles.add(singleIdx)
      widgets.push({ source: element, type: 'pointer', singleIndex: singleIdx })
    } else if (element.type === 'arc' || element.type === 'bar') {
      if (!element.image || !element.background) throw new Error('Progress widgets need a full image and a background image')
      const singleIdx = useSingle(element.image)
      const backgroundIdx = useSingle(element.background)
      nonCroppableSingles.add(singleIdx)
      nonCroppableSingles.add(backgroundIdx)
      widgets.push({ source: element, type: element.type, singleIndex: singleIdx, backgroundIndex: backgroundIdx })
    } else {
      throw new Error(`Unknown element type "${element.type}"`)
    }
    return { referenceType: 7, referenceIndex: widgetIndex }
  }

  for (const element of elements) {
    const ref = prepare(element, false)
    preparedElements.push({ source: element, ...ref })
  }

  const cropTransparent = options.cropTransparent ?? true
  const singleOffsets: { x: number; y: number }[] = []
  let singles = await Promise.all(singleNames.map(async (name, index): Promise<BinaryResource> => {
    let img = await load(name)
    let offsetX = 0
    let offsetY = 0
    if (cropTransparent && !nonCroppableSingles.has(index)) {
      const cropped = cropTransparentBorder(img)
      img = cropped.image
      offsetX = cropped.offsetX
      offsetY = cropped.offsetY
    }
    singleOffsets[index] = { x: offsetX, y: offsetY }
    return {
      index,
      block: encodeRgbaBlock(img, compress, false, options.image).block,
    }
  }))

  const listOffsets: { x: number; y: number }[] = []
  let lists = await Promise.all(listNames.map(async (names, index): Promise<BinaryResource> => {
    let frames = await Promise.all(names.map(load))
    let offsetX = 0
    let offsetY = 0
    if (cropTransparent && !nonCroppableLists.has(index)) {
      const cropped = cropTransparentBorderList(frames)
      frames = cropped.images
      offsetX = cropped.offsetX
      offsetY = cropped.offsetY
    }
    listOffsets[index] = { x: offsetX, y: offsetY }
    return {
      index,
      block: encodeRgbaList(frames, compress, options.image).block,
    }
  }))

  if (cropTransparent) {
    for (const element of preparedElements) {
      let delta: { x: number; y: number } | undefined
      if (element.referenceType === 2) {
        delta = singleOffsets[element.referenceIndex]
      } else if (element.referenceType === 4) {
        const anim = animations[element.referenceIndex]
        if (anim) delta = listOffsets[anim.listIndex]
      } else if (element.referenceType === 7) {
        const widget = widgets[element.referenceIndex]
        if (widget?.type === 'image-list' && widget.listIndex !== undefined) delta = listOffsets[widget.listIndex]
      }
      if (delta && (delta.x !== 0 || delta.y !== 0)) {
        element.source = { ...element.source, x: element.source.x + delta.x, y: element.source.y + delta.y }
      }
    }
  }

  if (options.dedupeWithinFace ?? true) {
    const { unique: uniqueSingles, remap: singleRemap } = dedupe(singles)
    const { unique: uniqueLists, remap: listRemap } = dedupe(lists)
    singles = uniqueSingles
    lists = uniqueLists

    for (const element of preparedElements) {
      if (element.referenceType === 2) element.referenceIndex = singleRemap[element.referenceIndex] ?? element.referenceIndex
    }
    for (const animation of animations) {
      animation.listIndex = listRemap[animation.listIndex] ?? animation.listIndex
    }
    for (const widget of widgets) {
      if (widget.singleIndex !== undefined) widget.singleIndex = singleRemap[widget.singleIndex] ?? widget.singleIndex
      if (widget.backgroundIndex !== undefined) widget.backgroundIndex = singleRemap[widget.backgroundIndex] ?? widget.backgroundIndex
      if (widget.listIndex !== undefined) widget.listIndex = listRemap[widget.listIndex] ?? widget.listIndex
    }
    for (const group of groups) {
      for (const child of group.children) if (child.referenceType === 2) child.referenceIndex = singleRemap[child.referenceIndex] ?? child.referenceIndex
      if (group.icon !== undefined) group.icon = singleRemap[group.icon] ?? group.icon
      if (group.editFrame !== undefined) group.editFrame = singleRemap[group.editFrame] ?? group.editFrame
    }
  }

  const definitionCount = preparedElements.length + singles.length + lists.length + animations.length + files.length + widgets.length + editables.length + groups.length
  const propertySize = preparedElements.length * 16 + animations.length * 12 + widgets.reduce((total, widget) => total + widgetPropertySize(widget), 0)
    + editables.reduce((total, e) => total + editablePropertySize(e), 0) + groups.reduce((total, group) => total + groupPropertySize(group), 0)
  return {
    elements: preparedElements,
    singles,
    lists,
    animations,
    files,
    widgets,
    groups,
    editables,
    definitionSize: definitionCount * DEFINITION_SIZE,
    propertySize,
  }
}

function writeSection(header: Uint8Array, offset: number, count: number, tableOffset: number): void {
  writeU32LE(header, offset, count)
  writeU32LE(header, offset + 4, tableOffset)
}

function makeFaceHeader(face: PreparedFace, definitionStart: number, previewOffset: number): Uint8Array {
  const header = new Uint8Array(FACE_HEADER_SIZE)
  writeU32LE(header, 4, previewOffset)
  let offset = definitionStart
  writeSection(header, 0x08, face.elements.length, offset)
  offset += face.elements.length * DEFINITION_SIZE
  writeSection(header, 0x10, 0, offset)
  writeSection(header, 0x18, face.singles.length, offset)
  offset += face.singles.length * DEFINITION_SIZE
  writeSection(header, 0x20, face.lists.length, offset)
  offset += face.lists.length * DEFINITION_SIZE
  writeSection(header, 0x28, face.animations.length, offset)
  offset += face.animations.length * DEFINITION_SIZE
  writeSection(header, 0x30, face.files.length, offset)
  offset += face.files.length * DEFINITION_SIZE
  writeSection(header, 0x38, 0, offset)
  writeSection(header, 0x40, face.widgets.length, offset)
  offset += face.widgets.length * DEFINITION_SIZE
  writeSection(header, 0x48, face.editables.length, offset)
  offset += face.editables.length * DEFINITION_SIZE
  writeSection(header, 0x50, face.groups.length, offset)
  offset += face.groups.length * DEFINITION_SIZE
  return header
}

function writeDefinition(buffer: Uint8Array, offset: number, index: number, type: number, target: number, length: number): void {
  writeU16LE(buffer, offset, index)
  buffer[offset + 3] = type
  writeU32LE(buffer, offset + 8, target)
  writeU32LE(buffer, offset + 12, length)
}

function writeDataSource(buffer: Uint8Array, offset: number, source: string | undefined): void {
  if (!source) return
  const normalized = source.replace(/[^0-9a-f]/gi, '')
  if (normalized.length > 6) throw new Error(`Data source ${source} is longer than 3 bytes`)
  const hex = normalized.length % 2 === 0 ? normalized : `0${normalized}`
  const bytes = Uint8Array.from({ length: hex.length / 2 }, (_, index) => Number.parseInt(hex.slice(index * 2, index * 2 + 2), 16))
  buffer.set(bytes.subarray(0, 3), offset)
}

function makeWidgetProperty(widget: PreparedWidget): Uint8Array {
  const source = widget.source
  const property = new Uint8Array(widgetPropertySize(widget))
  writeDataSource(property, 0, source.dataSrc)

  if (widget.type === 'number') {
    property[2] = Math.max(1, source.showCount ?? 1)
    property[3] = 0x10 | ((source.showZero ? 1 : 0) << 2) | ((source.align ?? 1) & 0x03)
    writeU16LE(property, 6, NUMBER_REFRESH_MS)
    writeU24LE(property, 8, widget.listIndex ?? 0)
    property[11] = 3
    property[13] = (source.spacing ?? 0) & 0xff
    if (widget.singleIndex !== undefined) {
      writeU24LE(property, 16, widget.singleIndex)
      property[19] = 2
    }
    return property
  }

  if (widget.type === 'image-list') {
    property[3] = 0x20
    writeU24LE(property, 8, widget.listIndex ?? 0)
    property[11] = 3
    // Band 11 face 120917426783 uses 0x600 for AQI lists ending in the no-data frame.
    const aqiFallback = source.dataSrc === '5031' && source.imageIndexList?.at(-1) === MAX_THRESHOLD
    writeU24LE(property, 12, aqiFallback ? 0x600 : 0x200)
    // One signed 32-bit threshold per frame: temperatures go below zero and step counts past 65535.
    for (const [index, value] of (source.imageIndexList ?? []).entries()) {
      if (!Number.isInteger(value) || value < MIN_THRESHOLD || value > MAX_THRESHOLD) {
        throw new Error(`Frame value ${value} doesn't fit the face format; frame values must be whole numbers from ${MIN_THRESHOLD} to ${MAX_THRESHOLD}`)
      }
      writeI32LE(property, 16 + index * 4, value)
    }
    return property
  }

  if (widget.type === 'arc' || widget.type === 'bar') {
    // 40 bytes: kind 0x4 arc / 0x5 line. Values in 24.8 fixed point, angles in tenths of a degree.
    property[3] = widget.type === 'arc' ? 0x40 : 0x50
    writeU24LE(property, 8, widget.singleIndex ?? 0)
    property[11] = 2
    writeU24LE(property, 12, widget.backgroundIndex ?? 0)
    property[15] = 2
    const v0 = source.valueStart ?? 0
    const v1 = source.valueEnd ?? 100
    writeU32LE(property, 20, Math.round(v0 * 256) >>> 0)
    writeU32LE(property, 24, Math.round((v1 - v0) * 256) >>> 0)
    if (widget.type === 'arc') {
      const a0 = source.angleStart ?? 0
      const a1 = source.angleEnd ?? 360
      writeU16LE(property, 28, source.pivotX ?? 0)
      writeU16LE(property, 30, source.pivotY ?? 0)
      writeU16LE(property, 32, Math.round(a0 * 10) & 0xffff)
      writeU16LE(property, 34, Math.round((a1 - a0) * 10) & 0xffff)
      writeU16LE(property, 36, source.barRadius ?? 0)
    } else {
      writeU16LE(property, 28, source.startX ?? 0)
      writeU16LE(property, 30, source.startY ?? 0)
      writeU16LE(property, 32, source.endX ?? 0)
      writeU16LE(property, 34, source.endY ?? 0)
    }
    writeU16LE(property, 38, source.barWidth ?? 0)
    return property
  }

  // 32 bytes: values in 24.8 fixed point, angles in tenths of a degree.
  property[3] = 0x30
  writeU16LE(property, 6, NUMBER_REFRESH_MS)
  writeU24LE(property, 8, widget.singleIndex ?? 0)
  property[11] = 2
  const v0 = source.valueStart ?? 0
  const v1 = source.valueEnd ?? 60
  const a0 = source.angleStart ?? 0
  const a1 = source.angleEnd ?? 360
  writeU32LE(property, 12, Math.round(v0 * 256) >>> 0)
  writeU32LE(property, 16, Math.round((v1 - v0) * 256) >>> 0)
  writeU16LE(property, 20, source.pivotX ?? 0)
  writeU16LE(property, 22, source.pivotY ?? 0)
  writeU16LE(property, 24, Math.round(a0 * 10) & 0xffff)
  writeU16LE(property, 26, Math.round((a1 - a0) * 10) & 0xffff)
  return property
}

type OffsetPool = ReturnType<typeof createByteMap<number>>
type ResourceOffsets = { singles: number[]; lists: number[]; files: number[] }

interface AllocatedResources {
  offsets: ResourceOffsets
  emitted: Uint8Array[]
  nextOffset: number
}

function allocateFaceResources(face: PreparedFace, start: number, pool: OffsetPool | undefined): AllocatedResources {
  const emitted: Uint8Array[] = []
  let nextOffset = start
  const place = (resources: BinaryResource[]): number[] => {
    const offsets: number[] = []
    for (const { index, block } of resources) {
      const allocated = allocateBlock(block, nextOffset, pool)
      offsets[index] = allocated.offset
      if (allocated.emitted) emitted.push(allocated.emitted)
      nextOffset = allocated.nextOffset
    }
    return offsets
  }
  const offsets = { singles: place(face.singles), lists: place(face.lists), files: place(face.files) }
  return { offsets, emitted, nextOffset }
}

function allocateBlock(block: Uint8Array, start: number, pool: OffsetPool | undefined): { offset: number; emitted: Uint8Array | undefined; nextOffset: number } {
  const existing = pool?.get(block)
  if (existing !== undefined) return { offset: existing, emitted: undefined, nextOffset: start }
  pool?.set(block, start)
  return { offset: start, emitted: block, nextOffset: start + block.length }
}

function faceSignature(face: PreparedFace, resolvedOffsets: ResourceOffsets): Uint8Array {
  const canonicalData = makeFaceData(face, 0, resolvedOffsets)
  const header = new Uint8Array(32)
  writeU32LE(header, 0, face.elements.length)
  writeU32LE(header, 4, face.singles.length)
  writeU32LE(header, 8, face.lists.length)
  writeU32LE(header, 12, face.animations.length)
  writeU32LE(header, 16, face.widgets.length)
  writeU32LE(header, 20, face.editables.length)
  writeU32LE(header, 24, face.groups.length)
  writeU32LE(header, 28, face.files.length)
  return concatenate([header, canonicalData])
}

/** The offset of a record already written that is identical to `face`, resources included. */
function findReusableFace(face: PreparedFace, blockPool: OffsetPool, facePool: OffsetPool): number | undefined {
  const find = (resources: BinaryResource[]): number[] | undefined => {
    const offsets: number[] = []
    for (const { index, block } of resources) {
      const offset = blockPool.get(block)
      if (offset === undefined) return undefined
      offsets[index] = offset
    }
    return offsets
  }
  const singles = find(face.singles)
  const lists = find(face.lists)
  const files = find(face.files)
  return singles && lists && files ? facePool.get(faceSignature(face, { singles, lists, files })) : undefined
}

function makeFaceData(face: PreparedFace, propertyStart: number, resources: ResourceOffsets, bases: number[] = []): Uint8Array {
  const output = new Uint8Array(face.definitionSize + face.propertySize)
  const id = (type: number, index: number) => {
    const value = index + (bases[type] ?? 0)
    if (value > 0xffff) throw new Error('Too many definitions of type ' + type)
    return value
  }
  let definitionOffset = 0
  let propertyOffset = face.definitionSize
  let absolutePropertyOffset = propertyStart

  for (const [index] of face.elements.entries()) {
    writeDefinition(output, definitionOffset, index, 0, absolutePropertyOffset, 16)
    definitionOffset += DEFINITION_SIZE
    absolutePropertyOffset += 16
  }
  for (const resource of face.singles) {
    writeDefinition(output, definitionOffset, id(2, resource.index), 2, resources.singles[resource.index] ?? 0, resource.block.length)
    definitionOffset += DEFINITION_SIZE
  }
  for (const resource of face.lists) {
    writeDefinition(output, definitionOffset, id(3, resource.index), 3, resources.lists[resource.index] ?? 0, resource.block.length)
    definitionOffset += DEFINITION_SIZE
  }
  for (const [index] of face.animations.entries()) {
    writeDefinition(output, definitionOffset, id(4, index), 4, absolutePropertyOffset, 12)
    definitionOffset += DEFINITION_SIZE
    absolutePropertyOffset += 12
  }
  for (const resource of face.files) {
    writeDefinition(output, definitionOffset, id(5, resource.index), 5, resources.files[resource.index] ?? 0, resource.block.length)
    definitionOffset += DEFINITION_SIZE
  }
  for (const [index, widget] of face.widgets.entries()) {
    const size = widgetPropertySize(widget)
    writeDefinition(output, definitionOffset, id(7, index), 7, absolutePropertyOffset, size)
    definitionOffset += DEFINITION_SIZE
    absolutePropertyOffset += size
  }
  for (const [index, editable] of face.editables.entries()) {
    const size = editablePropertySize(editable)
    writeDefinition(output, definitionOffset, id(8, index), 8, absolutePropertyOffset, size)
    definitionOffset += DEFINITION_SIZE
    absolutePropertyOffset += size
  }
  for (const [index, group] of face.groups.entries()) {
    const size = groupPropertySize(group)
    writeDefinition(output, definitionOffset, id(9, index), 9, absolutePropertyOffset, size)
    definitionOffset += DEFINITION_SIZE
    absolutePropertyOffset += size
  }

  for (const element of face.elements) {
    writeU24LE(output, propertyOffset, id(element.referenceType, element.referenceIndex))
    output[propertyOffset + 3] = element.referenceType
    writeU16LE(output, propertyOffset + 4, element.source.x & 0xffff)
    writeU16LE(output, propertyOffset + 6, element.source.y & 0xffff)
    propertyOffset += 16
  }
  for (const animation of face.animations) {
    writeU24LE(output, propertyOffset, id(3, animation.listIndex))
    output[propertyOffset + 3] = 3
    writeU16LE(output, propertyOffset + 4, animation.frameCount)
    writeU16LE(output, propertyOffset + 6, animation.intervalMs)
    writeU16LE(output, propertyOffset + 8, animation.repeat)
    propertyOffset += 12
  }
  for (const widget of face.widgets) {
    const property = makeWidgetProperty({
      ...widget,
      listIndex: widget.listIndex === undefined ? undefined : id(3, widget.listIndex),
      singleIndex: widget.singleIndex === undefined ? undefined : id(2, widget.singleIndex),
      backgroundIndex: widget.backgroundIndex === undefined ? undefined : id(2, widget.backgroundIndex),
    })
    output.set(property, propertyOffset)
    propertyOffset += property.length
  }
  const ref = (at: number, index: number, type: number) => { writeU24LE(output, at, id(type, index)); output[at + 3] = type }
  for (const editable of face.editables) {
    if (Array.isArray(editable)) {
      writeU32LE(output, propertyOffset, editable.length)
      editable.forEach((option, i) => ref(propertyOffset + 4 + i * 4, option, 9))
    } else {
      // The option count and unused bytes stay zero in the newly allocated buffer.
      writeU16LE(output, propertyOffset + 2, SYSTEM_SLOT_TYPE << 4)
      writeU16LE(output, propertyOffset + 4, editable.widgetId)
      writeU32LE(output, propertyOffset + 8, editable.parameter)
    }
    propertyOffset += editablePropertySize(editable)
  }
  for (const group of face.groups) {
    // 36-byte name, icon ref, child count, kind, children; then the edit frame (slot options), the box (height first)
    // when the layout has one, and the flex word.
    if (group.name) output.set(new TextEncoder().encode(group.name).slice(0, 35), propertyOffset)
    if (group.icon !== undefined) ref(propertyOffset + 36, group.icon, 2)
    output[propertyOffset + 40] = group.children.length
    writeU16LE(output, propertyOffset + 42, group.kind)
    let at = propertyOffset + 44
    for (const child of group.children) {
      writeU16LE(output, at, child.x & 0xffff)
      writeU16LE(output, at + 2, child.y & 0xffff)
      ref(at + 4, child.referenceIndex, child.referenceType)
      at += 8
    }
    if (group.editFrame !== undefined) {
      ref(at, group.editFrame, 2)
      at += 4
    }
    if (group.kind >> 12) {
      writeU16LE(output, at, group.height)
      writeU16LE(output, at + 2, group.width)
      at += 4
    }
    if (group.flexWord !== undefined) {
      writeU32LE(output, at, group.flexWord)
      at += 4
    }
    if (group.script !== undefined) ref(at, group.script, 5)
    propertyOffset += groupPropertySize(group)
  }
  // The editor can resolve references across records. Shared records keep their original IDs.
  const counts = [0, 0, face.singles.length, face.lists.length, face.animations.length, face.files.length,
    0, face.widgets.length, face.editables.length, face.groups.length]
  counts.forEach((count, type) => { bases[type] = (bases[type] ?? 0) + count })
  return output
}

function makeMainHeader(definition: FaceDefinition, faceCount: number, previewOffset: number, editable = false): Uint8Array {
  const header = new Uint8Array(MAIN_HEADER_SIZE)
  header.set([0x5a, 0xa5, 0x34, 0x12])
  writeU32LE(header, 0x10, 0x800)
  writeU16LE(header, 0x1c, faceCount)
  // Flags: 0x04 = has an always-on record, 0x02 = editable (the band offers its face editor).
  writeU16LE(header, 0x1e, (faceCount > 1 ? faceCount + 2 : 1) | (editable ? 2 : 0))
  writeU32LE(header, 0x20, previewOffset)
  writeFixedString(header, 0x28, 9, definition.id)
  writeFixedString(header, 0x68, 60, definition.name)
  return header
}

function concatenate(parts: Uint8Array[]): Uint8Array {
  const output = new Uint8Array(parts.reduce((total, part) => total + part.length, 0))
  let offset = 0
  for (const part of parts) {
    output.set(part, offset)
    offset += part.length
  }
  return output
}

export interface FaceImages {
  normal: ImageLoader
  aod: ImageLoader
}

export async function packFace(
  definition: FaceDefinition,
  images: FaceImages,
  compress = true,
  options: PackOptions = {},
): Promise<Uint8Array> {
  if (!Array.isArray(definition.elementsNormal) || !Array.isArray(definition.elementsAod)) throw new Error('A face needs normal and AOD element arrays')
  if (!/^\d{9}$/.test(definition.id)) throw new Error('Face IDs must be exactly 9 digits')

  const normal = await prepareFace(definition.elementsNormal, images.normal, compress, options, definition.files)
  const hasAod = definition.elementsAod.length > 0
  const aod = hasAod ? await prepareFace(definition.elementsAod, images.aod, compress, options) : undefined
  const faceCount = hasAod ? 2 : 1
  const headersEnd = MAIN_HEADER_SIZE + faceCount * FACE_HEADER_SIZE
  const blockPool = options.dedupeAcrossRecords ? createByteMap<number>() : undefined
  const facePool = options.dedupeAcrossRecords ? createByteMap<number>() : undefined

  const normalDefinitionStart = headersEnd
  const normalPropertyStart = normalDefinitionStart + normal.definitionSize
  const preview = await preparePreviewBlock(images.normal, definition.previewImg || 'preview', compress, false, options)
  const previewAlloc = allocateBlock(preview, normalPropertyStart + normal.propertySize, blockPool)
  const previewOffset = previewAlloc.offset
  const normalResources = allocateFaceResources(normal, previewAlloc.nextOffset, blockPool)
  const bases: number[] = []
  const normalData = makeFaceData(normal, normalPropertyStart, normalResources.offsets, bases)
  facePool?.set(faceSignature(normal, normalResources.offsets), normalDefinitionStart)

  let aodDefinitionStart = 0
  const aodParts: Uint8Array[] = []
  if (aod) {
    const reused = blockPool && facePool ? findReusableFace(aod, blockPool, facePool) : undefined
    if (reused !== undefined) {
      aodDefinitionStart = reused
    } else {
      aodDefinitionStart = normalResources.nextOffset
      const aodPropertyStart = aodDefinitionStart + aod.definitionSize
      const aodResourceStart = aodPropertyStart + aod.propertySize
      const aodResources = allocateFaceResources(aod, aodResourceStart, blockPool)
      const aodData = makeFaceData(aod, aodPropertyStart, aodResources.offsets, bases)
      facePool?.set(faceSignature(aod, aodResources.offsets), aodDefinitionStart)
      aodParts.push(aodData, ...aodResources.emitted)
    }
  }

  const parts: Uint8Array[] = [
    makeMainHeader(definition, faceCount, previewOffset, normal.editables.length > 0),
    makeFaceHeader(normal, normalDefinitionStart, previewOffset),
  ]
  if (aod) parts.push(makeFaceHeader(aod, aodDefinitionStart, 0))
  parts.push(normalData)
  if (previewAlloc.emitted) parts.push(previewAlloc.emitted)
  parts.push(...normalResources.emitted, ...aodParts)
  const binary = concatenate(parts)
  const inspection = inspectFace(binary)
  const structuralWarnings = inspection.warnings.filter((warning) => warning.includes('outside the file'))
  if (structuralWarnings.length > 0) throw new Error(`Native package failed structural inspection: ${structuralWarnings.join('; ')}`)
  return binary
}
// ---- Multi-style faces (docs/protocol/spec-face-rpk-formats.md §1.6) ----
// After the main header come 2×N records, one normal + one AOD per style, each a 0x58 face header (+0x00 = 0x80000000)
// followed by a 0x48 name block (UTF-8 name, u32 at +0x44: 0 normal, 1 AOD). Main header: face count 2N, u16 0x1E at
// least 14, u32 0x04 = 3, u16 0x16 = 1. Every style carries its own definitions, properties, preview and resources.
export interface StyleInput {
  name: string
  definition: FaceDefinition
  images: FaceImages
}

function styleNameBlock(name: string, kind: 0 | 1): Uint8Array {
  const block = new Uint8Array(NAMED_FACE_BLOCK_SIZE)
  const bytes = new TextEncoder().encode(name)
  block.set(bytes.slice(0, NAMED_FACE_BLOCK_SIZE - 5))
  writeU32LE(block, 0x44, kind)
  return block
}

export interface MultiStyleOptions extends PackOptions {
  /** Number single-image definitions from 1 instead of 0 (as in the builds checked on a band). */
  oneBasedSingles?: boolean
  /** Let previews use the indexed (256-colour) encoding when they fit it, instead of forcing true colour. */
  indexedPreviews?: boolean
  /**
   * 'band10' (default): a normal and an always-on record for every style, and the header values checked on a Band 10
   * (0x1E at least 14, 0x04 = 3). 'device': the header values the other devices' own faces use (0x04 = 0x10000,
   * 0x1E = 2 for styles or slots + 4 when there is an always-on record) and an always-on record only for a style that
   * has always-on elements, so one style without an always-on screen is a single record.
   */
  records?: 'band10' | 'device'
}

function shiftSingles(face: PreparedFace): void {
  for (const r of face.singles) r.index += 1
  for (const e of face.elements) if (e.referenceType === 2) e.referenceIndex += 1
  for (const w of face.widgets) {
    if (w.singleIndex !== undefined) w.singleIndex += 1
    if (w.backgroundIndex !== undefined) w.backgroundIndex += 1
  }
  for (const g of face.groups) {
    for (const c of g.children) if (c.referenceType === 2) c.referenceIndex += 1
    if (g.icon !== undefined) g.icon += 1
    if (g.editFrame !== undefined) g.editFrame += 1
  }
}

export async function packMultiStyle(id: string, name: string, styles: StyleInput[], compress = true, options: MultiStyleOptions = {}): Promise<Uint8Array> {
  if (!/^\d{9}$/.test(id)) throw new Error('Face IDs must be exactly 9 digits')
  if (styles.length < 1) throw new Error('A face needs at least one style')
  const prepared: { style: StyleInput; normal: PreparedFace; aod: PreparedFace; preview: Uint8Array }[] = []
  for (const style of styles) {
    const normal = await prepareFace(style.definition.elementsNormal, style.images.normal, compress, options, style.definition.files)
    const aod = await prepareFace(style.definition.elementsAod, style.images.aod, compress, options)
    if (options.oneBasedSingles) { shiftSingles(normal); shiftSingles(aod) }
    const preview = await preparePreviewBlock(style.images.normal, style.definition.previewImg || 'preview', compress, !options.indexedPreviews, options)
    prepared.push({ style, normal, aod, preview })
  }
  const device = options.records === 'device'
  const withAod = (p: { style: StyleInput }) => !device || p.style.definition.elementsAod.length > 0
  const recordCount = prepared.reduce((n, p) => n + (withAod(p) ? 2 : 1), 0)
  const recordSize = FACE_HEADER_SIZE + NAMED_FACE_BLOCK_SIZE
  let offset = MAIN_HEADER_SIZE + recordCount * recordSize
  const records: Uint8Array[] = []
  const body: Uint8Array[] = []
  const blockPool = options.dedupeAcrossRecords ? createByteMap<number>() : undefined
  const facePool = options.dedupeAcrossRecords ? createByteMap<number>() : undefined
  const bases: number[] = []
  let firstPreview = 0

  /** Writes a record's definitions, resources and properties, or finds an identical record; returns its offset. */
  const place = (face: PreparedFace): number => {
    const reused = blockPool && facePool ? findReusableFace(face, blockPool, facePool) : undefined
    if (reused !== undefined) return reused
    const start = offset
    const resources = allocateFaceResources(face, start + face.definitionSize, blockPool)
    const data = makeFaceData(face, resources.nextOffset, resources.offsets, bases)
    facePool?.set(faceSignature(face, resources.offsets), start)
    body.push(data.slice(0, face.definitionSize), ...resources.emitted, data.slice(face.definitionSize))
    offset = resources.nextOffset + face.propertySize
    return start
  }

  // Per style: the normal record's [definitions][resources][properties], [preview], then the always-on record's three
  // parts: the order of the builds checked on a band.
  for (const p of prepared) {
    const { style, normal, aod } = p
    const normalStart = place(normal)
    const preview = allocateBlock(p.preview, offset, blockPool)
    if (preview.emitted) body.push(preview.emitted)
    offset = preview.nextOffset
    if (!firstPreview) firstPreview = preview.offset
    const normalHeader = makeFaceHeader(normal, normalStart, preview.offset)
    writeU32LE(normalHeader, 0, 0x80000000)
    records.push(normalHeader, styleNameBlock(style.name, 0))
    if (withAod(p)) {
      const aodHeader = makeFaceHeader(aod, place(aod), 0)
      writeU32LE(aodHeader, 0, 0x80000000)
      records.push(aodHeader, styleNameBlock(style.name, 1))
    }
  }
  const main = makeMainHeader({ id, name } as FaceDefinition, recordCount, firstPreview)
  if (device) {
    // As in the devices' own faces: 0x04 = face version 1.0, 0x1E = 2 (styles or editable slots) | 4 (always-on).
    const editable = prepared.some((p) => p.normal.editables.length > 0)
    writeU16LE(main, 0x1e, (prepared.length > 1 || editable ? 2 : 0) | (recordCount > prepared.length ? 4 : 0))
    writeU32LE(main, 0x04, 0x10000)
  } else {
    // The band only offers its style picker when this is at least 14 (tested: 5 styles with 12 hide it, with 14 show it).
    writeU16LE(main, 0x1e, Math.max(14, prepared.length * 2 + 2))
    writeU32LE(main, 0x04, 3)
  }
  writeU16LE(main, 0x16, 1)
  const binary = concatenate([main, ...records, ...body])
  if (binary.length !== offset) throw new Error(`multi-style layout mismatch: ${binary.length} vs ${offset}`)
  return binary
}
