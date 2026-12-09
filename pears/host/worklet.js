// The engine host for the main app (org.beachsync.proto), in a bare-kit worklet. PearsEngine.kt speaks the commands of
// docs/engine-api.md over bare-rpc on Bare.IPC: hello, start, subscribe, status, stop. Control, status and events are JSON.
// Given only the station key, it finds the catalog through the station's signed pointer record (cached on the phone, from the DHT, or
// from any peer on the station's topic; engine/pointer.js), so it needn't wait on the station itself, sends the catalog's library list to
// the app (the same format as the server's library.json), fetches the blocks of every set the phone doesn't have yet,
// builds each set in the library folder with its BLAKE2b check, and keeps sharing what it holds.
// Adapted from android-test/js/worklet.js (steps 1 and 2), without the measurement log.
import './globals.js'
import RPC from 'bare-rpc'
import b4a from 'b4a'
import { ENGINE, topic } from '../engine/index.js'
import { stationTopic, packRecord, StationPointer } from '../engine/pointer.js'
import { Mesh, hex, isPrivate } from '../engine/mesh.js'
import { Countries } from '../engine/countries.js'
import { profile, announcing, ANNOUNCE } from '../engine/policy.js'
import { SetBuilder, serialOf } from '../engine/builder.js'
import { hedge } from '../engine/hedge.js'
import { SourceLog } from '../engine/sources.js'
import { nymOfKey, nymText } from '../engine/nym.js'
/** Anyone's nym from their key (v2), for a peer whose hello hasn't arrived yet. */
const keyNym = (k) => { try { return nymText(nymOfKey(b4a.from(String(k), 'hex'))) } catch { return null } }
import { PACKETS, blocks as fileBlocks } from '../engine/blocks.js'
import { haveVisual, writeVisual } from '../engine/visuals.js'
import { havePhoto, writePhoto } from '../engine/photos.js'
import { chatLink } from '../engine/chat.js'

const CMD = { hello: 1, start: 2, subscribe: 3, status: 4, stop: 5, block: 6, prefs: 7, react: 8, want: 9, timeAsk: 10, timeAnswer: 11, network: 12, lookNow: 13 }
const EV = { status: 100, built: 102, warning: 103, fatal: 104, catalog: 105, visual: 106, photo: 107, timeRequest: 108, timeAnswer: 109 }

const t0 = Date.now()
const now = () => Date.now() - t0
let rpc = null
const emit = (ev, body) => { try { rpc.event(ev).send(JSON.stringify(body)) } catch {} }
const fail = (code, err) => emit(EV.fatal, { code, text: String(err?.stack || err) })
Bare.on('uncaughtException', (e) => fail('UNCAUGHT', e)) // an uncaught error would abort the whole app
Bare.on('unhandledRejection', (e) => { if (!state.stopping) fail('UNHANDLED', e) })

const state = { started: false, stopping: false, hz: 1 }
const RESOLVE_FIRST_MS = 30000 // station unreachable this long: look it up again (then doubling, to RESOLVE_MAX_MS)
const RESOLVE_EARLY_MAX_MS = 60000 // the step for the first RESOLVE_EARLY_FOR_MS of the station's absence (a restart is usually short)
const RESOLVE_EARLY_FOR_MS = 600000
const RESOLVE_MAX_MS = 600000 // after that, doubling to hyperswarm's own topic refresh interval
const SIGHT_FRESH_MS = 30000 // a station sighting younger than this is fresh
const GOSSIP_JITTER_MS = 10000 // a re-look-up on a neighbour's sighting waits uniform 0-10 s
const GOSSIP_MIN_MS = 60000 // and happens at most once a minute
const DIAL_SKIP_PEERS = 2 // with this many neighbours connected to the station, don't dial it
// Recovery from a stuck swarm (2 Dec: a Pixel found record 21 on the DHT after 2 h 15 min away, yet connected to nobody, not even the
// Galaxy beside it, until force-stopped). Topic look-ups alone hadn't helped, so the ladder is: dial the station's key, then rebuild.
const DIAL_AFTER_MS = 10000 // a record or look-up and still no station after this: dial its key, clearing hyperswarm's backoff for it
const DIAL_HOLD_MS = 60000 // the station stays an explicit peer this long per dial, then goes back to topic discovery
const RESTART_AFTER_ROUNDS = 3 // this many look-ups in a row without the station: start the swarm's discovery afresh
const RESTART_MIN_MS = 300000 // and at most once in this long at first (a network change doesn't wait)
const RESTART_MAX_MS = 1800000 // the gap doubles after each such restart up to this, and drops back once the station connects (user, 2 Dec: keep DHT load down)
const LOOK_NOW_MIN_MS = 15000 // the Swarm screen's look-up (CMD.lookNow) runs at most once in this long
const NET_SETTLE_MS = 2000 // a default-network change: rebind once it has settled
const jitter = (ms) => Math.round(ms * (0.7 + 0.6 * Math.random())) // ±30%
let run = null

