// The station's beat desk (user, 25 Nov): collects listeners' beat reports (engine/reports.js), and when enough different listeners agree applies the
// correction to a copy of the set's .beats, then asks the station to publish a new catalog edition. The renderer's original is never touched.
// Host override: <dir>/beat-overrides.json, { "<set>": { "bar1"|"beat"|"tempo": "accept" | "reject" | { "at_ms": N, "value": V } } }, read at start and on change.
// Log lines for the station head: REPORT {..}, APPLIED {..}, OVERRIDE {..}. Spec: docs/beat-reports.md.
import fs from 'node:fs'
import path from 'node:path'
import { blake2b } from '../engine/builder.js'
import { parseGrid, encodeGrid, meaning, clusterValues, applyCorrections, windowOf, segmentOf } from '../engine/beatgrid.js'
import { KINDS } from '../engine/reports.js'

export const TOL = { bar1: 0.5, beat: 30, tempo: 0.5 } // how close two values are to agree: bar1 = the same beat of the bar; beat in ms; tempo in bpm

export class BeatDesk {
  /** beatsDir: the renderer's .beats files; outDir: where corrected copies go; publish(): async, rebuilds and publishes the catalog. */
  constructor ({ beatsDir, outDir, quorum = 3, overridesFile, publish, log = console.log, debounceMs = 300 }) {
    Object.assign(this, { beatsDir, outDir, quorum, overridesFile, publish, log, debounceMs })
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

  /** What each kind's correction should be for set [id] now: [{ kind, seg, v, n, by }]. */
  decide (id, s) {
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
        if (!had || rep.t >= had.t) latest.set(lk, { key, t: rep.t, seg: m.seg, v: m.v })
      }
      const bySeg = new Map()
      for (const it of latest.values()) { const l = bySeg.get(it.seg[0]) ?? []; l.push(it); bySeg.set(it.seg[0], l) }
      for (const items of bySeg.values()) {
        const groups = clusterValues(items, TOL[kind]).map((g) => ({ ...g, n: new Set(g.items.map((x) => x.key)).size })).sort((a, b) => b.n - a.n)
        const best = groups[0]
        const need = rule === 'accept' ? 1 : this.quorum
        if (!best || best.n < need) continue
        if (groups[1] && groups[1].n === best.n) continue // a tie is no agreement
        if (kind === 'bar1' && best.median === 0) continue // the listeners say the grid is already right
        out.push({ kind, seg: best.items[0].seg, v: kind === 'bar1' ? best.median : Math.round(best.median * 100) / 100, n: best.n, by: rule === 'accept' && best.n < this.quorum ? 'host' : 'quorum' })
      }
    }
    return out
  }

  async evaluate () {
    let changed = false
    for (const [id, s] of this.sets) {
      if (!s) continue
      const want = this.decide(id, s)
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
    if (!changed) return
    fs.writeFileSync(path.join(this.outDir, 'applied.json'), JSON.stringify(this.applied))
    await this.publish()
  }

  close () { clearTimeout(this.timer); clearTimeout(this._ow); this.watcher?.close() }
}
