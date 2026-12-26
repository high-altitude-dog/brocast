// Laptop test of beat reports (docs/beat-reports.md), local testnet: no public DHT, no phones, no sound.
// The real tools/station.js runs as a subprocess on a tiny library (two 12 s Opus sets, pink noise, made locally, never sent raw). Three phones follow
// it: P1 and P2 reach the station directly; P3 reaches only P2, so its reports must flood P3 -> P2 -> station by the hello's report keys.
// Checks: reports from listeners the station has never sent music to are logged as WAITING, however many keys agree; one it has counts, and (with
// --report-quorum 1, because every phone here is on one address, so one network) is applied and a new edition published; host overrides reject /
// accept / explicit value work; a report made against another grid is ignored. Agreement across networks is in engine-test.js.
// Usage: node tools/report-test.js
import createTestnet from 'hyperdht/testnet.js'
import { spawn, execFileSync } from 'node:child_process'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import crypto from 'node:crypto'
import b4a from 'b4a'
import { Mesh, hex } from '../engine/mesh.js'
import { Reports } from '../engine/reports.js'
import { topic } from '../engine/index.js'
import { blake2b } from '../engine/builder.js'
import { parseGrid } from '../engine/beatgrid.js'

const ok = (c, w) => { console.log((c ? 'PASS ' : 'FAIL ') + w); if (!c) process.exitCode = 1 }
const sleep = (ms) => new Promise((r) => setTimeout(r, ms))
const work = fs.mkdtempSync(path.join(os.tmpdir(), 'reptest-'))
const lib = path.join(work, 'lib'); const vis = path.join(work, 'vis'); const sdir = path.join(work, 'station')
for (const d of [lib, vis, sdir]) fs.mkdirSync(d)
for (const id of ['s1', 's2']) {
  execFileSync('ffmpeg', ['-nostdin', '-v', 'error', '-y', '-f', 'lavfi', '-i', 'anoisesrc=color=pink:amplitude=0.2:duration=12:seed=3', '-ac', '2', '-ar', '48000', '-c:a', 'libopus', '-b:a', '64k', '-frame_duration', '20', '-page_duration', '1000000', '-f', 'ogg', path.join(lib, id + '.opus')])
  fs.writeFileSync(path.join(vis, id + '.viz'), crypto.randomBytes(70_000))
  fs.writeFileSync(path.join(vis, id + '.nodes'), crypto.randomBytes(5_000))
  fs.writeFileSync(path.join(vis, id + '.beats'), 'beats 8\n' + [0, 1, 2, 3].map(() => '24000 0 0 0.9').join('\n') + '\nraw\n24000 0 0 0.9\n')
}
const gridOf = (id) => blake2b(fs.readFileSync(path.join(vis, id + '.beats'))).slice(0, 16)
const grid = { s1: gridOf('s1'), s2: gridOf('s2') }

const testnet = await createTestnet(4)
const env = { ...process.env, BOOTSTRAP: JSON.stringify(testnet.bootstrap) }
const st = spawn('node', [path.resolve('tools/station.js'), '--dir', path.join(sdir, 'db'), '--seed-file', path.join(sdir, 'seed'), '--library', lib, '--visuals', vis, '--beats', vis, '--block-seconds', '4', '--report-quorum', '1', '--report-served-s', '8', '--minutes', '0'], { env, cwd: path.resolve('.') })
fs.mkdirSync(path.join(sdir, 'db'), { recursive: true })
const out = []
let buf = ''
st.stdout.on('data', (d) => { buf += d; const l = buf.split('\n'); buf = l.pop(); out.push(...l) })
st.stderr.on('data', (d) => process.stderr.write(d))
const waitLine = async (re, ms = 40000, from = 0) => { const t = Date.now(); while (Date.now() - t < ms) { const i = out.findIndex((l, n) => n >= from && re.test(l)); if (i >= 0) return out[i]; await sleep(100) } return null }
const ready = (await waitLine(/^READY /)).split(' ')
const catalogKey = b4a.from(ready[1], 'hex')
ok(!!ready[2], 'station is up')
const dbDir = path.join(sdir, 'db')
const overrides = path.join(dbDir, 'beat-overrides.json')