rpc = new RPC(Bare.IPC, async (req) => {
  const body = req.data && req.data.byteLength ? JSON.parse(b4a.toString(req.data)) : {}
  const reply = (o) => req.reply(JSON.stringify(o))
  const refuse = (code, text) => { const e = new Error(text); e.code = code; throw e }
  switch (req.command) {
    case CMD.hello:
      if (!body.api?.includes(1)) refuse('API_MISMATCH', 'host offers ' + JSON.stringify(body.api))
      return reply({ api: 1, engine: { version: ENGINE.version, wire: ENGINE.wire, storage: ENGINE.storage, native: ENGINE.native } })
    case CMD.start:
      if (state.started) refuse('BAD_REQUEST', 'already started')
      state.started = true
      run = new Run(body)
      return reply({ publicKey: hex(run.mesh.keyPair.publicKey) })
    case CMD.subscribe:
      state.hz = body.hz ?? 1
      run?.restartStatus()
      return reply({})
    case CMD.status:
      if (!run) refuse('NOT_STARTED', 'start first')
      return reply(run.snapshot())
    case CMD.block: { // playback before a set is whole: one 1 s block, as LocalSupply would read it from the built file
      const s = run?.byId?.get(body.setId)
      if (!s) refuse('NOT_READY', 'no such set yet: ' + body.setId)
      const i = Math.floor(body.second / run.bs)
      run.focus(s)
      const buf = await s.core.get(i, { timeout: 8000 })
      run.got(s, i)
      return req.reply(oneSecond(buf, body.second % run.bs))
    }
    case CMD.prefs: // settings that change live, without a restart
      if (!run) refuse('NOT_STARTED', 'start first')
      if ('showCountry' in body) run.mesh.setShowCountry(body.showCountry)
      if (Array.isArray(body.blocked)) run.mesh.setBlocked(body.blocked.map(String))
      if ('clockOffsetMs' in body) run.mesh.setClockOffset(Number(body.clockOffsetMs))
      return reply({})
    case CMD.react: // a silent reaction from this listener (hand-off 53)
      if (!run) refuse('NOT_STARTED', 'start first')
      if ('clockOffsetMs' in body) run.mesh.setClockOffset(Number(body.clockOffsetMs))
      return reply({ sent: run.mesh.react(body.e | 0) })
    case CMD.want: { // Pass it on (hand-off 53): connect straight to the giver by key, and fetch their set first
      if (!run) refuse('NOT_STARTED', 'start first')
      if (/^[0-9a-f]{64}$/.test(String(body.peer || ''))) { try { run.mesh.swarm.joinPeer(b4a.from(body.peer, 'hex')) } catch {} }
      const s = body.setId ? run.byId?.get(body.setId) : null
      if (s) run.focus(s)
      return reply({ known: !!s, built: !!s?.builder?.done })
    }
    case CMD.timeAsk: // borrowed flowtime: this phone has no time fit, so ask peers who could lend it
      if (!run) refuse('NOT_STARTED', 'start first')
      return reply({ asked: run.mesh.askTime(body.id) })
    case CMD.timeAnswer: // the app's answer to a peer's question: its UDP time port (the timed exchange is direct UDP, stamped in the app)
      if (!run) refuse('NOT_STARTED', 'start first')
      return reply({ sent: run.mesh.answerTime(body.token, body) })
    case CMD.network: // the phone's default network changed (PearsEngine.kt): rebind the swarm's sockets and look again
      run?.networkChanged(String(body.why || 'network change'))
      return reply({})
    case CMD.lookNow: // the Swarm screen was opened (PearsEngine.kt): look for the station and neighbours now, not at the backoff's time
      run?.lookNow()
      return reply({})
    case CMD.stop:
      if (run) await run.stop()
      reply({})
      return
    default:
      refuse('BAD_REQUEST', 'unknown command ' + req.command)
  }
})

/** The [k]th 1 s block of a longer block: 50 packets, each a 2-byte little-endian length and its bytes (engine/blocks.js). */
function oneSecond (buf, k) {
  let at = 0
  const skip = (n) => { for (let p = 0; p < n; p++) at += 2 + buf.readUInt16LE(at) }
  skip(k * PACKETS)
  const from = at
  skip(PACKETS)
  return buf.subarray(from, at)
}

/** Diagnostics for adb (logcat tag BeachSync, 'Mesh:'); added 15 Nov when a phone on store Wi-Fi never reached the station. */
const trace = (text) => emit(EV.warning, { code: 'TRACE', text })

class Run {
  constructor ({ seed, stationKey, dirs, profile: prof = 'balanced', lan = true, relayThrough, share = true, count = true, privacy, announce = {}, showCountry = false, countryTable = null, blocked = [], app = '', bootstrap }) {
    this.p = profile(prof)
    // share: false is receive-only (mobile data without the listener's opt-in): never announced, and each block is cleared once it's in the built
    // file, so there's nothing to upload (step 0's copy and clear: 0 bytes up).
    this.share = share
    // Privacy mode: the app sends count: false for it (PearsEngine.kt), so that's the default. announce: beacon timings, laptop tests only.
    this.privacy = privacy ?? !count
    this.annOpts = { ...ANNOUNCE, ...announce }
    this.ann = { catalog: false, station: false, beacon: false, why: 'starting' }
    this.dirs = dirs
    this.stationKey = b4a.from(stationKey, 'hex')
    this.mesh = new Mesh({
      dir: dirs.store, seed: b4a.from(seed, 'hex'), maxPeers: this.p.maxPeers, lan, bootstrap, // bootstrap: laptop testnet only; phones use the public DHT
      relayThrough: relayThrough ? b4a.from(relayThrough, 'hex') : null,
      onconn: (r) => trace('conn ' + JSON.stringify({ peer: r.peer, side: r.side, outcome: r.outcome, path: r.path, ms: r.ms, relay: r.relay || undefined }))
    })
    // The nym, derived from this phone's public key (never sent), and the listener count: this phone joins the
    // gossiped sketch unless counting is off (Privacy mode), and passes on what it hears either way.
    const pk = this.mesh.keyPair.publicKey
    this.nym = nymText(nymOfKey(pk))
    if (count) this.mesh.sketch.add(pk, 0)
    this.mesh.setShowCountry(showCountry)
    this.mesh.setBlocked(blocked)
    // Silent reactions (hand-off 53): the last minute's, summed per emoji; the newest few with their sender's short key, for Swarm's pulses.
    this.reactions = []
    this.mesh.onreaction = (k, e, mine) => { this.reactions.push({ k: k.slice(0, 8), e, at: Date.now(), mine }); if (this.reactions.length > 5000) this.reactions.splice(0, 1000) }
    // Borrowed flowtime: questions and answers go straight to the app; answers carry the peer's address, path and UDP time port.
    this.mesh.ontimerequest = (token) => emit(EV.timeRequest, { token })
    this.mesh.ontimeanswer = (a) => emit(EV.timeAnswer, a)
    // A refused reaction is traced (at most once a minute per reason and sender), so a wrong phone clock shows in logcat.
    this.dropTraced = new Map()
    this.mesh.ondrop = (reason, k, skew) => {
      const id = reason + ':' + k; const t = Date.now()
      if (t - (this.dropTraced.get(id) || 0) < 60000) return
      this.dropTraced.set(id, t)
      if (this.dropTraced.size > 500) this.dropTraced.clear()
      trace('reaction dropped ' + JSON.stringify({ reason, from: k, skewMs: skew, clockOffsetMs: this.mesh.clockOffsetMs }))
    }
    // The hello (hand-off 46): app and engine versions, and how much of the library it holds, refreshed every 10 s.
    this.helloBase = { app: String(app).slice(0, 32), engine: String(ENGINE.version) }
    this.mesh.setHello({ ...this.helloBase, heldPct: null })
    this.helloTimer = setInterval(() => this.sendHello(), 10000)
    try { this.countries = countryTable ? Countries.load(countryTable) : null } catch (e) { this.countries = null; emit(EV.warning, { code: 'COUNTRIES', text: String(e) }) }
    this.gossip = setInterval(() => this.mesh.gossip(), 2000)
    this.srcTimer = setInterval(() => { for (const s of this.sets ?? []) s.src.flush() }, 5000)
    this.rate = { at: now(), byPeer: new Map() } // last snapshot's totals, for kb/s
    this.held = new Set()
    this.inflight = new Map()
    this.byPeer = new Map()
    this.sets = []
    this.byId = new Map()
    this.phase = 'finding station'
    this.restartStatus()
    this.main().catch((e) => { if (!state.stopping) fail('RUN', e) })
  }

