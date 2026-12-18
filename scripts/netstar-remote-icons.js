'use strict'

// Writes the app's launcher icons: a black bolt on a white rounded tile, matching the NetStar menu
// glyph. Kept as plain Node (zlib plus a PNG writer) so the icons can be regenerated without an
// image library.

const fs = require('node:fs')
const path = require('node:path')
const zlib = require('node:zlib')

const ROOT = path.join(__dirname, '..')
const BG = [0xff, 0xff, 0xff]
const FG = [0x00, 0x00, 0x00]
const MARGIN = 0.10
const TILE = 1 - 2 * MARGIN
const RADIUS = TILE * 0.22

// Lightning bolt, in fractions of the icon.
const BOLT = [
  [0.57, 0.14],
  [0.28, 0.56],
  [0.46, 0.56],
  [0.40, 0.87],
  [0.72, 0.42],
  [0.52, 0.42],
]

function insideTile(x, y) {
  const dx = Math.max(MARGIN + RADIUS - x, 0, x - (1 - MARGIN - RADIUS))
  const dy = Math.max(MARGIN + RADIUS - y, 0, y - (1 - MARGIN - RADIUS))
  return dx * dx + dy * dy <= RADIUS * RADIUS
}

function inside(x, y) {
  const tx = (x - MARGIN) / TILE
  const ty = (y - MARGIN) / TILE
  let hit = false
  for (let index = 0, other = BOLT.length - 1; index < BOLT.length; other = index, index += 1) {
    const [xi, yi] = BOLT[index]
    const [xj, yj] = BOLT[other]
    if (yi > ty !== yj > ty && tx < ((xj - xi) * (ty - yi)) / (yj - yi) + xi) hit = !hit
  }
  return hit
}

const CRC = (() => {
  const table = new Uint32Array(256)
  for (let index = 0; index < 256; index += 1) {
    let value = index
    for (let bit = 0; bit < 8; bit += 1) value = value & 1 ? 0xedb88320 ^ (value >>> 1) : value >>> 1
    table[index] = value >>> 0
  }
  return table
})()

function crc32(buffer) {
  let value = 0xffffffff
  for (const byte of buffer) value = CRC[(value ^ byte) & 0xff] ^ (value >>> 8)
  return (value ^ 0xffffffff) >>> 0
}

function chunk(type, data) {
  const length = Buffer.alloc(4)
  length.writeUInt32BE(data.length, 0)
  const body = Buffer.concat([Buffer.from(type, 'ascii'), data])
  const crc = Buffer.alloc(4)
  crc.writeUInt32BE(crc32(body), 0)
  return Buffer.concat([length, body, crc])
}

function png(size) {
  const samples = 3
  const rows = []
  for (let y = 0; y < size; y += 1) {
    const row = Buffer.alloc(1 + size * 4)
    row[0] = 0 // no filter
    for (let x = 0; x < size; x += 1) {
      let tile = 0
      let covered = 0
      for (let sy = 0; sy < samples; sy += 1) {
        for (let sx = 0; sx < samples; sx += 1) {
          const px = (x + (sx + 0.5) / samples) / size
          const py = (y + (sy + 0.5) / samples) / size
          if (!insideTile(px, py)) continue
          tile += 1
          if (inside(px, py)) covered += 1
        }
      }
      const blend = tile ? covered / tile : 0
      const offset = 1 + x * 4
      for (let channel = 0; channel < 3; channel += 1) {
        row[offset + channel] = Math.round(BG[channel] + (FG[channel] - BG[channel]) * blend)
      }
      row[offset + 3] = Math.round((255 * tile) / (samples * samples))
    }
    rows.push(row)
  }
  const header = Buffer.alloc(13)
  header.writeUInt32BE(size, 0)
  header.writeUInt32BE(size, 4)
  header[8] = 8 // bit depth
  header[9] = 6 // RGBA
  return Buffer.concat([
    Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]),
    chunk('IHDR', header),
    chunk('IDAT', zlib.deflateSync(Buffer.concat(rows), { level: 9 })),
    chunk('IEND', Buffer.alloc(0)),
  ])
}

// One bitmap per screen density.
const MIPMAPS = { mdpi: 48, hdpi: 72, xhdpi: 96, xxhdpi: 144, xxxhdpi: 192 }
for (const [density, size] of Object.entries(MIPMAPS)) {
  const dir = path.join(ROOT, 'android', 'res', `mipmap-${density}`)
  fs.mkdirSync(dir, { recursive: true })
  const file = path.join(dir, 'ic_launcher.png')
  fs.writeFileSync(file, png(size))
  console.log(`wrote ${path.relative(process.cwd(), file)}`)
}
