// What comes from a station's catalog, checked before it is used: names that become file names (set ids, photo files), and the numbers and keys
// that decide how much work and memory a set costs. The catalog is signed, but by the station, and anyone can run a station: a QR on a lamppost
// mustn't be able to write outside the music folder or bring the app down. Bare-compatible, no imports.

/** Whether [s] is safe as one file name: no path separators or control characters, not hidden, no '..', and short enough with a suffix. */
export const safeName = (s) => typeof s === 'string' && s.length > 0 && s.length <= 120 && s[0] !== '.' && !/[/\\\u0000-\u001f\u007f]/.test(s)

export const MAX_SETS = 5000 // sets in one edition
export const MAX_BLOCKS = 100000 // blocks in one set: over 24 h even in 1 s blocks
export const MAX_ALL_BLOCKS = 2000000 // blocks in all sets together, several bytes of memory each: 90 days of music in 4 s blocks
export const MAX_VIS_BLOCKS = 512 // 32 MB of visual, which is held in memory while it's checked; a 2 h set's is about 8 MB
export const MAX_PHOTOS = 5000

const KEY = /^[0-9a-f]{64}$/
const count = (n, max) => Number.isInteger(n) && n > 0 && n <= max
const isKey = (k) => typeof k === 'string' && KEY.test(k)
const blockSeconds = (n) => count(n, 60)

/** Whether an edition can be read at all. Sets that will be left out ([saneItem]) don't count towards its size: one bad entry mustn't cost the good ones. */
export const saneEdition = (ed) => !!ed && typeof ed === 'object' && Number.isSafeInteger(ed.edition) && Array.isArray(ed.items) && ed.items.length <= MAX_SETS && blockSeconds(ed.block_seconds) &&
  ed.items.reduce((n, it) => n + (saneItem(it) ? it.blocks : 0), 0) <= MAX_ALL_BLOCKS &&
  Array.isArray(ed.seeds) && ed.seeds.length <= 64 && ed.seeds.every(isKey) && (ed.photos == null || (Array.isArray(ed.photos) && ed.photos.length <= MAX_PHOTOS))

/** Whether a catalog item is a set this phone can fetch and build. */
export const saneItem = (it) => !!it && safeName(it.id) && isKey(it.core) && isKey(it.blake2b) && count(it.blocks, MAX_BLOCKS) && (it.block_seconds == null || blockSeconds(it.block_seconds))

/** Whether a set's visual is one this phone can fetch. */
export const saneVisual = (v) => !!v && isKey(v.core) && count(v.blocks, MAX_VIS_BLOCKS)

/** Whether a photo entry is one this phone can fetch. */
export const sanePhoto = (p) => !!p && safeName(p.f) && isKey(p.core) && isKey(p.blake2b) && count(p.bytes, 1024 * 1024)
