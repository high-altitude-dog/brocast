// The station's own side of its pointer record (engine/pointer.js) and of key succession (engine/succession.js, docs/station-keys.md):
// what goes in the record, its number, its heartbeat (engine/gossip.js), and the records of the keys this station took over from. Used by
// tools/station.js and publisher.js. Bare-compatible.
// Files in the station's --dir: station-record.json (the record last signed, packed; no secrets: copy it with the next key), and
// took-over.json (the old keys' last records, and whether the store was kept). beat-seed is this device's own secret for the heartbeat: it stays
// here, and a station on a new device makes its own.
// Two devices with the same key: the one started last is the station. The other hears its record, stops signing and beating, and goes on serving.
import fs from '#fs'
import path from '#path'
import b4a from 'b4a'
import crypto from 'hypercore-crypto'
import Persistent from 'hyperdht/lib/persistent.js'
import { openRecord, packRecord, newer } from './pointer.js'
import { cleanListing, LISTING_MAX } from './listing.js'
import { makeChain, BEAT_S, BEATS, RENEW_S, JITTER } from './gossip.js'

const encodeRecord = (r) => b4a.from(JSON.stringify(r)) // the same as index.js's, which brings the whole engine with it
const decodeRecord = (b) => JSON.parse(b4a.toString(b))
const KEY = /^[0-9a-f]{64}$/
const read = (f) => { try { return JSON.parse(fs.readFileSync(f, 'utf8')) } catch { return null } }
const write = (f, v) => { fs.writeFileSync(f + '.tmp', JSON.stringify(v)); fs.renameSync(f + '.tmp', f) }
const open = (p) => KEY.test(p?.key) ? openRecord(b4a.from(p.key, 'hex'), p) : null

/** Whether the store in [dir] was kept across a key change, or is to be now: then it opens with the key stored in it (Mesh's keepStore). */
export function keepsStore (dir, asked) {
  if (asked && !fs.existsSync(path.join(dir, 'CORESTORE'))) throw new Error('--keep-store: there is no store in ' + dir)
  return asked || !!read(path.join(dir, 'took-over.json'))?.keepStore
}

/** How long a chain is used, in s: a day, or until it's nearly used up (short test intervals). */
const lifeS = (c) => Math.min(RENEW_S, (c.n - 8) * c.iv)

export class StationRecord {
  /** now: the time in ms, for a phone whose own clock is out. listing: what the list of stations says of this one (engine/listing.js), or null: not listed. next: the key to name as next (hex). takesOver: a file holding the old key's last record. Throws, with the reason, before anything is published. */
  constructor ({ dir, keyPair, next = null, replaceNext = false, takesOver = null, keepStore = false, beatS = BEAT_S, listing = null, now = () => Date.now(), log = console.log }) {
    this.keyPair = keyPair
    this.log = log
    this.now = now
    this.beatS = beatS
    this.inherited = null
    this.setListing(listing)
    this.seedFile = path.join(dir, 'beat-seed')
    this.startedAt = now() / 1000
    this.yielded = false // another device has taken over with this key
    this.file = path.join(dir, 'station-record.json')
    this.me = b4a.toString(keyPair.publicKey, 'hex')
    const oldFile = path.join(dir, 'took-over.json')
    this.old = (read(oldFile)?.old ?? []).filter(open) // packed records, the most recent last
    if (takesOver) {
      const p = read(takesOver)
      const r = open(p)
      if (!r) throw new Error('--takes-over: ' + takesOver + " isn't a signed station record (the old station's station-record.json)")
      const done = p.key === this.me && this.old.length > 0 // started again with the same flags in a kept store: the file is this station's own by now
      if (!done && r.next !== this.me) throw new Error('--takes-over: that station named ' + (r.next ? r.next.slice(0, 8) : 'no key') + ' as its next, not this one (' + this.me.slice(0, 8) + '), so no phone would follow')
      if (!done && !this.old.some((o) => o.key === p.key)) {
        // A chain (A to B to C): the records before the old station's come from its own took-over.json, if it's next to the file.
        for (const o of read(path.join(path.dirname(takesOver), 'took-over.json'))?.old ?? []) if (open(o) && !this.old.some((x) => x.key === o.key)) this.old.push(o)
        this.old.push(p)
        write(oldFile, { keepStore, old: this.old })
      }
    }
    const mine = openRecord(keyPair.publicKey, read(this.file)) // null when it's the old key's, in a kept store
    this.last = mine
    this.next = mine?.next ?? null
    if (next) {
      if (!KEY.test(next) || next === this.me || this.old.some((o) => o.key === next)) throw new Error('--next: 64 hex digits of a new key, never this station’s own or one it replaced')
      if (this.next && this.next !== next && !replaceNext) throw new Error('--next: this station already named ' + this.next.slice(0, 8) + '. Phones that saw it will never follow another key. If it is lost, add --replace-next: only phones that join from now on will follow the new one')
      this.next = next
    }
  }

