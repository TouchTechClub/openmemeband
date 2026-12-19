// Links out of a project: nothing outside the project folder is packed into a face or uploaded with it.
import { mkdir, mkdtemp, rm, symlink, writeFile } from 'node:fs/promises'
import os from 'node:os'
import path from 'node:path'
import { unzipSync } from 'fflate'
import { afterAll, beforeAll, describe, expect, it } from 'vitest'
import { loadProject, ProjectError } from '../src/project.ts'
import { StoreError, zipSource } from '../src/store/client.ts'

const FACE = { formatVersion: 1, name: 'Links', author: 'Test', license: 'MIT', version: '1.0.0', lua: { entry: 'main.lua', mode: 'face' } }

describe('links out of a project', () => {
  let tmp: string
  let outside: string
  beforeAll(async () => {
    tmp = await mkdtemp(path.join(os.tmpdir(), 'facekit-links-'))
    outside = path.join(tmp, 'outside')
    await mkdir(outside)
    await writeFile(path.join(outside, 'main.lua'), '-- not the project\'s')
    await writeFile(path.join(outside, 'secret.txt'), 'TOP_SECRET')
    await writeFile(path.join(outside, 'face.json'), JSON.stringify(FACE))
  })
  afterAll(async () => { if (tmp) await rm(tmp, { recursive: true, force: true }) })

  /** A project with face.json, main.html, lua/main.lua and assets/a.txt, then `links` added (name → target). */
  const project = async (name: string, links: Record<string, string>, skip: string[] = []) => {
    const dir = path.join(tmp, name)
    await mkdir(dir)
    for (const sub of ['lua', 'assets', 'shared']) if (!skip.includes(sub)) await mkdir(path.join(dir, sub))
    const files: Record<string, string> = { 'face.json': JSON.stringify(FACE), 'main.html': '<div></div>', 'lua/main.lua': 'local lvgl = require("lvgl")', 'assets/a.txt': 'a', 'shared/b.txt': 'b' }
    for (const [rel, text] of Object.entries(files)) {
      if (skip.includes(rel.split('/')[0]!) || skip.includes(rel)) continue
      await writeFile(path.join(dir, rel), text)
    }
    for (const [rel, target] of Object.entries(links)) await symlink(target, path.join(dir, rel))
    return dir
  }

  it('refuses a lua/ folder, or a file in it, that leads outside the project', async () => {
    await expect(loadProject(await project('lua-dir', { lua: '../outside' }, ['lua']))).rejects.toThrow(/lua is a link to somewhere outside the project folder/)
    await expect(loadProject(await project('lua-file', { 'lua/secret.txt': '../../outside/secret.txt' }))).rejects.toThrow(ProjectError)
    await expect(loadProject(await project('face-json', { 'face.json': '../outside/face.json' }, ['face.json']))).rejects.toThrow(/face\.json is a link/)
    await expect(loadProject(await project('main-html', { 'main.html': '../outside/secret.txt' }, ['main.html']))).rejects.toThrow(/main\.html is a link/)
    await expect(loadProject(await project('lua-folder-link', { 'lua/more': '../shared' }))).rejects.toThrow(/lua\/more is a link to a folder/)
  })

  it('follows a link to a file inside the project', async () => {
    const loaded = await loadProject(await project('inside', { 'lua/b.txt': '../shared/b.txt' }))
    expect(loaded.luaFiles).toEqual(['b.txt', 'main.lua'])
  })

  it('refuses to upload anything that leads outside the project', async () => {
    await expect(zipSource(await project('zip-assets', { assets: '../outside' }, ['assets']))).rejects.toThrow(StoreError)
    await expect(zipSource(await project('zip-face', { 'face.json': '../outside/face.json' }, ['face.json']))).rejects.toThrow(/face\.json is a link/)
    await expect(zipSource(await project('zip-main', { 'main.html': '../outside/secret.txt' }, ['main.html']))).rejects.toThrow(/main\.html is a link/)
    await expect(zipSource(await project('zip-aod', { 'aod.html': '../outside/secret.txt' }))).rejects.toThrow(/aod\.html is a link/)
    await expect(zipSource(await project('zip-file', { 'assets/s.txt': '../../outside/secret.txt' }))).rejects.toThrow(/assets\/s\.txt is a link/)
    const zip = unzipSync(await zipSource(await project('zip-inside', { 'assets/b.txt': '../shared/b.txt' })))
    expect(Object.keys(zip).sort()).toEqual(['assets/a.txt', 'assets/b.txt', 'face.json', 'main.html'])
  })
})
