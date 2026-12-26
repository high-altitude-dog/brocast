// How the heartbeat and the peer exchange spread in a big crowd (docs/mesh-gossip-design.md §10 and §12): the real classes (engine/gossip.js, peers.js) on
// made-up links, no network, one process. Usage: node tools/gossip-sim.js [listeners 1000] [neighbours each 8]
//  1. one beat reaches everyone, in how many steps, and what it costs each;
//  2. one listener's announce reaches about 7 × neighbours, however many listen;
//  3. a tenth of the crowd is one person's: how much of an honest phone's table they get.
// Early failure (EARLY-FAIL, exit 1): the beat hasn't reached everyone in 30 s.
import crypto from 'hypercore-crypto'
import b4a from 'b4a'
import Persistent from 'hyperdht/lib/persistent.js'
import { Gossip, makeChain } from '../engine/gossip.js'
import { PeerExchange, makeAnnounce } from '../engine/peers.js'
import { packRecord } from '../engine/pointer.js'
import { encodeRecord } from '../engine/index.js'
import { link, later } from './fake-links.js'

const N = Number(process.argv[2] || 1000); const D = Number(process.argv[3] || 8)
const ok = (c, w) => { console.log((c ? 'PASS ' : 'FAIL ') + w); if (!c) process.exitCode = 1 }
const hex = (b) => b4a.toString(b, 'hex')
const S = crypto.keyPair()
const t0 = Math.floor(Date.now() / 1000) - 10
const chain = makeChain(crypto.randomBytes(32), S.publicKey, 1, 64)
const value = encodeRecord({ catalog: 'ab'.repeat(32), length: 1, shards: 1, state: 'on', chain: { a: hex(chain[0]), t0, iv: 121, n: 64 } })
const record = packRecord(S.publicKey, { seq: 1, value, signature: Persistent.signMutable(1, value, S) })
const bytes = {} // message number -> bytes sent by everyone
const at = new Map()
const nodes = Array.from({ length: N }, (_, i) => {
  const keyPair = crypto.keyPair()
  const n = { i, keyPair, k: hex(keyPair.publicKey), group: 'v4 ' + (i % 200) + '.' + (i % 7), links: new Set() }
  n.g = new Gossip({ now: () => Date.now(), relayMs: 0, onrecord: (p) => n.g.setRecord(p), onbeat: () => at.set(i, Date.now()) })
  n.px = n.g.px = new PeerExchange({ gossip: n.g, keyPair, now: () => Date.now() })
  n.g.follow(record.key)
  return n
})
const bad = nodes.slice(0, Math.floor(N / 10)); for (const n of bad) n.group = 'v4 66.6'
for (const n of nodes) { // each dials D / 2 others at random, so it has about D
  for (let tries = 0, made = 0; made < D / 2 && tries < 50; tries++) {
    const o = nodes[Math.floor(Math.random() * N)]
    if (o === n || n.links.has(o) || o.links.size >= 2 * D) continue
    n.links.add(o); o.links.add(n); made++
    link(n.g, o.g, { keyA: n.k, keyB: o.k, groupA: n.group, groupB: o.group, delay: 1, onsend: (b, m) => { bytes[m] = (bytes[m] ?? 0) + b } })
  }
}
nodes[0].g.setRecord(record)
await later(500)
ok(nodes.every((n) => n.g.rec), 'the record reached all ' + N)

// 1. A beat.
for (const k of Object.keys(bytes)) delete bytes[k]
at.set(0, Date.now()); const t1 = Date.now()
nodes[0].g.release(1, chain[1])
for (let ms = 0; at.size < N && ms < 30000; ms += 20) await later(20)
if (at.size < N) { console.log('EARLY-FAIL: beat: reached ' + at.size + ' of ' + N); process.exit(1) }
ok(true, 'a beat reached all ' + N + ' in ' + (Math.max(...at.values()) - t1) + ' ms; ' + (bytes[0] / N).toFixed(0) + ' bytes sent by each, with ' + (nodes.reduce((a, n) => a + n.links.size, 0) / N).toFixed(1) + ' neighbours')

// 2. An announce.
const from = nodes[N - 1]
from.px.setAbout({ shares: true, held: 100, cc: null }); from.px.tick()
for (let i = 0; i < 6; i++) { await later(30); for (const n of nodes) for (const l of n.g.links) n.px.flush(l) }
const reach = nodes.filter((n) => n.px.table.known.has(from.k)).length
ok(reach >= from.links.size && reach <= 7 * from.links.size, 'one announce reached ' + reach + ' listeners (at most 7 × ' + from.links.size + ')')

// 3. One person with a tenth of the crowd, each of theirs telling of 100 made-up listeners.
for (const n of nodes) if (n !== from) { n.px.setAbout({ shares: true, held: 50, cc: null }); n.px.tick() }
const false1 = new Set()
for (const n of bad) {
  for (let j = 0; j < 100; j++) {
    const kp = crypto.keyPair(); false1.add(hex(kp.publicKey))
    const raw = b4a.concat([b4a.from([0]), makeAnnounce(kp, S.publicKey, { ts: Math.floor(Date.now() / 1000), shares: true, held: 100 })])
    for (const l of n.g.links) l.announces.send([raw])
  }
}
for (let i = 0; i < 6; i++) { await later(50); for (const n of nodes) for (const l of n.g.links) n.px.flush(l) }
const good = nodes.filter((n) => !bad.includes(n))
const share = good.map((n) => [...n.px.table.known.keys()].filter((k) => false1.has(k)).length / Math.max(1, n.px.table.known.size))
share.sort((a, b) => a - b)
console.log('  made-up listeners in an honest table: median ' + (100 * share[share.length >> 1]).toFixed(0) + '%, worst ' + (100 * share.at(-1)).toFixed(0) + '%')
const picked = good.map((n) => n.px.table.pick()).filter((k) => k && !false1.has(k)).length
ok(picked > good.length / 2, 'the next dial goes to a real listener for ' + Math.round(100 * picked / good.length) + '% of honest phones')
process.exit()
