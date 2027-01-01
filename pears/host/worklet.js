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
import { stationTopic, nearTopic, packRecord, StationPointer } from '../engine/pointer.js'
import { Succession } from '../engine/succession.js'
import { Mesh, hex, isPrivate, keysFromSeed } from '../engine/mesh.js'
import { groupOf } from '../engine/peers.js'
import { Countries } from '../engine/countries.js'
import { Directory } from '../engine/directory.js'
import { Publisher } from '../engine/publisher.js'
import { mixSeed } from '../engine/entropy.js'
import { saysTo } from '../engine/releases.js'
import { wordsOf, secretOf } from '../engine/words.js'
import HyperDHT from 'hyperdht'
import { profile, announcing, ANNOUNCE } from '../engine/policy.js'
import { SetBuilder, serialOf, split } from '../engine/builder.js'
import { hedge, steer, holds, nextHeld } from '../engine/hedge.js'
import { KINDS, RANK, CROWD_FROM, Pace, kindOf, verdict, mayPay, dueIn, lot, word } from '../engine/cost.js'
import { SourceLog } from '../engine/sources.js'
import { nymOfKey, nymOfPerson, nymText } from '../engine/nym.js'
/** The nym of a key (hex), or null: a station's, and a person's (docs/nym.md, "People and stations"). Which of the two a peer is: nameOf. */
const nymBy = (of) => (k) => { try { return nymText(of(b4a.from(String(k), 'hex'))) } catch { return null } }
const stationNym = nymBy(nymOfKey)
const personNym = nymBy(nymOfPerson)
import { PACKETS, blocks as fileBlocks } from '../engine/blocks.js'
import { haveVisual, writeVisual } from '../engine/visuals.js'
import { havePhoto, writePhoto } from '../engine/photos.js'
import { chatLink } from '../engine/chat.js'
import { saneEdition, saneItem, saneVisual, sanePhoto } from '../engine/safe.js'
import { faults } from '../engine/guard.js'
import { Space, setBytes, freeBytes } from '../engine/space.js'
import { order, ahead, firstBlock, limitS, METERED_S } from '../engine/order.js'
import { net4, inNets } from '../engine/net.js'
import { sendStop } from '../engine/stops.js'
import { Giver, Taker } from '../engine/handover.js'
import { BlossomFetcher, blossomInfo } from '../engine/blossom-fetch.js'
import { ROUND_S } from '../engine/blossom.js'

const CMD = { hello: 1, start: 2, subscribe: 3, status: 4, stop: 5, block: 6, prefs: 7, react: 8, want: 9, timeAsk: 10, timeAnswer: 11, network: 12, lookNow: 13, find: 14, mine: 15, room: 16, stopReport: 17 }
// Requests the worklet sends to the app (PearsEngine.kt answers them): Blossom's HTTPS GET/HEAD, done by the app's own HTTPS client.
const HOST = { http: 200 }
const EV = { status: 100, built: 102, warning: 103, fatal: 104, catalog: 105, visual: 106, photo: 107, timeRequest: 108, timeAnswer: 109, successor: 110, stations: 111, mine: 112, release: 113, orbits: 114, room: 115, reaction: 116, handover: 117, talk: 118 }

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
const HEARD_OF_S = 2400 // a listener says that it's there every 30 min, give or take 9
const STARVED_MS = 30000 // sets still to come and no block for this long: the station is dialled even if it's known to be live
const OFF_JITTER_MS = 60000 // after a planned stop, phones look for the station within this long of its return, at random
const SPACE_MS = 10000 // how often the free space is read
const GOSSIP_JITTER_MS = 10000 // a re-look-up on a neighbour's sighting waits uniform 0-10 s
const GOSSIP_MIN_MS = 60000 // and happens at most once a minute
// Neighbours (engine/peers.js): hyperswarm's topic look-ups come first, and listeners heard of through others fill up to NEAR of the places.
// OWN_DIALS of them are always this phone's own choice, so connections made to it can't take every place. Over CROWD times the places, one ends.
const NEAR = 0.75
const OWN_DIALS = 2
const CROWD = 3
const PX_AFTER_MS = 20000 // the topics get this long at the start, or 5 s if they find nobody
const TURN_MAX_MS = 7200000
const OLDER_EDITIONS = 10 // how far back to look for a set list this phone can use
const PHOTOS_BYTES = 100 * 1024 * 1024 // all of a station's artist photos together
// Which source a block comes from (engine/cost.js). A block left to a neighbour is asked for after all once nothing has come for IDLE_MS with nothing
// else to ask for, and the neighbours it was left to aren't counted on for STRIKE_MS.
const IDLE_MS = 5000
const IDLE_METERED_MS = 20000 // on mobile data it's worth waiting longer for a copy over the Wi-Fi
const STRIKE_MS = 600000
const LOOK_BLOCKS = 64 // a look for something to ask for goes past this many blocks of a set left to others or saved, then on to what cheaper sources hold already
const LOOK_AGAIN_MS = 250 // and how soon it looks again after finding nothing
const NEAR_LOOK_MS = 20000 // a phone on a hotspot with nobody near looks again after this, then on a doubling step
const KIND_MS = 2000 // a peer's kind is worked out again after this
const DIAL_SKIP_PEERS = 2 // with this many neighbours connected to the station, don't dial it
// Their word for it isn't signed, so two hostile neighbours could keep a phone from the station for good. It is taken for at most this long
// since the phone last looked for itself: 1 s per listener (so the station and the DHT see about one dial a second, whatever the crowd), kept
// between 10 min and 2 h because the listener count is hearsay too.
const TRUST_MIN_MS = 600000
const TRUST_MAX_MS = 7200000
// Late joiners (BL-036): hyperswarm looks a topic up again only every 10 to 12 min and forgets a peer after 4 failed tries. With fewer than
// FIND_PEERS neighbours and a peer given up on (or no neighbour at all), the catalog topic is looked up sooner, doubling to the usual interval.
const FIND_PEERS = 3
const FIND_MS = 60000
const FIND_MAX_MS = 600000
// Has the station's next key taken over (engine/succession.js)? One DHT look-up an hour, or every 10 min once the station has been out of
// reach that long. The app is told again every 10 min until it follows (it waits while music plays).
const SUCC_MS = 3600000
const SUCC_SOON_MS = 600000
// Find a station (engine/directory.js): the list goes to the app whenever it changes, while the screen is open; at most this long, should the app never say it's closed.
const LIST_OPEN_MS = 600000
const FIND_LIST = 100 // stations sent
let finder = null

/** Looks for stations and tells the app. dir(): the Directory of the moment, or null while the engine starts. */
class Finder {
  constructor (dir) {
    this.dir = dir
    this.said = null
    this.n = 0
    this.until = Date.now() + LIST_OPEN_MS
    this.timer = setInterval(() => this.tick(), 1000)
    this.tick()
  }

  tick () {
    const d = this.dir()
    if (!d) return
    if (Date.now() > this.until) return this.stop()
    if (this.n++ % 5 === 0) d.look()
    const now = d.version + ' ' + d.looking
    if (now === this.said) return
    this.said = now
    const all = d.list(Infinity)
    emit(EV.stations, { looking: d.looking, total: all.length, stations: all.slice(0, FIND_LIST) })
  }

  stop () { clearInterval(this.timer); this.dir()?.save() }
}

/** The list for a phone that has no station yet: a DHT node and nothing else. Gone before the engine proper starts, which has its own. */
const alone = {
  dht: null,
  dir: null,
  start ({ dirs, bootstrap, clockOffsetMs, blocked }) { // the offset as in CMD.prefs: a phone whose clock is hours out would take every record for an old one
    const off = Number.isFinite(clockOffsetMs) ? clockOffsetMs : 0
    if (this.dht || !dirs?.store) return
    const dht = this.dht = new HyperDHT({ bootstrap })
    this.dir = new Directory({ now: () => Date.now() + off, file: dirs.store + '.stations.json', dht: () => dht.destroyed ? null : dht, hidden: (k) => this.blocked.has(k), log: trace })
    this.hide(blocked)
  },
  hide (keys) { if (Array.isArray(keys)) { this.blocked = new Set(keys.map(String)); this.dir?.hiding() } }, // stations the listener has hidden
  blocked: new Set(),
  async stop () {
    const dht = this.dht
    if (!dht) return
    this.dir.close()
    this.dht = this.dir = null
    await dht.destroy({ force: true }).catch(() => {})
  }
}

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
      await alone.stop()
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
      run.wanted = { id: s.it.id, i, at: Date.now() } // playback is waiting for this block: due now, for Blossom's hedge
      const buf = await run.playBlock(s, i)
      split(buf, PACKETS * run.bs) // whole sound packets only: this goes to the audio decoder, and the set's own check comes later
      return req.reply(oneSecond(buf, body.second % run.bs))
    }
    case CMD.prefs: // settings that change live, without a restart
      if (!run && alone.dir) { alone.hide(body.blocked); return reply({}) }
      if (!run) refuse('NOT_STARTED', 'start first')
      if ('showCountry' in body) run.mesh.setShowCountry(body.showCountry)
      if (Array.isArray(body.blocked)) run.mesh.setBlocked(body.blocked.map(String))
      if ('clockOffsetMs' in body) run.mesh.setClockOffset(Number(body.clockOffsetMs))
      if ('blossom' in body) run.bf.phone({ blossomOff: body.blossom === false }) // Settings › Data and sharing › Use Blossom servers
      if ('blossomLeftBytes' in body) run.bf.phone({ meteredLeftBytes: body.blossomLeftBytes == null ? null : Number(body.blossomLeftBytes) })
      if (Array.isArray(body.due)) { run.due = body.due.filter((d) => d && typeof d.id === 'string' && Number.isFinite(d.inS)).slice(0, 16); run.dueAt = Date.now() }
      if ('storageLimitBytes' in body) run.allowSpace(Number(body.storageLimitBytes)) // the listener allows this station more
      return reply({})
    case CMD.react: // a silent reaction from this listener (hand-off 53)
      if (!run) refuse('NOT_STARTED', 'start first')
      if ('clockOffsetMs' in body) run.mesh.setClockOffset(Number(body.clockOffsetMs))
      return reply({ sent: run.mesh.react(body.e | 0) })
    case CMD.want: { // Pass it on (hand-off 53): connect straight to the giver by key, and fetch their set first
      if (!run) refuse('NOT_STARTED', 'start first')
      if (/^[0-9a-f]{64}$/.test(String(body.peer || ''))) { try { run.mesh.swarm.joinPeer(b4a.from(body.peer, 'hex')) } catch {} }
      const s = body.setId ? run.byId?.get(body.setId) : null
      if (s) run.asked = [s, ...run.asked.filter((x) => x !== s)].slice(0, 8)
      return reply({ known: !!s, built: !!s?.builder?.done })
    }
    case CMD.timeAsk: // borrowed flowtime: this phone has no time fit, so ask peers who could lend it
      if (!run) refuse('NOT_STARTED', 'start first')
      return reply({ asked: run.mesh.askTime(body.id) })
    case CMD.timeAnswer: // the app's answer to a peer's question: its UDP time port (the timed exchange is direct UDP, stamped in the app)
      if (!run) refuse('NOT_STARTED', 'start first')
      return reply({ sent: run.mesh.answerTime(body.token, body) })
    case CMD.room: // phones on one Wi-Fi testing together: open or close the room, or send one message (base64) to those connected straight to this one
      if (!run) refuse('NOT_STARTED', 'start first')
      if (typeof body.on === 'boolean') run.mesh.room.on = body.on
      return reply({ sent: typeof body.b === 'string' ? run.mesh.room.send(b4a.from(body.b, 'base64')) : 0 })
    case CMD.stopReport: { // a report of Brocast stopping by itself, which the listener read and sent: straight to the station and nobody else (engine/stops.js)
      if (!run) refuse('NOT_STARTED', 'start first')
      const to = run.toStation()
      return reply({ to: hex(run.stationKey), r: !to ? 'away' : typeof body.text === 'string' ? await sendStop(to, body.text) : 'refused' })
    }
    case CMD.network: // the phone's default network changed (PearsEngine.kt): rebind the swarm's sockets and look again
      run?.networkChanged(String(body.why || 'network change'))
      return reply({})
    case CMD.lookNow: // the Swarm screen was opened (PearsEngine.kt): look for the station and neighbours now, not at the backoff's time
      run?.lookNow()
      return reply({})
    case CMD.find: // Find a station is open or closed. Before start, too: a listener with no station yet
      finder?.stop()
      finder = null
      if (body.on === false) { await alone.stop(); return reply({}) }
      if (state.stopping) return reply({})
      if (!state.started) alone.start(body)
      finder = new Finder(() => run ? run.mesh.dir : alone.dir)
      return reply({})
    case CMD.mine: // the listener's own station (engine/publisher.js)
      return reply((await mine(body)) ?? {})
    case CMD.stop:
      finder?.stop()
      await alone.stop()
      if (run) await run.stop()
      reply({})
      return
    default:
      refuse('BAD_REQUEST', 'unknown command ' + req.command)
  }
})

