// Laptop test of the engine's pure parts from 26 Dec 2026: the listener count that ages (BL-196), storage limits (BL-195), fetch order (BL-044),
// the heartbeat chain and its gossip (BL-041), whose beat reports count (BL-197), which source a block comes from (BL-045), the list of stations (BL-026),
// a station run from a phone (BL-025), and the release list (BL-201). No network, no phones, no sound; about 5 s.
// Usage: node tools/engine-test.js
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import crypto from 'hypercore-crypto'
import b4a from 'b4a'
import Persistent from 'hyperdht/lib/persistent.js'
import { Sketch, SketchLink, ListenerCount, SLOT_MS, EARLY_MS } from '../engine/sketch.js'
import { Space, setBytes, freeBytes } from '../engine/space.js'
import { order, ahead, limitS, METERED_S, TOP_UP_S } from '../engine/order.js'
import { makeChain, Chain, Gossip, BEATS } from '../engine/gossip.js'
import { openRecord, packRecord, newer } from '../engine/pointer.js'
import { encodeRecord } from '../engine/index.js'
import { saneEdition, saneItem } from '../engine/safe.js'
import { guarded, faults } from '../engine/guard.js'
import c from 'compact-encoding'
import { Reports } from '../engine/reports.js'
import { PeerExchange, PeerTable, makeAnnounce, readAnnounce, groupOf, pickToDrop, ANNOUNCE_LEN } from '../engine/peers.js'
import { RANK, CROWD_FROM, SLOW_MS, Pace, kindOf, verdict, mayPay, dueIn, lot, word } from '../engine/cost.js'
import { steer, holds, nextHeld } from '../engine/hedge.js'
import { plain, cleanListing, NAME_MAX, TAGS_MAX, LISTING_MAX } from '../engine/listing.js'
import { Directory, directoryTopic, LIVE_S, MAX, MAX_FROM, MAX_DHT } from '../engine/directory.js'
import { opusBlocks, packetMs } from '../engine/oggread.js'
import { blocks as wholeFile } from '../engine/blocks.js'
import { buildOgg, blake2b, serialOf } from '../engine/builder.js'
import { publishOrder, editionAt, itemAt, nextBoundary, running, timelineS, D_MS, NOTICE_S } from '../engine/schedule.js'
import { wordsOf, secretOf } from '../engine/words.js'
import { Publisher, BLOCK_S } from '../engine/publisher.js'
import { keysFromSeed } from '../engine/mesh.js'
import { Orbits, readRinex, pick, pack, unpack, sign as signOrbits, gpsTime, EACH } from '../engine/orbits.js'
import { Releases, openList, readBody, saysTo, toSign, toFile, fromFile, BODY_MAX } from '../engine/releases.js'
import { link, later } from './fake-links.js'
import { BeatTrust, networkOf } from './beat-trust.js'
import { BeatDesk } from './beat-desk.js'

let bad = 0
const ok = (c, w) => { console.log((c ? 'PASS ' : 'FAIL ') + w); if (!c) { bad++; process.exitCode = 1 } }
const key = () => crypto.randomBytes(32)
const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'enginetest-'))
const near = (a, b, pct) => Math.abs(a - b) <= b * pct / 100

// 1. The listener count.
{
  let t = 1000 * SLOT_MS + 1000
  const A = new ListenerCount(() => t); const B = new ListenerCount(() => t)
  const ab = new SketchLink(); const ba = new SketchLink() // A's view of B, and B's of A
  const talk = () => { let n = 0; for (let k = 0; k < 4; k++) { for (const m of A.packets(ab)) { n += m.length; B.take(m, ba) } for (const m of B.packets(ba)) { n += m.length; A.take(m, ab) } } return n }
  A.count(key()); B.count(key())
  const first = talk()
  ok(A.estimate() === 2 && B.estimate() === 2, 'two listeners count each other')
  ok(first <= 32, 'in ' + first + ' bytes, not 2 KB')
  ok(talk() === 0, 'nothing is sent when nothing has changed')
  t += SLOT_MS; talk()
  ok(A.estimate() === 2, 'a new slot does not count them twice')
  const lie = new Sketch(b4a.alloc(1024, 33)) // a made-up crowd
  const C = new SketchLink()
  const packet = b4a.concat([b4a.from([0]), b4a.from([Math.floor(t / SLOT_MS) & 255, (Math.floor(t / SLOT_MS) >>> 8) & 255, 0, 0]), lie.r])
  A.take(packet, C); talk()
  ok(A.estimate() > 1e9 && B.estimate() > 1e9, 'a false count spreads (it cannot be told from a true one)')
  t += 2 * SLOT_MS; talk()
  ok(A.estimate() === 2 && B.estimate() === 2, 'and is gone two slots later')
  B.count(null); t += 2 * SLOT_MS; talk()
  ok(A.estimate() === 1, 'a listener who left is gone two slots later')
  const s = Math.floor(t / SLOT_MS)
  ok(A.open(s - 1) && A.open(s) && !A.open(s + 1) && !A.open(s - 2), 'only the present slot and the last are taken')
  t = (s + 1) * SLOT_MS - EARLY_MS + 1; ok(A.open(s + 1), 'and the next one shortly before it starts')
  const big = new ListenerCount(() => t); for (let i = 0; i < 20000; i++) big._at(big.slot()).add(key())
  ok(near(big.estimate(), 20000, 12), '20,000 listeners read as ' + big.estimate())
  // A peer whose clock is behind asks again once its clock is right.
  let late = t - 3 * SLOT_MS
  const D = new ListenerCount(() => late); const E = new ListenerCount(() => t); E.count(key())
  const de = new SketchLink(); const ed = new SketchLink()
  for (const m of E.packets(ed)) D.take(m, de)
  ok(D.estimate() === 0, 'a phone with a slow clock takes nothing from a later slot')
  late = t
  for (const m of D.packets(de)) E.take(m, ed)
  for (const m of E.packets(ed)) D.take(m, de)
  ok(D.estimate() === 1, 'and gets it once its clock is right')
}

// 2. Storage.
{
  const GB = 1024 ** 3
  let free = 10 * GB
  const sp = new Space({ dirs: ['/x'], limit: 4 * GB, statfs: () => ({ bavail: free / 4096, bsize: 4096, frsize: 4096 }) })
  const set = (id, gb, here = false) => ({ id, bytes: gb * GB, here })
  ok(!sp.look() && sp.may('a'), 'room: anything may be fetched')
  ok(sp.plan([set('a', 2), set('b', 3), set('c', 1)]) && sp.may('a') && !sp.may('b') && sp.may('c'), 'over the limit: the set that does not fit is held back, a smaller one after it is not')
  ok(sp.status().state === 'limit' && sp.status().heldBack === 1 && sp.status().needBytes === 6 * GB, 'and the status says so')
  sp.plan([set('a', 2), set('b', 3, true), set('c', 1)]); ok(!sp.may('a') && sp.may('b') && sp.may('c'), 'sets already here count first')
  sp.allow(NaN); sp.allow(-1); ok(sp.limit === 4 * GB, 'a silly limit is ignored')
  sp.allow(8 * GB); sp.plan([set('a', 2), set('b', 3, true), set('c', 1)]); ok(sp.may('a') && sp.status().state === 'ok', 'allowed more: all fetched')
  free = 499 * 1024 ** 2; ok(sp.look() && !sp.may('a') && sp.status().state === 'full', 'under 500 MB free: nothing is fetched')
  free = 550 * 1024 ** 2; ok(!sp.look() && sp.full, 'still stopped at 550 MB')
  free = 601 * 1024 ** 2; ok(sp.look() && !sp.full, 'and on again at 601 MB')
  ok(freeBytes(['/nowhere'], () => { throw new Error('no') }) === null, 'a disk that cannot be read says nothing')
  ok(freeBytes([tmp]) > 0, 'this disk can be read')
  ok(setBytes({ seconds: 3600, listed: 1000, coreBytes: 70e6 }) === 70e6 && setBytes({ seconds: 3600, listed: 70e6, share: true }) === 140e6, 'a set that lists small and sends big counts as big; sharing takes twice the room')
}

