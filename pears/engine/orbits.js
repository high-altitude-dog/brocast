// Where the GPS and Galileo satellites are, for phones that hear only a few of them (BL-170; docs/orbits.md).
//
// A phone that starts cold waits minutes for each satellite to say where it is. The station fetches the same words from a public service a few times a day
// and passes them on here: about 4.6 KB, signed by the station's key. A copy from any peer is as good, and it stays useful for days: after one day the
// satellites are within 1 km of where it says, after six days within 16 km.
//
// The record is checked for sense as well as for its signature, so not even the station can put a satellite where none can be. What it's used for, and
// what it can't move, is in docs/orbits.md. Messages 10 (when mine was made) and 11 (a record) of the gossip channel. Bare-compatible.
import c from 'compact-encoding'
import crypto from 'hypercore-crypto'
import b4a from 'b4a'
import fs from '#fs'
import { guarded } from './guard.js'

const CONTEXT = b4a.from('brocast/orbits/1')
const HEAD = 12
export const EACH = 78 // bytes a satellite
export const MOST = 70 // satellites
export const BODY_MAX = HEAD + EACH * MOST
export const KEEP_S = 14 * 86400 // an older one isn't passed on
const EPOCH = 315964800 // 6 January 1980, where GPS time starts, in Unix seconds
const SYSTEM = { G: 1, E: 6 } // as Android numbers them
const SEMI = Math.PI // the satellites give angles in half turns
// Each number after the times: its name, and what one step is worth, as the satellites send it or finer.
const FIELDS = [
  ['af0', 2 ** -34], ['af1', 2 ** -46], ['m0', SEMI * 2 ** -31], ['dn', SEMI * 2 ** -43], ['e', 2 ** -33], ['sqrtA', 2 ** -19], ['om0', SEMI * 2 ** -31], ['i0', SEMI * 2 ** -31], ['w', SEMI * 2 ** -31],
  ['omd', SEMI * 2 ** -43], ['idot', SEMI * 2 ** -43], ['cuc', 2 ** -31], ['cus', 2 ** -31], ['cic', 2 ** -31], ['cis', 2 ** -31], ['crc', 2 ** -5], ['crs', 2 ** -5]
]
const PLUS = new Set(['e', 'sqrtA']) // never below nothing, so they use the whole range

/** GPS time in seconds, from Unix seconds. */
export const gpsTime = (unixS, leap) => unixS - EPOCH + leap

/** The satellites' own words in a RINEX 3 navigation file: { leap, sets: [{ sys, sv, toe, toc, health, af0, ... }] }. GPS and Galileo; the others are passed over. */
export function readRinex (text) {
  const lines = text.split('\n')
  const start = lines.findIndex((l) => l.includes('END OF HEADER')) + 1
  if (!start || !/^\s*3\.\d/.test(lines[0])) throw new Error('not a RINEX 3 navigation file')
  const leap = parseInt(lines.slice(0, start).find((l) => l.slice(60).startsWith('LEAP SECONDS')) ?? '', 10)
  const num = (l, at) => { const s = (l ?? '').slice(at, at + 19).replace(/[dD]/, 'e').trim(); return s === '' ? 0 : Number(s) }
  const sets = []
  for (let i = start; i < lines.length; i++) {
    const id = /^([GE])(\d\d) (\d{4}) (\d\d) (\d\d) (\d\d) (\d\d) (\d\d)/.exec(lines[i])
    if (!id) continue
    const [, s, sv, y, mo, d, h, mi, sec] = id
    const v = []
    for (let r = 1; r <= 7; r++) for (let q = 0; q < 4; q++) v.push(num(lines[i + r], 4 + 19 * q))
    const [, crs, dn, m0, cuc, e, cus, sqrtA, toe, cic, om0, cis, i0, crc, w, omd, idot, source, week, , accuracy, health] = v
    const set = {
      sys: SYSTEM[s], sv: Number(sv), toc: Date.UTC(y, mo - 1, d, h, mi, sec) / 1000 - EPOCH, toe: week * 604800 + toe, health, accuracy, source: s === 'E' ? source : 0,
      af0: num(lines[i], 23), af1: num(lines[i], 42), crs, dn, m0, cuc, e, cus, sqrtA, cic, om0, cis, i0, crc, w, omd, idot
    }
    if (Object.values(set).every(Number.isFinite)) sets.push(set)
    i += 7
  }
  return { leap: leap > 0 ? leap : null, sets }
}