  async main () {
    const dht = this.mesh.swarm.dht
    // Not awaited: a phone with the record cached and the catalog on it starts at once, network or not.
    dht.ready().then(() => trace('dht ready: ' + JSON.stringify({ host: dht.host, port: dht.port, firewalled: dht.firewalled, randomized: dht.randomized, share: this.share, relay: !!this.mesh.relayKey })), () => {})
    // The station's pointer record (user, 28 Nov: peers needn't wait on the station): the phone's cached copy, the DHT's, or any peer's
    // from its hello. Every copy is checked against the station key's signature (pointer.js) and the newest is kept.
    this.pointer = new StationPointer(this.stationKey, this.dirs.store + '.station.json')
    this.recordFound = new Promise((resolve) => { this._recordFound = resolve })
    this.mesh.onstation = (packed, from) => {
      const had = !!this.pointer.rec
      if (!this.pointer.offer(packed, 'peer ' + from.slice(0, 8))) return
      this.adopt()
      if (had && !this.stationConnected()) this.soon('a newer station record from ' + from.slice(0, 8)) // the station published, so it's up
    }
    // Holders of the record that share announce on the station's topic (receive-only ones only as a beacon: applyAnnounce); until then, it looks.
    this.stationSession = this.mesh.swarm.join(stationTopic(this.stationKey), { server: false, client: true })
    if (this.pointer.rec) this.adopt()
    this.resolves = 0
    this.stationUpAt = Date.now()
    this.backoff = RESOLVE_FIRST_MS
    this.nextResolve = Date.now() + jitter(RESOLVE_FIRST_MS)
    // Station sightings (28 Nov: phones re-found a restarted station only at their 450 s re-look-up): see heard().
    this.peerSeen = new Map() // peer key -> { at: when it last knew the station live, up: connected to it now }
    this.mesh.onhello = (k, m) => this.heard(k, m)
    this.mesh.swarm.on('connection', (conn) => { if (b4a.equals(conn.remotePublicKey, this.stationKey)) this.sawStation() })
    this.watchdog = setInterval(() => this.watch(), 5000)
    this.lookup()
    await Promise.race([this.recordFound, new Promise((resolve) => { this._stopped = resolve })])
    if (state.stopping) return
    this.catalog = this.mesh.store.get({ key: b4a.from(this.pointer.rec.catalog, 'hex') })
    await this.catalog.ready()
    const found = this.mesh.store.findingPeers()
    this.applyAnnounce()
    this.catalogSession = this.mesh.swarm.join(topic(this.catalog.key), { server: this.ann.catalog, client: true })
    this.mesh.swarm.flush().then(found)
    this.phase = 'getting the set list'
    trace('joined the catalog topic; waiting for the set list')
    // Wait for the list itself: over a slow path (a relay) the first update can finish before the station has sent any of it (15 Nov).
    // A catalog already on the phone is read at once, with no network: a newer edition arrives as an append, from the station or a peer.
    if (this.catalog.length === 0) await this.catalog.update({ wait: true })
    while (this.catalog.length === 0 && !state.stopping) {
      await new Promise((resolve) => setTimeout(resolve, 1000))
      await this.catalog.update({ wait: true }).catch(() => {})
    }
    if (state.stopping) return
    trace('set list: ' + this.catalog.length + ' editions')
    await this.readEdition()
    // A newer edition (new sets, a new list) is read as soon as it arrives, from the station or any peer that has it.
    // Gossip evidence: which peer each catalog block came from (the 'download' event's `from` is the replicating peer).
    this.catalogFrom = new Map()
    this.catalog.on('download', (index, byteLength, from) => {
      const k = from?.remotePublicKey ? hex(from.remotePublicKey) : null
      if (k) { this.catalogFrom.set(index, k); if (this.catalogFrom.size > 50) this.catalogFrom.delete(this.catalogFrom.keys().next().value) }
    })
    this.catalog.on('append', () => this.readEdition().catch((e) => fail('CATALOG', e)))
    this.window = Math.max(2, Math.round(16 / this.bs)) // in flight by bytes, about 300 KB
    this.pump = setInterval(() => this.fetchMore(), 50)
    this.fetchMore()
  }

  /** A newer checked record is in hand: pass it on in the hello, announce as a holder (applyAnnounce), and let main open the catalog. */
  adopt () {
    const r = this.pointer.rec
    trace('station record ' + r.seq + ' from ' + this.pointer.source + ': catalog ' + r.catalog.slice(0, 8))
    if (this.catalog && b4a.toString(this.catalog.key, 'hex') !== r.catalog) emit(EV.warning, { code: 'CATALOG_KEY', text: 'the station has a new catalog key; restart to follow it' })
    this.mesh.setStation(this.pointer.packed())
    this.applyAnnounce()
    this._recordFound()
    this.dialLater('station record ' + r.seq)
  }

  /**
   * Who this phone announces as (policy.js announcing: every sharer, in any profile; a receive-only phone only as a beacon while it has no
   * neighbours), applied to the topics when that changes. On each new record and every 5 s from watch().
   */
  applyAnnounce () {
    if (state.stopping) return
    const t = Date.now()
    const n = [...this.mesh.swarm.connections].filter((c) => !b4a.equals(c.remotePublicKey, this.stationKey)).length
    this.aloneSince = n === 0 ? (this.aloneSince ?? t) : null
    this.crowdedSince = n >= this.annOpts.beaconStopPeers ? (this.crowdedSince ?? t) : null
    const was = this.ann
    const a = announcing({
      share: this.share, privacy: this.privacy, holdsRecord: !!this.pointer?.rec, beacon: was.beacon,
      aloneMs: this.aloneSince == null ? 0 : t - this.aloneSince, crowdedMs: this.crowdedSince == null ? 0 : t - this.crowdedSince
    }, this.annOpts)
    this.ann = a
    if (a.station !== was.station && this.stationSession) {
      // A sharing holder stops looking there (it finds peers on the catalog topic); a receive-only phone keeps looking, beacon or not.
      this.stationSession.refresh({ server: a.station, client: !(this.share && a.station) }).catch(() => {})
    }
    if (a.catalog !== was.catalog) this.catalogSession?.refresh({ server: a.catalog, client: true }).catch(() => {})
    // A beacon still alone looks again on a doubling step: its first query may have run before another beacon had announced.
    if (!a.beacon || n > 0) this.beaconLookAt = null
    else if (!was.beacon || this.beaconLookAt == null) { this.beaconStep = this.annOpts.beaconLookMs; this.beaconLookAt = t + jitter(this.beaconStep) }
    else if (t >= this.beaconLookAt) {
      this.beaconStep = Math.min(this.beaconStep * 2, this.annOpts.beaconLookMaxMs)
      this.beaconLookAt = t + jitter(this.beaconStep)
      trace('beacon alone: looking again on the station topic')
      this.stationSession?.refresh().catch(() => {})
    }
    if (a.station !== was.station || a.catalog !== was.catalog) trace('announce: ' + JSON.stringify({ catalog: a.catalog, station: a.station, why: a.why, neighbours: n }))
  }

