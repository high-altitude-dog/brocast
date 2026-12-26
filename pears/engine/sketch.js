// The listener-count estimate (design note §4): a HyperLogLog sketch that every phone merges with its peers'.
// 1024 registers, about ±3%. Merging takes the larger of each register, so the order sketches arrive in doesn't matter and a sketch can be merged
// any number of times.
//
// The count ages (BL-196): there is a sketch per SLOT_MS of time, every listener adds itself to the present one, and the estimate is the present and
// the last together. A listener who leaves is gone from the count after one to two slots, and so is a false count someone made up: at most 90
// minutes (100 if it's sent as early as a peer will take it). Keys are free, so nothing here proves a count: it is an estimate on trust, shown as
// "≈", and never to be used for money or decisions.
//
// Only what a peer hasn't got is sent. Before 26 Dec 2026 the whole 1 KB sketch went to every peer every 2 s, changed or not: about 43 MB a day for
// each peer, each way.
import crypto from 'hypercore-crypto'
import b4a from 'b4a'

const P = 10
const M = 1 << P
const ALPHA = 0.7213 / (1 + 1.079 / M)

const MAX_RANK = 33 // the most add() can give: 32 zero bits, plus one
const MAX_COUNT = 2e9 // it has to fit the app's Int

export const SLOT_MS = 45 * 60000
export const EARLY_MS = 10 * 60000 // a peer's clock may be this far ahead: its next slot is taken this early
const RESEND_MS = 60000

export class Sketch {
  constructor (registers = b4a.alloc(M)) { this.r = registers }

  /** Adds one listener. The same key gives the same register in every slot, so a union of slots counts it once. */
  add (publicKey) {
    const h = crypto.hash(b4a.concat([publicKey, b4a.from('0')]))
    const idx = ((h[0] << 8) | h[1]) & (M - 1)
    // Rank: position of the first 1 bit in the next 32 bits.
    const w = ((h[2] << 24) | (h[3] << 16) | (h[4] << 8) | h[5]) >>> 0
    const rank = w === 0 ? 33 : Math.clz32(w) + 1
    if (rank <= this.r[idx]) return false
    this.r[idx] = rank
    return true
  }

  /** Merges a peer's registers, leaving out any value no real key could give. True if anything changed. */
  merge (other) {
    let changed = false
    if (!other || other.length !== M) return changed
    for (let i = 0; i < M; i++) if (other[i] > this.r[i] && other[i] <= MAX_RANK) { this.r[i] = other[i]; changed = true }
    return changed
  }

  estimate () {
    let sum = 0
    let zeros = 0
    for (let i = 0; i < M; i++) { sum += 2 ** -this.r[i]; if (this.r[i] === 0) zeros++ }
    const e = ALPHA * M * M / sum
    return Math.min(MAX_COUNT, e <= 2.5 * M && zeros ? Math.round(M * Math.log(M / zeros)) : Math.round(e))
  }
}

// On the wire (channel brocast/sketch/2), one message for one slot: a form byte, the slot (u32 LE), then
//   FULL: all 1024 registers;  SOME: u16 LE each, register << 6 | rank;  AGAIN: nothing: "send me that slot from the start".
const FULL = 0
const SOME = 1
const AGAIN = 2

/** What a node knows of one peer's sketches: a register is never sent to a peer that has it. One per connection. */
export class SketchLink {
  constructor () {
    this.known = new Map() // slot -> registers the peer has, from what was sent and what it sent
    this.missed = new Set() // slots it sent while this phone's clock said they weren't on: asked for again once they are
    this.resent = new Map() // slot -> when it was last sent from the start at the peer's word
    this.version = -1
  }

  of (slot) {
    let k = this.known.get(slot)
    if (!k) this.known.set(slot, k = b4a.alloc(M))
    return k
  }
}

export class ListenerCount {
  /** now: wall-clock ms, corrected by the app's flowtime (mesh.js _now). */
  constructor (now = () => Date.now()) {
    this.now = now
    this.slots = new Map() // slot number -> Sketch
    this.me = null
    this.version = 0 // goes up with every change, so an idle peer costs one comparison
  }

