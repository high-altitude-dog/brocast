// The station's Keet conversation, for reading in Brocast (BL-286; docs/keet-relay.md). A relay beside the station reads the room (relay/); the station signs
// what it read, and phones pass it on. Nobody needs Keet to read along, and no phone but the relay's computer connects to the room.
//
// Two parts. The index is the newest messages by their hashes, oldest first, with a number that only goes up, signed by the station's key. The messages
// themselves aren't signed: a hash in the index says which they are, so one from any peer is as good. A new message costs each link the index
// (1.7 KB at most) and that message. An edited message is another hash; a deleted one is gone from the index, and then from this node.
//
// It has a channel of its own, brocast/chat/1, with an allowance of its own, so a busy room can't use up the heartbeat's. Messages: 0 the number I have,
// 1 an index, 2 the hashes I lack, 3 one message. A node passes an index on once it has all its messages. Bare-compatible.
import Protomux from 'protomux'
import c from 'compact-encoding'
import crypto from 'hypercore-crypto'
import b4a from 'b4a'
import fs from '#fs'
import { guarded } from './guard.js'
import { plain } from './listing.js'

export const MOST = 100 // messages
export const ALL_MAX = 64 * 1024 // bytes of all messages together; the oldest go first
export const TEXT_MAX = 1000 // characters
export const LINES_MAX = 30
export const BY_MAX = 40
const ITEM_MAX = 8192 // bytes of one message as JSON: a character can take six
const HASH = 16
const AHEAD_MS = 3600e3 // an index from further in the future than this isn't taken
const RATE = 8192 // bytes a second from, and to, each peer on average
const BURST = 2 * ALL_MAX + 8192
const STALL_MS = 10000 // a peer that gave an index has this long to give its messages
const STRIKES = 3
const SAVE_MS = 3000
const CONTEXT = b4a.from('brocast/chat/1')
const ITEM = b4a.from('brocast/chat/item/1')

const hex = (b) => b4a.toString(b, 'hex')
export const hashOf = (item) => b4a.from(crypto.hash([ITEM, item]).subarray(0, HASH))
const toSign = (key, body) => crypto.hash([CONTEXT, key, body])
const whole = (n, max) => Number.isSafeInteger(n) && n >= 0 && n <= max

/** Somebody's message as plain text: its own lines stay, nothing invisible does (listing.js). '' if nothing is left. */
export function plainLines (s) {
  if (typeof s !== 'string') return ''
  const lines = s.slice(0, 4 * TEXT_MAX).split(/\r\n|\r|\n/).slice(0, LINES_MAX).map((l) => plain(l.slice(0, 1000), TEXT_MAX))
  return [...lines.join('\n').replace(/\n{3,}/g, '\n\n').trim()].slice(0, TEXT_MAX).join('').trim()
}

/** A message, cleaned: { s: its number in the room, at: Unix seconds, by: a name, t: text, e: 1 if it was edited }; null if it isn't one. The same on both sides. */
export function cleanItem (v) {
  if (!v || typeof v !== 'object' || !whole(v.s, 2 ** 40) || !whole(v.at, 2 ** 36)) return null
  const t = plainLines(v.t)
  if (!t) return null
  const out = { s: v.s, at: v.at, by: plain(v.by, BY_MAX), t }
  if (v.e === 1) out.e = 1
  return out
}

/** What a relay's file holds, as the station signs it: { items: the newest messages as bytes, oldest first }. null if it can't be read. */
export function readFeed (text) {
  let list
  try { list = JSON.parse(text)?.messages } catch { return null }
  if (!Array.isArray(list)) return null
  const by = new Map()
  for (const m of list.slice(-4 * MOST)) { const x = cleanItem(m); if (x) by.set(x.s, x) }
  const out = []
  let bytes = 0
  for (const x of [...by.values()].sort((a, b) => b.s - a.s).slice(0, MOST)) {
    const b = b4a.from(JSON.stringify(x))
    if (b.length > ITEM_MAX || (bytes += b.length) > ALL_MAX) break
    out.unshift(b)
  }
  return { items: out }
}

const indexEnc = {
  preencode (s, x) { c.uint8.preencode(s, 1); c.uint.preencode(s, x.n); c.uint8.preencode(s, x.hashes.length); s.end += HASH * x.hashes.length },
  encode (s, x) { c.uint8.encode(s, 1); c.uint.encode(s, x.n); c.uint8.encode(s, x.hashes.length); for (const h of x.hashes) c.fixed(HASH).encode(s, h) },
  decode (s) {
    if (c.uint8.decode(s) !== 1) throw new Error('another version')
    const n = c.uint.decode(s)
    return { n, hashes: hashes(s) }
  }
}
function hashes (s) {
  const count = c.uint8.decode(s)
  if (count > MOST) throw new Error('too many')
  return Array.from({ length: count }, () => b4a.from(c.fixed(HASH).decode(s)))
}
const INDEX_MAX = 16 + HASH * MOST

