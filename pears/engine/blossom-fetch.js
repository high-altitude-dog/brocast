// The phone side of Blossom (handoff-73 §9, blossom-design.md §5, station-config.md §3 and §5): when listeners and the station can't bring a
// block in time, fetch the chunk holding it from one of the station's Blossom servers over HTTPS, and put its blocks into the set's own
// Hypercore. Nothing is trusted from the server: chunk 0's SHA-256 must be the signed catalog's `blossom.m`, every other chunk's the hash
// chunk 0 lists, and Hypercore then checks every block against the station's signature, as it does for a block from a peer.
//
// When (decided 29 Nov, feedback.md): after `stall` s (15 s ±30%) with no progress on a block needed within `hedge window` s (120 s), or
// `cold start` s (30 s) with no peer at all; the three numbers come from the edition's blossom.policy. Thinned to k / N per round so a
// swarm of N phones sends about k GETs per chunk, never the whole swarm. The listener's own settings always win: Privacy mode and
// "Use Blossom servers" off mean no request at all, and the metered allowance stops it.
//
// One chunk per round, one request at a time. fetch is injected (the worklet's goes through the app's HTTPS client, PearsEngine.kt);
// server URLs only ever come from the signed edition. Our own module: the Pears and Holepunch code is used as it is.
import { readPolicy, mayFetch, fetchBlob, ServerHealth, jitter, BlossomError } from './blossom.js'
import { openFirst, applyWebmChunk, applyBundle, chunkOf } from './blobs.js'
import { hostOf } from './nostr.js'

export const CHUNK_GUESS_BYTES = 45 * 4 * 20000 // before a chunk's size is known: the longest chunk (180 s) at 160 kb/s
export const CHUNK_TIMEOUT_MS = 60000 // a 2.9 MB chunk on a slow mobile link
const HEX64 = /^[0-9a-f]{64}$/

