// A station changes its key (engine/succession.js, docs/station-keys.md, BL-068): laptop, local testnet, silent, no public DHT. Needs ffmpeg.
// First the rules, with no network. Then the real tools/station.js and two phones (host/worklet.js under tools/phone-sim.js):
//  1. station K1 names K2 as its next key; phone A joins, builds s1 and keeps the name.
//  2. K1 stops for good. K2 starts on the kept store with K1's last record.
//  3. fresh phone B, with only K1's code, is told to move to K2; so is A after a restart.
//  4. A, now on K2, has the same edition and set at once, with no block fetched again.
// Usage: node tools/succession-test.js. Stops itself after 120 s. Early failure (EARLY-FAIL, exit 1): no READY in 40 s, a station or phone that ends by itself.
import createTestnet from 'hyperdht/testnet.js'
import Persistent from 'hyperdht/lib/persistent.js'
import { spawn, execFileSync } from 'node:child_process'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import crypto from 'node:crypto'
import b4a from 'b4a'
import RPC from 'bare-rpc'
import hc from 'hypercore-crypto'
import { packRecord } from '../engine/pointer.js'
import { Succession } from '../engine/succession.js'
import { StationRecord } from './station-record.js'

const ok = (c, w) => { console.log((c ? 'PASS ' : 'FAIL ') + w); if (!c) process.exitCode = 1 }
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms))
const until = async (f, ms) => { const t = Date.now(); while (Date.now() - t < ms) { const v = f(); if (v) return v; await sleep(200) } return null }
const hex = (b) => b4a.toString(b, 'hex')
const work = fs.mkdtempSync(path.join(os.tmpdir(), 'succession-'))
const kids = new Set()
const end = (code) => { for (const p of kids) p.kill('SIGKILL'); fs.rmSync(work, { recursive: true, force: true }); process.exit(code) }
const early = (why) => { console.log('EARLY-FAIL: ' + why); end(1) }
setTimeout(() => early('test: not finished in 120 s'), 120000)
const t0 = Date.now()
const el = () => ((Date.now() - t0) / 1000).toFixed(1) + ' s'

// The rules.
{
  const [k1, k2, k3] = [hc.keyPair(), hc.keyPair(), hc.keyPair()]
  const [a, b, c] = [k1, k2, k3].map((k) => hex(k.publicKey))
  const rec = (kp, seq, more) => { const value = b4a.from(JSON.stringify({ catalog: 'ab'.repeat(32), length: 1, shards: 1, ...more })); return packRecord(kp.publicKey, { seq, value, signature: Persistent.signMutable(seq, value, kp) }) }
  const f = path.join(work, 'rules.json')
  const s = new Succession(f)
  ok(!s.take(a, rec(k2, 1, { from: a })), 'no takeover before the station has named a next key')
  ok(s.pin(a, b, rec(k1, 1, { next: b })) === 'new' && s.pin(a, c, rec(k1, 9e15, { next: c })) === 'other' && s.nextOf(a) === b, 'the first next key is kept: a thief with the old key cannot name their own')
  ok(!s.take(a, rec(k3, 1, { from: a })), "a third key's takeover is refused")
  ok(!s.take(a, rec(k2, 1, {})) && !s.take(a, rec(k2, 1, { from: c })), "the next key's record that takes over from nobody, or from another station, is refused")
  ok(!s.take(a, { ...rec(k3, 1, { from: a }), key: b }), 'a takeover not signed by the next key is refused')
  ok(s.take(a, rec(k2, 1, { from: a })) && s.movedTo(a) === b, "the next key's own takeover is taken")
  ok(new Succession(f).movedTo(a) === b && new Succession(f).before(b)?.taken.key === b, 'and is still there after a restart')
  ok(!new Succession(f).foretold(a), 'a next key learned only as it took over is not called foretold')
  { const e = s.stations.get(a); e.seen -= 3600e3; ok(s.foretold(a) && !s.foretold(b), 'one known an hour before is'); e.seen += 3600e3 }
  s.pin(b, a, rec(k2, 2, { from: a, next: a }))
  ok(!s.take(b, rec(k1, 9, { from: b })), 'a station cannot send phones round in a circle')

  const d1 = path.join(work, 'r1'); const d2 = path.join(work, 'r2'); fs.mkdirSync(d1); fs.mkdirSync(d2)
  const quiet = () => {}
  const r1 = new StationRecord({ dir: d1, keyPair: k1, next: b, log: quiet })
  const x = r1.make({ catalog: 'ab'.repeat(32), length: 3 }); const y = r1.make({ catalog: 'ab'.repeat(32), length: 3 }); const z = r1.make({ catalog: 'ab'.repeat(32), length: 4 })
  ok(x === y && z.seq > x.seq && x.seq > 3, 'a record is signed again only when it changes, always with a higher number')
  ok(new StationRecord({ dir: d1, keyPair: k1, log: quiet }).next === b, 'the next key stays named without the flag')
  const throws = (o) => { try { return !new StationRecord({ log: quiet, ...o }) } catch { return true } }
  ok(throws({ dir: d1, keyPair: k1, next: c }), 'naming another next key is refused')
  ok(throws({ dir: d2, keyPair: k3, takesOver: path.join(d1, 'station-record.json') }), 'a key that was not named cannot take over')
  const r2 = new StationRecord({ dir: d2, keyPair: k2, takesOver: path.join(d1, 'station-record.json'), log: quiet })
  ok(r2.from === a && new StationRecord({ dir: d2, keyPair: k2, log: quiet }).from === a, 'the named key can, and it stays so without the flag')
}
if (process.exitCode) early('rules: failed, so the live part would be void')

