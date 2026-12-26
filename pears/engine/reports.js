// Beat reports over the mesh (user, 25 Nov): a listener says "the beat or bar is wrong here"; the report spreads to every peer and back to the
// station, which applies a correction when enough listeners agree (tools/beat-desk.js). Spec: docs/beat-reports.md. Bare-compatible.
//
// Each phone appends its own reports to its own Hypercore (name 'beat-reports'), so the author is the core's key (Hypercore signs every block).
// The core's key rides in the hello (reportsKey), and so do the keys this node has learned (reports, the newest 64), so reports flood past direct
// neighbours. Every node that learns a key opens that core and downloads it whole; it is tiny (a report is under 300 bytes, a core holds at most
// MAX_PER_CORE of them, a node follows at most MAX_CORES cores).
//
// Keys are free, so one peer could name hundreds of made-up reporters and leave no place for real ones. Each place therefore belongs to the peer
// that named the key, and once all are taken the peer with the most gives one up to a peer with fewer (BL-197). How much a report counts for is
// the station's business (tools/beat-trust.js).
import b4a from 'b4a'

export const KINDS = ['bar1', 'beat', 'tempo']
export const MAX_PER_CORE = 200
export const MAX_CORES = 256
export const MAX_ANNOUNCED = 64 // names taken from one hello (older engines send this many)
const MAX_TOLD = 8 // and sent: a reporter counts only if the station has met it (BL-197), so a long list no longer helps anyone
const MAX_BLOCK = 1024

/** A report, checked and trimmed to the known fields, or null. */
export function cleanReport (r) {
  if (!r || typeof r !== 'object') return null
  const { set, kind, at_ms: at, value, grid, t } = r
  if (typeof set !== 'string' || !set || set.length > 96) return null
  if (!KINDS.includes(kind)) return null
  if (!Number.isFinite(at) || at < 0 || at > 1e9) return null
  if (!Number.isFinite(value) || Math.abs(value) > 1e9) return null
  if (typeof grid !== 'string' || !/^[0-9a-f]{8,64}$/.test(grid)) return null
  if (!Number.isFinite(t) || t < 0) return null
  return { set, kind, at_ms: Math.round(at), value: Math.round(value * 1000) / 1000, grid, t: Math.round(t) }
}

const isKey = (k) => typeof k === 'string' && /^[0-9a-f]{64}$/.test(k)

export class Reports {
  /**
   * onreport(report, keyHex, mine) once per report; onlearn(keyHex) when the reporters followed change; onlink(keyHex, peerHex) when a connected
   * peer names its own reports key; keep(keyHex): true for a reporter that never gives up its place.
   */
  constructor (mesh, { onreport = () => {}, onlearn = () => {}, onlink = () => {}, keep = () => false, name = 'beat-reports', maxCores = MAX_CORES, maxPerCore = MAX_PER_CORE } = {}) {
    this.mesh = mesh
    this.onreport = onreport
    this.onlearn = onlearn
    this.onlink = onlink
    this.keep = keep
    this.name = name
    this.maxCores = maxCores
    this.maxPerCore = maxPerCore
    this.followed = new Map() // key hex -> { core, next, pumping, from: the peer that named it }
    this.order = [] // keys in the order learned (newest last)
    this.own = null
    this.ownKey = null
    this.closed = false
    mesh.reports = this
  }

  async ready () {
    this.own = this.mesh.store.get({ name: this.name })
    await this.own.ready()
    this.ownKey = b4a.toString(this.own.key, 'hex')
    this._follow(this.ownKey, this.own, true)
    this.mesh.refreshHello()
  }

  /** This node's own report, appended to its own core and handed to onreport at once. False if it is invalid or the core is full. */
  async add (r) {
    const rep = cleanReport(r)
    if (!rep || !this.own || this.own.length >= this.maxPerCore) return false
    await this.own.append(b4a.from(JSON.stringify(rep)))
    return true // the append event delivers it to onreport
  }

