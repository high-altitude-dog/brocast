// The list of stations (BL-026; docs/station-directory.md; design hand-offs 60 and 62): any station can list itself and nobody approves it. There is
// no list anywhere as such: each phone puts its own together.
//
//  - A station that wants to be listed says so in its signed record (listing.js), and announces its key on one DHT topic, the same for all.
//  - A phone whose listener opens Find a station looks that topic up, which gives keys, and gets each one's record, which gives the listing.
//    It connects to none of them. It also asks its neighbours and its station for the records they have: those come at once, and with no DHT.
//  - A record is signed and dated by its station, at least once a day, so a list can be passed on by anyone, and a station that has gone drops out
//    by itself: one not renewed for LIVE_S isn't shown.
//
// Keys are free, so anyone can list a thousand stations. What each source tells is therefore kept apart (a phone's network, or the DHT, may fill
// only its own share of the list), and stations told of by more different networks come first. No count of listeners is shown: it would be the
// station's own word, and the first thing to be made up.
// Nothing here has a timer: the host calls look() while the listener is looking. Bare-compatible.
import c from 'compact-encoding'
import crypto from 'hypercore-crypto'
import b4a from 'b4a'
import fs from '#fs'
import { openRecord, packRecord, newer, recordEnc } from './pointer.js'
import { nymOfKey, nymText } from './nym.js'
import { guarded } from './guard.js'

export const LIVE_S = 26 * 3600 // a record is renewed every 24 h
const KEEP_S = 48 * 3600
const AHEAD_S = 2 * 3600
export const MAX = 256 // stations kept
export const MAX_FROM = 32 // of them, those that only one network has told of
export const MAX_DHT = 160 // or only the DHT
const LOOK_MS = 120000 // between looks at the DHT while the listener is looking
const ASK_MS = 300000 // between questions to the same neighbour
const TELL_MS = 60000 // a neighbour is answered at most this often
const LIST = 8 // records in one message
const TELL = 16 // and in one answer
const GETS = 48 // records fetched from the DHT in one look, 4 at a time
const LOOKUP_MS = 15000
const TOLD_MAX = 8 // networks remembered for one station

const hexOf = (b) => b4a.toString(b, 'hex')

/** Where listed stations announce themselves. shard: room for when one topic is too few; 0 is the only one today. */
export function directoryTopic (shard = 0, wire = 1) {
  return crypto.hash([b4a.from('brocast/stations'), b4a.from([wire, shard & 255, (shard >>> 8) & 255])])
}

const recordsEnc = {
  preencode (s, l) { s.end += 1; for (const p of l) recordEnc.preencode(s, p) },
  encode (s, l) { c.uint8.encode(s, l.length); for (const p of l) recordEnc.encode(s, p) },
  decode (s) {
    const n = c.uint8.decode(s)
    if (n > LIST) throw new Error('too many stations')
    return Array.from({ length: n }, () => recordEnc.decode(s))
  }
}
const sizeOf = (list) => list.reduce((n, p) => n + 100 + p.value.length / 2, 1)

export class Directory {
  /**
   * now: wall-clock ms, corrected by the app. file: where the list is kept, or null. dht(): the HyperDHT node, or null. gossip: the Gossip whose channel
   * the questions go on, or null (a phone that has no station yet). answers(): whether to answer others now. hidden(k): never list this station, nor pass it on.
   */
  constructor ({ now, file = null, dht = () => null, gossip = null, answers = () => true, hidden = () => false, log = () => {}, rnd = Math.random }) {
    Object.assign(this, { now, file, dht, gossip, answers, hidden, log, rnd })
    this.known = new Map() // station key -> { p: packed record, r: opened, told: Set of the networks that told of it, home: the first }
    this.loaded = false
    this.looking = false // a look at the DHT is under way
    this.lookedAt = 0
    this.version = 0 // goes up with every change, for the host
    this.dirty = false
  }

  /** The list as last kept. Read when first needed: most sessions never look. */
  load () {
    if (this.loaded) return
    this.loaded = true
    if (!this.file) return
    try {
      const j = JSON.parse(fs.readFileSync(this.file, 'utf8'))
      for (const e of (Array.isArray(j?.stations) ? j.stations : []).slice(0, MAX)) {
        const told = (Array.isArray(e?.told) ? e.told : []).filter((x) => typeof x === 'string' && x.length < 64).slice(0, TOLD_MAX)
        this.hear(e?.p, told[0] ?? 'dht')
        const had = this.known.get(e?.p?.key)
        if (had) for (const g of told) had.told.add(g)
      }
    } catch {}
    this.dirty = false
  }

