// The station's beat desk (user, 25 Nov): collects listeners' beat reports (engine/reports.js), and when enough different listeners agree applies the
// correction to a copy of the set's .beats, then asks the station to publish a new catalog edition. The renderer's original is never touched.
// Host override: <dir>/beat-overrides.json, { "<set>": { "bar1"|"beat"|"tempo": "accept" | "reject" | { "at_ms": N, "value": V } } }, read at start and on change.
// Log lines for the station head: REPORT {..}, APPLIED {..}, OVERRIDE {..}, and WAITING {..} for reports that aren't enough by themselves, with the
// override that would apply them. Agreement is counted in networks, among reporters the station knows (beat-trust.js). Spec: docs/beat-reports.md.
import fs from 'node:fs'
import path from 'node:path'
import { blake2b } from '../engine/builder.js'
import { parseGrid, encodeGrid, meaning, clusterValues, applyCorrections, windowOf, segmentOf } from '../engine/beatgrid.js'
import { KINDS } from '../engine/reports.js'

export const TOL = { bar1: 0.5, beat: 30, tempo: 0.5 } // how close two values are to agree: bar1 = the same beat of the bar; beat in ms; tempo in bpm

const MAX_WAITING = 20 // WAITING lines per look, so a flood of reports can't bury the log

export class BeatDesk {
  /**
   * beatsDir: the renderer's .beats files; outDir: where corrected copies go; publish(): async, rebuilds and publishes the catalog.
   * network(reportKey): what the reporter counts as (beat-trust.js), or null if it doesn't count; by default every key counts for itself.
   */
  constructor ({ beatsDir, outDir, quorum = 3, overridesFile, publish, network = (key) => key, log = console.log, debounceMs = 300 }) {
    Object.assign(this, { beatsDir, outDir, quorum, overridesFile, publish, network, log, debounceMs })
    this.waiting = new Map() // set|kind|segment -> the WAITING line last logged for it
    this.sets = new Map() // id -> { orig, hash, grid, reports: Map(key|kind|t -> {key, rep}) } or null if the set has no grid
    this.overrides = {}
    this.applied = {} // id -> corrections now in the corrected copy
    this.timer = null
    this.busy = Promise.resolve()
    fs.mkdirSync(outDir, { recursive: true })
    try { this.applied = JSON.parse(fs.readFileSync(path.join(outDir, 'applied.json'), 'utf8')) } catch {}
    this.loadOverrides(true)
  }

  /** The file the catalog should use for set [id]'s beats: the corrected copy if there is one. */
  dirFor (id) { return fs.existsSync(path.join(this.outDir, id + '.beats')) ? this.outDir : this.beatsDir }

  _set (id) {
    if (this.sets.has(id)) return this.sets.get(id)
    let s = null
    try {
      const buf = fs.readFileSync(path.join(this.beatsDir, id + '.beats'))
      const grid = parseGrid(buf.toString('utf8'))
      if (grid) s = { grid, hash: blake2b(buf).slice(0, 16), reports: new Map() }
    } catch {}
    this.sets.set(id, s)
    return s
  }

  /** A report from reporter [key] (hex). Counts only if the set has a grid here and the report was made against that very grid. */
  add (rep, key) {
    const s = this._set(rep.set)
    if (!s) return
    const id = key + '|' + rep.kind + '|' + rep.at_ms + '|' + rep.t
    if (s.reports.has(id)) return
    const stale = rep.grid !== s.hash
    s.reports.set(id, { key, rep, stale })
    this.log('REPORT ' + JSON.stringify({ key: key.slice(0, 8), ...rep, ...(stale ? { stale: true } : {}) }))
    if (!stale) this.soon()
  }

  loadOverrides (quiet) {
    let o = {}
    try { o = JSON.parse(fs.readFileSync(this.overridesFile, 'utf8')) } catch (e) { if (e.code !== 'ENOENT') this.log('OVERRIDE ' + JSON.stringify({ error: 'unreadable: ' + e.message })) }
    const clean = {}
    for (const [id, kinds] of Object.entries(o && typeof o === 'object' ? o : {})) {
      for (const [kind, v] of Object.entries(kinds && typeof kinds === 'object' ? kinds : {})) {
        const ok = KINDS.includes(kind) && (v === 'accept' || v === 'reject' || (v && Number.isFinite(v.at_ms) && Number.isFinite(v.value)))
        if (!ok) { this.log('OVERRIDE ' + JSON.stringify({ set: id, kind, error: 'not understood' })); continue }
        ;(clean[id] ??= {})[kind] = v
      }
    }
    for (const id of Object.keys(clean)) for (const kind of Object.keys(clean[id])) {
      if (JSON.stringify(clean[id][kind]) !== JSON.stringify(this.overrides[id]?.[kind])) this.log('OVERRIDE ' + JSON.stringify({ set: id, kind, rule: clean[id][kind] }))
    }
    for (const id of Object.keys(this.overrides)) for (const kind of Object.keys(this.overrides[id])) {
      if (!clean[id]?.[kind]) this.log('OVERRIDE ' + JSON.stringify({ set: id, kind, rule: null }))
    }
    this.overrides = clean
    if (!quiet) this.soon()
  }

  /** Watches the override file (through its directory, so a file created later is noticed). */
  watch () {
    const dir = path.dirname(this.overridesFile); const name = path.basename(this.overridesFile)
    this.watcher = fs.watch(dir, (ev, f) => { if (!f || f === name) { clearTimeout(this._ow); this._ow = setTimeout(() => this.loadOverrides(false), 150) } })
    return this
  }

