// The station side of Blossom: the four buttons (Push, Check servers, Push again, Remove), never automatic (user, 28 Nov).
// blossom-design.md §2 (catalog fields), §4 (buttons, one push), §9 (failures); blossom-protocol.md §4 (push order, bandwidth,
// verification); station-config.md (settings A–F, the edition `policy`); handoff-73 §8 (screens, error kinds).
//
// station.js makes one with createStationBlossom({...}) and spreads editionFields({ items, photos }) into every edition. This module
// never writes the catalog: after each operation that changed what phones may use, it calls publish() and station.js appends the
// edition as it does today. No timers push or re-push: the only timers are the waits inside a running operation (back-off, the
// HEAD schedule, the upload pace), and Stop cancels them. The "check reminder" is only a date in status().
//
// Keys: the Nostr secret is derived in memory from the station's Ed25519 seed (= mesh.keyPair.secretKey[0..32], NOT the seed file:
// mesh.js hashes that with 'brocast/swarm') and lives only inside the signer. Nothing here writes or logs a secret.
// Servers come only from the station's config file (kept out of the repo). The state file (hashes, server statuses, photo proofs,
// no secrets) lives beside the catalog in the station's --dir.
import fs from 'node:fs'
import crypto from 'node:crypto'
import { EventEmitter } from 'node:events'
import * as nostr from '../engine/nostr.js'
import * as blobs from '../engine/blobs.js'
import * as blossom from '../engine/blossom.js'

export const DEFAULTS = Object.freeze({
  free: false, // D: "Audio is freely distributable", off until ticked
  licence: '', // D: SPDX id, required when free
  attribution: '',
  publish: [], // D: the per-set "Publish to Blossom" checkbox, as set ids (or core keys); none ticked by default (user: only freely distributable audio)
  servers: [], // C: [{ url, on, weight 1–5, plan free|paid }], empty: the publisher adds them
  serversPerSet: 2, // C
  visuals: true, // D
  photos: false, // never (user, 11 Dec): artist photos stay off Blossom whatever is ticked; their licence isn't the audio's. Fixed, not a setting
  chunkSeconds: [32, 180], // D (advanced)
  uploadMbps: 32, // E: 4 MB/s until the station measures its uplink; then half of it (decided 29 Nov)
  parallelPerServer: 2, // E
  mirror: false, // E: off until server-to-server copy is tested (decided 29 Nov)
  remindDays: 30, // E: Monthly (decided 29 Nov). 0 = off
  costs: { station: 'billed', stationPricePerGB: null, blossom: 'free', blossomPricePerGB: null, order: 'auto', mobileFirst: false }, // A
  use: 'normal', // B: low k=1, normal k=3, high k=5
  phone: { hedgeWindowS: 120, stallS: 15, coldStartS: 30 }, // F: h74 proposes 30 s / 4 s / 10 min. Open
  serverProfiles: false // blossom-protocol §2/§5.3 (proposal): servers as { u, w, f } objects instead of plain URLs
})

const K_OF = { low: 1, normal: 3, high: 5 }
const JPEG = 'image/jpeg'
const RECHECK_AFTER_REMOVE_MS = 10 * 60e3
const SERVER_STOPPERS = new Set(['wants-payment', 'refused', 'unreachable'])

const shaHex = (b) => crypto.createHash('sha256').update(b).digest('hex')
const hostOf = (u) => { try { return new URL(u).hostname } catch { return String(u) } }
const nowIso = () => new Date().toISOString()
const num = (v, def, lo, hi) => { const n = Number(v); return v !== null && v !== '' && Number.isFinite(n) ? Math.min(hi, Math.max(lo, n)) : def }

class Stopped extends Error { constructor () { super('stopped'); this.stopped = true } }

function anySignal (signals) {
  if (typeof AbortSignal.any === 'function') return AbortSignal.any(signals)
  const c = new AbortController()
  for (const s of signals) {
    if (s.aborted) { c.abort(s.reason); break }
    s.addEventListener('abort', () => c.abort(s.reason), { once: true })
  }
  return c.signal
}

/** Every promise settled (so no straggler touches state after an operation ends), then the first rejection rethrown. */
async function settle (promises) {
  const r = await Promise.allSettled(promises)
  const bad = r.find((x) => x.status === 'rejected')
  if (bad) throw bad.reason
}

/** fn over list with at most n running at once. */
function pool (list, n, fn) {
  let i = 0
  const run = async () => { while (i < list.length) await fn(list[i++]) }
  return settle(Array.from({ length: Math.min(n, list.length) }, run))
}

// ---- config ----

/** The config file (JSON). Keys starting with "_" are notes and ignored. */
export function loadConfig (file) {
  return normaliseConfig(JSON.parse(fs.readFileSync(file, 'utf8')))
}

