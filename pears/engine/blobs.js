// Blossom chunk format v3 (user, 28 Nov): each chunk is a valid WebM file of 32–180 s (Matroska, DocType "webm") holding the station's Opus
// packets untouched, plus the Hypercore proofs for its blocks in one attachment. Uploaded as video/webm, the one WebM type every server
// tested lets through, and what file-type and libmagic both call it (blossom-rejections.md). No title, tags, duration, encoder
// name or file name: only the elements Matroska requires, with fixed values, so the bytes (and the SHA-256) are deterministic.
// Ported from the Blossom spike (spike/lib/webmchunks.js + levelsToRoot from proofblob.js; steps 10–13 passed): the bytes are the same.
//
//   EBML header (DocType webm) · Segment { Info · Tracks (one A_OPUS track) · Attachments { "p": proof payload, extras… } · Cluster… }
//   proof payload = u8 3 | uint blockSeconds | uint from | uint count | c.array(wire.data) proofs without block values
//                   | chunk 0 only: uint blocks | c.array(uint) every chunk's length in blocks | wire.data head | c.array(fixed32) SHA-256 of chunks 1…n
// Chunk lengths vary (user, 28 Nov: longer than 16 s and of various lengths): 8–45 blocks (32–180 s at 4 s blocks), drawn from SHA-256 of the
// core's tree hash, so they are deterministic and the same for the same audio; chunk 0 records them, so a phone never recomputes them.
// The catalog carries one hash per core: chunk 0's. Chunk 0 gives the phone the signed head, the other chunks' hashes and (attachment
// "v") the set's visual core. Photos travel as plain JPEGs with a ~190 B proof in the catalog (photoProof / applyPhoto).
//
// Hypercore internals: wire.data (hypercore/lib/messages.js) and core.proof / core.applyProof / core.core.header.manifest, the same
// ones engine/proofs.js uses, and flat-tree for the proof depth. These are not public API: read from hypercore 11.40.3 and
// flat-tree 1.13.0, so pin them and re-check this file on every Hypercore upgrade, like hedge.js.
import c from 'compact-encoding'
import flat from 'flat-tree'
import { wire } from 'hypercore/lib/messages.js'
import { sha256 as nobleSha256 } from '@noble/hashes/sha2.js'

export const VERSION = 3
export const MIN_BLOCKS = 8 // 32 s, ~0.5 MB at 128 kb/s
export const MAX_BLOCKS = 45 // 180 s, ~2.9 MB: far under the smallest per-file limit seen (20 MiB)
export const TYPE = 'video/webm'
const PACKET_MS = 20
const CLUSTER_MS = 30000 // SimpleBlock timestamps are int16 ms relative to their cluster
export const sha256 = (b) => Buffer.from(nobleSha256(b))

/**
 * Tree levels from block [i]'s leaf to the root of the tree of [length] blocks that covers it. In core.proof({ block: { index, nodes } }),
 * nodes is how many levels of sibling hashes the proof carries, so a stand-alone proof needs all of them; with nodes: 0 a phone
 * with no peer had every block refused (spike step 3).
 */
export function levelsToRoot (i, length) {
  const roots = new Set(flat.fullRoots(2 * length))
  const ite = flat.iterator(2 * i)
  let n = 0
  while (!roots.has(ite.index)) { ite.parent(); n++ }
  return n
}

// ---- EBML writing ----
const ID = {
  EBML: 0x1A45DFA3, EBMLVersion: 0x4286, EBMLReadVersion: 0x42F7, EBMLMaxIDLength: 0x42F2, EBMLMaxSizeLength: 0x42F3, DocType: 0x4282, DocTypeVersion: 0x4287, DocTypeReadVersion: 0x4285,
  Segment: 0x18538067, Info: 0x1549A966, TimestampScale: 0x2AD7B1, MuxingApp: 0x4D80, WritingApp: 0x5741,
  Tracks: 0x1654AE6B, TrackEntry: 0xAE, TrackNumber: 0xD7, TrackUID: 0x73C5, TrackType: 0x83, CodecID: 0x86, CodecPrivate: 0x63A2, Audio: 0xE1, SamplingFrequency: 0xB5, Channels: 0x9F,
  Attachments: 0x1941A469, AttachedFile: 0x61A7, FileName: 0x466E, FileMimeType: 0x4660, FileData: 0x465C, FileUID: 0x46AE,
  Cluster: 0x1F43B675, Timestamp: 0xE7, SimpleBlock: 0xA3
}
function idBytes (id) { const out = []; for (let v = id; v > 0; v = Math.floor(v / 256)) out.unshift(v & 255); return Buffer.from(out) }
function sizeVint (n) {
  for (let w = 1; w <= 8; w++) {
    if (n < 2 ** (7 * w) - 1) { const b = Buffer.alloc(w); let v = n; for (let i = w - 1; i >= 0; i--) { b[i] = v % 256; v = Math.floor(v / 256) } b[0] |= 0x80 >> (w - 1); return b }
  }
  throw new Error('element too big')
}
const el = (id, data) => Buffer.concat([idBytes(id), sizeVint(data.length), data])
const uint = (id, n) => { const out = []; let v = n; do { out.unshift(v % 256); v = Math.floor(v / 256) } while (v > 0); return el(id, Buffer.from(out)) }
const str = (id, s) => el(id, Buffer.from(s, 'ascii'))
const f64 = (id, x) => { const b = Buffer.alloc(8); new DataView(b.buffer, b.byteOffset, 8).setFloat64(0, x, false); return el(id, b) } // big-endian, as writeDoubleBE