  /** What the list of stations says of this one from the next record on, or null: not listed. */
  setListing (listing) {
    const l = listing ? cleanListing(listing) : null
    if (listing && !l) throw new Error('there is nothing in the station’s name that a phone could show')
    const bytes = l ? encodeRecord(l).length : 0
    if (bytes > LISTING_MAX) throw new Error('the listing is ' + bytes + ' bytes, ' + LISTING_MAX + ' at most: shorten the line about the station or its tags')
    this.listing = l
  }

  /** The key this one took over from, or null. */
  get from () { return this.old.length ? this.old[this.old.length - 1].key : this.inherited }

  /**
   * This device is the station from now on, whichever was: its next record goes above [packed], the newest there is, and keeps what it says of the
   * keys before and after this one. For a station with more than one device (publisher.js).
   */
  lead (packed) {
    const r = packed && openRecord(this.keyPair.publicKey, packed)
    if (r && (!this.last || newer(r, this.last))) {
      this.last = r
      if (r.next) this.next = r.next
      if (r.from) this.inherited = r.from
    }
    this.yielded = false
    this.startedAt = this.now() / 1000
  }

  /**
   * Once, before the first record is signed: the DHT's copy of this station's record. If the data directory is new, the numbers go on from it
   * (a lower one would be ignored everywhere). If it's newer than the one last signed here, something else is signing with this key.
   */
  check (dht) {
    this.checked ??= (async () => {
      // 10 s at most: with no internet, phones on the same Wi-Fi still get the record from the hello.
      const r = await Promise.race([dht.mutableGet(this.keyPair.publicKey).catch(() => null), new Promise((resolve) => setTimeout(() => resolve(null), 10000))])
      const seen = r && openRecord(this.keyPair.publicKey, packRecord(this.keyPair.publicKey, r))
      if (!seen) return
      if (!this.last) {
        this.last = seen
        this.next ??= seen.next
        this.log('RECORD numbers go on from the DHT copy, ' + seen.seq)
      } else this._ahead(seen, 'the DHT')
    })()
    return this.checked
  }

  /**
   * A record of this station from a phone. True if it's newer than ours, so the caller must publish again (make): this station's own with a higher
   * number, or that phone won't take it, at most every 10 min; or, if another device signed it after this one started, that one, as it is.
   */
  heard (packed, from) {
    if (!this.last || packed?.key !== this.me || !(packed.seq >= this.last.seq)) return false
    const seen = openRecord(this.keyPair.publicKey, packed)
    if (!seen || !newer(seen, this.last)) return false
    const later = !!seen.chain && seen.chain.t0 > this.startedAt
    if (!later && Date.now() - (this.raisedAt ?? 0) < 600000) return false
    if (!this._ahead(seen, 'listener ' + from.slice(0, 8))) return false
    if (!later) { this.raisedAt = Date.now(); return true }
    if (!this.yielded) this.log('YIELDED another device is now this station, by the record it signed after this one started. This one goes on serving music, but signs no more records or beats. To take over again, restart it')
    this.yielded = true
    clearTimeout(this.beatTimer)
    return true
  }

