// What laptop tests of the app's engine share: phones (host/worklet.js under tools/phone-sim.js, driven over bare-rpc as PearsEngine.kt does) and
// small stations made in the test, honest or not. Testnet only, silent, no ffmpeg. Used by attack-test.js and cost-test.js.
import { spawn } from 'node:child_process'
import fs from 'node:fs'
import path from 'node:path'
import crypto from 'node:crypto'
import b4a from 'b4a'
import RPC from 'bare-rpc'
import Persistent from 'hyperdht/lib/persistent.js'
import { Mesh, hex } from '../engine/mesh.js'
import { topic, encodeRecord } from '../engine/index.js'
import { stationTopic, packRecord } from '../engine/pointer.js'
import { makeChain } from '../engine/gossip.js'
import { buildOgg, serialOf, blake2b } from '../engine/builder.js'

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms))

/** work: a folder for this run; kids: a Set the phones' processes are kept in, for the test to end; early(why): how the test gives up; el(): time so far. */
export function simulator ({ work, testnet, kids, early, el }) {
  const EV = { 100: 'status', 102: 'built', 103: 'warning', 104: 'fatal', 105: 'catalog', 111: 'stations', 112: 'mine', 117: 'handover' }
  function phone (name, stationKey, { seed = crypto.randomBytes(32).toString('hex'), profile = 'light', idle = false, ...start } = {}) {
    const dir = path.join(work, 'phone-' + name); fs.mkdirSync(path.join(dir, 'music'), { recursive: true })
    const p = spawn('node', [path.resolve('tools/phone-sim.js')], { stdio: ['ignore', 'inherit', 'inherit', 'pipe'] }); kids.add(p)
    const ph = { seed, dir, events: [], traces: [], warnings: [], status: null, statusAt: 0 }
    p.on('exit', (code) => { kids.delete(p); if (!ph.wanted) early('phone ' + name + ': ended by itself, code ' + code) })
    const rpc = new RPC(p.stdio[3], (req) => {
      const ev = EV[req.command]; const body = JSON.parse(b4a.toString(req.data))
      if (ev === 'status') { ph.status = body; ph.statusAt = Date.now(); return }
      if (ev === 'fatal') early('phone ' + name + ' at ' + el() + ': ' + body.text)
      if (ev === 'warning') { (body.code === 'TRACE' ? ph.traces : ph.warnings).push(body.code === 'TRACE' ? body.text : body.code + ' ' + body.text); if (process.env.VERBOSE || body.code !== 'TRACE') console.log('  [' + name + '] ' + body.text.slice(0, 160)); return }
      if (ev === 'mine') ph.mine = body
      ph.events.push({ ev, body })
    })
    const call = async (cmd, o) => { const r = rpc.request(cmd); r.send(JSON.stringify(o)); return JSON.parse(b4a.toString(await r.reply())) }
    ph.call = call
    // idle: no station yet, so only the hello; the test calls find (14), or start() with a station's key.
    ph.dirs = { store: path.join(dir, 'store'), music: path.join(dir, 'music') }
    ph.ready = call(1, { api: [1] }).then(() => idle ? null : ph.start(stationKey))
    ph.start = async (stationKey) => {
      await call(2, { seed, stationKey, profile, share: true, count: true, dirs: ph.dirs, bootstrap: testnet.bootstrap, app: 'test', ...start })
      await call(3, { hz: 4 })
    }
    ph.built = (id) => fs.existsSync(path.join(dir, 'music', id + '.opus'))
    ph.state = (id) => ph.status?.library?.sets.find((s) => s.id === id)?.state
    ph.edition = () => ph.events.filter((e) => e.ev === 'catalog').map((e) => e.body.edition).pop() ?? null
    Object.defineProperty(ph, 'catalog', { get: () => ph.events.filter((e) => e.ev === 'catalog').pop()?.body ?? null })
    ph.alive = () => Date.now() - ph.statusAt < 3000
    ph.stop = async () => { ph.wanted = true; const gone = new Promise((resolve) => p.on('exit', resolve)); try { await Promise.race([call(5, {}), sleep(4000)]) } catch {} p.kill('SIGTERM'); await gone }
    return ph
  }

  /** A station made here: an honest one, or not. A block is 1 s of silence, and the set's number makes each one different. */
  const sound = (n, i) => Buffer.concat(Array.from({ length: 50 }, (_, k) => Buffer.from([5, 0, 0xf8, 0xff, 0xfe, n, (i * 50 + k) & 255])))
  class Station {
    constructor (name, seed = crypto.randomBytes(32)) {
      this.seed = seed
      this.sent = 0
      this.mesh = new Mesh({ dir: path.join(work, 'station-' + name), seed, bootstrap: testnet.bootstrap })
      this.key = this.mesh.keyPair.publicKey
      this.mesh.setHello({ app: 'station', engine: 'station', heldPct: 100 })
      this.catalog = this.mesh.store.get({ name: 'catalog' })
    }

    async set (id, blocks, more = {}) {
      const core = this.mesh.store.get({ name: 'set/' + id })
      await core.ready()
      if (!core.length) await core.append(blocks)
      core.on('upload', () => this.sent++)
      let hash = null; try { hash = blake2b(buildOgg(serialOf(core.key), blocks)) } catch { hash = 'ab'.repeat(32) }
      return { id, title: id, artist: '', blocks: blocks.length, seconds: blocks.length, core: hex(core.key), blake2b: hash, ...more }
    }

    edition (items, more = {}) { return { edition: this.catalog.length + 1, start_ns: 0, block_format: 'opus-20ms-1s', block_seconds: 1, seeds: [hex(this.key)], items, ...more } }

    /** Signs and gives out a record of the catalog as it stands, with a beat every 2 s. more: other fields of the record, such as list. */
    async publish (seq, more = {}) {
      const chain = makeChain(this.seed, this.key, seq)
      const at = Math.floor(Date.now() / 1000)
      const value = encodeRecord({ catalog: hex(this.catalog.key), length: this.catalog.length, shards: 1, state: 'on', ...more, chain: { a: hex(chain[0]), t0: at, iv: 2, n: 1024 } })
      const signature = Persistent.signMutable(seq, value, this.mesh.keyPair)
      this.record = packRecord(this.key, { seq, value, signature })
      this.mesh.setStation(this.record)
      clearInterval(this.beats)
      this.beats = setInterval(() => { const i = Math.floor((Date.now() / 1000 - at) / 2); if (i > 0) this.mesh.heart.release(i, chain[i]) }, 1000)
      await this.mesh.swarm.dht.mutablePut(this.mesh.keyPair, value, { seq, signMutable: () => signature })
    }

    async join () {
      this.mesh.swarm.join(stationTopic(this.key), { server: true, client: false }); this.mesh.swarm.join(topic(this.catalog.key), { server: true, client: false })
      await this.mesh.swarm.flush()
      this.tick = setInterval(() => this.mesh.gossip(), 2000)
    }

    async stop () { clearInterval(this.beats); clearInterval(this.tick); await this.mesh.close() }
  }
  return { phone, Station, sound }
}
