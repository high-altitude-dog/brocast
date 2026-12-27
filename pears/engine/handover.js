// A station's key given to a co-host's phone (question 20, 27 Dec 2026; docs/phone-station.md).
//
// The code on the giver's screen holds no key. It says which phone to connect to, and a word that is good once. When a phone with that word is there, the
// giver's screen shows four digits and that phone's three-word name (a person's: engine/nym.js nymOfPerson); the digits are typed on the other phone, checked here, and only then does the key cross,
// over the connection between the two, which nobody in between can read (Noise, also through a relay). Three wrong tries end it, whoever made them, so
// somebody with a photograph of the code has 3 chances in 10,000, and the giver sees a name that isn't their friend's.
// The giver's phone is known by its key, from the code, so nobody can stand in for it. What this can't help against: a co-host who scans somebody else's
// code and types the digits read out to them. Both screens show the co-host's name, so the two can compare.
//
// Channel brocast/handover/1, opened by the new phone, only towards the phone it scanned; a phone that isn't giving anything doesn't answer it.
// JSON both ways:  new phone: { word } then { digits }    giver: { ask: { key, about }, left }, { left }, { secret }, { no: why }
// Bare-compatible. The secret and the digits are never logged.
import Protomux from 'protomux'
import c from 'compact-encoding'
import crypto from 'hypercore-crypto'
import b4a from 'b4a'
import { guarded } from './guard.js'
import { cleanFirefly, cleanListing } from './listing.js'

const PROTOCOL = 'brocast/handover/1'
export const TRIES = 3
export const SCAN_MS = 120000 // the code on the screen is good for this long, and the digits for as long again
export const REACH_MS = 45000 // the new phone gives up looking for the other after this

const hexOf = (b) => b4a.toString(b, 'hex')
const HEX64 = /^[0-9a-f]{64}$/
/** Whether two texts are the same, in a time that doesn't tell where they differ. */
const same = (a, b) => { if (typeof a !== 'string' || a.length !== b.length) return false; let d = 0; for (let i = 0; i < b.length; i++) d |= a.charCodeAt(i) ^ b.charCodeAt(i); return d === 0 }
/** Four digits, each number as likely as any other. */
export function fourDigits (random = crypto.randomBytes) {
  for (;;) { const b = random(2); const n = b[0] * 256 + b[1]; if (n < 60000) return String(n % 10000).padStart(4, '0') }
}

const short = (h) => b4a.toString(b4a.from(h, 'hex'), 'base64').replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '')
const long = (t) => hexOf(b4a.from(t.replace(/-/g, '+').replace(/_/g, '/'), 'base64'))
/** The link in the code: which phone, the word, and the station, for a phone that has none yet. Short, so that the squares are large. */
export const handoverLink = (phone, word, key) => 'brocast://cohost/' + [phone, word, key].map(short).join('/')

/** What the station says of itself, and its four colours for Firefly (f), which the listing has no room for. */
const cleanAbout = (v) => { const l = cleanListing(v); const f = l && cleanFirefly(v.f); return f ? { ...l, f } : l }

/** The phone that has the station. One offer at a time. told({ state, … }): waiting, digits, done, or ended with why: late, tries, stopped. */
export class Giver {
  constructor ({ me, nymOf, told, scanMs = SCAN_MS, digits = fourDigits }) { Object.assign(this, { me, nymOf, told, scanMs, digits, offer: null, muxes: new WeakSet() }) }

  /** A new code: its link. Any before it is dead. */
  start ({ secret, about, key }) {
    this._end(null)
    const o = this.offer = { secret, about: cleanAbout(about), key, word: hexOf(crypto.randomBytes(16)), who: null, code: null, left: TRIES, chans: new Set(), timer: null }
    this._until(o)
    return { link: handoverLink(this.me, o.word, key), ms: this.scanMs }
  }

  stop () { this._end('stopped') }

  _until (o) { clearTimeout(o.timer); o.timer = setTimeout(() => { if (this.offer === o) this._end('late') }, this.scanMs) }

  _end (why, more = {}) {
    const o = this.offer
    if (!o) return
    this.offer = null
    clearTimeout(o.timer)
    o.secret = null
    if (why !== 'done') for (const ch of o.chans) { try { ch.say.send({ no: why ?? 'stopped' }) } catch {} }
    if (why) this.told(why === 'done' ? { state: 'done', ...more } : { state: 'ended', why, ...more })
  }

