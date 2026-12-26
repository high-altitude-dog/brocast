// Turns a set's blocks back into an Ogg Opus file the app's player already reads (OpusFile), in a canonical layout:
// OpusHead, OpusTags, then each block's 50 packets on pages of at most 255 lace values. The layout is deterministic, so
// the station publishes the finished file's BLAKE2b-256 in the catalog, inside its Ed25519-signed log, and every phone
// can check what it built.
//
// While a set is incomplete its file grows in <music>/.building/ (user, 7 Nov). Only a whole, checked file is renamed
// into <music>/, so the music folder never holds a part-built set. A rename on the same disk is atomic.
import fs from '#fs'
import path from '#path'
import sodium from 'sodium-universal'

const TABLE = new Uint32Array(256)
for (let i = 0; i < 256; i++) {
  let r = i << 24
  for (let j = 0; j < 8; j++) r = r & 0x80000000 ? (r << 1) ^ 0x04c11db7 : r << 1
  TABLE[i] = r >>> 0
}
function crc (buf) {
  let c = 0
  for (let i = 0; i < buf.length; i++) c = ((c << 8) ^ TABLE[((c >>> 24) ^ buf[i]) & 255]) >>> 0
  return c
}

function page (packets, granule, serial, seq, flags) {
  const laces = []
  for (const p of packets) { let n = p.length; while (n >= 255) { laces.push(255); n -= 255 } laces.push(n) }
  const h = Buffer.alloc(27 + laces.length)
  h.write('OggS', 0, 'latin1')
  h[5] = flags
  h.writeBigInt64LE(BigInt(granule), 6)
  h.writeUInt32LE(serial, 14)
  h.writeUInt32LE(seq, 18)
  h[26] = laces.length
  laces.forEach((l, i) => { h[27 + i] = l })
  const out = Buffer.concat([h, ...packets])
  out.writeUInt32LE(crc(out), 22)
  return out
}

const MAX_PACKET = 1275 // bytes: the most one 20 ms Opus frame can be (RFC 6716)

/**
 * The packets in one block: each a little-endian 2-byte length, then its bytes. Throws if it isn't a whole block of sound packets ([count] of
 * them, if given): the block is the station's own, but anyone can run a station, and what this writes goes to the phone's audio decoder.
 */
export function split (block, count = null) {
  const out = []
  for (let at = 0; at < block.length;) {
    const n = at + 2 <= block.length ? block.readUInt16LE(at) : 0
    if (n < 1 || n > MAX_PACKET || at + 2 + n > block.length) throw new Error('not a block of Opus packets')
    out.push(block.subarray(at + 2, at + 2 + n))
    at += 2 + n
  }
  if (count !== null && out.length !== count) throw new Error('a block with ' + out.length + ' packets, not ' + count)
  return out
}

function opusHead () {
  const h = Buffer.alloc(19) // the same header as the app's OpusBlock.head(): stereo, 48 kHz, no pre-skip
  h.write('OpusHead', 0, 'latin1')
  h[8] = 1
  h[9] = 2
  h.writeUInt32LE(48000, 12)
  return h
}
const opusTags = () => Buffer.concat([Buffer.from('OpusTags'), Buffer.from([7, 0, 0, 0]), Buffer.from('brocast'), Buffer.alloc(4)])

/** Writes one set's pages, block by block, in order. */
export class OggWriter {
  /** packets: how many each block must have, or null. */
  constructor (serial, blocks, sink, packets = null) {
    this.packets = packets
    this.serial = serial
    this.blocks = blocks
    this.sink = sink
    this.seq = 2
    this.granule = 0
    this.written = 0
    sink(page([opusHead()], 0, serial, 0, 2))
    sink(page([opusTags()], 0, serial, 1, 0))
  }

  add (block) {
    const last = this.written === this.blocks - 1
    const pkts = split(block, this.packets)
    let cur = []
    let laces = 0
    const flush = (end) => {
      this.sink(page(cur, this.granule, this.serial, this.seq++, end ? 4 : 0))
      cur = []
      laces = 0
    }
    for (const p of pkts) {
      const l = Math.floor(p.length / 255) + 1
      if (laces + l > 255) flush(false)
      cur.push(p)
      laces += l
      this.granule += 960
    }
    flush(last)
    this.written++
  }
}

