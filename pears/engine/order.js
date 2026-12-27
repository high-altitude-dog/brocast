// What to fetch next (BL-044): in the order it will be heard, from the playhead, not from the start of each file. A phone that joined in the
// middle of a set used to fetch that set from its beginning, so the music it needed now came last.
//
// The app says what's due (PearsEngine.pushDue): the set at the ear and the ones after it, each with the seconds until its first second is heard
// (negative while it plays). In order:
//   1. the next HEAD_S seconds of music, so playing starts;
//   2. sets the listener asked for (Pass it on);
//   3. for each due set, its visual (whole before the set, ~5% of its bytes), then its music from the playhead on;
//   4. the parts of those already heard, so the files are whole and can be shared, then every other set.
// On mobile data only what is heard within limitS, and what the listener asked for: the rest waits for Wi-Fi (user, 27 Dec 2026).
// Pure, so it can be tested without a phone. Bare-compatible, no imports.

export const HEAD_S = 60
export const METERED_S = 7200 // on mobile data: this much music ahead
export const TOP_UP_S = 900 // and once it's there, none until this much of it has been heard, so the phone's radio can rest in between
/** How far ahead to fetch. filling: still on the way to METERED_S, or waiting to top up. */
export const limitS = (metered, filling) => !metered ? Infinity : filling ? METERED_S : METERED_S - TOP_UP_S

/** The first block of due set [d] = { s, inS } still to be heard. */
export const firstBlock = (d, bs) => Math.max(0, Math.floor(-d.inS / bs))

/**
 * Yields { s, i, vis } for each block to ask for, most urgent first. view tells what's here: done(s), has(s, i), visBlocks(s) (0 if none is
 * wanted), visHas(s, i). A block may come up twice: has() must already say yes to one that's on its way.
 */
export function * order ({ due = [], asked = [], sets = [], bs, headS = HEAD_S, limitS = Infinity, view }) {
  const audio = function * (s, from, to) {
    if (view.done(s)) return
    for (let i = from; i < Math.min(to, s.blocks); i++) if (!view.has(s, i)) yield { s, i, vis: false }
  }
  const visual = function * (s) { for (let i = 0; i < view.visBlocks(s); i++) if (!view.visHas(s, i)) yield { s, i, vis: true } }

  for (const d of due) yield * audio(d.s, firstBlock(d, bs), Math.max(0, Math.ceil((headS - d.inS) / bs)))
  for (const s of asked) { yield * visual(s); yield * audio(s, 0, s.blocks) }
  for (const d of due) {
    if (d.inS >= limitS) continue
    yield * visual(d.s)
    yield * audio(d.s, firstBlock(d, bs), Math.ceil((limitS - d.inS) / bs))
  }
  if (limitS !== Infinity) return
  for (const d of due) yield * audio(d.s, 0, firstBlock(d, bs))
  for (const s of sets) { yield * visual(s); yield * audio(s, 0, s.blocks) }
}

/**
 * How far the music on the phone reaches from the playhead without a gap: { s: seconds, next: { s, i } the first block missing, or null when
 * everything due is here }. view.has must mean really here, not on its way.
 */
export function ahead ({ due = [], bs, view }) {
  let end = 0
  for (const d of due) {
    const from = firstBlock(d, bs)
    if (from >= d.s.blocks) continue // over by now
    if (!view.done(d.s)) for (let i = from; i < d.s.blocks; i++) if (!view.has(d.s, i)) return { s: Math.max(0, d.inS + i * bs), next: { s: d.s, i } }
    end = d.inS + d.s.blocks * bs
  }
  return { s: Math.max(0, end), next: null }
}
