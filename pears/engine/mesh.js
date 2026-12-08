// One mesh node, station or listener: a Corestore and a Hyperswarm keyed from one 32-byte seed, plus the listener-count
// sketch on its own Protomux channel, and each side's Show-my-country flag on another. Bare-compatible: no Node-only modules here.
import Corestore from 'corestore'
import Hyperswarm from 'hyperswarm'
import Protomux from 'protomux'
import c from 'compact-encoding'
import crypto from 'hypercore-crypto'
import b4a from 'b4a'
import { Sketch } from './sketch.js'
import { Proofs } from './proofs.js'
import { nymOfKey, nymText } from './nym.js'

/** Everything a node needs, derived from its one secret seed, so one file backs it up. */
export function keysFromSeed (seed) {
  return {
    primaryKey: crypto.hash([seed, b4a.from('brocast/corestore')]),
    keyPair: crypto.keyPair(crypto.hash([seed, b4a.from('brocast/swarm')]))
  }
}

function add (w, raw) {
  if (!raw) return
  w.rx += raw.bytesReceived || 0
  w.tx += raw.bytesTransmitted || 0
  w.packetsRx += raw.packetsReceived || 0
  w.packetsTx += raw.packetsTransmitted || 0
  w.retransmits += raw.retransmits || 0
}

export const hex = (b) => b4a.toString(b, 'hex')

// Private, CGNAT (100.64/10) or loopback: a connection to one of these did not cross the public internet.
export const isPrivate = (h) => /^(10\.|127\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.|100\.(6[4-9]|[7-9]\d|1[01]\d|12[0-7])\.|::1|f[cd]|fe80)/.test(h || '')
const copy = (o) => JSON.parse(JSON.stringify(o))

export class Mesh {
  /**
   * lan: false turns off HyperDHT's LAN shortcut for the connections this node opens (step 2: internet paths only).
   * relayThrough: a blind relay's public key, used only when hole-punching fails or this node's NAT is randomized.
   * forceRelay: (remotePublicKey) => bool; those connections go only through relayThrough (no fast open, no punch).
   *   Step 2 test only, to prove the relay path; the default (null) relays only after a punch fails.
   * onconn: called with one record per connection attempt and per accepted connection (step 2's connection types).
   */
  constructor ({ dir, seed, bootstrap, maxPeers = 64, relaySketch = true, lan = true, relayThrough = null, forceRelay = null, onconn = null }) {
    const k = keysFromSeed(seed)
    this.keyPair = k.keyPair
    this.store = new Corestore(dir, { primaryKey: k.primaryKey, unsafe: true })
    this.swarm = new Hyperswarm({ keyPair: this.keyPair, bootstrap, maxPeers, relayThrough: relayThrough || undefined })
    this.onconn = onconn
    this.conns = [] // step 2: every attempt and accepted connection, with its path and outcome
    this.relayKey = relayThrough
    this._watchConnects(lan, relayThrough, forceRelay)
    this.allow = null // set to (remotePublicKey) => bool to refuse connections, as Privacy mode does
    this.sketch = new Sketch()
    this.relaySketch = relaySketch
    this.channels = new Set()
    // Co-listener countries (hand-off 38): this node's own Show-my-country flag, sent to every peer, and each peer's as it last said.
    // A peer that never says (an older engine) counts as not shown.
    this.showCountry = false
    this.shows = new Map()
    this.flagChannels = new Set()
    // Swarm listener details (hand-off 46): each side's hello (app and engine versions, how much it holds), checked against its key,
    // when each peer connected, and the listener's blocklist (they can't connect, and nothing is taken from them).
    this.hello = null
    this.peerInfo = new Map()
    this.connectedAt = new Map()
    this.blocked = new Set()
    this.helloChannels = new Set()
    this.reports = null // a Reports (reports.js): its keys ride in the hello
    // The station's signed pointer record (pointer.js), passed on in the hello as `st`, so a phone with only the station key gets the
    // catalog key from any peer. onstation(packed, fromKey) hears each peer's; the receiver checks the signature (openRecord).
    this.station = null
    this.onstation = null
    this.onhello = null
    this.closedWire = { rx: 0, tx: 0, packetsRx: 0, packetsTx: 0, retransmits: 0 }
    // Silent reactions (hand-off 53): six emoji, signed by the sender, passed on at most 3 hops. Each id is handled once; a sender faster than
    // one every 3 s is ignored for a minute; blocked senders are dropped. Nothing is kept per sender beyond that rate check.
    this.reactChannels = new Set()
    this.reactSeen = new Map()
    this.reactLast = new Map()
    this.onreaction = null
    // Reactions carry the sender's wall clock and are refused more than 10 min off ours, so a phone whose own clock is wrong (no network
    // time) dropped everyone's and had its own dropped (Motorola, 29 Nov). The app sets this to flowtime (NTP) minus the phone's clock.
    this.clockOffsetMs = 0
    this.reactDrops = { clock: 0, rate: 0, sig: 0, blocked: 0, bad: 0 }
    this.ondrop = null // (reason, senderKey8, skewMs) for each refused reaction, for the trace
    this.proofs = new Proofs() // sets that came over HTTP, proved by peers and then served (proofs.js)
    // Borrowed flowtime (option A, 2 Dec; hardened 2 Dec): a phone with no time fit asks its peers; the app answers with the local UDP port
    // of its time server (PeerTime.kt), or not at all (no fit, or its own time is borrowed, so borrowed time is never lent on). The mesh only
    // finds the peer: the asker gets the answerer's address and connection path from here, and the timed exchange itself is direct UDP,
    // stamped in the app at the socket. Messages carry no keys: the asker names the answerer by the derived nym of the key its connection proved.
    this.timeChannels = new Set()
    this.timePending = new Map() // token -> { ch, q, at }: a peer's question waiting for the app's answer
    this.timeAsked = new Map() // our question id -> when it went out; answers to anything else are dropped
    this.timeSeq = 0
    this.ontimerequest = null // (token) => void: the app answers with answerTime(token, a), or never
    this.ontimeanswer = null // ({ id, nym, host, path, port, s }) => void
    this.swarm.on('connection', (conn) => this._onconnection(conn))
  }

