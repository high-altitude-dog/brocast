// Laptop test of station state from peers (user, 28 Nov: peers needn't wait on the station), local testnet: no public DHT, no phones, no sound.
// The real tools/station.js runs as a subprocess on a tiny library (12 s Opus sets of pink noise, made locally, never sent raw); phones are the
// real host/worklet.js under tools/phone-sim.js, driven over bare-rpc as the app does.
//  1. station + phone A: A gets the catalog and set s1.
//  2. the station stops and every DHT record is wiped; fresh phone B, given only the station key, gets the record from A (checked against the
//     station's signature), the newest edition and s1 from A.
//  3. the station restarts on a new port with a new edition (s2 added): A picks it up with no restart (its re-look-up), and builds s2.
//  The station's heartbeat (engine/gossip.js, a beat every 3 s here) goes along: A knows the station is live, then that it has gone; B, given its last
//  beat by A, doesn't take it for live; and once either is back on the station, the other knows within 15 s, by a beat or by itself.
//  4. a planned stop (back-in): A knows when the station will be back.
//  5. A restarts with the station and the DHT records gone and no peers: its cached record and local catalog give it the newest edition at once.
//  Plus: forged, tampered and other-station records are refused. Usage: node tools/peer-state-test.js
import createTestnet from 'hyperdht/testnet.js'
import { spawn, execFileSync } from 'node:child_process'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import crypto from 'node:crypto'
import b4a from 'b4a'
import RPC from 'bare-rpc'
import hc from 'hypercore-crypto'
import Persistent from 'hyperdht/lib/persistent.js'
import { openRecord, packRecord } from '../engine/pointer.js'

const ok = (c, w) => { console.log((c ? 'PASS ' : 'FAIL ') + w); if (!c) process.exitCode = 1 }
const sleep = (ms) => new Promise((r) => setTimeout(r, ms))
const until = async (f, ms) => { const t = Date.now(); while (Date.now() - t < ms) { const v = f(); if (v) return v; await sleep(200) } return null }
const t0 = Date.now()
const el = () => ((Date.now() - t0) / 1000).toFixed(1) + ' s'

// Forgery checks first: no network needed.
{
  const kp = hc.keyPair(); const other = hc.keyPair()
  const value = b4a.from(JSON.stringify({ catalog: 'ab'.repeat(32), length: 3, shards: 1 }))
  const good = packRecord(kp.publicKey, { seq: 3, value, signature: Persistent.signMutable(3, value, kp) })
  ok(openRecord(kp.publicKey, good)?.catalog === 'ab'.repeat(32), 'a record signed by the station key opens')
  ok(openRecord(kp.publicKey, { ...good, value: b4a.toString(b4a.from(JSON.stringify({ catalog: 'cd'.repeat(32), length: 3, shards: 1 })), 'hex') }) === null, 'a record with its catalog key swapped is refused')
  ok(openRecord(kp.publicKey, { ...good, seq: 4 }) === null, 'a record with its seq raised is refused')
  ok(openRecord(other.publicKey, good) === null, "another station's record is refused")
  ok(openRecord(other.publicKey, { ...packRecord(other.publicKey, { seq: 3, value, signature: Persistent.signMutable(3, value, kp) }) }) === null, 'a record signed by someone else for this station is refused')
}

const work = fs.mkdtempSync(path.join(os.tmpdir(), 'peerstate-'))
const lib = path.join(work, 'lib'); const sdir = path.join(work, 'station')
for (const d of [lib, sdir]) fs.mkdirSync(d)
const opus = (id, seed) => execFileSync('ffmpeg', ['-nostdin', '-v', 'error', '-y', '-f', 'lavfi', '-i', `anoisesrc=color=pink:amplitude=0.2:duration=12:seed=${seed}`, '-ac', '2', '-ar', '48000', '-c:a', 'libopus', '-b:a', '64k', '-frame_duration', '20', '-page_duration', '1000000', '-f', 'ogg', path.join(lib, id + '.opus')])
opus('s1', 3)

const testnet = await createTestnet(4)
const env = { ...process.env, BOOTSTRAP: JSON.stringify(testnet.bootstrap) }
const wipeDht = () => { for (const n of testnet.nodes) n._persistent?.mutables.clear() }

