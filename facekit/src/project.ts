// A face source project: face.json + main.html (+ aod.html) + assets/. See docs/community-store.md §1 and README.md.
import { readdir, readFile, realpath, stat } from 'node:fs/promises'
import path from 'node:path'
import { z } from 'zod'
import { DEFAULT_TARGET_ID, TARGET_IDS } from './targets.ts'

export const MAX_STYLES = 8
export const MAX_FACE_BYTES = 6 * 1024 * 1024
export const WARN_FACE_BYTES = 2 * 1024 * 1024

const cssVarName = z.string().regex(/^--[a-zA-Z0-9_-]+$/, 'CSS custom property names start with --')

export const faceJsonSchema = z.object({
  $schema: z.string().optional(),
  formatVersion: z.literal(1),
  name: z.string().trim().min(1).max(40),
  description: z.string().max(500).optional(),
  author: z.string().trim().min(1).max(60),
  license: z.string().trim().min(1).max(60),
  tags: z.array(z.string().trim().min(1).max(24)).max(8).optional(),
  version: z.string().regex(/^\d+\.\d+\.\d+$/, 'version is major.minor.patch, like 1.0.0'),
  id: z.string().regex(/^[1-9]\d{8}$/, 'id is 9 digits, not starting with 0').optional(),
  store: z.object({ slug: z.string().regex(/^[a-z0-9][a-z0-9-]{1,47}$/) }).strict().optional(),
  /** Screens to build for (targets.json). Default: ["band-212x520"], the Smart Band 10 and 11. */
  targets: z.array(z.enum(TARGET_IDS)).min(1).refine((ids) => new Set(ids).size === ids.length, 'list each target once').optional(),
  /**
   * false (default): the HTML is laid out for 212×520, and other targets get that layout scaled to fit.
   * true: the HTML is rendered at every target's own size (data-target, --omb-screen-* and media queries tell it which).
   */
  responsive: z.boolean().optional(),
  lua: z.object({
    entry: z.string().regex(/^[A-Za-z0-9_-]+\.lua$/, 'entry is a .lua file name in lua/, like main.lua').default('main.lua'),
    mode: z.enum(['face', 'app']),
  }).strict().optional(),
  styles: z.array(z.object({
    name: z.string().trim().min(1).max(20),
    vars: z.record(cssVarName, z.string().max(200)),
  }).strict()).max(MAX_STYLES).optional(),
}).strict()

export type FaceJson = z.infer<typeof faceJsonSchema>

export interface Project {
  dir: string
  face: FaceJson
  main: string
  aod?: string
  /** Files under lua/ (relative paths, '/'-separated) when face.json has a "lua" block. */
  luaFiles?: string[]
}

export class ProjectError extends Error {}

export async function exists(file: string): Promise<boolean> {
  try {
    await stat(file)
    return true
  } catch {
    return false
  }
}

/** Whether `file` lands inside the project folder `root`, following links. A file that doesn't exist counts as inside. */
async function insideProject(root: string, file: string): Promise<boolean> {
  let real: string
  try {
    real = await realpath(file)
  } catch {
    return true
  }
  const realRoot = await realpath(root)
  return real.startsWith(realRoot + path.sep)
}

/** Throws unless `rel` (a file or folder in the project) lands inside the project folder, also by way of links. */
export async function checkInsideProject(root: string, rel: string): Promise<void> {
  if (!(await insideProject(root, path.join(root, rel)))) throw new ProjectError(`${rel} is a link to somewhere outside the project folder; copy the file into the project instead`)
}

/**
 * Every file under the project folder `rel` (lua/, assets/), as '/'-separated paths relative to it, sorted. Hidden
 * files and folders are left out. A link is followed only to a file inside the project; a link out of the project or
 * to a folder is an error, so nothing outside the project is ever packed or uploaded.
 */
export async function projectFiles(root: string, rel: string): Promise<string[]> {
  await checkInsideProject(root, rel)
  const out: string[] = []
  const walk = async (sub: string): Promise<void> => {
    for (const entry of await readdir(path.join(root, rel, sub), { withFileTypes: true })) {
      if (entry.name.startsWith('.')) continue
      const child = sub ? `${sub}/${entry.name}` : entry.name
      if (entry.isSymbolicLink()) {
        await checkInsideProject(root, `${rel}/${child}`)
        let target
        try {
          target = await stat(path.join(root, rel, child))
        } catch {
          throw new ProjectError(`${rel}/${child} is a broken link`)
        }
        if (target.isDirectory()) throw new ProjectError(`${rel}/${child} is a link to a folder; copy the folder into the project instead`)
        if (target.isFile()) out.push(child)
      } else if (entry.isDirectory()) {
        await walk(child)
      } else if (entry.isFile()) {
        out.push(child)
      }
    }
  }
  await walk('')
  return out.sort()
}

export async function loadProject(dir: string): Promise<Project> {
  const abs = path.resolve(dir)
  const faceFile = path.join(abs, 'face.json')
  if (!(await exists(faceFile))) throw new ProjectError(`${faceFile} not found. Run \`facekit init ${dir}\` to start a face.`)
  for (const name of ['face.json', 'main.html', 'aod.html']) await checkInsideProject(abs, name)
  let json: unknown
  try {
    json = JSON.parse(await readFile(faceFile, 'utf8'))
  } catch (error) {
    throw new ProjectError(`face.json is not valid JSON: ${(error as Error).message}`)
  }
  const parsed = faceJsonSchema.safeParse(json)
  if (!parsed.success) {
    throw new ProjectError(`face.json: ${parsed.error.issues.map((i) => `${i.path.join('.') || '(root)'}: ${i.message}`).join('; ')}`)
  }
  const main = path.join(abs, 'main.html')
  if (!(await exists(main))) throw new ProjectError('main.html not found')
  const aod = path.join(abs, 'aod.html')
  const names = (parsed.data.styles ?? []).map((s) => s.name)
  if (new Set(names).size !== names.length) throw new ProjectError('face.json: style names must be different')
  let luaFiles: string[] | undefined
  if (parsed.data.lua) {
    const luaDir = path.join(abs, 'lua')
    if (!(await exists(luaDir))) throw new ProjectError('face.json has "lua" but there is no lua/ folder')
    luaFiles = await projectFiles(abs, 'lua')
    if (!luaFiles.includes(parsed.data.lua.entry)) throw new ProjectError(`lua/${parsed.data.lua.entry} not found`)
  }
  return { dir: abs, face: parsed.data, main, aod: (await exists(aod)) ? aod : undefined, ...(luaFiles ? { luaFiles } : {}) }
}

export function randomFaceId(): string {
  return String(100_000_000 + Math.floor(Math.random() * 900_000_000))
}

/** The targets a face builds for (face.json "targets", or the default). */
export function targetsOf(face: FaceJson): string[] {
  return face.targets?.length ? face.targets : [DEFAULT_TARGET_ID]
}

/** Style list with at least one entry (a face without styles has one unnamed style). */
export function stylesOf(face: FaceJson): { name: string; vars: Record<string, string> }[] {
  return face.styles?.length ? face.styles : [{ name: 'Default', vars: {} }]
}

/** face.json as a JSON Schema document (schema/face.schema.json is generated from this). */
export function faceJsonSchemaDocument(): Record<string, unknown> {
  return {
    ...z.toJSONSchema(faceJsonSchema, { target: 'draft-2020-12', io: 'input' }),
    $id: 'https://store.omb.touchtech.club/schema/face.schema.json',
    title: 'OpenMemeBand face source (face.json)',
  }
}