/** An index as it was signed, or null if it isn't one. */
export function readIndex (body) {
  try {
    if (body.length > INDEX_MAX) return null
    const s = { start: 0, end: body.length, buffer: body }
    const x = indexEnc.decode(s)
    return s.start === s.end && whole(x.n, Number.MAX_SAFE_INTEGER) && new Set(x.hashes.map(hex)).size === x.hashes.length ? x : null
  } catch { return null }
}

export function signIndex (n, items, keyPair) {
  const body = c.encode(indexEnc, { n, hashes: items.map(hashOf) })
  return { key: keyPair.publicKey, sig: crypto.sign(toSign(keyPair.publicKey, body), keyPair.secretKey), body }
}

const signedEnc = {
  preencode (s, p) { c.fixed32.preencode(s, p.key); c.fixed64.preencode(s, p.sig); c.buffer.preencode(s, p.body) },
  encode (s, p) { c.fixed32.encode(s, p.key); c.fixed64.encode(s, p.sig); c.buffer.encode(s, p.body) },
  decode (s) {
    const p = { key: b4a.from(c.fixed32.decode(s)), sig: b4a.from(c.fixed64.decode(s)), body: b4a.from(c.buffer.decode(s) ?? b4a.alloc(0)) }
    if (p.body.length > INDEX_MAX) throw new Error('too long')
    return p
  }
}
const wantEnc = {
  preencode (s, l) { s.end += 1 + HASH * l.length },
  encode (s, l) { c.uint8.encode(s, l.length); for (const h of l) c.fixed(HASH).encode(s, h) },
  decode: hashes
}
const itemEnc = {
  preencode (s, b) { c.buffer.preencode(s, b) },
  encode (s, b) { c.buffer.encode(s, b) },
  decode (s) { const b = b4a.from(c.buffer.decode(s) ?? b4a.alloc(0)); if (b.length > ITEM_MAX) throw new Error('too long'); return b }
}

export class Talk {
  /** station(): the key of the station followed (hex), or null. now(): wall-clock ms, corrected. file: where it's kept, or null. ontalk({ n, messages }): what there is now. */
  constructor ({ station, now, file = null, log = () => {}, stallMs = STALL_MS }) {
    Object.assign(this, { station, now, file, log, stallMs })
    this.ontalk = () => {}
    this.links = new Set()
    this.key = null // whose index this is (hex)
    this.packed = null
    this.n = 0
    this.items = new Map() // hash (hex) -> bytes, in the index's order
    this.next = null // { packed, n, hashes, got, link, timer }: an index whose messages are still coming
    this.saving = null
    this.stats = { taken: 0, bad: 0, stalled: 0, limited: 0, sent: 0 }
  }

  /** The number of what this node has of the station followed now. */
  have () { return this.packed && this.key === this.station() ? this.n : 0 }

  /** What the app shows: { n: ms, when it last changed, messages: oldest first }; null if the station has never passed on a conversation. */
  view () {
    if (!this.have()) return null
    const messages = []
    for (const b of this.items.values()) { try { const m = cleanItem(JSON.parse(b4a.toString(b))); if (m) messages.push(m) } catch {} }
    return { n: this.n, messages }
  }

  /** The station's own: [items] as readFeed gives them. Says whether that was news. Signed again only when something changed. */
  publish (items, keyPair) {
    const key = hex(keyPair.publicKey)
    const was = this.key === key && this.packed ? [...this.items.keys()] : null
    const keys = items.map((b) => hex(hashOf(b)))
    if (was ? was.length === keys.length && was.every((k, i) => k === keys[i]) : !keys.length) return false
    const n = Math.max(was ? this.n + 1 : 1, Math.floor(this.now()))
    this._set(key, signIndex(n, items, keyPair), n, new Map(items.map((b, i) => [keys[i], b])))
    return true
  }

  _set (key, packed, n, items) {
    this._drop()
    Object.assign(this, { key, packed, n, items })
    this.saving ??= this.file ? setTimeout(() => { this.saving = null; this._save() }, SAVE_MS) : null
    this.saving?.unref?.()
    try { this.ontalk(this.view()) } catch {}
    for (const l of this.links) this._send(l)
  }

  _save () {
    try {
      const p = this.packed
      fs.writeFileSync(this.file + '.tmp', JSON.stringify({ key: hex(p.key), sig: hex(p.sig), body: hex(p.body), items: [...this.items.values()].map((b) => b4a.toString(b)) }))
      fs.renameSync(this.file + '.tmp', this.file)
    } catch (e) { this.log('chat: not saved: ' + (e?.message || e)) }
  }

  /** The kept one, if it's the followed station's: checked like one from a peer. */
  load () {
    if (!this.file) return
    try {
      const j = JSON.parse(fs.readFileSync(this.file, 'utf8'))
      const p = { key: b4a.from(j.key, 'hex'), sig: b4a.from(j.sig, 'hex'), body: b4a.from(j.body, 'hex') }
      const x = this._check(p)
      if (typeof x === 'string') return
      const got = new Map(j.items.map((t) => { const b = b4a.from(t); return [hex(hashOf(b)), b] }))
      const keys = x.hashes.map(hex)
      if (keys.every((k) => got.has(k))) this._set(j.key, p, x.n, new Map(keys.map((k) => [k, got.get(k)])))
    } catch {}
  }

