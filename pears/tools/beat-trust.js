// Whose beat reports count towards agreement (BL-197, docs/beat-reports.md). A correction used to need three different keys, and keys are free, so one
// person could change the beat for everyone. Now a report counts only from a listener this station knows:
//  - it has taken at least [needS] seconds of music from this station, and its report key was named on that same connection, whose key is proven;
//    each listener vouches for one report key, its first;
//  - agreement is counted in networks, not keys: one IPv4 /24 or IPv6 /56 counts once however many listeners it has. On the station's own network
//    each address counts; listeners that reach it through a relay count together, because the station can't tell them apart.
// The rest wait for the host (beat-desk.js WAITING). A listener who only ever hears the station through others is among those.
// Three real networks can still be hired. What this ends is doing it for nothing, from one place, in seconds.
//
// Kept in one file so a restart forgets nobody. No addresses are in it: a network is a hash with this file's own random salt.
import fs from 'node:fs'
import crypto from 'node:crypto'
import { networkOf } from '../engine/net.js'

export { networkOf }
export const SERVED_S = 60
const MAX_LISTENERS = 5000

export class BeatTrust {
  /** onchange(): some reporter has just become one that counts. */
  constructor ({ file, needS = SERVED_S, onchange = () => {} }) {
    Object.assign(this, { file, needS, onchange })
    this.listeners = new Map() // peer key -> { s: seconds served, net, rk: its report key }
    this.salt = crypto.randomBytes(16).toString('hex')
    try {
      const j = JSON.parse(fs.readFileSync(file, 'utf8'))
      this.salt = j.salt
      for (const [k, v] of Object.entries(j.listeners)) this.listeners.set(k, v)
    } catch {}
    this._index()
  }

  /** report key -> network, for every reporter that counts. */
  _index () {
    this.by = new Map()
    for (const v of this.listeners.values()) if (v.rk && v.net && v.s >= this.needS && !this.by.has(v.rk)) this.by.set(v.rk, v.net)
  }

  _of (peer) {
    let v = this.listeners.get(peer)
    if (v) return v
    this.listeners.set(peer, v = { s: 0, net: null, rk: null })
    // Full: the oldest one that vouches for nobody goes, or this one if they all do.
    if (this.listeners.size > MAX_LISTENERS) for (const [k, x] of this.listeners) if (!(x.rk && x.s >= this.needS)) { this.listeners.delete(k); break }
    return v
  }

  /** [peer] was sent [seconds] of music; where() gives its { host, path }, asked once. */
  served (peer, seconds, where) {
    const v = this._of(peer)
    if (v.s >= this.needS && v.net) return
    v.s += seconds
    if (!v.net) {
      const { host, path } = where() ?? {}
      const net = networkOf(host, path)
      if (net) v.net = crypto.createHash('sha256').update(this.salt + net).digest('hex').slice(0, 16)
    }
    this._changed()
  }

  /** [peer]'s connection named [reportKey] as its own. */
  link (reportKey, peer) {
    const v = this._of(peer)
    if (v.rk) return
    v.rk = reportKey
    this._changed()
  }

  /** The network reporter [reportKey] counts for, or null if it doesn't count. */
  network (reportKey) { return this.by.get(reportKey) ?? null }

  _changed () {
    const was = this.by.size
    this._index()
    this.timer ??= setTimeout(() => this.save(), 5000)
    if (this.by.size !== was) this.onchange()
  }

  save () {
    clearTimeout(this.timer)
    this.timer = null
    try {
      fs.writeFileSync(this.file + '.tmp', JSON.stringify({ salt: this.salt, listeners: Object.fromEntries(this.listeners) }), { mode: 0o600 })
      fs.renameSync(this.file + '.tmp', this.file)
    } catch {}
  }
}
