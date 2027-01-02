// Turns a built face file back into drawable elements, so previews show exactly what was packed.
import { inspectFace, isBand10History, type Definition, type ParsedFace } from '../format/binary.ts'
import { readI16LE, readI32LE, readU16LE, readU24LE, readU32LE } from '../format/bytes.ts'
import { decodeImageBlock, decodeImageListBlock, type RgbaImage } from '../format/image.ts'
import { SOURCE_BY_CODE } from '../format/sources.ts'
import type { PackedFile } from '../format/pack.ts'
import type { Align, DrawElement, SlotOptionDraw } from './draw.ts'

export interface DecodedStyle {
  name: string
  normal: DrawElement[]
  aod: DrawElement[] | null
  preview: RgbaImage | null
}

export interface DecodedFace {
  id: string
  name: string
  styles: DecodedStyle[]
  /** Every image and frame stored in the file (deduplicated by the caller if needed). */
  images: RgbaImage[]
  /** Packed files (Lua scripts and what they load), once each by name. */
  files: PackedFile[]
  warnings: string[]
}

const ALIGN: Record<number, Align> = { 0: 'right', 1: 'left', 2: 'center' }
const BLANK: RgbaImage = { rgba: new Uint8Array(4), width: 1, height: 1 }

function sourceName(buf: Uint8Array, at: number): string {
  const code = [buf[at]!, buf[at + 1]!].map((b) => b.toString(16).padStart(2, '0')).join('').toUpperCase()
  return SOURCE_BY_CODE.get(code)?.name ?? `0x${code}`
}

/** A type-5 record: u24 body length, u8 name length, 16 zero bytes, the name, the body. */
function readFileRecord(buf: Uint8Array, d: Definition): PackedFile {
  const length = readU24LE(buf, d.offset)
  const nameLength = buf[d.offset + 3]!
  const start = d.offset + 20 + nameLength
  return { name: new TextDecoder().decode(buf.subarray(d.offset + 20, start)), body: buf.slice(start, start + length) }
}