/**
 * The listener's own station. The app keeps the secret (32 bytes, hex) and gives it with open. new, key, words and secret need no engine running, and are
 * for the listener's own identity too (docs/keys.md): kind 'listener', which also gives it a person's nym.
 * An error's code says what is wrong (publisher.js); the app has the words for the listener.
 */
async function mine (b) {
  const about = (secret) => { const key = hex(keysFromSeed(b4a.from(secret, 'hex')).keyPair.publicKey); return { secret, key, nym: b.kind === 'listener' ? personNym(key) : stationNym(key) } }
  if (b.op === 'new') { // docs/keys.md. The report has the sources' names and sizes, never their values.
    const { seed, report } = mixSeed((b.sources ?? []).map((s) => ({ name: String(s.name), bytes: b4a.from(String(s.hex), 'hex') })))
    return { ...about(hex(seed)), report }
  }
  if (b.op === 'key') return about(String(b.secret))
  if (b.op === 'words') return { words: wordsOf(String(b.secret), b.kind) }
  if (b.op === 'secret') return about(secretOf(String(b.words), b.kind)) // from the 24 words; throws WORDS with what's wrong
  const bad = (code, text) => { const e = new Error(text); e.code = code; return e }
  if (!run) throw bad('NOT_STARTED', 'start first')
  if (b.op === 'open') { await run.openMine(String(b.secret)); return run.mine.status() }
  switch (b.op) { // a co-host's phone gets the station's key (engine/handover.js); what happens comes as events
    case 'give': return await run.give(String(b.secret), b.about)
    case 'giveStop': run.giver.stop(); return
    case 'take': if (!run.takeFrom(String(b.link))) throw bad('LINK', 'not a co-host code'); return
    case 'digits': return { sent: run.taker.digits(b.digits) }
    case 'takeStop': run.taker.stop(); return
  }
  const m = run.mine
  if (!m) throw bad('NOT_OPEN', 'open the station first')
  switch (b.op) {
    case 'about': m.setAbout(b.about ?? {}); break
    case 'add': return { no: m.add(b) }
    case 'edit': m.edit(b.no, b); break
    case 'photo': await m.setPhoto(b.no, b.files ?? null, b.tag ?? null); return { ok: true }
    case 'remove': m.remove(b.no); break
    case 'order': m.setOrder(Array.isArray(b.ids) ? b.ids : []); break
    case 'publish':
      if ('clockOffsetMs' in b) run.mesh.setClockOffset(Number(b.clockOffsetMs)) // the order's start is worked out from the time now
      return await m.publish({ atMs: b.atMs ?? null, message: String(b.message ?? '') })
    case 'rebase': return m.rebase()
    case 'off': m.stop(b.minutes ?? null); break
    case 'on': m.start(); break
    case 'close': await run.closeMine(); return
    case 'status': break
    default: throw bad('BAD_REQUEST', 'unknown: ' + b.op)
  }
  return m.status()
}

/**
 * fetch for engine/blossom.js, through the app (HOST.http): only GET or HEAD, only https, no auth, no cookies; the app refuses it in Privacy
 * mode or with "Use Blossom servers" off. Answer: u32 LE header length, the header JSON { status, headers }, then the body.
 */
async function hostFetch (url, opts = {}) {
  const req = rpc.request(HOST.http)
  req.send(JSON.stringify({ url: String(url), method: opts.method === 'HEAD' ? 'HEAD' : 'GET', timeoutMs: 60000, maxBytes: 32 * 1024 * 1024 }))
  const buf = b4a.from(await req.reply())
  const n = buf.readUInt32LE(0)
  const head = JSON.parse(b4a.toString(buf.subarray(4, 4 + n)))
  const body = buf.subarray(4 + n)
  const h = new Map(Object.entries(head.headers || {}).map(([k, v]) => [k.toLowerCase(), String(v)]))
  return {
    ok: head.status >= 200 && head.status < 300,
    status: head.status,
    headers: { get: (k) => h.get(String(k).toLowerCase()) ?? null },
    arrayBuffer: async () => body.buffer.slice(body.byteOffset, body.byteOffset + body.byteLength),
    text: async () => b4a.toString(body),
    json: async () => JSON.parse(b4a.toString(body))
  }
}

/** The [k]th 1 s block of a longer block: 50 packets, each a 2-byte little-endian length and its bytes (engine/blocks.js). */
function oneSecond (buf, k) {
  let at = 0
  const skip = (n) => { for (let p = 0; p < n; p++) at += 2 + buf.readUInt16LE(at) }
  skip(k * PACKETS)
  const from = at
  skip(PACKETS)
  return buf.subarray(from, at)
}

/** Diagnostics for adb (logcat tag Brocast, 'Mesh:'); added 15 Nov when a phone on store Wi-Fi never reached the station. */
const trace = (text) => emit(EV.warning, { code: 'TRACE', text })
faults.onfault = (text) => { if (faults.n <= 20) trace('a message was dropped: ' + text) }

/** Conn trace lines, with PEER_NOT_FOUND quietened (user 26 Dec: peers come and go): a peer's first one is logged, repeats within
 * NOT_FOUND_QUIET_MS are only counted, and the count rides on that peer's next logged line ('missed'). Other outcomes log as before. */
const NOT_FOUND_QUIET_MS = 10 * 60 * 1000
const notFound = new Map() // peer -> { since, n }
const traceConn = (r) => {
  // nat: this phone's NAT; punches: which punch counters moved during the attempt (other attempts at the same time count too); back: a dial-back.
  // How to read a HOLEPUNCH_ABORTED: docs/cross-network-links.md.
  const punches = r.punches && Object.keys(r.punches).length ? r.punches : undefined
  const line = { peer: r.peer, side: r.side, outcome: r.outcome, path: r.path, ms: r.ms, relay: r.relay || undefined, nat: r.nat, punches, back: r.back }
  const q = notFound.get(r.peer)
  if (r.outcome === 'PEER_NOT_FOUND') {
    const now = Date.now()
    if (q && now - q.since < NOT_FOUND_QUIET_MS) { q.n++; return }
    if (q && q.n) line.missed = q.n
    notFound.set(r.peer, { since: now, n: 0 })
    if (notFound.size > 500) notFound.delete(notFound.keys().next().value) // oldest peer first
  } else if (q) {
    if (q.n) line.missed = q.n
    notFound.delete(r.peer)
  }
  trace('conn ' + JSON.stringify(line))
}

