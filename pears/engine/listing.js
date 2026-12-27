// What a station says of itself in the list of stations (directory.js): a name, a line about it, a few tags, a colour and a country. It's part of
// the station's signed record (pointer.js), as `list`, so it's as sure as the record: signed by the station's key, renewed daily, passed on as
// it is. Anyone can run a station, so all of it is only somebody's word: a name proves nothing, which is why the app shows the key's words with it.
// The same rules clean it on both sides. Bare-compatible, no imports.

export const NAME_MAX = 40 // characters
export const LINE_MAX = 80
export const TAGS_MAX = 5
export const TAG_MAX = 16
export const LISTING_MAX = 360 // bytes as JSON: the whole record has to fit in one DHT packet

// Spelled out rather than by \p{...}, which a JavaScript engine built without its language tables (as a phone's may be) can't even load.
const BREAKS = /[\u0000-\u001f\u007f-\u009f\u2028\u2029\u00a0\u2000-\u200a\u202f\u205f\u3000]/gu
const HIDDEN = /[\u00ad\u034f\u0600-\u0605\u061c\u06dd\u070f\u115f\u1160\u17b4\u17b5\u180b-\u180f\u200b-\u200f\u202a-\u202e\u2060-\u206f\u2800\u3164\ufe00-\ufe0e\ufeff\uffa0\ufff0-\ufffb\ud800-\udfff\ue000-\uf8ff\u{e0000}-\u{e0fff}\u{f0000}-\u{10ffff}]/gu
const ACCENT = '[\\u0300-\\u036f\\u0483-\\u0489\\u1ab0-\\u1aff\\u1dc0-\\u1dff\\u20d0-\\u20ff\\ufe20-\\ufe2f]'
const PILE = new RegExp('(' + ACCENT + '{2})' + ACCENT + '+', 'gu')

/**
 * [s] as one short line of plain text: no control characters, none that are invisible or turn the text round (a name could pose as another with
 * them), no piles of accents. '' if nothing is left.
 */
export function plain (s, max) {
  if (typeof s !== 'string' || s.length > 1000) return ''
  let t = s
  try { t = s.normalize('NFC') } catch {}
  t = t.replace(BREAKS, ' ').replace(HIDDEN, '').replace(PILE, '$1').replace(/ +/g, ' ').trim()
  return [...t].slice(0, max).join('').trim()
}

/**
 * A station's four colours for Firefly, one for each beat of the bar, beat one first: '#RRGGBB'. [] is a station that has said it wants none of its own;
 * null, anything that isn't four colours. They go in the library list and to a co-host, never in the record: there's no room.
 */
export function cleanFirefly (v) {
  if (!Array.isArray(v) || (v.length !== 4 && v.length !== 0)) return null
  return v.every((x) => typeof x === 'string' && /^#[0-9a-f]{6}$/i.test(x)) ? v.map((x) => x.toUpperCase()) : null
}

/** A listing in the short form it has in the record, { n, l, t, c, cc }, cleaned; null if it has no name. */
export function cleanListing (v) {
  if (!v || typeof v !== 'object') return null
  const n = plain(v.n, NAME_MAX)
  if (!n) return null
  const l = plain(v.l, LINE_MAX)
  const t = [...new Set((Array.isArray(v.t) ? v.t.slice(0, 20) : []).map((x) => plain(x, TAG_MAX).toLowerCase()).filter(Boolean))].slice(0, TAGS_MAX)
  const out = { n }
  if (l) out.l = l
  if (t.length) out.t = t
  if (/^#[0-9a-f]{6}$/i.test(String(v.c))) out.c = String(v.c).toUpperCase()
  if (/^[A-Z]{2}$/.test(String(v.cc))) out.cc = v.cc
  return out
}
