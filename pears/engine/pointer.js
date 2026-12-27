// The station's pointer record (design note §10) as phones pass it to each other (user, 28 Nov: peers needn't wait on the station).
// The record is the one the station signs for the DHT ({catalog, length, shards}, plus next and from for a change of key: succession.js;
// seq only goes up): its signature is the DHT's own
// mutable-record signature by the station key, so a copy from any peer, the DHT or the phone's cache is checked the same way, and a peer
// can't make one up. The catalog it names is a Hypercore signed by its own key, so every edition read from it is checked block by block.
// It can also carry the station's heartbeat chain, and whether it is on air (gossip.js); an older record has neither.
// Bare-compatible.
import c from 'compact-encoding'
import crypto from 'hypercore-crypto'
import b4a from 'b4a'
import fs from '#fs'
import Persistent from 'hyperdht/lib/persistent.js'
import { cleanListing } from './listing.js'

const hex = (b) => b4a.toString(b, 'hex')

/** The station's discovery topic: phones holding its record announce here, so a phone with only the station key finds them. */
export function stationTopic (stationKey, wire = 1) {
  return crypto.hash([b4a.from('brocast/station'), stationKey, b4a.from([wire])])
}

/** Where phones on hotspots look for others behind the same public address [host]: they share with their own Wi-Fi only, so they don't announce to everyone. */
export const nearTopic = (stationKey, host) => crypto.hash([b4a.from('brocast/near/1'), stationKey, b4a.from(host)])

/** A record from mutableGet / mutablePut ({ seq, value, signature }) as it goes in the hello. */
export const packRecord = (stationKey, r) => ({ key: hex(stationKey), seq: r.seq, value: hex(r.value), sig: hex(r.signature) })

/**
 * A passed-on record, checked: for this station, signed by the station key (hyperdht's mutable signature over seq and value), and naming
 * a catalog key. Returns { seq, value, signature, catalog, length, next, from, chain, state, backAt, list } or null; list is what the station says of
 * itself in the list of stations (listing.js), or null if it isn't listed; next and from are station keys
 * (succession.js) or null; chain is the heartbeat's (gossip.js) or null; state is 'on' or 'off'; backAt (Unix s) says when an off-air station
 * plans to return, or null.
 */
export function openRecord (stationKey, p) {
  try {
    if (!p || p.key !== hex(stationKey) || !Number.isSafeInteger(p.seq) || p.seq < 0) return null
    if (typeof p.value !== 'string' || p.value.length > 2048 || typeof p.sig !== 'string' || p.sig.length !== 128) return null
    const value = b4a.from(p.value, 'hex')
    const signature = b4a.from(p.sig, 'hex')
    if (!Persistent.verifyMutable(signature, p.seq, value, stationKey)) return null
    const r = JSON.parse(b4a.toString(value))
    if (!/^[0-9a-f]{64}$/.test(String(r.catalog))) return null
    const other = (k) => typeof k === 'string' && /^[0-9a-f]{64}$/.test(k) && k !== p.key ? k : null
    return {
      seq: p.seq, value, signature, catalog: r.catalog, length: Number(r.length) || 0, next: other(r.next), from: other(r.from),
      chain: readChain(r.chain), state: r.state === 'off' ? 'off' : 'on', backAt: Number.isInteger(r.backAt) && r.backAt > 0 && r.backAt < 1e11 ? r.backAt : null,
      list: cleanListing(r.list)
    }
  } catch { return null }
}

/**
 * Whether opened record [a] replaces [b]: the higher number does. If two devices with the station's key signed the same number, the value with the
 * lower hash does, so that every phone picks the same one.
 */
export function newer (a, b) {
  if (a.seq !== b.seq) return a.seq > b.seq
  return !b4a.equals(a.value, b.value) && b4a.compare(crypto.hash(a.value), crypto.hash(b.value)) < 0
}

/** The chain in a signed record's value, { a (hex), t0 (Unix s), iv (s), n }, or null if there's none this phone can use. */
export function readChain (v) {
  const whole = (n, max) => Number.isInteger(n) && n > 0 && n <= max
  if (!v || typeof v !== 'object' || !/^[0-9a-f]{32}$/.test(String(v.a))) return null
  return whole(v.t0, 1e11) && whole(v.iv, 3600) && whole(v.n, 4096) ? { a: String(v.a), t0: v.t0, iv: v.iv, n: v.n } : null
}

/** A packed record, whose fields are hex, as bytes. */
export const recordEnc = {
  preencode (s, p) { c.fixed32.preencode(s, b4a.from(p.key, 'hex')); c.uint.preencode(s, p.seq); c.buffer.preencode(s, b4a.from(p.value, 'hex')); c.fixed64.preencode(s, b4a.from(p.sig, 'hex')) },
  encode (s, p) { c.fixed32.encode(s, b4a.from(p.key, 'hex')); c.uint.encode(s, p.seq); c.buffer.encode(s, b4a.from(p.value, 'hex')); c.fixed64.encode(s, b4a.from(p.sig, 'hex')) },
  decode (s) {
    const key = b4a.toString(c.fixed32.decode(s), 'hex')
    const seq = c.uint.decode(s)
    const value = b4a.toString(c.buffer.decode(s) || b4a.alloc(0), 'hex')
    return { key, seq, value, sig: b4a.toString(c.fixed64.decode(s), 'hex') }
  }
}

/** The newest checked record this phone knows, from the cache file, the DHT or a peer; saved so a restart needs neither. */
export class StationPointer {
  constructor (stationKey, file) {
    this.key = stationKey
    this.file = file
    this.rec = null
    this.source = null
    try { this._take(openRecord(stationKey, JSON.parse(fs.readFileSync(file, 'utf8'))), 'cache') } catch {}
  }

  /** A record from anywhere (packed, as in the hello): taken if it checks out and is newer. True if it was taken. */
  offer (packed, source) {
    const r = openRecord(this.key, packed)
    if (!r || (this.rec && !newer(r, this.rec))) return false
    this._take(r, source)
    try { fs.writeFileSync(this.file + '.tmp', JSON.stringify(packed)); fs.renameSync(this.file + '.tmp', this.file) } catch {}
    return true
  }

  _take (r, source) { if (r) { this.rec = r; this.source = source } }

  packed () { return this.rec ? packRecord(this.key, this.rec) : null }
}
