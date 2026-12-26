// The release list (BL-201; docs/release-list.md): how a phone learns that there's a newer app, or that the one it has was withdrawn. Android can't
// call an APK back, and there's no app store behind this app, so the app has to be told, over the mesh.
//
// The list is a short text signed by the holders of the release-list keys: any two of the keys in release-keys.json. They aren't the key that signs the
// APK. One stolen or lost key does nothing. Its number only goes up, so an old list can't be played back over a newer one. Anyone can pass it on.
//
// What it can do is little, on purpose: say something in a notice, name the newest version, and turn off one of the features the app names itself. It
// can't install anything, carry a link, or stop the music, not even with every key stolen. After its expiry date it still says what it said, and the app
// adds that it can't check for updates.
//
// Until release-keys.json has three keys, nothing here does anything. Messages 8 (the number I have) and 9 (a list) of the gossip channel. Bare-compatible.
import c from 'compact-encoding'
import crypto from 'hypercore-crypto'
import b4a from 'b4a'
import fs from '#fs'
import { plain } from './listing.js'
import KEYS from './release-keys.json' with { type: 'json' }
import { guarded } from './guard.js'

export const NEED = 2 // signatures by different keys
export const LEAST = 3 // keys there must be: with two, losing one would be the end of it
const KEYS_MAX = 8
export const BODY_MAX = 4096 // bytes
export const WHY_MAX = 200
export const WITHDRAWN_MAX = 20
const CONTEXT = b4a.from('brocast/release-list/1')
const HEX32 = /^[0-9a-f]{64}$/
const whole = (n, max) => Number.isSafeInteger(n) && n > 0 && n <= max

/** What the keys sign. */
export const toSign = (body) => crypto.hash([CONTEXT, body])

const usable = (keys) => Array.isArray(keys) && keys.length >= LEAST && keys.length <= KEYS_MAX && keys.every((k) => HEX32.test(k)) && new Set(keys).size === keys.length

/** The list in [body] (bytes), whoever wrote it, or null if it isn't one: { n, exp, newest: { code, name, sha256 } or null, withdrawn: [{ from, to, why, off }] }. */
export function readBody (body) {
  try {
    if (body.length > BODY_MAX) return null
    const v = JSON.parse(b4a.toString(body))
    if (v?.v !== 1 || !whole(v.n, 1e9) || !whole(v.exp, 1e11)) return null
    const w = v.withdrawn ?? []
    if (!Array.isArray(w) || w.length > WITHDRAWN_MAX) return null
    const withdrawn = w.map((x) => ({ from: x.from, to: x.to, why: plain(x.why, WHY_MAX), off: (Array.isArray(x.off) ? x.off : []).filter((f) => typeof f === 'string' && /^[a-z-]{1,24}$/.test(f)).slice(0, 8) }))
    if (withdrawn.some((x) => !whole(x.from, 2e9) || !whole(x.to, 2e9) || x.to < x.from || !x.why)) return null
    const t = v.newest
    if (t != null && (!whole(t.code, 2e9) || !/^[0-9A-Za-z][0-9A-Za-z.-]{0,30}$/.test(t.name) || !HEX32.test(t.sha256))) return null
    return { n: v.n, exp: v.exp, newest: t ? { code: t.code, name: t.name, sha256: t.sha256 } : null, withdrawn }
  } catch { return null }
}

/** A list as passed on ({ body: bytes, sigs: [{ k: the key's place, sig }] }), checked: what readBody gives, or null unless enough different keys signed these very bytes. */
export function openList (p, keys = KEYS) {
  if (!usable(keys) || !p?.body || !Array.isArray(p.sigs) || p.sigs.length > KEYS_MAX) return null
  const m = toSign(p.body)
  const good = new Set()
  for (const { k, sig } of p.sigs) {
    if (!Number.isInteger(k) || k < 0 || k >= keys.length || good.has(k) || sig?.length !== 64) continue
    if (crypto.verify(m, sig, b4a.from(keys[k], 'hex'))) good.add(k)
  }
  return good.size >= NEED ? readBody(p.body) : null
}

