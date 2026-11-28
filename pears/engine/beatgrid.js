// The station's side of the beat grid file (<id>.beats, Android SetBeats.kt "beats 8"): read it, say what a report means on it, and write a corrected copy.
// Window w covers file samples (8w+4)s to (8w+12)s at 48 kHz; a line is "period downbeat bar0 confidence [r]" in samples ("-" = no beat; r = the bar
// start moved there, so a correction stops at it). Beat index k = floor((sample - downbeat) / period); k mod 4 = 0 starts a bar. Pure functions.
export const RATE = 48000
export const WINDOW_S = 8

/** { head, wins: [{period, downbeat, bar0, conf, r, line} | null], tail } */
export function parseGrid (text) {
  const lines = text.split('\n')
  const raw = lines.indexOf('raw')
  const body = (raw < 0 ? lines : lines.slice(0, raw)).filter((l) => l.trim() !== '')
  const head = body[0]
  if (!head || !head.startsWith('beats ')) return null
  const wins = body.slice(1).map((l) => {
    if (l === '-') return null
    const p = l.split(' ')
    const w = { period: Number(p[0]), downbeat: Number(p[1]), bar0: Number(p[2]), conf: p[3], r: p[4] === 'r', line: l }
    return Number.isFinite(w.period) && Number.isFinite(w.downbeat) && w.period > 0 ? w : null
  })
  return { head, wins, tail: raw < 0 ? [] : lines.slice(raw) }
}

export function encodeGrid (g) {
  const out = [g.head, ...g.wins.map((w) => (w ? (w.line ?? `${w.period} ${w.downbeat} ${w.bar0} ${w.conf}` + (w.r ? ' r' : '')) : '-'))]
  return out.join('\n') + '\n' + g.tail.join('\n') + (g.tail.length ? '\n' : '')
}

export const windowOf = (g, atMs) => Math.max(0, Math.min(g.wins.length - 1, Math.floor((Math.floor(atMs / 1000) - 4) / WINDOW_S)))

/** The windows from the last bar-start move to the next one (null windows end it), as SetBeats.segmentOf. */
export function segmentOf (g, w) {
  let a = w; while (a > 0 && !g.wins[a]?.r && g.wins[a - 1]) a--
  let b = w; while (b < g.wins.length - 1 && !g.wins[b + 1]?.r && g.wins[b + 1]) b++
  return [a, b]
}

const mod = (n, m) => ((n % m) + m) % m

/**
 * What one report says, in the grid's own terms, or null (no grid there).
 * bar1: value = the time (ms) of a beat the listener says starts a bar; says "bar 1 is grid beat s" for the segment, s = 0..3.
 * beat: value = how many ms later (+) or earlier (-) the beats really fall.
 * tempo: value = the true tempo in beats per minute.
 */
export function meaning (g, rep) {
  const w = windowOf(g, rep.at_ms)
  const win = g.wins[w]
  if (!win) return null
  const seg = segmentOf(g, w)
  if (rep.kind === 'bar1') return { seg, v: mod(Math.round((rep.value * RATE / 1000 - win.downbeat) / win.period), 4) }
  return { seg, v: rep.value }
}

/** Groups of values within [tol] of the group's first value (sorted): [{ values, items }]; items are what was passed with each value. */
export function clusterValues (items, tol) {
  const sorted = [...items].sort((a, b) => a.v - b.v)
  const groups = []
  for (const it of sorted) {
    const g = groups[groups.length - 1]
    if (g && it.v - g.items[0].v <= tol) g.items.push(it)
    else groups.push({ items: [it] })
  }
  for (const g of groups) { const v = g.items.map((x) => x.v); g.median = v[Math.floor(v.length / 2)] }
  return groups
}

/** A corrected copy of grid [g] (never changes [g]): corrections = [{ kind, seg: [a, b], v }], applied tempo, then bar 1, then beat offset. */
export function applyCorrections (g, corrections) {
  const wins = g.wins.map((w) => (w ? { ...w, line: null } : null))
  const each = (c, f) => { for (let i = c.seg[0]; i <= c.seg[1]; i++) if (wins[i]) f(wins[i], i) }
  for (const c of corrections.filter((x) => x.kind === 'tempo')) {
    const p = 60 * RATE / c.v
    each(c, (w, i) => {
      const mid = (WINDOW_S * i + 8) * RATE
      const j = Math.round((mid - w.downbeat) / w.period)
      const b = w.downbeat + j * w.period // the beat nearest the window's middle keeps its place
      w.downbeat = b - mod(j, 4) * p // beat numbers mod 4 stay as they were
      w.bar0 += Math.floor(j / 4)
      w.period = p
    })
  }
  for (const c of corrections.filter((x) => x.kind === 'bar1')) each(c, (w) => { w.downbeat += c.v * w.period })
  for (const c of corrections.filter((x) => x.kind === 'beat')) each(c, (w) => { w.downbeat += c.v * RATE / 1000 })
  for (const w of wins) if (w) w.line = `${w.period} ${w.downbeat} ${w.bar0} ${w.conf}` + (w.r ? ' r' : '')
  return { head: g.head, wins, tail: g.tail }
}