function opusHead () { // as engine/builder.js: stereo, 48 kHz, no pre-skip
  const h = Buffer.alloc(19)
  h.write('OpusHead', 0, 'latin1'); h[8] = 1; h[9] = 2; h.writeUInt32LE(48000, 12)
  return h
}

/** The packets of engine blocks (each packet: u16le length + bytes). */
function packetsOf (blocks) {
  const out = []
  for (const b of blocks) for (let at = 0; at < b.length;) { const n = b.readUInt16LE(at); out.push(b.subarray(at + 2, at + 2 + n)); at += 2 + n }
  return out
}

/** One WebM chunk: these engine blocks' packets, [payload] as attachment "p", and any [extras] ({ name, data }) as more attachments. */
export function writeWebm (blocks, payload, extras = []) {
  const header = el(ID.EBML, Buffer.concat([uint(ID.EBMLVersion, 1), uint(ID.EBMLReadVersion, 1), uint(ID.EBMLMaxIDLength, 4), uint(ID.EBMLMaxSizeLength, 8), str(ID.DocType, 'webm'), uint(ID.DocTypeVersion, 4), uint(ID.DocTypeReadVersion, 2)]))
  const info = el(ID.Info, Buffer.concat([uint(ID.TimestampScale, 1000000), str(ID.MuxingApp, 'x'), str(ID.WritingApp, 'x')]))
  const track = el(ID.TrackEntry, Buffer.concat([uint(ID.TrackNumber, 1), uint(ID.TrackUID, 1), uint(ID.TrackType, 2), str(ID.CodecID, 'A_OPUS'), el(ID.CodecPrivate, opusHead()), el(ID.Audio, Buffer.concat([f64(ID.SamplingFrequency, 48000), uint(ID.Channels, 2)]))]))
  const tracks = el(ID.Tracks, track)
  const files = [{ name: 'p', data: payload }, ...extras].map((f, i) => el(ID.AttachedFile, Buffer.concat([str(ID.FileName, f.name), str(ID.FileMimeType, 'application/octet-stream'), el(ID.FileData, f.data), uint(ID.FileUID, i + 1)])))
  const attach = el(ID.Attachments, Buffer.concat(files))
  const clusters = []
  const pk = packetsOf(blocks)
  for (let i = 0; i < pk.length;) {
    const start = i * PACKET_MS
    const parts = [uint(ID.Timestamp, start)]
    for (; i < pk.length && i * PACKET_MS - start < CLUSTER_MS; i++) {
      const head = Buffer.alloc(4)
      head[0] = 0x81 // track 1
      head.writeInt16BE(i * PACKET_MS - start, 1)
      head[3] = 0x80 // keyframe: every Opus packet decodes on its own
      parts.push(el(ID.SimpleBlock, Buffer.concat([head, pk[i]])))
    }
    clusters.push(el(ID.Cluster, Buffer.concat(parts)))
  }
  return Buffer.concat([header, el(ID.Segment, Buffer.concat([info, tracks, attach, ...clusters]))])
}