  /** One DHT lookup of the record (refreshing it on the nodes that have it). If the DHT has none or an older one, this phone puts back its own copy, signature and all. */
  async lookup () {
    const dht = this.mesh.swarm.dht
    let err = null
    const r = await dht.mutableGet(this.stationKey, { refresh: () => true }).catch((e) => { err = e; return null })
    if (state.stopping) return
    if (r) { if (this.pointer.offer(packRecord(this.stationKey, r), 'dht')) this.adopt() } else trace('station record not on the DHT' + (err ? ': ' + (err.code || err.message) : ''))
    const mine = this.pointer.rec
    if (mine && (!r || r.seq < mine.seq)) {
      await dht.mutablePut({ publicKey: this.stationKey }, mine.value, { seq: mine.seq, signMutable: () => mine.signature }).catch(() => {})
      trace('put the station record ' + mine.seq + ' back on the DHT')
    }
  }

  /** Our own country for the Swarm badge: only with Show my country on, from the public address the DHT found for us, in the same table as peers' (no GPS, no outside service). Null when unknown. */
  ownCountry () {
    try {
      const h = this.mesh.swarm.dht.host
      if (!this.mesh.showCountry || !this.countries || !h || isPrivate(h)) return null
      return this.countries.lookup(h) ?? null
    } catch { return null }
  }

  stationConnected () { return [...this.mesh.swarm.connections].some((c) => b4a.equals(c.remotePublicKey, this.stationKey)) }

  /** The hello: versions, how much of the library is held, and the station sighting (how long ago, and whether connected to it now). */
  sendHello () {
    const heldPct = this.total ? Math.floor((100 * this.held.size) / this.total) : (this.phase === 'all sets held' ? 100 : null)
    this.mesh.setHello({ ...this.helloBase, heldPct, seen: this.sightingAt ? Date.now() - this.sightingAt : null, up: this.stationKey && this.mesh.swarm ? this.stationConnected() : false })
  }

  /** This phone is connected to the station: a fresh sighting, said at once if the last one was stale (so a returning station is news). */
  sawStation () {
    const t = Date.now()
    const stale = !this.sightingAt || t - this.sightingAt > SIGHT_FRESH_MS
    this.sightingAt = t
    this.stationUpAt = t; this.backoff = RESOLVE_FIRST_MS; this.nextResolve = t + jitter(RESOLVE_FIRST_MS); this.missRounds = 0; this.restartGap = RESTART_MIN_MS
    if (this.dialing) trace('station connected after dialling (' + this.dialing + ')')
    this.dialing = null
    if (stale) this.sendHello()
  }

  /**
   * A neighbour's hello. Its sighting (sent as an age, so phones' clocks needn't agree) is kept per peer; one fresher than this phone's
   * own, when its own was stale, is news: passed on in this phone's hello at once (only on that stale-to-fresh step, so each return of the
   * station crosses the mesh once), and, without the station, a re-look-up in 0-10 s at random, so a wave doesn't hit the DHT at once.
   */
  heard (k, m) {
    const ago = Number(m.seen)
    if (m.seen == null || !Number.isFinite(ago) || ago < 0 || ago > 86400000) return
    const t = Date.now()
    const at = t - ago
    this.peerSeen.set(k, { at, up: m.up === true })
    if (this.sightingAt && at <= this.sightingAt + 1000) return
    const stale = !this.sightingAt || t - this.sightingAt > SIGHT_FRESH_MS
    this.sightingAt = at
    if (!stale || t - at > SIGHT_FRESH_MS) return
    this.sendHello()
    if (!this.stationConnected() && at > this.stationUpAt) this.soon('neighbour ' + k.slice(0, 8) + ' saw the station ' + Math.round(ago / 1000) + ' s ago')
  }

  /** One re-look-up after a random 0-10 s, at most one a minute from gossip. */
  soon (why) {
    if (this.soonTimer || state.stopping || Date.now() - (this.gossipAt ?? 0) < GOSSIP_MIN_MS) return
    const delay = Math.floor(Math.random() * GOSSIP_JITTER_MS)
    trace(why + ': looking again in ' + (delay / 1000).toFixed(1) + ' s')
    this.soonTimer = setTimeout(() => { this.soonTimer = null; this.gossipAt = Date.now(); if (!this.stationConnected()) this.resolve('gossip') }, delay)
  }

  /**
   * Recovery without a restart (28 Nov: after a station restart, phones' swarms had dropped it after 4 failed tries and wouldn't look again
   * for 10 min). While the station isn't connected: after 30 s, then every 60 s for the first 10 min of its absence, then doubling to 10 min,
   * each step ±30% at random; and sooner on a neighbour's sighting (heard). Reset when the station is back.
   */
  watch () {
    if (state.stopping) return
    this.applyAnnounce()
    const t = Date.now()
    if (this.stationConnected()) { this.sightingAt = t; this.stationUpAt = t; this.backoff = RESOLVE_FIRST_MS; this.nextResolve = t + jitter(RESOLVE_FIRST_MS); this.missRounds = 0; this.restartGap = RESTART_MIN_MS; return }
    // Date.now is the wall clock: if it steps back, the next look-up must not wait for the old time to come round again.
    if (this.stationUpAt > t) this.stationUpAt = t
    if (this.nextResolve - t > 2 * RESOLVE_MAX_MS) this.nextResolve = t + jitter(this.backoff)
    if (t < this.nextResolve) return
    this.backoff = Math.min(this.backoff * 2, t - this.stationUpAt < RESOLVE_EARLY_FOR_MS ? RESOLVE_EARLY_MAX_MS : RESOLVE_MAX_MS)
    this.nextResolve = t + jitter(this.backoff)
    this.resolve('backoff')
  }

