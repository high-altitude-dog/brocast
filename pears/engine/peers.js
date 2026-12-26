// Peer exchange (BL-041 step 4; docs/mesh-gossip-design.md §3, §5, §9): listeners tell each other of other listeners, so a phone finds neighbours
// without asking the DHT or the station each time. On the gossip channel (gossip.js), messages 2 to 5.
//
//  - An announce is a listener's signed word that it can be connected to: its key, the time, whether it shares and how much it holds, and its
//    country if it shows it. Never an address: HyperDHT finds that from the key, so nobody learns a stranger's IP from this.
//    It is signed for one station, so another station's listeners can't be passed off as this one's.
//  - It goes to the direct peers and two steps on, to 2 peers each time: about 7 × 8 phones, however many listen. A count of steps is needed:
//    if every phone just passed each announce on once, all of them would reach everyone.
//  - A phone asks each new peer once for up to 16 listeners it knows. The station answers too, which is how a newcomer moves on to the mesh.
//  - Phones that can't be connected to (receive-only, Privacy mode) announce nothing. Those on mobile data ask not to be sent any.
//
// Tables, after Bitcoin's: `new` holds listeners heard of, in buckets by the network of whoever told; `tried` those connected to, by their own
// network. So one network, with any number of keys, can fill one bucket of 16, and can't push out peers that have worked.
// Lies are cheap to tell and cheap to survive: a false announce can only cost a dial. Everything played is checked against the station's key.
// Time comes in through now() (wall-clock ms, corrected by the app); nothing here has a timer of its own: tick() is called every 2 s.
import c from 'compact-encoding'
import crypto from 'hypercore-crypto'
import b4a from 'b4a'
import fs from '#fs'
import { networkOf } from './net.js'
import { guarded } from './guard.js'

const KEY = 32
const BODY = KEY + 8 // key, ts u32 (s), flags u8, held u8 (%), country 2 letters or 0 0
export const ANNOUNCE_LEN = BODY + 64
export const EVERY_S = 1800 // a listener announces itself this often, ±30%
const AGAIN_S = 600 // and never sooner than this, whatever changes; others ignore more
const KEEP_S = 7200 // an announce older than this is worth nothing
const AHEAD_S = 120 // or dated further ahead than this
const RELAY_S = 600 // passed on only while this fresh
const HOPS = 2
const FANOUT = 2
const LIST = 16 // announces in one message at most
const QUEUE = 32 // waiting for one peer at most
const QUEUE_MS = 130000 // queued announces go with the station's next beat, or after this
const CHECKS = 40 // signatures checked per peer in a burst, then one every CHECK_MS
const CHECK_MS = 20000
export const NEW_BUCKETS = 16
export const NEW_SLOTS = 16
export const TRIED_BUCKETS = 8
export const TRIED_SLOTS = 8
const TRIED_MS = 24 * 3600000
const FAIL_MS = 120000 // after a failed dial; four times longer after each one more
const FAIL_MAX_MS = 7200000
const FAILS = 3 // this many in a row and it's forgotten
const PICK_MS = 10000 // between dials
const LOW = 64 // with fewer known listeners than this, ask new peers for more
const SAVE_MS = 300000

const WANT_ANNOUNCES = 1
const SHARES = 1

const hexOf = (b) => b4a.toString(b, 'hex')
const u32At = (b, o) => (b[o] | (b[o + 1] << 8) | (b[o + 2] << 16)) + b[o + 3] * 2 ** 24
const contextOf = (stationKey) => crypto.hash([b4a.from('brocast/gossip/1/peer'), stationKey])
const tagOf = (stationKey) => b4a.from(crypto.hash([b4a.from('brocast/gossip/1/station'), stationKey]).subarray(0, 8))

/** A signed announce, 104 bytes. ts: Unix seconds. held: per cent of the library. cc: two capitals, or null. */
export function makeAnnounce (keyPair, stationKey, { ts, shares = false, held = 0, cc = null }) {
  const b = b4a.alloc(ANNOUNCE_LEN)
  b4a.copy(keyPair.publicKey, b, 0)
  for (let k = 0; k < 4; k++) b[KEY + k] = Math.floor(ts / 2 ** (8 * k)) & 255
  b[KEY + 4] = shares ? SHARES : 0
  b[KEY + 5] = Math.max(0, Math.min(100, Math.round(held) || 0))
  if (cc && /^[A-Z]{2}$/.test(cc)) { b[KEY + 6] = cc.charCodeAt(0); b[KEY + 7] = cc.charCodeAt(1) }
  b4a.copy(crypto.sign(b4a.concat([contextOf(stationKey), b.subarray(0, BODY)]), keyPair.secretKey), b, BODY)
  return b
}

