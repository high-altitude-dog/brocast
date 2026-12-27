// A station run from a phone (BL-025, engine/publisher.js) with the app's own engine: laptop, local testnet, silent, no ffmpeg, about 1 min.
//  A. a phone makes a station, adds two files and publishes; another phone that has only the station's key gets both sets, checked.
//  B. a co-host with the same secret publishes a third: the listener goes over to that phone's set list without a restart and gets the set;
//     the first phone stands down, and may publish again once it has looked at the new edition.
//  The sets' pictures go with them: one set has its own, the other the station's, and both are still there after the co-host's edition.
//  C. the first phone goes away: a new listener gets everything from the others.
// Usage: node tools/own-station-test.js. Stops itself after 180 s. Early failure (EARLY-FAIL, exit 1): a phone that ends or reports a fatal error,
// sets not ready in 20 s, nothing published in 30 s, no first set at the listener in 60 s.
import createTestnet from 'hyperdht/testnet.js'
import crypto from 'node:crypto'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import { buildOgg } from '../engine/builder.js'
import { nymOfKey, nymOfPerson, nymText } from '../engine/nym.js'
import { simulator } from './sim-lib.js'
import DeviceFile from 'device-file'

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
const jpeg = (name, n, exif = false) => { // the shape of one, which is all the engine looks at
  const seg = (m, b) => Buffer.concat([Buffer.from([0xff, m, (b.length + 2) >> 8, (b.length + 2) & 255]), b])
  const b = Buffer.concat([Buffer.from([0xff, 0xd8]), ...(exif ? [seg(0xe1, Buffer.from('Exif\0\0where it was'))] : []), seg(0xdb, Buffer.alloc(65, n)), Buffer.from([0xff, 0xda]), crypto.randomBytes(5000 + n), Buffer.from([0xff, 0xd9])])
  const f = path.join(work, name + '.jpg'); fs.writeFileSync(f, b); return f
}
const crops = (name, n) => ({ '1x1': jpeg(name + '-1', n), '9x16': jpeg(name + '-2', n + 1), '16x9': jpeg(name + '-3', n + 2) })
/** The picture phone [p] shows for set [id], crop by crop, as LibraryStore.kt finds it: a file's bytes, or null. */
const shown = (p, id) => ['1x1', '9x16', '16x9'].map((c) => {
  const lib = p.catalog?.library; const a = lib?.set_artists?.[id]?.[0]; const f = a && path.join(p.dir, 'music', 'artists', a + '-' + c + '-' + lib.artists[a].v + '.jpg')
  return f && fs.existsSync(f) ? fs.readFileSync(f) : null
})
const shows = (p, id, files) => shown(p, id).every((b, i) => b && b.equals(fs.readFileSync(Object.values(files)[i])))
const same = (p, q, id) => { const f = (x) => crypto.createHash('sha256').update(fs.readFileSync(path.join(x.dir, 'music', id + '.opus'))).digest('hex'); return f(p) === f(q) }
const mine = (p, op, more = {}) => p.call(MINE, { op, ...more })
const refused = async (f) => { try { await f(); return null } catch (e) { return e.code ?? String(e.message) } }

