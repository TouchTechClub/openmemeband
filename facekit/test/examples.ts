// The full checks for one bundled example or template, shared by the tests that build them. Each example is
// built in its own test file, so vitest builds them side by side.
import { createHash } from 'node:crypto'
import { existsSync } from 'node:fs'
import { mkdtemp, readFile, rm } from 'node:fs/promises'
import os from 'node:os'
import path from 'node:path'
import { chromium, type Browser } from 'playwright-core'
import { afterAll, beforeAll, describe, expect, it } from 'vitest'
import { buildProject, type BuildResult } from '../src/build.ts'
import { launchBrowser } from '../src/compile/html.ts'
import { inspectFace } from '../src/format/binary.ts'
import type { RgbaImage } from '../src/format/image.ts'
import { readPng } from '../src/compile/colours.ts'
import { targetById, type ScreenGeometry } from '../src/targets.ts'

export const ROOT = path.resolve(import.meta.dirname, '..')
export const haveChromium = !!process.env.FACEKIT_CHROMIUM || existsSync(chromium.executablePath())

/** A browser and a folder for one test file's builds; `stopBuilds` closes and removes them. */
export const startBuilds = async () => ({ browser: await launchBrowser(), tmp: await mkdtemp(path.join(os.tmpdir(), 'facekit-test-')) })
export const stopBuilds = async (browser: Browser | undefined, tmp: string | undefined) => {
  await browser?.close()
  if (tmp) await rm(tmp, { recursive: true, force: true })
}

const alpha = (img: RgbaImage, x: number, y: number) => img.rgba[(y * img.width + x) * 4 + 3]!
/** The pill shape at full size (212×520), or at the small embedded preview's 106×260. */
const pillMasked = (img: RgbaImage, size: [number, number] = [212, 520]) => {
  expect([img.width, img.height]).toEqual(size)
  const [w, h] = size
  const k = w / 212
  for (const [x, y] of [[0, 0], [w - 1, 0], [0, h - 1], [w - 1, h - 1], [Math.round(5 * k), Math.round(30 * k)]]) expect(alpha(img, x!, y!)).toBe(0)
  expect(alpha(img, w >> 1, h >> 1)).toBe(255)
}

/** A full-screen picture cut to a target's shape: transparent outside its corners, opaque in the middle. */
const shapeMasked = (img: RgbaImage, screen: ScreenGeometry) => {
  expect([img.width, img.height]).toEqual([screen.width, screen.height])
  const { width: w, height: h } = screen
  for (const [x, y] of [[0, 0], [w - 1, 0], [0, h - 1], [w - 1, h - 1]]) expect(alpha(img, x!, y!)).toBe(0)
  expect(alpha(img, w >> 1, h >> 1)).toBe(255)
}

export interface Example { dir: string; id: string; styles: string[]; targets: string[] }
export const targetFiles = (target: string, styles: string[]) => ['face.face', ...styles.map((_, i) => `preview-${i}.png`), 'preview-aod.png', 'sheet.png', 'frames.png'].map((f) => `${target}/${f}`)