  _ahead (seen, where) {
    const mine = this.last
    if (seen.seq < mine.seq || (seen.seq === mine.seq && b4a.equals(seen.value, mine.value))) return false
    this.last = seen
    this.log('RECORD-WARNING ' + where + ' has a record of this station that was not signed here: ' + JSON.stringify({ seq: seen.seq, ours: mine.seq, catalog: seen.catalog.slice(0, 8), next: seen.next?.slice(0, 8) ?? null }) +
      '. This data directory is an old copy, another device is running with this key, or someone has stolen it: docs/station-keys.md')
    return true
  }

  /**
   * The record for this catalog: the last one again if nothing changed and its heartbeat has time to run, else signed anew with the next number.
   * state 'off' with backAt (Unix s): a planned stop.
   */
  make ({ catalog, length, state = 'on', backAt = null }) {
    if (this.yielded) return this.last
    const body = { catalog, length, shards: 1, ...(this.next ? { next: this.next } : {}), ...(this.from ? { from: this.from } : {}), state, ...(backAt ? { backAt } : {}), ...(this.listing ? { list: this.listing } : {}) }
    if (this.last && this._stands(body)) return this.last
    // Before 26 Dec 2026 the number was the catalog's length, so with nothing to go on from, one more is above any record phones may hold.
    const seq = Math.max(length, this.last?.seq ?? length) + 1
    if (!Number.isSafeInteger(seq)) throw new Error('this key’s record numbers are used up, which only someone else with the key would do: move to the next key (docs/station-keys.md)')
    const chain = { a: b4a.toString(this._links(seq)[0], 'hex'), t0: Math.floor(this.now() / 1000), iv: this.beatS, n: BEATS }
    const value = encodeRecord({ ...body, chain })
    const packed = packRecord(this.keyPair.publicKey, { seq, value, signature: Persistent.signMutable(seq, value, this.keyPair) })
    this.last = openRecord(this.keyPair.publicKey, packed)
    write(this.file, packed)
    return this.last
  }

  /** Whether the last record says [body] and carries a heartbeat of this device's that isn't near its end. */
  _stands (body) {
    const { chain, ...had } = decodeRecord(this.last.value)
    const c = this.last.chain
    if (!c || c.iv !== this.beatS || JSON.stringify(had) !== JSON.stringify(body)) return false
    const age = this.now() / 1000 - c.t0
    return age > -60 && age < lifeS(c) && b4a.toString(this._links(this.last.seq)[0], 'hex') === c.a
  }

  /** This device's hash chain for record [seq]. */
  _links (seq) {
    if (this.links?.seq === seq) return this.links.h
    if (!fs.existsSync(this.seedFile)) fs.writeFileSync(this.seedFile, crypto.randomBytes(32), { mode: 0o600, flag: 'wx' })
    this.links = { seq, h: makeChain(fs.readFileSync(this.seedFile), this.keyPair.publicKey, seq) }
    return this.links.h
  }

  /**
   * Gives out the last record's beats through release(i, h), each on time ±10%, and calls renew() when a new chain is due. The one due now goes at
   * once, so phones know the station is back. Call it again after each record.
   */
  beats (release, renew) {
    clearTimeout(this.beatTimer)
    const c = this.last?.chain
    if (this.yielded || !c || this.last.state === 'off') return
    const h = this._links(this.last.seq)
    const next = (done) => {
      const cur = Math.max(done, Math.floor((this.now() / 1000 - c.t0) / c.iv)) // after a sleep, only the newest
      if (cur > done && cur <= c.n) release(cur, h[cur])
      const i = Math.max(0, cur) + 1
      const wait = (c.t0 + (i + (2 * Math.random() - 1) * JITTER) * c.iv) * 1000 - this.now()
      this.beatTimer = setTimeout(() => {
        if (this.now() / 1000 - c.t0 >= lifeS(c)) return renew()
        release(i, h[i])
        next(i)
      }, Math.max(0, wait))
    }
    next(0)
  }

  close () { clearTimeout(this.beatTimer) }

  /** Puts the old keys' records back on the DHT (it forgets them after 48 h), so an old QR code still leads here. */
  async keepOld (dht) {
    for (const p of this.old) {
      const r = open(p)
      await dht.mutablePut({ publicKey: b4a.from(p.key, 'hex') }, r.value, { seq: r.seq, signMutable: () => r.signature }).catch(() => {})
    }
  }
}
