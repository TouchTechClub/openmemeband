import { existsSync } from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

let root: string | undefined

/** The facekit package folder (works from src/ and from dist/). */
export function packageRoot(): string {
  if (root) return root
  let dir = path.dirname(fileURLToPath(import.meta.url))
  while (!existsSync(path.join(dir, 'package.json')) || !existsSync(path.join(dir, 'fonts'))) {
    const up = path.dirname(dir)
    if (up === dir) throw new Error('Facekit package folder not found')
    dir = up
  }
  root = dir
  return root
}

export const assetPath = (rel: string): string => path.join(packageRoot(), rel)
