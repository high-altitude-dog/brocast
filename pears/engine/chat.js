// Station chat in Keet (handoff-75 §2, comms keet-chat-request.md): the station's Keet room invite travels as the optional `chat`
// field of its signed catalog, so only the publisher can point listeners at a room. Brocast never runs Keet code; the app hands the
// link to the Keet app. Checked the same way on the station (before publishing) and the phone (before the app sees it):
// keet://chat/ followed by the invite's letters and digits only, and no longer than CHAT_MAX. Anything else is no chat at all.
// The link itself is set at publish time and never committed (the repo is public).

export const CHAT_PREFIX = 'keet://chat/'
export const CHAT_MAX = 1024 // a Keet invite is ~200 characters; a much longer value is not one
const CHAT_RE = /^keet:\/\/chat\/[0-9A-Za-z]{16,}$/

/** The link if [v] is a Keet room invite we accept, else null. */
export function chatLink (v) {
  if (typeof v !== 'string' || v.length > CHAT_MAX) return null
  return CHAT_RE.test(v) ? v : null
}

/** The link cut short for logs and boards: keet://chat/gfou…7r4. */
export function chatShort (v) {
  const s = v.slice(CHAT_PREFIX.length)
  return CHAT_PREFIX + (s.length > 10 ? s.slice(0, 4) + '…' + s.slice(-4) : s)
}
