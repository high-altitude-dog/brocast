// What a relay keeps of a Keet room (docs/keet-relay.md): plain rules, no Keet and no files, tested in pears/tools/talk-test.js.
// The station cleans and limits it all again (pears/engine/talk.js readFeed): this file only knows Keet's own shapes.
export const KEEP = 100

const ms = (v) => typeof v === 'number' && v > 0 ? v : 0
// Keet gives "-" for somebody who hasn't chosen a name (seen 1 Jan 2027; whether it means that isn't confirmed). Brocast has words of its own for no name.
const name = (v) => typeof v === 'string' && /[^\s\-_.]/.test(v) ? v : ''

/** Keet's messages, in any order, as the station's file: { messages: [{ s, at, by, t, e }] }, oldest first. Text only. null if it's no list. */
export function feedOf (raw) {
  if (!Array.isArray(raw)) return null
  const by = new Map()
  for (const m of raw) {
    if (!m || typeof m !== 'object' || !Number.isSafeInteger(m.seq) || m.deleted) continue
    const t = m.chat?.text ?? m.message?.chat?.text ?? m.message?.text
    if (typeof t !== 'string' || !t.trim()) continue
    const out = { s: m.seq, at: Math.floor(ms(m.timestamp) / 1000), by: name(m.member?.displayName ?? m.member?.name), t }
    if (ms(m.editedAt)) out.e = 1
    by.set(m.seq, out)
  }
  return { messages: [...by.values()].sort((a, b) => a.s - b.s).slice(-KEEP) }
}