  attach (conn) {
    const mux = Protomux.from(conn)
    if (this.muxes.has(mux)) return
    this.muxes.add(mux)
    const who = hexOf(conn.remotePublicKey)
    mux.pair({ protocol: PROTOCOL }, () => {
      if (!this.offer) return // refused by not being taken: the other phone's channel closes
      let mine = null // the offer this phone knows the word of
      const ch = mux.createChannel({ protocol: PROTOCOL, onclose: () => mine?.chans.delete(ch) })
      if (!ch) return
      ch.say = ch.addMessage(guarded({ encoding: c.json, onmessage: (m) => {
        const o = this.offer
        if (!m || typeof m !== 'object') return
        if ('word' in m) {
          if (!o || !same(m.word, o.word) || (o.who && o.who !== who)) return ch.say.send({ no: o?.who && same(m.word, o.word) ? 'taken' : 'late' })
          mine = o
          o.chans.add(ch)
          if (!o.who) {
            o.who = who
            o.code = this.digits()
            this._until(o)
            this.told({ state: 'digits', digits: o.code, nym: this.nymOf(who) })
          }
          return ch.say.send({ ask: { key: o.key, about: o.about }, left: o.left })
        }
        if (!('digits' in m) || !o || mine !== o || o.who !== who) return
        if (same(m.digits, o.code)) {
          ch.say.send({ secret: o.secret })
          return this._end('done', { nym: this.nymOf(who) })
        }
        if (--o.left <= 0) return this._end('tries', { nym: this.nymOf(who) })
        this.told({ state: 'digits', digits: o.code, nym: this.nymOf(who), left: o.left })
        ch.say.send({ left: o.left })
      } }))
      ch.open()
    })
  }
}

/** Whether [link] is a co-host's code: { phone, word, key }, or null. */
export function handoverOf (link) {
  const m = /^brocast:\/\/cohost\/([\w-]{43})\/([\w-]{22})\/([\w-]{43})\/?$/.exec(String(link ?? '').trim())
  if (!m) return null
  const [phone, word, key] = m.slice(1).map(long)
  return HEX64.test(phone) && HEX64.test(key) && word.length === 32 ? { phone, word, key } : null
}

/**
 * The new phone. told({ state, … }): reaching, ask { key, about, left }, have { secret, key, about }, ended with why: away (not found), late, taken, tries, stopped, or
 * wrong (what came isn't that station's key). connect(phone hex) dials it and leave(phone hex) stops that; keyOf(secret hex) gives the station's key.
 */
export class Taker {
  constructor ({ connect, leave, keyOf, told, reachMs = REACH_MS }) { Object.assign(this, { connect, leave, keyOf, told, reachMs, want: null }) }

  start (link) {
    const h = handoverOf(link)
    if (!h) return false
    this.stop()
    const w = this.want = { ...h, ch: null, ask: null, timer: null }
    w.timer = setTimeout(() => { if (this.want === w && !w.ask) this._end('away') }, this.reachMs)
    this.told({ state: 'reaching' })
    this.connect(w.phone)
    return true
  }

  /** Every connection, new or there already: does nothing unless it's the phone that was scanned. */
  attach (conn) {
    const w = this.want
    if (!w || w.ch || conn.destroying || hexOf(conn.remotePublicKey) !== w.phone) return
    const ch = Protomux.from(conn).createChannel({
      protocol: PROTOCOL,
      onclose: () => {
        if (this.want !== w || w.ch !== ch) return
        w.ch = null
        if (!conn.destroying) this._end('late') // it isn't giving anything now. A connection that broke is made again (hyperswarm)
      }
    })
    if (!ch) return
    w.ch = ch
    w.say = ch.addMessage(guarded({ encoding: c.json, onmessage: (m) => { if (this.want === w && m && typeof m === 'object') this._hear(w, m) } }))
    ch.open()
    w.say.send({ word: w.word })
  }

  _hear (w, m) {
    if (typeof m.no === 'string') return this._end(['late', 'taken', 'tries', 'stopped'].includes(m.no) ? m.no : 'late')
    if (typeof m.secret === 'string') {
      let key = null
      try { key = HEX64.test(m.secret) ? this.keyOf(m.secret) : null } catch {}
      if (!w.ask || key !== w.key) return this._end('wrong')
      this._end(null)
      return this.told({ state: 'have', secret: m.secret, ...w.ask })
    }
    const left = Number.isInteger(m.left) ? Math.max(0, Math.min(TRIES, m.left)) : TRIES
    if (m.ask && m.ask.key === w.key) { clearTimeout(w.timer); w.ask = { key: w.key, about: cleanAbout(m.ask.about) } }
    if (w.ask) this.told({ state: 'ask', ...w.ask, left })
  }

  /** The four digits, typed. False if there's no phone to say them to just now. */
  digits (text) {
    const w = this.want
    if (!w?.ask || !w.ch || !/^\d{4}$/.test(String(text))) return false
    w.say.send({ digits: String(text) })
    return true
  }

  stop () { this._end(null) }

  _end (why) {
    const w = this.want
    if (!w) return
    this.want = null
    clearTimeout(w.timer)
    this.leave(w.phone)
    w.ch?.close()
    if (why) this.told({ state: 'ended', why })
  }
}