  /** Wraps dht.connect so each outgoing attempt is recorded: time to open, path, or the error code it failed with. */
  _watchConnects (lan, relayThrough, forceRelay) {
    const dht = this.swarm.dht
    const connect = dht.connect.bind(dht)
    dht.connect = (publicKey, opts = {}) => {
      const t = Date.now()
      const before = copy({ punches: dht.stats.punches, relaying: dht.stats.relaying })
      let o = lan ? opts : { ...opts, localConnection: false }
      const forced = !!(relayThrough && forceRelay && !b4a.equals(publicKey, relayThrough) && forceRelay(publicKey)) // never the relay itself
      // relayThrough plus a refused punch: hyperdht keeps the connection while the relay pairs (connect.js, 6.36).
      if (forced) o = { ...o, relayThrough, fastOpen: false, holepunch: () => false }
      const conn = connect(publicKey, o)
      conn.forcedRelay = forced
      let opened = false
      conn.on('open', () => { opened = true; this._record(conn, 'client', t, before, 'open') })
      // An error after opening is a connection ending (a peer stopping), not a failure to connect.
      conn.on('error', (err) => { if (!opened) this._record(conn, 'client', t, before, err.code || err.message) })
      return conn
    }
  }

  /** One connection record. Path: 'relayed' if relay counters moved (checked first); 'lan' for a private address; 'direct' if only
   * punches.open moved (the remote's firewall is open); otherwise 'punched'. A punch that succeeds in round 1 (both
   * sides' openSession through consistent NATs) moves no counter, so firewalled with no counters is a punch too
   * (step 2, from hyperdht 6.36's connect.js and holepuncher.js; inferred, not documented). */
  _record (conn, side, t, before, outcome) {
    const dht = this.swarm.dht
    const raw = conn.rawStream
    const host = raw?.remoteHost || null
    const d = (a, b) => Object.fromEntries(Object.keys(a).map((k) => [k, a[k] - (b?.[k] || 0)]).filter(([, v]) => v))
    const punches = before ? d(dht.stats.punches, before.punches) : null
    const relaying = before ? d(dht.stats.relaying, before.relaying) : null
    let path = null
    if (outcome === 'open') {
      // Relayed traffic arrives from our own connection to the relay, so its address gives a relayed stream away.
      const viaRelay = !!this.relayKey && this.conns.some((x) => x.relay && x.remote === (host ? host + ':' + raw.remotePort : null))
      // Relay first: a relayed stream can show a private address (16 Nov, café Wi-Fi via the VM relay logged 'lan').
      if (viaRelay || (relaying && relaying.successes) || conn.forcedRelay) path = 'relayed'
      else if (isPrivate(host)) path = 'lan'
      else if (punches && punches.open && !punches.consistent && !punches.random) path = 'direct'
      else path = dht.firewalled ? 'punched' : 'direct'
    }
    const r = {
      peer: conn.remotePublicKey ? hex(conn.remotePublicKey).slice(0, 8) : null, side, outcome, path,
      ms: t ? Date.now() - t : null, remote: host ? host + ':' + raw.remotePort : null, punches, relaying
    }
    if (this.relayKey && conn.remotePublicKey && b4a.equals(conn.remotePublicKey, this.relayKey)) r.relay = true // the link to the relay itself
    if (outcome === 'open') conn.brocastPath = path // borrowed time trusts only non-relayed links
    this.conns.push(r)
    if (this.onconn) this.onconn(r)
  }