/** Whether a satellite of its kind can be there. Galileo 14 and 18 were left in long orbits, and are left out. */
export function sound (s) {
  const km = s.sqrtA * s.sqrtA / 1000
  const right = s.sys === 1 ? s.sv >= 1 && s.sv <= 32 && Math.abs(km - 26560) < 100 : s.sys === 6 && s.sv >= 1 && s.sv <= 36 && Math.abs(km - 29600) < 100
  const deg = s.i0 * 180 / Math.PI
  return right && s.e >= 0 && s.e < 0.04 && deg > 50 && deg < 60 && Math.abs(s.af0) < 0.002 && Math.abs(s.af1) < 1e-9 && Math.abs(s.toc - s.toe) <= 86400 &&
    Math.abs(s.dn) < 2e-8 && Math.abs(s.omd) < 2e-8 && Math.abs(s.idot) < 5e-9 && ['cuc', 'cus', 'cic', 'cis'].every((k) => Math.abs(s[k]) < 1e-4) && Math.abs(s.crc) < 1000 && Math.abs(s.crs) < 1000
}

/** The one set to pass on for each satellite: healthy, and the newest that isn't for later than [now] (GPS seconds) plus two hours. */
export function pick (sets, now) {
  const best = new Map()
  for (const s of sets) {
    if (s.health !== 0 || s.accuracy < 0 || s.toe > now + 7200 || s.toe < now - 2 * 86400 || !sound(s)) continue
    const k = s.sys * 100 + s.sv
    const b = best.get(k)
    // Galileo says it twice, for two pairs of signals; 512 marks the pair with the one phones hear.
    const mark = (x) => x.toe * 2 + (x.source & 512 ? 1 : 0)
    if (!b || mark(s) > mark(b)) best.set(k, s)
  }
  return [...best.values()].sort((a, b) => a.sys - b.sys || a.sv - b.sv).slice(0, MOST)
}

/** [made]: GPS seconds. */
export function pack (sets, made, leap) {
  const b = b4a.alloc(HEAD + EACH * sets.length)
  const v = new DataView(b.buffer, b.byteOffset, b.byteLength)
  b4a.copy(b4a.from('BORB'), b)
  b[4] = 1; b[5] = leap; b[6] = sets.length
  v.setUint32(8, made, true)
  sets.forEach((s, i) => {
    const at = HEAD + EACH * i
    b[at] = s.sys; b[at + 1] = s.sv
    v.setUint32(at + 2, s.toe, true)
    v.setInt32(at + 6, s.toc - s.toe, true)
    FIELDS.forEach(([k, step], j) => {
      const n = Math.round(s[k] / step)
      if (PLUS.has(k)) v.setUint32(at + 10 + 4 * j, n, true); else v.setInt32(at + 10 + 4 * j, k === 'm0' || k === 'om0' || k === 'w' ? n | 0 : n, true)
    })
  })
  return b
}

/** What pack made, whoever made it, or null if it isn't one or makes no sense: { made, leap, sets }. */
export function unpack (b) {
  try {
    if (b.length < HEAD + EACH * 4 || b.length > BODY_MAX || b4a.toString(b.subarray(0, 4)) !== 'BORB' || b[4] !== 1 || b[7] !== 0 || b.length !== HEAD + EACH * b[6]) return null
    const v = new DataView(b.buffer, b.byteOffset, b.byteLength)
    const made = v.getUint32(8, true); const leap = b[5]; const sets = []; const seen = new Set()
    if (leap < 10 || leap > 30) return null
    for (let at = HEAD; at < b.length; at += EACH) {
      const s = { sys: b[at], sv: b[at + 1], toe: v.getUint32(at + 2, true) }
      s.toc = s.toe + v.getInt32(at + 6, true)
      FIELDS.forEach(([k, step], j) => { s[k] = (PLUS.has(k) ? v.getUint32(at + 10 + 4 * j, true) : v.getInt32(at + 10 + 4 * j, true)) * step })
      if (!sound(s) || s.toe > made + 7200 || s.toe < made - 2 * 86400 || seen.has(s.sys * 100 + s.sv)) return null
      seen.add(s.sys * 100 + s.sv)
      sets.push(s)
    }
    return { made, leap, sets }
  } catch { return null }
}