function decodeFace(buf: Uint8Array, face: ParsedFace, images: RgbaImage[], files: Map<string, PackedFile>, warnings: string[]): DrawElement[] {
  const defs = new Map<string, Definition>(face.definitions.map((d) => [`${d.type}:${d.index}`, d]))
  for (const d of face.definitions) {
    if (d.type !== 5) continue
    const file = readFileRecord(buf, d)
    if (!files.has(file.name)) files.set(file.name, file)
  }
  const fileName = (i: number): string | undefined => {
    const d = defs.get(`5:${i}`)
    return d ? readFileRecord(buf, d).name : undefined
  }
  const singles = new Map<number, RgbaImage>()
  const lists = new Map<number, RgbaImage[]>()
  const single = (i: number): RgbaImage | undefined => {
    if (singles.has(i)) return singles.get(i)
    const d = defs.get(`2:${i}`)
    if (!d) return undefined
    const img = decodeImageBlock(buf, d.offset)
    singles.set(i, img)
    images.push(img)
    return img
  }
  const list = (i: number): RgbaImage[] | undefined => {
    if (lists.has(i)) return lists.get(i)
    const d = defs.get(`3:${i}`)
    if (!d) return undefined
    const frames = decodeImageListBlock(buf, d.offset)
    lists.set(i, frames)
    images.push(...frames)
    return frames
  }
  /** A type-9 record: tap area, flex row or slot option, with its children placed relative to (x, y). */
  const group = (refIndex: number, x: number, y: number, depth: number) => {
    const g = defs.get(`9:${refIndex}`)
    if (!g) return null
    const p = g.offset
    const n = buf[p + 40]!
    const kind = readU16LE(buf, p + 42)
    const layout = kind >> 12
    const flags = kind & 0xf
    const children: DrawElement[] = []
    for (let i = 0; i < n; i++) {
      const at = p + 44 + i * 8
      const c = element(buf[at + 7]!, readU24LE(buf, at + 4), x + readI16LE(buf, at), y + readI16LE(buf, at + 2), depth + 1)
      if (c) children.push(c)
    }
    let trailer = p + 44 + n * 8
    let editFrame: RgbaImage | undefined
    if (flags & 4) {
      editFrame = buf[trailer + 3] === 2 ? single(readU24LE(buf, trailer)) : undefined
      trailer += 4
    }
    const height = layout ? readU16LE(buf, trailer) : 0
    const width = layout ? readU16LE(buf, trailer + 2) : 0
    // Layout 3 (a Lua app launcher) ends with the script's reference.
    const script = layout === 3 && g.length >= trailer + 8 - p && buf[trailer + 7] === 5 ? fileName(readU24LE(buf, trailer + 4)) : undefined
    let flex: { justify: 'start' | 'center' | 'end'; gap: number } | undefined
    if (layout === 5) {
      const a = buf[trailer + 4]!
      const b = buf[trailer + 5]!
      const negative = (buf[trailer + 6]! & 0x10) !== 0
      const j = (a >> 2) & 3
      flex = { justify: j === 1 ? 'center' : j === 2 ? 'end' : 'start', gap: (negative ? -1 : 1) * (b >> 3) }
    }
    // Name: 36 bytes of UTF-8, or FFFFFFFF + a reference to a translated string.
    const nameBytes = buf.subarray(p, p + 36)
    const name = readU32LE(buf, p) === 0xffffffff ? '' : new TextDecoder().decode(nameBytes.subarray(0, nameBytes.includes(0) ? nameBytes.indexOf(0) : 36))
    const icon = buf[p + 39] === 2 ? single(readU24LE(buf, p + 36)) : undefined
    return { option: (flags & 4) !== 0, name, icon, editFrame, tapApp: flags & 3 ? (kind >> 4) & 0xff : undefined, width, height, flex, children, script }
  }
  /** The drawable for a reference placed at (x, y); null (with a warning) when it can't be drawn. */
  const element = (refType: number, refIndex: number, x: number, y: number, depth = 0): DrawElement | null => {
    if (refType === 5) {
      const script = fileName(refIndex)
      if (!script) warnings.push(`script ${refIndex} is missing`)
      return script ? { kind: 'lua', x, y, script } : null
    }
    if (refType === 2) {
      const image = single(refIndex)
      if (!image) warnings.push(`image ${refIndex} is missing`)
      return image ? { kind: 'image', x, y, image } : null
    }
    if (refType === 4) {
      const anim = defs.get(`4:${refIndex}`)
      const frames = anim ? list(readU24LE(buf, anim.offset)) : undefined
      if (!anim || !frames?.length) warnings.push(`animation ${refIndex} is missing`)
      return anim && frames?.length
        ? { kind: 'animation', x, y, frames, intervalMs: readU16LE(buf, anim.offset + 6), repeat: readU16LE(buf, anim.offset + 8) }
        : null
    }
    if (refType === 8) {
      const d = defs.get(`8:${refIndex}`)
      if (!d || depth > 0) return null
      if (isBand10History(buf, d)) {
        warnings.push('System history slot omitted from preview. The band supplies the graph and metric choices.')
        return null
      }
      const options: SlotOptionDraw[] = []
      let width = 0
      let height = 0
      for (let i = 0; i < buf[d.offset]!; i++) {
        const at = d.offset + 4 + i * 4
        if (buf[at + 3] !== 9) continue
        const g = group(readU24LE(buf, at), x, y, depth + 1)
        if (!g) continue
        width = Math.max(width, g.width)
        height = Math.max(height, g.height)
        if (!g.icon || !g.editFrame) warnings.push(`slot ${refIndex} option ${i} is missing its icon or edit frame`)
        options.push({ name: g.name, ...(g.tapApp !== undefined ? { tapApp: g.tapApp } : {}), icon: g.icon ?? BLANK, editFrame: g.editFrame ?? BLANK, children: g.children })
      }
      return { kind: 'slot', x, y, width, height, options }
    }
    if (refType === 9) {
      if (depth > 0) return null
      const g = group(refIndex, x, y, depth)
      if (!g || g.option) return null // a slot option is drawn through its slot
      return {
        kind: 'group', x, y, width: g.width, height: g.height, ...(g.tapApp !== undefined ? { tapApp: g.tapApp } : {}),
        ...(g.flex ? { flex: g.flex } : {}), children: g.children, ...(g.script ? { script: g.script } : {}),
      }
    }
    if (refType !== 7) return null
    const w = defs.get(`7:${refIndex}`)
    if (!w) { warnings.push(`widget ${refIndex} is missing`); return null }
    const p = w.offset
    const kind = buf[p + 3]! & 0xf0
    const source = sourceName(buf, p)
    if (kind === 0x10) {
      const glyphs = list(readU24LE(buf, p + 8))
      if (!glyphs) { warnings.push(`digits for widget ${refIndex} are missing`); return null }
      const spacingByte = buf[p + 13]!
      const unit = buf[p + 19] === 2 ? single(readU24LE(buf, p + 16)) : undefined
      return {
        kind: 'number', x, y, source, digits: Math.max(1, buf[p + 2]!), align: ALIGN[buf[p + 3]! & 3] ?? 'left',
        leadingZero: ((buf[p + 3]! >> 2) & 1) === 1, spacing: spacingByte >= 128 ? spacingByte - 256 : spacingByte, glyphs, unit,
      }
    }
    if (kind === 0x20) {
      const frames = list(readU24LE(buf, p + 8))
      if (!frames) { warnings.push(`frames for widget ${refIndex} are missing`); return null }
      const count = Math.max(0, Math.floor((w.length - 16) / 4))
      const values = Array.from({ length: count }, (_, i) => readI32LE(buf, p + 16 + i * 4))
      return { kind: 'list', x, y, source, values: values.length ? values : frames.map((_, i) => i), frames }
    }
    if (kind === 0x30) {
      const image = buf[p + 11] === 2 ? single(readU24LE(buf, p + 8)) : undefined
      if (!image) { warnings.push(`hand image for widget ${refIndex} is missing`); return null }
      const valueStart = readI32LE(buf, p + 12) / 256
      const angleStart = readI16LE(buf, p + 24) / 10
      return {
        kind: 'hand', x, y, source, image, pivotX: readU16LE(buf, p + 20), pivotY: readU16LE(buf, p + 22),
        valueStart, valueEnd: valueStart + readI32LE(buf, p + 16) / 256, angleStart, angleEnd: angleStart + readI16LE(buf, p + 26) / 10,
      }
    }
    if ((kind === 0x40 || kind === 0x50) && w.length >= 40) {
      const image = single(readU24LE(buf, p + 8))
      const background = single(readU24LE(buf, p + 12))
      if (!image || !background) { warnings.push(`images for progress widget ${refIndex} are missing`); return null }
      const valueStart = readI32LE(buf, p + 20) / 256
      const valueEnd = valueStart + readI32LE(buf, p + 24) / 256
      const width = readU16LE(buf, p + 38)
      if (kind === 0x40) {
        const angleStart = readI16LE(buf, p + 32) / 10
        return {
          kind: 'arc', x, y, source, image, background, pivotX: readU16LE(buf, p + 28), pivotY: readU16LE(buf, p + 30),
          valueStart, valueEnd, angleStart, angleEnd: angleStart + readI16LE(buf, p + 34) / 10, radius: readU16LE(buf, p + 36), width,
        }
      }
      return {
        kind: 'bar', x, y, source, image, background, valueStart, valueEnd,
        startX: readU16LE(buf, p + 28), startY: readU16LE(buf, p + 30), endX: readU16LE(buf, p + 32), endY: readU16LE(buf, p + 34), width,
      }
    }
    warnings.push(`widget kind 0x${kind.toString(16)} isn't drawn in previews`)
    return null
  }

  const out: DrawElement[] = []
  for (const base of face.definitions.filter((d) => d.type === 0)) {
    const el = element(buf[base.offset + 3]!, readU24LE(buf, base.offset), readI16LE(buf, base.offset + 4), readI16LE(buf, base.offset + 6))
    if (el) out.push(el)
  }
  return out
}

