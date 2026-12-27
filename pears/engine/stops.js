// Reports of Brocast stopping by itself, from a phone to its station (user, 27 Dec 2026). Only when the listener sends one, after reading all of it, and
// only over the phone's own connection to the station, which nobody in between can read. Never through other listeners.
//
// The phone opens the channel when it has something to send, and only to the station's own key. Only a station that was started to take reports answers;
// any other closes the channel, and the phone says so. The station keeps the text alone: no name, key or address with it. Anyone can write to it, so what
// comes is limited in size and number, and stripped of the characters that could play tricks in the window it's read in. Bare-compatible.
//
// Channel brocast/stop/1: message 0 is a report (UTF-8), message 1 the station's answer (one byte, ANSWERS).
import Protomux from 'protomux'
import c from 'compact-encoding'
import b4a from 'b4a'
import { guarded } from './guard.js'

const PROTOCOL = 'brocast/stop/1'
export const MAX = 40000 // bytes: the app keeps a report under 12,000 characters
export const ANSWERS = ['refused', 'kept', 'full']
const DAY = 24 * 3600e3

/** The report as it may be kept: line ends and plain text only, or null if it isn't one. */
export function cleanStop (b) {
  if (!b?.length || b.length > MAX) return null
  // eslint-disable-next-line no-control-regex
  const s = b4a.toString(b).replace(/\r\n?/g, '\n').replace(/[\u0000-\u0008\u000b-\u001f\u007f-\u009f\u200b-\u200f\u2028-\u202e\u2060-\u206f\ufeff\ufffd]/g, '').trim()
  return s.startsWith('Brocast: ') ? s + '\n' : null
}

/** The phone's side. Resolves to 'kept', 'full', 'refused' (this station takes none) or 'silent' (no answer in time). */
export function sendStop (conn, text, { waitMs = 15000 } = {}) {
  return new Promise((resolve) => {
    let ch = null
    const end = (r) => { clearTimeout(timer); resolve(r); ch?.close() }
    const timer = setTimeout(() => end('silent'), waitMs)
    const b = b4a.from(text)
    if (!b.length || b.length > MAX) return end('refused')
    ch = Protomux.from(conn).createChannel({ protocol: PROTOCOL, onclose: () => end(conn.destroying ? 'silent' : 'refused') })
    if (!ch) return end('silent') // one is on its way already
    const report = ch.addMessage(guarded({ encoding: c.raw, onmessage: () => {} }))
    ch.addMessage(guarded({ encoding: c.uint8, onmessage: (n) => end(ANSWERS[n] ?? 'refused') }))
    ch.open()
    report.send(b)
  })
}

/** The station's side. keep(text) stores one and returns 'kept', or 'full' when there's no more room for them. */
export class StopDesk {
  constructor ({ keep, perPeer = 5, perDay = 200, now = () => Date.now() }) {
    Object.assign(this, { keep, perPeer, perDay, now, from: new Map(), today: 0, since: now() })
  }

  attach (conn) {
    const mux = Protomux.from(conn)
    const who = b4a.toString(conn.remotePublicKey, 'hex')
    mux.pair({ protocol: PROTOCOL }, () => {
      const ch = mux.createChannel({ protocol: PROTOCOL })
      if (!ch) return
      let took = false
      const once = (b) => { if (took) return; took = true; answer.send(ANSWERS.indexOf(this.take(who, b))) }
      ch.addMessage(guarded({ encoding: c.raw, onmessage: once }))
      const answer = ch.addMessage(guarded({ encoding: c.uint8, onmessage: () => {} }))
      ch.open()
    })
  }

  take (who, b) {
    const t = this.now()
    if (t - this.since >= DAY || t < this.since) { this.since = t; this.today = 0; this.from.clear() }
    const text = cleanStop(b)
    if (!text) return 'refused'
    const n = this.from.get(who) ?? 0
    if (n >= this.perPeer || this.today >= this.perDay) return 'full'
    this.from.set(who, n + 1); this.today++ // counted whether or not it can be kept, so a full disk isn't tried without end
    try { return this.keep(text) === 'kept' ? 'kept' : 'full' } catch { return 'full' }
  }
}