// The live part.
const lib = path.join(work, 'lib'); const db = path.join(work, 'db'); fs.mkdirSync(lib); fs.mkdirSync(db)
execFileSync('ffmpeg', ['-nostdin', '-v', 'error', '-y', '-f', 'lavfi', '-i', 'anoisesrc=color=pink:amplitude=0.2:duration=12:seed=3', '-ac', '2', '-ar', '48000', '-c:a', 'libopus', '-b:a', '64k', '-frame_duration', '20', '-page_duration', '1000000', '-f', 'ogg', path.join(lib, 's1.opus')])
const testnet = await createTestnet(4)
const run = (name, args, opts) => {
  const p = spawn('node', args, { cwd: path.resolve('.'), ...opts }); kids.add(p)
  p.on('exit', (code) => { kids.delete(p); if (!p.wanted) early(name + ': ended by itself, code ' + code) })
  return p
}
const halt = (p) => { p.wanted = true; return p.exitCode !== null ? null : new Promise((resolve) => { p.on('exit', resolve); p.kill('SIGTERM') }) }
async function station (name, args) {
  const p = run(name, ['tools/station.js', '--dir', db, '--library', lib, '--block-seconds', '4', '--minutes', '3', ...args], { env: { ...process.env, BOOTSTRAP: JSON.stringify(testnet.bootstrap) } })
  p.out = []; let buf = ''
  p.stdout.on('data', (d) => { buf += d; const l = buf.split('\n'); buf = l.pop(); p.out.push(...l) })
  p.stderr.on('data', (d) => process.stderr.write(d))
  const ready = await until(() => p.out.find((l) => l.startsWith('READY ')), 40000)
  if (!ready) early(name + ': no READY in 40 s')
  ;[, p.catalog, p.key] = ready.split(' ')
  return p
}
const EV = { 100: 'status', 102: 'built', 103: 'warning', 104: 'fatal', 105: 'catalog', 110: 'successor' }
function phone (name, stationKey, seed = crypto.randomBytes(32).toString('hex')) {
  const dir = path.join(work, 'phone-' + name); fs.mkdirSync(path.join(dir, 'music'), { recursive: true })
  const p = run('phone ' + name, ['tools/phone-sim.js'], { stdio: ['ignore', 'inherit', 'inherit', 'pipe'] })
  const ph = { seed, p, events: [], status: null }
  const rpc = new RPC(p.stdio[3], (req) => {
    const ev = EV[req.command]; const body = JSON.parse(b4a.toString(req.data))
    if (ev === 'status') ph.status = body
    else { ph.events.push({ ev, body }); if (ev === 'fatal') early('phone ' + name + ': ' + body.text) }
  })
  const call = async (cmd, o) => { const r = rpc.request(cmd); r.send(JSON.stringify(o)); return JSON.parse(b4a.toString(await r.reply())) }
  ph.ready = (async () => {
    await call(1, { api: [1] })
    await call(2, { seed, stationKey, profile: 'balanced', share: true, count: true, dirs: { store: path.join(dir, 'store'), music: path.join(dir, 'music') }, bootstrap: testnet.bootstrap, app: 'test' })
    await call(3, { hz: 2 })
  })()
  ph.edition = () => ph.events.filter((e) => e.ev === 'catalog').map((e) => e.body.edition).pop() ?? null
  ph.trace = (re) => ph.events.find((e) => e.ev === 'warning' && re.test(String(e.body.text)))?.body.text
  ph.moved = () => ph.events.find((e) => e.ev === 'successor')?.body
  ph.stop = () => halt(p)
  return ph
}

const nextSeed = path.join(work, 'next.seed')
const next = execFileSync('node', ['tools/station-key.js', 'new', '--out', nextSeed]).toString().trim().split(' ')[1]
const s1 = await station('station K1', ['--seed-file', path.join(work, 'first.seed'), '--next', next])
console.log('PROGRESS station K1 ready ' + el())
const A = phone('a', s1.key); await A.ready
ok(await until(() => A.edition() === 1 && A.events.some((e) => e.ev === 'built'), 30000), 'A has edition 1 and built s1: ' + el())
ok(await until(() => A.trace(/named its next key/), 5000), 'A keeps the next key')
await A.stop(); await halt(s1)

const s2 = await station('station K2', ['--seed-file', nextSeed, '--takes-over', path.join(db, 'station-record.json'), '--keep-store'])
ok(s2.key === next && s2.catalog === s1.catalog, 'K2 runs with the same catalog: ' + el())
const B = phone('b', s1.key); const A2 = phone('a', s1.key, A.seed)
ok((await until(() => B.moved(), 40000))?.to === next, 'B, with only the old code, is told to move to K2: ' + el() + ' (' + B.trace(/moved to its next key/) + ')')
ok((await until(() => A2.moved(), 40000))?.to === next, 'so is A: ' + el() + ' (' + A2.trace(/moved to its next key/) + ')')
await B.stop(); await A2.stop()
const A3 = phone('a', next, A.seed); await A3.ready
ok(await until(() => A3.edition() >= 2, 15000), 'A on K2 has the new edition: ' + el())
await sleep(3000)
ok(!A3.events.some((e) => e.ev === 'built'), 'and fetched no set again')
await A3.stop(); await halt(s2)
await testnet.destroy()
console.log(process.exitCode ? 'FAILED' : 'ALL PASSED', el())
end(process.exitCode ?? 0)
