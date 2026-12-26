// Station key succession (BL-068, docs/station-keys.md): how a phone follows a station to a new key without an update or a new QR code.
//
// A station's pointer record (pointer.js) may name `next`: the public key that will take over, whose secret is kept offline. It is signed by
// the station's present key, and a phone keeps the FIRST next it sees for a station for good. The takeover is the next key's own pointer
// record, carrying `from`: the key it takes over from. Both are ordinary DHT mutable records, so nothing new is published anywhere.
//
// Why the next key is named in advance, and the takeover signed by it and not by the old key: if the old key is lost there is nothing left to
// sign with, and if it is stolen the thief can sign too. This way a lost key is replaced all the same, and a thief can neither name a key of
// their own to a phone that already has the real one, nor undo the takeover. What it can't do: help a phone that first meets the station after
// the theft, from the old key's code alone. That one needs the new code.
//
// A key a phone has moved on from is never moved back to, so no station can send phones round in a circle. Bare-compatible.
import b4a from 'b4a'
import fs from '#fs'
import { openRecord } from './pointer.js'

const KEY = /^[0-9a-f]{64}$/
const FORETOLD_MS = 10 * 60e3
const MAX = 500 // stations remembered; one is added only when the listener picks a station that names a next key

export class Succession {
  constructor (file) {
    this.file = file
    // station key -> { next, old: its packed record naming next, taken: next's packed record once it took over, seen and moved: when (ms) this
    // phone learned of each; 0 for one kept before these were noted }
    this.stations = new Map()
    try {
      for (const [k, e] of Object.entries(JSON.parse(fs.readFileSync(file, 'utf8')))) {
        if (KEY.test(k) && KEY.test(e?.next) && e.next !== k) this.stations.set(k, { next: e.next, old: e.old ?? null, taken: e.taken ?? null, seen: e.seen ?? 0, moved: e.moved ?? 0 })
      }
    } catch {}
  }

  /** A checked record of [station] names [next]; packed is that record. 'new', 'same', or 'other' (not the one first seen: ignored). */
  pin (station, next, packed) {
    const e = this.stations.get(station)
    if (e) return e.next === next ? 'same' : 'other'
    if (this.stations.size >= MAX) this.stations.delete(this.stations.keys().next().value)
    this.stations.set(station, { next, old: packed, taken: null, seen: Date.now(), moved: 0 })
    this._save()
    return 'new'
  }

  nextOf (station) { return this.stations.get(station)?.next ?? null }

  /** The key that took over from [station], or null. */
  movedTo (station) {
    const e = this.stations.get(station)
    return e?.taken ? e.next : null
  }

  /** Whether this phone knew the next key well before it took over. If not, an old code led here, and a thief with the old key could have named it. */
  foretold (station) {
    const e = this.stations.get(station)
    return !!e?.taken && (e.moved || Date.now()) - e.seen > FORETOLD_MS
  }

  /** A packed record from anywhere: true if it is [station]'s next key taking over from it, signed by that key. */
  take (station, packed) {
    const e = this.stations.get(station)
    if (!e || packed?.key !== e.next || this.movedTo(e.next)) return false
    const r = openRecord(b4a.from(e.next, 'hex'), packed)
    if (!r || r.from !== station) return false
    if (e.taken && e.taken.seq >= r.seq) return true
    if (!e.taken) e.moved = Date.now()
    e.taken = { key: packed.key, seq: packed.seq, value: packed.value, sig: packed.sig }
    this._save()
    return true
  }

  /** For a station that took over from another one here: its record as first seen, so it opens at once, and the old one's, to pass on. */
  before (station) {
    for (const e of this.stations.values()) if (e.next === station && e.taken) return { taken: e.taken, old: e.old }
    return null
  }

  _save () {
    try {
      fs.writeFileSync(this.file + '.tmp', JSON.stringify(Object.fromEntries(this.stations)))
      fs.renameSync(this.file + '.tmp', this.file)
    } catch {}
  }
}