// ---- EBML reading (only what we write) ----
function readId (b, at) {
  const first = b[at]; let w = 1; while (w <= 4 && !(first & (0x80 >> (w - 1)))) w++
  if (w > 4) throw new Error('bad element id at ' + at)
  let id = 0; for (let i = 0; i < w; i++) id = id * 256 + b[at + i]
  return { id, at: at + w }
}
function readSize (b, at) {
  const first = b[at]; let w = 1; while (w <= 8 && !(first & (0x80 >> (w - 1)))) w++
  if (w > 8) throw new Error('bad size at ' + at)
  let n = first & (0xFF >> w); for (let i = 1; i < w; i++) n = n * 256 + b[at + i]
  return { size: n, at: at + w }
}
function * children (b, from, to) {
  for (let at = from; at < to;) {
    const i = readId(b, at); const s = readSize(b, i.at)
    const end = s.at + s.size
    if (end > to) throw new Error('element runs past its parent')
    yield { id: i.id, start: s.at, end }
    at = end
  }
}
const one = (b, from, to, id) => { for (const e of children(b, from, to)) if (e.id === id) return e; return null }

/** A WebM chunk back into { packets, payload, files }. Throws on anything that isn't our layout. */
export function readWebm (b) {
  const top = [...children(b, 0, b.length)]
  if (top.length !== 2 || top[0].id !== ID.EBML || top[1].id !== ID.Segment) throw new Error('not one EBML header + one Segment')
  const doc = one(b, top[0].start, top[0].end, ID.DocType)
  if (!doc || b.toString('ascii', doc.start, doc.end) !== 'webm') throw new Error('not webm')
  const seg = top[1]
  const att = one(b, seg.start, seg.end, ID.Attachments)
  const files = {}
  if (att) {
    for (const f of children(b, att.start, att.end)) {
      if (f.id !== ID.AttachedFile) continue
      const name = one(b, f.start, f.end, ID.FileName); const data = one(b, f.start, f.end, ID.FileData)
      if (name && data) files[b.toString('ascii', name.start, name.end)] = b.subarray(data.start, data.end)
    }
  }
  if (!files.p) throw new Error('no proof attachment')
  const packets = []
  for (const cl of children(b, seg.start, seg.end)) {
    if (cl.id !== ID.Cluster) continue
    let base = null
    for (const e of children(b, cl.start, cl.end)) {
      if (e.id === ID.Timestamp) { base = 0; for (let i = e.start; i < e.end; i++) base = base * 256 + b[i] } else if (e.id === ID.SimpleBlock) {
        if (b[e.start] !== 0x81) throw new Error('block for another track')
        if (base + b.readInt16BE(e.start + 1) !== packets.length * PACKET_MS) throw new Error('packet timestamps out of sequence')
        packets.push(b.subarray(e.start + 4, e.end))
      }
    }
  }
  return { packets, payload: files.p, files }
}

/** Packets back into engine blocks of [blockSeconds]: 50 × blockSeconds packets each, each with its u16le length. */
export function blocksOf (packets, blockSeconds) {
  const per = 50 * blockSeconds
  if (packets.length % per) throw new Error(packets.length + ' packets is not whole ' + blockSeconds + ' s blocks')
  const out = []
  for (let i = 0; i < packets.length; i += per) {
    const parts = []
    for (let j = i; j < i + per; j++) { const l = Buffer.alloc(2); l.writeUInt16LE(packets[j].length); parts.push(l, packets[j]) }
    out.push(Buffer.concat(parts))
  }
  return out
}

// ---- chunk plan ----
/** Chunk lengths (in blocks) for a core of [length] blocks: MIN…MAX each, from SHA-256(seed ‖ i), summing to length. A tail under MIN joins the chunk before it. */
export function chunkPlan (length, seed, min = MIN_BLOCKS, max = MAX_BLOCKS) {
  const out = []
  let sum = 0
  for (let i = 0; sum < length; i++) {
    const h = sha256(Buffer.concat([Buffer.from('brocast/chunks/v1'), Buffer.from(seed), Buffer.from([i & 255, (i >> 8) & 255, (i >> 16) & 255, i >>> 24])]))
    const n = Math.min(min + (h.readUInt32BE(0) % (max - min + 1)), length - sum)
    out.push(n)
    sum += n
  }
  if (out.length > 1 && out[out.length - 1] < min) out[out.length - 2] += out.pop()
  return out
}
const offsetsOf = (counts) => { const o = []; let at = 0; for (const n of counts) { o.push(at); at += n } return o }

/** Which chunk holds block [i] (phone side). */
export function chunkOf (map, i) {
  let lo = 0; let hi = map.counts.length - 1
  while (lo < hi) { const mid = (lo + hi + 1) >> 1; if (map.offsets[mid] <= i) lo = mid; else hi = mid - 1 }
  return lo
}

// ---- payloads ----
const data = (p, manifest = null) => ({ request: 0, fork: p.fork, block: p.block, hash: p.hash, seek: p.seek, upgrade: p.upgrade, manifest })
const messages = c.array(wire.data)
const hashList = c.array(c.fixed32)
const enc = (e, v) => Buffer.from(c.encode(e, v))