  /**
   * One DHT lookup of the record and a fresh lookup of the station and catalog topics, which gives the swarm the station's new address.
   * Skipped while DIAL_SKIP_PEERS or more connected neighbours say they're connected to the station: new editions reach this phone from them
   * (the catalog is signed, so any copy will do), and the station and the DHT see one dial per few phones, not one per phone.
   */
  resolve (why) {
    const live = new Set([...this.mesh.swarm.connections].map((c) => hex(c.remotePublicKey)))
    const holders = [...this.peerSeen].filter(([k, s]) => live.has(k) && s.up && Date.now() - s.at < SIGHT_FRESH_MS).length
    if (holders >= DIAL_SKIP_PEERS) { trace('station via ' + holders + ' neighbours: not dialling it (' + why + ')'); return }
    if (this.restarting) return
    this.resolves++
    this.missRounds = (this.missRounds ?? 0) + 1
    trace('station unreachable for ' + Math.round((Date.now() - this.stationUpAt) / 1000) + ' s: looking again (' + this.resolves + ', ' + why + ')')
    this.lookup()
    if (this.missRounds >= RESTART_AFTER_ROUNDS && Date.now() - (this.restartAt ?? 0) >= (this.restartGap ?? RESTART_MIN_MS)) {
      this.restartGap = Math.min((this.restartGap ?? RESTART_MIN_MS) * 2, RESTART_MAX_MS)
      this.restartSwarm(this.missRounds + ' look-ups without the station', false)
      return
    }
    for (const d of [this.stationSession, this.catalogSession]) d?.refresh().catch(() => {})
    this.dialLater('look-up ' + this.resolves)
  }

  /** How many connected neighbours say they're connected to the station now (see resolve). */
  holders () {
    const live = new Set([...this.mesh.swarm.connections].map((c) => hex(c.remotePublicKey)))
    return [...this.peerSeen ?? []].filter(([k, s]) => live.has(k) && s.up && Date.now() - s.at < SIGHT_FRESH_MS).length
  }

  /** In DIAL_AFTER_MS, if the station still isn't connected, dial its key (one pending check at a time). */
  dialLater (why) {
    if (this.dialCheck || state.stopping) return
    this.dialCheck = setTimeout(() => { this.dialCheck = null; this.dial(why) }, DIAL_AFTER_MS)
  }

  /**
   * Connect to the station by its key, not only through the topics. A topic look-up hands the station to hyperswarm only as a found peer,
   * and hyperswarm gives up on a peer after 4 failed tries (peer-info.js: attempts > 3 is never requeued) and on an explicit one at 5, so
   * after a long absence it could hold the station's address and still never try it. Its PeerInfo's backoff and any ban are cleared here
   * (its own fields and ban()), then joinPeer dials it; it goes back to topic discovery after DIAL_HOLD_MS (leavePeer keeps a live link).
   */
  dial (why) {
    const swarm = this.mesh.swarm
    if (state.stopping || this.restarting || swarm.destroyed || swarm.suspended || this.stationConnected()) return
    const holders = this.holders()
    if (holders >= DIAL_SKIP_PEERS) return
    const pi = swarm.peers.get(hex(this.stationKey))
    const was = pi ? { attempts: pi.attempts, banned: pi.banned, queued: pi.queued, waiting: pi.waiting, explicit: pi.explicit } : null
    if (pi) { pi.ban(false); pi.attempts = 0 }
    trace('dialling the station (' + why + '): ' + JSON.stringify({ peer: was, connecting: swarm.connecting, connections: swarm.connections.size }))
    this.dialing = why
    try { swarm.joinPeer(this.stationKey) } catch (e) { trace('dial failed: ' + (e?.message || e)) }
    clearTimeout(this.dialHold)
    this.dialHold = setTimeout(() => {
      this.dialHold = null
      if (state.stopping) return
      if (!this.stationConnected() && this.dialing) trace('dialling the station got no connection (' + this.dialing + ')')
      this.dialing = null
      try { swarm.leavePeer(this.stationKey) } catch {}
    }, DIAL_HOLD_MS)
  }

  /**
   * The Swarm screen was opened: look for peers at once. Station not connected: the look-up, a fresh station dial (ban and tries cleared in
   * dial) and a topic refresh, and the backoff starts again from its first step. Connected: just the topic refresh, for more neighbours.
   * At most once per LOOK_NOW_MIN_MS; never a swarm restart (that stays with resolve/watch).
   */
  lookNow () {
    const t = Date.now()
    if (state.stopping || this.restarting || !this.mesh?.swarm || this.mesh.swarm.destroyed || t - (this.lookNowAt ?? 0) < LOOK_NOW_MIN_MS) return
    this.lookNowAt = t
    trace('look-up: swarm screen opened')
    if (!this.stationConnected()) {
      this.backoff = RESOLVE_FIRST_MS
      this.nextResolve = t + jitter(RESOLVE_FIRST_MS)
      this.lookup()
      this.dial('swarm screen')
    }
    for (const d of [this.stationSession, this.catalogSession]) d?.refresh().catch(() => {})
    this.mesh.swarm.flush().catch(() => {})
  }

  /** The phone's default network changed: rebind after it settles, and look for the station again from the first step. */
  networkChanged (why) {
    if (state.stopping) return
    clearTimeout(this.netTimer)
    this.netTimer = setTimeout(() => {
      this.netTimer = null
      const t = Date.now()
      this.backoff = RESOLVE_FIRST_MS
      this.nextResolve = t + jitter(RESOLVE_FIRST_MS)
      this.restartSwarm(why, true)
    }, NET_SETTLE_MS)
  }