/** What the station signs. Its key is in it, so one station's record isn't another's. */
const toSign = (key, body) => crypto.hash([CONTEXT, key, body])
export const sign = (body, keyPair) => ({ key: keyPair.publicKey, body, sig: crypto.sign(toSign(keyPair.publicKey, body), keyPair.secretKey) })

const encoding = {
  preencode (s, p) { c.fixed32.preencode(s, p.key); c.fixed64.preencode(s, p.sig); c.buffer.preencode(s, p.body) },
  encode (s, p) { c.fixed32.encode(s, p.key); c.fixed64.encode(s, p.sig); c.buffer.encode(s, p.body) },
  decode (s) { const key = c.fixed32.decode(s); const sig = c.fixed64.decode(s); const body = c.buffer.decode(s); if (!body || body.length > BODY_MAX) throw new Error('too long'); return { key, sig, body } }
}

export class Orbits {
  /** file: where the newest one is kept, or null. onorbits(made, body): a newer one. */
  constructor ({ gossip, file = null, log = () => {} }) {
    Object.assign(this, { gossip, file, log })
    this.onorbits = () => {}
    this.key = null // the station whose record this is (hex)
    this.packed = null
    this.made = 0
  }

  /** The kept one, once it's known which station is followed. */
  load () {
    if (!this.file || !this.gossip.key) return
    try { const b = fs.readFileSync(this.file); this.offer({ key: b.subarray(0, 32), sig: b.subarray(32, 96), body: b.subarray(96) }, false) } catch {}
  }

  /** The record of the station followed now, still worth having; not one of the station before. */
  _mine () { return this.packed && this.key === this.gossip.key && this.made > this._now() - KEEP_S ? this.made : 0 }
  _now () { return gpsTime(this.gossip.now() / 1000, 18) }

  /** One from anywhere. 'new' if it was taken; 'old' if this node's is as new or it's another station's; 'bad' if its station didn't sign it, or it makes no sense. */
  offer (p, save = true) {
    const key = this.gossip.key
    if (!p?.body || p.key?.length !== 32 || p.sig?.length !== 64) return 'bad'
    if (b4a.toString(p.key, 'hex') !== key) return 'old' // no lie: a peer can follow another station, or this node none yet
    const what = unpack(p.body)
    if (!what || what.made > this._now() + 3600) return 'bad'
    if (what.made <= this._mine() || what.made < this._now() - KEEP_S) return 'old' // before the signature costs anything
    if (!crypto.verify(toSign(p.key, p.body), p.sig, p.key)) return 'bad'
    this.key = key
    this.packed = { key: b4a.from(p.key), sig: b4a.from(p.sig), body: b4a.from(p.body) }
    this.made = what.made
    if (this.file && save) {
      try { fs.writeFileSync(this.file + '.tmp', b4a.concat([this.packed.key, this.packed.sig, this.packed.body])); fs.renameSync(this.file + '.tmp', this.file) } catch (e) { this.log('orbits: not saved: ' + (e?.message || e)) }
    }
    this.log('orbits of ' + what.sets.length + ' satellites')
    try { this.onorbits(this.made, this.packed.body) } catch {}
    for (const l of this.gossip.links) this._send(l)
    return 'new'
  }

  /** The messages of one link: 10 and 11 of the gossip channel, after the release list's (gossip.js attach). */
  attach (l, ch) {
    l.orbitsMade = null // what the peer has, once it has said
    l.haveOrbits = ch.addMessage(guarded({ encoding: c.uint, onmessage: (n) => { if (this.gossip._allow(l, 5)) { l.orbitsMade = n; this._send(l) } } }))
    l.orbits = ch.addMessage(guarded({ encoding, onmessage: (p) => {
      if (!this.gossip._allow(l, 96 + p.body.length)) return
      const r = this.offer(p)
      if (r === 'bad') this.gossip._strike(l, 'orbits')
      else if (r === 'new') l.orbitsMade = this.made
    } }))
  }

  /** Says what this node has: as a link opens, and to all when it starts to follow a station. */
  open (l) { l.haveOrbits.send(this._mine()) }
  followed () { this.load(); for (const l of this.gossip.links) if (l.haveOrbits) this.open(l) }

  _send (l) {
    const made = this._mine()
    if (!l.up || !l.orbits || l.orbitsMade === null || l.orbitsMade >= made) return
    l.orbitsMade = made
    l.orbits.send(this.packed)
  }
}
