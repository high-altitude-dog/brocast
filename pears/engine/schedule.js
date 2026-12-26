// The running order a station publishes, as the upload page makes it (server/brocast_admin.py, hand-off 41) and the app reads it (LibraryPlan.kt).
// An edition is one order of sets from start_ns on the shared timeline, looping; from_s is where in its loop it starts, so that a change at a set
// boundary carries on with the set after the one that ended, not with the first. What starts at t is heard at t + D.
// Here t is in whole seconds, so that nothing is lost to rounding: start_ns = t * 1e9 is exact as a JavaScript number, and as JSON.
// Pure, no imports.

export const D_MS = 60000
export const NOTICE_S = 600 // a new order takes effect no sooner than this, so that every phone can fetch it
export const MESSAGE_MAX = 140

const startS = (e) => Math.round(e.start_ns / 1e9)
export const loopS = (e) => e.items.reduce((n, i) => n + i.seconds, 0)
/** The point on the timeline that is heard at [ms] (Unix ms). */
export const timelineS = (ms) => Math.floor((ms - D_MS) / 1000)

/** The newest edition already started at [t], or the earliest if none has; null without any. */
export function editionAt (eds, t) {
  const started = eds.filter((e) => startS(e) <= t)
  if (started.length) return started.reduce((a, b) => startS(b) > startS(a) ? b : a)
  return eds.length ? eds.reduce((a, b) => startS(b) < startS(a) ? b : a) : null
}

/** The set playing at [t] in edition [e], as { k: its place, off: seconds into it }, or null. */
export function itemAt (e, t) {
  const total = loopS(e)
  if (!(total > 0)) return null
  let left = (((t - startS(e) + (e.from_s ?? 0)) % total) + total) % total
  for (let k = 0; k < e.items.length; k++) {
    if (left < e.items[k].seconds) return { k, off: left }
    left -= e.items[k].seconds
  }
  return null
}

/** The first set start at or after [t]: within the edition playing then, or an edition's own start. */
export function nextBoundary (eds, t) {
  const e = editionAt(eds, t)
  if (!e) return t
  if (t < startS(e)) return startS(e)
  const at = itemAt(e, t)
  if (!at) return t
  const b = at.off === 0 ? t : t + e.items[at.k].seconds - at.off
  const change = eds.map(startS).filter((s) => s > t)
  return change.length ? Math.min(b, ...change) : b
}

/** What's live at [nowMs], what's queued behind it, and whether that is too near its start to change. */
export function running (library, nowMs) {
  const eds = library?.editions ?? []
  const t = timelineS(nowMs)
  const live = editionAt(eds, t)
  const later = live ? eds.filter((e) => startS(e) > startS(live)) : []
  const queued = later.length ? later.reduce((a, b) => startS(b) > startS(a) ? b : a) : null
  return { live, queued, locked: !!queued && startS(queued) - t < NOTICE_S }
}

/**
 * The library with a new running order in it. items: the sets in order, { id, title, artist, seconds, bytes, ... }. atMs: when it should first be
 * heard, or null for the next set boundary at least 10 minutes away. An order still queued is replaced, unless it starts within 10 minutes; then
 * this one goes after it. Throws, with a code, if that can't be. Returns { library, edition }.
 */
export function publishOrder (library, items, { nowMs, atMs = null, message = '' }) {
  const no = (code, text) => { const e = new Error(text); e.code = code; throw e }
  if (!items.length) no('EMPTY', 'there is no set in the order')
  if (new Set(items.map((i) => i.id)).size !== items.length) no('TWICE', 'a set is in the order twice')
  if ([...message].length > MESSAGE_MAX) no('MESSAGE', 'the message is limited to ' + MESSAGE_MAX + ' characters')
  const eds = library?.editions ?? []
  const off = library?.called_off ?? []
  const now = timelineS(nowMs)
  const { queued, locked } = running(library, nowMs)
  const replacing = !!queued && !locked
  const base = replacing ? eds.filter((e) => e !== queued) : eds
  const earliest = now + 1 + NOTICE_S
  let start
  if (atMs != null) {
    start = Math.ceil((atMs - D_MS) / 1000)
    if (start < earliest) no('SOON', 'a set time must be at least 10 minutes away, so that every phone can fetch the new order')
    if (queued && locked && start <= startS(queued)) no('LOCKED', 'the queued order starts soon: a new one goes after it')
  } else if (replacing && startS(queued) >= earliest) start = startS(queued) // a change before it starts keeps its time
  else start = nextBoundary(base, queued && locked ? Math.max(earliest, startS(queued) + 1) : earliest)
  const before = editionAt(base, start - 1)
  const at = before && startS(before) <= start - 1 ? itemAt(before, start - 1) : null
  const was = at ? items.findIndex((i) => i.id === before.items[at.k].id) : -1
  const next = was < 0 ? 0 : (was + 1) % items.length
  const live = editionAt(base, now)
  const edition = {
    n: Math.max(0, ...eds.map((e) => e.n ?? 0), ...off.map((c) => c.n ?? 0)) + 1,
    start_ns: start * 1e9,
    from_s: items.slice(0, next).reduce((n, i) => n + i.seconds, 0),
    items,
    message: message.trim(),
    published_ns: Math.floor(nowMs / 1000) * 1e9
  }
  const keep = base.filter((e) => !live || startS(e) >= startS(live))
  return { edition, library: { version: 1, D_ms: D_MS, ...library, editions: [...keep, edition], called_off: off.slice(-8) } }
}