class Run {
  constructor ({ seed, stationKey, dirs, profile: prof = 'balanced', lan = true, relayThrough, share = true, count = true, privacy, announce = {}, showCountry = false, countryTable = null, blocked = [], app = '', appCode = 0, bootstrap, blossom = true, blossomLeftBytes = null, storageLimitBytes, metered = false, linkKinds = null, mine = null, orbits = false, maxPeers = null, near = null }) {
    this.p = profile(prof, maxPeers > 0 ? { maxPeers: Number(maxPeers) } : {}) // maxPeers: from a computer's keeper (keeper/keep.js)
    // share: false is receive-only (mobile data without the listener's opt-in): never announced, and each block is cleared once it's in the built
    // file, so there's nothing to upload (step 0's copy and clear: 0 bytes up).
    this.share = share
    this.orbits = orbits === true // BL-170, not finished: off unless the app asks
    // Privacy mode: the app sends count: false for it (PearsEngine.kt), so that's the default. announce: beacon timings, laptop tests only.
    this.privacy = privacy ?? !count
    // On a hotspot, or giving one (question 15, 27 Dec 2026): near is the Wi-Fi's own networks, ["192.168.43.0/24"], from the app. What this phone fetches is
    // kept, and goes to phones on that Wi-Fi only, which costs nobody data; everyone else is told that it gives nothing (guard.js).
    this.near = share || this.privacy || !Array.isArray(near) ? [] : near.map(net4).filter(Boolean).slice(0, 4)
    this.sharesNear = this.near.length > 0
    this.keeps = share || this.sharesNear
    this.small = new Set() // discovery keys of set lists, which everyone may have
    this.annOpts = { ...ANNOUNCE, ...announce }
    this.ann = { catalog: false, station: false, beacon: false, why: 'starting' }
    this.dirs = dirs
    this.stationKey = b4a.from(stationKey, 'hex')
    this.mesh = new Mesh({
      dir: dirs.store, seed: b4a.from(seed, 'hex'), maxPeers: this.p.maxPeers, maxConns: CROWD * this.p.maxPeers, peersFile: this.privacy ? null : dirs.store + '.peers.json', stationsFile: dirs.store + '.stations.json', releasesFile: dirs.store + '.release.json', orbitsFile: this.orbits ? dirs.store + '.orbits.bin' : null, talkFile: dirs.store + '.chat.json', lan, bootstrap, // bootstrap: laptop testnet only; phones use the public DHT
      // The store has a key of its own, made with it, not the identity's: the cores this phone writes (its own station's sets and set list) go on when the
      // listener changes identity, and a second phone with the same 24 words can never write to the same cores, which would break them for good.
      keepStore: true,
      relayThrough: relayThrough ? b4a.from(relayThrough, 'hex') : null,
      onconn: traceConn,
      onlog: trace
    })
    if (this.sharesNear) this.mesh.mute = (conn, id) => !this.isNear(conn) && !this.small.has(hex(id))
    // The station's Keet conversation, to read in the app (engine/talk.js): all of it at every change; null when another station is followed.
    this.mesh.talk.ontalk = (t) => emit(EV.talk, { talk: t })
    this.mesh.heart.follow(hex(this.stationKey))
    this.mesh.heart.onbeat = (from, was) => this.beat(from, was)
    this.mesh.keep = (k) => this.isStation(k)
    this.mesh.gave = (k) => this.byPeer.get(k)?.rx ?? 0
    this.mesh.px.room = () => this.room()
    this.mesh.dir.answers = () => this.share // on mobile data it sends nobody the list
    this.mesh.px.full = (group) => !group.startsWith('lan ') && [...this.mesh.heart.links].filter((l) => l.group === group).length >= Math.ceil(this.p.maxPeers / 2)
    this.startedAt = Date.now()
    this.mesh.dialBack.skip.add(hex(this.stationKey)) // the station has its own ladder here: watch(), resolve() and dial()
    // The nym, derived from this phone's public key (never sent), and the listener count: this phone joins the
    // gossiped sketch unless counting is off (Privacy mode), and passes on what it hears either way.
    const pk = this.mesh.keyPair.publicKey
    this.nym = personNym(hex(pk))
    // Blossom (h73 §9): the last source, after this phone, nearby and internet listeners and the station. Off in Privacy mode and with
    // "Use Blossom servers" off; HTTPS goes through the app (hostFetch), and every block is checked as a mesh block is.
    this.bf = new BlossomFetcher({ fetch: hostFetch, phoneKey: pk, log: trace })
    this.bf.phone({ privacy: this.privacy, blossomOff: blossom === false, meteredLeftBytes: blossomLeftBytes == null ? null : Number(blossomLeftBytes) })
    this.due = [] // from the app every 5 s: [{ id, inS }], when each set's first second is heard
    this.dueAt = 0
    this.wanted = null
    this.asked = [] // sets the listener asked for (Pass it on), the last first
    this.gotAt = now() // when a block last arrived
    this.beatAt = 0 // when a new beat of the station's last came, from anyone
    this.beatFrom = null // 'station' or 'listener'
    // Storage (engine/space.js): room is always left on the phone, and one station gets so much of it until the listener allows more.
    this.space = new Space({ dirs: [dirs.music, dirs.store], limit: storageLimitBytes > 0 ? Number(storageLimitBytes) : undefined })
    this.listed = new Map() // set id -> its bytes in the library list
    this.reading = Promise.resolve()
    // What the fetch order looks at: a set that may not be fetched, or a block on its way, needs no asking.
    this.view = {
      done: (s) => s.builder.done || !this.space.may(s.it.id),
      has: (s, i) => s.have[i] === 1 || (i >= s.skipFrom && i < s.skipTo) || this.inflight.has(s.n + ':' + i),
      visBlocks: (s) => s.vis && !s.vis.done && this.space.may(s.it.id) ? s.vis.blocks : 0,
      visHas: (s, i) => s.vis.held.has(i) || (i >= s.vis.skipFrom && i < s.vis.skipTo) || this.inflight.has('v' + s.n + ':' + i)
    }
    if (count) this.mesh.sketch.count(pk)
    this.mesh.setShowCountry(showCountry)
    this.mesh.setBlocked(blocked)
    // Silent reactions (hand-off 53): the last minute's, summed per emoji; the newest few with their sender's short key, for Swarm's pulses.
    this.reactions = []
    // Each one also goes to the app's own log (ReactLog.kt): how many phones it was sent to, or how it came.
    this.mesh.onreaction = (k, e, mine, how) => { emit(EV.reaction, { what: mine ? 'sent' : 'seen', e, nym: mine ? null : personNym(k), ...how }); this.reactions.push({ k: k.slice(0, 8), e, at: Date.now(), mine }); if (this.reactions.length > 5000) this.reactions.splice(0, 1000) }
    // Borrowed flowtime: questions and answers go straight to the app; answers carry the peer's address, path and UDP time port.
    this.mesh.ontimerequest = (token) => emit(EV.timeRequest, { token })
    this.mesh.ontimeanswer = (a) => emit(EV.timeAnswer, a)
    // From whom: the key the connection proved, and the nym worked out from it (never sent).
    this.mesh.room.onmessage = (b, k, h) => { const key = b4a.toString(k, 'hex'); emit(EV.room, { b: b4a.toString(b, 'base64'), k: key, nym: personNym(key), h }) }
    // A refused reaction is traced (at most once a minute per reason and sender), so a wrong phone clock shows in logcat.
    this.dropTraced = new Map()
    this.mesh.ondrop = (reason, k, skew, e) => {
      const id = reason + ':' + k; const t = Date.now()
      if (t - (this.dropTraced.get(id) || 0) < 60000) return
      this.dropTraced.set(id, t)
      if (this.dropTraced.size > 500) this.dropTraced.clear()
      emit(EV.reaction, { what: 'refused', e, nym: null, took: skew, why: reason })
      trace('reaction dropped ' + JSON.stringify({ reason, from: k, skewMs: skew, clockOffsetMs: this.mesh.clockOffsetMs }))
    }
    // Where blocks come from (engine/cost.js): this phone's own link, each peer's kind, how fast each has been, and who is waited for.
    this.metered = metered === true
    this.filling = true // on mobile data: fetching up to METERED_S ahead, or waiting to top up (engine/order.js)
    this.kinds = linkKinds // { hex key: kind }: laptop tests only, where every address is this computer's
    this.word = word(hex(pk))
    this.kindSeen = new Map() // hex key -> { kind, at }
    this.peerKey = new WeakMap() // replicator peer -> hex key
    this.pace = new Pace()
    this.struck = new Map() // hex key -> until when it isn't waited for
    this.from = Object.fromEntries(KINDS.map((k) => [k, 0])) // bytes of music and visuals by kind of source
    this.waitSince = now()
    this.lookAt = 0
    // The hello (hand-off 46): app and engine versions, and how much of the library it holds, refreshed every 10 s.
    this.helloBase = { app: String(app).slice(0, 32), engine: String(ENGINE.version) }
    this.mesh.setHello({ ...this.helloBase, heldPct: null, net: this.link() })
    this.helloTimer = setInterval(() => this.sendHello(), 10000)
    try { this.countries = countryTable ? Countries.load(countryTable) : null } catch (e) { this.countries = null; emit(EV.warning, { code: 'COUNTRIES', text: String(e) }) }
    this.gossip = setInterval(() => this.mesh.gossip(), 2000)
    this.srcTimer = setInterval(() => { for (const s of this.sets ?? []) s.src.flush() }, 5000)
    this.rate = { at: now(), byPeer: new Map() } // last snapshot's totals, for kb/s
    this.held = new Set()
    this.inflight = new Map()
    this.guess = new Set() // those of them that nobody was known to hold when asked for
    this.byPeer = new Map()
    this.sets = []
    this.byId = new Map()
    this.phase = 'finding station'
    this.restartStatus()
    this.main().catch((e) => { if (!state.stopping) fail('RUN', e) })
    // What the release list says to this version of the app: now, if there's a list, and whenever a newer one comes. The app does the rest.
    const release = (list) => emit(EV.release, { code: appCode, ...saysTo(list, Number(appCode), this.mesh._now() / 1000) })
    this.mesh.releases.onlist = release
    if (this.mesh.releases.list) release(this.mesh.releases.list)
    // Where the satellites are, for a phone that hears only a few of them.
    if (this.mesh.orbits) {
      this.mesh.orbits.onorbits = (made, body) => emit(EV.orbits, { made, body: b4a.toString(body, 'base64') })
      this.mesh.orbits.followed()
    }
    if (mine?.secret) this.openMine(String(mine.secret)).catch((e) => trace('own station: ' + (e?.message || e)))
  }

