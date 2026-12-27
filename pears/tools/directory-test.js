// The list of stations (BL-026, engine/directory.js) with the app's own engine: laptop, local testnet, silent, no ffmpeg, about 40 s.
//  A. a phone with no station yet finds the stations that asked to be listed, and no others, and connects to none of them.
//  B. the same phone then picks one: its record comes from the list, and its music arrives.
//  C. a phone that listens to one station hears of the others from it.
// Usage: node tools/directory-test.js. Stops itself after 120 s. Early failure (EARLY-FAIL, exit 1): a phone that ends or reports a fatal error,
// no list at all within 30 s, no first set within 40 s.
import createTestnet from 'hyperdht/testnet.js'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import b4a from 'b4a'
import { hex } from '../engine/mesh.js'
import { directoryTopic } from '../engine/directory.js'
import { nymOfKey, nymText } from '../engine/nym.js'
import { simulator } from './sim-lib.js'

const PREFS = 7 // CMD.prefs
const ok = (what, w) => { console.log((what ? 'PASS ' : 'FAIL ') + w); if (!what) process.exitCode = 1 }
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms))
const until = async (f, ms) => { const t = Date.now(); while (Date.now() - t < ms) { const v = f(); if (v) return v; await sleep(100) } return null }
const work = fs.mkdtempSync(path.join(os.tmpdir(), 'directory-'))
const kids = new Set()
const end = (code) => { for (const p of kids) p.kill('SIGKILL'); fs.rmSync(work, { recursive: true, force: true }); process.exit(code) }
const early = (why) => { console.log('EARLY-FAIL: ' + why); end(1) }
setTimeout(() => early('test: not finished in 120 s'), 120000)
const t0 = Date.now(); const el = () => ((Date.now() - t0) / 1000).toFixed(1) + ' s'
const testnet = await createTestnet(6)
const { phone, Station, sound } = simulator({ work, testnet, kids, early, el })

const lists = { reef: { n: 'Reef Radio', l: 'House by the sea', t: ['house', 'beach'], c: '#FF8800' }, dune: { n: 'Dune' }, shy: null }
const stations = {}
for (const [name, list] of Object.entries(lists)) {
  const s = stations[name] = new Station(name)
  await s.catalog.ready()
  await s.catalog.append(Buffer.from(JSON.stringify(s.edition([await s.set(name + '-set', [sound(1, 0), sound(1, 1)])]))))
  await s.publish(1, list ? { list } : {})
  if (list) s.mesh.swarm.join(directoryTopic(), { server: true, client: false })
  await s.join()
}
const keyOf = (n) => hex(stations[n].key)
const last = (p) => p.events.filter((e) => e.ev === 'stations').at(-1)?.body
console.log('READY 2 listed stations and 1 not, at ' + el())

// A.
const a = phone('a', null, { idle: true }); await a.ready
await a.call(14, { on: true, dirs: a.dirs, bootstrap: testnet.bootstrap })
if (!await until(() => last(a)?.total > 0, 30000)) early('phone a: no station found in 30 s')
await until(() => last(a).total >= 2 && !last(a).looking, 15000)
const seen = last(a)
ok(seen.stations.map((s) => s.name).sort().join() === 'Dune,Reef Radio' && seen.total === 2, 'a phone with no station finds the two that are listed, not the third, at ' + el())
const reef = seen.stations.find((s) => s.name === 'Reef Radio')
ok(reef?.key === keyOf('reef') && reef.nym === nymText(nymOfKey(b4a.from(reef.key, 'hex'))) && reef.line === 'House by the sea' && reef.tags.join() === 'house,beach' && reef.color === '#FF8800' && reef.onAir, 'with its key words, line, tags and colour')
ok(Object.values(stations).every((s) => s.mesh.swarm.connections.size === 0), 'and has connected to none')

// Hidden by the listener (HiddenStations.kt), with no station yet: gone at once, and back at once.
const shown = (p) => last(p)?.stations.map((s) => s.name).sort().join()
await a.call(PREFS, { blocked: [keyOf('reef')] })
ok(!!await until(() => shown(a) === 'Dune' && last(a).total === 1, 5000), 'a station the listener hides leaves the list, and the count')
await a.call(PREFS, { blocked: [] })
ok(!!await until(() => shown(a) === 'Dune,Reef Radio', 5000), 'and comes back as soon as it is shown again')

// B.
await a.start(keyOf('dune'))
ok(!!await until(() => a.built('dune-set'), 40000), 'it picks Dune, and the music arrives, at ' + el())
await a.call(14, { on: true })
ok(!!await until(() => last(a)?.total === 2, 15000), 'the list is still there with a station playing')
await a.call(14, { on: false })
const n = a.events.length; await sleep(1500)
ok(a.events.slice(n).every((e) => e.ev !== 'stations'), 'no more lists once the screen is closed')

// C. Reef has looked, so it can tell. The phone's own DHT look would find them too, so what counts is who told.
stations.reef.mesh.dir.look()
if (!await until(() => stations.reef.mesh.dir.known.size >= 1 && !stations.reef.mesh.dir.looking, 20000)) early('station reef: has not found Dune in 20 s')
const c = phone('c', keyOf('reef')); await c.ready
if (!await until(() => c.built('reef-set'), 40000)) early('phone c: no first set in 40 s')
await c.call(14, { on: true })
const both = await until(() => { const d = last(c)?.stations.find((s) => s.name === 'Dune'); return d?.told >= 2 && d }, 20000)
ok(!!both, 'a listener of Reef hears of Dune from it as well as from the DHT')
ok(last(c)?.stations.some((s) => s.key === keyOf('reef')), 'its own station is on the list')
await c.call(PREFS, { blocked: [keyOf('dune')] })
ok(!!await until(() => !last(c).stations.some((s) => s.name === 'Dune'), 5000), 'with a station playing, a hidden one leaves the list too')

for (const p of [a, c]) await p.stop()
for (const s of Object.values(stations)) await s.stop()
await testnet.destroy()
console.log(process.exitCode ? 'FAILED' : 'ALL PASSED', el())
end(process.exitCode ?? 0)