const phones = []
const reachStation = topic(catalogKey); const side = crypto.randomBytes(32)
for (const [n, topics] of [['p1', [reachStation]], ['p2', [reachStation, side]], ['p3', [side]]]) {
  const m = new Mesh({ dir: path.join(work, n), seed: crypto.randomBytes(32), bootstrap: testnet.bootstrap })
  m.setHello({ app: 'test', engine: 'test', heldPct: 0 })
  const r = new Reports(m)
  await r.ready()
  for (const t of topics) m.swarm.join(t)
  await m.swarm.flush()
  phones.push({ m, r, n, send: (set, kind, at_ms, value, g = grid[set]) => r.add({ set, kind, at_ms, value, grid: g, t: Date.now() }) })
}
const [P1, P2, P3] = phones
ok(!P1.m.swarm.connections.size || ![...P1.m.swarm.connections].some((c) => hex(c.remotePublicKey) === hex(P3.m.keyPair.publicKey)), 'P1 is not connected to P3')
ok(![...P3.m.swarm.connections].some((c) => hex(c.remotePublicKey) === ready[2]), 'P3 is not connected to the station')

const mark = () => out.length
const applied = (from, set, kind) => out.slice(from).filter((l) => l.startsWith('APPLIED ')).map((l) => JSON.parse(l.slice(8))).filter((a) => a.set === set && (!kind || a.kind === kind))
const editionNow = async () => {
  const c = P1.m.store.get({ key: catalogKey }); await c.ready(); await c.update({ wait: true }).catch(() => {})
  return JSON.parse(b4a.toString(await c.get(c.length - 1, { timeout: 20000 })))
}
const ed1 = await editionNow()
ok(ed1.edition === 1 && ed1.items.find((i) => i.id === 's1').visual.beats.blake2b.startsWith(grid.s1), 'edition 1 carries the original s1 beats')

// 1. bar1 on s1: bars 1, 5, 9 (beat 1 of the grid, k = 1, 5, 9): "bar 1 is grid beat 1". The station has sent none of the three any music; P3's
// report reaches it only through P2.
let m0 = mark()
P1.send('s1', 'bar1', 5000, 2500); P2.send('s1', 'bar1', 5000, 500); P3.send('s1', 'bar1', 5000, 4500)
const w1 = await waitLine(/^WAITING .*"set":"s1".*"reporters":3,"networks":0/, 30000, m0)
ok(!!w1, '3 reports (P3 via P2 only) reached the station and wait for the host: ' + w1)
ok(applied(m0, 's1').length === 0, '3 agreeing keys the station does not know: nothing applied')
// 2. P1 takes a set from the station (12 s of music), so its report counts.
{
  const core = P1.m.store.get({ key: b4a.from(ed1.items.find((i) => i.id === 's2').core, 'hex') })
  await core.ready()
  for (let i = 0; i < 3; i++) await core.get(i, { timeout: 20000 })
}
const a1 = await waitLine(/^APPLIED .*"set":"s1"/, 30000, m0)
ok(!!a1 && JSON.parse(a1.slice(8)).by === 'quorum', 'P1 has now had 12 s of music from the station: its report counts and is applied: ' + a1)
const ev = await waitLine(/^EDITION 2/, 30000, m0)
ok(!!ev, 'station published edition 2')
const ed2 = await editionNow()
const corrected = fs.readFileSync(path.join(dbDir, 'beats-corrected', 's1.beats'))
ok(ed2.edition === 2 && ed2.items.find((i) => i.id === 's1').visual.beats.blake2b === blake2b(corrected) && ed2.items.find((i) => i.id === 's2').visual.core === ed1.items.find((i) => i.id === 's2').visual.core, 'edition 2: new s1 visual core with the corrected beats; s2 unchanged')
const g2 = parseGrid(corrected.toString())
ok(g2.wins.length === 4 && g2.wins.every((w) => w.downbeat === 24000 && w.period === 24000 && w.bar0 === 0) && corrected.toString().includes('\nraw\n'), 'corrected grid: every window shifted by one beat, raw section kept')
ok(fs.readFileSync(path.join(vis, 's1.beats')).toString().includes('24000 0 0 0.9') && blake2b(fs.readFileSync(path.join(vis, 's1.beats'))).startsWith(grid.s1), 'the renderer original was not touched')
const reps = (await Promise.all([P1, P2, P3].map(async (p) => p.r.own.length))).join()
ok(reps === '1,1,1', 'each phone holds one report in its own core')