export function decodeFaceFile(buf: Uint8Array): DecodedFace {
  const info = inspectFace(buf)
  const warnings = [...info.warnings]
  const images: RgbaImage[] = []
  const files = new Map<string, PackedFile>()
  const styles: DecodedStyle[] = []
  const previewAt = (offset: number): RgbaImage | null => {
    if (!offset || offset === 0xffffffff || offset >= buf.length) return null
    try { return decodeImageBlock(buf, offset) } catch { return null }
  }
  if (info.header.namedFaces) {
    for (let i = 0; i < info.faces.length; i++) {
      const face = info.faces[i]!
      const kind = readU32LE(buf, face.header.offset + 0x58 + 0x44)
      if (kind === 1) continue
      const aodFace = info.faces[i + 1]
      const aodIsAod = aodFace ? readU32LE(buf, aodFace.header.offset + 0x58 + 0x44) === 1 : false
      styles.push({
        name: face.header.name ?? `Style ${styles.length + 1}`,
        normal: decodeFace(buf, face, images, files, warnings),
        aod: aodFace && aodIsAod ? decodeFace(buf, aodFace, images, files, warnings) : null,
        preview: previewAt(face.header.previewOffset),
      })
    }
  } else {
    const [normal, aod] = info.faces
    if (!normal) throw new Error('The face file has no faces')
    styles.push({
      name: 'Default',
      normal: decodeFace(buf, normal, images, files, warnings),
      aod: aod ? decodeFace(buf, aod, images, files, warnings) : null,
      preview: previewAt(info.header.previewOffset),
    })
  }
  return { id: info.header.id, name: info.header.name, styles, images, files: [...files.values()], warnings }
}