  /** This node's own NAT as HyperDHT sees it, and the cumulative punch and relay counters. */
  nat () {
    const dht = this.swarm.dht
    return { host: dht.host, port: dht.port, firewalled: dht.firewalled, randomized: dht.randomized, punches: copy(dht.stats.punches), relaying: copy(dht.stats.relaying), connects: copy(this.swarm.stats.connects) }
  }

  _onconnection (conn) {
    if (!conn.isInitiator) this._record(conn, 'server', null, null, 'open')
    if (this.allow && !this.allow(conn.remotePublicKey)) return conn.destroy()
    if (conn.remotePublicKey && this.blocked.has(hex(conn.remotePublicKey))) return conn.destroy()
    conn.on('error', () => {})
    conn.on('close', () => add(this.closedWire, conn.rawStream))
    this.store.replicate(conn)
    this.proofs.attach(conn)
    const k = conn.remotePublicKey ? hex(conn.remotePublicKey) : null
    const fc = Protomux.from(conn).createChannel({
      protocol: 'brocast/country/1',
      onopen: () => fc.flagMsg.send(this.showCountry ? 1 : 0),
      onclose: () => { this.flagChannels.delete(fc); if (k) this.shows.delete(k) }
    })
    if (fc) {
      fc.flagMsg = fc.addMessage({ encoding: c.uint, onmessage: (v) => { if (k) this.shows.set(k, v === 1) } })
      fc.open()
      this.flagChannels.add(fc)
    }
    if (k) this.connectedAt.set(k, Date.now())
    const hc = Protomux.from(conn).createChannel({
      protocol: 'brocast/hello/1',
      onopen: () => { if (this.hello) hc.helloMsg.send(this._helloOut()) },
      onclose: () => { this.helloChannels.delete(hc); if (k) { this.peerInfo.delete(k); this.connectedAt.delete(k) } }
    })
    if (hc) {
      hc.helloMsg = hc.addMessage({
        encoding: c.json,
        onmessage: (m) => {
          if (!k || !m) return
          this.reports?.hear(m) // reportsKey and reports: keys of beat-report cores (older peers send none)
          if (m.st && this.onstation) { try { this.onstation(m.st, k) } catch {} }
          if (this.onhello) { try { this.onhello(k, m) } catch {} } // the host's own fields (the station sighting)
          // v2: the nym comes from the key the connection proved, so it needs nothing from the hello.
          let nym = null
          try { nym = nymText(nymOfKey(conn.remotePublicKey)) } catch { nym = null }
          this.peerInfo.set(k, { nym, verified: nym !== null, app: String(m.app || '').slice(0, 32), engine: String(m.engine || '').slice(0, 32), heldPct: Number.isFinite(m.heldPct) ? Math.max(0, Math.min(100, m.heldPct)) : null })
        }
      })
      hc.open()
      this.helloChannels.add(hc)
    }
    const tc = Protomux.from(conn).createChannel({ protocol: 'brocast/time/1', onclose: () => this.timeChannels.delete(tc) })
    if (tc) {
      try { tc.nym = nymText(nymOfKey(conn.remotePublicKey)) } catch { tc.nym = null }
      tc.lastQ = 0
      tc.conn = conn
      tc.timeMsg = tc.addMessage({ encoding: c.json, onmessage: (m) => this._time(m, tc) })
      tc.open()
      this.timeChannels.add(tc)
    }
    const rc = Protomux.from(conn).createChannel({ protocol: 'brocast/react/1', onclose: () => this.reactChannels.delete(rc) })
    if (rc) {
      rc.reactMsg = rc.addMessage({ encoding: c.json, onmessage: (m) => this._reaction(m, rc) })
      rc.open()
      this.reactChannels.add(rc)
    }
    if (!this.relaySketch) return
    const ch = Protomux.from(conn).createChannel({ protocol: 'brocast/sketch/1', onclose: () => this.channels.delete(ch) })
    if (!ch) return
    ch.sketchMsg = ch.addMessage({ encoding: c.raw, onmessage: (b) => this.sketch.merge(b) })
    ch.open()
    this.channels.add(ch)
  }

