// The station's heartbeat and its record, passed from phone to phone (BL-041; docs/mesh-gossip-design.md, steps 0 to 3). "The station is live" used
// to be a neighbour's unsigned word in the hello, which anyone could fake, and phones had to dial the station to be sure.
//
// The heartbeat is a hash chain. For each record the station signs, it makes h_1 … h_n from a secret, each the hash of the next, and puts h_0
// (the anchor) in the record. Every 121 s it gives out the next one. Anyone can check h_i by hashing it back to one they know; nobody but the
// station can make h_(i+1). So a beat needs no signature (21 bytes) and can come from any peer.
//
// Freshness comes from the beat's number, never from when it arrived: an old beat played back can't make the station look live. A phone whose
// clock is wrong is told from a stale beat by the next one: see Chain.take.
//
// Playing never waits on any of this. What it changes: whether a phone dials the station (host/worklet.js resolve).
// Channel brocast/gossip/1, binary: message 0 is a beat, 1 the station's record, 2 to 5 the peer exchange (peers.js), 6 and 7 the
// list of stations (directory.js), 8 and 9 the release list (releases.js), 10 and 11 the satellites' orbits (orbits.js). Later kinds take the next numbers; Protomux drops numbers a side doesn't know. Bare-compatible.
import Protomux from 'protomux'
import c from 'compact-encoding'
import crypto from 'hypercore-crypto'
import b4a from 'b4a'
import { openRecord, newer, recordEnc } from './pointer.js'
import { groupOf } from './peers.js'
import { guarded } from './guard.js'

export const BEAT_S = 121
export const BEATS = 1024 // one chain: 34 h
export const RENEW_S = 24 * 3600 // a new chain at least this often, so a phone hashes back at most 1024 steps and a leaked secret is one day's
export const JITTER = 0.1 // each beat goes out up to this share of the interval early or late
export const FRESH = 2 // live: the newest beat is at most this many intervals behind
const FAR = 30 // a first beat further than this (1 h) from the phone's clock never counts as live

const LINK = 16 // bytes
const hash = (parts) => b4a.from(crypto.hash(parts).subarray(0, LINK))
const u32 = (n) => { const b = b4a.alloc(4); for (let k = 0; k < 4; k++) b[k] = (n >>> (8 * k)) & 255; return b }
const u64 = (n) => b4a.concat([u32(n >>> 0), u32(Math.floor(n / 2 ** 32))])

const step = (stationKey, seq, k, next) => hash([b4a.from('brocast/beat/1'), stationKey, u64(seq), u32(k), next])

/** The station's chain for record [seq]: [h_0 (the anchor), h_1, …, h_n]. The same device and seq give the same chain, so a restart goes on with it. */
export function makeChain (deviceSeed, stationKey, seq, n = BEATS) {
  const h = new Array(n + 1)
  h[n] = hash([b4a.from('brocast/beat/seed'), deviceSeed, stationKey, u64(seq)])
  for (let k = n - 1; k >= 0; k--) h[k] = step(stationKey, seq, k, h[k + 1])
  return h
}

/** One record's chain as a phone follows it. now: wall-clock ms, corrected by the app's flowtime (mesh.js _now). */
export class Chain {
  constructor ({ key, seq, chain, now, was = null }) {
    this.key = key
    this.seq = seq
    this.c = chain
    this.now = now
    this.i = 0 // the newest beat known, and its value; 0 is the anchor
    this.h = b4a.from(chain.a, 'hex')
    this.lag = 0 // beats' numbers minus this phone's clock's: other than 0 only when one of the clocks is wrong
    this.tied = 0 // raw() when lag was last set
    this.sure = Math.abs(this.raw()) <= FRESH // the record was signed just now: as good as a beat
    if (!this.sure && was?.sure && Math.abs(this.raw() + was.lag) <= FRESH) { this.lag = was.lag; this.sure = true }
  }

  /** The beat due now by this phone's clock. */
  raw () { return Math.floor((this.now() / 1000 - this.c.t0) / this.c.iv) }

  /**
   * A beat from a peer. 'new', 'old' (known or older) or 'bad' (not the station's).
   * It counts as live if its number fits the clock. If it doesn't, either the beat is old (the station is gone, and a peer passed on its last one)
   * or a clock is wrong. The next few minutes tell which: only a station that is up goes on giving beats, in step with this phone's clock.
   */
  take (i, h) {
    if (i <= this.i) return 'old'
    if (!Number.isInteger(i) || i > this.c.n || h.length !== LINK) return 'bad'
    let x = h
    for (let k = i - 1; k >= this.i; k--) x = step(this.key, this.seq, k, x)
    if (!b4a.equals(x, this.h)) return 'bad'
    this.i = i
    this.h = b4a.from(h)
    const raw = this.raw()
    const off = i - raw
    if (Math.abs(off) <= FRESH) { this.lag = 0; this.sure = true } else if (Math.abs(off - this.lag) > FRESH) { this.lag = off; this.tied = raw; this.sure = false } else if (!this.sure) this.sure = raw - this.tied >= FRESH && Math.abs(off) <= FAR
    return 'new'
  }