// 3. What to fetch next.
{
  const S = (id, blocks, vis = 0) => ({ id, blocks, vis, have: new Set(), visHave: new Set(), done: false })
  const view = { done: (s) => s.done, has: (s, i) => s.have.has(i), visBlocks: (s) => s.vis, visHas: (s, i) => s.visHave.has(i) }
  const a = S('a', 100, 2); const b = S('b', 100); const c = S('c', 3)
  const due = [{ s: a, inS: -200 }, { s: b, inS: 200 }]
  const list = [...order({ due, sets: [a, b, c], bs: 4, headS: 8, view })].map((x) => x.s.id + (x.vis ? 'v' : '') + x.i)
  ok(list.slice(0, 5).join() === 'a50,a51,av0,av1,a50', 'from the playhead, then the visual, then on: ' + list.slice(0, 5).join())
  ok(list.indexOf('b0') > list.indexOf('a99') && list.indexOf('a0') > list.indexOf('b99') && list.indexOf('c0') > list.indexOf('a49'), 'the next set, then what was already heard, then the rest')
  ok(new Set(list).size === 205, 'every block comes up')
  ok([...order({ due, asked: [c], sets: [a, b, c], bs: 4, headS: 8, view })].slice(2, 5).every((x) => x.s === c), 'a set the listener asked for comes right after the head')
  for (let i = 50; i < 60; i++) a.have.add(i)
  let h = ahead({ due, bs: 4, view }); ok(h.s === 40 && h.next.s === a && h.next.i === 60, '10 blocks of 4 s from the playhead: 40 s ahead')
  a.done = true; h = ahead({ due, bs: 4, view }); ok(h.s === 200 && h.next.s === b, 'the set whole: ahead to the next one')
  b.done = true; h = ahead({ due, bs: 4, view }); ok(h.s === 600 && h.next === null, 'everything due is here')
  ok(ahead({ due: [{ s: S('d', 10), inS: 30 }], bs: 4, view }).s === 30, 'nothing due for 30 s, then missing')
  // On mobile data: up to a limit, and nothing that isn't due (user, 27 Dec 2026).
  const e = S('e', 100, 1); const f = S('f', 100, 1); const g = S('g', 50); const p = S('p', 2)
  const near = (limit, asked = []) => [...order({ due: [{ s: e, inS: -200 }, { s: f, inS: 200 }, { s: g, inS: 600 }], asked, sets: [e, f, g, p], bs: 4, headS: 8, limitS: limit, view })].map((x) => x.s.id + (x.vis ? 'v' : '') + x.i)
  let m = near(300)
  ok(m.includes('e99') && m.includes('f24') && !m.includes('f25') && m.includes('fv0'), 'mobile data, 300 s: this set to its end, 100 s of the next and its visual')
  ok(!m.some((x) => x === 'e0' || x[0] === 'g' || x[0] === 'p'), 'not what was heard, not a set that is due later, not the rest')
  ok(near(300, [p]).includes('p0') && near(300, [p]).includes('p1'), 'a set the listener asked for comes whole')
  ok(new Set(near(Infinity)).size === 254 && near(undefined).join() === near(Infinity).join(), 'on Wi-Fi: everything, as before')
  for (let i = 50; i < 100; i++) e.have.add(i); for (let i = 0; i < 25; i++) f.have.add(i); f.visHave.add(0); e.visHave.add(0)
  ok(near(300).length === 0, 'the limit reached: nothing more is asked for')
  ok(limitS(false, false) === Infinity && limitS(true, true) === METERED_S && limitS(true, false) === METERED_S - TOP_UP_S, 'and none until 15 minutes of it have been heard')
}

// 4. The heartbeat.
const stationPair = crypto.keyPair()
const record = (seq, more = {}, pair = stationPair) => { const value = encodeRecord({ catalog: 'ab'.repeat(32), length: 1, shards: 1, ...more }); return packRecord(pair.publicKey, { seq, value, signature: Persistent.signMutable(seq, value, pair) }) }
{
  const dev = key(); const pub = stationPair.publicKey
  const T0 = 1_800_000_000; let t = T0 * 1000
  const h = makeChain(dev, pub, 7)
  const chain = { a: b4a.toString(h[0], 'hex'), t0: T0, iv: 121, n: BEATS }
  const at = (i) => { t = (T0 + i * 121 + 5) * 1000 }
  const C = (seq = 7) => new Chain({ key: pub, seq, chain, now: () => t })
  ok(b4a.equals(makeChain(dev, pub, 7)[500], h[500]) && !b4a.equals(makeChain(dev, pub, 8)[500], h[500]), 'the same device and number give the same chain; another number another')
  let c = C(); ok(c.fresh(), 'live as soon as the record is signed')
  at(100); c = C(); ok(!c.fresh(), 'an old record alone does not mean live')
  ok(c.take(100, h[100]) === 'new' && c.fresh(), 'the beat due now does')
  ok(c.take(100, h[100]) === 'old' && c.take(99, h[99]) === 'old', 'known and older beats are nothing new')
  ok(c.take(101, crypto.randomBytes(16)) === 'bad' && c.take(103, h[102]) === 'bad' && c.take(BEATS + 1, h[5]) === 'bad' && c.i === 100, 'made-up, renumbered and impossible beats are refused')
  ok(C(8).take(100, h[100]) === 'bad', "another record's beats are refused")
  at(102); ok(c.fresh(), 'two intervals later still live'); at(103); ok(!c.fresh(), 'after three it is not')
  // The station is gone, and peers pass on its last beats.
  at(100); c = C(); c.take(80, h[80]); ok(!c.fresh(), 'a late joiner given an old beat does not take the station for live')
  c.take(81, h[81]); ok(!c.fresh(), 'nor with a slightly newer old one'); at(104); ok(!c.fresh(), 'nor later')
  at(110); c.take(110, h[110]); ok(c.fresh(), 'the station returns: live')
  // A phone whose clock is 40 minutes fast.
  at(100); c = C(); c.take(80, h[80]); at(101); c.take(81, h[81]); at(102); c.take(82, h[82]); ok(c.fresh(), 'a wrong clock: live once beats keep coming in step')
  at(105); ok(!c.fresh(), 'and not live when they stop')
}

// 5. Gossip between nodes, with a made-up channel: a - b - c in a row.
{
  const T0 = Math.floor(Date.now() / 1000); const dev = key(); const h = makeChain(dev, stationPair.publicKey, 5, 64)
  const rec = record(5, { chain: { a: b4a.toString(h[0], 'hex'), t0: T0 - 121 * 3, iv: 121, n: 64 }, state: 'on' })
  const node = () => { const g = new Gossip({ now: () => Date.now(), relayMs: 1, onrecord: (p) => g.setRecord(p) }); g.follow(rec.key); return g }
  const join = (x, y) => {
    const side = (g, k) => ({ key: k, up: true, seq: -1, value: null, sentBeat: 0, theirBeat: 0, tokens: 16384, at: Date.now(), ch: { cork () {}, uncork () {}, close () { this.closed = true } } })
    const lx = side(x, 'y' + Math.random()); const ly = side(y, 'x' + Math.random())
    lx.record = { send: (p) => setTimeout(() => { if (ly.up) y._record(ly, p) }, 1) }; lx.beat = { send: (m) => setTimeout(() => { if (ly.up) y._beat(ly, m) }, 1) }
    ly.record = { send: (p) => setTimeout(() => { if (lx.up) x._record(lx, p) }, 1) }; ly.beat = { send: (m) => setTimeout(() => { if (lx.up) x._beat(lx, m) }, 1) }
    x.links.add(lx); y.links.add(ly); x._send(lx); y._send(ly)
    return [lx, ly]
  }
  const wait = (ms) => new Promise((resolve) => setTimeout(resolve, ms))
  const a = node(); const b = node(); const c = node()
  a.setRecord(rec); join(a, b); const [lb] = join(b, c)
  await wait(50)
  ok(c.rec?.seq === 5 && c.live() === false, 'the record goes from node to node; not live before a beat')
  a.release(3, h[3]); await wait(50)
  ok(b.live() && c.live() && c.chain.i === 3, 'a beat reaches the far node, and the station is live there')
  const old = record(4); c._record([...c.links][0], old); ok(c.rec.seq === 5, 'an older record is not taken')
  const forged = { ...record(6), sig: rec.sig }
  const lc = [...c.links][0]
  for (let k = 0; k < 3; k++) c._record(lc, forged)
  ok(c.rec.seq === 5 && c.banned(lc.key) && lc.ch.closed && !c.links.size, 'three forged records: no longer listened to')
  ok(!!lb && b.links.size === 2, 'and nobody else is affected')
  // Two devices sign the same number.
  const x = openRecord(stationPair.publicKey, record(9, { state: 'on' })); const y = openRecord(stationPair.publicKey, record(9, { state: 'off' }))
  ok(newer(x, y) !== newer(y, x) && !newer(x, x), 'two records with one number: every phone picks the same one')
  for (const g of [a, b, c]) g.close()
}

// 6. Whose beat reports count.
{
  ok(networkOf('81.2.69.142') === networkOf('81.2.69.7') && networkOf('81.2.69.142') !== networkOf('81.2.70.142'), 'one IPv4 /24 is one network')
  ok(networkOf('2001:db8:1:2ff::1') === networkOf('2001:db8:1:200:5::9') && networkOf('2001:db8:1:2ff::1') !== networkOf('2001:db8:1:3ff::1'), 'one IPv6 /56 is one network')
  ok(networkOf('192.168.1.5') !== networkOf('192.168.1.6') && networkOf('1.2.3.4', 'relayed') === networkOf('9.9.9.9', 'relayed'), "each address on the station's own network counts; relayed listeners count together")
  const trust = new BeatTrust({ file: path.join(tmp, 'trust.json') })
  const listener = (host, s = 60) => { const peer = b4a.toString(key(), 'hex'); const rk = b4a.toString(key(), 'hex'); trust.link(rk, peer); trust.served(peer, s, () => ({ host, path: 'direct' })); return rk }
  const sybils = [1, 2, 3].map((i) => listener('81.2.69.' + i)); const cheap = listener('5.5.5.5', 20)
  ok(trust.network(cheap) === null && trust.network('ff'.repeat(32)) === null, 'a listener sent 20 s of music does not count, nor one the station never met')
  const real = ['9.1.1.1', '9.2.1.1', '9.3.1.1'].map((h) => listener(h))
  trust.save(); ok(new BeatTrust({ file: path.join(tmp, 'trust.json') }).network(real[0]) === trust.network(real[0]) && !/81\.2/.test(fs.readFileSync(path.join(tmp, 'trust.json'), 'utf8')), 'kept across a restart, with no addresses in the file')
  const beats = path.join(tmp, 'beats'); fs.mkdirSync(beats)
  fs.writeFileSync(path.join(beats, 's.beats'), 'beats 8\n' + [0, 1, 2, 3].map(() => '24000 0 0 0.9').join('\n') + '\nraw\n24000 0 0 0.9\n')
  const log = []; let published = 0
  const desk = new BeatDesk({ beatsDir: beats, outDir: path.join(tmp, 'out'), overridesFile: path.join(tmp, 'o.json'), publish: async () => { published++ }, network: (k) => trust.network(k), log: (l) => log.push(l) })
  const grid = desk._set('s').hash
  const say = (k, at, value) => desk.add({ set: 's', kind: 'bar1', at_ms: at, value, grid, t: Date.now() }, k)
  for (const k of [...sybils, cheap]) say(k, 5000, 2500)
  clearTimeout(desk.timer); await desk.evaluate()
  const w = log.filter((l) => l.startsWith('WAITING ')).map((l) => JSON.parse(l.slice(8)))
  ok(published === 0 && w.length === 1 && w[0].reporters === 4 && w[0].networks === 1, 'four keys on one network: nothing applied, and the host is told: ' + JSON.stringify(w[0]))
  await desk.evaluate(); ok(log.filter((l) => l.startsWith('WAITING ')).length === 1, 'once')
  for (const k of real) say(k, 5000, 1000)
  clearTimeout(desk.timer); await desk.evaluate()
  const app = log.filter((l) => l.startsWith('APPLIED ')).map((l) => JSON.parse(l.slice(8)))
  ok(published === 1 && app[0].by === 'quorum' && app[0].reporters === 3 && app[0].value === 2, 'three listeners on three networks: applied, whatever the others say: ' + JSON.stringify(app[0]))
  desk.close(); clearTimeout(trust.timer)
}

