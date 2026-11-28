// The station's pointer record (design note §10) as phones pass it to each other (user, 28 Nov: peers needn't wait on the station).
// The record is the one the station signs for the DHT ({catalog, length, shards}, seq = catalog length): its signature is the DHT's own
// mutable-record signature by the station key, so a copy from any peer, the DHT or the phone's cache is checked the same way, and a peer
// can't make one up. The catalog it names is a Hypercore signed by its own key, so every edition read from it is checked block by block.
// Bare-compatible.
import crypto from 'hypercore-crypto'
import b4a from 'b4a'
import fs from '#fs'
import Persistent from 'hyperdht/lib/persistent.js'

const hex = (b) => b4a.toString(b, 'hex')

/** The station's discovery topic: phones holding its record announce here, so a phone with only the station key finds them. */
export function stationTopic (stationKey, wire = 1) {
  return crypto.hash([b4a.from('brocast/station'), stationKey, b4a.from([wire])])
}

/** A record from mutableGet / mutablePut ({ seq, value, signature }) as it goes in the hello. */
export const packRecord = (stationKey, r) => ({ key: hex(stationKey), seq: r.seq, value: hex(r.value), sig: hex(r.signature) })

/**
 * A passed-on record, checked: for this station, signed by the station key (hyperdht's mutable signature over seq and value), and naming
 * a catalog key. Returns { seq, value, signature, catalog, length } or null.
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
    return { seq: p.seq, value, signature, catalog: r.catalog, length: Number(r.length) || 0 }
  } catch { return null }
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
    if (!r || (this.rec && r.seq <= this.rec.seq)) return false
    this._take(r, source)
    try { fs.writeFileSync(this.file + '.tmp', JSON.stringify(packed)); fs.renameSync(this.file + '.tmp', this.file) } catch {}
    return true
  }

  _take (r, source) { if (r) { this.rec = r; this.source = source } }

  packed () { return this.rec ? packRecord(this.key, this.rec) : null }
}