/** What an announce says; its signature is not checked here. */
export function readAnnounce (raw) {
  const cc = String.fromCharCode(raw[KEY + 6], raw[KEY + 7])
  return { k: hexOf(raw.subarray(0, KEY)), ts: u32At(raw, KEY), shares: (raw[KEY + 4] & SHARES) !== 0, held: Math.min(100, raw[KEY + 5]), cc: /^[A-Z]{2}$/.test(cc) ? cc : null, raw }
}

const signed = (raw, context) => crypto.verify(b4a.concat([context, raw.subarray(0, BODY)]), raw.subarray(BODY), raw.subarray(0, KEY))

/** The network a peer counts as here: wider than for beat reports, since one provider's /16 is easy to rent addresses all over. */
export const groupOf = (host, path) => networkOf(host, path, { v4: 2, v6: 8 }) ?? 'unknown'

/** The listeners this node knows of. rnd is for tests. */
export class PeerTable {
  constructor ({ now, salt = crypto.randomBytes(16), rnd = Math.random }) {
    Object.assign(this, { now, salt, rnd })
    this.known = new Map() // hex key -> { k, raw, ts, shares, held, cc, box: 'new' | 'tried', b: bucket, okAt, net }
    this.fails = new Map() // hex key -> { n, next }
  }

  _bucket (box, group, n) { return crypto.hash([this.salt, b4a.from(box + ' ' + group)])[0] % n }
  _mates (box, b) { return [...this.known.values()].filter((e) => e.box === box && e.b === b) }

  /** A checked announce, told by a peer on network [group]. */
  hear (a, group) {
    const had = this.known.get(a.k)
    if (had) { if (a.ts > had.ts) Object.assign(had, a); return }
    const b = this._bucket('new', group, NEW_BUCKETS)
    const mates = this._mates('new', b)
    if (mates.length >= NEW_SLOTS) this.known.delete(mates.reduce((x, y) => y.ts < x.ts ? y : x).k)
    this.known.set(a.k, { ...a, box: 'new', b, okAt: 0, net: null })
  }

  /** Connected to [k], which can be dialled (this node did, or it announces itself), on network [group]. */
  worked (k, group) {
    this.fails.delete(k)
    const t = this.now()
    const e = this.known.get(k) ?? { k, raw: null, ts: 0, shares: false, held: 0, cc: null, box: null, b: 0 }
    e.okAt = t
    e.net = group
    if (e.box === 'tried') return
    const b = this._bucket('tried', group, TRIED_BUCKETS)
    const mates = this._mates('tried', b)
    if (mates.length >= TRIED_SLOTS) {
      // One that has worked lately isn't given up for a newcomer: that is how a flood of new keys would take the table over.
      const old = mates.reduce((x, y) => y.okAt < x.okAt ? y : x)
      if (t - old.okAt < TRIED_MS / 2 && !this.fails.has(old.k)) return
      this.known.delete(old.k)
    }
    e.box = 'tried'
    e.b = b
    this.known.set(k, e)
  }

  /** A dial to [k] got no connection. */
  failed (k) {
    const n = (this.fails.get(k)?.n ?? 0) + 1
    this.fails.delete(k) // newest last
    this.fails.set(k, { n, next: this.now() + Math.min(FAIL_MS * 4 ** (n - 1), FAIL_MAX_MS) })
    if (this.fails.size > 512) this.fails.delete(this.fails.keys().next().value)
    if (n >= FAILS) this.known.delete(k)
  }

  _fresh (e) { const age = this.now() / 1000 - e.ts; return e.raw !== null && age < KEEP_S && age > -AHEAD_S }

  /** How many can be told to others now. */
  fresh () { let n = 0; for (const e of this.known.values()) if (this._fresh(e)) n++; return n }

  prune () {
    const t = this.now()
    for (const e of this.known.values()) {
      if (e.okAt > t) e.okAt = t // the clock was put back
      if (e.box === 'new' ? !this._fresh(e) : t - e.okAt > TRIED_MS) this.known.delete(e.k)
    }
    for (const [k, f] of this.fails) if (t > f.next + FAIL_MAX_MS || f.next > t + FAIL_MAX_MS) this.fails.delete(k)
  }