// 7. Places for reporters.
{
  const core = () => ({ on () {}, ready: async () => {}, close: async () => {}, length: 0, byteLength: 0, download: () => ({ destroy () {} }) })
  const mesh = { store: { get: () => core() }, refreshHello () {} }
  const r = new Reports(mesh, { maxCores: 10 })
  const keys = (n) => Array.from({ length: n }, () => b4a.toString(key(), 'hex'))
  r.hear({ reports: keys(30) }, 'flood')
  ok(r.followed.size === 10, 'one peer names 30 reporters: 10 places taken')
  const mine = keys(1); r.hear({ reportsKey: mine[0] }, 'honest'); ok(r.followed.has(mine[0]) && r.followed.size === 10, 'another peer still gets a place')
  r.hear({ reports: keys(30) }, 'other')
  const by = {}; for (const f of r.followed.values()) by[f.from] = (by[f.from] ?? 0) + 1
  ok(by.honest === 1 && Math.abs(by.flood - by.other) <= 1, 'and the places are shared out: ' + JSON.stringify(by))
  const before = r.order.join(); r.hear({ reports: keys(30) }, 'flood'); ok(r.order.join() === before, 'without taking turns')
}

// 8. Station lists that can't be used.
{
  const it = { id: 'a', core: 'ab'.repeat(32), blake2b: 'cd'.repeat(32), blocks: 10 }
  ok(saneItem(it) && !saneItem({ ...it, blocks: 1e9 }) && !saneItem({ ...it, id: '../x' }) && !saneItem({ ...it, core: 'zz' }) && !saneItem(null), 'a set with an impossible size, name or key is left out')
  const ed = { edition: 1, items: [it], block_seconds: 4, seeds: ['ab'.repeat(32)] }
  ok(saneEdition(ed) && !saneEdition(null) && !saneEdition({ ...ed, block_seconds: 0 }) && !saneEdition({ ...ed, items: {} }) && !saneEdition({ ...ed, edition: undefined }), 'and so is a whole list that cannot be read')
  const big = (n) => Array.from({ length: n }, (_, i) => ({ ...it, id: 's' + i, blocks: 100000 }))
  ok(saneEdition({ ...ed, items: [it, { ...it, blocks: 1e9 }, null] }) && saneEdition({ ...ed, items: big(20) }) && !saneEdition({ ...ed, items: big(21) }), 'one impossible set costs only itself; too many real ones are too many')
}

// 8b. Messages that make no sense (engine/guard.js): a connection may end, the engine mustn't.
{
  let got = 0
  const m = guarded({ encoding: c.json, onmessage: (x) => { got++; if (x.boom) null.x; return x.later ? Promise.reject(new TypeError('later')) : undefined } })
  const enc = (x) => c.encode(m.encoding, x)
  let e = null; try { m.encoding.decode({ start: 0, end: 4, buffer: b4a.from([3, 1, 2, 3]) }) } catch (x) { e = x }
  ok(e && e.constructor === Error && m.encoding.decode({ start: 0, end: enc({ a: 1 }).length, buffer: enc({ a: 1 }) }).a === 1, 'a message that is not JSON is an ordinary error, which only ends the connection')
  const before = faults.n; m.onmessage({ boom: true }); m.onmessage({ later: true }); m.onmessage({}); await new Promise((resolve) => setTimeout(resolve, 5))
  ok(got === 3 && faults.n === before + 2, 'one that a handler trips over is dropped, and counted')
}

// 9. Listeners telling of listeners.
{
  let t = 1_800_000_000_000
  const now = () => t
  const S = crypto.keyPair(); const other = crypto.keyPair(); const hexOf = (b) => b4a.toString(b, 'hex')
  const pair = crypto.keyPair()
  const raw = makeAnnounce(pair, S.publicKey, { ts: t / 1000, shares: true, held: 42, cc: 'NZ' })
  const a = readAnnounce(raw)
  ok(raw.length === ANNOUNCE_LEN && a.k === hexOf(pair.publicKey) && a.ts === t / 1000 && a.shares && a.held === 42 && a.cc === 'NZ', 'an announce of ' + raw.length + ' bytes says who, when, how much and where')
  ok(readAnnounce(makeAnnounce(pair, S.publicKey, { ts: 1, cc: 'nz' })).cc === null, 'no country unless it is one')

  // The tables.
  const some = (n, group, table, ts = t / 1000) => Array.from({ length: n }, () => { const p = crypto.keyPair(); const x = readAnnounce(makeAnnounce(p, S.publicKey, { ts, shares: true, held: 100 })); table.hear(x, group); return x.k })
  const table = new PeerTable({ now })
  some(500, 'v4 6.6', table)
  ok(table.known.size === 16, '500 keys told by one network: 16 places')
  const good = []
  for (let i = 0; i < 12; i++) { const k = hexOf(key()); good.push(k); table.worked(k, 'v4 9.' + i) }
  const kept = good.filter((k) => table.known.has(k)).length
  for (let i = 0; i < 500; i++) table.worked(hexOf(key()), 'v4 6.6')
  ok(good.filter((k) => table.known.has(k)).length === kept && kept >= 8, '500 connections from one network push out none that worked')
  const one = good.find((k) => table.known.has(k))
  for (let i = 0; i < 3; i++) table.failed(one)
  ok(!table.known.has(one), 'three failed dials in a row: forgotten')
  table.hear(readAnnounce(raw), 'v4 7.7'); table.failed(a.k)
  ok(![...Array(200)].some(() => table.pick() === a.k), 'and one that just failed is not dialled again at once')
  t += 121000; ok([...Array(4000)].some(() => table.pick() === a.k), 'but later, though it holds the least of all')
  ok(table.sample(16, null).length === 16 && table.sample(16, null).every((r) => r.length === ANNOUNCE_LEN), 'up to 16 are told to one that asks')
  t += 7200000; table.prune(); ok([...table.known.values()].every((e) => e.box === 'tried') && table.fresh() === 0, 'announces last 2 h')
  const back = new PeerTable({ now }); back.load(JSON.parse(JSON.stringify(table))); ok(back.known.size === table.known.size, 'those that worked are kept across a restart')

  // Nodes on made-up links: x - y - z, and a stranger.
  const node = (o = {}) => { const kp = o.keyPair ?? crypto.keyPair(); const g = new Gossip({ now, relayMs: 0 }); const px = g.px = new PeerExchange({ gossip: g, keyPair: kp, now, ...o }); g.follow(hexOf(S.publicKey)); return { g, px, kp, k: hexOf(kp.publicKey) } }
  const join = (x, y, o = {}) => link(x.g, y.g, { keyA: x.k, keyB: y.k, ...o })
  const x = node(); const y = node(); const z = node(); const w = node()
  for (const n of [x, y, z]) { n.px.setAbout({ shares: true, held: 50, cc: null }); n.px.tick() }
  join(x, y); const yz = join(y, z); join(z, w)
  await later(30)
  ok(y.px.table.known.has(x.k) && y.px.table.known.get(x.k).box === 'tried' && x.px.table.known.has(y.k), 'neighbours know each other')
  ok(z.px.table.known.has(x.k), 'and what each knew is told to one that joins and asks')
  t += 700000; for (const n of [x, y, z]) { n.px.self = null; n.px.tick() }
  await later(30)
  ok(w.px.table.known.get(x.k)?.ts !== t / 1000, 'a new announce waits for the next beat')
  for (let i = 0; i < 3; i++) { for (const n of [x, y, z, w]) for (const l of n.g.links) n.px.flush(l); await later(10) }
  ok(w.px.table.known.get(x.k)?.ts === t / 1000, 'and then goes two steps on')
  ok(!w.px.about && ![x, y, z].some((n) => n.px.table.known.get(w.k)?.raw), 'one that cannot be connected to is announced by nobody')
  // Lies.
  const liar = node(); const zl = join(liar, z)
  await later(10)
  const false1 = makeAnnounce(crypto.keyPair(), other.publicKey, { ts: t / 1000 }) // another station's listener
  for (let i = 0; i < 3; i++) { const r = b4a.from(false1); r[0] ^= i + 1; zl.a.link.announces.send([b4a.concat([b4a.from([0]), r])]) }
  await later(10)
  ok(z.g.banned(liar.k) && !z.px.table.known.has(readAnnounce(false1).k), 'three announces not signed for this station: not listened to any more')
  const pusher = node(); const zp = join(pusher, z); await later(10)
  zp.a.link.peers.send([raw]); zp.a.link.peers.send([raw]); zp.a.link.peers.send([raw]); zp.a.link.peers.send([raw]); await later(10)
  ok(z.g.banned(pusher.k), 'nor one that sends lists nobody asked for')
  const future = makeAnnounce(crypto.keyPair(), S.publicKey, { ts: t / 1000 + 3600 })
  yz.a.link.announces.send([b4a.concat([b4a.from([0]), future])]); await later(10)
  ok(!z.px.table.known.has(readAnnounce(future).k) && !z.g.strikes.has(y.k), "a wrong clock is ignored, and isn't held against the one who passed it on")
  // Dialling.
  let asked = null
  const d = node({ room: () => 1, dial: (k, done) => { asked = { k, done }; return true } })
  d.px.table.hear(a, 'v4 7.7'); d.px.table.known.get(a.k).ts = t / 1000; d.px.nextPick = 0; d.px.tick()
  ok(asked?.k === a.k, 'with room for a neighbour, one heard of is dialled'); asked.done(false); ok(d.px.table.fails.get(a.k)?.n === 1, 'and a failure is remembered')

  // Who has to go.
  const peer = (o) => ({ k: hexOf(key()), group: 'v4 6.6', out: false, keep: false, upMs: 1000, rtt: 50, gave: 0, ...o })
  const mine = [peer({ out: true, group: 'v4 1.1' }), peer({ keep: true, group: 'v4 2.2' }), peer({ gave: 5e6, group: 'v4 3.3' }), peer({ upMs: 9e6, group: 'v4 4.4' })]
  const flood = Array.from({ length: 30 }, (_, i) => peer({ upMs: 30 - i }))
  const drop = pickToDrop([...mine, ...flood], 4)
  ok(flood.some((p) => p.k === drop) && !mine.some((p) => p.k === drop), 'too many connections: one of the crowd goes, not one that gives music, has stayed, or was chosen')
  ok(pickToDrop(mine, 4) === null, 'and with nobody to spare, the newest does')
  ok(groupOf('8.8.1.1') === groupOf('8.8.200.1') && groupOf('192.168.1.2') !== groupOf('192.168.1.3'), 'one provider is one network; on the same Wi-Fi each phone is its own')
}

