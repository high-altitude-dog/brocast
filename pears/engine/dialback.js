// Dial-back (BL-036): when a peer tries to reach this node and doesn't get through, this node dials it instead.
//
// Why: whether two peers can connect may depend on which one dials. On 28 Nov the Pixel's and the Galaxy's dials to a Motorola behind a
// second router all ended in HOLEPUNCH_ABORTED, while the Motorola's own dial to the Galaxy opened. The Motorola never dialled the Pixel: it
// had joined first, and hyperswarm looks a topic up again only every 10 to 12 min, so nobody tried the direction that works.
//
// How: a hole punch starts with a Noise IK handshake carried by DHT nodes, so the peer being dialled learns the dialler's key (proved by the
// handshake) even when the punch then fails. Hyperswarm hands that key to its public `firewall` option. Each one is a knock; if there's still
// no connection a little later, this node dials the knocker by key (joinPeer). Nothing new goes on the wire and no other peer is needed, so
// it works with older engines too. Hyperswarm and HyperDHT are used as they are.
//
// Limits, since anyone can knock: one dial at a time and at least gapMs apart, chosen at random among those waiting (a flood of made-up keys
// can't fix the order); per peer the pause doubles from firstMs to maxMs, which also stops two peers that can't reach each other at all from
// dialling back and forth; none when the node has no room; keys in `skip` (the station, on a phone: worklet.js has its own ladder for it) and
// blocked ones never. A knocker that doesn't listen (receive-only, so not on the DHT) answers PEER_NOT_FOUND and is left alone for maxMs.
// Bare-compatible, no imports beyond b4a.
import b4a from 'b4a'

export const DIALBACK = {
  // Hyperdht gives a consistent punch 10 s, then hyperswarm waits 5 to 15 s before its next try. 13 s after a knock is in that pause. It
  // matters: while the knocker's own dial is pending, its tie-break can drop our working connection as a duplicate.
  waitMs: 13000,
  waitMaxMs: 45000, // new knocks from the same peer push the dial back at most this long after the first
  holdMs: 45000, // hyperswarm retries within this, so a dial that met the knocker's own attempt gets a second and third go
  settleMs: 3000, // a connection that lasts this long counts (a duplicate is closed at once)
  forMs: 20000, // how long a dial for the peer exchange may take: hyperswarm's first try and one more
  gapMs: 10000,
  firstMs: 60000,
  maxMs: 30 * 60000,
  forgetMs: 60 * 60000,
  maxKnocks: 64
}

export class DialBack {
  /** swarm: the Hyperswarm. refused(hexKey): never dial it. log(text). now, rnd, setTimer, clearTimer and opts are for tests. */
  constructor ({ swarm, refused = () => false, log = () => {}, now = () => Date.now(), rnd = Math.random, setTimer = (f, ms) => setTimeout(f, ms), clearTimer = (id) => clearTimeout(id), opts = {} }) {
    this.swarm = swarm
    this.refused = refused
    this.log = log
    this.now = now
    this.rnd = rnd
    this.setTimer = setTimer
    this.clearTimer = clearTimer
    this.o = { ...DIALBACK, ...opts }
    this.skip = new Set()
    this.knocks = new Map() // hex key -> { key, first, last, due, tries, nextAt }; due null = nothing to do until it knocks again
    this.active = null // { k, key, mine, until, upSince }
    this.nextDialAt = 0
    this.timer = null
    this.timerAt = 0
    this.closed = false
    this.stats = { knocks: 0, dials: 0, linked: 0 }
    this._lastNow = 0
    this._skew = 0
  }

  /** Time that never goes back: a phone's wall clock may be stepped, and a hold mustn't then last for hours. */
  _t () {
    const n = this.now()
    if (n < this._lastNow) this._skew += this._lastNow - n
    this._lastNow = n
    return n + this._skew
  }

  /** A peer's handshake reached this node. [publicKey] is the one the handshake proved. */
  knock (publicKey) {
    if (this.closed) return
    const k = b4a.toString(publicKey, 'hex')
    if (this.skip.has(k) || this.refused(k)) return
    this.stats.knocks++
    const t = this._t()
    let e = this.knocks.get(k)
    if (!e) {
      if (this.knocks.size >= this.o.maxKnocks) this._evict()
      this.knocks.set(k, e = { key: b4a.from(publicKey), first: t, last: t, due: null, tries: 0, nextAt: 0 })
    }
    if (e.due === null) e.first = t
    e.last = t
    e.due = Math.max(e.nextAt, Math.min(t + this.o.waitMs, e.first + this.o.waitMaxMs))
    this._arm()
  }

  /** Whether a dial to this peer now is a dial-back (for the connection record). */
  dialling (k) { return this.active?.k === k && !this.active.done }

  /**
   * A dial for the peer exchange (peers.js), through the same single place: hyperswarm lowers its own limit on connections while any peer is
   * dialled by key, so there is never more than one such dial here. True if it has begun; done(ok) follows. Knocks keep their turn.
   */
  dialFor (k, done) {
    const t = this._t()
    const s = this.swarm
    if (this.closed || this.active || t < this.nextDialAt || s.destroyed || s.suspended || this.skip.has(k) || this.refused(k) || this.connected(k)) return false
    for (const e of this.knocks.values()) if (e.due !== null && e.due <= t) return false
    this._begin(k, b4a.from(k, 'hex'), t + this.o.settleMs + this.o.forMs, done)
    return true
  }

