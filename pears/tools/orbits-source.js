// Where a station gets the satellites' orbits (engine/orbits.js; docs/orbits.md): the merged broadcast navigation file of the IGS, from Germany's Federal
// Agency for Cartography and Geodesy (BKG), about 1.3 MB, freshened every 15 minutes there. Asked for a few times a day. No account, and nothing about the station is sent.
//
//   node tools/orbits-source.js [FILE.rnx|FILE.rnx.gz]    says what would be passed on, from that file or from the service
import fs from 'fs'
import zlib from 'zlib'
import { fileURLToPath } from 'url'
import { readRinex, pick, pack, gpsTime } from '../engine/orbits.js'

const BASE = 'https://igs.bkg.bund.de/root_ftp/IGS/BRDC/'
const GZ_MAX = 8e6
const TEXT_MAX = 60e6
export const EVERY_MS = 6 * 3600e3
export const LEAST = 40 // satellites: with fewer, something is wrong with the file, and phones keep what they have

/** The record's body from a file's bytes, or an Error that says why not. [now]: Unix ms. */
export function fromBytes (bytes, now) {
  const raw = bytes[0] === 0x1f && bytes[1] === 0x8b ? zlib.gunzipSync(bytes, { maxOutputLength: TEXT_MAX }) : bytes
  const { leap, sets } = readRinex(raw.toString('latin1'))
  if (!leap) throw new Error('no leap seconds in the file')
  const made = Math.floor(gpsTime(now / 1000, leap)); const best = pick(sets, made)
  if (best.length < LEAST) throw new Error('only ' + best.length + ' satellites')
  return { body: pack(best, made, leap), best, made }
}

/** The day's file; just after midnight UTC, when there's little in it yet, the day before's. */
export async function fetchOrbits (now = Date.now(), get = fetch) {
  let last = null
  for (const ms of new Date(now).getUTCHours() < 3 ? [now - 86400e3, now] : [now, now - 86400e3]) {
    const d = new Date(ms); const y = d.getUTCFullYear(); const doy = String(Math.floor((Date.UTC(y, d.getUTCMonth(), d.getUTCDate()) - Date.UTC(y, 0, 1)) / 86400e3) + 1).padStart(3, '0')
    try {
      const res = await get(`${BASE}${y}/${doy}/BRDC00WRD_S_${y}${doy}0000_01D_MN.rnx.gz`, { signal: AbortSignal.timeout(60000), headers: { 'User-Agent': 'orbits-source' } })
      if (!res.ok) throw new Error('answer ' + res.status)
      if (Number(res.headers.get('content-length')) > GZ_MAX) throw new Error('too long')
      const bytes = Buffer.from(await res.arrayBuffer())
      if (bytes.length > GZ_MAX) throw new Error('too long')
      return fromBytes(bytes, now)
    } catch (e) { last = e }
  }
  throw last
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  const file = process.argv[2]
  const r = file ? fromBytes(fs.readFileSync(file), process.argv[3] ? Date.parse(process.argv[3]) : Date.now()) : await fetchOrbits()
  console.log(r.best.length + ' satellites (' + r.best.filter((s) => s.sys === 1).length + ' GPS), ' + r.body.length + ' bytes, oldest ' + ((r.made - Math.min(...r.best.map((s) => s.toe))) / 3600).toFixed(1) + ' h')
  if (process.argv[4]) fs.writeFileSync(process.argv[4], r.body)
}