// 10. Which source a block comes from (cost.js), and Hypercore made to follow (hedge.js).
{
  const hexOf = (b) => b4a.toString(b, 'hex')
  const mine = '81.2.3.4'
  const kinds = [
    [{ path: 'lan', host: '192.168.1.7' }, 'local'], [{ path: 'lan', host: '192.168.1.7', seed: true, billed: true }, 'local'],
    [{ path: 'punched', host: mine }, 'hairpin'], [{ path: 'punched', host: '9.9.9.9' }, 'listener'], [{ path: 'direct', host: '9.9.9.9', seed: true }, 'station'],
    [{ path: 'punched', host: '9.9.9.9', net: { c: true } }, 'crowded'], [{ path: 'punched', host: '9.9.9.9', slow: true }, 'slow'], [{ path: 'lan', host: '192.168.1.7', slow: true }, 'local'],
    [{ path: 'relayed', host: '192.168.1.7' }, 'relayed'], [{ path: 'direct', host: '9.9.9.9', seed: true, billed: true }, 'billed'], [{ path: 'direct', host: '9.9.9.9', billed: true }, 'listener'],
    [{ path: 'punched', host: '9.9.9.9', net: { m: true } }, 'metered'], [{ path: 'lan', host: '10.1.2.3', net: { m: true } }, 'metered'], [{ path: 'lan', host: '192.168.1.7', net: { m: true } }, 'local'],
    [{ path: 'lan', host: '100.64.1.2' }, 'listener'], [{ path: null, host: null }, 'listener']
  ]
  const wrong = kinds.filter(([p, k]) => kindOf({ mine, ...p }) !== k).map(([p, k]) => k + ' read as ' + kindOf({ mine, ...p }))
  ok(!wrong.length && CROWD_FROM > 1, 'each link is taken for what it is: a mobile network\'s own addresses are not a Wi-Fi ' + wrong.join())

  const ks = Array.from({ length: 6 }, () => word(hexOf(key()))); const core = word(hexOf(key()))
  const won = ks.map(() => 0)
  for (let i = 0; i < 6000; i++) { const l = ks.map((k) => lot(k, core, i)); won[l.indexOf(Math.max(...l))]++ }
  ok(won.every((n) => near(n, 1000, 15)), 'the lots share the blocks out evenly: ' + won.join(' '))
  const me = ks[0]; const friends = ks.slice(1).map((w, k) => ({ w, k, rank: RANK.local }))
  const ask = (o) => verdict({ core, i: 5, dueS: Infinity, best: RANK.station, friends, me, shares: true, ...o })
  ok(ask({ best: RANK.local }).ask === 'yes' && ask({ best: Infinity }).ask === 'none', 'a neighbour on the Wi-Fi is always asked; a block nobody has is not left to anyone')
  ok(Array.from({ length: 50 }, (_, i) => ask({ i, dueS: 59 })).every((v) => v.ask === 'yes'), 'music due within a minute is left to nobody')
  ok(Array.from({ length: 50 }, (_, i) => ask({ i, shares: false })).every((v) => v.ask === 'wait'), 'a phone that passes nothing on leaves every block to those that do')
  ok(Array.from({ length: 50 }, (_, i) => ask({ i, best: RANK.hairpin })).every((v) => v.ask === 'yes') && ask({ best: RANK.listener, friends: friends.map((f) => ({ ...f, rank: RANK.listener })) }).ask === 'yes', 'nothing is left to one who is no cheaper than the source')
  const top = lot(me, core, 5) / 2 ** 32
  ok(ask({ best: RANK.billed, dueS: 301 }).ask === 'save' && ask({ best: RANK.billed, dueS: 119 }).ask === 'yes' && mayPay(RANK.billed, 121 + 179 * top, 2 ** 32 - 1) && !mayPay(RANK.metered, 121, 2 ** 32 - 1) && mayPay(RANK.metered, 59, 0), "traffic that costs money waits until the music is nearly due, another listener's longest")
  const s = {}; ok(dueIn([{ s, inS: -10 }], s, 0, 4) === Infinity && dueIn([{ s, inS: -10 }], s, 2, 4) === -2 && dueIn([{ s, inS: -10 }], s, 5, 4) === 10 && dueIn([], s, 5, 4) === Infinity, 'when a block is heard')
  let t = 0; const pace = new Pace({ now: () => t })
  for (let i = 0; i < 4; i++) pace.took('fast', 1500); for (let i = 0; i < 4; i++) pace.late('stuck', 1000); pace.took('new', 9 * SLOW_MS)
  ok(!pace.slow('fast') && pace.slow('stuck') && !pace.slow('new'), 'a source that keeps blocks waiting is slow, one late block is not enough'); t += 60001; ok(!pace.slow('stuck'), 'and is tried again after a minute')

  // Phones on one Wi-Fi, a station out on the internet: how many copies come in. A step is 250 ms; the station takes 4 of them for a block, a neighbour 1.
  const room = (n, blocks, share) => {
    const phones = Array.from({ length: n }, () => ({ w: word(hexOf(key())), have: new Set(), way: new Map() }))
    let sent = 0; let steps = 0
    for (; steps < 20000 && phones.some((p) => p.have.size < blocks); steps++) {
      for (const p of phones) for (const [i, at] of p.way) if (at <= steps) { p.way.delete(i); p.have.add(i) }
      for (const p of phones) {
        const f = share ? phones.filter((q) => q !== p).map((q) => ({ w: q.w, k: q, rank: RANK.local })) : []
        for (let i = 0; i < blocks && p.way.size < 4; i++) {
          if (p.have.has(i) || p.way.has(i)) continue
          const beside = share && phones.some((q) => q !== p && q.have.has(i))
          if (verdict({ core, i, dueS: Infinity, best: beside ? RANK.local : RANK.station, friends: f, me: p.w, shares: true }).ask !== 'yes') continue
          if (!beside) sent++
          p.way.set(i, steps + (beside ? 1 : 4))
        }
      }
    }
    return { copies: sent / blocks, s: steps / 4 }
  }
  const alone = room(6, 300, false); const together = room(6, 300, true)
  ok(together.copies < 1.05 && together.s < alone.s / 2, 'six phones on one Wi-Fi bring in ' + together.copies.toFixed(2) + ' copies of a set, not ' + alone.copies.toFixed(0) + ', in ' + together.s + ' s instead of ' + alone.s)

  // Hypercore: the parts of its replicator that steer() relies on, made up.
  const got = []
  const fake = (name, rank, has, o = {}) => ({ name, rank, inflight: 0, remoteUploading: true, isActive: () => true, getMaxInflight: () => 2, _remoteHasBlock: (i) => has(i), remoteBitfield: { findFirst: (v, i) => { for (; i < 100; i++) if (has(i)) return i; return -1 } }, wants: [], _maybeWant (i) { this.wants.push(i) }, _requestBlock (b) { if (!has(b.index)) { this._maybeWant(b.index); return false } b.inflight.push({ peer: this }); this.inflight++; got.push(name + b.index); return true }, ...o })
  const r = { peers: [], queue: [], _updatePeer (p) { for (const b of this.queue) if (p._requestBlock(b)) { this.queue.splice(this.queue.indexOf(b), 1); return true } return false } }
  const wifi = fake('wifi', 0, (i) => i < 3); const far = fake('far', 2, () => true); const paid = fake('paid', 7, () => true)
  r.peers = [paid, far, wifi]
  ok(steer({ replicator: r }, { rank: (p) => p.rank, may: (i, rank) => rank < 7 || i === 9 }) && !steer({ replicator: { peers: [] } }, { rank: () => 0 }), 'steer takes hold, and lets be a Hypercore it does not know')
  const block = (index, inflight = []) => ({ index, inflight })
  r.queue = [block(0), block(1), block(2), block(5)]
  while (r._updatePeer(paid));
  ok(got.join() === 'wifi0,wifi1,far2,far5', 'whoever comes up first, the block goes to the cheapest that has it and has room: ' + got.join())
  ok(wifi.wants.includes(5) === false && holds(wifi, 5) === false && wifi.wants.includes(5) && holds(far, 5), 'a neighbour without a block is asked to say when it has it')
  far.inflight = wifi.inflight = 2; r.queue = [block(9), block(8)]; got.length = 0
  while (r._updatePeer(paid));
  ok(got.join() === 'paid9' && r.queue.length === 1, 'a paid source is asked only for what it may be: the rest stays in the queue')
  far.inflight = wifi.inflight = 0; const again = block(1, [{ peer: wifi }]); far._requestBlock(again)
  ok(again.inflight.length === 2 && again.inflight[1].peer === far, 'a second try at a block does not go to the one that has it on its way')
  ok(nextHeld([wifi, far], 7) === 7 && nextHeld([wifi], 7) === Infinity && nextHeld([wifi], 1) === 1, 'the next block somebody holds')
}