  /** Whether the station gave a beat in the last few intervals (4 to 6 min). */
  fresh () { return this.sure && this.i >= this.raw() + this.lag - FRESH }

  /** Seconds since the newest beat was due, or null if that can't be known. */
  ageS () { return this.sure ? Math.max(0, Math.round(this.now() / 1000 - this.c.t0 - (this.i - this.lag) * this.c.iv)) : null }
}

const beatEnc = {
  preencode (s, m) { c.uint8.preencode(s, m.tag); c.uint.preencode(s, m.i); s.end += LINK; c.uint8.preencode(s, m.flags) },
  encode (s, m) { c.uint8.encode(s, m.tag); c.uint.encode(s, m.i); c.fixed(LINK).encode(s, m.h); c.uint8.encode(s, m.flags) },
  decode (s) { return { tag: c.uint8.decode(s), i: c.uint.decode(s), h: b4a.from(c.fixed(LINK).decode(s)), flags: c.uint8.decode(s) } }
}
const RATE = 2048 // bytes a second each peer may send on this channel, on average
const BURST = 16384
const STRIKES = 3 // this many provably false messages within STRIKE_MS and nothing on this channel is taken from the peer for BAN_MS
const STRIKE_MS = 600000
const BAN_MS = 3600000
const RELAY_MS = 1000 // a beat is passed on after 0 to this long, at random

export class Gossip {
  /** now: as in Chain. onrecord(packed, fromKey): a newer signed record. onbeat(fromKey, wasFresh): a new beat. log(text). */
  constructor ({ now, onrecord = () => {}, onbeat = () => {}, log = () => {}, relayMs = RELAY_MS }) {
    Object.assign(this, { now, onrecord, onbeat, log, relayMs })
    this.links = new Set()
    this.px = null // the PeerExchange, whose messages go on this channel too
    this.dir = null // and the Directory, after it
    this.releases = null // and the Releases, after that
    this.orbits = null // and the Orbits, last
    this.talk = null // the Talk (talk.js): a channel of its own; only told which station is followed
    this.key = null // the station followed (hex)
    this.packed = null
    this.rec = null // the opened record
    this.chain = null
    this.strikes = new Map() // peer key -> times
    this.bans = new Map() // peer key -> until
    this.timer = null
    this.stats = { beats: 0, old: 0, bad: 0, records: 0, limited: 0, sent: 0 }
  }

  /** Whether the station is known to be live now by its own word; null if its record has no chain (an older station) or nothing is known yet. */
  live () {
    if (!this.chain) return null
    return this.rec.state !== 'off' && this.chain.fresh()
  }

  /** The station this node follows, so its record can be taken from a peer before this node has one. */
  follow (keyHex) { const other = keyHex !== this.key; this.key = keyHex; this.px?.setStation(keyHex); if (other) { this.orbits?.followed(); this.talk?.followed() } }

  /** This node's record of its station, already checked by its owner (StationPointer, StationRecord): passed on to every peer that hasn't it. */
  setRecord (packed) {
    const r = packed && openRecord(b4a.from(packed.key, 'hex'), packed)
    if (!r || (this.rec && this.packed.key === packed.key && !newer(r, this.rec))) return
    const sameKey = this.packed?.key === packed.key
    if (!sameKey) for (const l of this.links) { l.seq = -1; l.value = null }
    const other = this.key !== packed.key
    this.key = packed.key
    this.px?.setStation(packed.key)
    if (other) { this.orbits?.followed(); this.talk?.followed() }
    this.packed = packed
    this.rec = r
    this.chain = r.chain ? new Chain({ key: b4a.from(packed.key, 'hex'), seq: r.seq, chain: r.chain, now: this.now, was: sameKey ? this.chain : null }) : null
    this._flush() // at once: it's rare, and it can be news of a move
  }

  /** The station's own next beat. */
  release (i, h) {
    if (this.chain?.take(i, h) === 'new') this._flush()
  }

  banned (key) {
    const until = this.bans.get(key)
    if (until === undefined) return false
    if (Date.now() < until && until - Date.now() <= BAN_MS) return true
    this.bans.delete(key)
    return false
  }