function station () {
  const p = spawn('node', [path.resolve('tools/station.js'), '--dir', path.join(sdir, 'db'), '--seed-file', path.join(sdir, 'seed'), '--library', lib, '--block-seconds', '4', '--beat-seconds', '3', '--minutes', '0'], { env, cwd: path.resolve('.') })
  p.out = []
  let buf = ''
  p.stdout.on('data', (d) => { buf += d; const l = buf.split('\n'); buf = l.pop(); p.out.push(...l) })
  p.stderr.on('data', (d) => process.stderr.write(d))
  p.line = (re, ms = 40000) => until(() => p.out.find((l) => re.test(l)), ms)
  return p
}
const stopStation = (p) => new Promise((resolve) => { p.on('exit', resolve); p.kill('SIGTERM') })
fs.mkdirSync(path.join(sdir, 'db'), { recursive: true })

const EV = { 100: 'status', 102: 'built', 103: 'warning', 104: 'fatal', 105: 'catalog', 106: 'visual', 107: 'photo' }
function phone (name, stationKey, seed = crypto.randomBytes(32).toString('hex')) {
  const dir = path.join(work, name); fs.mkdirSync(path.join(dir, 'music'), { recursive: true })
  const p = spawn('node', [path.resolve('tools/phone-sim.js')], { cwd: path.resolve('.'), stdio: ['ignore', 'inherit', 'inherit', 'pipe'] })
  const ph = { name, seed, p, events: [], status: null, traces: [], traceAt: [] }
  ph.rpc = new RPC(p.stdio[3], (req) => {
    const ev = EV[req.command]; const body = JSON.parse(b4a.toString(req.data))
    if (ev === 'status') { ph.status = body; return }
    ph.events.push({ ev, body, at: Date.now() })
    if (ev === 'warning' && body.code === 'TRACE') { ph.traces.push(body.text); ph.traceAt.push({ text: body.text, at: Date.now() }); if (process.env.VERBOSE) console.log('  [' + name + '] ' + body.text) }
    else if (ev !== 'status') console.log('  [' + name + '] ' + ev + ' ' + JSON.stringify(body).slice(0, 140))
  })
  const call = async (cmd, o) => { const r = ph.rpc.request(cmd); r.send(JSON.stringify(o)); return JSON.parse(b4a.toString(await r.reply())) }
  ph.ready = (async () => {
    await call(1, { api: [1] })
    await call(2, { seed, stationKey, profile: 'balanced', share: true, count: true, dirs: { store: path.join(dir, 'store'), music: path.join(dir, 'music') }, bootstrap: testnet.bootstrap, app: 'test' })
    await call(3, { hz: 2 })
  })()
  ph.edition = () => ph.events.filter((e) => e.ev === 'catalog').map((e) => e.body.edition).pop() ?? null
  ph.built = (id) => ph.events.some((e) => e.ev === 'built' && e.body.setId === id)
  ph.stop = async () => { try { await call(5, {}) } catch {} ; p.kill('SIGTERM'); await new Promise((resolve) => p.exitCode !== null ? resolve() : p.on('exit', resolve)) }
  return ph
}

// 1. station + A
let st = station()
const ready = (await st.line(/^READY /)).split(' ')
const stationKey = ready[2]
ok(!!stationKey, 'station is up: ' + el())
const A = phone('a', stationKey)
await A.ready
ok(await until(() => A.edition() === 1 && A.built('s1'), 60000), 'A has edition 1 and built s1 from the station: ' + el())
ok(A.status?.station?.record === 'dht' || String(A.status?.station?.record).startsWith('peer'), 'A got the record from: ' + A.status?.station?.record)
ok(await until(() => A.status?.station?.live === true, 10000), 'A knows the station is live, by its beats: ' + JSON.stringify(A.status?.station))