// 11. The list of stations (listing.js, directory.js).
{
  // What a station may say of itself.
  ok(plain('  Beach\u202e\u200b \n Radio\u0000 ', 40) === 'Beach Radio' && plain('\u200b\u2060', 40) === '' && plain(7, 40) === '', 'a name keeps no line breaks, and nothing invisible or that turns text round')
  ok([...plain('🏖'.repeat(100), NAME_MAX)].length === NAME_MAX && plain('Zoë Ōtautahi 東京 🎧', 40) === 'Zoë Ōtautahi 東京 🎧', 'names in any script and emoji are kept, up to ' + NAME_MAX + ' characters')
  ok([...plain('e' + '\u0301'.repeat(50), 40)].length <= 3, 'no piles of accents')
  const l = cleanListing({ n: 'One', l: 'x'.repeat(500), t: ['House', 'house', '', 7, 'a', 'b', 'c', 'd', 'e'], c: '#ff8800', cc: 'nz', extra: 1 })
  ok(l.l.length === 80 && l.t.length === TAGS_MAX && l.t[0] === 'house' && l.c === '#FF8800' && !('cc' in l) && !('extra' in l), 'a listing is cut to size, its tags lower case and once each')
  ok(JSON.stringify(cleanListing(l)) === JSON.stringify(l), 'cleaning it again changes nothing, so a station does not sign a new record at each start')
  ok(cleanListing({ l: 'no name' }) === null && cleanListing('x') === null && cleanListing(null) === null, 'no name, no listing')

  // What a phone keeps.
  let t = 1_800_000_000_000
  const T = () => Math.floor(t / 1000)
  const now = () => t
  const listed = (pair, seq, more = {}, ago = 0) => {
    const h = makeChain(key(), pair.publicKey, seq, 8)
    const value = encodeRecord({ catalog: 'ab'.repeat(32), length: 1, shards: 1, state: 'on', list: { n: 'Station' }, ...more, chain: { a: b4a.toString(h[0], 'hex'), t0: T() - ago, iv: 121, n: 1024 } })
    return packRecord(pair.publicKey, { seq, value, signature: Persistent.signMutable(seq, value, pair) })
  }
  const A = crypto.keyPair(); const B = crypto.keyPair(); const C = crypto.keyPair()
  const file = path.join(tmp, 'stations.json')
  const d = new Directory({ now, file })
  d.load()
  ok(d.hear(listed(A, 1, { list: { n: 'Beach', t: ['house'] } }), 'v4 1.1') === 'new' && d.list()[0]?.name === 'Beach' && d.list()[0].nym.split(' ').length > 1, 'a listed station is shown, with its key words')
  const forged = { ...listed(B, 1), sig: listed(A, 1).sig }
  ok(d.hear(forged, 'v4 1.1') === 'bad' && d.list().length === 1, 'a listing that station did not sign is not')
  ok(d.hear(listed(B, 1, { list: undefined }), 'v4 1.1') === 'skip' && d.list().length === 1, 'nor a station that did not ask to be listed')
  ok(d.hear(listed(B, 1, {}, 60 * 3600), 'v4 1.1') === 'skip' && d.hear(listed(B, 1, {}, -5 * 3600), 'v4 1.1') === 'skip', 'nor one signed long ago, or in the future')
  d.hear(listed(A, 3, { list: { n: 'Beach 2' } }), 'v4 1.1')
  ok(d.hear(listed(A, 2, { list: { n: 'Old' } }), 'v4 2.2') === 'old' && d.list()[0].name === 'Beach 2', 'the newest record counts, whoever tells')
  d.hear(listed(B, 1, { list: { n: 'Aardvark' } }), 'v4 1.1'); d.hear(d.record(b4a.toString(A.publicKey, 'hex')), 'v4 3.3')
  ok(d.list().map((s) => s.name).join() === 'Beach 2,Aardvark', 'a station told of by two networks comes before one told of by one')
  d.hear(listed(B, 2, { list: { n: 'Aardvark' }, state: 'off', backAt: T() + 3600 }), 'v4 1.1')
  ok(d.list()[1].onAir === false && d.list()[1].backAt === T() + 3600, 'off air, and when it is back')
  d.save()
  const again = new Directory({ now, file }); again.load()
  ok(again.list().map((s) => s.name + s.told).join() === d.list().map((s) => s.name + s.told).join(), 'kept over a restart')
  fs.writeFileSync(file, '{"stations":[7,null,{"p":{"key":"zz"}}]}'); const broken = new Directory({ now, file }); broken.load(); ok(broken.list().length === 0, 'a spoiled file is an empty list')
  // A key that took over from another: one row, but only if the old key named it.
  const hexOf = (p) => b4a.toString(p.publicKey, 'hex')
  d.hear(listed(C, 1, { list: { n: 'Thief' }, from: hexOf(A) }), 'v4 1.1')
  ok(d.list().length === 3, 'a station that only says it took over hides nobody')
  d.hear(listed(A, 4, { list: { n: 'Beach 2' }, next: hexOf(C) }), 'v4 1.1')
  ok(d.list().length === 2 && !d.list().some((s) => s.name === 'Beach 2'), 'the old key goes when it named the new one')
  d.hear(listed(C, 2, { list: undefined }), 'v4 1.1'); ok(!d.list().some((s) => s.key === hexOf(C)), 'a station that takes itself off the list goes')
  t += (LIVE_S + 60) * 1000; ok(d.list().every((s) => !s.onAir), 'one that has not signed for a day goes too'); d.prune(); t += 48 * 3600e3; d.prune(); ok(d.known.size === 0, 'and is forgotten')

  // Floods.
  const f = new Directory({ now })
  const real = Array.from({ length: 20 }, () => crypto.keyPair())
  real.forEach((p, i) => f.hear(listed(p, 1, { list: { n: 'Real ' + i } }), 'v4 9.' + i))
  for (let i = 0; i < 300; i++) f.hear(listed(crypto.keyPair(), 1, { list: { n: 'Spam ' + i } }), 'v4 6.6')
  ok(f.known.size === 20 + MAX_FROM, '300 stations told of by one network: ' + MAX_FROM + ' places')
  for (let i = 0; i < 400; i++) f.hear(listed(crypto.keyPair(), 1, { list: { n: 'Spam ' + i } }), 'dht')
  ok(f.known.size <= MAX && f.known.size === 20 + MAX_FROM + MAX_DHT && f.list(Infinity).filter((s) => s.name.startsWith('Real')).length === 20, '400 from the DHT: ' + MAX_DHT + ', and none of the real ones is pushed out')
  for (let g = 0; g < 10; g++) for (let i = 0; i < 40; i++) f.hear(listed(crypto.keyPair(), 1, {}), 'v4 7.' + g)
  ok(f.known.size === MAX && f.list(Infinity).filter((s) => s.name.startsWith('Real')).length === 20, 'ten networks flooding: full at ' + MAX + ', the real ones still there')

  // Between neighbours, on the gossip channel, after the peer exchange's messages.
  t = Date.now()
  const node = (name) => {
    const g = new Gossip({ now: () => Date.now(), relayMs: 1 }); const kp = crypto.keyPair()
    g.px = new PeerExchange({ gossip: g, keyPair: kp, now: () => Date.now(), file: null, dial: () => {}, connected: () => false, room: () => 0, me: () => null })
    g.dir = new Directory({ now: () => Date.now(), gossip: g }); g.dir.loaded = true
    return { g, d: g.dir, key: b4a.toString(kp.publicKey, 'hex') }
  }
  const x = node('x'); const y = node('y')
  for (let i = 0; i < 12; i++) y.d.hear(listed(crypto.keyPair(), 1, { list: { n: 'S' + i } }), 'v4 5.' + i)
  const w = link(x.g, y.g, { keyA: x.key, keyB: y.key })
  x.d.look(); await later(50)
  ok(x.d.known.size === 12 && [...x.d.known.values()].every((e) => e.home === 'v4 2.2'), 'a neighbour tells of the stations it knows')
  const sent = w.b.sent; x.d.look(); w.a.link.getstations.send(16); await later(50)
  ok(w.b.sent === sent, 'and is asked, and answers, once in a while only')
  w.a.link.stations.send([listed(A, 1)]); await later(20)
  ok(y.d.known.size === 12, 'a list nobody asked for is not taken')
  for (let i = 0; i < 4; i++) w.a.link.stations.send([listed(A, 1)])
  await later(20); ok(y.g.banned(x.key), 'and its sender is no longer listened to')
  const quiet = node('q'); quiet.d.answers = () => false; quiet.d.hear(listed(A, 1), 'v4 5.5'); const z = node('z')
  link(z.g, quiet.g, { keyA: z.key, keyB: quiet.key }); z.d.look(); await later(50)
  ok(z.d.known.size === 0, 'a phone on mobile data tells nobody')
  ok(directoryTopic().length === 32 && !b4a.equals(directoryTopic(0), directoryTopic(1)) && LISTING_MAX < 400, 'one topic for all, with room for more')
  for (const n of [x, y, z, quiet]) { n.g.px.close(); n.g.close() }
}

