// Build targets: one screen size plus face format each (targets.json, the list the store builder reads too).
import { readFileSync } from 'node:fs'
import { z } from 'zod'
import { assetPath } from './paths.ts'

const targetSchema = z.object({
  /** `<kind>-<width>x<height>`, e.g. band-192x490, or band11-212x520 for the Band 11 editor. */
  id: z.string().regex(/^(band|band11|watch)-\d+x\d+$/),
  width: z.number().int().positive(),
  height: z.number().int().positive(),
  /** capsule: fully rounded ends (radius = width / 2); rounded-rectangle: corners of `radius`. */
  shape: z.enum(['capsule', 'rounded-rectangle']),
  radius: z.number().int().nonnegative(),
  devices: z.array(z.string().min(1)).min(1),
  kind: z.enum(['band', 'watch']),
  /** Whether a face built for this target has been installed and checked on one of its devices. */
  testedOnDevice: z.boolean(),
  /** Size of the small preview embedded in the face file (the device's face list shows it). */
  preview: z.object({ width: z.number().int().positive(), height: z.number().int().positive() }).strict(),
  /**
   * band10: Facekit's Band 10 layout (one-style faces in the plain layout, styles and slots in named records).
   * named: every face in named records with the header values the device's own faces use.
   */
  records: z.enum(['band10', 'named']),
  /** Only 256-colour palette images (no 32-bit pixels). */
  paletteOnly: z.boolean(),
  /** Lua scripts run on this target. */
  lua: z.boolean(),
}).strict()

export type Target = z.infer<typeof targetSchema>

/** The parts of a target that drawing and masking need. */
export type ScreenGeometry = Pick<Target, 'width' | 'height' | 'shape' | 'radius'>

function load(): Target[] {
  const list = z.array(targetSchema).min(1).parse(JSON.parse(readFileSync(assetPath('targets.json'), 'utf8')))
  const ids = new Set<string>()
  for (const t of list) {
    if (ids.has(t.id)) throw new Error(`targets.json: "${t.id}" is listed twice`)
    ids.add(t.id)
    const prefix = t.kind === 'band' && t.id === 'band11-212x520' ? 'band11' : t.kind
    if (t.id !== `${prefix}-${t.width}x${t.height}`) throw new Error(`targets.json: "${t.id}" doesn't match its kind and size`)
    if (t.shape === 'capsule' && t.radius !== Math.min(t.width, t.height) / 2) throw new Error(`targets.json: "${t.id}" is a capsule, so its radius is half its width`)
  }
  return list
}

/** Every target, in the order of targets.json. */
export const TARGETS: readonly Target[] = load()

/** What a face builds for when face.json has no "targets": the Smart Band 10 and 11. */
export const DEFAULT_TARGET_ID = 'band-212x520'

export const TARGET_IDS = TARGETS.map((t) => t.id) as [string, ...string[]]

const byId = new Map(TARGETS.map((t) => [t.id, t]))

export function targetById(id: string): Target {
  const t = byId.get(id)
  if (!t) throw new Error(`Unknown target "${id}". Known: ${TARGET_IDS.join(', ')}`)
  return t
}

/** The screen a face is laid out on when it isn't responsive (and the Band 10's own). */
export const DESIGN_SCREEN: ScreenGeometry = targetById(DEFAULT_TARGET_ID)

/** Corner radius in pixels, never more than half the shorter side. */
export function cornerRadius(screen: ScreenGeometry): number {
  return Math.min(screen.radius, screen.width / 2, screen.height / 2)
}

/** Whether pixel (x, y) (its centre) is on the screen. */
export function onScreen(screen: ScreenGeometry, x: number, y: number): boolean {
  const px = x + 0.5
  const py = y + 0.5
  if (px < 0 || py < 0 || px > screen.width || py > screen.height) return false
  const r = cornerRadius(screen)
  const cx = Math.min(Math.max(px, r), screen.width - r)
  const cy = Math.min(Math.max(py, r), screen.height - r)
  return (px - cx) ** 2 + (py - cy) ** 2 <= r * r
}

/** Whether a box lies wholly on the screen (the screen is convex, so its corners decide). */
export function boxOnScreen(screen: ScreenGeometry, box: { x: number; y: number; width: number; height: number }): boolean {
  const x1 = box.x + Math.max(1, box.width) - 1
  const y1 = box.y + Math.max(1, box.height) - 1
  return [[box.x, box.y], [x1, box.y], [box.x, y1], [x1, y1]].every(([x, y]) => onScreen(screen, x!, y!))
}

/** How a 212×520 layout fits another screen: scaled to fit, centred. */
export function fitTransform(from: ScreenGeometry, to: ScreenGeometry): { scale: number; dx: number; dy: number } {
  const scale = Math.min(to.width / from.width, to.height / from.height)
  return { scale, dx: (to.width - from.width * scale) / 2, dy: (to.height - from.height * scale) / 2 }
}