  /** createChannel is for tests (tools/fake-links.js). */
  attach (conn, createChannel = (opts) => Protomux.from(conn).createChannel(opts)) {
    const key = b4a.toString(conn.remotePublicKey, 'hex')
    if (this.banned(key)) return
    // out: this node dialled it. group: its network, as this side sees it (peers.js).
    const l = { key, up: false, seq: -1, value: null, sentBeat: 0, theirBeat: 0, tokens: BURST, at: Date.now(), ch: null, out: !!conn.isInitiator, group: groupOf(conn.rawStream?.remoteHost, conn.forcedRelay ? 'relayed' : conn.brocastPath) }
    const ch = createChannel({
      protocol: 'brocast/gossip/1',
      onopen: () => { l.up = true; this.links.add(l); this._send(l); this.px?.open(l); if (l.release) this.releases.open(l); if (l.orbits) this.orbits.open(l) },
      onclose: () => { l.up = false; this.links.delete(l) }
    })
    if (!ch) return
    this.lastLink = l
    l.ch = ch
    l.beat = ch.addMessage(guarded({ encoding: beatEnc, onmessage: (m) => { if (this._allow(l, 24)) this._beat(l, m) } }))
    l.record = ch.addMessage(guarded({ encoding: recordEnc, onmessage: (p) => { if (this._allow(l, 104 + p.value.length / 2)) this._record(l, p) } }))
    this.px?.attach(l, ch)
    if (this.px) this.dir?.attach(l, ch) // the messages are numbered by their order, so never without the ones before
    if (this.px && this.dir) this.releases?.attach(l, ch)
    if (this.px && this.dir && this.releases) this.orbits?.attach(l, ch)
    ch.open()
  }

  /** What [l]'s peer lacks: the record, then the newest beat, in one frame. */
  _send (l) {
    if (!l.up || !this.packed) return
    const record = l.seq < this.rec.seq || (l.seq === this.rec.seq && l.value !== this.packed.value)
    if (record) { l.sentBeat = 0; l.theirBeat = 0 }
    const i = this.chain?.i ?? 0
    const beat = i > Math.max(l.sentBeat, l.theirBeat) && l.seq <= this.rec.seq
    if (!record && !beat) return
    l.ch.cork()
    try {
      if (record) { l.record.send(this.packed); l.seq = this.rec.seq; l.value = this.packed.value }
      if (beat) { l.beat.send({ tag: this.rec.seq % 256, i, h: this.chain.h, flags: this.rec.state === 'off' ? 1 : 0 }); l.sentBeat = i; this.stats.sent++; this.px?.flush(l) }
    } finally { l.ch.uncork() }
  }

  _flush () { for (const l of this.links) this._send(l) }

  _beat (l, m) {
    if (!this.chain || l.value !== this.packed.value || m.tag !== this.rec.seq % 256) return // a chain this phone doesn't follow, or not yet: its record comes first
    const was = this.chain.fresh()
    const r = this.chain.take(m.i, m.h)
    if (r === 'bad') { this.stats.bad++; return this._strike(l, 'beat ' + m.i) }
    l.theirBeat = Math.max(l.theirBeat, Math.min(m.i, this.chain.i))
    if (r === 'old') { this.stats.old++; return }
    this.stats.beats++
    this.onbeat(l.key, was)
    this.timer ??= setTimeout(() => { this.timer = null; this._flush() }, Math.floor(Math.random() * this.relayMs))
  }

  _record (l, p) {
    if (p.key !== this.key) return // another station's, or this node follows none yet
    l.seq = p.seq
    l.value = p.value
    l.sentBeat = 0
    l.theirBeat = 0
    if (this.rec && (p.seq < this.rec.seq || (p.seq === this.rec.seq && p.value === this.packed.value))) return this._send(l)
    const r = openRecord(b4a.from(p.key, 'hex'), p)
    if (!r) { this.stats.bad++; l.seq = -1; return this._strike(l, 'record ' + p.seq) }
    // Two devices signed the same number: every node counts the same one of them, and this one has it.
    if (this.rec && !newer(r, this.rec)) return this._send(l)
    this.stats.records++
    this.onrecord(p, l.key) // the owner takes it and calls setRecord, which passes it on
  }

  /** The peer's allowance, before anything is hashed or checked. */
  _allow (l, bytes) {
    const t = Date.now()
    l.tokens = Math.min(BURST, l.tokens + Math.max(0, t - l.at) / 1000 * RATE)
    l.at = t
    if (l.tokens < bytes) { this.stats.limited++; return false }
    l.tokens -= bytes
    return true
  }

  _strike (l, what) {
    const t = Date.now()
    const times = (this.strikes.get(l.key) ?? []).filter((x) => t - x >= 0 && t - x < STRIKE_MS)
    times.push(t)
    this.strikes.delete(l.key) // newest last
    if (times.length < STRIKES) this.strikes.set(l.key, times)
    if (this.strikes.size > 1000) this.strikes.delete(this.strikes.keys().next().value)
    if (times.length < STRIKES) return
    // Only this channel: the music from it is checked block by block, so a peer that lies here can still be useful, and can't do harm.
    this.log('gossip: ' + l.key.slice(0, 8) + ' sent ' + STRIKES + ' false messages (last: ' + what + '): not listened to for an hour')
    this.bans.set(l.key, t + BAN_MS)
    if (this.bans.size > 1000) this.bans.delete(this.bans.keys().next().value)
    l.up = false
    this.links.delete(l)
    l.ch.close()
  }

  close () { clearTimeout(this.timer); this.timer = null }
}
