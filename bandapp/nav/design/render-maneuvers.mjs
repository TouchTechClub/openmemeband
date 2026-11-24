import { mkdir, readdir, readFile, writeFile } from 'node:fs/promises'
import { fileURLToPath } from 'node:url'
import sharp from 'sharp'

const sources = new URL('maneuvers/', import.meta.url)
const output = new URL('../src/common/maneuvers/', import.meta.url)
await mkdir(output, { recursive: true })
const files = (await readdir(sources)).filter(name => name.endsWith('.svg')).sort()
const width = 4 * 398
const height = Math.ceil(files.length / 4) * 226
const plates = []
const layers = []
for (const [i, file] of files.entries()) {
  const id = file.slice(0, -4)
  const svg = await readFile(new URL(file, sources), 'utf8')
  const x = (i % 4) * 398
  const y = Math.floor(i / 4) * 226
  for (const [j, color] of ['#ffffff', '#000000'].entries()) {
    const png = await sharp(Buffer.from(svg.replaceAll('currentColor', color)))
      // Truecolour with an alpha channel: the band draws a palette PNG's transparent pixels black.
      .ensureAlpha().png({ palette: false, compressionLevel: 9, adaptiveFiltering: true }).toBuffer()
    const path = fileURLToPath(new URL(id + (j ? '-dark.png' : '.png'), output))
    await writeFile(path, png)
    const cx = x + 103 + j * 192
    plates.push(`<circle cx="${cx}" cy="${y+96}" r="90" fill="${j ? '#3ee08f' : '#1a1a1a'}"/>`)
    layers.push({ input: png, left: cx - 64, top: y + 32 })
  }
  plates.push(`<text x="${x+199}" y="${y+212}" text-anchor="middle" fill="white" font-family="sans-serif" font-size="18">${id}</text>`)
}
const sheet = `<svg xmlns="http://www.w3.org/2000/svg" width="${width}" height="${height}"><rect width="100%" height="100%"/>${plates.join('')}</svg>`
await sharp(Buffer.from(sheet)).composite(layers).png({ palette: true, dither: 0 })
  .toFile(fileURLToPath(new URL('maneuvers-sheet.png', import.meta.url)))
