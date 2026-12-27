// The keeper (BL-256, keeper/): a computer that keeps a station on air while the station's phone is off. Laptop, local testnet, silent, no ffmpeg, about 1 min.
//  0. its rules and words, with no network.
//  A. a phone publishes two sets; a keeper that has only the station's link gets both and says so, and isn't counted as a listener.
//  B. the phone goes away: a new listener gets everything from the keeper.
//  C. the keeper's engine is killed: it starts again by itself. The keeper is stopped and started, with no station and no listener anywhere: a new
//     listener still finds the station and gets everything.
//  D. a second keeper in the same folder, a wrong link and a limit reached are refused in plain words.
// Usage: node tools/keep-test.js. Stops itself after 200 s. Early failure (EARLY-FAIL, exit 1): a phone or the keeper that ends by itself, sets not ready in
// 20 s, nothing published in 30 s, no set at the keeper in 60 s.
import createTestnet from 'hyperdht/testnet.js'
import { spawn, spawnSync } from 'node:child_process'
import crypto from 'node:crypto'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import { buildOgg } from '../engine/builder.js'
import { again, asked, endOf, facts, line, news, room, stationOf } from '../keeper/plan.js'
import { nymOfKey, nymText } from '../engine/nym.js'
import { simulator } from './sim-lib.js'

const ok = (what, w) => { console.log((what ? 'PASS ' : 'FAIL ') + w); if (!what) process.exitCode = 1 }
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms))
const until = async (f, ms) => { const t = Date.now(); while (Date.now() - t < ms) { const v = await f(); if (v) return v; await sleep(200) } return null }

