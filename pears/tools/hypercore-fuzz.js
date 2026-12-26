// Listeners that speak Hypercore badly (engine/guard.js, shield): peers that open Hypercore's channel as anyone with the station's code can, then send
// nonsense and numbers far too large, against a real core. One process, no network, no sound. Run it after every update of hypercore or protomux.
// Usage: node tools/hypercore-fuzz.js [seconds 15] [bare]. bare: without the shield, to see what it is for (it may take 1.5 GB and hang).
// Early failure (EARLY-FAIL, exit 1): stuck, so not finished 20 s after its time.
import SecretStream from '@hyperswarm/secret-stream'
import Corestore from 'corestore'
import Protomux from 'protomux'
import c from 'compact-encoding'
import crypto from 'node:crypto'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import { Worker } from 'node:worker_threads'
import { createRequire } from 'node:module'
import { shield } from '../engine/guard.js'
const require = createRequire(import.meta.url)
const caps = require('hypercore/lib/caps.js'); const { wire } = require('hypercore/lib/messages.js')
const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'probe-'))
const SECONDS = Number(process.argv[2]) || 15; const BARE = process.argv[3] === 'bare'
// On a thread of its own: a message that freezes the engine freezes this test's timers too.
new Worker("setTimeout(() => { require('fs').writeSync(1, 'EARLY-FAIL: stuck, probably in one message\\n'); process.kill(process.pid, 'SIGKILL') }, " + (SECONDS + 20) * 1000 + ')', { eval: true }).unref()
const seen = new Map(); let now = ''; let costly = 0
const faultsSeen = () => [...seen.values()].reduce((x, y) => x + y.n, 0)
const ok = (what, w) => { console.log((what ? 'PASS ' : 'FAIL ') + w); if (!what) process.exitCode = 1 }
const note = (kind, e) => { const at = String(e?.stack).split('\n').slice(1, 4).map((l) => l.trim().replace(/.*node_modules\//, '')).join(' < '); const k = kind + ' ' + e?.name + ': ' + String(e?.message).slice(0, 70) + '\n      ' + at; if (!seen.has(k)) seen.set(k, { n: 0, by: now }); seen.get(k).n++ }
process.on('uncaughtException', (e) => note('UNCAUGHT', e)); process.on('unhandledRejection', (e) => note('UNHANDLED', e))
const store = new Corestore(dir); const core = store.get({ name: 'x' }); await core.ready()
for (let i = 0; i < 40; i++) await core.append(Buffer.alloc(300, i))
async function honest () {
  const a = new SecretStream(true); const b = new SecretStream(false); a.rawStream.pipe(b.rawStream).pipe(a.rawStream)
  const other = new Corestore(path.join(dir, 'other')); const copy = other.get(core.key); await copy.ready()
  shield(Protomux.from(a)); shield(Protomux.from(b)); core.replicate(a); other.replicate(b)
  const all = (async () => { await copy.update({ wait: true }); for (let i = 0; i < core.length; i++) if ((await copy.get(i))[0] !== i) return false; return copy.length === core.length })()
  return Promise.race([all, new Promise((resolve) => setTimeout(() => resolve(false), 5000))])
}
const TYPES = ['sync', 'request', 'cancel', 'data', 'noData', 'want', 'unwant', 'bitfield', 'range', 'extension']
const R = (n) => Math.floor(Math.random() * n)
const num = () => [0, 1, 2, 7, 39, 40, 41, 64, 1000, 32768, 2 ** 31, 2 ** 32, 2 ** 40, Number.MAX_SAFE_INTEGER][R(14)]
const enc = (e, v) => { try { return c.encode(e, v) } catch { return null } }
const good = {
  sync: () => ({ fork: R(3) ? 0 : num(), length: num(), remoteLength: num(), canUpgrade: !!R(2), uploading: !!R(2), downloading: !!R(2), hasManifest: !!R(2), allowPush: !!R(2) }),
  request: () => ({ id: num(), fork: R(3) ? 0 : num(), block: R(2) ? { index: num(), nodes: num() } : null, hash: R(3) ? null : { index: num(), nodes: num() }, seek: R(3) ? null : { bytes: num(), padding: num() }, upgrade: R(2) ? { start: num(), length: num() } : null, manifest: !!R(2), priority: num() }),
  cancel: () => ({ request: num() }), noData: () => ({ request: num(), reason: num() }),
  data: () => ({ request: num(), fork: 0, block: { index: num(), value: crypto.randomBytes(R(400)), nodes: [] }, hash: null, seek: null, upgrade: R(2) ? { start: num(), length: num(), nodes: [], additionalNodes: [], signature: crypto.randomBytes(64) } : null, manifest: null }),
  want: () => ({ start: num(), length: num() }), unwant: () => ({ start: num(), length: num() }),
  bitfield: () => ({ start: num(), bitfield: new Uint32Array(R(3000)).fill(R(2) ? 0xffffffff : 5) }),
  range: () => ({ drop: !!R(2), start: num(), length: num() }),
  extension: () => ({ name: ['x', '', '__proto__', 'constructor'][R(4)], message: crypto.randomBytes(R(50)) })
}
// Half the time the one attacked has nothing yet and is asking for blocks, as a phone that has just joined does.
const wants = new Corestore(path.join(dir, 'wants')).get(core.key); await wants.ready()
for (let i = 0; i < 40; i += 3) wants.get(i).catch(() => {})
const t0 = Date.now(); let n = 0
while (Date.now() - t0 < (SECONDS) * 1000) {
  const a = new SecretStream(true); const b = new SecretStream(false); a.rawStream.pipe(b.rawStream).pipe(a.rawStream)
  a.on('error', () => {}); b.on('error', () => {})
  const victimInit = !!R(2); const victim = victimInit ? a : b; const bad = victimInit ? b : a
  if (!BARE) shield(Protomux.from(victim))
  ;(R(2) ? core : wants).replicate(victim)
  const mux = Protomux.from(bad)
  await Promise.race([Promise.all([a.opened, b.opened]), new Promise((resolve) => setTimeout(resolve, 500))])
  const type = R(11)
  const ch = mux.createChannel({ protocol: 'hypercore/alpha', id: core.discoveryKey, handshake: wire.handshake, messages: TYPES.map(() => ({ encoding: { preencode: c.raw.preencode, encode: c.raw.encode, decode: (s) => { s.start = s.end; return null } } })) })
  ch.open({ seeks: true, capability: R(12) ? caps.replicate(bad.isInitiator, core.key, bad.handshakeHash) : crypto.randomBytes(32) })
  const sent = []; const raw = []; const m0 = process.memoryUsage().rss; const c0 = process.cpuUsage(); const f0 = faultsSeen()
  if (R(2)) { const v = { fork: 0, length: 40, remoteLength: 40, canUpgrade: true, uploading: true, downloading: true, hasManifest: true, allowPush: true }; const x = enc(wire.sync, v); if (x) ch.messages[0].send(x) }
  for (let i = 0; i < 6; i++) {
    const t = type === 10 ? R(10) : type; const junk = R(2)
    const buf = junk ? crypto.randomBytes([0, 1, 2, 5, 17, 60, 700][R(7)]) : enc(wire[TYPES[t]], good[TYPES[t]]())
    if (buf) { ch.messages[t].send(buf); raw.push([t, buf.toString('hex')]); sent.push(TYPES[t] + (junk ? ' junk ' : ' ') + buf.length) }
  }
  now = sent.join(', ')
  await new Promise((resolve) => setTimeout(resolve, 12))
  const cpu = process.cpuUsage(c0); const ms = Math.round((cpu.user + cpu.system) / 1000); const mb = Math.round((process.memoryUsage().rss - m0) / 1e6)
  const ends = faultsSeen() - f0
  if (ms > 1000 || mb > 150 || ends) { costly++; if (costly <= 10) console.log((ends ? 'the engine would have ended' : ms + ' ms, ' + mb + ' MB') + ' after ' + now + ' ' + JSON.stringify(raw)) }
  a.destroy(); b.destroy(); n++
  if (n % 50 === 0) await new Promise((resolve) => setTimeout(resolve, 20))
}
const works = (await core.get(3)).length === 300
for (const [k, v] of seen) console.log(v.n + '× ' + k)
ok(n > 200, n + ' connections, each with six messages of nonsense, in ' + SECONDS + ' s')
ok(!seen.size, 'nothing got past the guard that would end the engine')
ok(!costly, 'none cost more than 1 s or 150 MB; ' + Math.round(process.memoryUsage().rss / 1e6) + ' MB in all')
ok(!wants.contiguousLength || (await wants.get(0))[0] === 0, 'no false block was taken')
ok(works && await honest(), 'and an honest peer still gets every block')
fs.rmSync(dir, { recursive: true, force: true })
console.log(process.exitCode ? 'FAILED' : 'ALL PASSED'); process.exit(process.exitCode ?? 0)
