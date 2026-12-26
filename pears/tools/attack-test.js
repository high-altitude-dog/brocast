// What the threat model says is closed, tried for real (BL-199): laptop, local testnet, silent, no ffmpeg. The phones are the app's own engine
// (host/worklet.js under tools/phone-sim.js); the stations and the attackers are made here.
//  A. a hostile station: names that climb out of the music folder, impossible sizes, sound that isn't, files that aren't what the list says, broken
//     lists. The good set among them must arrive, nothing may be written outside, and the engine must run on, also after a restart.
//  B. hostile listeners, with an honest station: junk on every channel, forged records, beats and announces, a crowd of connections, and two
//     neighbours that say "the station is fine" while it is away. The phone must find the station again and get the new set.
// Not here: beat reports (report-test.js), a stolen station key (succession-test.js), the listener count, storage and the tables (engine-test.js),
// borrowed time (simtest). Usage: node tools/attack-test.js. Takes about 2.5 min; stops itself after 240 s.
// Early failure (EARLY-FAIL, exit 1): a phone that ends or reports a fatal error, no good set within 40 s.
import createTestnet from 'hyperdht/testnet.js'
import Hyperswarm from 'hyperswarm'
import Protomux from 'protomux'
import c from 'compact-encoding'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import crypto from 'node:crypto'
import b4a from 'b4a'
import hc from 'hypercore-crypto'
import { Mesh, hex } from '../engine/mesh.js'
import { makeAnnounce } from '../engine/peers.js'
import { simulator } from './sim-lib.js'

const ok = (what, w) => { console.log((what ? 'PASS ' : 'FAIL ') + w); if (!what) process.exitCode = 1 }
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms))
const until = async (f, ms) => { const t = Date.now(); while (Date.now() - t < ms) { const v = f(); if (v) return v; await sleep(200) } return null }
const work = fs.mkdtempSync(path.join(os.tmpdir(), 'attack-'))
const kids = new Set()
const end = (code) => { for (const p of kids) p.kill('SIGKILL'); fs.rmSync(work, { recursive: true, force: true }); process.exit(code) }
const early = (why) => { console.log('EARLY-FAIL: ' + why); end(1) }
setTimeout(() => early('test: not finished in 240 s'), 240000)
const t0 = Date.now(); const el = () => ((Date.now() - t0) / 1000).toFixed(1) + ' s'
const testnet = await createTestnet(4)

const { phone, Station, sound } = simulator({ work, testnet, kids, early, el })
const files = (dir) => fs.readdirSync(dir, { recursive: true, withFileTypes: true }).filter((f) => f.isFile()).map((f) => path.relative(work, path.join(f.parentPath ?? f.path, f.name)))

