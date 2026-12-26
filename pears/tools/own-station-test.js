// A station run from a phone (BL-025, engine/publisher.js) with the app's own engine: laptop, local testnet, silent, no ffmpeg, about 1 min.
//  A. a phone makes a station, adds two files and publishes; another phone that has only the station's key gets both sets, checked.
//  B. a co-host with the same secret publishes a third: the listener goes over to that phone's set list without a restart and gets the set;
//     the first phone stands down, and may publish again once it has looked at the new edition.
//  C. the first phone goes away: a new listener gets everything from the others.
// Usage: node tools/own-station-test.js. Stops itself after 180 s. Early failure (EARLY-FAIL, exit 1): a phone that ends or reports a fatal error,
// sets not ready in 20 s, nothing published in 30 s, no first set at the listener in 60 s.
import createTestnet from 'hyperdht/testnet.js'
import crypto from 'node:crypto'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import { buildOgg } from '../engine/builder.js'
import { simulator } from './sim-lib.js'

const ok = (what, w) => { console.log((what ? 'PASS ' : 'FAIL ') + w); if (!what) process.exitCode = 1 }
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms))
const until = async (f, ms) => { const t = Date.now(); while (Date.now() - t < ms) { const v = await f(); if (v) return v; await sleep(200) } return null }
const work = fs.mkdtempSync(path.join(os.tmpdir(), 'ownstation-'))
const kids = new Set()
const end = (code) => { for (const p of kids) p.kill('SIGKILL'); fs.rmSync(work, { recursive: true, force: true }); process.exit(code) }
const early = (why) => { console.log('EARLY-FAIL: ' + why); end(1) }
setTimeout(() => early('test: not finished in 180 s'), 180000)
const t0 = Date.now(); const el = () => ((Date.now() - t0) / 1000).toFixed(1) + ' s'
const testnet = await createTestnet(6)
const { phone, sound } = simulator({ work, testnet, kids, early, el })
const MINE = 15
const file = (name, n, seconds) => { const f = path.join(work, name + '.opus'); fs.writeFileSync(f, buildOgg(n, Array.from({ length: seconds }, (_, i) => sound(n, i)))); return f }
const same = (p, q, id) => { const f = (x) => crypto.createHash('sha256').update(fs.readFileSync(path.join(x.dir, 'music', id + '.opus'))).digest('hex'); return f(p) === f(q) }
const mine = (p, op, more = {}) => p.call(MINE, { op, ...more })
const refused = async (f) => { try { await f(); return null } catch (e) { return e.code ?? String(e.message) } }