/** What the list says to version [code] of the app at [nowS]: { n, expired, newest (only if it's newer), withdrawn: why or null, off: features }. */
export function saysTo (list, code, nowS) {
  const mine = list.withdrawn.filter((w) => code >= w.from && code <= w.to)
  return {
    n: list.n, expired: nowS > list.exp, newest: list.newest && list.newest.code > code ? list.newest : null,
    withdrawn: mine[0]?.why ?? null, off: [...new Set(mine.flatMap((w) => w.off))]
  }
}

/** As kept in a file and handed out by tools/release-list.js. */
export const toFile = (p) => JSON.stringify({ body: b4a.toString(p.body), sigs: p.sigs.map((s) => ({ k: s.k, sig: b4a.toString(s.sig, 'hex') })) })
export function fromFile (text) {
  try {
    const j = JSON.parse(text)
    return { body: b4a.from(j.body), sigs: j.sigs.slice(0, KEYS_MAX).map((s) => ({ k: s.k, sig: b4a.from(s.sig, 'hex') })) }
  } catch { return null }
}

const listEnc = {
  preencode (s, p) { c.buffer.preencode(s, p.body); s.end += 1 + p.sigs.length * 65 },
  encode (s, p) { c.buffer.encode(s, p.body); c.uint8.encode(s, p.sigs.length); for (const x of p.sigs) { c.uint8.encode(s, x.k); c.fixed64.encode(s, x.sig) } },
  decode (s) {
    const body = b4a.from(c.buffer.decode(s) ?? b4a.alloc(0))
    const n = c.uint8.decode(s)
    if (n > KEYS_MAX) throw new Error('too many signatures')
    return { body, sigs: Array.from({ length: n }, () => ({ k: c.uint8.decode(s), sig: b4a.from(c.fixed64.decode(s)) })) }
  }
}

export class Releases {
  /** gossip: the Gossip whose channel this goes on. file: where the list is kept, or null. onlist(list): a newer one. keys: for tests. */
  constructor ({ gossip = null, file = null, onlist = () => {}, log = () => {}, keys = KEYS }) {
    Object.assign(this, { gossip, file, onlist, log, keys })
    this.on = usable(keys)
    this.packed = null
    this.list = null
    if (this.on && file) { try { this._take(fromFile(fs.readFileSync(file, 'utf8'))) } catch {} }
  }

  get n () { return this.list?.n ?? 0 }

  _take (p) {
    const list = p && openList(p, this.keys)
    if (!list || list.n <= this.n) return false
    this.packed = { body: p.body, sigs: p.sigs }
    this.list = list
    return true
  }

  /** A list from anywhere. 'new' if it was taken; 'old' if this phone's is as new; 'bad' if it isn't signed as it should be. */
  offer (p) {
    if (!this.on) return 'old'
    const claims = p?.body && readBody(p.body)
    if (claims && claims.n <= this.n) return 'old' // before its signatures cost anything
    if (!claims || !this._take(p)) return 'bad'
    if (this.file) {
      try { fs.writeFileSync(this.file + '.tmp', toFile(this.packed)); fs.renameSync(this.file + '.tmp', this.file) } catch (e) { this.log('release list: not saved: ' + (e?.message || e)) }
    }
    this.log('release list ' + this.n + (this.list.newest ? ', newest version ' + this.list.newest.name : ''))
    try { this.onlist(this.list) } catch {}
    for (const l of this.gossip?.links ?? []) this._send(l)
    return 'new'
  }

  /** The messages of one link: 8 and 9 of the gossip channel, after the list of stations' (gossip.js attach). */
  attach (l, ch) {
    l.releaseN = null // what the peer has, once it has said
    l.haveRelease = ch.addMessage(guarded({ encoding: c.uint, onmessage: (n) => { if (this.gossip._allow(l, 4)) { l.releaseN = n; this._send(l) } } }))
    l.release = ch.addMessage(guarded({ encoding: listEnc, onmessage: (p) => {
      if (!this.on || !this.gossip._allow(l, p.body.length + 65 * p.sigs.length)) return
      const r = this.offer(p)
      if (r === 'bad') return this.gossip._strike(l, 'a release list')
      l.releaseN = Math.max(l.releaseN ?? 0, readBody(p.body).n)
    } }))
  }

  open (l) { if (this.on) l.haveRelease.send(this.n) }

  _send (l) {
    if (!this.on || !l.up || l.releaseN === null || l.releaseN >= this.n) return
    l.releaseN = this.n
    l.release.send(this.packed)
  }
}