  save () {
    if (!this.file || !this.dirty) return
    try {
      fs.writeFileSync(this.file + '.tmp', JSON.stringify({ stations: [...this.known.values()].map((e) => ({ p: e.p, told: [...e.told] })) }))
      fs.renameSync(this.file + '.tmp', this.file)
      this.dirty = false
    } catch (e) { this.log('stations: not saved: ' + (e?.message || e)) }
  }

  _ageS (r) { return this.now() / 1000 - (r.chain?.t0 ?? 0) }

  /** A packed record told of by [group] (a network, or 'dht'). 'bad' if it's provably false, else 'new', 'old' or 'skip'. */
  hear (p, group) {
    if (!p || !/^[0-9a-f]{64}$/.test(p.key)) return 'bad'
    const had = this.known.get(p.key)
    if (had && p.seq === had.p.seq && p.value === had.p.value) {
      if (!had.told.has(group) && had.told.size < TOLD_MAX) { had.told.add(group); this._changed() }
      return 'old'
    }
    if (had && p.seq < had.p.seq) return 'old'
    const r = openRecord(b4a.from(p.key, 'hex'), p)
    if (!r) return 'bad'
    if (had && !newer(r, had.r)) return 'old'
    const age = this._ageS(r)
    if (age < -AHEAD_S || age > KEEP_S) return 'skip'
    const packed = { key: p.key, seq: p.seq, value: p.value, sig: p.sig }
    if (!r.list) { // the station no longer wants to be listed
      if (had) { this.known.delete(p.key); this._changed() }
      return 'skip'
    }
    if (had) { had.p = packed; had.r = r; had.told.add(group); this._changed(); return 'new' }
    if (!this._place(group)) return 'skip'
    this.known.set(p.key, { p: packed, r, told: new Set([group]), home: group })
    this._changed()
    return 'new'
  }

  /** Makes room for one more from [group]: at the cost of the oldest that no other network has told of, its own first. */
  _place (group) {
    const alone = (g) => [...this.known.values()].filter((e) => e.home === g && e.told.size === 1)
    const oldest = (l) => l.reduce((a, b) => (b.r.chain?.t0 ?? 0) < (a.r.chain?.t0 ?? 0) ? b : a)
    const mine = alone(group)
    if (mine.length >= (group === 'dht' ? MAX_DHT : MAX_FROM)) { this.known.delete(oldest(mine).p.key); return true }
    if (this.known.size < MAX) return true
    // Full: whichever network has filled the most of it gives a place up.
    const count = new Map()
    for (const e of this.known.values()) if (e.told.size === 1) count.set(e.home, (count.get(e.home) ?? 0) + 1)
    const [most] = [...count].sort((a, b) => b[1] - a[1])[0] ?? []
    if (most === undefined || (most === group && mine.length <= 1)) return false
    this.known.delete(oldest(alone(most)).p.key)
    return true
  }

  _changed () { this.version++; this.dirty = true }

  /** Who is hidden has changed: the list is told again. A hidden one stays known, so that it's back at once when it's shown again. */
  hiding () { this.version++ }

  prune () {
    for (const [k, e] of this.known) if (this._ageS(e.r) > KEEP_S) { this.known.delete(k); this._changed() }
  }

  /** The packed record of [key], or null: a listener who picks a station from the list needn't wait for it to be found again. */
  record (key) { this.load(); return this.known.get(key)?.p ?? null }

  /**
   * What the listener sees, at most [max] (a station that's off only if it says when it's back): [{ key, nym, name, line, tags, color, cc, onAir, backAt, told }]. Not those that haven't renewed their record,
   * nor a key another has taken over from (the old one must have named it: succession.js).
   */
  list (max = 100) {
    const moved = new Set()
    for (const e of this.known.values()) if (e.r.from && this.known.get(e.r.from)?.r.next === e.p.key) moved.add(e.r.from)
    const out = []
    const all = new Map(this.known)
    // This node's own station is listed at once, from its own copy. It isn't kept with the others, which are passed on.
    const g = this.gossip
    if (g?.rec?.list && !(all.get(g.packed.key)?.r.seq >= g.rec.seq)) all.set(g.packed.key, { p: g.packed, r: g.rec, told: all.get(g.packed.key)?.told ?? new Set() })
    for (const [key, e] of all) {
      if (moved.has(key) || this.hidden(key)) continue
      const off = e.r.state === 'off'
      if (!off && this._ageS(e.r) > LIVE_S) continue
      if (off && !e.r.backAt) continue // off for good, or nobody knows for how long: kept and passed on, so that an older word of it doesn't come back, but nothing to pick
      const l = e.r.list
      out.push({ key, nym: nymText(nymOfKey(b4a.from(key, 'hex'))), name: l.n, line: l.l ?? null, tags: l.t ?? [], color: l.c ?? null, cc: l.cc ?? null, onAir: !off, backAt: off ? e.r.backAt : null, told: e.told.size })
    }
    return out.sort((a, b) => (b.onAir - a.onAir) || (b.told - a.told) || (a.name < b.name ? -1 : a.name > b.name ? 1 : 0) || (a.key < b.key ? -1 : 1)).slice(0, max)
  }