/**
 * A whole small core (a set's visual) as one attachment: u8 3 | uint length | head | every block as a full Hypercore data message
 * (value + proof). It rides in the set's chunk 0, so visuals travel with the audio and arrive before it plays (user, 28 Nov).
 */
export async function bundleCore (core) {
  const length = core.length
  const head = data(await core.proof({ upgrade: { start: 0, length } }), core.core.header.manifest)
  const msgs = []
  for (let i = 0; i < length; i++) msgs.push(data(await core.proof({ block: { index: i, nodes: levelsToRoot(i, length) } })))
  return Buffer.concat([Buffer.from([VERSION]), enc(c.uint, length), enc(wire.data, head), enc(messages, msgs)])
}

/** Phone side: a bundle into [core] (opened by the key the signed catalog gives). Hypercore checks every block. */
export async function applyBundle (core, buf) {
  try {
    if (buf[0] !== VERSION) return { ok: false, why: 'bundle version ' + buf[0] }
    const state = { start: 1, end: buf.length, buffer: buf }
    const length = c.uint.decode(state); const head = wire.data.decode(state); const msgs = messages.decode(state)
    if (state.start !== state.end || msgs.length !== length || head.upgrade?.length !== length) return { ok: false, why: 'malformed bundle' }
    if (core.length < length && !((await core.applyProof(head)) && core.length === length)) return { ok: false, why: 'head refused' }
    for (let i = 0; i < length; i++) {
      if (msgs[i].block?.index !== i) return { ok: false, why: 'message ' + i + ' out of place' }
      if (!(await core.has(i)) && !(await core.applyProof(msgs[i]))) return { ok: false, why: 'block ' + i + ' refused' }
    }
    return { ok: true, applied: length }
  } catch (e) { return { ok: false, why: e.message } }
}

/**
 * A photo's proof for the catalog (photos are uploaded as their plain JPEG bytes, image/jpeg; user 28 Nov). A photo core is one block,
 * so the proof is the head plus a block proof without its value: ~200 bytes, small enough to sit in the signed catalog.
 */
export async function photoProof (core) {
  if (core.length !== 1) throw new Error('a photo core has one block')
  const head = data(await core.proof({ upgrade: { start: 0, length: 1 } }), core.core.header.manifest)
  const p = await core.proof({ block: { index: 0, nodes: 0 } })
  p.block.value = Buffer.alloc(0)
  return enc(messages, [head, data(p)])
}

/** Phone side: the JPEG (SHA-256 already checked against the catalog) into its photo core, with the catalog's proof. */
export async function applyPhoto (core, jpeg, proof) {
  try {
    const [head, p] = c.decode(messages, proof)
    if (core.length < 1 && !((await core.applyProof(head)) && core.length === 1)) return { ok: false, why: 'head refused' }
    if (await core.has(0)) return { ok: true }
    p.block.value = jpeg
    return (await core.applyProof(p)) ? { ok: true } : { ok: false, why: 'photo refused' }
  } catch (e) { return { ok: false, why: e.message } }
}

/**
 * Station side: every chunk of a finished core. Returns { first: SHA-256 of chunk 0 (for the catalog's blossom.m), chunks: [{ k, bytes, hash }],
 * counts }. extras: [{ name, data }] attachments for chunk 0, e.g. { name: 'v', data: await bundleCore(visualCore) }.
 */
export async function publishCoreWebm (core, blockSeconds, { min = MIN_BLOCKS, max = MAX_BLOCKS, seed, extras = [] } = {}) {
  const length = core.length
  const counts = chunkPlan(length, seed ?? await core.treeHash(), min, max) // seed: tests only
  const ranges = offsetsOf(counts).map((from, k) => ({ k, from, to: from + counts[k] }))
  const build = async ({ from, to }, extra, files = []) => {
    const blocks = []; const proofs = []
    for (let i = from; i < to; i++) {
      const p = await core.proof({ block: { index: i, nodes: levelsToRoot(i, length) } })
      blocks.push(p.block.value)
      p.block.value = Buffer.alloc(0)
      proofs.push(data(p))
    }
    const payload = Buffer.concat([Buffer.from([VERSION]), enc(c.uint, blockSeconds), enc(c.uint, from), enc(c.uint, to - from), enc(messages, proofs), extra ?? Buffer.alloc(0)])
    return writeWebm(blocks, payload, files)
  }
  const chunks = []
  for (const r of ranges.slice(1)) { const bytes = await build(r); chunks.push({ k: r.k, bytes, hash: sha256(bytes) }) }
  const head = data(await core.proof({ upgrade: { start: 0, length } }), core.core.header.manifest)
  const extra = Buffer.concat([enc(c.uint, length), enc(c.array(c.uint), counts), enc(wire.data, head), enc(hashList, chunks.map((x) => x.hash))])
  const bytes0 = await build(ranges[0], extra, extras)
  chunks.unshift({ k: 0, bytes: bytes0, hash: sha256(bytes0) })
  return { first: chunks[0].hash, chunks, counts }
}