const urlOf = (s) => (typeof s === 'string' ? s : s && typeof s.u === 'string' ? s.u : null)
const https = (u) => typeof u === 'string' && /^https:\/\/[^/\s?#@]+(\/[^\s?#]*)?$/i.test(u)
const safeHost = (u) => { try { return hostOf(u) } catch { return null } }

/** The edition's Blossom servers as URLs, in its order (plain URLs or { u, w, f } profiles); anything not https is dropped as null. */
export function serverUrls (edition) {
  const list = edition?.blossom?.servers
  return Array.isArray(list) ? list.map((s) => { const u = urlOf(s); return https(u) ? u.replace(/\/+$/, '') : null }) : []
}

/** What the station offers for [item]: { m, servers } (servers = blossom.servers ∩ item.blossom.on), or null if nothing usable. */
export function offerOf (edition, item) {
  const b = item?.blossom
  if (!edition?.blossom?.free || !b || typeof b.m !== 'string' || !HEX64.test(b.m) || !Array.isArray(b.on)) return null
  const all = serverUrls(edition)
  const servers = [...new Set(b.on.filter((i) => Number.isInteger(i) && i >= 0 && i < all.length).map((i) => all[i]).filter(Boolean))]
  return servers.length ? { m: b.m, servers } : null
}

/** What the station page shows (h73 §9): free, licence, attribution, the servers' hosts, how many sets are offered. */
export function blossomInfo (edition) {
  const b = edition?.blossom
  if (!b || !b.free) return { free: false, licence: null, attribution: null, servers: [], offered: 0 }
  const hosts = serverUrls(edition).filter(Boolean).map(safeHost).filter(Boolean)
  return {
    free: true,
    licence: typeof b.licence === 'string' ? b.licence.slice(0, 64) : null,
    attribution: typeof b.attribution === 'string' ? b.attribution.slice(0, 200) : null,
    servers: hosts,
    offered: (edition.items || []).filter((it) => offerOf(edition, it)).length
  }
}

export class BlossomFetcher {
  /**
   * fetch: (url, opts) => Response-like ({ ok, status, headers.get, arrayBuffer }); phoneKey: this phone's public key (spreads phones over
   * servers); now (ms) and rnd for tests; log: (line) => void.
   */
  constructor ({ fetch, phoneKey, now = () => Date.now(), rnd = Math.random, log = () => {} }) {
    this.f = fetch
    this.phoneKey = phoneKey
    this.now = now
    this.rnd = rnd
    this.log = log
    this.health = new ServerHealth(now)
    this.ph = { privacy: false, blossomOff: false, meteredLeftBytes: null }
    this.ed = null
    this.policy = readPolicy(null)
    this.maps = new Map() // chunk 0 hash -> the set's chunk map (openFirst)
    this.broken = new Set() // chunk 0 hashes whose content the set's core refused: the station's push is wrong, so don't ask again
    this.busy = false
    this.bytes = 0
    this.blocks = 0
    this.fetches = 0
    this.active = null // { host, id, k, since } while a request runs
    this.last = null // { host, id, k, bytes, ms, at } the last chunk that arrived
    this.lastError = null // { host, why, at }
    this.why = 'no edition'
  }

  /** A new signed edition: its servers, offers and policy. */
  edition (ed) {
    this.ed = ed
    this.policy = readPolicy(ed)
  }

  /** The listener's own settings: { privacy, blossomOff, meteredLeftBytes (null = not metered / no cap) }. */
  phone (p) { Object.assign(this.ph, p) }

  offer (item) { return offerOf(this.ed, item) }

  /** The status the app shows: Blossom on or off and why, bytes and blocks so far, the server sending now, the last chunk. */
  status () {
    const info = blossomInfo(this.ed)
    return {
      enabled: !this.ph.privacy && !this.ph.blossomOff,
      why: this.ph.privacy ? 'privacy' : this.ph.blossomOff ? 'off' : this.why,
      station: info,
      bytes: this.bytes,
      blocks: this.blocks,
      fetches: this.fetches,
      active: this.active ? { ...this.active, forMs: this.now() - this.active.since } : null,
      last: this.last,
      lastError: this.lastError
    }
  }

  /**
   * One round (every ROUND_S ±30% in the worklet). [cands]: sets that need a block, most urgent first:
   *   { id, item (the edition's item), core, need (block index not held), secondsAhead (null if not due soon), stalledS, vis? (core) }.
   * ctx: { peers (connections now), noPeerS (s since the last one), N (listener estimate) }.
   * Fetches at most one chunk. Returns { go: false, why } or { go: true, id, k, from, count, host, bytes, ms, visual, applied } once applied.
   */
  async round (cands, { peers = 0, noPeerS = 0, N = 1 } = {}) {
    if (this.busy) return { go: false, why: 'busy' }
    const pol = { ...this.policy, hedge: [this.policy.hedge[0], jitter(this.policy.hedge[1], this.rnd), this.policy.hedge[2]] } // the stall gets ±30%
    let why = this.ed ? 'nothing needed' : 'no edition'
    for (const c of cands) {
      const offer = this.offer(c.item)
      if (!offer) { why = 'set not on Blossom'; continue }
      if (this.broken.has(offer.m)) { why = 'set refused before'; continue }
      const servers = offer.servers.filter((s) => this.health.usable(s))
      if (!servers.length) { why = 'servers backing off'; continue }
      const d = mayFetch({
        phone: this.ph, edition: this.ed, N, chunkBytes: CHUNK_GUESS_BYTES, rnd: this.rnd, policy: pol,
        need: { secondsAhead: c.secondsAhead ?? Infinity, stalledS: c.stalledS ?? 0, peers, noPeerS }
      })
      if (!d.go) { why = d.why; if (d.why === 'privacy' || d.why === 'off' || d.why === 'allowance' || d.why === 'not on blossom') break; continue }
      this.why = d.why
      return this.#get(c, offer, servers, d.why)
    }
    this.why = why
    return { go: false, why }
  }

  async #get (c, offer, servers, reason) {
    this.busy = true
    const t0 = this.now()
    let map = this.maps.get(offer.m)
    const k = map ? chunkOf(map, c.need) : 0
    const sha = map ? Buffer.from(map.hashes[k]).toString('hex') : offer.m
    this.active = { host: null, id: c.id, k, since: t0 }
    try {
      let got
      try {
        got = await fetchBlob(this.#fetchTracked(), servers, sha, { phoneKey: this.phoneKey, index: k, health: this.health, timeoutMs: CHUNK_TIMEOUT_MS })
      } catch (e) {
        const why = e instanceof BlossomError ? String(e.status) : String(e?.message || e)
        this.lastError = { host: e?.message?.split(':')[0] || null, why, at: this.now() }
        return { go: false, why: 'fetch failed: ' + why, reason }
      }
      const host = safeHost(got.server)
      this.bytes += got.bytes.length
      if (this.ph.meteredLeftBytes != null) this.ph.meteredLeftBytes = Math.max(0, this.ph.meteredLeftBytes - got.bytes.length)
      if (!map) {
        try { map = openFirst(got.bytes, offer.m) } catch (e) { this.broken.add(offer.m); this.lastError = { host, why: 'chunk 0: ' + e.message, at: this.now() }; return { go: false, why: 'chunk 0 refused: ' + e.message } }
        this.maps.set(offer.m, map)
      }
      const r = await applyWebmChunk(c.core, map, k, got.bytes)
      if (!r.ok) { this.broken.add(offer.m); this.lastError = { host, why: r.why, at: this.now() }; return { go: false, why: 'refused: ' + r.why, applied: r.applied } }
      let visual = false
      if (k === 0 && c.vis && map.extras?.v) visual = (await applyBundle(c.vis, map.extras.v)).ok
      const ms = this.now() - t0
      this.blocks += map.counts[k]
      this.fetches++
      this.last = { host, id: c.id, k, bytes: got.bytes.length, ms, at: this.now() }
      this.log('blossom ' + reason + ': ' + c.id + ' chunk ' + k + ' (' + map.counts[k] + ' blocks, ' + got.bytes.length + ' B) from ' + host + ' in ' + ms + ' ms')
      return { go: true, id: c.id, k, from: map.offsets[k], count: map.counts[k], host, bytes: got.bytes.length, ms, visual, applied: r.applied, reason }
    } finally {
      this.busy = false
      this.active = null
    }
  }

  /** fetch, with the server being asked shown in active.host. */
  #fetchTracked () {
    return (url, opts) => { if (this.active) this.active.host = safeHost(url); return this.f(url, opts) }
  }
}
