// Phones on one hotspot (question 15): they fetch a set about once between them and pass it on over the hotspot's Wi-Fi, and nothing goes to anyone
// else over the owner's mobile data. The app's own engine on a local testnet, silent, no ffmpeg, about 40 s.
// Every address here is this computer's own, so the phones are told (linkKinds) who isn't on their Wi-Fi.
// Usage: node tools/near-test.js. Stops itself after 150 s. Early failure (EARLY-FAIL, exit 1): a phone that ends or reports a fatal error, the two
// phones haven't found each other within 60 s.
import createTestnet from 'hyperdht/testnet.js'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import crypto from 'node:crypto'
import b4a from 'b4a'
import { Mesh, keysFromSeed, hex } from '../engine/mesh.js'
import { net4, inNets } from '../engine/net.js'
import { nearTopic } from '../engine/pointer.js'
import { topic } from '../engine/index.js'
import { kindOf } from '../engine/cost.js'
import { simulator } from './sim-lib.js'

const ok = (what, w) => { console.log((what ? 'PASS ' : 'FAIL ') + w); if (!what) process.exitCode = 1 }
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms))
const until = async (f, ms) => { const t = Date.now(); while (Date.now() - t < ms) { const v = f(); if (v) return v; await sleep(100) } return null }

// 1. the rules, with no network
{
  const nets = ['192.168.43.0/24', '10.119.4.17/24'].map(net4)
  ok(inNets('192.168.43.7', nets) && inNets('::ffff:10.119.4.200', nets), 'an address on the phone\'s own Wi-Fi is near')
  ok(!['192.168.44.7', '10.119.5.1', '100.64.1.2', '8.8.8.8', 'fe80::1', '', null, '192.168.43.999'].some((h) => inNets(h, nets)), 'any other is not, a mobile network\'s 10.x among them')
  ok(['8.8.8.0/24', '10.0.0.0/4', '10.1.2.3', '192.168.1.1/32', '100.70.0.0/16x', 'x/24', '', null].every((x) => net4(x) === null), 'and nothing that isn\'t a Wi-Fi\'s network is taken')
  const on = { path: 'lan', host: '10.119.4.200', net: { s: 1, m: 1, c: 0 } }
  ok(kindOf({ ...on, near: true }) === 'local' && kindOf(on) === 'metered' && kindOf({ ...on, path: 'relayed', near: true }) === 'metered', 'a neighbour on mobile data is asked freely only over the Wi-Fi')
}

const work = fs.mkdtempSync(path.join(os.tmpdir(), 'near-'))
const kids = new Set()
const end = (code) => { for (const p of kids) p.kill('SIGKILL'); fs.rmSync(work, { recursive: true, force: true }); process.exit(code) }
const early = (why) => { console.log('EARLY-FAIL: ' + why); end(1) }
setTimeout(() => early('test: not finished in 150 s'), 150000)
const t0 = Date.now(); const el = () => ((Date.now() - t0) / 1000).toFixed(1) + ' s'
const testnet = await createTestnet(4)
const { phone, Station, sound } = simulator({ work, testnet, kids, early, el })
const BLOCKS = 600
const S = new Station('near'); await S.catalog.ready()
const two = await S.set('two', Array.from({ length: BLOCKS }, (_, i) => sound(2, i)))
await S.catalog.append(Buffer.from(JSON.stringify(S.edition([two])))); await S.publish(1); await S.join()
const key = hex(S.key)
const who = () => { const seed = crypto.randomBytes(32); return { seed: hex(seed), key: hex(keysFromSeed(seed).keyPair.publicKey) } }
const [A, B, C, F, X] = [who(), who(), who(), who(), who()] // three on the hotspot, one at home, one that doesn't play fair
const hotspot = { profile: 'balanced', share: false, metered: true, near: ['127.0.0.0/8'], linkKinds: { [key]: 'station', [F.key]: 'listener', [X.key]: 'listener' } }
const due = (p) => p.call(7, { due: [{ id: 'two', inS: 30 }] }) // on mobile data what has been heard already isn't fetched, so the set mustn't have begun
const peer = (p, k) => (p.status?.swarm.peers ?? []).find((x) => x.key === k)