// A.
const maker = phone('key', null, { idle: true }); await maker.ready
const { secret, key, nym } = await mine(maker, 'new', { sources: [{ name: 'host-csprng', hex: crypto.randomBytes(32).toString('hex') }] })
const { words } = await mine(maker, 'words', { secret })
ok(/^[0-9a-f]{64}$/.test(key) && words.length === 24 && (await mine(maker, 'secret', { words: words.join(' ') })).key === key, 'a station’s key is made, ' + nym + ', and comes back from its 24 words')
// The listener's own identity goes the same way (BL-031), and its words aren't taken for a station's.
const me = await mine(maker, 'new', { sources: [{ name: 'host-csprng', hex: crypto.randomBytes(64).toString('hex') }, { name: 'sensor-light', hex: '00'.repeat(40) }, { name: 'touch-jitter', hex: '0102ff' }] })
ok(me.report.used.map((x) => x.name).join() === 'engine-os,host-csprng,touch-jitter' && me.report.dropped[0].name === 'sensor-light' && !JSON.stringify(me.report).includes('0102ff'), 'a listener’s key is mixed from what the phone gives; a source that says one thing only is dropped')
const mineWords = (await mine(maker, 'words', { secret: me.secret, kind: 'listener' })).words.join(' ')
ok((await mine(maker, 'secret', { words: mineWords, kind: 'listener' })).key === me.key && (await mine(maker, 'key', { secret: me.secret })).nym === me.nym && await refused(() => mine(maker, 'secret', { words: mineWords })) === 'WORDS_OTHER', 'its 24 words bring it back, and are not a station’s')
await maker.stop()
const a = phone('a', key, { mine: { secret } }); await a.ready
await mine(a, 'about', { about: { name: 'Pier Nine', line: 'By the sea', tags: ['house'], color: '#C77DFF' } })
await mine(a, 'add', { file: file('one', 1, 40), title: 'One' }); await mine(a, 'add', { file: file('two', 2, 30), title: 'Two' })
const drafted = await until(async () => { const s = await mine(a, 'status'); return s.sets.every((x) => x.state === 'ready') && s }, 20000)
if (!drafted) early('phone a: the sets are not ready in 20 s')
const first = await Promise.race([mine(a, 'publish'), sleep(30000).then(() => null)])
if (!first) early('phone a: nothing published in 30 s')
console.log('READY edition ' + first.edition + ' published at ' + el())
const b = phone('b', key); await b.ready
const [one, two] = drafted.order
if (!await until(() => b.built(one) || b.built(two), 60000)) early('phone b: no first set in 60 s')
ok(!!await until(() => b.built(one) && b.built(two), 20000) && same(a, b, one) && same(a, b, two), 'a listener with only the station’s key has both sets, the same as on the phone they came from, at ' + el())
ok(!!await until(() => b.status?.station.connected && b.status?.station.live !== false, 10000), 'and sees the station as connected')

// B.
const c = phone('c', key, { mine: { secret } }); await c.ready
await until(() => c.edition() === 1, 30000)
await mine(c, 'about', { about: { name: 'Pier Nine' } })
await mine(c, 'add', { file: file('three', 3, 30), title: 'Three' })
const cs = await until(async () => { const s = await mine(c, 'status'); return s.sets[0]?.state === 'ready' && s }, 20000)
ok(await refused(() => mine(c, 'publish')) === 'BEHIND', 'a co-host has to look at the newest edition first')
const re = await mine(c, 'rebase'); const second = await mine(c, 'publish'); const three = cs?.sets[0].id
ok(re.added.length === 1 && second.edition === 2, 'then publishes edition 2')
ok(!!await until(() => b.built(three), 40000) && same(b, c, three), 'the listener goes over to the co-host’s set list and has the new set, at ' + el())
ok(b.warnings.every((w) => !/fatal|CATALOG/i.test(w)), 'without a restart')
ok(!!await until(async () => { const s = await mine(a, 'status'); return !s.leading && s.behind?.edition === 2 && s.behind.sets > 0 && Math.abs(s.behind.atMs - Date.now()) < 120000 }, 20000), 'the first phone stands down')
await mine(a, 'rebase'); const third = await mine(a, 'publish')
ok(third.edition === 3 && !!await until(async () => !(await mine(c, 'status')).leading, 20000), 'and takes over again when it publishes')

// C.
await until(() => b.edition() >= 3, 20000)
await a.stop()
const d = phone('d', key); await d.ready
ok(!!await until(() => [one, two, three].every((id) => d.built(id)), 60000), 'with the first phone gone, a new listener gets all three sets from the others, at ' + el())

// D. The first phone comes back as another listener (a new seed, the same store): its sets and its station's set list are still its own.
const again = phone('a', key, { mine: { secret } }); await again.ready
ok(again.seed !== a.seed && !!await until(() => again.edition() >= 3 && again.built(one), 30000), 'a phone with a new identity opens the store it had, at ' + el())
await mine(again, 'rebase').catch(() => {})
const fourth = await Promise.race([mine(again, 'publish'), sleep(30000).then(() => null)])
ok(fourth?.edition === 4 && !!await until(() => d.edition() === 4, 30000), 'and goes on publishing its station')

for (const p of [b, c, d, again]) await p.stop()
await testnet.destroy()
console.log(process.exitCode ? 'FAILED' : 'ALL PASSED', el())
end(process.exitCode ?? 0)