// A. The hostile station.
{
  const S = new Station('hostile'); await S.catalog.ready()
  const good = await S.set('good', [sound(1, 0), sound(1, 1)])
  const listed = [
    null, 5, 'set', [],
    { ...good, id: '../../escape' }, { ...good, id: '/tmp/escape' }, { ...good, id: '..' }, { ...good, id: 'a\u0000b' }, { ...good, id: {} },
    { ...good, id: 'huge', blocks: 1e9 }, { ...good, id: 'minus', blocks: -1 }, { ...good, id: 'part', blocks: 1.5 }, { ...good, id: 'badkey', core: '../..' },
    await S.set('odd', [Buffer.from([7])]), // not sound at all: this stopped the engine at every start
    await S.set('long', [Buffer.concat([Buffer.from([0xff, 0xff]), Buffer.alloc(65535, 1)])]), // one packet of 64 KB
    await S.set('few', [Buffer.from([1, 0, 0xf8])]), // one packet for a second
    await S.set('lies', [sound(2, 0)], { blake2b: 'cd'.repeat(32) }), // not the file the list says
    { ...await S.set('badvis', [sound(3, 0)]), visual: { core: good.core, blocks: 1, viz: { bytes: -5, blake2b: 7 }, nodes: 'x' } },
    good
  ]
  const photo = { core: good.core, blake2b: 'ab'.repeat(32), bytes: 100 }
  await S.catalog.append(Buffer.from(JSON.stringify(S.edition(listed, {
    photos: [{ ...photo, f: '../../escape.jpg' }, { ...photo, f: '../escape.webp' }, null, 3], chat: 'javascript:alert(1)',
    library: { items: [null, { id: '../../escape', bytes: 'x' }, { id: 'good', bytes: 1e300 }], editions: 'none' }, blossom: { free: true, servers: [5, 'http://x', null], licence: {} }
  }))))
  await S.publish(1); await S.join()
  const A = phone('a', hex(S.key)); await A.ready
  if (!await until(() => A.built('good'), 40000)) early('hostile station: its one good set did not arrive in 40 s')
  ok(true, 'the good set arrived from among the bad ones: ' + el())
  await until(() => ['odd', 'long', 'few', 'lies'].every((id) => A.state(id) === 'failed'), 15000)
  ok(['odd', 'long', 'few', 'lies'].every((id) => A.state(id) === 'failed' && !A.built(id)), "sets that aren't sound, or aren't what the list says, are left out: " + JSON.stringify(A.status.library.sets.map((s) => s.id + ' ' + s.state)))
  ok(!['huge', 'minus', 'part', 'badkey'].some((id) => A.state(id)), 'sets of impossible size are not even begun')
  ok(A.events.find((e) => e.ev === 'catalog').body.chat === null, 'a chat link that is not one is dropped')
  // Lists that are broken as a whole, one after another.
  for (const e of ['{}', 'not json', '[]', 'null', JSON.stringify(S.edition(Array.from({ length: 5000 }, (_, i) => ({ ...good, id: 's' + i, blocks: 100000 }))))]) await S.catalog.append(Buffer.from(e))
  await S.publish(2)
  await until(() => A.warnings.some((w) => w.startsWith('EDITION')), 15000); await sleep(1500)
  ok(A.alive() && A.warnings.some((w) => w.startsWith('EDITION')), 'broken set lists, and one too big for memory, are left out, and the engine runs on')
  await A.stop()
  let A2 = phone('a', hex(S.key), { seed: A.seed }); await A2.ready
  await sleep(6000)
  ok(A2.alive() && A2.edition() === 1, 'and it starts again with all that on the phone, on the last list it could use')
  await A2.stop()
  const sent = S.sent
  A2 = phone('a', hex(S.key), { seed: A.seed }); await A2.ready; await sleep(5000)
  ok(A2.alive() && S.sent === sent, 'the third start asks for no bad set again (' + (S.sent - sent) + ' blocks sent)')
  await A2.stop()
  const out = files(work).filter((f) => /escape/.test(f)).concat(fs.existsSync('/tmp/escape.opus') ? ['/tmp/escape.opus'] : [])
  ok(!out.length && files(work).every((f) => /^(phone-a|station-hostile)[/\\]/.test(f)), 'nothing was written outside the phone\'s own folder ' + out.join())
  await S.stop()
  console.log('  part A done: ' + el())
}