  _random (list, n) {
    const l = [...list]
    for (let i = 0; i < Math.min(n, l.length); i++) { const j = i + Math.floor(this.rnd() * (l.length - i)); [l[i], l[j]] = [l[j], l[i]] }
    return l.slice(0, n)
  }

  /** Up to [n] announces for a peer that asks, half of them listeners this node has been connected to. Never its own. */
  sample (n, except) {
    const all = [...this.known.values()].filter((e) => e.k !== except && this._fresh(e))
    const tried = this._random(all.filter((e) => e.box === 'tried'), Math.ceil(n / 2))
    const rest = this._random(all.filter((e) => !tried.includes(e)), n - tried.length)
    return [...tried, ...rest].map((e) => e.raw)
  }

  /** Someone to dial, or null. skip(k): not this one. full(group): enough neighbours on that network already. */
  pick ({ skip = () => false, full = () => false } = {}) {
    const t = this.now()
    const can = [...this.known.values()].filter((e) => !skip(e.k) && !((this.fails.get(e.k)?.next ?? 0) > t) && (e.box === 'tried' ? !full(e.net) : this._fresh(e)))
    const boxes = ['tried', 'new'].map((box) => can.filter((e) => e.box === box))
    const list = boxes[this.rnd() < 0.5 ? 0 : 1]
    const from = list.length ? list : can
    // The better of two at random: one that shares and holds more is likelier, but saying so can't make a liar the only choice. One time in four it's
    // any of them, or the one that holds least, as somebody who has just joined does, would never be dialled by anyone.
    const two = this._random(from, this.rnd() < 0.25 ? 1 : 2).sort((a, b) => (b.shares - a.shares) || (b.held - a.held))
    return two[0]?.k ?? null
  }

  toJSON () {
    return { salt: hexOf(this.salt), tried: [...this.known.values()].filter((e) => e.box === 'tried').map((e) => ({ k: e.k, raw: e.raw ? hexOf(e.raw) : null, okAt: e.okAt, net: e.net })) }
  }

  /** What toJSON gave, from this phone's own file. */
  load (j) {
    if (/^[0-9a-f]{32}$/.test(j?.salt)) this.salt = b4a.from(j.salt, 'hex')
    for (const e of Array.isArray(j?.tried) ? j.tried.slice(0, TRIED_BUCKETS * TRIED_SLOTS) : []) {
      if (!/^[0-9a-f]{64}$/.test(e?.k) || !Number.isFinite(e.okAt) || typeof e.net !== 'string') continue
      const raw = typeof e.raw === 'string' && e.raw.length === 2 * ANNOUNCE_LEN ? b4a.from(e.raw, 'hex') : null
      const a = raw ? readAnnounce(raw) : { k: e.k, raw: null, ts: 0, shares: false, held: 0, cc: null }
      if (a.k === e.k) this.known.set(e.k, { ...a, box: 'tried', b: this._bucket('tried', e.net, TRIED_BUCKETS), okAt: e.okAt, net: e.net })
    }
    this.prune()
  }
}

const wantEnc = {
  preencode (s, m) { s.end += 9 },
  encode (s, m) { c.fixed(8).encode(s, m.tag); c.uint8.encode(s, m.types) },
  decode (s) { return { tag: b4a.from(c.fixed(8).decode(s)), types: c.uint8.decode(s) } }
}
/** Up to LIST records of [size] bytes. */
const listEnc = (size) => ({
  preencode (s, l) { s.end += 1 + l.length * size },
  encode (s, l) { c.uint8.encode(s, l.length); for (const b of l) c.fixed(size).encode(s, b) },
  decode (s) {
    const n = c.uint8.decode(s)
    if (n > LIST) throw new Error('too many announces')
    return Array.from({ length: n }, () => b4a.from(c.fixed(size).decode(s)))
  }
})
const hopsEnc = listEnc(1 + ANNOUNCE_LEN) // the steps an announce has made, then the announce
const peersEnc = listEnc(ANNOUNCE_LEN)