// 12. A station run from a phone: files, the running order, the 24 words, publishing.
{
  // Files. A second of made-up sound: 50 packets of 20 ms, some long enough to need several lace values.
  const second = (n, i, size = 5) => b4a.concat(Array.from({ length: 50 }, (_, k) => { const p = b4a.alloc(size + (k * 37) % 300, (n + i + k) & 255); p[0] = 0xf8; const h = b4a.alloc(2); h.writeUInt16LE(p.length); return b4a.concat([h, p]) }))
  const opus = (name, n, seconds) => { const f = path.join(tmp, name); fs.writeFileSync(f, buildOgg(7, Array.from({ length: seconds }, (_, i) => second(n, i)))); return f }
  const f1 = opus('one.opus', 1, 10)
  const a = [...opusBlocks(f1, 4)]; const b = wholeFile(f1, 4)
  ok(a.length === 3 && a.every((x, i) => b4a.equals(x, b[i])), 'a file read a piece at a time gives the same blocks as read whole')
  ok(packetMs(b4a.from([0xf8])) === 20 && packetMs(b4a.from([0xf9])) === 40 && packetMs(b4a.from([0x18])) === 60 && packetMs(b4a.from([0xfb, 3])) === 60 && packetMs(b4a.alloc(0)) === 0, 'how long a packet is')
  const code = (f) => { try { for (const x of opusBlocks(f, 4)) if (!x) break; return null } catch (e) { return e.code } }
  const cut = path.join(tmp, 'cut.opus'); fs.writeFileSync(cut, fs.readFileSync(f1).subarray(0, -500))
  const text = path.join(tmp, 'text.opus'); fs.writeFileSync(text, 'x'.repeat(5000))
  const forty = path.join(tmp, 'forty.opus'); { const s = second(1, 1); s[2] = 0xf9; fs.writeFileSync(forty, buildOgg(7, [s])) }
  ok(code(cut) === 'CUT_SHORT' && code(text) === 'NOT_OPUS' && code(forty) === 'FRAMES', 'a file cut short, one that is no Opus, and one with 40 ms packets: ' + [code(cut), code(text), code(forty)].join())

  // The running order.
  const set = (id, seconds) => ({ id, title: id, artist: '', seconds, bytes: 1, sha256: '' })
  const t0 = 1_800_000_000; const ms = (t) => t * 1000 + D_MS // when t is heard
  const first = publishOrder(null, [set('a', 1000), set('b', 500)], { nowMs: ms(t0) })
  ok(first.edition.n === 1 && first.edition.start_ns / 1e9 === t0 + 1 + NOTICE_S && first.edition.from_s === 0, 'the first order starts 10 minutes after it is published')
  const L = { ...first.library, editions: [{ ...first.edition, start_ns: t0 * 1e9 }] }
  ok(itemAt(L.editions[0], t0 + 1100).k === 1 && itemAt(L.editions[0], t0 + 1100).off === 100 && itemAt(L.editions[0], t0 + 1500).k === 0, 'what is playing, round the loop')
  ok(nextBoundary(L.editions, t0 + 1100) === t0 + 1500 && nextBoundary(L.editions, t0 + 1500) === t0 + 1500, 'the next set boundary')
  const two = publishOrder(L, [set('a', 1000), set('c', 300), set('b', 500)], { nowMs: ms(t0 + 100) })
  ok(two.edition.n === 2 && two.edition.start_ns / 1e9 === t0 + 1000 && two.edition.from_s === 1000 && itemAt(two.edition, t0 + 1000).k === 1, 'a new order starts at a set boundary, with the set after the one that ended')
  const three = publishOrder(two.library, [set('b', 500)], { nowMs: ms(t0 + 200) })
  ok(three.library.editions.length === 2 && three.edition.n === 3 && three.edition.start_ns === two.edition.start_ns, 'an order still queued is replaced, at the same time')
  const four = publishOrder(two.library, [set('b', 500)], { nowMs: ms(t0 + 900) })
  ok(four.library.editions.length === 3 && four.edition.start_ns > two.edition.start_ns && running(two.library, ms(t0 + 900)).locked, 'one that starts within 10 minutes is not: the new one goes after it')
  const codeOf = (f) => { try { f(); return null } catch (e) { return e.code } }
  ok(codeOf(() => publishOrder(L, [set('a', 10)], { nowMs: ms(t0), atMs: ms(t0 + 60) })) === 'SOON' && codeOf(() => publishOrder(L, [], { nowMs: ms(t0) })) === 'EMPTY' && codeOf(() => publishOrder(L, [set('a', 1), set('a', 1)], { nowMs: ms(t0) })) === 'TWICE', 'too soon, empty, the same set twice')
  const past = publishOrder({ ...two.library }, [set('b', 500)], { nowMs: ms(t0 + 5000) })
  ok(past.library.editions[0].n === 2 && past.library.editions.length === 2, 'orders that are over are dropped')
  ok(JSON.parse(JSON.stringify(first.edition)).start_ns === first.edition.start_ns && String(first.edition.start_ns).endsWith('000000000') && timelineS(ms(t0)) === t0 && editionAt([], 1) === null, 'times are whole seconds, as text too')

  // The 24 words.
  const secret = '00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff'
  const words = wordsOf(secret)
  ok(words.length === 24 && secretOf(words.join(' ')) === secret, 'a secret as 24 words and back')
  ok(secretOf(words.map((x, i) => (i + 1) + '. ' + x.slice(0, 4).toUpperCase()).join('\n')) === secret, 'numbered, in capitals, four letters each')
  const wrong = (l) => { try { secretOf(l.join(' ')); return null } catch (e) { return e } }
  ok(wrong(words.slice(1)).count === 23 && wrong(['qqqq', ...words.slice(1)]).unknown[0] === 1, 'one short, and one that is no word of the list')
  const mine = wordsOf(secret, 'listener'); const codeFor = (l, kind) => { try { secretOf(l.join(' '), kind); return null } catch (e) { return e.code } }
  ok(secretOf(mine.join(' '), 'listener') === secret && codeFor(mine, 'station') === 'WORDS_OTHER' && codeFor(words, 'listener') === 'WORDS_OTHER' && codeFor([...mine].reverse(), 'listener') === 'WORDS', 'a station’s words are not a listener’s')
  let missed = 0; for (let i = 0; i < 1000; i++) { const s2 = b4a.toString(key(), 'hex'); const l = wordsOf(s2); const k = i % 23; [l[k], l[k + 1]] = [l[k + 1], l[k]]; if (l[k] !== l[k + 1] && !wrong(l)) missed++ }
  ok(missed < 15, 'two words that changed places are found out, but for about 1 time in 256: ' + missed + ' of 1000 missed')

  // Publishing, on a made-up engine: a Corestore on disk and no network.
  const { default: Corestore } = await import('corestore')
  const now = () => Date.now()
  const kp = keysFromSeed(b4a.from(secret, 'hex')).keyPair
  const dht = { rec: null, down: false } // the DHT, shared by the two phones
  const device = async (name) => {
    const music = path.join(tmp, name, 'music'); fs.mkdirSync(music, { recursive: true })
    const store = new Corestore(path.join(tmp, name, 'store')); await store.ready()
    const d = { packed: null, rec: null, ed: null, edAt: 0, music, store, told: 0 }
    const mesh = {
      heart: { links: new Set(), release () { d.beats = (d.beats ?? 0) + 1 } },
      swarm: { dht: {
        mutableGet: async () => { if (dht.down) throw new Error('down'); return dht.rec && { seq: dht.rec.seq, value: dht.rec.value, signature: dht.rec.signature } },
        mutablePut: async (k, value, o) => { if (dht.down) throw new Error('down'); if (!dht.rec || o.seq > dht.rec.seq) dht.rec = { seq: o.seq, value, signature: o.signMutable() } },
        announce: () => { d.listed = true; return { finished: async () => {} } }, unannounce: async () => { d.listed = false }
      } }
    }
    d.p = new Publisher({ keyPair: kp, dir: path.join(tmp, name, 'mine'), host: {
      mesh, store, music, me: b4a.toString(key(), 'hex'), log: () => {}, now, shares: () => true, room: () => !d.full, peers: () => [], told: () => { d.told++ },
      current: () => ({ packed: d.packed, rec: d.rec, ed: d.ed, edAt: d.edAt }),
      take: (packed) => d.take(packed)
    } })
    // What the engine does with a record: keeps the newest, and reads the set list it names, wherever that is.
    d.take = (packed) => { const r = openRecord(kp.publicKey, packed); if (!r || (d.rec && !newer(r, d.rec))) return; d.packed = packed; d.rec = r; d.ed = null; d.reading = d.read(r); d.p.heard(packed) }
    d.read = async (r) => { for (const x of all) { await x.p.ready; if (b4a.toString(x.p.catalog.key, 'hex') === r.catalog) { const e = JSON.parse(b4a.toString(await x.p.catalog.get(r.length - 1))); if (d.rec === r) { d.ed = e; d.edAt = r.length } } } }
    return d
  }
  const all = []
  const A = await device('A'); all.push(A); const B = await device('B'); all.push(B)
  const till = async (f) => { for (let i = 0; i < 300 && !f(); i++) await later(20); return f() }
  const err = async (f) => { try { await f(); return null } catch (e) { return e.code } }
  A.p.setAbout({ name: ' Pier Nine ', line: 'By the sea', tags: ['House'] })
  A.p.add({ file: f1, title: 'First' }); A.p.add({ file: opus('two.opus', 90, 9), title: 'Second' }); A.p.add({ file: f1, title: 'Again' }); A.p.add({ file: cut, title: 'Cut' })
  ok(await till(() => A.p.sets.every((s) => ['ready', 'failed'].includes(s.state))) && A.p.sets.map((s) => s.why ?? s.state).join() === 'ready,ready,DUPLICATE,CUT_SHORT', 'two sets ready, one added twice, one cut short: ' + A.p.sets.map((s) => s.why ?? s.state).join())
  const s0 = A.p.sets[0]
  ok(s0.seconds === 12 && blake2b(fs.readFileSync(path.join(A.music, s0.id + '.opus'))) === s0.blake2b && fs.statSync(path.join(A.music, s0.id + '.opus')).size === s0.bytes, 'the file in the music folder is the one every phone will build')
  dht.down = true; ok(await err(() => A.p.publish()) === 'OFFLINE' && !A.rec, 'no mesh: nothing is published'); dht.down = false
  const one = await A.p.publish(); await A.reading
  ok(one.edition === 1 && A.rec.seq === one.seq && A.rec.list.n === 'Pier Nine' && A.p.leading && saneEdition(A.ed) && A.ed.items.every(saneItem) && A.ed.items.length === 2 && A.listed, 'published: a signed record, a set list phones can use, and it is listed')
  ok(Math.abs(one.onAirMs - Date.now() - NOTICE_S * 1000) < 3000, 'on air in 10 minutes')
  // A co-host with the same key.
  await B.p.resume(); B.take(A.packed); await B.reading
  B.p.setAbout({ name: 'Pier Nine' }); B.p.add({ file: opus('three.opus', 40, 8), title: 'Third' }); await till(() => B.p.sets[0].state === 'ready')
  ok(!B.p.leading && await err(() => B.p.publish()) === 'BEHIND', 'a co-host cannot publish over an edition they have not looked at')
  const re = B.p.rebase(); const both = await B.p.publish(); await B.reading
  ok(re.added.length === 1 && both.edition === 2 && B.ed.items.length === 3 && B.rec.catalog !== A.rec.catalog, 'after that they can, with their set last, in a set list of their own')
  A.take(B.packed); await A.reading
  ok(!A.p.leading && A.listed === false && A.p.behind()?.edition === 2 && await err(() => A.p.publish()) === 'BEHIND', 'the first phone stands down')
  await A.p.close(); await A.store.close(); const A2 = await device('A'); all[0] = A2; A2.take(B.packed); await A2.reading; await A2.p.resume()
  ok(!A2.p.leading && A2.p.sets.length === 4 && A2.p.sets[0].state === 'ready', 'opened again, it is not the station, and has its sets')
  A2.p.rebase(); const third = await A2.p.publish()
  ok(third.edition === 3 && A2.p.leading && A2.rec.seq > B.rec.seq, 'and it can take over again')
  B.take(A2.packed); ok(!B.p.leading, 'so the other stands down')
  A2.p.stop(30); ok(A2.rec.state === 'off' && A2.rec.backAt > Date.now() / 1000 + 1700, 'a planned stop, with when it is back'); A2.p.start(); ok(A2.rec.state === 'on', 'and on again')
  // Out of reach while the co-host publishes: nothing is signed until the mesh has been asked.
  B.take(A2.packed); await B.reading; await A2.p.close(); await A2.store.close()
  B.p.rebase(); const last = await B.p.publish(); dht.down = true
  const A3 = await device('A'); all[0] = A3; A3.take(A2.packed); await A3.reading; const seq = A3.rec.seq; await A3.p.resume()
  ok(!A3.p.leading && A3.rec.seq === seq, 'offline, a phone does not take its station back on its own')
  dht.down = false; await A3.p.resume(); ok(!A3.p.leading && A3.rec.seq === last.seq, 'and online it finds the co-host is the station')
  for (const d of [A3, B]) await d.p.close()
  for (const d of [B, A3]) await d.store.close()
}

