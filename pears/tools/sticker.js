// Lamppost sticker (design/handoff-73.md §5): the station QR as a print-ready PDF at A6 (105 × 148 mm) and A5, 100 % K on white.
//
//   node tools/sticker.js --url 'brocast://station/<key>[?relay=<key>]' [--name 'Pier Nine'] [--get 'Get it free at …'] [--out DIR]
//   node tools/sticker.js --dir work/main-station        (reads the URL from the station's station-qr.html)
//
// Writes sticker-a6.pdf and sticker-a5.pdf (to --out, else --dir, else the current dir) and prints `STICKER-PDF <path>` for each.
// The code carries the station key and the relay key, so keep the PDFs out of the public repo.
//
// Two layers, so the app (Android PdfDocument / Canvas) can port the drawing later:
//   stickerLayout(...) -> a list of plain ops in millimetres on the A6 artboard (origin top left, y down): rect, frame, text.
//   pdfFromOps(...)    -> a tiny PDF writer (no dependencies); the standard Helvetica / Courier fonts, so nothing is embedded.
// A5 is the same layout scaled ×1.41 (148/105) and centred on the A5 page.
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import QR from 'qrcode'
import b4a from 'b4a'
import { nymOfKey } from '../engine/nym.js'

export const A6 = { w: 105, h: 148 }
export const A5 = { w: 148, h: 210 }