// 2. station stops, DHT wiped; fresh B
await stopStation(st)
ok(await until(() => A.status?.station?.live === false, 15000), 'and that it has gone, once they stop: ' + JSON.stringify(A.status?.station))
wipeDht()
await sleep(1000)
const B = phone('b', stationKey)
await B.ready
ok(await until(() => B.edition() === 1 && B.built('s1'), 60000), 'B (station key only, station off, no DHT record) has edition 1 and built s1: ' + el())
ok(String(B.status?.station?.record).startsWith('peer ' + A.status?.me?.publicKey?.slice(0, 8)), "B's record came from A: " + B.status?.station?.record)
ok(B.traces.some((t) => t.startsWith('station record not on the DHT')), 'B found no record on the DHT')
ok(fs.existsSync(path.join(work, 'b', 'store.station.json')), 'B cached the record')
ok(B.status?.station?.live === false && !B.traces.some((t) => t.startsWith('the station is live')), "A's old beat does not make the station look live to B")
const srcB = fs.readFileSync(path.join(work, 'b', 'music', 's1.src'), 'utf8')
ok(srcB.includes(A.status.me.publicKey.slice(0, 16)) || srcB.length > 0, 'B logged its sources')

// 3. station back on a new port with edition 2; A follows without a restart. Down long enough that A's swarm has dropped it (4 tries, ~36 s).
await until(() => false, Math.max(0, 45000 - (Date.now() - (B.events[0]?.at ?? Date.now()))))
opus('s2', 5)
const downAt = Date.now()
st = station()
await st.line(/^READY /)
const nat = JSON.parse((await st.line(/^NAT /)).slice(4))
console.log('  station restarted in ' + ((Date.now() - downAt) / 1000).toFixed(1) + ' s, port ' + nat.port + ', down ' + el())
ok(await until(() => A.edition() === 2 && A.built('s2'), 180000), 'A picked up edition 2 and built s2 without a restart: ' + el())
ok(A.traces.some((t) => /station unreachable .* looking again/.test(t)), 'A looked the station up again: ' + A.traces.filter((t) => /looking again/.test(t)).join(' | '))
ok(await until(() => B.edition() === 2, 60000), 'B has edition 2 too: ' + el())
// Whichever reaches the restarted station first (by its own re-look-up), its record and beats tell the other, which then needn't dial it.
const opened = (ph) => ph.traceAt.find((x) => x.at > downAt && x.text.includes('"peer":"' + stationKey.slice(0, 8) + '"') && x.text.includes('"outcome":"open"'))
const knows = (ph) => ph.traceAt.find((x) => x.at > downAt && (x === opened(ph) || x.text.startsWith('the station is live, by its beat')))
await until(() => knows(A) && knows(B), 30000)
const [first, second] = [A, B].sort((x, y) => (opened(x)?.at ?? Infinity) - (opened(y)?.at ?? Infinity))
const up1 = opened(first); const up2 = knows(second)
ok(up1 && up2 && up2.at - up1.at <= 15000, second.name.toUpperCase() + ' knew the station was back ' + (up1 && up2 ? ((up2.at - up1.at) / 1000).toFixed(1) : '?') + ' s after ' + first.name.toUpperCase() + ' reached it (limit 15 s): ' + up2?.text.slice(0, 100))
ok(await until(() => A.status?.station?.live && B.status?.station?.live, 10000), 'both show it live')
console.log('  ' + second.name.toUpperCase() + (opened(second) ? ' connected to it too' : ' did not need to dial it'))

// 4. a planned stop
fs.writeFileSync(path.join(sdir, 'db', 'back-in'), '5')
await stopStation(st)
ok(st.out.some((l) => l.startsWith('OFF-AIR ')) && await until(() => A.status?.station?.backAt > Date.now() / 1000 + 200 && A.status.station.live === false, 10000), 'planned stop: A knows at once, and when it will be back: ' + JSON.stringify(A.status?.station))
ok(await until(() => A.traces.some((t) => /off air and plans to be back in \d+ min/.test(t)), 15000), 'and does not look for it before then')

// 5. A restarts with no station, no DHT record, no peers: cached record and local catalog.
await B.stop()
await A.stop()
wipeDht()
const A2 = phone('a', stationKey, A.seed)
await A2.ready
const t4 = Date.now()
ok(await until(() => A2.edition() === 2, 10000), 'A restarted alone (no station, no DHT record, no peers) reads edition 2 at once: ' + ((Date.now() - t4) / 1000).toFixed(1) + ' s')
ok(await until(() => A2.status?.station?.record === 'cache', 5000), 'A2 record from: ' + A2.status?.station?.record)
await A2.stop()

await testnet.destroy()
fs.rmSync(work, { recursive: true, force: true })
console.log(process.exitCode ? 'FAILED' : 'ALL PASSED', el())
process.exit()