  /**
   * Start the swarm afresh without a restart of the engine (what a force-stop did). rebind, or no connection to lose: suspend and resume the
   * whole swarm (hyperswarm's own API: every connection and stuck attempt is closed, the connect queue and retry timers are reset, the DHT
   * sockets are bound again and every topic looked up again). Otherwise, with neighbours still connected (they keep the music coming), only
   * the two topics are left and joined again, with fresh discovery. Then the station's key is dialled.
   */
  async restartSwarm (why, rebind) {
    if (this.restarting || state.stopping) return
    const swarm = this.mesh.swarm
    this.restarting = true
    this.restartAt = Date.now()
    this.missRounds = 0
    const n = swarm.connections.size
    const full = rebind || n === 0
    trace('swarm restart (' + why + '): ' + JSON.stringify({ full, connections: n, connecting: swarm.connecting, peers: swarm.peers.size }))
    try {
      if (full) {
        await swarm.suspend()
        if (state.stopping) return
        // suspend() swaps in an empty connect queue but leaves each peer that was in the old one marked queued, and a queued peer is never
        // queued again (peer-info.js _updatePriority), so those marks and the backoff counts are cleared before resuming.
        for (const pi of swarm.peers.values()) { pi.queued = false; pi.attempts = 0 }
        await swarm.resume()
      } else {
        const st = stationTopic(this.stationKey)
        await swarm.leave(st)
        if (state.stopping) return
        this.stationSession = swarm.join(st, { server: this.ann.station, client: !(this.share && this.ann.station) })
        if (this.catalogSession && this.catalog) {
          const ct = topic(this.catalog.key)
          await swarm.leave(ct)
          if (state.stopping) return
          this.catalogSession = swarm.join(ct, { server: this.ann.catalog, client: true })
        }
      }
      trace('swarm restarted (' + why + ')')
    } catch (e) {
      trace('swarm restart failed: ' + (e?.message || e))
      if (swarm.suspended && !state.stopping) swarm.resume().catch(() => {})
    } finally {
      this.restarting = false
    }
    if (state.stopping) return
    this.lookup()
    this.dialLater('after swarm restart')
  }

  /** The newest edition: sends its library list to the app and adds any set not seen before. */
  async readEdition () {
    const ed = JSON.parse(b4a.toString(await this.catalog.get(this.catalog.length - 1)))
    if (ed.edition === this.edition) return
    this.edition = ed.edition
    {
      const k = this.catalogFrom?.get(this.catalog.length - 1)
      let route = '?'
      if (k) for (const c of this.mesh.conns) if (c.outcome === 'open' && c.peer === k.slice(0, 8)) route = c.path
      const role = k ? (k === hex(this.stationKey) ? 'station' : 'listener') : 'local'
      trace('edition ' + ed.edition + ' from ' + (k ? k.slice(0, 8) : 'disk/unknown') + ' (' + route + ', ' + role + ') at ' + new Date().toISOString())
    }
    this.seeds = new Set(ed.seeds)
    this.bs = ed.block_seconds
    // The station's library list, as the server's library.json, so the app's timeline is the same whichever way the sets arrive.
    // The station's Keet room (handoff-75 §2): passed on only if it is a keet://chat/ link (engine/chat.js); the app checks again.
    emit(EV.catalog, { edition: ed.edition, library: ed.library ?? null, chat: chatLink(ed.chat) })
    this.addPhotos(ed.photos ?? [])
    for (const it of ed.items) {
      if (this.byId.has(it.id)) { await this.addVisual(this.byId.get(it.id), it.visual); continue }
      const n = this.sets.length
      const core = this.mesh.store.get({ key: b4a.from(it.core, 'hex') })
      await core.ready()
      hedge(core, { mode: 'delayed', afterMs: 1000 }) // duplicate blocks: a second peer is asked only after 1 s in flight
      const s = { n, it, blocks: it.blocks, core, got: 0, cleared: 0 }
      s.builder = new SetBuilder({ music: this.dirs.music, id: it.id, blocks: it.blocks, serial: serialOf(core.key), sha: it.blake2b })
      // Where it came from (hand-off 58): the first verified copy of each block names its sender; the time is from when it was asked for.
      s.src = new SourceLog(this.dirs.music + '/' + it.id + '.src', it.blocks, it.block_seconds ?? this.bs)
      core.on('download', (index, bytes, from) => {
        this.peer(from).rx += bytes
        const k = hex(from.remotePublicKey)
        const asked = this.inflight.get(n + ':' + index)
        s.src.record(index, k, asked == null ? null : now() - asked, () => this.describe(k))
      })
      core.on('upload', (index, bytes, to) => this.peer(to).tx += bytes)
      if (this.share) this.mesh.proofs.offer(core)
      this.sets.push(s)
      this.byId.set(it.id, s)
      await this.addVisual(s, it.visual)
    }
    this.importHeld()
    // Sets already on the phone (from the server, before the mesh) aren't fetched again; nor are visuals it holds.
    this.todo = this.sets.filter((s) => !s.builder.done || (s.vis && !s.vis.done))
    this.total = this.todo.filter((s) => !s.builder.done).reduce((a, s) => a + s.blocks, 0)
    this.phase = this.held.size < this.total ? 'fetching' : 'all sets held'
  }

  /** The catalog's artist photos (engine/photos.js): each one not already on disk with the right hash is fetched, checked and written, two at a time. */
  addPhotos (list) {
    this.photoSeen ??= new Set()
    const todo = list.filter((p) => !this.photoSeen.has(p.core) && (this.photoSeen.add(p.core), !havePhoto(this.dirs.music, p)))
    const next = async () => {
      for (let p; (p = todo.shift()) && !state.stopping;) {
        try {
          const core = this.mesh.store.get({ key: b4a.from(p.core, 'hex') })
          await core.ready()
          const r = writePhoto(this.dirs.music, p, await core.get(0, { timeout: 20000 }))
          if (r === 'built') emit(EV.photo, { file: p.f })
          else emit(EV.warning, { code: 'PHOTO', text: p.f + ' failed its check: ' + r })
          if (!this.share) await core.clear(0, 1).catch(() => {})
        } catch (e) { this.photoSeen.delete(p.core); setTimeout(() => this.addPhotos([p]), 30000) } // not found in time: asked again in 30 s
      }
    }
    next(); next()
  }

  /** Set [s]'s visual from the catalog (engine/visuals.js): already held and checked, or a core to fetch before the set's audio. */
  async addVisual (s, v) {
    if (!v || s.vis?.v.core === v.core) return
    const core = this.mesh.store.get({ key: b4a.from(v.core, 'hex') })
    await core.ready()
    hedge(core, { mode: 'delayed', afterMs: 1000 })
    core.on('download', (index, bytes, from) => { this.peer(from).rx += bytes })
    core.on('upload', (index, bytes, to) => this.peer(to).tx += bytes)
    s.vis = { v, core, blocks: v.blocks, held: new Set(), done: haveVisual(this.dirs.music, s.it.id, v), cleared: false }
    if (s.vis.done && !this.share) { await core.clear(0, v.blocks).catch(() => {}); s.vis.cleared = true }
  }