export function normaliseConfig (raw = {}) {
  const r = Object.fromEntries(Object.entries(raw || {}).filter(([k]) => !k.startsWith('_')))
  const d = DEFAULTS
  const cs = Array.isArray(r.chunkSeconds) ? r.chunkSeconds : d.chunkSeconds
  const c = r.costs || {}
  const p = r.phone || {}
  const price = (v) => (v == null || v === '' ? null : num(v, null, 0, 1e6))
  return {
    free: r.free === true,
    licence: typeof r.licence === 'string' ? r.licence.trim() : '',
    attribution: typeof r.attribution === 'string' ? r.attribution.trim() : '',
    publish: [...new Set((Array.isArray(r.publish) ? r.publish : []).filter((x) => typeof x === 'string' && x.trim()).map((x) => x.trim()))],
    servers: (Array.isArray(r.servers) ? r.servers : [])
      .map((s) => (typeof s === 'string' ? { url: s } : s))
      .filter((s) => s && typeof s.url === 'string' && s.url.trim())
      .map((s) => ({ url: s.url.trim().replace(/\/+$/, ''), on: s.on !== false, weight: Math.round(num(s.weight, 3, 1, 5)), plan: s.plan === 'paid' ? 'paid' : 'free' })),
    serversPerSet: Math.round(num(r.serversPerSet, d.serversPerSet, 1, 16)),
    visuals: r.visuals !== false,
    photos: false, // fixed off (user, 11 Dec): a config file's `photos` is ignored
    chunkSeconds: [num(cs[0], d.chunkSeconds[0], 8, 600), num(cs[1], d.chunkSeconds[1], 8, 600)],
    uploadMbps: r.uploadMbps === 0 ? 0 : num(r.uploadMbps, d.uploadMbps, 0.1, 100000), // 0 = no cap
    parallelPerServer: Math.round(num(r.parallelPerServer, d.parallelPerServer, 1, 4)),
    mirror: r.mirror === true,
    remindDays: num(r.remindDays, d.remindDays, 0, 3650),
    costs: {
      station: c.station === 'flat' ? 'flat' : 'billed',
      stationPricePerGB: price(c.stationPricePerGB),
      blossom: c.blossom === 'paid' ? 'paid' : 'free',
      blossomPricePerGB: price(c.blossomPricePerGB),
      order: ['auto', 'station-first', 'blossom-first'].includes(c.order) ? c.order : 'auto',
      mobileFirst: c.mobileFirst === true
    },
    use: K_OF[r.use] ? r.use : d.use,
    phone: {
      hedgeWindowS: num(p.hedgeWindowS, d.phone.hedgeWindowS, 1, 3600),
      stallS: num(p.stallS, d.phone.stallS, 1, 3600),
      coldStartS: num(p.coldStartS, d.phone.coldStartS, 1, 86400)
    },
    serverProfiles: r.serverProfiles === true
  }
}

/** What stops a push (blocking) and what the screen should say anyway (warnings). */
export function validateConfig (cfg) {
  const blocking = []
  const warnings = []
  if (!cfg.free) blocking.push('the audio is not marked freely distributable')
  if (!cfg.licence) blocking.push('no licence chosen')
  if (!cfg.publish.length) blocking.push('no set ticked for Blossom')
  const seen = new Set()
  for (const s of cfg.servers) {
    let u = null
    try { u = new URL(s.url) } catch {}
    if (!u || u.protocol !== 'https:') blocking.push('not an https server address: ' + s.url)
    else if (seen.has(s.url)) blocking.push('server listed twice: ' + s.url)
    seen.add(s.url)
  }
  const on = cfg.servers.filter((s) => s.on)
  if (!on.length) blocking.push('no server switched on')
  else if (on.length < cfg.serversPerSet) warnings.push(`${on.length} server(s) on but ${cfg.serversPerSet} needed per set: no set can be offered to phones`)
  if (cfg.chunkSeconds[0] > cfg.chunkSeconds[1]) blocking.push('chunk length: the minimum is above the maximum')
  if (cfg.free && !cfg.attribution) warnings.push('no attribution line')
  return { ok: blocking.length === 0, blocking, warnings }
}

/**
 * The edition's blossom.policy (station-config §3): cost classes (lower = asked first, equal = station first), k, mobileFirst and
 * hedge = [hedge window s, stall s, cold start s] (our reading of [120, 15, 30]; the ±30% jitter stays a phone constant).
 * engine/blossom.js readPolicy clamps both classes to 2–3, so Blossom first is always { station: 3, blossom: 2 } (only the order is used).
 */
export function policyOf (cfg) {
  const c = cfg.costs
  const station = c.station === 'flat' ? 2 : 3
  let blossomFirst
  if (c.order === 'station-first') blossomFirst = false
  else if (c.order === 'blossom-first') blossomFirst = true
  else if (c.blossom === 'free') blossomFirst = station === 3 // flat + free → station first; billed + free → Blossom first
  else blossomFirst = c.stationPricePerGB != null && c.blossomPricePerGB != null && c.blossomPricePerGB < c.stationPricePerGB // paid, no comparable price: station first
  return {
    ...(blossomFirst ? { station: 3, blossom: 2 } : { station, blossom: 3 }),
    k: K_OF[cfg.use],
    mobileFirst: c.mobileFirst,
    hedge: [cfg.phone.hedgeWindowS, cfg.phone.stallS, cfg.phone.coldStartS]
  }
}

/** The h73 error kind for a failed request. */
function kindOf (e, type) {
  const s = e?.status
  const reason = e?.reason || ''
  if (s === 402) return 'wants-payment'
  if (s === 413) return 'full'
  if (s === 415) return type === JPEG ? 'refuses-photos' : 'refuses-audio'
  if (s === 429 || s === 503) return 'rate-limited'
  if (s === 409 || (s === 400 && /already|exists/i.test(reason))) return 'present'
  if (s === 'descriptor' || s === 'not-public') return 'not-public'
  if (typeof s === 'number' && s >= 400 && s < 500) return 'refused' // 401/403 and other refusals; the reason goes to the screen
  return 'unreachable' // network errors, timeouts, 5xx
}

const WORDS = {
  'wants-payment': 'wants payment',
  'refuses-audio': 'refuses audio',
  'refuses-photos': 'refuses photos',
  'rate-limited': 'rate-limited',
  unreachable: 'unreachable',
  full: 'full',
  refused: 'refused',
  'not-public': 'not public'
}

// ---- the module ----