  /** This node follows a (new) station. */
  followed () {
    if (this.packed && this.key === this.station()) return
    this._drop()
    if (this.packed) { this.key = this.packed = null; this.n = 0; this.items = new Map(); try { this.ontalk(null) } catch {} }
    this.load()
    for (const l of this.links) this._say(l)
  }

  /** 'old', 'bad', or the index, whose signature is good and which is newer than what's here. */
  _check (p) {
    if (hex(p.key) !== this.station()) return 'old' // no lie: a peer can follow another station
    const x = readIndex(p.body)
    if (!x || x.n > this.now() + AHEAD_MS) return 'bad'
    if (x.n <= this.have()) return 'old' // before the signature costs anything
    return crypto.verify(toSign(p.key, p.body), p.sig, p.key) ? x : 'bad'
  }

  attach (conn, createChannel = (o) => Protomux.from(conn).createChannel(o)) {
    const l = { up: false, theirs: null, faults: 0, in: { left: BURST, at: Date.now() }, out: { left: BURST, at: Date.now() } }
    l.ch = createChannel({
      protocol: 'brocast/chat/1',
      onopen: () => { l.up = true; this.links.add(l); this._say(l) },
      onclose: () => { l.up = false; this.links.delete(l); if (this.next?.link === l) this._again() }
    })
    if (!l.ch) return null
    l.haveMsg = l.ch.addMessage(guarded({ encoding: c.uint, onmessage: (n) => { if (this._allow(l.in, 8)) { l.theirs = n; this._send(l) } } }))
    l.indexMsg = l.ch.addMessage(guarded({ encoding: signedEnc, onmessage: (p) => { if (this._allow(l.in, 100 + p.body.length)) this._index(l, p) } }))
    l.wantMsg = l.ch.addMessage(guarded({ encoding: wantEnc, onmessage: (list) => { if (this._allow(l.in, 1 + HASH * list.length)) this._give(l, list) } }))
    l.itemMsg = l.ch.addMessage(guarded({ encoding: itemEnc, onmessage: (b) => { if (this._allow(l.in, 4 + b.length)) this._item(l, b) } }))
    l.ch.open()
    return l
  }

  _allow (a, bytes) {
    const t = Date.now()
    a.left = Math.min(BURST, a.left + Math.max(0, t - a.at) / 1000 * RATE)
    a.at = t
    if (a.left < bytes) { this.stats.limited++; return false }
    a.left -= bytes
    return true
  }

  _fault (l) {
    this.stats.bad++
    if (++l.faults < STRIKES) return
    l.up = false
    this.links.delete(l)
    if (this.next?.link === l) this._again()
    l.ch.close() // this channel only: the peer's music is checked block by block
  }

  _say (l) { if (l.up) l.haveMsg.send(this.have()) }

  _send (l) {
    const n = this.have()
    if (!l.up || !n || l.theirs === null || l.theirs >= n || !this._allow(l.out, 100 + this.packed.body.length)) return
    l.theirs = n
    this.stats.sent++
    l.indexMsg.send(this.packed)
  }

  _index (l, p) {
    const x = this._check(p)
    if (x === 'bad') return this._fault(l)
    if (x === 'old') return
    l.theirs = Math.max(l.theirs ?? 0, x.n)
    if (this.next && this.next.n >= x.n) return // its messages are on their way from another peer
    const got = new Map()
    const old = this.have() ? this.items : new Map()
    for (const from of [old, this.next?.got ?? new Map()]) for (const h of x.hashes) { const k = hex(h); if (from.has(k)) got.set(k, from.get(k)) }
    this._drop()
    this.next = { packed: p, n: x.n, keys: x.hashes.map(hex), got, link: l, timer: null }
    const lack = x.hashes.filter((h) => !got.has(hex(h)))
    if (!lack.length) return this._whole()
    this.next.timer = setTimeout(() => { this.stats.stalled++; this._fault(l); if (this.next?.link === l) this._again() }, this.stallMs)
    l.wantMsg.send(lack)
  }

  _give (l, list) {
    if (!this.have()) return
    for (const h of list) {
      const b = this.items.get(hex(h))
      if (b && this._allow(l.out, 4 + b.length)) l.itemMsg.send(b)
    }
  }

  _item (l, b) {
    const x = this.next
    if (x?.link !== l) return // late, for an index that was replaced
    const k = hex(hashOf(b))
    if (!x.keys.includes(k)) return // likewise
    x.got.set(k, b)
    if (x.got.size === x.keys.length) this._whole()
  }

  _whole () {
    const x = this.next
    this.stats.taken++
    this._set(hex(x.packed.key), x.packed, x.n, new Map(x.keys.map((k) => [k, x.got.get(k)])))
  }

  _drop () { clearTimeout(this.next?.timer); this.next = null }

  /** The peer that was giving an index stopped: the others are asked again. */
  _again () { this._drop(); for (const l of this.links) this._say(l) }

  close () { this._drop(); if (this.saving) { clearTimeout(this.saving); this.saving = null; this._save() } }
}