  soon () { clearTimeout(this.timer); this.timer = setTimeout(() => { this.busy = this.busy.then(() => this.evaluate()).catch((e) => this.log('DESK-ERROR ' + (e?.stack || e))) }, this.debounceMs) }

  /**
   * What each kind's correction should be for set [id] now: [{ kind, seg, v, n, by }]. [waiting] collects what the listeners say that isn't
   * enough to apply: { kind, seg, at_ms, value, reporters, networks }.
   */
  decide (id, s, waiting = []) {
    const out = []
    for (const kind of KINDS) {
      const rule = this.overrides[id]?.[kind]
      if (rule === 'reject') continue
      if (rule && typeof rule === 'object') {
        const m = meaning(s.grid, { kind, at_ms: rule.at_ms, value: rule.value })
        if (m && !(kind === 'bar1' && m.v === 0)) out.push({ kind, seg: m.seg, v: m.v, n: 0, by: 'host' })
        continue
      }
      // Each reporter's latest report per segment counts once.
      const latest = new Map()
      for (const { key, rep, stale } of s.reports.values()) {
        if (rep.kind !== kind || stale) continue
        const m = meaning(s.grid, rep)
        if (!m) continue
        const lk = key + '|' + m.seg[0]
        const had = latest.get(lk)
        if (!had || rep.t >= had.t) latest.set(lk, { key, t: rep.t, seg: m.seg, v: m.v, rep })
      }
      const bySeg = new Map()
      for (const it of latest.values()) { const l = bySeg.get(it.seg[0]) ?? []; l.push(it); bySeg.set(it.seg[0], l) }
      for (const items of bySeg.values()) {
        // Reports from reporters that don't count can't sway the ones that do: they're grouped apart.
        const known = this._groups(items.filter((x) => this.network(x.key) !== null), kind)
        const best = known[0]
        const tie = known[1] && known[1].nets === best.nets // a tie is no agreement
        const right = (g) => kind === 'bar1' && g.median === 0 // the listeners say the grid is already right
        if (best && !tie && !right(best) && best.nets >= (rule === 'accept' ? 1 : this.quorum)) {
          out.push({ kind, seg: best.items[0].seg, v: kind === 'bar1' ? best.median : Math.round(best.median * 100) / 100, n: best.nets, by: best.nets < this.quorum ? 'host' : 'quorum' })
          continue
        }
        const all = this._groups(items, kind).sort((a, b) => b.nets - a.nets || b.n - a.n)[0]
        if (right(all)) continue
        const { rep } = all.items.reduce((a, b) => Math.abs(b.v - all.median) < Math.abs(a.v - all.median) ? b : a) // the report nearest the middle
        waiting.push({ kind, seg: all.items[0].seg, at_ms: rep.at_ms, value: rep.value, reporters: all.n, networks: all.nets })
      }
    }
    return out
  }

  /** Reports that agree with each other, the most networks first: [{ items, median, n: reporters, nets: networks that count }]. */
  _groups (items, kind) {
    return clusterValues(items, TOL[kind]).map((g) => ({ ...g, n: new Set(g.items.map((x) => x.key)).size, nets: new Set(g.items.map((x) => this.network(x.key)).filter((x) => x !== null)).size })).sort((a, b) => b.nets - a.nets)
  }

  /** Tells the host what the listeners say that wasn't applied, once each time it changes, with the line for beat-overrides.json that would. */
  _tellWaiting (all) {
    let lines = 0
    for (const { id, w } of all) {
      const k = id + '|' + w.kind + '|' + w.seg[0]
      const line = 'WAITING ' + JSON.stringify({ set: id, ...w, need: this.quorum, override: { [id]: { [w.kind]: { at_ms: w.at_ms, value: w.value } } } })
      if (this.waiting.get(k) === line || ++lines > MAX_WAITING) continue
      this.waiting.set(k, line)
      this.log(line)
    }
  }

  async evaluate () {
    let changed = false
    const waiting = []
    for (const [id, s] of this.sets) {
      if (!s) continue
      const w = []
      const want = this.decide(id, s, w)
      for (const x of w) waiting.push({ id, w: x })
      const key = (l) => JSON.stringify(l.map(({ kind, seg, v }) => ({ kind, seg, v })))
      if (key(want) === key(this.applied[id] ?? [])) continue
      const file = path.join(this.outDir, id + '.beats')
      const before = fs.existsSync(file) ? blake2b(fs.readFileSync(file)).slice(0, 16) : s.hash
      if (want.length) {
        const text = encodeGrid(applyCorrections(s.grid, want))
        fs.writeFileSync(file + '.tmp', text); fs.renameSync(file + '.tmp', file)
        this.applied[id] = want.map(({ kind, seg, v }) => ({ kind, seg, v }))
      } else { fs.rmSync(file, { force: true }); delete this.applied[id] }
      const after = fs.existsSync(file) ? blake2b(fs.readFileSync(file)).slice(0, 16) : s.hash
      for (const c of want) this.log('APPLIED ' + JSON.stringify({ set: id, kind: c.kind, seg: c.seg, value: c.v, reporters: c.n, by: c.by, grid_from: before, grid_to: after }))
      if (!want.length) this.log('APPLIED ' + JSON.stringify({ set: id, reverted: true, grid_from: before, grid_to: after }))
      changed = true
    }
    this._tellWaiting(waiting)
    if (!changed) return
    fs.writeFileSync(path.join(this.outDir, 'applied.json'), JSON.stringify(this.applied))
    await this.publish()
  }

  close () { clearTimeout(this.timer); clearTimeout(this._ow); this.watcher?.close() }
}