function openPayload (buf) {
  if (buf[0] !== VERSION) throw new Error('payload version ' + buf[0])
  const state = { start: 1, end: buf.length, buffer: buf }
  const blockSeconds = c.uint.decode(state); const from = c.uint.decode(state); const count = c.uint.decode(state)
  const proofs = messages.decode(state)
  let meta = null
  if (state.start < state.end) {
    const blocks = c.uint.decode(state); const counts = c.array(c.uint).decode(state)
    const head = wire.data.decode(state); const hashes = hashList.decode(state)
    meta = { blocks, counts, head, hashes }
  }
  if (state.start !== state.end) throw new Error('trailing payload bytes')
  if (proofs.length !== count) throw new Error('payload has ' + proofs.length + ' proofs for ' + count + ' blocks')
  return { blockSeconds, from, count, proofs, meta }
}

/**
 * Phone side, chunk 0 (its SHA-256 = the catalog's blossom.m): returns the core's map
 * { blocks, counts, offsets, blockSeconds, head, hashes: [chunk0, 1, …], extras: { v?: visual bundle } }.
 * Then applyWebmChunk(core, map, k, bytes) for any k, in any order (chunk 0 too).
 */
export function openFirst (bytes, catalogHash) {
  if (!sha256(bytes).equals(Buffer.from(catalogHash, 'hex'))) throw new Error('chunk 0 hash mismatch')
  const w = readWebm(bytes)
  const p = openPayload(w.payload)
  if (!p.meta || p.from !== 0) throw new Error('not a chunk 0')
  const { blocks, counts, head, hashes } = p.meta
  if (!head.upgrade || head.block || head.upgrade.length !== blocks) throw new Error('bad head')
  if (!counts.length || counts.some((n) => n < 1) || counts.reduce((a, n) => a + n, 0) !== blocks) throw new Error('chunk lengths do not add up')
  if (hashes.length + 1 !== counts.length) throw new Error('chunk list length')
  if (p.count !== counts[0]) throw new Error('chunk 0 length')
  const extras = Object.fromEntries(Object.entries(w.files).filter(([n]) => n !== 'p'))
  return { blocks, counts, offsets: offsetsOf(counts), blockSeconds: p.blockSeconds, head, hashes: [sha256(bytes), ...hashes], extras }
}

/** Phone side: chunk [k] (its bytes as fetched) into [core]. Checks the hash chunk 0 listed, then Hypercore checks every block. */
export async function applyWebmChunk (core, map, k, bytes) {
  if (!map.hashes[k] || !sha256(bytes).equals(map.hashes[k])) return { ok: false, applied: 0, why: 'chunk hash mismatch' }
  let w, p
  try { w = readWebm(bytes); p = openPayload(w.payload) } catch (e) { return { ok: false, applied: 0, why: e.message } }
  const from = map.offsets[k]
  const want = map.counts[k]
  if (p.from !== from || p.count !== want || p.blockSeconds !== map.blockSeconds) return { ok: false, applied: 0, why: 'chunk is for other blocks' }
  let blocks
  try { blocks = blocksOf(w.packets, p.blockSeconds) } catch (e) { return { ok: false, applied: 0, why: e.message } }
  if (blocks.length !== want) return { ok: false, applied: 0, why: blocks.length + ' blocks of audio, want ' + want }
  if (core.length < map.blocks) {
    let ok = false
    try { ok = await core.applyProof(map.head) } catch {}
    if (!ok || core.length !== map.blocks) return { ok: false, applied: 0, why: 'head refused' }
  }
  let applied = 0
  for (let j = 0; j < want; j++) {
    const m = p.proofs[j]
    if (!m.block || m.block.index !== from + j || m.upgrade) return { ok: false, applied, why: 'proof ' + j + ' is not block ' + (from + j) }
    if (await core.has(from + j)) { applied++; continue }
    m.block.value = blocks[j]
    let ok = false
    try { ok = await core.applyProof(m) } catch {}
    if (!ok) return { ok: false, applied, why: 'block ' + (from + j) + ' refused' }
    applied++
  }
  return { ok: true, applied }
}