// A.
const maker = phone('key', null, { idle: true }); await maker.ready
const { secret, key, nym } = await mine(maker, 'new', { sources: [{ name: 'host-csprng', hex: crypto.randomBytes(32).toString('hex') }] })
const { words } = await mine(maker, 'words', { secret })
ok(nym === nymText(nymOfKey(Buffer.from(key, 'hex'))) && /^[0-9a-f]{64}$/.test(key) && words.length === 24 && (await mine(maker, 'secret', { words: words.join(' ') })).key === key, 'a station’s key is made, ' + nym + ', and comes back from its 24 words')
// Names (docs/nym.md): worked out with Python's hashlib too, from key 00 01 … 1f.
const at = Buffer.from(Array.from({ length: 32 }, (_, i) => i))
ok(nymText(nymOfPerson(at)) === 'LIFTING OPAL KEESHOND' && nymText(nymOfKey(at)) === 'OPAL BANANA SCALLOP', 'a person’s name and a station’s, from one key')
// The listener's own identity goes the same way (BL-031), and its words aren't taken for a station's.
const me = await mine(maker, 'new', { kind: 'listener', sources: [{ name: 'host-csprng', hex: crypto.randomBytes(64).toString('hex') }, { name: 'sensor-light', hex: '00'.repeat(40) }, { name: 'touch-jitter', hex: '0102ff' }] })
ok(me.report.used.map((x) => x.name).join() === 'engine-os,host-csprng,touch-jitter' && me.report.dropped[0].name === 'sensor-light' && !JSON.stringify(me.report).includes('0102ff'), 'a listener’s key is mixed from what the phone gives; a source that says one thing only is dropped')
const mineWords = (await mine(maker, 'words', { secret: me.secret, kind: 'listener' })).words.join(' ')
ok((await mine(maker, 'secret', { words: mineWords, kind: 'listener' })).key === me.key && (await mine(maker, 'key', { secret: me.secret, kind: 'listener' })).nym === me.nym && me.nym === nymText(nymOfPerson(Buffer.from(me.key, 'hex'))) && await refused(() => mine(maker, 'secret', { words: mineWords })) === 'WORDS_OTHER', 'its 24 words bring it back, and are not a station’s')
await maker.stop()
const a = phone('a', key, { mine: { secret } }); await a.ready
const FOUR = ['#C483FF', '#C8FF4D', '#7CC8FF', '#FF8FC8']; const four = (p) => JSON.stringify(p.catalog?.library.firefly ?? null)
await mine(a, 'about', { about: { name: 'Pier Nine', line: 'By the sea', tags: ['house'], color: '#C77DFF', firefly: FOUR } })
await mine(a, 'add', { file: file('one', 1, 40), title: 'One' }); await mine(a, 'add', { file: file('two', 2, 30), title: 'Two' })
const own = crops('own', 10); const cover = crops('cover', 20)
await mine(a, 'photo', { no: 1, tag: '7', files: own }); await mine(a, 'photo', { no: 0, tag: '3', files: cover })
ok(await refused(() => mine(a, 'photo', { no: 2, tag: '1', files: { ...own, '1x1': jpeg('exif', 1, true) } })) === 'PHOTO', 'a picture that still says where it was taken doesn’t go out')
const drafted = await until(async () => { const s = await mine(a, 'status'); return s.sets.every((x) => x.state === 'ready') && s }, 20000)
if (!drafted) early('phone a: the sets are not ready in 20 s')
const first = await Promise.race([mine(a, 'publish'), sleep(30000).then(() => null)])
if (!first) early('phone a: nothing published in 30 s')
console.log('READY edition ' + first.edition + ' published at ' + el())
const b = phone('b', key); await b.ready
const [one, two] = drafted.order
if (!await until(() => b.built(one) || b.built(two), 60000)) early('phone b: no first set in 60 s')
ok(!!await until(() => b.built(one) && b.built(two), 20000) && same(a, b, one) && same(a, b, two), 'a listener with only the station’s key has both sets, the same as on the phone they came from, at ' + el())
ok(four(b) === JSON.stringify(FOUR) && b.catalog.library.color.hex === '#C77DFF', 'and the station’s four colours, one for each beat')
const seen = (p, k) => p.status?.swarm.peers.find((x) => x.key === k)
const [ka, kb] = [a, b].map((p) => p.status.me.publicKey)
ok(b.status.me.nym === nymText(nymOfPerson(Buffer.from(kb, 'hex'))) && b.status.me.was === nymText(nymOfKey(Buffer.from(kb, 'hex'))), 'a listener has a person’s name, and what it was before')
ok(!!await until(() => seen(a, kb)?.nym === b.status.me.nym && seen(a, kb).was === b.status.me.was, 5000), 'the other phone calls it the same')
ok(!!await until(() => seen(b, ka)?.role === 'station-seed' && seen(b, ka).nym === nymText(nymOfKey(Buffer.from(ka, 'hex'))) && seen(b, ka).was === null, 5000), 'and the phone the station runs on goes by a station’s name in the swarm')
ok(drafted.photo === '3' && drafted.sets.map((s) => s.photo).join() === '7,', 'the app is told which pictures the engine has')
ok(!!await until(() => shows(b, one, own) && shows(b, two, cover), 20000), 'and their pictures: a set its own, and one without the station’s, at ' + el())
ok(!!await until(() => shows(a, one, own), 10000), 'on the phone they came from too')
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
ok(four(b) === JSON.stringify(FOUR) && cs?.firefly?.join() === FOUR.join(), 'the four colours stay when a co-host’s phone knows of none')
ok(!!await until(() => b.catalog?.library.set_artists?.[one] && shows(b, one, own) && shows(b, two, cover), 10000) && !b.catalog.library.set_artists[three], 'and keeps the first phone’s pictures')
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

// E. The phone's Brocast moves to another app id (MoveIn.kt, docs/moving.md): the store is copied file by file, all but CORESTORE, and the old one never opens again.
await again.stop()
const moved = path.join(work, 'phone-moved'); const from = path.join(work, 'phone-a')
fs.cpSync(from, moved, { recursive: true, filter: (f) => path.basename(f) !== 'LOCK' })
ok(!await DeviceFile.validate(path.join(moved, 'store', 'CORESTORE'), {}), 'a copied store is refused with the file that ties it to its place')
fs.rmSync(path.join(moved, 'store', 'CORESTORE')); fs.rmSync(from, { recursive: true })
const next = phone('moved', key, { mine: { secret }, seed: again.seed }); await next.ready
ok(!!await until(() => next.edition() >= 4 && next.built(one), 30000), 'and opens without it, at ' + el())
await mine(next, 'rebase').catch(() => {})
await mine(next, 'about', { about: { name: 'Pier Ten', firefly: [] } })
const fifth = await Promise.race([mine(next, 'publish'), sleep(30000).then(() => null)])
ok(fifth?.edition === 5 && !!await until(() => d.edition() === 5, 30000) && d.warnings.every((w) => !/fatal|CATALOG/i.test(w)), 'the station goes on from there, and its listeners notice nothing')
ok(d.catalog.library.name === 'Pier Ten' && four(d) === 'null', 'and the four colours are gone when the owner takes them back')

for (const p of [b, c, d, next]) await p.stop()
await testnet.destroy()
console.log(process.exitCode ? 'FAILED' : 'ALL PASSED', el())
end(process.exitCode ?? 0)
