// The app icon (src/common/logo.png): a speech bubble in the Halo accent, with three black dots,
// on a black circle. Pure Node (zlib only), no downloads. Run with: node design/render-logo.mjs
//
// The band draws a palette PNG's transparent pixels black, so this writes truecolour + alpha
// (RGBA, colour type 6) like every bundled PNG (bandapp/README.md).
import { deflateSync } from 'node:zlib'
import { writeFileSync } from 'node:fs'

const SIZE = 192 // same as the other apps' logos
const ACCENT = [0x3e, 0xe0, 0x8f]
const BLACK = [0, 0, 0]

// The bubble: a rounded rectangle with a tail at the bottom left. Pixel units.
const BX = 44
const BY = 52
const BW = 104
const BH = 72
const BR = 24
const TAIL = [[62, 118], [92, 118], [58, 146]]
const DOT_R = 7.5
const DOTS = [[70, 88], [96, 88], [122, 88]]

function inRoundRect(x, y) {
  if (x < BX || x > BX + BW || y < BY || y > BY + BH) return false
  const cx = Math.min(Math.max(x, BX + BR), BX + BW - BR)
  const cy = Math.min(Math.max(y, BY + BR), BY + BH - BR)
  return (x - cx) ** 2 + (y - cy) ** 2 <= BR * BR
}

function inTriangle(x, y) {
  const [a, b, c] = TAIL
  const s = (p, q) => (x - q[0]) * (p[1] - q[1]) - (p[0] - q[0]) * (y - q[1])
  const d1 = s(a, b)
  const d2 = s(b, c)
  const d3 = s(c, a)
  return !((d1 < 0 || d2 < 0 || d3 < 0) && (d1 > 0 || d2 > 0 || d3 > 0))
}

function inDot(x, y) {
  return DOTS.some(([dx, dy]) => (x - dx) ** 2 + (y - dy) ** 2 <= DOT_R * DOT_R)
}

// 4 x 4 supersampling: alpha from the circle, colour mixed between the accent and black.
const SS = 4
const R = SIZE / 2
const pixels = Buffer.alloc(SIZE * SIZE * 4)
for (let y = 0; y < SIZE; y++) {
  for (let x = 0; x < SIZE; x++) {
    let inside = 0
    let lit = 0
    for (let sy = 0; sy < SS; sy++) {
      for (let sx = 0; sx < SS; sx++) {
        const px = x + (sx + 0.5) / SS
        const py = y + (sy + 0.5) / SS
        if ((px - R) ** 2 + (py - R) ** 2 <= R * R) inside++
        if ((inRoundRect(px, py) || inTriangle(px, py)) && !inDot(px, py)) lit++
      }
    }
    const f = lit / (SS * SS)
    const o = (y * SIZE + x) * 4
    for (let k = 0; k < 3; k++) pixels[o + k] = Math.round(ACCENT[k] * f + BLACK[k] * (1 - f))
    pixels[o + 3] = Math.round((255 * inside) / (SS * SS))
  }
}

const CRC_TABLE = new Int32Array(256).map((_, n) => {
  let c = n
  for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1
  return c
})
function crc32(buf) {
  let c = -1
  for (const b of buf) c = CRC_TABLE[(c ^ b) & 0xff] ^ (c >>> 8)
  return (c ^ -1) >>> 0
}
function chunk(type, data) {
  const len = Buffer.alloc(4)
  len.writeUInt32BE(data.length)
  const body = Buffer.concat([Buffer.from(type, 'ascii'), data])
  const crc = Buffer.alloc(4)
  crc.writeUInt32BE(crc32(body))
  return Buffer.concat([len, body, crc])
}

const ihdr = Buffer.alloc(13)
ihdr.writeUInt32BE(SIZE, 0)
ihdr.writeUInt32BE(SIZE, 4)
ihdr[8] = 8 // bit depth
ihdr[9] = 6 // RGBA
const raw = Buffer.alloc(SIZE * (SIZE * 4 + 1))
for (let y = 0; y < SIZE; y++) {
  raw[y * (SIZE * 4 + 1)] = 0 // filter: none
  pixels.copy(raw, y * (SIZE * 4 + 1) + 1, y * SIZE * 4, (y + 1) * SIZE * 4)
}
const png = Buffer.concat([
  Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]),
  chunk('IHDR', ihdr),
  chunk('IDAT', deflateSync(raw, { level: 9 })),
  chunk('IEND', Buffer.alloc(0)),
])
const out = new URL('../src/common/logo.png', import.meta.url).pathname
writeFileSync(out, png)
console.log('ok', out, png.length, 'bytes')