// 3. Reports that don't count, and a stale one that would, change nothing.
m0 = mark()
P2.send('s2', 'bar1', 6000, 500); P3.send('s2', 'bar1', 5000, 500)
P1.send('s1', 'bar1', 5000, 500, grid.s1) // s1's grid has changed: a report against the old one is ignored by the station now (stale flag)
await waitLine(/^REPORT .*"set":"s2"/, 20000, m0)
await sleep(2500)
ok(applied(m0, 's2').length === 0 && applied(m0, 's1').length === 0, 'reports from P2 and P3, and a stale one from P1: nothing applied')

// 4. Host overrides.
m0 = mark()
fs.writeFileSync(overrides, JSON.stringify({ s2: { beat: 'reject' } }))
await waitLine(/^OVERRIDE .*"kind":"beat"/, 10000, m0)
P1.send('s2', 'beat', 5000, 40); P2.send('s2', 'beat', 5000, 35); P3.send('s2', 'beat', 5000, 50)
await waitLine(/^REPORT .*"kind":"beat"/, 20000, m0)
await sleep(2500)
ok(applied(m0, 's2', 'beat').length === 0, 'host reject: a beat report that counts is not applied')
const said = JSON.parse((await waitLine(/^WAITING .*"set":"s2","kind":"bar1"/, 10000)).slice(8)).override // the line the station offers the host to paste
fs.writeFileSync(overrides, JSON.stringify({ s2: { ...said.s2, beat: 'reject' } })) // keep beat rejected, or P1's beat report above applies now
const a2 = await waitLine(/^APPLIED .*"set":"s2"/, 20000, m0)
ok(!!a2 && JSON.parse(a2.slice(8)).by === 'host', 'the host pastes the override from the WAITING line: bar1 is applied: ' + a2)
const m3 = mark()
fs.writeFileSync(overrides, JSON.stringify({ s2: { ...said.s2, beat: { at_ms: 5000, value: -12.5 } } }))
const a3 = await waitLine(/^APPLIED .*"kind":"beat"/, 20000, m3)
ok(!!a3 && JSON.parse(a3.slice(8)).value === -12.5, 'host explicit value applied: ' + a3)
const g3 = parseGrid(fs.readFileSync(path.join(dbDir, 'beats-corrected', 's2.beats')).toString())
ok(g3.wins.every((w) => Math.abs(w.downbeat - (24000 - 12.5 * 48)) < 1e-6), 'explicit -12.5 ms moved the grid by -600 samples (bar1 accept leaves s2 shifted by beat 1 too: ' + g3.wins[0].downbeat + ')')
fs.writeFileSync(overrides, JSON.stringify({ s2: { bar1: 'reject', beat: 'reject' } }))
const a4 = await waitLine(/^APPLIED .*"reverted":true/, 20000, m0)
ok(!!a4 && !fs.existsSync(path.join(dbDir, 'beats-corrected', 's2.beats')), 'rejecting everything reverts s2 to the original: ' + a4)

st.kill('SIGTERM')
await sleep(500)
for (const p of phones) await p.m.close()
await testnet.destroy()
fs.rmSync(work, { recursive: true, force: true })
process.exit()
