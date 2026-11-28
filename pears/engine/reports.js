// Beat reports over the mesh (user, 25 Nov): a listener says "the beat or bar is wrong here"; the report spreads to every peer and back to the
// station, which applies a correction when enough listeners agree (tools/beat-desk.js). Spec: docs/beat-reports.md. Bare-compatible.
//
// Each phone appends its own reports to its own Hypercore (name 'beat-reports'), so the author is the core's key (Hypercore signs every block).
// The core's key rides in the hello (reportsKey), and so do the keys this node has learned (reports, the newest 64), so reports flood past direct
// neighbours. Every node that learns a key opens that core and downloads it whole; it is tiny (a report is under 300 bytes, a core holds at most
// MAX_PER_CORE of them, a node follows at most MAX_CORES cores).
import b4a from 'b4a'

export const KINDS = ['bar1', 'beat', 'tempo']
export const MAX_PER_CORE = 200
export const MAX_CORES = 256
export const MAX_ANNOUNCED = 64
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
  /** onreport(report, keyHex, mine) once per report; onlearn(keyHex) when a new reporter's core is first followed. */
  constructor (mesh, { onreport = () => {}, onlearn = () => {}, name = 'beat-reports', maxCores = MAX_CORES, maxPerCore = MAX_PER_CORE } = {}) {
    this.mesh = mesh
    this.onreport = onreport
    this.onlearn = onlearn
    this.name = name
    this.maxCores = maxCores
    this.maxPerCore = maxPerCore
    this.followed = new Map() // key hex -> { core, next, pumping }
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
    return { reportsKey: this.ownKey, reports: this.order.filter((k) => k !== this.ownKey).slice(-MAX_ANNOUNCED) }
  }

  /** Keys from a peer's hello: follow each one not followed yet. */
  hear (m) {
    if (!m || this.closed) return
    const list = [m.reportsKey, ...(Array.isArray(m.reports) ? m.reports.slice(0, MAX_ANNOUNCED) : [])]
    let fresh = false
    for (const k of list) if (isKey(k) && this.learn(k)) fresh = true
    if (fresh) this.mesh.refreshHello()
  }

  /** Starts following reporter [k]'s core. True if it is new. */
  learn (k) {
    if (this.closed || this.followed.has(k) || this.followed.size >= this.maxCores) return false
    const core = this.mesh.store.get({ key: b4a.from(k, 'hex') })
    this._follow(k, core, false)
    this.onlearn(k)
    return true
  }

  _follow (k, core, mine) {
    const f = { core, next: 0, pumping: false, mine }
    this.followed.set(k, f)
    this.order.push(k)
    const pump = () => this._pump(k, f)
    core.on('append', pump)
    core.ready().then(() => { if (this.closed) return; if (!mine) core.download({ start: 0, end: this.maxPerCore }); pump() }, () => {})
  }

  async _pump (k, f) {
    if (f.pumping || this.closed) return
    f.pumping = true
    try {
      while (f.next < Math.min(f.core.length, this.maxPerCore) && !this.closed) {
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