// 2. two on the hotspot, and the station on the internet
const a = phone('a', key, { ...hotspot, seed: A.seed }); const b = phone('b', key, { ...hotspot, seed: B.seed })
await Promise.all([a.ready, b.ready])
if (!await until(() => peer(a, B.key) && peer(b, A.key), 60000)) early('the two phones on the hotspot have not found each other in 60 s')
ok(a.status.sharing === false && a.status.sharesNear === true && !a.status.announce.catalog, 'they found each other at ' + el() + ', and announce themselves to nobody else')
await sleep(1000)
const was = S.sent
const dues = setInterval(() => { for (const p of [a, b]) due(p).catch(() => {}) }, 5000)
await Promise.all([due(a), due(b)])
const t = Date.now()
ok(await until(() => a.built('two') && b.built('two'), 40000), 'both have the set after ' + ((Date.now() - t) / 1000).toFixed(1) + ' s')
await sleep(500)
const copies = (S.sent - was) / BLOCKS
ok(copies < 1.3, 'fetched ' + copies.toFixed(2) + ' times over mobile data, not twice')
await S.stop() // from here on only the phones hold it

// 3. a listener at home: gets the set list from them, and no music
const f = phone('f', key, { profile: 'balanced', seed: F.seed, linkKinds: { [key]: 'station', [A.key]: 'metered', [B.key]: 'metered' } }); await f.ready
ok(await until(() => f.status?.library?.edition && (peer(f, A.key) || peer(f, B.key)), 40000), 'a listener elsewhere reaches them, station gone, and gets the set list')
const g = f.call(7, { due: [{ id: 'two', inS: -5 }] }); await g
await sleep(8000)
ok(f.status.library.held === 0 && !f.built('two'), 'but no music: ' + f.status.library.held + ' blocks')

// 4. one that asks all the same
{
  const x = new Mesh({ dir: path.join(work, 'x'), seed: b4a.from(X.seed, 'hex'), bootstrap: testnet.bootstrap })
  const core = x.store.get({ key: b4a.from(two.core, 'hex') }); await core.ready()
  x.swarm.join(topic(S.catalog.key), { server: true, client: true })
  for (const k of [A.key, B.key]) x.swarm.joinPeer(b4a.from(k, 'hex'))
  const met = await until(() => core.replicator.peers.length > 0, 20000)
  let got = 0
  const force = setInterval(() => { for (const p of core.replicator.peers) { p.remoteUploading = true; core.replicator.updatePeer?.(p) } }, 50)
  await Promise.all([0, 1, 2].map((i) => core.get(i, { timeout: 5000 }).then(() => got++, () => {})))
  clearInterval(force)
  ok(met && got === 0, 'one that asks all the same hears nothing' + (met ? '' : ' (never connected)'))
  await x.close()
}

// 5. a third phone comes to the hotspot
const c = phone('c', key, { ...hotspot, seed: C.seed }); await c.ready
await until(() => c.status?.library?.edition, 40000)
await due(c); const more = setInterval(() => due(c).catch(() => {}), 5000)
ok(await until(() => c.built('two'), 40000), 'a third phone on the hotspot has all of it from the other two, with the station gone')
clearInterval(dues); clearInterval(more)
ok(!hex(nearTopic(S.key, '1.2.3.4')).startsWith(hex(nearTopic(S.key, '1.2.3.5')).slice(0, 8)), 'another address, another meeting place')

await Promise.all([a, b, c, f].map((p) => p.stop())); await testnet.destroy()
console.log(process.exitCode ? 'FAILED' : 'ALL PASSED', el())
end(process.exitCode ?? 0)