  /** Block [i] of set [s]'s visual is in the store; once all are, the files are checked and written where the visualiser looks. */
  async gotVisual (s, vis, i) {
    if (vis !== s.vis || vis.done) return
    vis.held.add(i)
    if (vis.held.size < vis.blocks || vis.writing) return
    vis.writing = true
    try {
      const blocks = []
      for (let k = 0; k < vis.blocks; k++) blocks.push(await vis.core.get(k, { wait: false }))
      const r = writeVisual(this.dirs.music, s.it.id, vis.v, blocks)
      vis.done = true
      if (r === 'built') emit(EV.visual, { setId: s.it.id })
      else emit(EV.warning, { code: 'VISUAL', text: s.it.id + ' visual failed its check: ' + r })
      if (!this.share) { await vis.core.clear(0, vis.blocks).catch(() => {}); vis.cleared = true }
    } catch (e) { emit(EV.warning, { code: 'VISUAL', text: s.it.id + ': ' + (e?.message || e) }) } finally { vis.writing = false }
    this.sendStatus()
  }

  /**
   * Sets this phone already has from the server: proofs only are fetched, its own blocks go into the core, and the set is
   * then served like a mesh set (proofs.js). Not on receive-only, which never uploads. One set at a time, oldest first.
   */
  async importHeld () {
    if (!this.share || this.importing) return
    this.importing = true
    try {
      for (const s of this.sets) {
        if (state.stopping) return
        if (!s.builder.done || s.imported || s.core.contiguousLength >= s.blocks) { if (s.core.contiguousLength >= s.blocks) s.imported = true; continue }
        let mine
        try { mine = fileBlocks(this.dirs.music + '/' + s.it.id + '.opus', s.it.block_seconds ?? this.bs) } catch (e) { s.imported = 'unreadable'; continue }
        if (mine.length !== s.blocks) { s.imported = 'length'; emit(EV.warning, { code: 'IMPORT', text: s.it.id + ': file has ' + mine.length + ' blocks, set has ' + s.blocks }); continue }
        const t = now()
        const r = await this.mesh.proofs.import(s.core, mine, (ch) => this.seeds?.has(ch.peer) ? 1 : 0)
        if (r.ok) s.imported = true
        else if (r.why === 'no peer proved it') { setTimeout(() => this.importHeld(), 30000); return } // try again when peers come
        else { s.imported = 'mismatch'; emit(EV.warning, { code: 'IMPORT', text: s.it.id + ': ' + r.why }) }
        emit(EV.warning, { code: 'IMPORTED', text: s.it.id + (r.ok ? ' offered on the mesh' : ' not offered') + ': ' + r.imported + '/' + s.blocks + ' blocks, ' + Math.round(r.proofBytes / 1024) + ' KB of proofs, ' + Math.round(now() - t) + ' ms' })
        this.sendStatus()
      }
    } finally { this.importing = false }
  }

  /** A source, as the log keeps it the first time it sends a block: nym, country at the time, route, and whether it's the station. */
  describe (k) {
    let route = null
    for (const c of this.mesh.conns) if (c.outcome === 'open' && c.peer === k.slice(0, 8)) route = c.path
    const host = [...this.mesh.swarm.connections].find((c) => hex(c.remotePublicKey) === k)?.rawStream?.remoteHost
    let country = 'unknown'
    if (!this.mesh.shows.get(k)) country = 'hidden'
    else if (route !== 'relayed' && this.countries) country = this.countries.lookup(isPrivate(host) ? this.mesh.swarm.dht.host : host) ?? 'unknown'
    return { nym: this.mesh.peerInfo.get(k)?.nym ?? null, country, route, station: this.seeds?.has(k) ?? false }
  }

  peer (conn) {
    const k = hex(conn.remotePublicKey)
    let p = this.byPeer.get(k)
    if (!p) this.byPeer.set(k, p = { rx: 0, tx: 0, station: this.seeds?.has(k) ?? false })
    return p
  }

  fetchMore () {
    if (state.stopping) return
    for (const s of this.todo) {
      // The set's visual first: it must be whole before the set starts on the screen, and it is ~5% of the set's bytes.
      const vis = s.vis
      if (vis && !vis.done) {
        for (let i = 0; i < vis.blocks && this.inflight.size < this.window; i++) {
          const key = 'v' + s.n + ':' + i
          if (vis.held.has(i) || this.inflight.has(key)) continue
          this.inflight.set(key, now())
          vis.core.get(i, { timeout: 20000 }).then(() => this.gotVisual(s, vis, i), () => {}).finally(() => this.inflight.delete(key))
        }
        if (this.inflight.size >= this.window) return
      }
      if (s.builder.done) continue
      for (let i = 0; i < s.blocks && this.inflight.size < this.window; i++) {
        const key = s.n + ':' + i
        if (this.held.has(key) || this.inflight.has(key)) continue
        this.fetch(s, i, key)
      }
      if (this.inflight.size >= this.window) return
    }
  }

  fetch (s, i, key) {
    this.inflight.set(key, now())
    s.core.get(i, { timeout: 20000 }).then(() => this.got(s, i), () => {})
      .finally(() => this.inflight.delete(key)) // a failed block is asked for again on the next pump
  }

  /** Block [i] of set [s] is in the store, by the fetch loop or for playback: counted once, and the set built as far as it goes. */
  got (s, i) {
    const key = s.n + ':' + i
    if (this.held.has(key)) return
    this.held.add(key)
    s.got++
    this.build(s)
    if (this.held.size === this.total) { this.phase = 'all sets held'; this.sendStatus() }
  }

  /** The set being played goes to the front of the fetch order, so what's heard next arrives first. */
  focus (s) {
    const at = this.todo?.indexOf(s) ?? -1
    if (at > 0) { this.todo.splice(at, 1); this.todo.unshift(s) }
  }

  async build (s) {
    const r = await s.builder.pump(async (i) => this.held.has(s.n + ':' + i) ? s.core.get(i, { wait: false }) : null)
    if (!this.share) {
      const upTo = s.builder.done ? s.blocks : s.builder.writer.written
      if (upTo > s.cleared) { const from = s.cleared; s.cleared = upTo; await s.core.clear(from, upTo) }
    }
    if (!r) return
    s.src.flush()
    if (r === 'built') emit(EV.built, { setId: s.it.id, path: this.dirs.music + '/' + s.it.id + '.opus', blake2b: s.it.blake2b })
    else emit(EV.warning, { code: 'MISMATCH', text: s.it.id + ' failed its BLAKE2b check' })
    this.sendStatus()
  }

  restartStatus () {
    clearInterval(this.statusTimer)
    if (state.hz > 0) this.statusTimer = setInterval(() => this.sendStatus(), 1000 / state.hz)
  }

