// A secret as 24 words to write down (docs/keys.md; user, 7 Nov 2026): 256 bits and an 8-bit BLAKE2b checksum, 11 bits a word, from a list of 2048 of our
// own. It isn't BIP-39 and uses neither its list nor its checksum: these are Brocast recovery words, not a crypto wallet's.
// The list (recovery-words.json) is in alphabetical order and must never change: the first four letters of a word are enough to tell it, no two words
// differ by one letter changed, added or left out, and all are everyday words spelt the same in British and American English. Bare-compatible.
import crypto from 'hypercore-crypto'
import b4a from 'b4a'
import list from './recovery-words.json' with { type: 'json' }

// What the words are for goes into the checksum, so a station's words are not taken for a listener's identity, or the other way round (but for 1 in 256).
export const KINDS = ['station', 'listener']
const CONTEXT = b4a.from('brocast/words/v1/')
const check = (secret, kind) => crypto.hash([CONTEXT, b4a.from(kind), secret])[0]
const HEX = /^[0-9a-f]{64}$/

export function wordsOf (secret, kind = 'station') {
  if (!HEX.test(secret)) throw new Error('a secret is 64 hex digits')
  if (!KINDS.includes(kind)) throw new Error('no such kind of words')
  const b = b4a.from(secret, 'hex')
  const all = b4a.concat([b, b4a.from([check(b, kind)])])
  const out = []
  for (let i = 0; i < 24; i++) {
    let n = 0
    for (let k = i * 11; k < i * 11 + 11; k++) n = n * 2 + ((all[k >> 3] >> (7 - (k & 7))) & 1)
    out.push(list[n])
  }
  return out
}

/**
 * The secret (hex) of 24 words as typed: any case, spaces, commas, line breaks or numbers between them, and a word may be cut to its first four letters.
 * Throws with code WORDS_OTHER if they are whole but of the other kind, and with code WORDS otherwise: count (how many there were), unknown (the places, from 1, of words that aren't on the list), or neither, if they are
 * all words of the list but don't belong together: one is wrong, or two have changed places.
 */
export function secretOf (text, kind = 'station') {
  if (!KINDS.includes(kind)) throw new Error('no such kind of words')
  const bad = (msg, more) => Object.assign(new Error(msg), { code: 'WORDS' }, more)
  const typed = String(text).slice(0, 2000).toLowerCase().split(/[^a-z]+/).filter(Boolean)
  if (typed.length !== 24) throw bad('24 words are needed, not ' + typed.length, { count: typed.length })
  const at = typed.map((w) => { const i = list.indexOf(w); return i >= 0 || w.length < 4 ? i : list.findIndex((x) => x.length >= 4 && x.startsWith(w)) })
  const unknown = at.flatMap((n, i) => n < 0 ? [i + 1] : [])
  if (unknown.length) throw bad('not on the list: word ' + unknown.join(', '), { unknown })
  const all = b4a.alloc(33)
  at.forEach((n, i) => { for (let k = 0; k < 11; k++) if ((n >> (10 - k)) & 1) { const bit = i * 11 + k; all[bit >> 3] |= 128 >> (bit & 7) } })
  const secret = all.subarray(0, 32)
  if (check(secret, kind) !== all[32] && KINDS.some((k) => check(secret, k) === all[32])) throw Object.assign(bad('these words are for something else'), { code: 'WORDS_OTHER' })
  if (check(secret, kind) !== all[32]) throw bad('these are all words from the list, but one is wrong or two have changed places')
  return b4a.toString(secret, 'hex')
}
