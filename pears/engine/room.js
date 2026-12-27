// A few phones on one Wi-Fi doing something together (the speaker test, 26 Dec 2026): short messages between phones that are connected straight to
// each other on the same network, and never any further. The app says what's in them and checks them; this only carries them. Nothing is taken unless
// the app has a room open, and nothing is passed on. Never for timing: a message can wait behind music, so clocks are compared over plain UDP.
// Bare-compatible.
import Protomux from 'protomux'
import c from 'compact-encoding'
import { guarded } from './guard.js'

const MAX = 1300 // bytes: one message
const RATE = 80 // messages a second taken from one phone

/** onmessage(bytes, the public key the sender's connection proved, its address on this Wi-Fi). */
export class Room {
  constructor () { this.on = false; this.links = new Set(); this.onmessage = null; this.taken = 0 }

  attach (conn) {
    const l = { conn, ch: null, msg: null, tokens: RATE, at: Date.now() }
    l.ch = Protomux.from(conn).createChannel({ protocol: 'brocast/room/1', onclose: () => this.links.delete(l) })
    if (!l.ch) return
    l.msg = l.ch.addMessage(guarded({ encoding: c.raw, onmessage: (b) => this._take(l, b) }))
    l.ch.open()
    this.links.add(l)
  }

  /** To every phone on this Wi-Fi that's connected straight to this one. Returns how many. */
  send (b) {
    if (!this.on || !b?.length || b.length > MAX) return 0
    let n = 0
    for (const l of this.links) if (l.ch.opened && l.conn.brocastPath === 'lan') { try { l.msg.send(b); n++ } catch {} }
    return n
  }

  _take (l, b) {
    const t = Date.now()
    l.tokens = Math.min(RATE, l.tokens + (t - l.at) * RATE / 1000); l.at = t
    if (l.tokens < 1) return
    l.tokens--
    if (!this.on || !this.onmessage || !b.length || b.length > MAX || l.conn.brocastPath !== 'lan') return
    this.taken++
    this.onmessage(b, l.conn.remotePublicKey, l.conn.rawStream?.remoteHost ?? null)
  }
}