  sendStatus () { emit(EV.status, this.snapshot()) }

  /** Swarm listener details (hand-off 46): their checked nym, versions and holding from their hello, round trip, and when they connected. */
  details (k) {
    const i = this.mesh.peerInfo.get(k)
    const rtt = this.mesh.rttMs(k)
    return { nym: i?.nym ?? keyNym(k), verified: true, app: i?.app ?? null, engineVersion: i?.engine ?? null, heldPct: i?.heldPct ?? null, rttMs: Number.isFinite(rtt) ? Math.round(rtt) : null, connectedAt: this.mesh.connectedAt.get(k) ?? null }
  }

  /** The last minute's reactions per emoji, and the last 5 s individually (short key, emoji, how long ago in ms). */
  reactionSummary () {
    const t = Date.now()
    this.reactions = this.reactions.filter((r) => t - r.at < 60000)
    const counts = [0, 0, 0, 0, 0, 0]
    for (const r of this.reactions) counts[r.e]++
    return { counts, drops: { ...this.mesh.reactDrops }, clockOffsetMs: this.mesh.clockOffsetMs, recent: this.reactions.filter((r) => t - r.at < 5000).map((r) => ({ k: r.k, e: r.e, ago: t - r.at, mine: r.mine })) }
  }

  /** A subset of the status snapshot of docs/engine-api.md §6. */
  snapshot () {
    const wire = this.mesh.wire()
    // kb/s per peer since the last snapshot, and each connection's path from its latest open record.
    const t = now()
    const dt = Math.max(0.25, (t - this.rate.at) / 1000)
    const paths = new Map()
    for (const c of this.mesh.conns) if (c.outcome === 'open' && c.peer) paths.set(c.peer, c.path)
    const hosts = new Map([...this.mesh.swarm.connections].map((c) => [hex(c.remotePublicKey), c.rawStream?.remoteHost]))
    const live = new Set(hosts.keys())
    // Each peer's country, only if it allows it (hand-off 38): a code, 'hidden', or 'unknown'. A relayed address is the relay's, so it's
    // never looked up; a same-Wi-Fi peer shares this phone's own public address, as the DHT sees it.
    const country = (k, path) => {
      if (!this.mesh.shows.get(k)) return 'hidden'
      if (path === 'relayed' || !this.countries) return 'unknown'
      const host = hosts.get(k)
      return this.countries.lookup(isPrivate(host) ? this.mesh.swarm.dht.host : host) ?? 'unknown'
    }
    const peers = [...this.byPeer].filter(([k]) => live.has(k)).map(([k, p]) => {
      const was = this.rate.byPeer.get(k) || p
      return {
        key: k, role: p.station ? 'station-seed' : 'listener', path: paths.get(k.slice(0, 8)) ?? null, country: country(k, paths.get(k.slice(0, 8))), rxBytes: p.rx, txBytes: p.tx,
        toYouKbps: Math.round(((p.rx - was.rx) * 8) / 1000 / dt), fromYouKbps: Math.round(((p.tx - was.tx) * 8) / 1000 / dt),
        ...this.details(k)
      }
    })
    // Connected peers that haven't sent or asked for a block yet still count, with no traffic.
    for (const k of live) if (!this.byPeer.has(k)) peers.push({ key: k, role: this.seeds?.has(k) ? 'station-seed' : 'listener', path: paths.get(k.slice(0, 8)) ?? null, country: country(k, paths.get(k.slice(0, 8))), rxBytes: 0, txBytes: 0, toYouKbps: 0, fromYouKbps: 0, ...this.details(k) })
    this.rate = { at: t, byPeer: new Map([...this.byPeer].map(([k, p]) => [k, { rx: p.rx, tx: p.tx }])) }
    return {
      at: { uptimeSec: Math.round(now() / 1000) },
      engine: { version: ENGINE.version, api: 1, wire: ENGINE.wire, storage: ENGINE.storage },
      me: { publicKey: hex(this.mesh.keyPair.publicKey), nym: this.nym, showCountry: this.mesh.showCountry, country: this.ownCountry() },
      countries: this.countries ? { source: 'DB-IP ' + this.countries.source } : null,
      reactions: this.reactionSummary(),
      listeners: { estimate: this.mesh.sketch.estimate() },
      phase: this.phase,
      sharing: this.share,
      announce: { catalog: this.ann.catalog, station: this.ann.station, why: this.ann.why },
      // The station's record: where it came from, and whether the station itself is connected; the music doesn't depend on it.
      station: { record: this.pointer?.source ?? null, seq: this.pointer?.rec?.seq ?? null, connected: [...this.mesh.swarm.connections].some((c) => b4a.equals(c.remotePublicKey, this.stationKey)), resolves: this.resolves ?? 0, seenAgoS: this.sightingAt ? Math.round((Date.now() - this.sightingAt) / 1000) : null },
      profile: { chosen: this.p.name, effective: this.p.name },
      swarm: {
        connected: this.mesh.swarm.connections.size,
        foundNotConnected: Math.max(0, this.mesh.swarm.peers.size - this.mesh.swarm.connections.size),
        peers
      },
      library: {
        edition: this.edition ?? null,
        held: this.held.size,
        total: this.total ?? null,
        sets: this.sets.map((s) => ({ id: s.it.id, state: s.builder.done ? 'built' : 'building', pct: s.builder.done ? 100 : Math.floor((s.got / s.blocks) * 100), offered: s.builder.done ? s.core.contiguousLength >= s.blocks : null, visual: !s.vis ? 'none' : s.vis.done ? 'held' : Math.floor((s.vis.held.size / s.vis.blocks) * 100) + '%' }))
      },
      ledger: { today: { downBytes: wire.rx, upBytes: wire.tx } }
    }
  }

  async stop () {
    if (state.stopping) return
    state.stopping = true
    clearInterval(this.pump)
    clearInterval(this.watchdog)
    clearTimeout(this.soonTimer)
    clearTimeout(this.dialCheck)
    clearTimeout(this.dialHold)
    clearTimeout(this.netTimer)
    this._stopped?.()
    clearInterval(this.statusTimer)
    clearInterval(this.gossip)
    clearInterval(this.helloTimer)
    clearInterval(this.srcTimer)
    for (const s of this.sets) s.src.flush()
    for (const s of this.sets) { while (s.builder.busy) await new Promise((resolve) => setTimeout(resolve, 20)) }
    await Promise.race([this.mesh.close(), new Promise((resolve) => setTimeout(resolve, 1500))]) // the API's 2 s limit
  }
}