  /** This node's hello: { shuffle, proof (hex), app, engine, heldPct }. Sent to every peer now and to each new one. */
  setHello (hello) {
    this.hello = hello
    for (const ch of this.helloChannels) ch.helloMsg.send(this._helloOut())
  }

  /** The hello as sent: the app's fields plus the beat-report core keys. */
  _helloOut () {
    const h = this.reports ? { ...this.hello, ...this.reports.announce() } : this.hello
    return this.station ? { ...h, st: this.station } : h
  }

  /** The station's pointer record as packRecord gives it, sent from now on in every hello (older peers ignore it). */
  setStation (packed) {
    this.station = packed
    this.refreshHello()
  }

  /** Sends the hello again (new report keys to pass on), at most about twice a second. */
  refreshHello () {
    if (!this.hello || this._helloTimer) return
    this._helloTimer = setTimeout(() => { this._helloTimer = null; for (const ch of this.helloChannels) { try { ch.helloMsg.send(this._helloOut()) } catch {} } }, 500)
  }

  /** The listener's blocklist (hex keys): blocked peers are cut off now and refused from then on. */
  setBlocked (keys) {
    this.blocked = new Set(keys)
    for (const conn of this.swarm.connections) if (this.blocked.has(hex(conn.remotePublicKey))) conn.destroy()
  }

  /** Round trip to a peer in ms, from its UDX stream, or null. */
  rttMs (key) {
    for (const conn of this.swarm.connections) if (hex(conn.remotePublicKey) === key) return conn.rawStream?.rtt ?? null
    return null
  }

  /** Sends one reaction (0–5) from this node: signed with its key, to every peer. */
  react (e) {
    if (!Number.isInteger(e) || e < 0 || e > 5) return false
    const k = hex(this.keyPair.publicKey)
    const t = this._now()
    const last = this.reactLast.get(k)
    if (last && Math.abs(t - last.at) < 3000) return false // abs: a clock offset that moves back doesn't hold the next one
    this.reactLast.set(k, { at: t, muted: 0 })
    const m = { k, e, t, h: 0, s: hex(crypto.sign(reactBody(k, e, t), this.keyPair.secretKey)) }
    this.reactSeen.set(k + ':' + t, t)
    if (this.onreaction) this.onreaction(k, e, true)
    for (const ch of this.reactChannels) ch.reactMsg.send(m)
    return true
  }

  /** Wall-clock ms corrected by the app's flowtime offset (clockOffsetMs). */
  _now () { return Date.now() + this.clockOffsetMs }

  /** The app's flowtime minus the phone's clock, in ms (0 until flowtime is ready). */
  setClockOffset (ms) { if (Number.isFinite(ms) && Math.abs(ms) < 366 * 86400000) this.clockOffsetMs = Math.round(ms) }

  _drop (reason, m, skew = null) {
    this.reactDrops[reason]++
    if (this.ondrop) { try { this.ondrop(reason, typeof m?.k === 'string' ? m.k.slice(0, 8) : null, skew) } catch {} }
  }

  _reaction (m, from) {
    const t = this._now()
    if (!m || typeof m.k !== 'string' || !/^[0-9a-f]{64}$/.test(m.k) || !Number.isInteger(m.e) || m.e < 0 || m.e > 5) return this._drop('bad', m)
    if (!Number.isFinite(m.t) || !Number.isInteger(m.h) || m.h < 0 || m.h > 3) return this._drop('bad', m)
    if (Math.abs(t - m.t) > 600000) return this._drop('clock', m, t - m.t)
    const id = m.k + ':' + m.t
    if (this.reactSeen.has(id)) return
    if (this.reactSeen.size > 4000) for (const [x, at] of this.reactSeen) if (t - at > 120000) this.reactSeen.delete(x)
    this.reactSeen.set(id, t)
    if (this.blocked.has(m.k)) return this._drop('blocked', m)
    const last = this.reactLast.get(m.k)
    if (last && last.muted > t) return this._drop('rate', m)
    if (last && Math.abs(m.t - last.sent) < 2800) { last.muted = t + 60000; return this._drop('rate', m) }
    try { if (!crypto.verify(reactBody(m.k, m.e, m.t), b4a.from(String(m.s), 'hex'), b4a.from(m.k, 'hex'))) return this._drop('sig', m) } catch { return this._drop('sig', m) }
    this.reactLast.set(m.k, { at: t, sent: m.t, muted: 0 })
    if (this.reactLast.size > 4000) for (const [x, v] of this.reactLast) if (t - v.at > 120000) this.reactLast.delete(x)
    if (this.onreaction) this.onreaction(m.k, m.e, false)
    if (m.h < 3) for (const ch of this.reactChannels) if (ch !== from) ch.reactMsg.send({ ...m, h: m.h + 1 })
  }