export class PeerExchange {
  /**
   * gossip: the Gossip this rides on. keyPair: this node's. now: wall-clock ms. refused(k): never store, pass on or dial.
   * file: where what worked is kept, or null. room(): how many more neighbours to look for now. dial(k, done): starts a dial and returns true, or
   * false if it can't now; done(ok). full(group): enough neighbours on that network. found(): keys from the DHT that hyperswarm won't dial itself.
   */
  constructor ({ gossip, keyPair, now, refused = () => false, file = null, room = () => 0, dial = () => false, full = () => false, found = () => [], log = () => {}, rnd = Math.random }) {
    Object.assign(this, { gossip, keyPair, now, refused, file, room, dial, full, found, log, rnd })
    this.me = hexOf(keyPair.publicKey)
    this.table = new PeerTable({ now, rnd })
    this.station = null // hex
    this.wants = WANT_ANNOUNCES
    this.about = null // what this node says of itself: { shares, held, cc }, or null: it can't be connected to
    this.self = null // { raw, ts, cc, next } its own announce as last signed
    this.anchors = [] // two neighbours of the last session, dialled first
    this.seen = new Map() // key:ts of announces already handled -> ms
    this.dirty = false
    this.nextPick = 0
    this.stats = { heard: 0, passed: 0, asked: 0, told: 0, dials: 0, linked: 0 }
  }

  /** The station this node follows. Its listeners' announces are signed for it. */
  setStation (keyHex) {
    if (this.station === keyHex) return
    if (this.station) this.table = new PeerTable({ now: this.now, rnd: this.rnd })
    this.station = keyHex
    const key = b4a.from(keyHex, 'hex')
    this.key = key
    this.context = contextOf(key)
    this.tag = tagOf(key)
    this.self = null
    this._load()
    for (const l of this.gossip.links) { l.same = false; this.open(l) }
  }

  _load () {
    if (!this.file) return
    try {
      const j = JSON.parse(fs.readFileSync(this.file, 'utf8'))
      if (j.station !== this.station) return
      this.table.load(j)
      this.anchors = (Array.isArray(j.anchors) ? j.anchors : []).filter((k) => /^[0-9a-f]{64}$/.test(k)).slice(0, 2)
    } catch {}
  }

  save () {
    if (!this.file || !this.station) return
    const now = [...this.gossip.links].filter((l) => l.same && this.table.known.get(l.key)?.box === 'tried').map((l) => l.key)
    try {
      fs.writeFileSync(this.file + '.tmp', JSON.stringify({ station: this.station, anchors: (now.length ? now : this.anchors).slice(0, 2), ...this.table.toJSON() }))
      fs.renameSync(this.file + '.tmp', this.file)
      this.dirty = false
    } catch (e) { this.log('peers: not saved: ' + (e?.message || e)) }
  }

  /** What to tell others: { shares, held, cc }, or null while this node can't be connected to. wants: whether to be sent announces. */
  setAbout (about, wants = true) {
    this.about = about
    if (!about) this.self = null
    const w = wants ? WANT_ANNOUNCES : 0
    if (w === this.wants) return
    this.wants = w
    for (const l of this.gossip.links) this.open(l)
  }

  /** The messages of one link, always these four in this order (gossip.js attach). */
  attach (l, ch) {
    Object.assign(l, { same: false, wants: 0, queue: new Map(), queuedAt: 0, asked: false, told: false, answered: false, selfTs: 0, checks: CHECKS, checkAt: Date.now() })
    const g = this.gossip
    l.want = ch.addMessage(guarded({ encoding: wantEnc, onmessage: (m) => { if (g._allow(l, 9)) this._want(l, m) } }))
    l.announces = ch.addMessage(guarded({ encoding: hopsEnc, onmessage: (list) => { if (g._allow(l, 1 + list.length * (1 + ANNOUNCE_LEN))) this._announces(l, list) } }))
    l.getpeers = ch.addMessage(guarded({ encoding: c.uint8, onmessage: (n) => { if (g._allow(l, 1)) this._getpeers(l, n) } }))
    l.peers = ch.addMessage(guarded({ encoding: peersEnc, onmessage: (list) => { if (g._allow(l, 1 + list.length * ANNOUNCE_LEN)) this._peers(l, list) } }))
  }

  /** The link is open: say which station this is about, and whether announces are wanted. */
  open (l) { if (l.up && this.tag) l.want.send({ tag: this.tag, types: this.wants }) }

