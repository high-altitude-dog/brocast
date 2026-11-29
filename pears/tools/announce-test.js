// Laptop test of who announces (policy.js announcing; work queue, 15 Nov: phones that only looked couldn't find each other once the station
// was gone). Local testnet only: no public DHT, no phones, no sound. Station and phones as in peer-state-test.js (tools/station.js, and the
// real host/worklet.js under tools/phone-sim.js), with beacon timings shortened.
//  0. announcing() rules, no network.
//  1. station + two receive-only phones A and B (both look only, as on mobile data): both build s1 from the station, and their beacons
//     link them to each other while the station is still up.
//  2. the station stops: A and B stay connected to each other.
//  3. C, sharing on the Light profile (which never announced before): announces on both topics; A and B, now with two neighbours, stop
//     their beacons. Usage: node tools/announce-test.js
import createTestnet from 'hyperdht/testnet.js'
import { spawn, execFileSync } from 'node:child_process'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import crypto from 'node:crypto'
import b4a from 'b4a'
import RPC from 'bare-rpc'
import { announcing, ANNOUNCE } from '../engine/policy.js'

const ok = (c, w) => { console.log((c ? 'PASS ' : 'FAIL ') + w); if (!c) process.exitCode = 1 }
const sleep = (ms) => new Promise((r) => setTimeout(r, ms))
const until = async (f, ms) => { const t = Date.now(); while (Date.now() - t < ms) { const v = f(); if (v) return v; await sleep(200) } return null }
const t0 = Date.now()
const el = () => ((Date.now() - t0) / 1000).toFixed(1) + ' s'

// 0. The rules.
{
  const a = (s) => announcing({ holdsRecord: true, aloneMs: 0, crowdedMs: 0, ...s })
  ok(a({ share: true }).catalog && a({ share: true }).station, 'a sharer with the record announces on both topics')
  ok(a({ share: true, holdsRecord: false }).catalog && !a({ share: true, holdsRecord: false }).station, 'a sharer without the record announces on the catalog topic only')
  ok(!a({ share: true, privacy: true }).catalog && !a({ share: true, privacy: true }).station, 'Privacy mode never announces')
  ok(!a({ share: false }).station && !a({ share: false }).catalog, 'receive-only with neighbours looks only')
  ok(!a({ share: false, aloneMs: ANNOUNCE.beaconAfterMs - 1 }).station, 'receive-only alone under the limit looks only')
  const b = a({ share: false, aloneMs: ANNOUNCE.beaconAfterMs })
  ok(b.station && b.beacon && !b.catalog, 'receive-only alone for beaconAfterMs beacons on the station topic only')
  ok(!a({ share: false, holdsRecord: false, aloneMs: 1e9 }).station, 'receive-only without the record never beacons')
  ok(a({ share: false, beacon: true, crowdedMs: ANNOUNCE.beaconStopAfterMs - 1 }).station, 'a beacon keeps on until crowded long enough')
  ok(!a({ share: false, beacon: true, crowdedMs: ANNOUNCE.beaconStopAfterMs }).station, 'a beacon stops once crowded for beaconStopAfterMs')
}

const work = fs.mkdtempSync(path.join(os.tmpdir(), 'announce-'))
const lib = path.join(work, 'lib'); const sdir = path.join(work, 'station')
for (const d of [lib, path.join(sdir, 'db')]) fs.mkdirSync(d, { recursive: true })
execFileSync('ffmpeg', ['-nostdin', '-v', 'error', '-y', '-f', 'lavfi', '-i', 'anoisesrc=color=pink:amplitude=0.2:duration=12:seed=3', '-ac', '2', '-ar', '48000', '-c:a', 'libopus', '-b:a', '64k', '-frame_duration', '20', '-page_duration', '1000000', '-f', 'ogg', path.join(lib, 's1.opus')])

const testnet = await createTestnet(4)
const env = { ...process.env, BOOTSTRAP: JSON.stringify(testnet.bootstrap) }
const st = spawn('node', [path.resolve('tools/station.js'), '--dir', path.join(sdir, 'db'), '--seed-file', path.join(sdir, 'seed'), '--library', lib, '--block-seconds', '4', '--minutes', '0'], { env, cwd: path.resolve('.') })
st.out = []
{ let buf = ''; st.stdout.on('data', (d) => { buf += d; const l = buf.split('\n'); buf = l.pop(); st.out.push(...l) }) }
st.stderr.on('data', (d) => process.stderr.write(d))