// 13. The release list (releases.js): any two of three keys, and what a phone does with it.
{
  const pairs = [0, 1, 2].map(() => crypto.keyPair()); const keys = pairs.map((p) => b4a.toString(p.publicKey, 'hex'))
  const sha = 'ab'.repeat(32)
  const text = (n, more = {}) => b4a.from(JSON.stringify({ v: 1, n, exp: 1_900_000_000, newest: { code: 7, name: '0.7', sha256: sha }, withdrawn: [{ from: 5, to: 6, why: 'It can stop finding other listeners.', off: ['find'] }], ...more }))
  const by = (body, ...who) => ({ body, sigs: who.map((k) => ({ k, sig: crypto.sign(toSign(body), pairs[k].secretKey) })) })
  const one = by(text(1), 0, 2)
  ok(openList(one, keys)?.n === 1 && openList(by(text(1), 1, 2), keys)?.n === 1, 'any two of the three keys do')
  ok(!openList(by(text(1), 1), keys) && !openList({ body: one.body, sigs: [one.sigs[0], one.sigs[0]] }, keys) && !openList({ body: one.body, sigs: [one.sigs[0], { k: 1, sig: one.sigs[0].sig }] }, keys), 'one key does not, not even twice or under another name')
  ok(!openList({ body: text(2), sigs: one.sigs }, keys) && !openList(one, keys.slice(0, 2)) && !openList(one, [keys[0], keys[0], keys[2]]), 'nor signatures of another text, two keys in all, or the same key twice among them')
  ok(!readBody(text(0)) && !readBody(text(1, { exp: 'x' })) && !readBody(text(1, { newest: { code: 1, name: '../evil', sha256: sha } })) && !readBody(text(1, { withdrawn: [{ from: 6, to: 5, why: 'x' }] })) && !readBody(b4a.alloc(BODY_MAX + 1, 32)) && !readBody(b4a.from('null')), 'a list with a mistake in it is none')
  const l = openList(one, keys)
  ok(saysTo(l, 5, 1_800_000_000).withdrawn && saysTo(l, 5, 1_800_000_000).off[0] === 'find' && saysTo(l, 5, 1_800_000_000).newest.name === '0.7', 'to a withdrawn version: why, what to turn off, and the newest')
  ok(!saysTo(l, 4, 1_800_000_000).withdrawn && saysTo(l, 4, 1_800_000_000).newest && !saysTo(l, 7, 1_800_000_000).newest && !saysTo(l, 7, 1_800_000_000).expired && saysTo(l, 7, 1_900_000_001).expired, 'to an older one, the newest one, and after the expiry date')

  // From phone to phone, and over a restart.
  const now = () => Date.now()
  const node = (file, ks = keys) => { const g = new Gossip({ now }); g.px = new PeerExchange({ gossip: g, keyPair: crypto.keyPair(), now, file: null, refused: () => false, dial: () => false, found: () => {}, log: () => {} }); g.dir = new Directory({ gossip: g, now }); const got = []; g.releases = new Releases({ gossip: g, file, keys: ks, onlist: (x) => got.push(x.n) }); return { g, r: g.releases, got } }
  const file = path.join(tmp, 'release.json')
  const A = node(null); const B = node(file); const C = node(null); const old = node(null, [])
  const id = () => b4a.toString(key(), 'hex')
  link(A.g, B.g, { keyA: id(), keyB: id() }); link(B.g, C.g, { keyA: id(), keyB: id() }); link(B.g, old.g, { keyA: id(), keyB: id() })
  await later(50)
  ok(A.r.offer(one) === 'new' && A.r.offer(one) === 'old', 'taken once'); await later(100)
  ok(B.r.n === 1 && C.r.n === 1 && C.got.join() === '1' && old.r.n === 0, 'it goes from phone to phone; an app without keys takes none')
  C.r.offer(by(text(3, { withdrawn: [] }), 0, 1)); await later(100)
  ok(A.r.n === 3 && saysTo(A.r.list, 5, 1_800_000_000).withdrawn === null, 'a newer one replaces it everywhere')
  ok(A.r.offer(by(text(2), 0, 1)) === 'old' && A.r.n === 3, 'an older one never does')
  ok(A.r.offer(by(text(4), 0)) === 'bad' && A.r.n === 3, 'nor one with a single signature')
  ok(node(file).r.n === 3 && fromFile(toFile(one)).body.equals(one.body), 'kept over a restart')
  fs.writeFileSync(file, toFile(by(text(9), 1))); ok(node(file).r.n === 0, 'a file that was tampered with is not believed')
  const liar = node(null); const L = link(liar.g, A.g, { keyA: id(), keyB: id() }); await later(20)
  for (let i = 0; i < 3; i++) { L.a.link.release.send(by(text(20 + i), 2)); await later(20) }
  ok(A.r.n === 3 && A.g.bans.size === 1, 'who sends three false lists is not listened to for an hour')
  const late = node(null); link(A.g, late.g, { keyA: id(), keyB: id() }); await later(60)
  ok(late.r.n === 3, 'a phone that joins later gets it')
  for (const x of [A, B, C, old, liar, late]) { x.g.close(); x.g.px.close() }
}