  _want (l, m) {
    const was = l.same
    l.same = !!this.tag && b4a.equals(m.tag, this.tag)
    l.wants = m.types
    if (!l.same) return // a listener of another station (Pass it on connects any two phones): nothing to exchange
    if (!was && l.out) { this.table.worked(l.key, l.group); this.dirty = true }
    this._tellSelf(l)
    if (!l.asked && this.table.fresh() < LOW) { l.asked = true; this.stats.asked++; l.getpeers.send(LIST) }
  }

  _tellSelf (l) {
    if (!this.self || !l.up || !l.same || !(l.wants & WANT_ANNOUNCES) || l.selfTs >= this.self.ts) return
    l.selfTs = this.self.ts
    l.announces.send([b4a.concat([b4a.from([0]), this.self.raw])])
  }

  /** One announce from [l]: 'bad' if it is provably false, else what became of it. solicited: in answer to this node's question. */
  _hear (l, raw, hop, solicited) {
    const a = readAnnounce(raw)
    if (a.k === this.me || this.refused(a.k)) return 'skip'
    const t = this.now() / 1000
    if (a.ts > t + AHEAD_S || a.ts < t - KEEP_S) return 'skip' // old, or one of the clocks is wrong: nobody's fault that can be proved
    const had = this.table.known.get(a.k)
    if (had && a.ts < had.ts + 0.9 * AGAIN_S) return 'skip' // known, or sooner than anyone may
    const id = a.k + ':' + a.ts
    if (this.seen.has(id)) return 'skip'
    const ms = Date.now()
    l.checks = Math.min(CHECKS, l.checks + Math.max(0, ms - l.checkAt) / CHECK_MS)
    l.checkAt = ms
    if (l.checks < 1) return 'skip'
    l.checks--
    if (!signed(raw, this.context)) return 'bad'
    this.seen.set(id, ms)
    if (this.seen.size > 2048) this.seen.delete(this.seen.keys().next().value)
    this.stats.heard++
    this.table.hear(a, l.group)
    if (a.k === l.key) this.table.worked(a.k, l.group)
    this.dirty = true
    if (!solicited && hop < HOPS && a.ts > t - RELAY_S) this._pass(l, a, hop + 1)
    return 'new'
  }

  _announces (l, list) {
    if (!l.same) return
    for (const b of list) if (this._hear(l, b.subarray(1), b[0], false) === 'bad') return this.gossip._strike(l, 'announce')
  }

  /** On to FANOUT peers, the same ones for the same listener all day, so sending it again and again doesn't take it further. */
  _pass (from, a, hop) {
    const day = Math.floor(a.ts / 86400)
    const rank = (l) => hexOf(crypto.hash([this.table.salt, b4a.from(a.k + day + l.key)]).subarray(0, 8))
    const to = [...this.gossip.links].filter((l) => l !== from && l.same && (l.wants & WANT_ANNOUNCES) && l.key !== a.k).map((l) => [rank(l), l]).sort((x, y) => x[0] < y[0] ? -1 : 1).slice(0, FANOUT)
    for (const [, l] of to) {
      if (!l.queue.size) l.queuedAt = Date.now()
      l.queue.delete(a.k)
      l.queue.set(a.k, b4a.concat([b4a.from([hop]), a.raw]))
      if (l.queue.size > QUEUE) l.queue.delete(l.queue.keys().next().value)
    }
  }

  /** What waits for [l]'s peer: with a beat, or on its own once it has waited long enough. */
  flush (l) {
    if (!l.up || !l.queue.size) return
    const all = [...l.queue.values()]
    l.queue.clear()
    this.stats.passed += all.length
    for (let i = 0; i < all.length; i += LIST) l.announces.send(all.slice(i, i + LIST))
  }

  _getpeers (l, n) {
    if (!l.same || l.told) return
    l.told = true
    const list = this.table.sample(Math.min(n, LIST), l.key)
    if (list.length) { this.stats.told += list.length; l.peers.send(list) }
  }

  _peers (l, list) {
    if (!l.same) return
    if (!l.asked || l.answered) return this.gossip._strike(l, 'peers nobody asked for')
    l.answered = true
    for (const raw of list) if (this._hear(l, raw, HOPS, true) === 'bad') return this.gossip._strike(l, 'peers')
  }