const EV = { 100: 'status', 102: 'built', 103: 'warning', 104: 'fatal', 105: 'catalog', 106: 'visual', 107: 'photo' }
const BEACON = { beaconAfterMs: 3000, beaconLookMs: 3000, beaconStopPeers: 2, beaconStopAfterMs: 4000 }
function phone (name, stationKey, opts) {
  const dir = path.join(work, name); fs.mkdirSync(path.join(dir, 'music'), { recursive: true })
  const p = spawn('node', [path.resolve('tools/phone-sim.js')], { cwd: path.resolve('.'), stdio: ['ignore', 'inherit', 'inherit', 'pipe'] })
  const ph = { name, p, events: [], status: null, traces: [] }
  ph.rpc = new RPC(p.stdio[3], (req) => {
    const ev = EV[req.command]; const body = JSON.parse(b4a.toString(req.data))
    if (ev === 'status') { ph.status = body; return }
    ph.events.push({ ev, body })
    if (ev === 'warning' && body.code === 'TRACE') { ph.traces.push(body.text); if (process.env.VERBOSE || body.text.startsWith('announce')) console.log('  [' + name + '] ' + body.text) }
    else console.log('  [' + name + '] ' + ev + ' ' + JSON.stringify(body).slice(0, 140))
  })
  const call = async (cmd, o) => { const r = ph.rpc.request(cmd); r.send(JSON.stringify(o)); return JSON.parse(b4a.toString(await r.reply())) }
  ph.ready = (async () => {
    await call(1, { api: [1] })
    await call(2, { seed: crypto.randomBytes(32).toString('hex'), stationKey, count: true, announce: BEACON, dirs: { store: path.join(dir, 'store'), music: path.join(dir, 'music') }, bootstrap: testnet.bootstrap, app: 'test', ...opts })
    await call(3, { hz: 2 })
  })()
  ph.key = () => ph.status?.me?.publicKey
  ph.sees = (o) => !!o.key() && !!ph.status?.swarm?.peers?.some((x) => x.key === o.key())
  ph.built = (id) => ph.events.some((e) => e.ev === 'built' && e.body.setId === id)
  ph.stop = async () => { try { await call(5, {}) } catch {} ; p.kill('SIGTERM'); await new Promise((resolve) => p.exitCode !== null ? resolve() : p.on('exit', resolve)) }
  return ph
}

const stationKey = (await until(() => st.out.find((l) => /^READY /.test(l)), 40000))?.split(' ')[2]
ok(!!stationKey, 'station is up: ' + el())

// 1. Two receive-only phones.
const A = phone('a', stationKey, { profile: 'balanced', share: false })
const B = phone('b', stationKey, { profile: 'balanced', share: false })
await Promise.all([A.ready, B.ready])
ok(await until(() => A.built('s1') && B.built('s1'), 60000), 'receive-only A and B built s1 from the station: ' + el())
ok(await until(() => A.sees(B) && B.sees(A), 30000), 'A and B found each other through their beacons, station still up: ' + el())
ok(A.traces.some((t) => /"station":true.*receive-only beacon/.test(t)) || B.traces.some((t) => /"station":true.*receive-only beacon/.test(t)), 'at least one of them beaconed')
ok(!A.status.announce.catalog && !B.status.announce.catalog, 'neither announced on the catalog topic')

// 2. The station goes.
await new Promise((resolve) => { st.on('exit', resolve); st.kill('SIGTERM') })
await sleep(10000)
ok(A.sees(B) && B.sees(A) && !A.status.station.connected, 'with the station gone, A and B are still connected to each other: ' + el())

// 3. A sharer on Light.
const C = phone('c', stationKey, { profile: 'light', share: true })
await C.ready
ok(await until(() => C.status?.announce?.catalog && C.status?.announce?.station, 30000), 'C (Light, sharing) announces on both topics: ' + JSON.stringify(C.status?.announce))
ok(await until(() => C.status?.library?.edition === 1, 30000), 'C got the record and edition 1 with the station gone: ' + C.status?.station?.record)
ok(await until(() => (A.sees(C) || C.sees(A)) && (B.sees(C) || C.sees(B)), 30000), 'C is connected to A and B: ' + el())
ok(await until(() => !A.status.announce.station && !B.status.announce.station, 20000), 'A and B stopped beaconing with two neighbours: ' + JSON.stringify([A.status.announce, B.status.announce]))

await Promise.all([A.stop(), B.stop(), C.stop()])
await testnet.destroy()
fs.rmSync(work, { recursive: true, force: true })
console.log(process.exitCode ? 'FAILED' : 'ALL PASSED', el())
process.exit()
