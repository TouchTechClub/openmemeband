// `facekit unpack`: writes every image of a face file as PNG, plus elements.json describing how they are placed.
import { mkdir, readFile, writeFile } from 'node:fs/promises'
import path from 'node:path'
import { toPng } from './compile/colours.ts'
import type { RgbaImage } from './format/image.ts'
import { decodeLvglImage } from './format/lvgl.ts'
import { decodeFaceFile } from './render/decode.ts'
import type { DrawElement } from './render/draw.ts'

export async function unpackFace(file: string, outDir: string): Promise<{ styles: number; images: number }> {
  const decoded = decodeFaceFile(new Uint8Array(await readFile(file)))
  await mkdir(outDir, { recursive: true })
  let count = 0
  const save = async (img: RgbaImage, rel: string): Promise<string> => {
    const p = path.join(outDir, rel)
    await mkdir(path.dirname(p), { recursive: true })
    await writeFile(p, await toPng(img))
    count++
    return rel
  }
  const describe = async (els: DrawElement[], dir: string): Promise<unknown[]> => Promise.all(els.map(async (el, i) => {
    const base = `${dir}/${String(i).padStart(2, '0')}-${el.kind}`
    if (el.kind === 'slot') {
      return {
        kind: 'slot', x: el.x, y: el.y, width: el.width, height: el.height,
        options: await Promise.all(el.options.map(async (o, j) => ({
          name: o.name, tapApp: o.tapApp ?? null,
          icon: await save(o.icon, `${base}/${j}-icon.png`), editFrame: await save(o.editFrame, `${base}/${j}-frame.png`),
          children: await describe(o.children, `${base}/${j}`),
        }))),
      }
    }
    if (el.kind === 'group') {
      return {
        kind: 'group', x: el.x, y: el.y, width: el.width, height: el.height, tapApp: el.tapApp ?? null, flex: el.flex ?? null,
        ...(el.script ? { script: el.script } : {}), children: await describe(el.children, base),
      }
    }
    if (el.kind === 'lua') return { kind: 'lua', x: el.x, y: el.y, script: el.script }
    if (el.kind === 'arc') {
      return {
        kind: 'arc', x: el.x, y: el.y, source: el.source, image: await save(el.image, `${base}.png`), background: await save(el.background, `${base}-background.png`),
        pivotX: el.pivotX, pivotY: el.pivotY, valueStart: el.valueStart, valueEnd: el.valueEnd, angleStart: el.angleStart, angleEnd: el.angleEnd, radius: el.radius, width: el.width,
      }
    }
    if (el.kind === 'bar') {
      return {
        kind: 'bar', x: el.x, y: el.y, source: el.source, image: await save(el.image, `${base}.png`), background: await save(el.background, `${base}-background.png`),
        valueStart: el.valueStart, valueEnd: el.valueEnd, startX: el.startX, startY: el.startY, endX: el.endX, endY: el.endY, width: el.width,
      }
    }
    if (el.kind === 'image') return { kind: 'image', x: el.x, y: el.y, image: await save(el.image, `${base}.png`) }
    if (el.kind === 'animation') {
      return {
        kind: 'animation', x: el.x, y: el.y, intervalMs: el.intervalMs, repeat: el.repeat,
        frames: await Promise.all(el.frames.map((f, j) => save(f, `${base}/${String(j).padStart(3, '0')}.png`))),
      }
    }
    if (el.kind === 'list') {
      return { kind: 'list', x: el.x, y: el.y, source: el.source, values: el.values, frames: await Promise.all(el.frames.map((f, j) => save(f, `${base}/${el.values[j]}.png`))) }
    }
    if (el.kind === 'hand') {
      return {
        kind: 'hand', x: el.x, y: el.y, source: el.source, image: await save(el.image, `${base}.png`), pivotX: el.pivotX, pivotY: el.pivotY,
        valueStart: el.valueStart, valueEnd: el.valueEnd, angleStart: el.angleStart, angleEnd: el.angleEnd,
      }
    }
    return {
      kind: 'number', x: el.x, y: el.y, source: el.source, digits: el.digits, align: el.align, leadingZero: el.leadingZero, spacing: el.spacing,
      glyphs: await Promise.all(el.glyphs.map((g, j) => save(g, `${base}/${j === 10 ? 'minus' : j}.png`))),
      unit: el.unit ? await save(el.unit, `${base}/unit.png`) : null,
    }
  }))
  // Packed files (Lua scripts and what they load) under files/, with LVGL images also as PNG.
  for (const file of decoded.files) {
    // Names come from the file: anything that could step out of files/ (.., an absolute path, a backslash or drive
    // that Windows reads as a separator) is skipped.
    if (!safeFileName(file.name)) continue
    const p = path.join(outDir, 'files', file.name)
    await mkdir(path.dirname(p), { recursive: true })
    await writeFile(p, file.body)
    if (file.name.endsWith('.bin') && file.body[0] === 0x19) {
      try { await save(decodeLvglImage(file.body), `files/${file.name.replace(/\.bin$/, '.png')}`) } catch { /* not an image */ }
    }
  }
  const styles = []
  for (const [i, s] of decoded.styles.entries()) {
    const dir = `style-${i}`
    styles.push({
      name: s.name,
      preview: s.preview ? await save(s.preview, `${dir}/preview.png`) : null,
      normal: await describe(s.normal, `${dir}/normal`),
      aod: s.aod ? await describe(s.aod, `${dir}/aod`) : null,
    })
  }
  await writeFile(path.join(outDir, 'elements.json'), `${JSON.stringify({ id: decoded.id, name: decoded.name, styles, warnings: decoded.warnings }, null, 2)}\n`)
  return { styles: decoded.styles.length, images: count }
}

/** A packed file's name that stays inside the folder it is written to, on any system. */
export function safeFileName(name: string): boolean {
  if (!name || /[\\:\0]/.test(name) || name.startsWith('/')) return false
  return name.split('/').every((part) => part !== '' && part !== '.' && part !== '..')
}