export class StationBlossom extends EventEmitter {
  #signer
  #store
  #catalog
  #fetch
  #publish
  #log
  #configFile
  #stateFile
  #cfg
  #state
  #busy = null
  #ctl = null
  #stopping = false
  #current = null
  #paceNext = 0
  #styles = new Map() // "<host> <endpoint>" → 'url' | 'std', what each server's auth accepted (engine/blossom.js authed); kept in the state file

  /**
   * keyPair: the station's Ed25519 key pair (mesh.keyPair), or seed: its 32-byte Ed25519 seed. store: the Corestore (namespace) holding
   * the sets, visuals and photos. catalog: () => ({ items, photos, blockSeconds }), the undecorated items as station.js builds them.
   * config: an object, or configFile: the JSON path. stateFile: where push results are kept. fetch: Node's fetch (bare-fetch in the
   * worklet). publish: async () => void, called after an operation changed what phones may use. log: (line) => void.
   */
  constructor ({ keyPair, seed, store, catalog, config, configFile, stateFile, fetch, publish, log } = {}) {
    super()
    for (const [f, m] of [['stationSigner', nostr], ['publishCoreWebm', blobs], ['bundleCore', blobs], ['photoProof', blobs], ['upload', blossom], ['headBlob', blossom], ['remove', blossom]]) {
      if (typeof m[f] !== 'function') throw new Error('blossom: engine export missing: ' + f)
    }
    if (!store || typeof store.get !== 'function') throw new Error('blossom: need the station corestore')
    if (typeof catalog !== 'function') throw new Error('blossom: need catalog() => ({ items, photos, blockSeconds })')
    if (typeof fetch !== 'function') throw new Error('blossom: need fetch')
    const edSeed = seed ?? keyPair?.secretKey?.subarray(0, 32)
    if (!edSeed || edSeed.length !== 32) throw new Error('blossom: need the station key pair or its 32-byte Ed25519 seed')
    this.#signer = nostr.stationSigner(Buffer.from(edSeed))
    if (keyPair && !Buffer.from(keyPair.publicKey).equals(Buffer.from(this.#signer.edPub))) {
      throw new Error('blossom: the seed does not give the station key (pass mesh.keyPair, not the seed file)')
    }
    this.#store = store
    this.#catalog = catalog
    this.#fetch = fetch
    this.#publish = publish
    this.#log = log || (() => {})
    this.#configFile = configFile || null
    this.#cfg = config ? normaliseConfig(config) : configFile ? loadConfig(configFile) : normaliseConfig({})
    this.#stateFile = stateFile || null
    this.#state = this.#loadState()
    for (const [k, v] of Object.entries(this.#state.authStyles || {})) this.#styles.set(k, v)
  }

  get npub () { return this.#signer.npub }

  /** Re-read the config file (after the station manager saved it). Refused while an operation runs. */
  reload (config) {
    if (this.#busy) return { ok: false, why: 'busy: ' + this.#busy.op }
    this.#cfg = config ? normaliseConfig(config) : this.#configFile ? loadConfig(this.#configFile) : this.#cfg
    return { ok: true, ...validateConfig(this.#cfg) }
  }

  // ---- catalog fields ----

  /**
   * The fields to spread into a new edition: { items, photos?, blossom? }, items and photos carrying blossom = { m, on } and
   * { sha256, proof } only where at least serversPerSet servers verified every blob. Without free + a licence: no blossom at all.
   */
  editionFields ({ items = [], photos = [] } = {}) {
    const strip = (x) => { if (!x || !('blossom' in x)) return x; const { blossom: _, ...rest } = x; return rest }
    const out = { items: items.map(strip), ...(photos.length ? { photos: photos.map(strip) } : {}) }
    const cfg = this.#cfg
    if (!cfg.free || !cfg.licence) return out
    const L = this.#listing(items, photos)
    const idx = (hs) => hs.map((u) => L.servers.indexOf(u))
    out.items = out.items.map((it) => (L.sets.has(it.core) ? { ...it, blossom: { m: L.sets.get(it.core).m, on: idx(L.sets.get(it.core).on) } } : it))
    if (out.photos) out.photos = out.photos.map((p) => (L.photos.has(p.core) ? { ...p, blossom: L.photos.get(p.core) } : p))
    const srvState = this.#state.servers
    out.blossom = {
      v: 1,
      free: true,
      licence: cfg.licence,
      ...(cfg.attribution ? { attribution: cfg.attribution } : {}),
      nostr: this.#signer.catalogLink(),
      servers: cfg.serverProfiles
        ? L.servers.map((u) => ({ u, w: cfg.servers.find((s) => s.url === u).weight, f: srvState[u]?.f ?? [] }))
        : L.servers,
      policy: policyOf(cfg)
    }
    return out
  }

  /** Which sets and photos phones may fetch, and from which (switched-on) servers, in config order. */
  #listing (items, photos) {
    const cfg = this.#cfg
    const urls = cfg.servers.filter((s) => s.on).map((s) => s.url)
    const used = new Set()
    const sets = new Map()
    for (const it of items) {
      const e = this.#state.sets[it.core]
      if (!e || e.removed || !this.#ticked(it) || this.#stale(it, e)) continue
      const on = this.#holders(e.blobs, urls)
      if (on.length >= cfg.serversPerSet) { sets.set(it.core, { m: e.m, on }); on.forEach((u) => used.add(u)) }
    }
    const ph = new Map()
    for (const p of cfg.photos && cfg.publish.length ? photos : []) {
      const e = this.#state.photos[p.core]
      if (!e || e.removed) continue
      const on = this.#holders([e.sha256], urls)
      if (on.length >= cfg.serversPerSet) { ph.set(p.core, { sha256: e.sha256, proof: e.proof }); on.forEach((u) => used.add(u)) }
    }
    return { servers: urls.filter((u) => used.has(u)), sets, photos: ph }
  }

  /** The set's own "Publish to Blossom" checkbox (by id or core key). Unticked: never pushed, and no longer offered to phones. */
  #ticked (it) { return this.#cfg.publish.includes(it.id) || this.#cfg.publish.includes(it.core) }

  #holders (shas, urls) { return urls.filter((u) => shas.every((s) => this.#state.blobs[s]?.[u] === 'ok')) }

  /** A pushed set whose visual changed since (a new render or beat fix): its chunk 0 is out of date until pushed again. */
  #stale (item, e) { return this.#cfg.visuals && (e.visual ?? null) !== (item.visual?.core ?? null) }

  // ---- the buttons ----

  /** Push to Blossom (photos never, user 11 Dec: the photo code below stays only for a state file from before): each set's chunks 1…n and chunk 0 last, to every switched-on server. sets: ids or core keys. */
  push ({ sets } = {}) { return this.#start('push', () => this.#push({ sets, again: false })) }

  /** Push again: only the blobs the last check (or push) found missing. */
  pushAgain ({ sets } = {}) {
    if (!this.#state.lastCheck && !this.#state.lastPush) return Promise.resolve({ ok: false, why: 'check servers first' })
    return this.#start('pushAgain', () => this.#push({ sets, again: true }))
  }

  /** Check servers: a no-auth HEAD for every blob of every pushed set and photo on every switched-on server. Nothing is uploaded. */
  check ({ sets } = {}) { return this.#start('check', () => this.#checkServers({ sets })) }

  /** Remove from Blossom: DELETE every blob (chunk 0 first), then a new edition without them. No sets = everything, photos too. */
  remove ({ sets } = {}) { return this.#start('remove', () => this.#remove({ sets })) }

  /** Stop the running operation. Safe at any point: a set is listed only once every blob verified, and chunk 0 goes last. */
  stop () {
    if (!this.#busy) return Promise.resolve({ ok: true, idle: true })
    this.#stopping = true
    this.#ctl?.abort()
    return this.#current
  }

  #start (op, fn) {
    if (this.#busy) return Promise.resolve({ ok: false, why: 'busy: ' + this.#busy.op })
    this.#current = this.#run(op, fn)
    return this.#current
  }

  async #run (op, fn) {
    this.#ctl = new AbortController()
    this.#stopping = false
    this.#busy = { op, startedAt: nowIso(), done: 0, total: 0, bytesSent: 0, sets: {} }
    const before = this.#snapshot()
    this.#log(`BLOSSOM ${op} started`)
    let res
    try {
      res = await fn()
    } catch (e) {
      res = e?.stopped ? { ok: false, stopped: true } : { ok: false, why: e?.message || String(e) }
    }
    const summary = { done: this.#busy.done, total: this.#busy.total, bytesSent: this.#busy.bytesSent }
    this.#saveState()
    this.#busy = null
    this.#ctl = null
    this.#stopping = false
    if (this.#snapshot() !== before && this.#publish) {
      try { await this.#publish(); res.published = true } catch (e) { res.publishError = e?.message || String(e); this.#log('BLOSSOM publish failed: ' + res.publishError) }
    }
    res = { op, ...summary, ...res }
    this.#log('BLOSSOM ' + op + ' ' + (res.stopped ? 'stopped' : res.ok ? 'done' : 'failed: ' + res.why) + ` (${summary.done}/${summary.total})`)
    this.emit('done', res)
    return res
  }

  #snapshot () {
    try { const { items = [], photos = [] } = this.#catalog() || {}; return JSON.stringify(this.editionFields({ items, photos })) } catch { return '' }
  }

  // ---- push ----

  async #push ({ sets, again }) {
    const cfg = this.#cfg
    const v = validateConfig(cfg)
    if (!v.ok) return { ok: false, why: v.blocking.join('; ') }
    const cat = this.#catalog() || {}
    const bs = cat.blockSeconds
    if (!(bs > 0)) return { ok: false, why: 'no block length in the catalog' }
    const urls = cfg.servers.filter((s) => s.on).map((s) => s.url)
    const rt = new Map(urls.map((u) => [u, { skip: null, skipAudio: null, skipPhotos: null, fails: 0 }]))
    for (const u of urls) { const s = this.#srv(u); delete s.last }
    const { min, max } = this.#chunkBlocks(bs)
    let items = this.#pick(cat.items || [], sets).filter((it) => this.#ticked(it)) // only sets whose own box is ticked
    let photos = cfg.photos && !sets && items.length ? (cat.photos || []) : []
    if (again) { // only what a check or push left missing (a set that changed since is pushed in full)
      const gap = (shas) => urls.some((u) => shas.some((s) => this.#state.blobs[s]?.[u] !== 'ok'))
      items = items.filter((it) => { const e = this.#state.sets[it.core]; return !e || e.removed || this.#stale(it, e) || gap(e.blobs) })
      photos = photos.filter((p) => { const e = this.#state.photos[p.core]; return !e || e.removed || gap([e.sha256]) })
    }

    // Totals up front (chunk counts from the plan; cheap): progress counts blob × server pairs.
    const plans = []
    for (const it of items) {
      const core = await this.#open(it.core)
      try {
        if (!core.length) { this.#log('BLOSSOM skipped ' + it.id + ': its core is empty here'); continue }
        const n = typeof blobs.chunkPlan === 'function' ? blobs.chunkPlan(core.length, await core.treeHash(), min, max).length : Math.ceil(core.length / ((min + max) / 2))
        plans.push({ it, n })
      } finally { await core.close() }
      this.#guard()
    }
    this.#busy.total = (photos.length + plans.reduce((a, p) => a + p.n, 0)) * urls.length

    // 1. Photos (independent, tiny).
    if (photos.length) {
      const list = []
      for (const p of photos) {
        const core = await this.#open(p.core)
        try {
          const jpeg = Buffer.from(await core.get(0))
          const proof = Buffer.from(await blobs.photoProof(core)).toString('base64')
          const sha = shaHex(jpeg)
          this.#state.photos[p.core] = { f: p.f, sha256: sha, size: jpeg.length, proof }
          list.push({ sha, size: jpeg.length, buf: jpeg, type: JPEG, what: 'photo ' + (p.f || p.core.slice(0, 8)) })
        } finally { await core.close() }
      }
      await settle(urls.map((u) => pool(again ? list.filter((b) => this.#state.blobs[b.sha]?.[u] !== 'ok') : list, cfg.parallelPerServer, async (b) => {
        const r = rt.get(u)
        if (r.skip || r.skipPhotos) return this.#skipped(u, b, r.skip || r.skipPhotos)
        await this.#putOne(u, b, r)
      })))
      if (again) this.#busy.done = Math.max(this.#busy.done, photos.length * urls.length) // the filtered-out pairs were already there
      this.#saveState()
    }

    // 2. Each set: chunks 1…n, then chunk 0, per server; a set is offered only once every blob verified (editionFields).
    for (const { it, n } of plans) {
      this.#guard()
      const doneBefore = this.#busy.done
      await this.#pushSet(it, urls, rt, again, bs, min, max)
      this.#busy.done = Math.max(this.#busy.done, doneBefore + n * urls.length)
      this.#saveState()
    }
    this.#state.lastPush = nowIso()
    const skipped = [...rt].filter(([, r]) => r.skip || r.skipAudio || r.skipPhotos).map(([u, r]) => ({ server: hostOf(u), error: r.skip || r.skipAudio || r.skipPhotos }))
    return { ok: true, sets: items.length, photos: photos.length, skipped }
  }

  async #pushSet (it, urls, rt, again, bs, min, max) {
    const cfg = this.#cfg
    const core = await this.#open(it.core)
    let chunks, visual
    try {
      visual = cfg.visuals && it.visual?.core ? it.visual.core : null
      let extras = []
      if (visual) {
        const vc = await this.#open(visual)
        try { extras = [{ name: 'v', data: await blobs.bundleCore(vc) }] } finally { await vc.close() }
      }
      const pub = await blobs.publishCoreWebm(core, bs, { min, max, extras })
      chunks = pub.chunks.map((ch) => ({ sha: shaHex(ch.bytes), size: ch.bytes.length, buf: ch.bytes, type: blobs.TYPE || 'video/webm', k: ch.k, set: it.id, what: `set ${it.id} chunk ${ch.k}` }))
    } finally { await core.close() }
    const prev = this.#state.sets[it.core]
    const fresh = !prev || prev.m !== chunks[0].sha
    this.#state.sets[it.core] = { id: it.id, m: chunks[0].sha, blobs: chunks.map((c) => c.sha), sizes: chunks.map((c) => c.size), visual, pushedAt: nowIso() }
    this.#busy.sets[it.id] = { chunks: chunks.length, servers: urls.length, perServer: {} }
    const rest = chunks.slice(1)
    const first = chunks[0]
    await settle(urls.map(async (u) => {
      const r = rt.get(u)
      const todo = (b) => fresh || !again || this.#state.blobs[b.sha]?.[u] !== 'ok'
      let failed = false
      await pool(rest.filter(todo), cfg.parallelPerServer, async (b) => {
        if (failed || r.skip || r.skipAudio) return this.#skipped(u, b, r.skip || r.skipAudio || 'skipped')
        const ok = await this.#putOne(u, b, r)
        if (!ok) failed = true // the set can't be complete here: stop spending upload on it
      })
      const allIn = rest.every((b) => this.#state.blobs[b.sha]?.[u] === 'ok')
      if (!todo(first)) return
      if (!allIn || r.skip || r.skipAudio) return this.#skipped(u, first, r.skip || r.skipAudio || 'skipped')
      await this.#putOne(u, first, r) // chunk 0 last: the set is reachable only once everything else is there
    }))
  }

  /** One blob to one server: dedupe by HEAD, upload (paced), verify by no-auth HEAD; back off when rate-limited. True = verified. */
  async #putOne (u, b, r) {
    this.#guard()
    if (await this.#present(u, b, [0])) return this.#mark(u, b, 'ok', { deduped: true })
    const srv = this.#srv(u)
    for (let attempt = 0; ; attempt++) {
      await this.#pace(b.size)
      try {
        // engine/blossom.js: BUD-13 then BUD-02, base64url then standard base64, a timeout is "maybe stored" (HEAD first), and it
        // counts only once a no-auth HEAD at 0, 2, 5, 15 s finds it. Our sleep, so Stop cancels those waits too.
        const res = await blossom.upload(this.#f, u, this.#signer, b.buf, { type: b.type, styles: this.#styles, sleep: (ms) => this.#sleep(ms) })
        if (/^BUD-13/.test(res?.via || '')) this.#flag(srv, 'bud13')
        if (res?.authStyle === 'std') this.#flag(srv, 'b64std')
        if (this.#busy && !res?.present) this.#busy.bytesSent += b.size
        r.fails = 0
        return this.#mark(u, b, 'ok', res?.present ? { deduped: true } : {})
      } catch (e) {
        if (this.#stopping) throw new Stopped()
        const kind = kindOf(e, b.type)
        if (kind === 'rate-limited' && attempt < 5) { // carries on by itself (h73): 30 s doubling, to 10 min
          const ms = Math.min(600e3, 30e3 * 2 ** attempt)
          this.#emitProgress(u, b, { error: kind, retryIn: ms / 1000 })
          await this.#sleep(ms)
          continue
        }
        if (kind === 'unreachable' && attempt < 1) continue // one more try; the engine HEADs first, so a landed upload counts
        if (kind === 'unreachable' && ++r.fails >= 3) r.skip = 'unreachable'
        if (kind === 'wants-payment' || kind === 'refused') r.skip = kind // free plans first; Brocast doesn't pay servers
        if (kind === 'refuses-audio') r.skipAudio = kind
        if (kind === 'refuses-photos') r.skipPhotos = kind
        if (kind === 'full' && /quota|storage|space|full|limit/i.test(e?.reason || '')) r.skip = 'full'
        const k = kind === 'present' ? 'not-public' : kind
        srv.last = { kind: k, reason: e?.reason || null, at: nowIso() }
        return this.#mark(u, b, k, { reason: e?.reason || undefined })
      }
    }
  }

  /** A no-auth HEAD at each delay of the schedule (seconds) until the blob is there with its length. */
  async #present (u, b, schedule) {
    for (const s of schedule) {
      if (s) await this.#sleep(s * 1000)
      try {
        const h = await blossom.headBlob(this.#f, u, b.sha)
        if (h.ok && (!(h.length > 0) || h.length === b.size)) return true
      } catch { if (this.#stopping) throw new Stopped() }
    }
    return false
  }

  // ---- check ----

  async #checkServers ({ sets }) {
    const cfg = this.#cfg
    const cat = this.#catalog() || {}
    const urls = cfg.servers.filter((s) => s.on).map((s) => s.url)
    for (const u of urls) { const s = this.#srv(u); delete s.last }
    const want = sets ? new Set(this.#pick(cat.items || [], sets).map((it) => it.core)) : null
    const jobs = new Map() // url → [{ sha, size, what, removed }]
    const add = (u, x) => { if (!jobs.has(u)) jobs.set(u, []); jobs.get(u).push(x) }
    const live = new Set()
    for (const [core, e] of Object.entries(this.#state.sets)) {
      if (want && !want.has(core)) continue
      if (!e.removed) e.blobs.forEach((s, k) => { live.add(s); urls.forEach((u) => add(u, { sha: s, size: e.sizes[k], what: `set ${e.id} chunk ${k}`, set: e.id })) })
    }
    if (!want) for (const e of Object.values(this.#state.photos)) if (!e.removed) { live.add(e.sha256); urls.forEach((u) => add(u, { sha: e.sha256, size: e.size, what: 'photo ' + (e.f || '') })) }
    // Removed blobs: see whether each server has really let go (deletes are eventually consistent, blossom-design §3.0).
    const gone = [...Object.values(this.#state.sets), ...(want ? [] : Object.values(this.#state.photos))].filter((e) => e.removed)
    for (const e of gone) {
      for (const s of e.blobs || [e.sha256]) {
        if (live.has(s)) continue
        for (const u of Object.keys(this.#state.blobs[s] || {})) add(u, { sha: s, size: 0, what: 'removed', removed: true })
      }
    }
    this.#busy.total = [...jobs.values()].reduce((a, l) => a + l.length, 0)
    await settle([...jobs].map(([u, list]) => pool(list, cfg.parallelPerServer, async (b) => {
      this.#guard()
      const srv = this.#srv(u)
      let h = null
      for (let attempt = 0; attempt < 3 && !h; attempt++) {
        try {
          h = await blossom.headBlob(this.#f, u, b.sha)
          if (h.status === 429 || h.status === 503) { this.#emitProgress(u, b, { error: 'rate-limited', retryIn: 30 }); h = null; await this.#sleep(30e3) }
        } catch { if (this.#stopping) throw new Stopped(); h = null; if (attempt === 1) break }
      }
      const st = this.#state.blobs[b.sha] || (this.#state.blobs[b.sha] = {})
      if (!h) { // unknown is not missing: keep what we knew, show the server as unreachable
        srv.last = { kind: 'unreachable', at: nowIso() }
        return this.#tick(u, b, { error: 'unreachable' })
      }
      if (b.removed) {
        if (h.ok) st[u] = 'deleting'; else delete st[u]
        return this.#tick(u, b, h.ok ? { error: 'still served' } : {})
      }
      const ok = h.ok && (!(h.length > 0) || !b.size || h.length === b.size)
      st[u] = ok ? 'ok' : 'missing'
      if (!ok && h.status !== 404) srv.last = { kind: kindOf({ status: h.status, reason: h.reason }, b.what.startsWith('photo') ? JPEG : 'video/webm'), reason: h.reason || null, at: nowIso() }
      return this.#tick(u, b, ok ? {} : { error: 'missing' })
    })))
    // Forget removed entries that every server has let go of.
    for (const [k, e] of [...Object.entries(this.#state.sets), ...Object.entries(this.#state.photos)]) {
      if (!e.removed) continue
      if ((e.blobs || [e.sha256]).every((s) => live.has(s) || !Object.keys(this.#state.blobs[s] || {}).length)) {
        delete this.#state.sets[k]; delete this.#state.photos[k]
      }
    }
    this.#state.lastCheck = nowIso()
    return { ok: true, missing: this.#missingCount() }
  }

  // ---- remove ----

  async #remove ({ sets }) {
    const cfg = this.#cfg
    const cat = this.#catalog() || {}
    const want = sets ? new Set([...this.#pick(cat.items || [], sets).map((it) => it.core), ...Object.entries(this.#state.sets).filter(([, e]) => sets.includes(e.id)).map(([k]) => k)]) : null
    const targets = []
    for (const [k, e] of Object.entries(this.#state.sets)) if (!want || want.has(k)) targets.push({ k, e, shas: e.blobs, sizes: e.sizes, what: (i) => `set ${e.id} chunk ${i}` })
    if (!want) for (const [k, e] of Object.entries(this.#state.photos)) targets.push({ k, e, shas: [e.sha256], sizes: [e.size], what: () => 'photo ' + (e.f || '') })
    if (!targets.length) return { ok: true, removed: 0 }
    // No longer offered from now on, even if Stop comes half-way.
    for (const t of targets) { t.e.removed = true; t.e.removedAt = nowIso() }
    const keep = new Set() // blobs another live set or photo still needs (chunks 1…n don't depend on the core's key)
    for (const e of Object.values(this.#state.sets)) if (!e.removed) e.blobs.forEach((s) => keep.add(s))
    for (const e of Object.values(this.#state.photos)) if (!e.removed) keep.add(e.sha256)
    const urls = new Set(cfg.servers.map((s) => s.url))
    const jobs = new Map()
    for (const t of targets) {
      t.shas.forEach((s, i) => { // chunk 0 first: the set stops being reachable at once
        if (keep.has(s)) return
        for (const u of new Set([...urls, ...Object.keys(this.#state.blobs[s] || {})])) {
          const st = this.#state.blobs[s]?.[u]
          if (!st || st === 'missing' || st === 'deleted') continue
          if (!jobs.has(u)) jobs.set(u, [])
          jobs.get(u).push({ sha: s, size: t.sizes[i], what: t.what(i) })
        }
      })
    }
    this.#busy.total = [...jobs.values()].reduce((a, l) => a + l.length, 0)
    await settle([...jobs].map(([u, list]) => pool(list, cfg.parallelPerServer, async (b) => {
      this.#guard()
      const srv = this.#srv(u)
      for (let attempt = 0; ; attempt++) {
        try {
          await blossom.remove(this.#f, u, this.#signer, b.sha, { styles: this.#styles })
          this.#state.blobs[b.sha][u] = 'deleted'
          return this.#tick(u, b, {})
        } catch (e) {
          if (this.#stopping) throw new Stopped()
          const kind = kindOf(e, '')
          if (kind === 'rate-limited' && attempt < 5) { const ms = Math.min(600e3, 30e3 * 2 ** attempt); this.#emitProgress(u, b, { error: kind, retryIn: ms / 1000 }); await this.#sleep(ms); continue }
          if (kind === 'unreachable' && attempt < 1) continue
          srv.last = { kind, reason: e?.reason || null, at: nowIso() }
          return this.#tick(u, b, { error: kind, reason: e?.reason || undefined })
        }
      }
    })))
    this.#state.lastRemove = nowIso()
    this.#state.recheckAfter = new Date(Date.now() + RECHECK_AFTER_REMOVE_MS).toISOString()
    return { ok: true, removed: targets.length, recheckAfter: this.#state.recheckAfter }
  }

  // ---- status ----

  /** Everything the screens show (h73 §8, h74 §6). The check reminder is a date here, never a timer. */
  status () {
    const cfg = this.#cfg
    const v = validateConfig(cfg)
    const cat = (() => { try { return this.#catalog() || {} } catch { return {} } })()
    const items = cat.items || []
    const photos = cat.photos || []
    const L = cfg.free && cfg.licence ? this.#listing(items, photos) : { servers: [], sets: new Map(), photos: new Map() }
    const urls = cfg.servers.filter((s) => s.on).map((s) => s.url)
    const liveSets = Object.values(this.#state.sets).filter((e) => !e.removed)
    const livePhotos = cfg.photos ? Object.values(this.#state.photos).filter((e) => !e.removed) : []
    const pushed = this.#state.lastPush || this.#state.lastCheck
    const last = this.#state.lastCheck || this.#state.lastPush
    const due = last && cfg.remindDays > 0 ? new Date(Date.parse(last) + cfg.remindDays * 86400e3).toISOString() : null
    return {
      npub: this.#signer.npub,
      free: cfg.free,
      licence: cfg.licence,
      attribution: cfg.attribution,
      canPush: { ok: v.ok, why: v.blocking },
      warnings: v.warnings,
      busy: this.#busy ? { ...this.#busy, stopping: this.#stopping } : null,
      servers: cfg.servers.map((s) => {
        const st = this.#state.servers[s.url] || {}
        const missing = !s.on ? 0 : [...liveSets.flatMap((e) => e.blobs), ...livePhotos.map((e) => e.sha256)].filter((h) => this.#state.blobs[h]?.[s.url] !== 'ok').length
        const word = !s.on ? 'off' : st.last ? WORDS[st.last.kind] || st.last.kind : !pushed ? 'not checked' : missing ? `${missing} chunks missing` : 'OK'
        return { url: s.url, host: hostOf(s.url), on: s.on, weight: s.weight, plan: s.plan, word, missing, lastError: st.last || null, flags: st.f || [], listed: L.servers.includes(s.url) }
      }),
      sets: items.map((it) => {
        const e = this.#state.sets[it.core]
        const holders = e && !e.removed ? this.#holders(e.blobs, urls) : []
        const per = e && !e.removed ? Object.fromEntries(urls.map((u) => [hostOf(u), e.blobs.filter((h) => this.#state.blobs[h]?.[u] === 'ok').length])) : {}
        return { id: it.id, core: it.core, publish: this.#ticked(it), pushed: !!e && !e.removed, stale: !!e && !e.removed && this.#stale(it, e), chunks: e?.blobs.length ?? null, perServer: per, holders: holders.map(hostOf), listed: L.sets.has(it.core) }
      }),
      notInCatalog: Object.entries(this.#state.sets).filter(([k, e]) => !e.removed && !items.some((it) => it.core === k)).map(([, e]) => e.id),
      photos: { total: photos.length, pushed: livePhotos.length, listed: L.photos.size },
      missing: this.#missingCount(),
      lastPush: this.#state.lastPush || null,
      lastCheck: this.#state.lastCheck || null,
      lastRemove: this.#state.lastRemove || null,
      checkDue: due, // a reminder only: nothing is pushed or re-pushed without a click (user, 28 Nov)
      recheckAfter: this.#state.recheckAfter || null,
      mirror: cfg.mirror ? 'on in config, not used yet (untested)' : 'off',
      uploadMbps: cfg.uploadMbps,
      serversPerSet: cfg.serversPerSet,
      policy: policyOf(cfg)
    }
  }

  #missingCount () {
    const urls = this.#cfg.servers.filter((s) => s.on).map((s) => s.url)
    const shas = [...Object.values(this.#state.sets).filter((e) => !e.removed).flatMap((e) => e.blobs), ...(this.#cfg.photos ? Object.values(this.#state.photos).filter((e) => !e.removed).map((e) => e.sha256) : [])]
    let n = 0
    for (const s of shas) for (const u of urls) if (this.#state.blobs[s]?.[u] !== 'ok') n++
    return n
  }

  // ---- helpers ----

  #f = (url, opts = {}) => {
    const sig = this.#ctl?.signal
    return this.#fetch(url, { ...opts, signal: sig ? (opts.signal ? anySignal([opts.signal, sig]) : sig) : opts.signal })
  }

  #guard () { if (this.#stopping) throw new Stopped() }

  #sleep (ms) {
    return new Promise((resolve, reject) => {
      if (this.#stopping || !this.#ctl) return reject(new Stopped())
      const sig = this.#ctl.signal
      const on = () => { clearTimeout(t); reject(new Stopped()) }
      const t = setTimeout(() => { sig.removeEventListener('abort', on); resolve() }, ms)
      sig.addEventListener('abort', on, { once: true })
    })
  }

  /** The station-wide upload cap, as paced start times (coarse: averages over blobs of ≤ ~7.5 MB). */
  async #pace (bytes) {
    const bps = this.#cfg.uploadMbps * 1e6
    if (!(bps > 0)) return
    const now = Date.now()
    const start = Math.max(now, this.#paceNext)
    this.#paceNext = start + (bytes * 8 / bps) * 1000
    if (start > now) await this.#sleep(start - now)
  }

  #mark (u, b, status, extra = {}) {
    const st = this.#state.blobs[b.sha] || (this.#state.blobs[b.sha] = {})
    st[u] = status // a failed push of a blob the HEAD just didn't find: it is not there, whatever we knew before
    if (status === 'ok' && b.set && this.#busy?.sets[b.set]) {
      const per = this.#busy.sets[b.set].perServer
      per[hostOf(u)] = (per[hostOf(u)] || 0) + 1
    }
    this.#tick(u, b, status === 'ok' ? extra : { error: status, ...extra })
    return status === 'ok'
  }

  #skipped (u, b, why) { this.#tick(u, b, { error: why, skipped: true }) }

  #tick (u, b, extra) {
    if (!this.#busy) return
    this.#busy.done++
    this.#emitProgress(u, b, extra)
  }

  #emitProgress (u, b, extra = {}) {
    if (!this.#busy) return
    this.emit('progress', { op: this.#busy.op, blob: b.sha, what: b.what, set: b.set, server: hostOf(u), done: this.#busy.done, total: this.#busy.total, ...extra })
  }

  #srv (u) {
    const s = this.#state.servers[u] || (this.#state.servers[u] = {})
    s.f ||= []
    return s
  }

  #flag (srv, f) { if (!srv.f.includes(f)) srv.f.push(f) }

  #pick (items, sets) { return sets ? items.filter((it) => sets.includes(it.id) || sets.includes(it.core)) : items }

  #chunkBlocks (bs) {
    const [a, b] = this.#cfg.chunkSeconds
    const min = Math.max(1, Math.round(a / bs))
    return { min, max: Math.max(min, Math.round(b / bs)) }
  }

  async #open (hexKey) {
    const core = this.#store.get({ key: Buffer.from(hexKey, 'hex') })
    await core.ready()
    return core
  }

  #loadState () {
    const empty = { v: 1, servers: {}, sets: {}, photos: {}, blobs: {} }
    if (!this.#stateFile) return empty
    try {
      const s = JSON.parse(fs.readFileSync(this.#stateFile, 'utf8'))
      return s && s.v === 1 ? { ...empty, ...s } : empty
    } catch { return empty }
  }

  #saveState () {
    if (!this.#stateFile) return
    try {
      const tmp = this.#stateFile + '.tmp'
      this.#state.authStyles = Object.fromEntries(this.#styles)
      fs.writeFileSync(tmp, JSON.stringify(this.#state), { mode: 0o600 })
      fs.renameSync(tmp, this.#stateFile)
    } catch (e) { this.#log('BLOSSOM state not saved: ' + e.message) }
  }
}

export function createStationBlossom (opts) { return new StationBlossom(opts) }
