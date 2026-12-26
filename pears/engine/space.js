// Storage limits for a station's music (BL-195). The mesh path fetched whatever the catalog listed, so a big library, or a hostile station, could
// fill the phone. Two limits, both only about fetching: nothing on the phone is ever deleted here, and what is on it plays on.
//
//  - The floor: with less than FLOOR_BYTES free, nothing more is kept. The block being played may still be fetched and dropped after use, so the
//    music goes on. Fetching starts again once there is RESUME_BYTES more than that, so it doesn't flap. The same 500 MB the server path keeps free (LibraryStore.SPACE_MARGIN).
//  - The station's limit: LIMIT_BYTES of its library, until the listener allows more. Sets already here or begun count first, then the ones
//    heard soonest; a set that doesn't fit is held back whole.
//
// A set's size is what the station says, or what its signed core turns out to be if that is more, so a station can't list small and send big.
// While sharing, a set is on the phone twice: the built file, and the blocks served to others. Bare-compatible.
import fs from '#fs'
import { VIS_BLOCK } from './visuals.js'

export const FLOOR_BYTES = 500 * 1024 * 1024
export const RESUME_BYTES = 100 * 1024 * 1024
export const LIMIT_BYTES = 8 * 1024 * 1024 * 1024
const BYTES_PER_S = 24000 // 192 kb/s, for a set the library list doesn't size

/** Bytes free to an app on the fullest of the disks holding [dirs], or null if none can be read. */
export function freeBytes (dirs, statfs = fs.statfsSync) {
  let least = null
  for (const d of dirs) {
    try {
      const s = statfs(d)
      const b = Number(s.bavail) * Number(s.frsize || s.bsize) // blocks are counted in frsize where the two differ
      if (Number.isFinite(b) && b >= 0 && (least === null || b < least)) least = b
    } catch {}
  }
  return least
}

/** What one set takes on this phone. listed: the library list's bytes; coreBytes: its core's signed size once known, else 0. */
export function setBytes ({ seconds, listed = 0, coreBytes = 0, visBlocks = 0, share = false }) {
  const audio = Math.max(listed > 0 ? listed : seconds * BYTES_PER_S, coreBytes)
  return (audio + visBlocks * VIS_BLOCK) * (share ? 2 : 1)
}

export class Space {
  constructor ({ dirs, limit = LIMIT_BYTES, floor = FLOOR_BYTES, statfs } = {}) {
    this.dirs = dirs
    this.limit = limit
    this.floor = floor
    this.statfs = statfs
    this.free = null
    this.full = false
    this.need = 0 // the whole library, in bytes on this phone
    this.back = new Set() // ids held back by the limit
  }

  /** Reads the free space. True if fetching has to stop, or may start again. A disk that can't be read stops nothing. */
  look () {
    const was = this.full
    this.free = freeBytes(this.dirs, this.statfs)
    if (this.free !== null) this.full = this.free < this.floor + (was ? RESUME_BYTES : 0)
    return this.full !== was
  }

  /** The listener's limit in bytes. Anything that isn't a positive number is ignored. */
  allow (bytes) {
    if (Number.isFinite(bytes) && bytes > 0) this.limit = bytes
  }

  /** Which sets fit: [{ id, bytes, here }], the soonest heard first; here: on the phone or begun. True if the held-back sets changed. */
  plan (sets) {
    let used = 0
    let need = 0
    const back = new Set()
    for (const s of sets) { need += s.bytes; if (s.here) used += s.bytes }
    for (const s of sets) {
      if (s.here) continue
      if (used + s.bytes <= this.limit) used += s.bytes
      else back.add(s.id)
    }
    const changed = back.size !== this.back.size || [...back].some((id) => !this.back.has(id))
    this.need = need
    this.back = back
    return changed
  }

  /** Whether set [id] may be fetched now. */
  may (id) { return !this.full && !this.back.has(id) }

  /** For the status: state is ok, full (the floor) or limit (sets held back until the listener allows more). */
  status () {
    return { state: this.full ? 'full' : this.back.size ? 'limit' : 'ok', freeBytes: this.free, floorBytes: this.floor, needBytes: Math.round(this.need), limitBytes: this.limit, heldBack: this.back.size }
  }
}