export const serialOf = (coreKey) => coreKey.readUInt32LE(0)

/** The finished file in memory, for the station to hash. */
export function buildOgg (serial, blocks) {
  const parts = []
  const w = new OggWriter(serial, blocks.length, (b) => parts.push(b))
  for (const b of blocks) w.add(b)
  return Buffer.concat(parts)
}

/** BLAKE2b-256, streaming, through libsodium. */
export function digest () {
  const state = Buffer.alloc(sodium.crypto_generichash_STATEBYTES)
  sodium.crypto_generichash_init(state, null, 32)
  return {
    update (b) { sodium.crypto_generichash_update(state, b); return this },
    hex () { const out = Buffer.alloc(32); sodium.crypto_generichash_final(state, out); return out.toString('hex') }
  }
}
export const blake2b = (buf) => digest().update(buf).hex()

const MAX_FAILS = 2

/**
 * Builds one set into <music>/.building/<id>.opus as its blocks arrive, in timeline order, then checks it and moves it
 * into <music>/<id>.opus. [get](i) returns block i if this phone holds it, else null.
 *
 * A set that fails its check twice is the station's mistake (or its malice), not the disk's: `bad` from then on, until the station lists it with
 * another hash. Otherwise a receive-only phone, which keeps no blocks, would download it again at every start. <id>.bad counts the failures.
 */
export class SetBuilder {
  constructor ({ music, id, blocks, serial, sha, packets = null }) {
    this.building = path.join(music, '.building')
    fs.mkdirSync(this.building, { recursive: true })
    this.tmp = path.join(this.building, id + '.opus')
    this.final = path.join(music, id + '.opus')
    this.sha = sha
    this.done = fs.existsSync(this.final)
    this.bad = false
    if (this.done) return
    this.badFile = path.join(this.building, id + '.bad')
    this.fails = 0
    try { const [was, n] = String(fs.readFileSync(this.badFile, 'utf8')).split(' '); if (was === sha) this.fails = Number(n) || 0 } catch {}
    if (this.fails >= MAX_FAILS) { this.done = this.bad = true; return }
    this.fd = fs.openSync(this.tmp, 'w') // a leftover from a crash is rebuilt: its blocks are still in the store
    this.hash = digest()
    this.writer = new OggWriter(serial, blocks, (b) => { fs.writeSync(this.fd, b); this.hash.update(b) }, packets)
    this.busy = false
  }

  _failed () {
    fs.rmSync(this.tmp, { force: true })
    this.fails++
    try { fs.writeFileSync(this.badFile, this.sha + ' ' + this.fails) } catch {}
    this.done = this.bad = true
    return 'mismatch'
  }

  /** The set is wanted no more, or from another core: what was written goes. */
  drop () {
    if (this.done) return
    this.done = true
    this.dropped = true
    fs.rmSync(this.tmp, { force: true }) // now, not later: another builder for the same id may be next to use the name
    if (!this.busy) fs.closeSync(this.fd)
  }

  /** Failed often enough that it won't be tried again. */
  get hopeless () { return this.bad && this.fails >= MAX_FAILS }

  /** Writes every block now available in order. Returns 'built', 'mismatch' or null (still building). */
  async pump (get) {
    if (this.done) return null
    if (this.busy) { this.again = true; return null } // the running pump goes round once more
    this.busy = true
    try {
      for (;;) {
        this.again = false
        while (this.writer.written < this.writer.blocks) {
          const b = await get(this.writer.written)
          if (this.dropped) { fs.closeSync(this.fd); return null }
          if (!b) break
          let ok = true
          try { split(b, this.writer.packets) } catch { ok = false } // checked first: an error after this is the disk's, not the block's
          if (!ok) { fs.closeSync(this.fd); return this._failed() }
          this.writer.add(b)
        }
        if (this.writer.written === this.writer.blocks) break
        if (!this.again) return null
      }
      fs.fsyncSync(this.fd)
      fs.closeSync(this.fd)
      if (this.hash.hex() !== this.sha) return this._failed()
      fs.renameSync(this.tmp, this.final)
      if (this.fails) fs.rmSync(this.badFile, { force: true })
      const dir = fs.openSync(path.dirname(this.final), 'r')
      fs.fsyncSync(dir)
      fs.closeSync(dir)
      this.done = true
      return 'built'
    } finally { this.busy = false }
  }
}