  /** An attempt of ours to [k] failed with [code]. A peer that isn't on the DHT can't be dialled at all, so its hold ends at once. */
  failed (k, code) {
    if (this.active?.k === k && code === 'PEER_NOT_FOUND') this._finish(false, 'not on the DHT')
  }

  connected (k) {
    for (const c of this.swarm.connections) if (c.remotePublicKey && b4a.toString(c.remotePublicKey, 'hex') === k) return true
    return false
  }

  close () {
    this.closed = true
    if (this.timer) this.clearTimer(this.timer)
    this.timer = null
    this.active = null
    this.knocks.clear()
  }

  _evict () {
    const keys = [...this.knocks.keys()].filter((k) => k !== this.active?.k)
    if (keys.length) this.knocks.delete(keys[Math.floor(this.rnd() * keys.length)])
  }

  /** One timer, for the next thing to do; none while nobody is waiting. It is only ever brought forward, so a flood of knocks can't put it off. */
  _arm () {
    if (this.closed) return
    let ms = null
    if (this.active) ms = 1000
    else {
      let due = Infinity
      for (const e of this.knocks.values()) if (e.due !== null && e.due < due) due = e.due
      if (due !== Infinity) ms = Math.max(250, Math.max(due, this.nextDialAt) - this._t())
    }
    if (ms === null) return
    const at = this._t() + ms
    if (this.timer) {
      if (this.timerAt <= at) return
      this.clearTimer(this.timer)
    }
    this.timerAt = at
    this.timer = this.setTimer(() => { this.timer = null; this._tick() }, ms)
  }

  _tick () {
    if (this.closed) return
    const t = this._t()
    const a = this.active
    if (a) {
      if (!this.connected(a.k)) a.upSince = null
      else if (a.upSince === null) a.upSince = t
      if (a.upSince !== null && t - a.upSince >= this.o.settleMs) this._finish(true)
      else if (t >= a.until) this._finish(false, 'no connection')
      else this._arm()
      return
    }
    for (const [k, e] of this.knocks) {
      if (e.due === null) { if (t - e.last > this.o.forgetMs) this.knocks.delete(k) } else if (this.connected(k)) this.knocks.delete(k) // the knocker got through by itself
    }
    const s = this.swarm
    const ready = [...this.knocks].filter(([, e]) => e.due !== null && e.due <= t)
    if (ready.length && t >= this.nextDialAt && !s.destroyed) {
      const [k, e] = ready[Math.floor(this.rnd() * ready.length)]
      if (s.suspended) e.due = t + this.o.waitMs // being restarted: a little later
      else if (this.skip.has(k) || this.refused(k)) this.knocks.delete(k)
      else if (s.connections.size >= s.maxPeers) e.due = null // no room: it may knock again
      else this._dial(k, e, t)
    }
    this._arm()
  }

  _dial (k, e, t) {
    this.log('dial-back: ' + k.slice(0, 8) + " tried to reach us and didn't get through; dialling it (try " + (e.tries + 1) + ')')
    this._begin(k, e.key, t + this.o.holdMs)
  }

  _begin (k, key, until, done = null) {
    const pi = this.swarm.peers.get(k)
    if (pi) pi.attempts = 0 // hyperswarm drops a peer after 4 failed tries; this is a fresh start (as dial() in worklet.js)
    // Someone else (Pass it on, the station's dial) may already hold it as an explicit peer: then it isn't ours to let go.
    this.active = { k, key, mine: !pi?.explicit, until, upSince: null, done }
    this.stats.dials++
    try { this.swarm.joinPeer(key) } catch (err) { this._finish(false, String(err?.message || err)) }
    this._arm()
  }

  _finish (ok, why = '') {
    const a = this.active
    if (!a) return
    this.active = null
    const t = this._t()
    this.nextDialAt = t + this.o.gapMs
    if (a.mine) { try { this.swarm.leavePeer(a.key) } catch {} } // keeps a live link; only ends the retries
    const e = this.knocks.get(a.k)
    if (a.done) {
      this.log('peers: ' + a.k.slice(0, 8) + (ok ? ' connected' : ' not reached: ' + why))
      if (ok) { this.stats.linked++; this.knocks.delete(a.k) }
      try { a.done(ok) } catch {}
    } else if (ok) {
      this.stats.linked++
      this.knocks.delete(a.k)
      this.log('dial-back: ' + a.k.slice(0, 8) + ' connected')
    } else {
      if (e) {
        e.nextAt = t + (why === 'not on the DHT' ? this.o.maxMs : Math.min(this.o.firstMs * 2 ** e.tries, this.o.maxMs))
        e.tries++
        e.due = null // until it knocks again
      }
      this.log('dial-back: ' + a.k.slice(0, 8) + ' failed: ' + why)
    }
    this._arm()
  }
}