// 0.
const K = 'ab'.repeat(32); const R = 'cd'.repeat(32)
ok(stationOf(`brocast://station/${K}`).key === K && stationOf(` ${K.toUpperCase()} `).key === K && stationOf(`brocast://station/${K}?relay=${R}`).relay === R && stationOf(`brocast://station/${K}?a=1&relay=${R}&b=2`).relay === R, 'a station by its link, by its bare code, and with its relay')
ok([`brocast://pass/${K}/x`, K.slice(1), `https://x/${K}`, '', null, `brocast://station/${K}/../x`].every((x) => stationOf(x) === null), 'and nothing else')
const day = new Date(2026, 11, 27, 12).getTime()
ok(asked([K, '--until', '2026-12-31'], day).until === new Date(2026, 11, 31, 23, 59, 59, 999).getTime() && asked([K, '--until', '2026-12-26'], day).wrong && asked([K, '--until', '2026-02-30'], day).wrong && endOf('31.12.2026') === null, 'the last day counts to its end; a day that has passed, or isn’t one, is refused')
ok(asked([K, K, `brocast://station/${R}`, '--gb', '50', '--up-gb', '900']).stations.length === 2 && asked([K, '--gb', '0']).wrong && asked([K, '--gb']).wrong && asked([K, '--what', '1']).wrong && asked([]).wrong && asked(['--help']).help, 'several stations, each once; anything it can’t understand is said, not guessed')
ok([0, 1, 2, 20].map(again).join() === '1000,2000,4000,300000', 'it waits longer after each stop, 5 minutes at most')
const GB = 1024 ** 3
ok(room({ memTotal: GB, memAvailable: 0.8 * GB }, 'all').phones === 192 && room({ memTotal: 32 * GB, memAvailable: 8 * GB }).phones === 64 && room({ memTotal: 0.5 * GB, memAvailable: 0.3 * GB }, 'light').phones === 24 && asked([K, '--share', 'toString']).wrong, 'a rented server with 1 GB has room for 192 phones at once, a laptop gives 64')
const snap = (sets, more = {}) => ({ phase: 'x', library: { sets, edition: 1 }, swarm: { connected: 1 }, station: { connected: false }, space: { state: 'ok' }, ...more })
const built = { state: 'built', pct: 100 }; const half = { state: 'building', pct: 50 }; const back = { state: 'held-back', pct: 0 }
ok(/^Both sets are here\. The station itself is away; its music goes on from here\. 1 phone connected, 1\.5 GB sent this month\.$/.test(line(facts(snap([built, built])), 1.5e9)), line(facts(snap([built, built])), 1.5e9))
ok(/^1 of 3 sets are here, 50 % of the music\./.test(line(facts(snap([built, half, back])))) && /1 set doesn't fit: allow more with --gb/.test(line(facts(snap([built, half, back])))), line(facts(snap([built, half, back]))))
ok(news(facts(snap([built, half]))) !== news(facts(snap([built, built]))) && news(facts(snap([built]))) === news(facts(snap([built], { swarm: { connected: 9 } }))), 'a new set is news, another phone isn’t')

// The rest on a network of its own.
const work = fs.mkdtempSync(path.join(os.tmpdir(), 'keep-'))
const kids = new Set()
const end = (code) => { for (const p of kids) p.kill('SIGKILL'); fs.rmSync(work, { recursive: true, force: true }); process.exit(code) }
const early = (why) => { console.log('EARLY-FAIL: ' + why); end(1) }
setTimeout(() => early('test: not finished in 200 s'), 200000)
const t0 = Date.now(); const el = () => ((Date.now() - t0) / 1000).toFixed(1) + ' s'
const testnet = await createTestnet(6)
const { phone, sound } = simulator({ work, testnet, kids, early, el })
const MINE = 15
const file = (name, n, seconds) => { const f = path.join(work, name + '.opus'); fs.writeFileSync(f, buildOgg(n, Array.from({ length: seconds }, (_, i) => sound(n, i)))); return f }
const mine = (p, op, more = {}) => p.call(MINE, { op, ...more })
const env = { ...process.env, BROCAST_BOOTSTRAP: JSON.stringify(testnet.bootstrap) }
const dir = path.join(work, 'keeper')
function keeper (link) {
  const p = spawn('node', ['keeper/keep.js', link, '--dir', dir, '--gb', '1'], { env, stdio: ['ignore', 'pipe', 'inherit'] }); kids.add(p)
  const k = { p, said: '', code: undefined }
  p.stdout.on('data', (d) => { k.said += d; if (process.env.VERBOSE) process.stdout.write('  ' + d) })
  p.on('exit', (code) => { kids.delete(p); k.code = code; if (!k.wanted) early('the keeper ended by itself, code ' + code + ': ' + k.said.slice(-300)) })
  k.stop = async () => { k.wanted = true; const gone = new Promise((resolve) => p.on('exit', resolve)); p.kill('SIGTERM'); await gone; return k.code }
  return k
}
const state = (key) => { try { return JSON.parse(fs.readFileSync(path.join(dir, key.slice(0, 16), 'status.json'), 'utf8')) } catch { return null } }

// A.
const maker = phone('key', null, { idle: true }); await maker.ready
const { secret, key, nym } = await mine(maker, 'new', { sources: [{ name: 'host-csprng', hex: crypto.randomBytes(32).toString('hex') }] })
await maker.stop()
const a = phone('a', key, { mine: { secret } }); await a.ready
await mine(a, 'about', { about: { name: 'Pier Nine' } })
await mine(a, 'add', { file: file('one', 1, 40), title: 'One' }); await mine(a, 'add', { file: file('two', 2, 30), title: 'Two' })
const drafted = await until(async () => { const s = await mine(a, 'status'); return s.sets.every((x) => x.state === 'ready') && s }, 20000)
if (!drafted) early('phone a: the sets are not ready in 20 s')
if (!await Promise.race([mine(a, 'publish'), sleep(30000).then(() => null)])) early('phone a: nothing published in 30 s')
const [one, two] = drafted.order
console.log('READY published at ' + el())
const k1 = keeper(`brocast://station/${key}`)
if (!await until(() => state(key)?.here > 0, 60000)) early('the keeper has no set in 60 s: ' + k1.said.slice(-300))
ok(!!await until(() => state(key)?.whole && /Both sets are here\. The station itself is connected/.test(k1.said), 30000), 'the keeper has both sets, and says so, at ' + el())
ok(k1.said.includes('Pier Nine (' + nym + ')') && !k1.said.includes(secret), 'by the station’s name')
const hash = (f) => crypto.createHash('sha256').update(fs.readFileSync(f)).digest('hex')
const held = (id) => path.join(dir, key.slice(0, 16), 'music', id + '.opus')
ok([one, two].every((id) => hash(held(id)) === hash(path.join(a.dir, 'music', id + '.opus'))), 'the same files as on the phone they came from')
const full = await until(() => a.status?.swarm.peers.find((p) => p.app === 'keeper' && p.heldPct === 100), 25000)
ok(!!full && full.nym === nymText(nymOfKey(Buffer.from(full.key, 'hex'))) && full.was === null, 'the station’s phone sees somebody who has every set, by a station’s kind of name, at ' + el())
ok(a.status.listeners.estimate === 1, 'and still counts one listener, itself: ' + a.status.listeners.estimate)

// B.
await a.stop()
const b = phone('b', key); await b.ready
ok(!!await until(() => b.built(one) && b.built(two), 60000), 'with the station’s phone off, a new listener gets both sets from the keeper, at ' + el())
ok(!!await until(() => /The station itself is away; its music goes on from here/.test(k1.said), 20000), 'which says that the station is away')
await b.stop()

// C.
const kid = spawnSync('pgrep', ['-P', String(k1.p.pid)]).stdout.toString().trim().split('\n').map(Number)[0]
if (kid) process.kill(kid, 'SIGKILL')
ok(!!kid && !!await until(() => /the engine stopped \(ended by SIGKILL\)\. Starting it again in 1 s/.test(k1.said), 5000), 'its engine killed, it says so')
const was = Date.now()
ok(!!await until(() => { const s = state(key); return s?.whole && Date.parse(s.at) > was + 1500 }, 20000), 'and has everything again, at ' + el())
const two2 = spawnSync('node', ['keeper/keep.js', key, '--dir', dir], { env, timeout: 10000 })
ok(two2.status === 2 && /already running/.test(two2.stderr), 'a second one in the same folder is refused')
const t1 = Date.now(); const code = await k1.stop()
ok(code === 0 && Date.now() - t1 < 8000 && !fs.existsSync(path.join(dir, 'running')), 'it stops when asked, in ' + ((Date.now() - t1) / 1000).toFixed(1) + ' s')
const seed = fs.readFileSync(path.join(dir, 'keeper.seed'), 'utf8')
const k2 = keeper(key)
ok(!!await until(() => { const s = state(key); return s?.whole && Date.parse(s.at) > t1 + 8000 }, 30000), 'started again with nobody else there, it has everything, at ' + el())
const c = phone('c', key); await c.ready
ok(!!await until(() => c.built(one) && c.built(two), 60000), 'and a new listener finds the station through it, and gets both sets, at ' + el())
ok(fs.readFileSync(path.join(dir, 'keeper.seed'), 'utf8') === seed && (fs.statSync(path.join(dir, 'keeper.seed')).mode & 0o77) === 0, 'it kept its own key, which only this user can read')
await c.stop()
await until(() => JSON.parse(fs.readFileSync(path.join(dir, 'sent.json'))).bytes > 0, 5000)
ok(await k2.stop() === 0 && JSON.parse(fs.readFileSync(path.join(dir, 'sent.json'))).bytes > 0, 'what it sent this month is written down: ' + JSON.parse(fs.readFileSync(path.join(dir, 'sent.json'))).bytes + ' bytes')

// D.
const wrong = spawnSync('node', ['keeper/keep.js', 'brocast://station/abc', '--dir', dir], { env, timeout: 10000 })
ok(wrong.status === 2 && /isn't a station/.test(wrong.stderr), 'a wrong link is refused in plain words')
fs.writeFileSync(path.join(dir, 'sent.json'), JSON.stringify({ month: new Date().toISOString().slice(0, 7), bytes: 990e6, warned: [0.5, 0.8, 0.9], tripped: null }))
const capped = spawnSync('node', ['keeper/keep.js', key, '--dir', dir, '--up-gb', '1'], { env, timeout: 20000 })
ok(capped.status === 0 && /The keeper SHUT DOWN/.test(capped.stdout) && /limit of --up-gb is reached/.test(capped.stdout), 'past its limit for the month it stops, for good')
const still = spawnSync('node', ['keeper/keep.js', key, '--dir', dir, '--up-gb', '1'], { env, timeout: 10000 })
ok(still.status === 0 && /stays off/.test(still.stdout) && !fs.existsSync(path.join(dir, 'running')), 'and stays off when started again')

await testnet.destroy()
console.log(process.exitCode ? 'FAILED' : 'ALL PASSED', el())
end(process.exitCode ?? 0)