  /** Asks up to TIME_ASK_PEERS peers for their flowtime, with the app's question id. Returns how many were asked. */
  askTime (id) {
    if (!Number.isInteger(id)) return 0
    const t = Date.now()
    for (const [x, at] of this.timeAsked) if (t - at > TIME_WAIT_MS) this.timeAsked.delete(x)
    let n = 0
    for (const ch of this.timeChannels) {
      if (!ch.opened || n >= TIME_ASK_PEERS) continue
      try { ch.timeMsg.send({ q: id }); n++ } catch {}
    }
    if (n) this.timeAsked.set(id, t)
    return n
  }

  /** The app's answer to a peer's question (token from ontimerequest): its UDP time port and source word. No stamps: those go over UDP. */
  answerTime (token, a) {
    const p = this.timePending.get(token)
    if (!p) return false
    this.timePending.delete(token)
    if (!p.ch.opened || !a || !isPort(a.port)) return false
    try { p.ch.timeMsg.send({ a: p.q, port: a.port, s: String(a.s || '').slice(0, 8), ...(typeof a.n === 'string' && a.n ? { n: a.n.slice(0, 200) } : {}) }) } catch { return false }
    return true
  }

  _time (m, ch) {
    if (!m || typeof m !== 'object') return
    const t = Date.now()
    if (Number.isInteger(m.q)) { // a question: at most one per peer every TIME_MIN_GAP_MS, handed to the app
      if (!this.ontimerequest || t - ch.lastQ < TIME_MIN_GAP_MS) return
      ch.lastQ = t
      for (const [k, p] of this.timePending) if (t - p.at > TIME_WAIT_MS) this.timePending.delete(k)
      if (this.timePending.size >= 64) return
      const token = ++this.timeSeq
      this.timePending.set(token, { ch, q: m.q, at: t })
      try { this.ontimerequest(token) } catch {}
      return
    }
    if (Number.isInteger(m.a)) { // an answer: only to a question we asked, recently
      const at = this.timeAsked.get(m.a)
      if (at === undefined || t - at > TIME_WAIT_MS) return
      if (!isPort(m.port)) return
      // The address and path are this side's view of the connection, never the peer's word: the app checks both before it times anything.
      const raw = ch.conn?.rawStream
      const host = raw?.remoteHost ? String(raw.remoteHost) : null
      const path = ch.conn?.brocastPath || (ch.conn?.forcedRelay ? 'relayed' : null)
      if (this.ontimeanswer) { try { this.ontimeanswer({ id: m.a, nym: ch.nym, host, path, port: m.port, s: String(m.s || '').slice(0, 8), n: typeof m.n === 'string' ? m.n.slice(0, 256) : '' }) } catch {} }
    }
  }

  /** Changes this node's Show-my-country flag and tells every peer at once. */
  setShowCountry (on) {
    this.showCountry = !!on
    for (const ch of this.flagChannels) ch.flagMsg.send(this.showCountry ? 1 : 0)
  }

  /** Sends this node's sketch to every peer. Merging is idempotent, so resending is harmless. */
  gossip () {
    for (const ch of this.channels) ch.sketchMsg.send(this.sketch.r)
  }

  /**
   * Bytes on the wire, every connection, both ways, including handshakes, proofs and the DHT stream framing, with UDX
   * packet counts and this side's retransmissions (step 1: to explain the swarm wire overhead).
   */
  wire () {
    const w = { ...this.closedWire }
    for (const conn of this.swarm.connections) add(w, conn.rawStream)
    return w
  }

  async close () {
    clearTimeout(this._helloTimer)
    await this.swarm.destroy()
    await this.store.close()
  }
}

// Borrowed flowtime: peers asked per question, the least gap between one peer's questions, how long a question stays open.
const TIME_ASK_PEERS = 8
const TIME_MIN_GAP_MS = 500
const TIME_WAIT_MS = 5000
/** A UDP port the app's time server could be bound to. */
const isPort = (v) => Number.isInteger(v) && v >= 1024 && v <= 65535

/** What a reaction's signature covers: sender, emoji and time. */
function reactBody (k, e, t) { return b4a.from('brocast/react/1:' + k + ':' + e + ':' + t) }
