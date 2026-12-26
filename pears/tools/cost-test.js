// Which source a block comes from (BL-045, engine/cost.js), with the app's own engine: laptop, local testnet, silent, no ffmpeg, about 1 min.
// Every address here is this computer's own, so all links are "local"; the phones are told (linkKinds) that the station's isn't.
//  A. three phones on one Wi-Fi and a station on the internet: a new set comes in about once, and the phones pass it to each other.
//  B. a neighbour that says it shares and never has anything: the phone stops waiting for it and gets the set.
//  C. a station that pays for its traffic: nothing is fetched until the music is nearly due, and then not the whole set.
// Usage: node tools/cost-test.js. Stops itself after 150 s. Early failure (EARLY-FAIL, exit 1): a phone that ends or reports a fatal error, no first
// set within 40 s, phones that haven't found each other within 40 s.
import createTestnet from 'hyperdht/testnet.js'
import Hyperswarm from 'hyperswarm'
import Protomux from 'protomux'
import c from 'compact-encoding'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import b4a from 'b4a'
import { hex } from '../engine/mesh.js'
import { simulator } from './sim-lib.js'

const ok = (what, w) => { console.log((what ? 'PASS ' : 'FAIL ') + w); if (!what) process.exitCode = 1 }
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms))
const until = async (f, ms) => { const t = Date.now(); while (Date.now() - t < ms) { const v = f(); if (v) return v; await sleep(100) } return null }
const work = fs.mkdtempSync(path.join(os.tmpdir(), 'cost-'))
const kids = new Set()
const end = (code) => { for (const p of kids) p.kill('SIGKILL'); fs.rmSync(work, { recursive: true, force: true }); process.exit(code) }
const early = (why) => { console.log('EARLY-FAIL: ' + why); end(1) }
setTimeout(() => early('test: not finished in 150 s'), 150000)
const t0 = Date.now(); const el = () => ((Date.now() - t0) / 1000).toFixed(1) + ' s'
const testnet = await createTestnet(4)
const { phone, Station, sound } = simulator({ work, testnet, kids, early, el })
const BLOCKS = 600
const long = (n) => Array.from({ length: BLOCKS }, (_, i) => sound(n, i))

const S = new Station('cost'); await S.catalog.ready()
const items = [await S.set('one', [sound(1, 0), sound(1, 1)])]
const publish = async (seq) => { await S.catalog.append(Buffer.from(JSON.stringify(S.edition(items)))); await S.publish(seq) }
await publish(1); await S.join()
const key = hex(S.key)
const listeners = (p) => (p.status?.swarm.peers ?? []).filter((x) => x.role === 'listener')

// A.
{
  const all = ['a', 'b', 'c'].map((n) => phone(n, key, { profile: 'balanced', linkKinds: { [key]: 'station' } }))
  await Promise.all(all.map((p) => p.ready))
  if (!await until(() => all.every((p) => p.built('one')), 40000)) early('no first set in 40 s')
  if (!await until(() => all.every((p) => listeners(p).length === 2 && listeners(p).every((x) => x.link === 'local')), 40000)) early('the phones have not all found each other in 40 s')
  await sleep(1000)
  const before = S.sent
  const was = all.map((p) => ({ ...p.status.swarm.from }))
  items.push(await S.set('two', long(2))); await publish(2)
  const t = Date.now()
  const done = await until(() => all.every((p) => p.built('two')), 40000)
  await sleep(500)
  const copies = (S.sent - before) / BLOCKS
  ok(done, 'three phones have the new set after ' + ((Date.now() - t) / 1000).toFixed(1) + ' s')
  ok(copies < 1.3, 'the station sent ' + copies.toFixed(2) + ' copies of it, not 3')
  const got = all.map((p, i) => ({ local: p.status.swarm.from.local - was[i].local, station: p.status.swarm.from.station - was[i].station }))
  ok(got.every((g) => g.local > g.station), 'each took more from its neighbours than from the station: ' + JSON.stringify(got))
  await Promise.all(all.map((p) => p.stop()))
}

// B.
{
  const D = phone('d', key, { profile: 'balanced', linkKinds: { [key]: 'station' } }); await D.ready
  if (!await until(() => D.built('two'), 40000)) early('phone d: no set in 40 s')
  const idle = new Hyperswarm({ bootstrap: testnet.bootstrap })
  idle.on('connection', (conn) => {
    conn.on('error', () => {})
    const ch = Protomux.from(conn).createChannel({ protocol: 'brocast/hello/1', onopen: () => m.send({ app: 'x', engine: 'x', heldPct: 0, net: { s: 1, m: 0, c: 0 } }) })
    const m = ch.addMessage({ encoding: c.json }); ch.open()
  })
  idle.joinPeer(b4a.from(D.status.me.publicKey, 'hex'))
  if (!await until(() => listeners(D).some((x) => x.app === 'x'), 20000)) early('the idle neighbour could not connect in 20 s')
  await sleep(500)
  items.push(await S.set('three', long(3))); await publish(3)
  const t = Date.now()
  const done = await until(() => D.built('three'), 30000)
  ok(done, 'with a neighbour that brings nothing, the set is there after ' + ((Date.now() - t) / 1000).toFixed(1) + ' s')
  ok(D.traces.some((x) => x.startsWith('not waiting for')), 'and the phone says it gave up on it')
  await idle.destroy({ force: true }); await D.stop()
}

// C.
{
  const E = phone('e', key, { profile: 'balanced', linkKinds: { [key]: 'billed' } }); await E.ready
  if (!await until(() => E.status?.station.connected && E.status.library.edition, 40000)) early('phone e: no station or set list in 40 s')
  await sleep(4000)
  ok(E.status.library.held === 0, 'a station that pays for its traffic: nothing is fetched while nothing is due')
  await E.call(7, { due: [{ id: 'two', inS: 0 }] })
  await until(() => E.status.library.held >= 110, 15000); await sleep(3000)
  const held = E.status.library.held
  ok(held >= 110 && held <= 330, 'with a set about to play, the next minutes of it are: ' + held + ' s of ' + BLOCKS)
  ok(E.status.swarm.from.billed > 0 && !E.status.swarm.from.station, 'and counted as paid traffic: ' + JSON.stringify(E.status.swarm.from))
  await E.stop()
}

await S.stop(); await testnet.destroy()
console.log(process.exitCode ? 'FAILED' : 'ALL PASSED', el())
end(process.exitCode ?? 0)