  /** The messages of one link: 6 and 7 of the gossip channel, after the peer exchange's (gossip.js attach). */
  attach (l, ch) {
    Object.assign(l, { stationsAskedAt: 0, stationsDue: 0, stationsToldAt: 0 })
    const g = this.gossip
    l.getstations = ch.addMessage(guarded({ encoding: c.uint8, onmessage: (n) => { if (g._allow(l, 1)) this._tell(l, n) } }))
    l.stations = ch.addMessage(guarded({ encoding: recordsEnc, onmessage: (list) => { if (g._allow(l, sizeOf(list))) this._stations(l, list) } }))
  }

  _tell (l, n) {
    const t = Date.now()
    if (!this.answers() || (l.stationsToldAt && t - l.stationsToldAt >= 0 && t - l.stationsToldAt < TELL_MS)) return
    l.stationsToldAt = t
    this.load()
    const list = this._sample(Math.min(n, TELL))
    for (let i = 0; i < list.length; i += LIST) l.stations.send(list.slice(i, i + LIST))
  }

  /** Records to pass on: this node's own station's if it's listed, then others at random. Which ones a listener has played can't be told from it. */
  _sample (n) {
    const own = this.gossip?.rec?.list ? this.gossip.packed : null
    const all = [...this.known.values()].filter((e) => e.p.key !== own?.key && this._ageS(e.r) < LIVE_S && !this.hidden(e.p.key)).map((e) => e.p)
    for (let i = 0; i < Math.min(n, all.length); i++) { const j = i + Math.floor(this.rnd() * (all.length - i)); [all[i], all[j]] = [all[j], all[i]] }
    return (own ? [own, ...all] : all).slice(0, n)
  }

  _stations (l, list) {
    if (!l.stationsDue) return this.gossip._strike(l, 'stations nobody asked for')
    l.stationsDue--
    for (const p of list) if (this.hear(p, l.group) === 'bad') return this.gossip._strike(l, 'a station record')
  }

  /** Called every few seconds while the listener is looking (or now and then by a station, so that it has something to tell). */
  look () {
    this.load()
    this.prune()
    const t = Date.now()
    for (const l of this.gossip?.links ?? []) {
      if (!l.up || !l.getstations || (l.stationsAskedAt && t - l.stationsAskedAt >= 0 && t - l.stationsAskedAt < ASK_MS)) continue
      l.stationsAskedAt = t
      l.stationsDue = Math.ceil(TELL / LIST)
      l.getstations.send(TELL)
    }
    if (this.looking || (this.lookedAt && t - this.lookedAt >= 0 && t - this.lookedAt < LOOK_MS)) return
    this.lookedAt = t
    this.looking = true
    this._lookup().catch((e) => this.log('stations: ' + (e?.message || e))).finally(() => { this.looking = false; this.version++; this.save() })
  }

  async _lookup () {
    const dht = this.dht()
    if (!dht) return
    const keys = new Set()
    const q = dht.lookup(directoryTopic())
    const stop = setTimeout(() => q.destroy(), LOOKUP_MS)
    try {
      for await (const r of q) for (const p of r.peers ?? []) if (p.publicKey?.length === 32 && keys.size < 1000) keys.add(hexOf(p.publicKey))
    } catch (e) { if (!keys.size) throw e } finally { clearTimeout(stop) }
    // The ones not known yet first, then those whose record is due to have been renewed; which of too many is chance.
    const want = [...keys].filter((k) => !this.hidden(k)).map((k) => ({ k, age: this.known.has(k) ? this._ageS(this.known.get(k).r) : Infinity, x: this.rnd() }))
      .filter((w) => { if (w.age < LIVE_S / 2) { const e = this.known.get(w.k); if (!e.told.has('dht') && e.told.size < TOLD_MAX) { e.told.add('dht'); this._changed() } return false } return true })
      .sort((a, b) => (a.age === b.age ? a.x - b.x : b.age - a.age)).slice(0, GETS)
    let got = 0
    const next = async () => {
      for (let w; (w = want.shift());) {
        const key = b4a.from(w.k, 'hex')
        const r = await dht.mutableGet(key).catch(() => null)
        if (r && this.hear(packRecord(key, r), 'dht') === 'new') got++
      }
    }
    await Promise.all([next(), next(), next(), next()])
    this.log('stations: ' + keys.size + ' on the topic, ' + got + ' new or renewed, ' + this.known.size + ' known')
  }

  close () { this.save() }
}