  /** What this node adds to its hello: its own reports key and the newest keys it follows. */
  announce () {
    if (!this.ownKey) return {}
    return { reportsKey: this.ownKey, reports: this.order.filter((k) => k !== this.ownKey).slice(-MAX_TOLD) }
  }

  /** Keys from the hello of peer [from] (hex): follow each one not followed yet. */
  hear (m, from = null) {
    if (!m || this.closed) return
    const list = [m.reportsKey, ...(Array.isArray(m.reports) ? m.reports.slice(0, MAX_ANNOUNCED) : [])]
    let fresh = false
    for (const k of list) if (isKey(k) && this.learn(k, from)) fresh = true
    if (from && isKey(m.reportsKey) && this.followed.has(m.reportsKey)) this.onlink(m.reportsKey, from)
    if (fresh) this.mesh.refreshHello()
  }

  /** Starts following reporter [k]'s core, named by peer [from]. True if it is new and there was a place for it. */
  learn (k, from = null) {
    if (this.closed || this.followed.has(k)) return false
    if (this.followed.size >= this.maxCores && !this._makeRoom(from)) return false
    const core = this.mesh.store.get({ key: b4a.from(k, 'hex') })
    this._follow(k, core, false, from)
    this.onlearn(k)
    return true
  }

  /** With every place taken: the newest key of the peer with the most places goes, if [from] has at least two fewer. Two, so they don't take turns. */
  _makeRoom (from) {
    const by = new Map()
    for (const [k, f] of this.followed) if (!f.mine && !this.keep(k)) { const l = by.get(f.from) ?? []; l.push(k); by.set(f.from, l) }
    const most = [...by].reduce((a, b) => b[1].length > (a?.[1].length ?? 0) ? b : a, null)
    if (!most || most[0] === from || (by.get(from)?.length ?? 0) + 1 >= most[1].length) return false
    this._drop(most[1].at(-1))
    return true
  }

  _drop (k) {
    const f = this.followed.get(k)
    f.dropped = true
    f.range?.destroy()
    this.followed.delete(k)
    this.order = this.order.filter((x) => x !== k)
    f.core.close().catch(() => {})
  }

  /** The reporters followed, for the next start: [{ k, from }], oldest first. */
  known () { return this.order.filter((k) => k !== this.ownKey).map((k) => ({ k, from: this.followed.get(k).from })) }

  _follow (k, core, mine, from = null) {
    const f = { core, next: 0, pumping: false, mine, from }
    this.followed.set(k, f)
    this.order.push(k)
    // A reporter's core is its own to fill, so its size is checked before its blocks are fetched: a full core of the largest reports is
    // MAX_PER_CORE * MAX_BLOCK bytes. One that grows past that is dropped, and its key stays known so it isn't followed again.
    const pump = () => {
      if (!mine && !f.dropped && core.byteLength > this.maxPerCore * MAX_BLOCK) {
        f.dropped = true
        f.range?.destroy()
        core.clear(0, core.length).catch(() => {})
      }
      if (!f.dropped) this._pump(k, f)
    }
    core.on('append', pump)
    core.ready().then(() => { if (this.closed || f.dropped) return; if (!mine && core.byteLength <= this.maxPerCore * MAX_BLOCK) f.range = core.download({ start: 0, end: this.maxPerCore }); pump() }, () => {})
  }

  async _pump (k, f) {
    if (f.pumping || this.closed) return
    f.pumping = true
    try {
      while (f.next < Math.min(f.core.length, this.maxPerCore) && !this.closed && !f.dropped) {
        const buf = await f.core.get(f.next, { timeout: 30000 })
        f.next++
        if (!buf || buf.length > MAX_BLOCK) continue
        let rep = null
        try { rep = cleanReport(JSON.parse(b4a.toString(buf))) } catch { rep = null }
        if (rep) this.onreport(rep, k, f.mine)
      }
    } catch {} finally { f.pumping = false }
  }

  async close () {
    this.closed = true
  }
}