/** Checks an example that `result` returns the build of. */
export const checkExample = (c: Example, result: () => BuildResult) => {
  describe(c.dir, () => {
    it('builds without errors', () => {
      const r = result()
      expect(r.report.errors).toEqual([])
      expect(r.ok).toBe(true)
      expect(r.report.styles).toEqual(c.styles)
      expect(r.report.hasAod).toBe(true)
      expect(r.report.warnings).toEqual([])
      expect(r.report.formatVersion).toBe(2)
      expect(r.report.files).toEqual(c.targets.flatMap((t) => targetFiles(t, c.styles)))
      expect(r.report.targets.map((t) => [t.id, t.ok, t.errors, t.warnings])).toEqual(c.targets.map((t) => [t, true, [], []]))
      // No face file outside the target folders: each one only suits its own devices.
      expect(existsSync(path.join(r.outDir, 'face.face'))).toBe(false)
    })

    it('writes the face files the report describes', async () => {
      const r = result()
      for (const t of r.report.targets) {
        const face = await readFile(path.join(r.outDir, t.id, 'face.face'))
        expect(face.length).toBe(t.size)
        expect(face.length).toBeLessThanOrEqual(6 * 1024 * 1024)
        expect(createHash('sha256').update(face).digest('hex')).toBe(t.sha256)
      }
      expect([r.report.size, r.report.sha256]).toEqual([r.report.targets[0]!.size, r.report.targets[0]!.sha256])
    })

    it('has the ID, the styles and the style-picker header', async () => {
      const r = result()
      const face = r.face!
      const view = new DataView(face.buffer, face.byteOffset, face.byteLength)
      expect(view.getUint16(0x1e, true)).toBe(Math.max(14, 2 * c.styles.length + 2))
      const inspection = inspectFace(face)
      expect(inspection.warnings).toEqual([])
      expect(r.decoded!.id).toBe(c.id)
      expect(r.decoded!.styles.map((s) => s.name)).toEqual(c.styles)
      expect(r.decoded!.warnings).toEqual([])
    })

    it('decodes every image', () => {
      const d = result().decoded!
      expect(d.images.length).toBeGreaterThan(10)
      for (const img of d.images) {
        expect(img.width).toBeGreaterThan(0)
        expect(img.height).toBeGreaterThan(0)
        expect(img.rgba.length).toBe(img.width * img.height * 4)
      }
      for (const s of d.styles) {
        expect(s.normal.length).toBeGreaterThan(1)
        expect(s.aod?.length).toBeGreaterThan(0)
      }
    })

    it('masks full-screen layers and previews to the pill', async () => {
      const r = result()
      for (const s of r.decoded!.styles) {
        pillMasked(s.preview!, [106, 260])
        const bg = s.normal[0]!
        expect(bg.kind).toBe('image')
        if (bg.kind === 'image') pillMasked(bg.image)
      }
      pillMasked(await readPng(path.join(r.outDir, 'band-212x520', 'preview-0.png')))
    })

    if (c.targets.length > 1) {
      it('builds the other targets at their own size, in the layout their devices use', () => {
        const r = result()
        for (const t of r.targets.slice(1)) {
          const target = targetById(t.id)
          const face = t.face!
          const view = new DataView(face.buffer, face.byteOffset, face.byteLength)
          expect(view.getUint32(0x04, true)).toBe(0x10000)
          expect(view.getUint32(0x14, true)).toBe(0x10000)
          expect(view.getUint16(0x1e, true)).toBe(6) // styles + always-on
          const inspection = inspectFace(face)
          expect(inspection.warnings).toEqual([])
          expect(inspection.header.namedFaces).toBe(true)
          // Palette images only, as these devices' own faces.
          const images = inspection.faces.flatMap((f) => f.definitions).filter((d) => d.type === 2 || d.type === 3)
          expect(images.length).toBeGreaterThan(0)
          expect(images.every((d) => face[d.offset] === 0x10)).toBe(true)
          expect(t.decoded!.styles.map((s) => s.name)).toEqual(c.styles)
          for (const s of t.decoded!.styles) {
            expect([s.preview!.width, s.preview!.height]).toEqual([target.preview.width, target.preview.height])
            const bg = s.normal[0]!
            if (bg.kind === 'image') shapeMasked(bg.image, target)
          }
        }
      })
    }
  })
}

/** Builds an example in a browser of its own, then checks it. */
export const testExample = (c: Example) => {
  describe.skipIf(!haveChromium)('facekit build', () => {
    let browser: Browser
    let tmp: string
    let built: BuildResult

    beforeAll(async () => {
      ({ browser, tmp } = await startBuilds())
      built = await buildProject(path.join(ROOT, c.dir), { id: c.id, out: path.join(tmp, 'out'), browser })
    })
    afterAll(() => stopBuilds(browser, tmp))

    checkExample(c, () => built)
  })
}