  /** Counts this listener from now on, or stops (it ages out of everyone's count like a listener who left). */
  count (publicKey) { this.me = publicKey || null; this.roll() }

  slot () { return Math.floor(this.now() / SLOT_MS) }

  /** Forgets the slots that are over, and adds this listener to the present one. */
  roll () {
    const cur = this.slot()
    for (const s of this.slots.keys()) if (s < cur - 1 || s > cur + 1) { this.slots.delete(s); this.version++ }
    if (this.me && this._at(cur).add(this.me)) this.version++
    return cur
  }

  _at (slot) {
    let s = this.slots.get(slot)
    if (!s) this.slots.set(slot, s = new Sketch())
    return s
  }

  /** Whether a peer's sketch for [slot] is taken now: the present slot, the last, or the next one shortly before it starts. */
  open (slot) {
    const t = this.now()
    const cur = Math.floor(t / SLOT_MS)
    return slot === cur || slot === cur - 1 || (slot === cur + 1 && (cur + 1) * SLOT_MS - t <= EARLY_MS)
  }

  estimate () {
    const cur = this.roll()
    const all = new Sketch()
    for (const s of [cur - 1, cur]) if (this.slots.has(s)) all.merge(this.slots.get(s).r)
    return all.estimate()
  }

  /** The messages [link]'s peer needs now: usually none. They count as sent. */
  packets (link) {
    const cur = this.roll()
    const out = []
    for (const s of link.missed) {
      if (this.open(s)) { out.push(pack(AGAIN, s)); link.missed.delete(s) } else if (s < cur - 1) link.missed.delete(s)
    }
    if (link.version === this.version) return out
    link.version = this.version
    for (const s of link.known.keys()) if (s < cur - 1) link.known.delete(s)
    for (const [slot, sk] of this.slots) {
      const known = link.of(slot)
      const some = []
      for (let i = 0; i < M; i++) if (sk.r[i] > known[i]) { some.push((i << 6) | sk.r[i]); known[i] = sk.r[i] }
      if (!some.length) continue
      if (some.length * 2 >= M) { out.push(pack(FULL, slot, sk.r)); continue }
      const b = b4a.alloc(some.length * 2)
      some.forEach((v, i) => { b[2 * i] = v & 255; b[2 * i + 1] = v >>> 8 })
      out.push(pack(SOME, slot, b))
    }
    return out
  }

  /** A message from [link]'s peer. False if it wasn't understood. */
  take (buf, link) {
    if (!buf || buf.length < 5) return false
    const slot = (buf[1] | (buf[2] << 8) | (buf[3] << 16) | (buf[4] << 24)) >>> 0
    const body = buf.subarray(5)
    if (buf[0] === AGAIN) {
      const t = this.now()
      if (!this.slots.has(slot) || Math.abs(t - (link.resent.get(slot) ?? -Infinity)) < RESEND_MS) return true
      link.resent.clear()
      link.resent.set(slot, t)
      link.known.delete(slot)
      link.version = -1
      return true
    }
    if (buf[0] !== FULL && buf[0] !== SOME) return false
    if (buf[0] === FULL ? body.length !== M : (!body.length || body.length % 2 || body.length > 2 * M)) return false
    if (!this.open(slot)) { if (link.missed.size < 4) link.missed.add(slot); return true }
    let r = body
    if (buf[0] === SOME) {
      r = b4a.alloc(M)
      for (let i = 0; i < body.length; i += 2) { const v = body[i] | (body[i + 1] << 8); if ((v & 63) > r[v >>> 6]) r[v >>> 6] = v & 63 }
    }
    const known = link.of(slot)
    for (let i = 0; i < M; i++) if (r[i] > known[i] && r[i] <= MAX_RANK) known[i] = r[i]
    if (this._at(slot).merge(r)) this.version++
    return true
  }
}

function pack (form, slot, body = null) {
  const b = b4a.alloc(5 + (body ? body.length : 0))
  b[0] = form
  for (let k = 0; k < 4; k++) b[1 + k] = (slot >>> (8 * k)) & 255
  if (body) b.set(body, 5)
  return b
}