/** The station key (32 bytes) from a brocast://station/<hex> URL, or null. */
export function stationKeyOf (url) {
  const m = /^brocast:\/\/station\/([0-9a-f]{64})(?:[?#]|$)/i.exec(url)
  return m ? b4a.from(m[1], 'hex') : null
}

/**
 * The sticker as drawing ops on the A6 artboard, in mm. QR: error correction H, 62 mm including its 4-module quiet zone,
 * inside a 0.75 mm frame (3 px at the design's 4 px/mm). Everything stays at least 3 mm from the edge (cutter margin).
 */
export const GET_DEFAULT = 'Get the app: github.com/high-altitude-dog/brocast/releases/latest'
export function stickerLayout ({ url, name, words, get = GET_DEFAULT }) {
  const W = A6.w
  const cx = W / 2
  const ops = []
  const text = (x, y, s, size, font, align = 'center', tracking = 0) => ops.push({ op: 'text', x, y, s, size, font, align, tracking })

  // Header: wordmark left, SILENT DISCO tag right (baselines at 13.4 mm).
  text(8.2, 13.4, 'Brocast', 5.6, 'bold', 'left')
  ops.push({ op: 'frame', x: 70.6, y: 8.5, w: 26.3, h: 5.7, r: 0.9, stroke: 0.5 })
  text(70.6 + 26.3 / 2, 12.3, 'SILENT DISCO', 2.3, 'bold', 'center', 0.35)

  // Headline.
  text(cx, 24.7, 'Headphones on.', 6.2, 'bold')
  text(cx, 31.9, 'Same beat, same second.', 6.2, 'bold')

  // QR: symbol plus 4-module quiet zone = 62 mm, frame just outside it.
  const qr = QR.create(url, { errorCorrectionLevel: 'H' })
  const n = qr.modules.size
  const side = 62
  const mod = side / (n + 8)
  const qx = cx - side / 2
  const qy = 37.6
  const stroke = 0.75
  ops.push({ op: 'frame', x: qx - stroke / 2, y: qy - stroke / 2, w: side + stroke, h: side + stroke, r: 2, stroke })
  for (let r = 0; r < n; r++) {
    // One rect per horizontal run of dark modules keeps the PDF small and the edges exact.
    for (let c = 0; c < n; c++) {
      if (!qr.modules.get(r, c)) continue
      let e = c
      while (e + 1 < n && qr.modules.get(r, e + 1)) e++
      ops.push({ op: 'rect', x: qx + (c + 4) * mod, y: qy + (r + 4) * mod, w: (e - c + 1) * mod, h: mod })
      c = e
    }
  }

  // Under the QR: the station name (optional) and its derived-nym words in mono, then the copy.
  let y = qy + side + 9
  if (name) { text(cx, y, name, 4.4, 'bold'); y += 5.6 } else y += 1.5
  if (words && words.length) { text(cx, y, words.join(' · '), 3.1, 'mono'); y += 7.6 }
  text(cx, y, 'Scan with the Brocast app.', 2.75, 'regular'); y += 4.3
  text(cx, y, 'Download sets at home; play here with no Wi-Fi.', 2.75, 'regular'); y += 4.3
  if (get) text(cx, y, get, 2.4, 'regular')
  return { ops, version: qr.version, modules: n, moduleMm: mod, qr: { x: qx + 4 * mod, y: qy + 4 * mod, n } }
}

// ---- PDF writer ----

const PT = 72 / 25.4
// WinAnsi widths (/1000 em) for 32..126; Courier is 600 throughout.
const HELV = [278, 278, 355, 556, 556, 889, 667, 191, 333, 333, 389, 584, 278, 333, 278, 278, 556, 556, 556, 556, 556, 556, 556, 556, 556, 556, 278, 278, 584, 584, 584, 556, 1015, 667, 667, 722, 722, 667, 611, 778, 722, 278, 500, 667, 556, 833, 722, 778, 667, 778, 722, 667, 611, 722, 667, 944, 667, 667, 611, 278, 278, 278, 469, 556, 333, 556, 556, 500, 556, 556, 278, 556, 556, 222, 222, 500, 222, 833, 556, 556, 556, 556, 333, 500, 278, 556, 500, 722, 500, 500, 500, 334, 260, 334, 584]
const HELVB = [278, 333, 474, 556, 556, 889, 722, 238, 333, 333, 389, 584, 278, 333, 278, 278, 556, 556, 556, 556, 556, 556, 556, 556, 556, 556, 333, 333, 584, 584, 584, 611, 975, 722, 722, 722, 722, 667, 611, 778, 722, 278, 556, 722, 611, 833, 722, 778, 667, 778, 722, 667, 611, 722, 667, 944, 667, 667, 611, 333, 278, 333, 584, 556, 333, 556, 611, 556, 611, 556, 333, 611, 611, 278, 278, 556, 278, 889, 611, 611, 611, 611, 389, 556, 333, 611, 556, 778, 556, 556, 500, 389, 280, 389, 584]
const FONTS = { regular: ['F1', 'Helvetica', HELV], bold: ['F2', 'Helvetica-Bold', HELVB], mono: ['F3', 'Courier-Bold', null] }
const WINANSI = { '·': 0xb7, '…': 0x85, '–': 0x96, '—': 0x97, '‘': 0x91, '’': 0x92, '“': 0x93, '”': 0x94, '×': 0xd7, '•': 0x95 }

function winAnsi (s) {
  return [...s].map((ch) => {
    const c = ch.codePointAt(0)
    if (WINANSI[ch]) return WINANSI[ch]
    if (c >= 32 && c < 127) return c
    if (c >= 0xa0 && c <= 0xff) return c
    return 63 // '?'
  })
}
function widthEm (bytes, table) {
  let w = 0
  for (const b of bytes) w += table ? (b >= 32 && b < 127 ? table[b - 32] : b === 0x85 || b === 0x97 ? 1000 : b === 0x96 ? 556 : 278) : 600
  return w / 1000
}
const num = (v) => (Math.round(v * 1000) / 1000).toString()
const pdfStr = (bytes) => '(' + bytes.map((b) => b === 40 || b === 41 || b === 92 ? '\\' + String.fromCharCode(b) : b < 32 || b > 126 ? '\\' + b.toString(8).padStart(3, '0') : String.fromCharCode(b)).join('') + ')'

/** Ops (mm on the A6 artboard) -> PDF bytes for a page of `page` mm, artboard scaled by `scale` and centred. */
export function pdfFromOps (ops, page, scale = 1) {
  const pw = page.w * PT
  const ph = page.h * PT
  const ox = (page.w - A6.w * scale) / 2
  const oy = (page.h - A6.h * scale) / 2
  const X = (mm) => (ox + mm * scale) * PT
  const Y = (mm) => ph - (oy + mm * scale) * PT
  const L = (mm) => mm * scale * PT
  const out = ['0 0 0 1 k 0 0 0 1 K'] // 100 % K only, no rich black
  const rects = []
  for (const o of ops) {
    if (o.op === 'rect') rects.push(`${num(X(o.x))} ${num(Y(o.y + o.h))} ${num(L(o.w))} ${num(L(o.h))} re`)
  }
  if (rects.length) out.push(rects.join('\n'), 'f')
  for (const o of ops) {
    if (o.op === 'frame') {
      // Rounded rectangle stroke, centred on the given box edge.
      const x0 = X(o.x); const x1 = X(o.x + o.w); const y0 = Y(o.y + o.h); const y1 = Y(o.y); const r = L(o.r); const k = r * 0.5523
      out.push(`${num(L(o.stroke))} w`,
        `${num(x0 + r)} ${num(y0)} m ${num(x1 - r)} ${num(y0)} l ${num(x1 - r + k)} ${num(y0)} ${num(x1)} ${num(y0 + r - k)} ${num(x1)} ${num(y0 + r)} c`,
        `${num(x1)} ${num(y1 - r)} l ${num(x1)} ${num(y1 - r + k)} ${num(x1 - r + k)} ${num(y1)} ${num(x1 - r)} ${num(y1)} c`,
        `${num(x0 + r)} ${num(y1)} l ${num(x0 + r - k)} ${num(y1)} ${num(x0)} ${num(y1 - r + k)} ${num(x0)} ${num(y1 - r)} c`,
        `${num(x0)} ${num(y0 + r)} l ${num(x0)} ${num(y0 + r - k)} ${num(x0 + r - k)} ${num(y0)} ${num(x0 + r)} ${num(y0)} c h S`)
    } else if (o.op === 'text') {
      const [id, , table] = FONTS[o.font]
      const bytes = winAnsi(o.s)
      const size = L(o.size)
      const tc = L(o.tracking || 0)
      const w = widthEm(bytes, table) * size + tc * Math.max(0, bytes.length - 1)
      const x = o.align === 'center' ? X(o.x) - w / 2 : o.align === 'right' ? X(o.x) - w : X(o.x)
      out.push(`BT /${id} ${num(size)} Tf ${num(tc)} Tc ${num(x)} ${num(Y(o.y))} Td ${pdfStr(bytes)} Tj ET`)
    }
  }
  const content = out.join('\n')
  const objs = [
    '<< /Type /Catalog /Pages 2 0 R >>',
    '<< /Type /Pages /Kids [3 0 R] /Count 1 >>',
    `<< /Type /Page /Parent 2 0 R /MediaBox [0 0 ${num(pw)} ${num(ph)}] /TrimBox [0 0 ${num(pw)} ${num(ph)}] /Resources << /Font << ${Object.values(FONTS).map(([id], i) => `/${id} ${5 + i} 0 R`).join(' ')} >> >> /Contents 4 0 R >>`,
    `<< /Length ${Buffer.byteLength(content, 'latin1')} >>\nstream\n${content}\nendstream`,
    ...Object.values(FONTS).map(([, base]) => `<< /Type /Font /Subtype /Type1 /BaseFont /${base} /Encoding /WinAnsiEncoding >>`)
  ]
  let pdf = '%PDF-1.4\n%\xe2\xe3\xcf\xd3\n'
  const offsets = []
  objs.forEach((o, i) => { offsets.push(Buffer.byteLength(pdf, 'latin1')); pdf += `${i + 1} 0 obj\n${o}\nendobj\n` })
  const xref = Buffer.byteLength(pdf, 'latin1')
  pdf += `xref\n0 ${objs.length + 1}\n0000000000 65535 f \n` + offsets.map((o) => String(o).padStart(10, '0') + ' 00000 n \n').join('')
  pdf += `trailer\n<< /Size ${objs.length + 1} /Root 1 0 R /Info << /Producer (Brocast sticker.js) >> >>\nstartxref\n${xref}\n%%EOF\n`
  return Buffer.from(pdf, 'latin1')
}

/** Writes sticker-a6.pdf and sticker-a5.pdf into outDir; returns their paths and the layout. */
export function writeStickers ({ url, name, get, outDir }) {
  const key = stationKeyOf(url)
  if (!key) throw new Error('not a brocast://station/<64 hex> URL: ' + url)
  const words = nymOfKey(key)
  const layout = stickerLayout({ url, name, words, get })
  const a6 = path.join(outDir, 'sticker-a6.pdf')
  const a5 = path.join(outDir, 'sticker-a5.pdf')
  fs.writeFileSync(a6, pdfFromOps(layout.ops, A6, 1))
  fs.writeFileSync(a5, pdfFromOps(layout.ops, A5, Math.min(A5.w / A6.w, A5.h / A6.h)))
  return { a6, a5, layout }
}

/** The station URL from a station dir (station.js writes it into station-qr.html). */
export function urlFromDir (dir) {
  const html = fs.readFileSync(path.join(dir, 'station-qr.html'), 'utf8')
  const m = /brocast:\/\/station\/[0-9a-f]{64}(?:\?relay=[0-9a-f]+)?/i.exec(html)
  if (!m) throw new Error('no station URL in ' + path.join(dir, 'station-qr.html'))
  return m[0]
}

if (process.argv[1] && fileURLToPath(import.meta.url) === path.resolve(process.argv[1])) {
  const args = process.argv.slice(2)
  const arg = (k, d) => { const i = args.indexOf('--' + k); return i >= 0 ? args[i + 1] : d }
  const dir = arg('dir')
  const url = arg('url') || (dir && urlFromDir(dir))
  if (!url) { console.error('usage: node tools/sticker.js --url brocast://station/<key>[?relay=<key>] | --dir STATION_DIR [--name NAME] [--get TEXT] [--out DIR]'); process.exit(2) }
  const outDir = arg('out') || dir || '.'
  fs.mkdirSync(outDir, { recursive: true })
  const { a6, a5, layout } = writeStickers({ url, name: arg('name'), get: arg('get') ?? undefined, outDir })
  console.log(`QR version ${layout.version}-H, ${layout.modules} modules, ${layout.moduleMm.toFixed(3)} mm each at A6`)
  console.log('STICKER-PDF', a6)
  console.log('STICKER-PDF', a5)
}