  /** Every 2 s (Mesh.gossip): this node's own announce, what waited long enough, the tables, and one dial at most. */
  tick () {
    if (!this.station) return
    const t = this.now()
    const ms = Date.now()
    if (this.about) {
      const s = this.self
      const due = !s || t >= s.next || s.next - t > 2000 * EVERY_S || (this.about.cc !== s.cc && t / 1000 - s.ts >= AGAIN_S)
      if (due) {
        const ts = Math.floor(t / 1000)
        this.self = { raw: makeAnnounce(this.keyPair, this.key, { ts, ...this.about }), ts, cc: this.about.cc, next: t + 1000 * EVERY_S * (0.7 + 0.6 * this.rnd()) }
        for (const l of this.gossip.links) { if (l.selfTs > ts) l.selfTs = 0; this._tellSelf(l) }
      }
    }
    for (const l of this.gossip.links) if (l.queue.size && (ms - l.queuedAt >= QUEUE_MS || ms < l.queuedAt)) this.flush(l)
    if (!(Math.abs(ms - this.prunedAt) < 60000)) {
      this.prunedAt = ms
      for (const l of this.gossip.links) if (l.same && this.table.known.get(l.key)?.box === 'tried') this.table.worked(l.key, l.group)
      this.table.prune()
    }
    if (this.dirty && !(Math.abs(ms - this.savedAt) < SAVE_MS)) { if (this.savedAt) this.save(); this.savedAt = ms }
    this._dialOne(ms)
  }

  _dialOne (ms) {
    if (ms < this.nextPick && this.nextPick - ms <= PICK_MS) return
    this.nextPick = ms + PICK_MS
    if (!(this.room() > 0)) return
    const live = new Set([...this.gossip.links].map((l) => l.key))
    const skip = (k) => k === this.me || k === this.station || live.has(k) || this.refused(k) || this.gossip.banned(k)
    // One found on the DHT now and then, so that what other listeners say is never this node's only way to anyone.
    const dht = this.found().filter((k) => !skip(k) && !((this.table.fails.get(k)?.next ?? 0) > this.now()))
    const any = dht.length ? dht[Math.floor(this.rnd() * dht.length)] : null
    const k = this.anchors.find((x) => !skip(x)) ?? (this.rnd() < 0.34 ? any : null) ?? this.table.pick({ skip, full: this.full }) ?? any
    if (!k) return
    const began = this.dial(k, (ok) => {
      if (ok) this.stats.linked++
      else this.table.failed(k)
    })
    if (!began) return // the dialler is busy: next time
    this.stats.dials++
    this.anchors = this.anchors.filter((x) => x !== k)
  }

  /** Listeners who said within the last [s] seconds that they follow this station, but for those in [linked]: how many, and where those are who show it. */
  others (s, linked) {
    const since = this.now() / 1000 - s
    const at = {}
    let n = 0
    for (const e of this.table.known.values()) {
      if (e.raw === null || e.ts < since || linked.has(e.k) || this.refused(e.k)) continue
      n++
      if (e.cc) at[e.cc] = (at[e.cc] ?? 0) + 1
    }
    return { n, at }
  }

  status () {
    const tried = [...this.table.known.values()].filter((e) => e.box === 'tried').length
    return { known: this.table.fresh(), tried, dials: this.stats.dials, linked: this.stats.linked }
  }

  close () { if (this.dirty || this.gossip.links.size) this.save() }
}

/**
 * Which connection to end when there are too many (Mesh maxConns), or null: none of these, so the newest has to go. HyperDHT and hyperswarm limit
 * only the connections a node makes, not those made to it, so without this one person could fill a phone with their own.
 * conns: [{ k, group, out, keep, upMs, rtt, gave }]; out: this node dialled it; keep: never end it; gave: bytes of music it sent.
 * After Bitcoin's rule: those that gave the most, are the nearest and have stayed the longest are safe, and of the rest the newest on the network
 * with the most connections goes. To hold a place, somebody would have to be useful.
 */
export function pickToDrop (conns, spare = 4) {
  let list = conns.filter((x) => !x.out && !x.keep)
  const safe = (score) => { list = list.sort((a, b) => score(b) - score(a)).slice(spare) }
  safe((x) => x.gave)
  safe((x) => -(x.rtt || 1e9))
  safe((x) => x.upMs)
  if (!list.length) return null
  const count = new Map()
  for (const x of conns) count.set(x.group, (count.get(x.group) ?? 0) + 1)
  const most = Math.max(...list.map((x) => count.get(x.group)))
  return list.filter((x) => count.get(x.group) === most).reduce((a, b) => b.upMs < a.upMs ? b : a).k
}