// B. Hostile listeners.
{
  let S = new Station('honest'); await S.catalog.ready()
  const one = await S.set('one', [sound(1, 0), sound(1, 1)])
  await S.catalog.append(Buffer.from(JSON.stringify(S.edition([one])))); await S.publish(1); await S.join()
  const P = phone('b', hex(S.key)); await P.ready
  if (!await until(() => P.built('one') && P.status?.station?.live, 40000)) early('honest station: no set or no beat in 40 s')
  const me = b4a.from(P.status.me.publicKey, 'hex')

  // Attackers connect straight to the phone. talk(mux, conn) says what each does.
  const crowd = []
  const attacker = (talk) => {
    const s = new Hyperswarm({ keyPair: hc.keyPair(), bootstrap: testnet.bootstrap })
    s.on('connection', (conn) => { conn.on('error', () => {}); try { talk(Protomux.from(conn), conn, s) } catch {} })
    s.joinPeer(me); crowd.push(s)
    return s
  }
  // They only send: what the phone answers is not in the encoding they speak, and reading it as that would end this test, not the phone.
  const deaf = (enc) => ({ preencode: enc.preencode, encode: enc.encode, decode: (state) => { state.start = state.end; return null } })
  const channel = (mux, protocol, n, onopen, as = c.raw) => { const encoding = deaf(as); const ch = mux.createChannel({ protocol, onopen: () => onopen(m) }); const m = Array.from({ length: n }, () => ch.addMessage({ encoding })); ch.open(); return m }

  // 1. Junk on every channel the phone opens: bytes, and well-formed JSON that means nothing.
  const names = ['brocast/hello/1', 'brocast/gossip/1', 'brocast/sketch/2', 'brocast/country/1', 'brocast/time/1', 'brocast/react/1', 'brocast/proof/1']
  const deep = '['.repeat(20000) + ']'.repeat(20000)
  const odd = [null, 5, 'x', [], {}, { st: 'x', sp: {} }, { st: { key: 5, seq: 'a', value: {}, sig: [] } }, { reports: 'x', reportsKey: 9 }, { reports: Array(5000).fill('ab'.repeat(32)) }, { heldPct: 'NaN', app: {}, engine: [], seen: -1, up: 'yes' }, { q: 1 }, { q: {} }, { a: 1, port: 'x' }, { k: 'ab'.repeat(32), e: 1, t: Date.now(), h: 0, s: 'zz' }, { k: {}, e: 9 }]
  for (const name of names) {
    attacker((mux) => channel(mux, name, 6, (m) => { for (const x of odd) for (const y of m) y.send(x) }, c.json))
    for (const size of [0, 1, 9, 105, 5000]) attacker((mux) => channel(mux, name, 6, (m) => { for (const y of m) y.send(crypto.randomBytes(size)) }))
    attacker((mux) => channel(mux, name, 6, (m) => m[0].send(deep), c.string))
  }
  await sleep(12000)
  ok(P.alive(), 'junk on every channel from ' + crowd.length + ' attackers: the engine runs on')
  const conns = P.status.swarm.connected
  ok(conns <= 2 * 3 * 4 && P.status.station.connected, 'and keeps the station, with ' + conns + ' connections (at most 24 on Light, all on one network here)')
  await Promise.all(crowd.splice(0).map((s) => s.destroy({ force: true })))

  // 2. Forgeries: a record with a higher number, a beat, and announces signed for another station.
  const fake = hc.keyPair()
  const lie = new Mesh({ dir: path.join(work, 'liar'), seed: crypto.randomBytes(32), bootstrap: testnet.bootstrap })
  lie.heart.follow(hex(S.key)); lie.heart._record = lie.heart._beat = () => {} // it learns nothing, and sends what follows
  lie.swarm.joinPeer(me)
  const l = await until(() => [...lie.heart.links].find((x) => x.key === hex(me)), 20000)
  if (!l) early('forger: could not connect to the phone in 20 s')
  const seq = P.status.station.seq
  l.record.send({ ...S.record, seq: seq + 5 })
  l.beat.send({ tag: seq % 256, i: 900, h: crypto.randomBytes(16), flags: 1 })
  l.announces.send([b4a.concat([b4a.from([0]), makeAnnounce(hc.keyPair(), fake.publicKey, { ts: Math.floor(Date.now() / 1000), shares: true, held: 100 })])])
  l.record.send({ ...S.record, seq: seq + 6 }); l.record.send({ ...S.record, seq: seq + 7 })
  await until(() => P.traces.some((t) => /false messages/.test(t)), 8000)
  ok(P.traces.some((t) => /false messages/.test(t)), 'forged records, beats and announces: the forger is not listened to any more')
  ok(P.status.station.seq === seq && P.status.station.live, 'and the station is still the one it was, and live')
  await lie.close()

  // 3. The station goes away. Two neighbours go on saying they are connected to it, ten times a second, and pass on no beats.
  const seed = S.seed
  await S.stop()
  const looks = P.traces.length
  const say = []
  for (let i = 0; i < 2; i++) attacker((mux) => { channel(mux, 'brocast/hello/1', 1, (m) => { say.push(setInterval(() => { try { m[0].send({ app: 'x', engine: 'x', heldPct: 100, seen: 0, up: true }) } catch {} }, 100)) }, c.json) })
  await until(() => P.status.station.live === false, 15000)
  ok(P.status.station.live === false, 'the station is away: its beats have stopped, whatever the neighbours say')
  await sleep(3000)
  S = new Station('honest', seed); await S.catalog.ready()
  const again = await S.set('one', [sound(1, 0), sound(1, 1)]); const two = await S.set('two', [sound(4, 0), sound(4, 1)])
  await S.catalog.append(Buffer.from(JSON.stringify(S.edition([again, two])))); await S.publish(2); await S.join()
  const back = Date.now()
  const got = await until(() => P.built('two'), 80000)
  ok(got, 'the station is back: the phone found it and has the new set after ' + ((Date.now() - back) / 1000).toFixed(0) + ' s, though both neighbours said there was no need to look')
  const rounds = P.traces.slice(looks).filter((t) => /looking again \(.*gossip/.test(t)).length
  ok(rounds <= 2, 'and ' + rounds + ' look-ups because of what they said, not ten a second')
  for (const x of say) clearInterval(x)
  await Promise.all(crowd.splice(0).map((s) => s.destroy({ force: true })))
  await P.stop(); await S.stop()
}

await testnet.destroy()
console.log(process.exitCode ? 'FAILED' : 'ALL PASSED', el())
end(process.exitCode ?? 0)