// 14. Listeners heard of and not connected to (peers.js others; BL-029).
{
  const station = b4a.toString(key(), 'hex'); const t = 1_800_000_000_000; let blockedKey = null
  const px = new PeerExchange({ gossip: { links: new Set() }, keyPair: crypto.keyPair(), now: () => t, refused: (k) => k === blockedKey })
  px.setStation(station)
  const say = (cc, agoS) => { const kp = crypto.keyPair(); const raw = makeAnnounce(kp, b4a.from(station, 'hex'), { ts: t / 1000 - agoS, cc }); px.table.hear({ ...readAnnounce(raw) }, 'v4 ' + cc + agoS); return b4a.toString(kp.publicKey, 'hex') }
  const a = say('GB', 10); say('GB', 100); say(null, 200); say('IE', 5000); const e = say('FR', 30)
  const all = px.others(2400, new Set())
  ok(all.n === 4 && all.at.GB === 2 && all.at.FR === 1 && !all.at.IE, 'those who spoke lately, and the countries of those who show one')
  blockedKey = e
  ok(px.others(2400, new Set([a])).n === 2 && !px.others(2400, new Set()).at.FR, 'not those connected, nor those blocked')
}

// 15. The satellites' orbits (orbits.js): read, checked for sense, signed by the station, and passed on to its listeners only.
{
  const T0 = Date.UTC(2026, 11, 26, 10) ; const gps0 = Math.floor(gpsTime(T0 / 1000, 18)); const f = (x) => { const [m, e] = x.toExponential(12).split('e'); return (m.replace(/^(?!-)/, ' ') + 'E' + (e[0] === '-' ? '-' : '+') + e.slice(1).padStart(2, '0')).padStart(19) }
  // A file as the service writes it: 45 satellites, and in between some of a system we don't use, a sick one, and one from the day after tomorrow.
  const words = (id, hour, { health = 0, src = 517, sqrtA = id[0] === 'E' ? 5440.6 : 5153.7, af0 = 1.234567890123e-4 } = {}) => {
    const toe = Math.floor((gps0 + (hour - 10) * 3600) / 3600) * 3600; const week = Math.floor(toe / 604800); const d = new Date((toe + 315964800) * 1000).toISOString()
    const row = (...v) => '    ' + v.map(f).join('')
    return [id + ' ' + d.slice(0, 10).replace(/-/g, ' ') + ' ' + d.slice(11, 19).replace(/:/g, ' ') + f(af0) + f(-2.5e-12) + f(0), row(61, -50.25, 4.5e-9, -1.7), row(-2.5e-6, 0.0123, 8.1e-6, sqrtA), row(toe - week * 604800, 1.1e-7, 2.4, -9e-8), row(0.96, 220.5, -1.1, -8.1e-9), row(3e-10, id[0] === 'E' ? src : 1, week, 0), row(2, health, -1e-8, 61), row(toe - week * 604800 - 7000, 4)].join('\n')
  }
  const two = (n) => String(n).padStart(2, '0')
  const glonass = ['R05 2026 12 26 08 15 00' + f(1e-5) + f(0) + f(0), ...[1, 2, 3].map(() => '    ' + [1, 2, 3, 4].map((x) => f(x)).join(''))].join('\n')
  const file = ['     3.05           NAVIGATION DATA     MIXED               RINEX VERSION / TYPE', '    18                                                      LEAP SECONDS', ' '.repeat(60) + 'END OF HEADER',
    ...Array.from({ length: 30 }, (_, i) => words('G' + two(i + 1), 8)), glonass, words('G01', 10, { af0: 2e-4 }), words('G02', 10, { health: 63 }), words('G03', 20), words('G31', 10, { sqrtA: 6000 }),
    ...Array.from({ length: 12 }, (_, i) => words('E' + two(i + 1), 9)), words('E05', 9, { src: 258, af0: 3e-4 }), words('E18', 9, { sqrtA: 5289 })].join('\n') + '\n'
  const { leap, sets } = readRinex(file); const best = pick(sets, gps0)
  const by = (sys, sv) => best.find((s) => s.sys === sys && s.sv === sv)
  ok(leap === 18 && sets.length === 48 && best.length === 42, 'read: GPS and Galileo, one set each')
  ok(Math.abs(by(1, 1).af0 - 2e-4) < 1e-12 && by(1, 2).toe === gps0 - 18 - 7200 && by(1, 3).toe === gps0 - 18 - 7200 && !by(1, 31) && !by(6, 18), 'the newest healthy one; not a sick one, one from later, or one where no satellite can be')
  ok(Math.abs(by(6, 5).af0 - 1.234567890123e-4) < 1e-12, "Galileo's pair of signals that phones hear")
  const body = pack(best, gps0, leap); const back = unpack(body)
  ok(body.length === 12 + EACH * 42 && back.sets.every((s, i) => s.toe === best[i].toe && Math.abs(s.m0 - best[i].m0) < 1e-9 && Math.abs(s.sqrtA - best[i].sqrtA) < 1e-5 && Math.abs(s.af0 - best[i].af0) < 1e-10 && Math.abs(s.e - best[i].e) < 1e-9 && Math.abs(s.crs - best[i].crs) < 0.02), 'packed and back, as fine as the satellites say it')
  const bend = (at, v) => { const b = b4a.from(body); b[at] = v; return unpack(b) }
  ok(!unpack(body.subarray(0, 500)) && !bend(4, 2) && !bend(6, 41) && !bend(12, 3) && !bend(13, 40) && !bend(0, 0) && !unpack(b4a.concat([body.subarray(0, 12 + EACH), body.subarray(12, 12 + EACH), body.subarray(12 + 2 * EACH)])), 'cut short, changed, or the same satellite twice: not one')
  const wild = pack(best.map((s, i) => i ? s : { ...s, af0: 0.05 }), gps0, leap); ok(!unpack(wild), 'a satellite clock that far out makes no sense, whoever says it')

  const boss = crypto.keyPair(); const other = crypto.keyPair(); const hexOf = (k) => b4a.toString(k.publicKey, 'hex'); let clock = T0
  const node = (station, file = null) => { const g = new Gossip({ now: () => clock }); g.px = new PeerExchange({ gossip: g, keyPair: crypto.keyPair(), now: () => clock, file: null, refused: () => false, dial: () => false, found: () => {}, log: () => {} }); g.dir = new Directory({ gossip: g, now: () => clock, file: null, hidden: () => false, dht: () => null, log: () => {} }); g.releases = new Releases({ gossip: g, file: null, log: () => {}, keys: [] }); const o = g.orbits = new Orbits({ gossip: g, file }); const got = []; o.onorbits = (m) => got.push(m); if (station) g.follow(station); return { g, o, got } }
  const id = () => b4a.toString(key(), 'hex'); const join = (a, b) => link(a.g, b.g, { keyA: id(), keyB: id() })
  const kept = path.join(tmp, 'orbits.bin'); const first = signOrbits(body, boss)
  const A = node(hexOf(boss)); const B = node(hexOf(boss), kept); const C = node(hexOf(boss)); const X = node(hexOf(other)); const lost = node(null)
  join(A, B); join(B, C); join(B, X); join(B, lost); await later(60)
  ok(A.o.offer(first) === 'new' && A.o.offer(first) === 'old', 'taken once'); await later(150)
  ok(B.got.length === 1 && C.got.length === 1 && X.got.length === 0 && lost.got.length === 0, "it goes from phone to phone, to this station's listeners only")
  ok([A, B, C, X, lost].every((n) => n.g.bans.size === 0 && n.g.strikes.size === 0), "and nobody is blamed for having another station's")
  lost.g.follow(hexOf(boss)); await later(80); ok(lost.got.length === 1, 'a phone that tunes in later gets it then')
  ok(X.o.offer(signOrbits(body, other)) === 'new', 'another station can have the same'); await later(60); ok(B.o.made === gps0 && B.g.bans.size === 0, 'and the two keep apart')
  const next = signOrbits(pack(best, gps0 + 60, leap), boss)
  ok(A.o.offer({ ...next, sig: signOrbits(next.body, other).sig }) === 'bad' && A.o.offer({ ...next, sig: first.sig }) === 'bad' && A.o.offer(signOrbits(pack(best, gps0 + 7200, leap), boss)) === 'bad' && A.o.offer(signOrbits(pack(best, gps0 - 60, leap), boss)) === 'old', 'not with a false signature, from the future, or older')
  const again = node(hexOf(boss), kept); ok(again.got.length === 1 && again.o.made === gps0, 'kept over a restart')
  again.g.follow(hexOf(other)); ok(again.o._mine() === 0, 'and not passed on as another station’s')
  clock += 15 * 86400e3; const late = node(hexOf(boss)); join(A, late); await later(60); ok(late.got.length === 0 && node(hexOf(boss), kept).got.length === 0, 'after two weeks it is no use to anyone'); clock = T0
  const liar = node(hexOf(boss)); const L = join(liar, C); await later(30)
  for (let i = 1; i < 4; i++) { L.a.link.orbits.send({ ...signOrbits(pack(best, gps0 + i, leap), other), key: boss.publicKey }); await later(20) }
  ok(C.o.made === gps0 && C.g.bans.size === 1, 'who sends three false ones is not listened to for an hour')
  for (const n of [A, B, C, X, lost, again, late, liar]) { n.g.close(); n.g.px.close() }
}

fs.rmSync(tmp, { recursive: true, force: true })
console.log(bad ? bad + ' FAILED' : 'ALL PASSED')