  async main () {
    const dht = this.mesh.swarm.dht
    // Not awaited: a phone with the record cached and the catalog on it starts at once, network or not.
    dht.ready().then(() => trace('dht ready: ' + JSON.stringify({ host: dht.host, port: dht.port, firewalled: dht.firewalled, randomized: dht.randomized, share: this.share, relay: !!this.mesh.relayKey })), () => {})
    // The station's pointer record (user, 28 Nov: peers needn't wait on the station): the phone's cached copy, the DHT's, or any peer's
    // from its hello. Every copy is checked against the station key's signature (pointer.js) and the newest is kept.
    this.pointer = new StationPointer(this.stationKey, this.dirs.store + '.station.json')
    this.recordFound = new Promise((resolve) => { this._recordFound = resolve })
    if (!this.pointer.rec) { const p = this.mesh.dir.record(hex(this.stationKey)); if (p) this.pointer.offer(p, 'the list of stations') }
    this.succession = new Succession(this.dirs.store + '.succession.json')
    this.before = this.succession.before(hex(this.stationKey)) // this station took over from one the listener had: its record is already here
    if (this.before) this.pointer.offer(this.before.taken, 'the takeover')
    this.mesh.onstation = (packed, from) => {
      if (packed.key !== hex(this.stationKey)) { this.succeed(packed, 'peer ' + from.slice(0, 8)); return }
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
    this.lookedAt = Date.now() // when this phone last looked for the station itself, or was connected to it
    this.backoff = RESOLVE_FIRST_MS
    this.nextResolve = Date.now() + jitter(RESOLVE_FIRST_MS)
    // Station sightings (28 Nov: phones re-found a restarted station only at their 450 s re-look-up): see heard().
    this.peerSeen = new Map() // peer key -> { at: when it last knew the station live, up: connected to it now }
    this.mesh.onhello = (k, m) => this.heard(k, m)
    this.mesh.swarm.on('connection', (conn) => { if (this.isStation(hex(conn.remotePublicKey))) this.sawStation() })
    const told = (from) => (m) => { emit(EV.handover, { from, ...m }); trace('handover, ' + from + ': ' + m.state + (m.why ? ', ' + m.why : '')) } // never the digits or the key
    const me = this.mesh.keyPair.publicKey
    this.giver = new Giver({ me: hex(me), nymOf: personNym, told: told('give') })
    this.taker = new Taker({
      connect: (k) => { this.mesh.swarm.joinPeer(b4a.from(k, 'hex')); for (const conn of this.mesh.swarm.connections) this.taker.attach(conn) },
      leave: (k) => { if (!this.isStation(k)) this.mesh.swarm.leavePeer(b4a.from(k, 'hex')) },
      keyOf: (secret) => hex(keysFromSeed(b4a.from(secret, 'hex')).keyPair.publicKey),
      told: (m) => told('take')(m.state === 'reaching' ? { ...m, me: this.nym } : m)
    })
    this.mesh.swarm.on('connection', (conn) => { if (!conn.destroying) { this.giver.attach(conn); this.taker.attach(conn) } })
    this.watchdog = setInterval(() => this.watch(), 5000)
    this.lookup()
    await Promise.race([this.recordFound, new Promise((resolve) => { this._stopped = resolve })])
    if (state.stopping) return
    this.phase = 'getting the set list'
    await this.followCatalog()
    if (!(await this.firstEdition())) return
    this.window = Math.max(2, Math.round(16 / this.bs)) // in flight by bytes, about 300 KB
    this.spaceTimer = setInterval(() => this.checkSpace(), SPACE_MS)
    this.pump = setInterval(() => this.fetchMore(), 50)
    this.fetchMore()
    this.lastPeerAt = Date.now() // the catalog is known from here: the cold-start clock starts
    this.scheduleBlossom(jitter(ROUND_S * 1000))
  }

  /**
   * Opens the catalog the station's record names, and joins its topic. The record can come to name another one: each device that runs a station
   * writes its own (engine/publisher.js), so when a co-host publishes, or the station moves to a new computer, phones go over to that device's
   * list. The sets are cores of their own, so what's here stays, and so does the timeline until the new list arrives. One at a time.
   */
  followCatalog () {
    const r = (this.following ?? Promise.resolve()).then(() => this._followCatalog())
    this.following = r.catch((e) => { if (!state.stopping) trace('set list not opened: ' + (e?.message || e)) })
    return r
  }

  async _followCatalog () {
    const want = this.pointer.rec.catalog
    const old = this.catalog
    if (state.stopping || (old && hex(old.key) === want)) return
    const core = this.mesh.store.get({ key: b4a.from(want, 'hex') })
    await core.ready()
    if (state.stopping) return
    this.giveOut(core)
    this.catalog = core
    this.edition = null // another catalog's numbers may be the same
    this.badEdition = null
    // Gossip evidence: which peer each catalog block came from (the 'download' event's `from` is the replicating peer).
    this.catalogFrom = new Map()
    core.on('download', (index, byteLength, from) => {
      const k = from?.remotePublicKey ? hex(from.remotePublicKey) : null
      if (k && core === this.catalog) { this.catalogFrom.set(index, k); if (this.catalogFrom.size > 50) this.catalogFrom.delete(this.catalogFrom.keys().next().value) }
    })
    // A newer edition (new sets, a new list) is read as soon as it arrives, from the station or any peer that has it. The first is firstEdition's.
    core.on('append', () => { if (core === this.catalog && !this.first) this.readEdition().catch((e) => { if (core === this.catalog) fail('CATALOG', e) }) })
    this.applyAnnounce()
    const found = this.mesh.store.findingPeers()
    this.catalogSession = this.mesh.swarm.join(topic(core.key), { server: this.ann.catalog, client: true })
    this.mesh.swarm.flush().then(found, found)
    trace('joined the catalog topic; waiting for the set list')
    if (!old) return
    trace('the station goes on with another set list: ' + want.slice(0, 8) + ', not ' + hex(old.key).slice(0, 8))
    this.mesh.swarm.leave(topic(old.key)).catch(() => {})
    old.close().catch(() => {})
    this.firstEdition().catch((e) => { if (!state.stopping) trace('set list: ' + (e?.message || e)) })
  }

  /**
   * Waits for a set list this phone can use, and reads it. True once there is one. Over a slow path (a relay) the first update can finish before the
   * station has sent any of it (15 Nov), so it asks until there's something. A catalog already on the phone is read at once, with no network.
   */
  firstEdition () {
    this.first ??= (async () => {
      while (!state.stopping) {
        const c = this.catalog // it may be another by the time this one answers
        if (c.length === 0) await c.update({ wait: true }).catch(() => {})
        let read = false
        if (c === this.catalog && c.length > 0) {
          trace('set list: ' + c.length + ' editions')
          try { read = await this.readEdition() } catch (e) { if (c === this.catalog) throw e }
        }
        if (read && c === this.catalog) return true
        if (c === this.catalog) await new Promise((resolve) => setTimeout(resolve, c.length ? 5000 : 1000))
      }
      return false
    })().finally(() => { this.first = null })
    return this.first
  }

  /** The listener's own station (engine/publisher.js): its sets can be got ready whatever is playing; it's on air only while this engine follows it. */
  async openMine (secret) {
    if (!/^[0-9a-f]{64}$/.test(secret)) { const e = new Error('a station secret is 64 hex digits'); e.code = 'SECRET'; throw e }
    const { keyPair } = keysFromSeed(b4a.from(secret, 'hex'))
    const key = hex(keyPair.publicKey)
    if (this.mine?.key === key) return
    await this.closeMine()
    const tuned = key === hex(this.stationKey)
    this.mine = new Publisher({
      keyPair,
      dir: this.dirs.store + '.mine/' + key.slice(0, 16),
      host: {
        mesh: this.mesh, store: this.mesh.store, music: this.dirs.music, me: hex(this.mesh.keyPair.publicKey), log: trace,
        now: () => this.mesh._now(),
        shares: () => this.share && !this.privacy,
        room: (bytes) => { const free = freeBytes([this.dirs.music, this.dirs.store]); return free === null || free - bytes > this.space.floor },
        current: () => tuned && this.pointer ? { packed: this.pointer.packed(), rec: this.pointer.rec, ed: this.catalog && this.pointer.rec && hex(this.catalog.key) === this.pointer.rec.catalog && this.edition != null ? this.ed : null, edAt: this.edAt ?? 0 } : null,
        peers: (core) => this.sets.find((s) => s.it.core === core)?.core.replicator?.peers ?? [],
        take: (packed) => { if (this.pointer?.offer(packed, 'this phone')) this.adopt() },
        told: (status) => emit(EV.mine, status)
      }
    })
    if (tuned) await this.mine.resume()
    if (this.sharesNear) this.mine.catalog.ready().then(() => { if (this.mine) this.giveOut(this.mine.catalog) }, () => {})
  }

  /** A code for a co-host's phone: { link, ms }. This phone has to be one that can be reached, also when it only receives. */
  async give (secret, about) {
    if (!/^[0-9a-f]{64}$/.test(secret)) { const e = new Error('a station secret is 64 hex digits'); e.code = 'SECRET'; throw e }
    await this.mesh.swarm.listen()
    return this.giver.start({ secret, about, key: hex(keysFromSeed(b4a.from(secret, 'hex')).keyPair.publicKey) })
  }

  takeFrom (link) { return this.taker.start(link) }

  async closeMine () {
    const m = this.mine
    this.mine = null
    await m?.close()
  }

  /** The next Blossom round in [ms]. */
  scheduleBlossom (ms) {
    clearTimeout(this.blossomTimer)
    if (state.stopping) return
    this.blossomTimer = setTimeout(() => {
      this.blossomRound().then((go) => this.scheduleBlossom(go ? 1000 : jitter(ROUND_S * 1000)), (e) => { trace('blossom round: ' + (e?.message || e)); this.scheduleBlossom(jitter(ROUND_S * 1000)) })
    }, ms)
  }

  /**
   * The sets that need a block, most urgent first, for BlossomFetcher.round: the block playback is waiting for, then the app's due sets
   * (PearsEngine sends { id, inS }: seconds until the set's first second is heard, negative while it plays), then any other set not whole
   * (cold start only: no secondsAhead).
   */
  blossomCands () {
    const t = Date.now()
    const out = []
    const seen = new Set()
    const firstMissing = (s, from) => { for (let i = Math.max(0, from); i < s.blocks; i++) if (!s.have[i]) return i; return -1 }
    const add = (s, need, secondsAhead) => {
      if (!s || s.builder.done || seen.has(s) || need < 0 || !this.space.may(s.it.id)) return
      seen.add(s)
      out.push({ id: s.it.id, item: s.it, core: s.core, need, secondsAhead, stalledS: (now() - s.progressAt) / 1000, vis: s.vis && !s.vis.done ? s.vis.core : null, s })
    }
    if (this.wanted && t - this.wanted.at < 10000) { const s = this.byId.get(this.wanted.id); if (s && !s.have[this.wanted.i]) add(s, this.wanted.i, 0) }
    for (const d of this.dueNow()) {
      const need = firstMissing(d.s, firstBlock(d, this.bs))
      add(d.s, need, need < 0 ? null : Math.max(0, d.inS + need * this.bs))
    }
    for (const s of this.todo ?? []) add(s, firstMissing(s, 0), null)
    return out
  }

  /** One round: at most one chunk from Blossom; its blocks are logged as from Blossom · <domain> and built like any others. True if one came. */
  async blossomRound () {
    if (state.stopping || !this.edition) return false
    const conns = this.mesh.swarm.connections.size
    if (conns > 0) this.lastPeerAt = Date.now()
    const cands = this.blossomCands()
    if (!cands.length) return false
    const r = await this.bf.round(cands, { peers: conns, noPeerS: (Date.now() - this.lastPeerAt) / 1000, N: Math.max(1, Math.round(this.mesh.sketch.estimate()) || 1) })
    if (!r.go || state.stopping) return false
    const s = this.byId.get(r.id)
    if (!s) return true
    const src = 'blossom:' + r.host
    for (let i = r.from; i < r.from + r.count; i++) {
      if (s.have[i]) continue
      s.src.record(i, src, r.ms, () => ({ nym: null, country: 'unknown', route: 'blossom', station: false, blossom: r.host }))
      this.got(s, i)
    }
    s.progressAt = now()
    if (r.visual && s.vis) for (let i = 0; i < s.vis.blocks; i++) this.gotVisual(s, s.vis, i)
    this.sendStatus()
    return true
  }

  /** A newer checked record is in hand: pass it on in the hello, announce as a holder (applyAnnounce), and let main open the catalog. */
  adopt () {
    const r = this.pointer.rec
    trace('station record ' + r.seq + ' from ' + this.pointer.source + ': catalog ' + r.catalog.slice(0, 8))
    if (this.catalog && hex(this.catalog.key) !== r.catalog) this.followCatalog().catch(() => {})
    this.mesh.setStation(this.pointer.packed(), this.before?.old)
    if (r.chain) this.chainAt ??= Date.now() // since when beats could have been heard
    if (this.pointer.source.startsWith('peer') && this.mesh.heart.live()) this.beatAt = Date.now() // signed minutes ago: as good as a beat
    this.pinNext(r)
    this.applyAnnounce()
    this._recordFound()
    this.dialLater('station record ' + r.seq)
    this.mine?.heard(this.pointer.packed()) // the listener's own station: another device of theirs may have published
  }

  /**
   * Who this phone announces as (policy.js announcing: every sharer, in any profile; a receive-only phone only as a beacon while it has no
   * neighbours), applied to the topics when that changes. On each new record and every 5 s from watch().
   */
  applyAnnounce () {
    if (state.stopping) return
    this.meet()
    const t = Date.now()
    const n = this.neighbours().length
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

  /** The station's record names the key that will take over: the first one seen is kept, and any other is ignored (engine/succession.js). */
  pinNext (r) {
    if (!r.next) return
    const p = this.succession.pin(hex(this.stationKey), r.next, this.pointer.packed())
    if (p === 'new') { trace('the station named its next key: ' + r.next.slice(0, 8)); this.succAt = Date.now() + jitter(5000) }
    if (p === 'other') trace('the station names another next key, ' + r.next.slice(0, 8) + ': ignored, this phone keeps the first')
  }

  /** From watch(): when it's time, asks the DHT whether the station's next key has taken over, or tells the app again that it has. */
  async checkSuccessor () {
    const me = hex(this.stationKey)
    const next = this.succession.nextOf(me)
    const t = Date.now()
    if (!next || this.askingNext) return
    this.succAt ??= t + jitter(5000)
    if (this.succAt - t > 2 * SUCC_MS) this.succAt = t // the clock went back
    if (t < this.succAt) return
    const moved = this.succession.movedTo(me)
    this.succAt = t + jitter(moved || t - this.stationUpAt > SUCC_SOON_MS ? SUCC_SOON_MS : SUCC_MS)
    if (moved) { this.tellMoved(moved); return }
    this.askingNext = true
    try {
      const key = b4a.from(next, 'hex')
      const r = await this.mesh.swarm.dht.mutableGet(key)
      if (r && !state.stopping) this.succeed(packRecord(key, r), 'dht')
    } catch {} finally { this.askingNext = false }
  }

  /** A record that may be the next key taking over, from the DHT or a peer's hello: checked, kept, and the app told once. */
  succeed (packed, source) {
    const me = hex(this.stationKey)
    const was = this.succession.movedTo(me)
    if (!this.succession.take(me, packed) || was) return
    trace('the station moved to its next key ' + packed.key.slice(0, 8) + ' (from ' + source + ')')
    this.succAt = Date.now() + jitter(SUCC_SOON_MS)
    this.tellMoved(packed.key)
  }

  tellMoved (to) { emit(EV.successor, { from: hex(this.stationKey), to, nym: stationNym(to), foretold: this.succession.foretold(hex(this.stationKey)) }) }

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

  /** How many more neighbours to look for among the listeners heard of (engine/peers.js). */
  room () {
    const conns = this.neighbours()
    const up = Date.now() - this.startedAt
    if (state.stopping || this.restarting || (up >= 0 && up < (conns.length ? PX_AFTER_MS : 5000))) return 0
    return Math.max(Math.ceil(NEAR * this.p.maxPeers) - conns.length, OWN_DIALS - conns.filter((c) => c.isInitiator).length)
  }

  /**
   * Every place is taken and none of these neighbours has passed on a beat for a while: the station may be off, or they may be keeping it from this
   * phone. One of those that gave the least makes way, and the topic is looked up again. The wait doubles, so a station that is off for the night
   * costs little. With places free there's no need: others are looked for anyway.
   */
  turnOver (t) {
    const chain = this.mesh.heart.chain
    if (!chain || this.mesh.heart.live() !== false) { this.turnAt = null; return }
    if (this.turnAt == null || this.turnAt - t > 2 * TURN_MAX_MS) { this.turnStep = 1000 * chain.c.iv; this.turnAt = t + jitter(this.turnStep); return }
    if (t < this.turnAt) return
    this.turnStep = Math.min(Math.max(2 * this.turnStep, 3000 * chain.c.iv), TURN_MAX_MS)
    this.turnAt = t + jitter(this.turnStep)
    const swarm = this.mesh.swarm
    if (swarm.connections.size < swarm.maxPeers) return
    const far = this.neighbours().filter((c) => !groupOf(c.rawStream?.remoteHost, c.brocastPath).startsWith('lan '))
      .sort((a, b) => this.mesh.gave(hex(a.remotePublicKey)) - this.mesh.gave(hex(b.remotePublicKey)))
    const conn = far[Math.floor(Math.random() * Math.ceil(far.length / 2))]
    if (!conn) return
    const k = hex(conn.remotePublicKey)
    trace('no beat from any of ' + swarm.connections.size + ' neighbours: ' + k.slice(0, 8) + ' makes way for another')
    swarm.peers.get(k)?.reconnect(false)
    conn.destroy()
    this.catalogSession?.refresh().catch(() => {})
  }

  /** The connection to the station itself, or null while there's none. */
  toStation () {
    for (const conn of this.mesh.swarm.connections) if (!conn.destroying && b4a.equals(conn.remotePublicKey, this.stationKey)) return conn
    return null
  }

  /**
   * Whether [k] (hex) is the station itself: its key, or a device its signed set list names as holding all of it. A station run from a phone
   * (engine/publisher.js) goes about under that phone's own key.
   */
  isStation (k) { return k === hex(this.stationKey) || !!this.seeds?.has(k) }

  /** Whether peer [k] is a listener's phone: not the station, and not a computer that keeps one on air (keeper/keep.js says so in its hello). */
  isPerson (k) { return !this.isStation(k) && this.mesh.peerInfo.get(k)?.app !== 'keeper' }

  /** What the swarm calls peer [k], from its key alone. What only a person's phone sends (reactions, the room, the time, the handover) is always a person's. */
  nameOf (k) { return this.isPerson(k) ? personNym(k) : stationNym(k) }

  /** The connections to other listeners. */
  neighbours () { return [...this.mesh.swarm.connections].filter((c) => !this.isStation(hex(c.remotePublicKey))) }

  stationConnected () { return [...this.mesh.swarm.connections].some((c) => this.isStation(hex(c.remotePublicKey))) }

  /** The hello: versions, how much of the library is held, and the station sighting (how long ago, and whether connected to it now). */
  sendHello () {
    const heldPct = this.total ? Math.floor((100 * this.held.size) / this.total) : (this.phase === 'all sets held' ? 100 : null)
    // What others may tell of this phone (engine/peers.js): only while it can be connected to, and never in Privacy mode. On mobile data without
    // sharing it isn't sent anyone else's either.
    this.mesh.px.setAbout(!this.privacy && (this.ann.catalog || this.ann.station) ? { shares: this.share, held: heldPct ?? 0, cc: this.ownCountry() } : null, this.share)
    this.mesh.setHello({ ...this.helloBase, heldPct, net: this.link(), seen: this.sightingAt ? Date.now() - this.sightingAt : null, up: this.stationKey && this.mesh.swarm ? this.stationConnected() : false })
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

  /**
   * A beat of the station's own (engine/gossip.js), through any neighbour: proof that it's up, so there's no need to dial it to find out (resolve).
   * Only the first after a silence counts as a sighting for the hello: one for each beat would set older engines looking every two minutes.
   */
  beat (from, was) {
    this.beatAt = Date.now()
    this.beatFrom = this.isStation(from) ? 'station' : 'listener'
    if (was || this.mesh.heart.live() !== true) return
    trace('the station is live, by its beat ' + this.mesh.heart.chain.i + ' from ' + from.slice(0, 8))
    this.sightingAt = Date.now()
    this.sendHello()
  }

  /**
   * Whether the station's own beats show it's up, by way of the neighbours: one must have come since this phone last had the station itself. One
   * from before says nothing about why the connection ended, and a station that restarts has to be found by somebody.
   */
  liveByMesh () { return this.mesh.heart.live() === true && this.beatAt > this.stationUpAt && this.mesh.heart.links.size > 0 }

  /** Whether sets are still to come and none is coming: neighbours who pass the station's beats on may hold no music, or be on mobile data and not share. */
  starved () {
    if (now() - this.gotAt < STARVED_MS || this.space.full || this.saving) return false
    return !this.todo || this.todo.some((s) => !s.builder.done && this.space.may(s.it.id))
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
    this.findAgain()
    this.checkSuccessor()
    const t = Date.now()
    if (this.stationConnected()) { this.sightingAt = t; this.stationUpAt = t; this.lookedAt = t; this.backoff = RESOLVE_FIRST_MS; this.nextResolve = t + jitter(RESOLVE_FIRST_MS); this.missRounds = 0; this.restartGap = RESTART_MIN_MS; return }
    // Date.now is the wall clock: if it steps back, the next look-up must not wait for the old time to come round again.
    // A planned stop, in the station's signed record: nobody looks for it before the time it gave.
    const rec = this.pointer.rec
    const backIn = rec?.state === 'off' && rec.backAt ? rec.backAt * 1000 - this.mesh._now() : 0
    if (backIn > 0) {
      if (this.offSeq !== rec.seq) { this.offSeq = rec.seq; trace('the station is off air and plans to be back in ' + Math.round(backIn / 60000) + ' min') }
      this.backoff = RESOLVE_FIRST_MS
      this.nextResolve = t + backIn + Math.random() * OFF_JITTER_MS
      return
    }
    this.turnOver(t)
    if (this.stationUpAt > t) this.stationUpAt = t
    if (this.lookedAt > t) this.lookedAt = t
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
   * With the station's own beats coming (engine/gossip.js) there's no need at all, unless this phone's sets aren't. If its beats have stopped,
   * neighbours who say they're connected to it aren't believed.
   */
  resolve (why) {
    const live = this.liveByMesh()
    if (live && !this.starved()) { trace('the station is live, by its beats: not dialling it (' + why + ')'); return }
    const holders = this.holders()
    const quiet = this.mesh.heart.live() === false && Date.now() - this.chainAt > 3000 * this.pointer.rec.chain.iv
    const heldUp = live || (holders >= DIAL_SKIP_PEERS && !quiet) // the neighbours' unsigned word: see TRUST_MIN_MS
    const trustMs = Math.max(TRUST_MIN_MS, Math.min(1000 * this.mesh.sketch.estimate(), TRUST_MAX_MS))
    if (heldUp && !live && Date.now() - this.lookedAt < (this.trustFor ?? trustMs)) { trace('station via ' + holders + ' neighbours: not dialling it (' + why + ')'); return }
    if (this.restarting) return
    this.lookedAt = Date.now()
    this.trustFor = jitter(trustMs)
    this.resolves++
    if (!heldUp) this.missRounds = (this.missRounds ?? 0) + 1 // with neighbours on the station, no reason to restart the swarm
    trace('station unreachable for ' + Math.round((Date.now() - this.stationUpAt) / 1000) + ' s: looking again (' + this.resolves + ', ' + why + ')')
    this.lookup()
    if (this.missRounds >= RESTART_AFTER_ROUNDS && Date.now() - (this.restartAt ?? 0) >= (this.restartGap ?? RESTART_MIN_MS)) {
      this.restartGap = Math.min((this.restartGap ?? RESTART_MIN_MS) * 2, RESTART_MAX_MS)
      this.restartSwarm(this.missRounds + ' look-ups without the station', false)
      return
    }
    for (const d of [this.stationSession, this.catalogSession]) d?.refresh().catch(() => {})
    this.dialLater('look-up ' + this.resolves, heldUp)
  }

  /**
   * Few neighbours, and a peer hyperswarm gave up on, or none at all: look the catalog topic up again after FIND_MS, doubling to FIND_MAX_MS.
   * The step goes back to FIND_MS only when a neighbour is gained, so peers that can't be reached don't keep the look-ups fast. From watch().
   */
  findAgain () {
    const t = Date.now()
    const n = this.neighbours().length
    if (n !== this.findN) {
      if (n > (this.findN ?? 0)) this.findStep = FIND_MS
      this.findN = n
      this.findAt = null
    }
    const lost = this.mesh.givenUp()
    if (!this.catalogSession || this.restarting || n >= FIND_PEERS || (n > 0 && !lost.length)) { this.findAt = null; return }
    this.findStep ??= FIND_MS
    if (this.findAt == null || this.findAt - t > 2 * FIND_MAX_MS) { this.findAt = t + jitter(this.findStep); return }
    if (t < this.findAt) return
    this.findStep = Math.min(this.findStep * 2, FIND_MAX_MS)
    this.findAt = t + jitter(this.findStep)
    trace('looking for listeners again: ' + JSON.stringify({ neighbours: n, unreached: lost.map((k) => k.slice(0, 8)), nextS: Math.round((this.findAt - t) / 1000) }))
    this.catalogSession.refresh().catch(() => {})
  }

  /** How many connected neighbours say they're connected to the station now (see resolve). */
  holders () {
    const live = new Set([...this.mesh.swarm.connections].map((c) => hex(c.remotePublicKey)))
    return [...this.peerSeen ?? []].filter(([k, s]) => live.has(k) && s.up && Date.now() - s.at < SIGHT_FRESH_MS).length
  }

  /** In DIAL_AFTER_MS, if the station still isn't connected, dial its key (one pending check at a time). force: even if neighbours say they have it. */
  dialLater (why, force = false) {
    if (force) this.dialForce = true
    if (this.dialCheck || state.stopping) return
    this.dialCheck = setTimeout(() => { this.dialCheck = null; const f = this.dialForce; this.dialForce = false; this.dial(why, f) }, DIAL_AFTER_MS)
  }

  /**
   * Connect to the station by its key, not only through the topics. A topic look-up hands the station to hyperswarm only as a found peer,
   * and hyperswarm gives up on a peer after 4 failed tries (peer-info.js: attempts > 3 is never requeued) and on an explicit one at 5, so
   * after a long absence it could hold the station's address and still never try it. Its PeerInfo's backoff and any ban are cleared here
   * (its own fields and ban()), then joinPeer dials it; it goes back to topic discovery after DIAL_HOLD_MS (leavePeer keeps a live link).
   */
  dial (why, force = false) {
    const swarm = this.mesh.swarm
    if (state.stopping || this.restarting || swarm.destroyed || swarm.suspended || this.stationConnected()) return
    if (!force && ((this.liveByMesh() && !this.starved()) || this.holders() >= DIAL_SKIP_PEERS)) return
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

  /** The newest edition: sends its library list to the app and adds any set not seen before. One at a time. False if this phone can't use it. */
  readEdition () {
    const r = this.reading.then(() => this._readEdition())
    this.reading = r.catch(() => {})
    return r
  }

  async _readEdition () {
    const catalog = this.catalog
    const n = catalog.length
    const read = async (i, opts) => {
      const b = b4a.toString(await catalog.get(i, opts))
      try { const e = JSON.parse(b); return saneEdition(e) ? e : null } catch { return null }
    }
    let ed = await read(n - 1).catch((e) => { if (catalog === this.catalog) throw e; return null })
    if (catalog !== this.catalog) return false // the station has gone over to another list meanwhile
    // A broken edition is on the phone for good, so it must not stop the engine, or it would at every start. The newest good one is used.
    if (!ed) {
      if (this.badEdition !== n) emit(EV.warning, { code: 'EDITION', text: 'the newest set list has something this phone can\'t use, so it was left out' })
      this.badEdition = n
      if (this.edition != null) return true
      for (let i = n - 2; !ed && i >= 0 && i >= n - 1 - OLDER_EDITIONS; i--) ed = await read(i, { timeout: 5000 }).catch(() => null)
      if (!ed || catalog !== this.catalog) return false
    }
    if (ed.edition === this.edition) return true
    this.edition = ed.edition
    this.ed = ed
    this.edAt = n // the length of the catalog it was read at
    this.mine?._tell() // the listener's own station: what is out has changed
    {
      const k = this.catalogFrom?.get(this.catalog.length - 1)
      let route = '?'
      if (k) for (const c of this.mesh.conns) if (c.outcome === 'open' && c.peer === k.slice(0, 8)) route = c.path
      const role = k ? (this.isStation(k) ? 'station' : 'listener') : 'local'
      trace('edition ' + ed.edition + ' from ' + (k ? k.slice(0, 8) : 'disk/unknown') + ' (' + route + ', ' + role + ') at ' + new Date().toISOString())
    }
    this.seeds = new Set(ed.seeds)
    this.billed = new Set(Array.isArray(ed.billed) ? ed.billed : []) // those of them whose traffic costs the station money
    this.bs = ed.block_seconds
    // The station's library list, as the server's library.json, so the app's timeline is the same whichever way the sets arrive.
    // The station's Keet room (handoff-75 §2): passed on only if it is a keet://chat/ link (engine/chat.js); the app checks again.
    this.bf.edition(ed)
    // blossom: what the station page shows (h73 §9): free, licence, attribution, the servers' hosts.
    emit(EV.catalog, { edition: ed.edition, library: ed.library ?? null, chat: chatLink(ed.chat), blossom: blossomInfo(ed) })
    for (const e of Array.isArray(ed.library?.editions) ? ed.library.editions : [ed.library]) {
      for (const x of Array.isArray(e?.items) ? e.items : []) if (x && Number.isFinite(x.bytes)) this.listed.set(x.id, Math.max(x.bytes, this.listed.get(x.id) ?? 0))
    }
    let photoBytes = 0
    this.addPhotos((ed.photos ?? []).filter((p) => sanePhoto(p) && (photoBytes += p.bytes) <= PHOTOS_BYTES))
    for (const it of ed.items) {
      if (!saneItem(it)) { emit(EV.warning, { code: 'SET', text: 'a set was left out: ' + String(it?.id).slice(0, 40) + ' is not listed in a way this phone can use' }); continue }
      const was = this.byId.get(it.id)
      if (was && (was.it.core === it.core || was.builder.done)) { await this.addVisual(was, it.visual); continue }
      if (was) this.dropSet(was) // the same set, put on the mesh again by another device: this one's blocks are the ones that will go on being held
      const n = this.setNo = (this.setNo ?? -1) + 1 // never used again, even if a set is dropped
      const core = this.mesh.store.get({ key: b4a.from(it.core, 'hex') })
      await core.ready()
      // Duplicate blocks: a second peer is asked only after 1 s in flight, a dearer one after 3 s.
      hedge(core, { mode: 'delayed', afterMs: 1000, rank: (x) => this.rankOf(x), late: (x, ms) => this.pace.late(this.keyOf(x), ms) })
      steer(core, { rank: (x) => this.rankOf(x), may: (i, rank) => rank < RANK.billed || mayPay(rank, this.dueS(s, i), lot(this.word, word(it.core), i)) })
      const s = { n, it, blocks: it.blocks, core, got: 0, have: new Uint8Array(it.blocks), cleared: 0, progressAt: now() }
      s.builder = new SetBuilder({ music: this.dirs.music, id: it.id, blocks: it.blocks, serial: serialOf(core.key), sha: it.blake2b, packets: PACKETS * (it.block_seconds ?? this.bs) })
      // Where it came from (hand-off 58): the first verified copy of each block names its sender; the time is from when it was asked for.
      s.src = new SourceLog(this.dirs.music + '/' + it.id + '.src', it.blocks, it.block_seconds ?? this.bs, (s) => s.station ? stationNym(s.key) : personNym(s.key))
      core.on('download', (index, bytes, from) => {
        this.peer(from).rx += bytes
        const k = hex(from.remotePublicKey)
        // Blossom's stall clock: any progress counts, except the station's when the station ranks Blossom before itself (station-config §1).
        if (!(this.seeds?.has(k) && this.bf.policy.blossom < this.bf.policy.station)) s.progressAt = now()
        const asked = this.inflight.get(n + ':' + index)
        this.cameFrom(from, bytes)
        if (asked != null) this.pace.took(k, now() - asked)
        s.src.record(index, k, asked == null ? null : now() - asked, () => this.describe(k))
      })
      core.on('upload', (index, bytes, to) => this.peer(to).tx += bytes)
      if (this.share) this.mesh.proofs.offer(core)
      this.sets.push(s)
      this.byId.set(it.id, s)
      await this.addVisual(s, it.visual)
    }
    this.checkSpace()
    this.importHeld()
    // Sets already on the phone (from the server, before the mesh) aren't fetched again; nor are visuals it holds.
    this.todo = this.sets.filter((s) => !s.builder.done || (s.vis && !s.vis.done))
    this.total = this.todo.filter((s) => !s.builder.done).reduce((a, s) => a + s.blocks, 0)
    this.phase = this.held.size < this.total ? 'fetching' : 'all sets held'
    return true
  }

  /** Set [s] is listed with another core now: what came of it is let go, and the new one is built instead. */
  dropSet (s) {
    s.dropped = true
    trace(s.it.id + ' is listed with other blocks now: fetched again')
    this.sets = this.sets.filter((x) => x !== s)
    this.asked = this.asked.filter((x) => x !== s)
    this.byId.delete(s.it.id)
    for (let i = 0; i < s.blocks; i++) this.held.delete(s.n + ':' + i)
    s.builder.drop()
    s.core.clear(0, s.blocks).catch(() => {})
  }

  /** The catalog's artist photos (engine/photos.js): each one not already on disk with the right hash is fetched, checked and written, two at a time. */
  addPhotos (list) {
    this.photoSeen ??= new Set()
    const id = (p) => p.f + ' ' + p.core // one picture can be there under two names, for sets by two artists
    const todo = list.filter((p) => !this.photoSeen.has(id(p)) && (this.photoSeen.add(id(p)), !havePhoto(this.dirs.music, p)))
    const next = async () => {
      for (let p; (p = todo.shift()) && !state.stopping;) {
        if (this.space.full) { // the rest wait for room
          const rest = [p, ...todo.splice(0)]
          for (const x of rest) this.photoSeen.delete(id(x))
          setTimeout(() => this.addPhotos(rest), 60000)
          return
        }
        try {
          const core = this.mesh.store.get({ key: b4a.from(p.core, 'hex') })
          await core.ready()
          const r = writePhoto(this.dirs.music, p, await core.get(0, { timeout: 20000 }))
          if (r === 'built') emit(EV.photo, { file: p.f })
          else emit(EV.warning, { code: 'PHOTO', text: p.f + ' failed its check: ' + r })
          if (!this.keeps && !todo.some((x) => x.core === p.core)) await core.clear(0, 1).catch(() => {})
        } catch (e) { this.photoSeen.delete(id(p)); setTimeout(() => this.addPhotos([p]), 30000) } // not found in time: asked again in 30 s
      }
    }
    next(); next()
  }

  /** Set [s]'s visual from the catalog (engine/visuals.js): already held and checked, or a core to fetch before the set's audio. */
  async addVisual (s, v) {
    if (!saneVisual(v) || s.vis?.v.core === v.core) return
    const core = this.mesh.store.get({ key: b4a.from(v.core, 'hex') })
    await core.ready()
    hedge(core, { mode: 'delayed', afterMs: 1000, rank: (x) => this.rankOf(x) })
    steer(core, { rank: (x) => this.rankOf(x), may: (i, rank) => rank < RANK.billed || mayPay(rank, this.dueS(s, i, true), lot(this.word, word(v.core), i)) })
    core.on('download', (index, bytes, from) => { this.peer(from).rx += bytes; this.cameFrom(from, bytes) })
    core.on('upload', (index, bytes, to) => this.peer(to).tx += bytes)
    s.vis = { v, core, blocks: v.blocks, held: new Set(), done: haveVisual(this.dirs.music, s.it.id, v), cleared: false }
    if (s.vis.done && !this.keeps) { await core.clear(0, v.blocks).catch(() => {}); s.vis.cleared = true }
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
      if (!this.keeps) { await vis.core.clear(0, vis.blocks).catch(() => {}); vis.cleared = true }
    } catch (e) { emit(EV.warning, { code: 'VISUAL', text: s.it.id + ': ' + (e?.message || e) }) } finally { vis.writing = false }
    this.sendStatus()
  }

  /**
   * Sets this phone already has from the server: proofs only are fetched, its own blocks go into the core, and the set is
   * then served like a mesh set (proofs.js). Not on receive-only, which never uploads. One set at a time, oldest first.
   * On a hotspot only the sets about to be heard, once there's someone to give them to: the proofs (some 100 KB a set) come over mobile data.
   */
  async importHeld () {
    if (!this.keeps || this.importing) return
    if (this.sharesNear && !this.nearNow().length) return // meet() asks again
    this.importing = true
    try {
      for (const s of this.sharesNear ? this.dueNow().filter((d) => d.inS < METERED_S).map((d) => d.s) : this.sets) {
        if (state.stopping || this.space.full) return // its blocks are a second copy of the file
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
    return { nym: this.nameOf(k), country, route, station: this.seeds?.has(k) ?? false }
  }

  peer (conn) {
    const k = hex(conn.remotePublicKey)
    let p = this.byPeer.get(k)
    if (!p) this.byPeer.set(k, p = { rx: 0, tx: 0, station: this.seeds?.has(k) ?? false })
    return p
  }

  /**
   * What's due, soonest first: [{ s, inS }], the app's list moved on by the time since it came. Without one (no flowtime yet), the set playback
   * last asked for.
   */
  dueNow () {
    const out = []
    const age = (Date.now() - this.dueAt) / 1000
    if (age >= 0 && age < 60) for (const d of this.due) { const s = this.byId.get(d.id); if (s) out.push({ s, inS: d.inS - age }) }
    if (!out.length && this.wanted && Date.now() - this.wanted.at < 30000) { const s = this.byId.get(this.wanted.id); if (s) out.push({ s, inS: -this.wanted.i * this.bs }) }
    return out
  }

  /** What the hello says of this phone's own link (engine/cost.js): whether it passes on what it fetches, is on mobile data, and shares its uplink with others here. */
  link () {
    let near = 0
    for (const conn of this.mesh.swarm?.connections ?? []) if (this.rankOfKey(hex(conn.remotePublicKey)) <= RANK.hairpin) near++
    return { s: this.keeps ? 1 : 0, m: this.metered && !this.privacy ? 1 : 0, c: near >= CROWD_FROM && !this.privacy ? 1 : 0 }
  }

  /** Whether [conn] is on this phone's own Wi-Fi: the only ones a phone on a hotspot gives anything to. */
  isNear (conn) {
    if (this.kinds) return (this.kinds[hex(conn.remotePublicKey)] ?? 'local') === 'local'
    return conn.brocastPath === 'lan' && !conn.forcedRelay && inNets(conn.rawStream?.remoteHost, this.near)
  }

  nearNow () { return [...this.mesh.swarm.connections].filter((conn) => this.isNear(conn)) }

  /** Everyone may have [core], a set list, from this phone, also when the music goes to its own Wi-Fi only. */
  giveOut (core) { this.small.add(hex(core.discoveryKey)); if (this.sharesNear) this.mesh.retell(core) }

  /**
   * A phone on a hotspot finds the others there: they announce on a topic made of the station and the public address they all share, and take the short way
   * over the Wi-Fi (HyperDHT). Alone, it looks again after 20 s, then on a doubling step. Called with applyAnnounce.
   */
  meet () {
    const host = this.mesh.swarm.dht?.host
    if (!this.sharesNear || !host || this.restarting) return
    const t = Date.now()
    if (host !== this.nearHost) {
      if (this.nearSession) this.mesh.swarm.leave(nearTopic(this.stationKey, this.nearHost)).catch(() => {})
      this.nearHost = host
      this.nearSession = this.mesh.swarm.join(nearTopic(this.stationKey, host), { server: true, client: true })
      this.nearStep = NEAR_LOOK_MS
      this.nearLookAt = t + jitter(this.nearStep)
      trace('looking for phones on the same Wi-Fi')
      return
    }
    const near = this.nearNow().length
    if (near !== this.nearSaid) { this.nearSaid = near; trace('phones on the same Wi-Fi: ' + near) }
    if (near) {
      this.nearStep = NEAR_LOOK_MS
      this.nearLookAt = t + jitter(this.annOpts.beaconLookMaxMs)
      if (t - (this.nearImportAt ?? 0) >= 60000) { this.nearImportAt = t; this.importHeld() }
    } else if (t >= this.nearLookAt) {
      this.nearLookAt = t + jitter(this.nearStep = Math.min(this.nearStep * 2, this.annOpts.beaconLookMaxMs))
      this.nearSession.refresh().catch(() => {})
    }
  }

  /** A replicator peer's key, in hex. */
  keyOf (x) {
    let k = this.peerKey.get(x)
    if (!k) this.peerKey.set(x, k = hex(x.remotePublicKey))
    return k
  }

  /** What kind of source connected peer [k] is (engine/cost.js), worked out at most every 2 s. */
  kind (k) {
    const t = now()
    const was = this.kindSeen.get(k)
    if (was && t - was.at < KIND_MS) return was.kind
    const at = this.mesh.where(k)
    const kind = this.kinds?.[k] ?? kindOf({ path: at?.path, host: at?.host, mine: this.mesh.swarm.dht.host, seed: this.seeds?.has(k), billed: this.billed?.has(k), net: this.mesh.peerInfo.get(k)?.net, slow: this.pace.slow(k), near: inNets(at?.host, this.near) })
    this.kindSeen.set(k, { kind, at: t })
    if (this.kindSeen.size > 500) for (const [x, v] of this.kindSeen) if (t - v.at > KIND_MS) this.kindSeen.delete(x)
    return kind
  }

  rankOf (x) { return this.rankOfKey(this.keyOf(x)) }
  rankOfKey (k) { return RANK[this.kind(k)] ?? RANK.listener }

  cameFrom (conn, bytes) { this.from[this.kind(hex(conn.remotePublicKey))] += bytes }

  /** Seconds until block [i] of set [s] is heard; its visual counts as heard when the set starts. A block playback is asking for is wanted now. */
  dueS (s, i, vis = false, due = this.dueNow()) {
    if (vis) return due.find((d) => d.s === s)?.inS ?? Infinity
    if (this.wanted && this.wanted.id === s.it.id && this.wanted.i === i && Date.now() - this.wanted.at < 10000) return 0
    return dueIn(due, s, i, this.bs)
  }

  /** Neighbours who pass on what they fetch, so a block can be left to them: not the station, and none that has lately been waited for in vain. */
  friends () {
    const out = []
    for (const conn of this.mesh.swarm.connections) {
      const k = hex(conn.remotePublicKey)
      if (this.seeds?.has(k) || !this.mesh.peerInfo.get(k)?.net?.s) continue
      const until = this.struck.get(k)
      if (until > now()) continue
      if (until) this.struck.delete(k)
      out.push({ k, w: word(k), rank: this.rankOfKey(k) })
    }
    return out
  }

  /**
   * Asks for the next blocks, up to the window, in the order they'll be heard (engine/order.js), except those a neighbour is to bring in and those
   * that only a paid source has and that aren't needed yet (engine/cost.js). A block nobody is known to hold is asked for too, two at a time.
   */
  fetchMore () {
    const t = now()
    const room = () => this.inflight.size - this.guess.size < this.window
    if (state.stopping || this.space.full || !room() || t < this.lookAt) return
    const due = this.dueNow()
    const friends = this.friends()
    for (const s of this.sets) for (const x of [s, s.vis]) if (x) x.passed = x.skipFrom = x.skipTo = 0
    const waits = new Set()
    let asked = 0
    let saved = 0
    let wanting = false
    for (const { s, i, vis } of order({ due, asked: this.asked, sets: this.todo, bs: this.bs, limitS: limitS(this.metered, this.filling), view: this.view })) {
      wanting = true
      const x = vis ? s.vis : s
      const peers = x.core.replicator?.peers ?? []
      let best = Infinity
      for (const p of peers) if (holds(p, i)) best = Math.min(best, this.rankOf(p))
      const v = verdict({ core: x.word ??= word(hex(x.core.key)), i, dueS: this.dueS(s, i, vis, due), best, friends, me: this.word, shares: this.keeps })
      if (v.ask === 'yes' || (v.ask === 'none' && this.guess.size < 2)) {
        if (vis) this.fetchVisual(s, i, v.ask === 'none'); else this.fetch(s, i, s.n + ':' + i, v.ask === 'none')
        if (v.ask === 'yes') { asked++; if (!room()) break }
        continue
      }
      // Not this one, and none of those after it until the next that could be asked for.
      const skip = (below) => { x.skipFrom = i; x.skipTo = nextHeld(below === Infinity ? peers : peers.filter((p) => this.rankOf(p) < below), i) }
      if (v.ask === 'none') { skip(Infinity); continue }
      if (v.ask === 'save') saved++; else waits.add(v.for)
      if (++x.passed > LOOK_BLOCKS) skip(v.ask === 'save' ? RANK.billed : RANK.listener)
    }
    if (due.length) this.filling = wanting
    this.saving = !asked && !waits.size && saved > 0
    if (asked) return
    this.lookAt = t + LOOK_AGAIN_MS
    if (!waits.size || this.inflight.size > this.guess.size) { this.waitSince = t; return }
    // Nothing to do but wait for the neighbours. If they bring nothing either, they're not counted on for a while.
    if (t - this.waitSince < (this.metered ? IDLE_METERED_MS : IDLE_MS)) return
    for (const [k, until] of this.struck) if (until <= t) this.struck.delete(k)
    for (const k of waits) this.struck.set(k, t + STRIKE_MS)
    trace('not waiting for ' + [...waits].map((k) => k.slice(0, 8)).join(' ') + ' any more: no block for ' + Math.round((t - this.waitSince) / 1000) + ' s')
    this.waitSince = t
    this.lookAt = 0
  }

  fetchVisual (s, i, guess = false) {
    const vis = s.vis
    this.ask('v' + s.n + ':' + i, vis.core.get(i, { timeout: 20000 }), guess, () => this.gotVisual(s, vis, i))
  }

  fetch (s, i, key, guess = false) { this.ask(key, s.core.get(i, { timeout: 20000 }), guess, () => this.got(s, i)) }

  /** Block [key] is on its way. One that fails is asked for again on a later look. */
  ask (key, block, guess, got) {
    this.inflight.set(key, now())
    if (guess) this.guess.add(key)
    block.then(() => { this.waitSince = now(); this.lookAt = 0; return got() }, () => {}).finally(() => { this.inflight.delete(key); this.guess.delete(key) })
  }

  /** Block [i] of set [s] is in the store, by the fetch loop or for playback: counted once, and the set built as far as it goes. */
  got (s, i) {
    if (s.have[i] || s.dropped) return
    s.have[i] = 1
    this.held.add(s.n + ':' + i)
    this.gotAt = now()
    s.got++
    this.build(s)
    if (this.held.size === this.total) { this.phase = 'all sets held'; this.sendStatus() }
  }

  /** Block [i] of set [s] for playback. If there's no room to keep the set, it's played and not kept; the app asks for each second of it in turn. */
  async playBlock (s, i) {
    if (this.played?.s === s && this.played.i === i) return this.played.buf
    const keep = s.have[i] === 1 || this.space.may(s.it.id) || await s.core.has(i)
    const buf = await s.core.get(i, { timeout: 8000 })
    if (keep) this.got(s, i)
    else { this.played = { s, i, buf }; s.core.clear(i, i + 1).catch(() => {}) }
    return buf
  }

  /** Reads the free space and works out again which sets fit (engine/space.js). */
  checkSpace () {
    const s = this.space
    const flipped = s.look()
    const first = [...this.dueNow().map((d) => d.s), ...this.asked]
    const sets = [...new Set([...first, ...this.sets])].map((x) => ({
      id: x.it.id,
      here: x.builder.done || x.got > 0 || x.core.contiguousLength > 0,
      bytes: setBytes({ seconds: x.blocks * (x.it.block_seconds ?? this.bs), listed: this.listed.get(x.it.id), coreBytes: x.core.byteLength, visBlocks: x.vis?.blocks, share: this.keeps })
    }))
    if (!s.plan(sets) && !flipped) return
    trace('storage: ' + JSON.stringify(s.status()))
    if (flipped && !s.full) this.importHeld()
    this.sendStatus()
  }

  /** The listener allows this station [bytes] in all. */
  allowSpace (bytes) { this.space.allow(bytes); this.checkSpace() }

  build (s) { return this._build(s).catch((e) => { if (!state.stopping) emit(EV.warning, { code: 'BUILD', text: s.it.id + ': ' + (e?.message || e) }) }) }

  async _build (s) {
    if (s.dropped) return
    const r = await s.builder.pump(async (i) => s.have[i] ? s.core.get(i, { wait: false }) : null)
    if (!this.keeps) {
      // Blocks still to be heard stay until the file is whole: playback reads them from here (CMD.block), and would download them again.
      const d = s.builder.done ? null : this.dueNow().find((x) => x.s === s && x.inS < 60)
      const upTo = s.builder.done ? s.blocks : Math.min(s.builder.writer.written, d ? firstBlock(d, this.bs) : Infinity)
      if (upTo > s.cleared) { const from = s.cleared; s.cleared = upTo; await s.core.clear(from, upTo) }
    }
    if (!r) return
    if (s.builder.hopeless && this.keeps) await s.core.clear(0, s.blocks).catch(() => {}) // of no use to anyone
    s.src.flush()
    if (r === 'built') emit(EV.built, { setId: s.it.id, path: this.dirs.music + '/' + s.it.id + '.opus', blake2b: s.it.blake2b })
    else emit(EV.warning, { code: 'MISMATCH', text: s.it.id + ' is not what the station\'s list says, so it was left out' })
    this.sendStatus()
  }

  restartStatus () {
    clearInterval(this.statusTimer)
    if (state.hz > 0) this.statusTimer = setInterval(() => this.sendStatus(), 1000 / state.hz)
  }

  sendStatus () { emit(EV.status, this.snapshot()) }

  /** Swarm listener details (hand-off 46): their nym (and what it was before 27 Dec 2026), versions and holding from their hello, round trip, and when they connected. */
  details (k) {
    const i = this.mesh.peerInfo.get(k)
    const rtt = this.mesh.rttMs(k)
    return { nym: this.nameOf(k), was: this.isPerson(k) ? stationNym(k) : null, verified: true, app: i?.app ?? null, engineVersion: i?.engine ?? null, heldPct: i?.heldPct ?? null, rttMs: Number.isFinite(rtt) ? Math.round(rtt) : null, connectedAt: this.mesh.connectedAt.get(k) ?? null, link: this.kind(k) }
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
    const due = this.bs ? this.dueNow() : []
    const a = due.length ? ahead({ due, bs: this.bs, view: { done: (s) => s.builder.done && !s.builder.bad, has: (s, i) => s.have[i] === 1 } }) : null
    const chain = this.mesh.heart.chain
    // Listeners this phone has heard of and isn't connected to. Each says so again every 30 min or so (engine/peers.js).
    const others = this.mesh.px.others(HEARD_OF_S, live)
    this.rate = { at: t, byPeer: new Map([...this.byPeer].map(([k, p]) => [k, { rx: p.rx, tx: p.tx }])) }
    return {
      at: { uptimeSec: Math.round(now() / 1000) },
      engine: { version: ENGINE.version, api: 1, wire: ENGINE.wire, storage: ENGINE.storage },
      me: { publicKey: hex(this.mesh.keyPair.publicKey), nym: this.nym, was: stationNym(hex(this.mesh.keyPair.publicKey)), showCountry: this.mesh.showCountry, country: this.ownCountry() },
      countries: this.countries ? { source: 'DB-IP ' + this.countries.source, heard: this.mesh.showCountry && !this.privacy ? others.at : {} } : null,
      reactions: this.reactionSummary(),
      listeners: { estimate: this.mesh.sketch.estimate(), heardOf: others.n },
      phase: this.phase,
      sharing: this.share,
      sharesNear: this.sharesNear,
      announce: { catalog: this.ann.catalog, station: this.ann.station, why: this.ann.why },
      // The station's record: where it came from, and whether the station itself is connected; the music doesn't depend on it.
      station: { record: this.pointer?.source ?? null, seq: this.pointer?.rec?.seq ?? null, connected: this.stationConnected(), resolves: this.resolves ?? 0, seenAgoS: this.sightingAt ? Math.round((Date.now() - this.sightingAt) / 1000) : null,
        // live: by its own heartbeat, whoever passed it on; null for a station without one. beatAgoS: since the newest beat was due.
        live: this.mesh.heart.live(), beatAgoS: chain?.ageS() ?? null, beatFrom: this.beatFrom, next: !!this.succession.nextOf(hex(this.stationKey)), off: this.pointer?.rec?.state === 'off', backAt: this.pointer?.rec?.state === 'off' ? this.pointer.rec.backAt : null },
      profile: { chosen: this.p.name, effective: this.p.name },
      swarm: {
        connected: this.mesh.swarm.connections.size,
        foundNotConnected: Math.max(0, this.mesh.swarm.peers.size - this.mesh.swarm.connections.size),
        exchange: { ...this.mesh.px.status(), dropped: this.mesh.dropped }, // engine/peers.js: listeners known of, those that worked, dials, connections ended for want of room
        from: { ...this.from }, // bytes of music and visuals since the start, by the kind of source (engine/cost.js)
        peers
      },
      // How far the music here reaches from the playhead without a gap, and the set the first missing block is in (null: everything due is here).
      buffer: a ? { aheadSec: Math.round(a.s), setId: a.next?.s.it.id ?? null } : null,
      space: this.space.status(), // storage: ok, full (the phone's) or limit (this station's, until the listener allows more)
      library: {
        edition: this.edition ?? null,
        held: this.held.size,
        total: this.total ?? null,
        sets: this.sets.map((s) => ({ id: s.it.id, state: s.builder.bad ? 'failed' : s.builder.done ? 'built' : this.space.back.has(s.it.id) ? 'held-back' : 'building', pct: s.builder.done ? 100 : Math.floor((s.got / s.blocks) * 100), offered: s.builder.done ? s.core.contiguousLength >= s.blocks : null, visual: !s.vis ? 'none' : s.vis.done ? 'held' : Math.floor((s.vis.held.size / s.vis.blocks) * 100) + '%' }))
      },
      // Blossom (h73 §9): on or off and why, the server sending now, the last chunk, the station's licence and servers. Its bytes count as download.
      blossom: this.bf.status(),
      ledger: { today: { downBytes: wire.rx + this.bf.bytes, upBytes: wire.tx } }
    }
  }

  async stop () {
    if (state.stopping) return
    state.stopping = true
    this.giver?.stop()
    this.taker?.stop()
    await this.closeMine().catch(() => {})
    clearInterval(this.pump)
    clearInterval(this.spaceTimer)
    clearTimeout(this.blossomTimer)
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
