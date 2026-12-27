// A station's key given to a co-host's phone (engine/handover.js, question 20): first the rules, over a connection inside this process, then two phones with
// the app's own engine on a local testnet. Silent, no ffmpeg, about 15 s.
// Usage: node tools/handover-test.js. Stops itself after 90 s. Early failure (EARLY-FAIL, exit 1): a phone that ends or reports a fatal error, or the two
// phones not connected 40 s after the scan.
import SecretStream from '@hyperswarm/secret-stream'
import Protomux from 'protomux'
import c from 'compact-encoding'
import createTestnet from 'hyperdht/testnet.js'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import crypto from 'node:crypto'
import b4a from 'b4a'
import { keysFromSeed, hex } from '../engine/mesh.js'
import { nymOfPerson, nymText } from '../engine/nym.js'
import { Giver, Taker, fourDigits, handoverLink, handoverOf } from '../engine/handover.js'
import { simulator } from './sim-lib.js'

const ok = (what, w) => { console.log((what ? 'PASS ' : 'FAIL ') + w); if (!what) process.exitCode = 1 }
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms))
const until = async (f, ms) => { const t = Date.now(); while (Date.now() - t < ms) { const v = f(); if (v) return v; await sleep(20) } return null }
const keyOf = (secret) => hex(keysFromSeed(b4a.from(secret, 'hex')).keyPair.publicKey)
const newSecret = () => crypto.randomBytes(32).toString('hex')

// 1. The rules.
{
  const seen = new Set(Array.from({ length: 4000 }, () => fourDigits()))
  ok([...seen].every((d) => /^\d{4}$/.test(d)) && seen.size > 3000, 'four digits, never the same few')
  ok(fourDigits(((b) => () => b.shift())([[255, 255], [234, 96], [0, 7]])) === '0007', 'and none more likely than another')
  const [phone, word, key] = [newSecret(), newSecret().slice(0, 32), newSecret()]
  const link = handoverLink(phone, word, key); const h = handoverOf(' ' + link + '\n')
  ok(h.phone === phone && h.word === word && h.key === key && link.length < 135, 'the link comes back as it went in, ' + link.length + ' characters')
  ok([null, '', 'brocast://station/' + key, link + '0', link.slice(0, -1), link.replace('cohost', 'pass')].every((x) => handoverOf(x) === null), 'and nothing else is taken for one')

  const pair = async () => { // two ends of one connection; the names are as seen from the other side
    const g = new SecretStream(true); const t = new SecretStream(false)
    g.rawStream.pipe(t.rawStream).pipe(g.rawStream)
    g.on('error', () => {}); t.on('error', () => {})
    await Promise.all([g.opened, t.opened])
    return { g, t, giver: hex(g.publicKey), taker: hex(t.publicKey) }
  }
  const meet = async ({ scanMs, reachMs, digits = () => '0417', secret = newSecret(), lie = {} } = {}) => {
    const p = await pair(); const given = []; const taken = []
    const giver = new Giver({ me: p.giver, nymOf: (k) => k.slice(0, 6), told: (m) => given.push(m), digits, scanMs })
    const taker = new Taker({ connect: () => taker.attach(p.t), leave: () => {}, keyOf, told: (m) => taken.push(m), reachMs })
    giver.attach(p.g)
    const offer = giver.start({ secret, about: { n: 'Pier Nine', l: 'By the\u202e sea', c: '#c77dff', f: ['#c483ff', '#C8FF4D', '#7CC8FF', '#FF8FC8'], x: 'odd' }, key: keyOf(secret), ...lie })
    return { p, given, taken, giver, taker, offer, secret, last: (a) => a[a.length - 1] }
  }
  {
    const m = await meet()
    ok(!m.offer.link.includes(m.secret) && m.given.length === 0, 'the code has no key in it, and no digits are shown before a phone has scanned it')
    m.taker.start(m.offer.link)
    await until(() => m.last(m.taken).state === 'ask', 2000)
    const a = m.last(m.taken); const g = m.last(m.given)
    ok(JSON.stringify(a.about) === '{"n":"Pier Nine","l":"By the sea","c":"#C77DFF","f":["#C483FF","#C8FF4D","#7CC8FF","#FF8FC8"]}' && a.key === keyOf(m.secret) && a.left === 3 && !JSON.stringify(m.taken).includes('0417') && !JSON.stringify(m.taken).includes(m.secret), 'the new phone is told whose station it is, not the digits')
    ok(g.state === 'digits' && g.digits === '0417' && g.nym === m.p.taker.slice(0, 6), 'the giver sees them, and who scanned')
    m.taker.digits('0418'); await until(() => m.last(m.taken).left === 2, 2000)
    ok(m.last(m.taken).left === 2 && m.last(m.given).left === 2, 'a wrong try leaves two, on both screens')
    ok(!m.taker.digits('41') && !m.taker.digits('abcd'), 'what isn\'t four digits isn\'t sent and costs nothing')
    m.taker.digits('0417'); await until(() => m.last(m.taken).state === 'have', 2000)
    ok(m.last(m.taken).secret === m.secret && m.last(m.taken).about.n === 'Pier Nine' && m.last(m.given).state === 'done' && m.last(m.given).nym === g.nym, 'the right ones bring the key, and the giver sees it went')
    const before = m.taken.length
    m.taker.start(m.offer.link); await until(() => m.last(m.taken).state === 'ended', 2000)
    ok(m.taken.length > before && m.last(m.taken).why === 'late', 'the same code doesn\'t work twice')
  }
  {
    const m = await meet(); m.taker.start(m.offer.link)
    await until(() => m.last(m.taken).state === 'ask', 2000)
    for (const d of ['1111', '2222', '3333']) { m.taker.digits(d); await sleep(30) }
    await until(() => m.last(m.taken).state === 'ended', 2000)
    ok(m.last(m.taken).why === 'tries' && m.last(m.given).why === 'tries', 'three wrong tries end it on both')
    m.taker.start(m.offer.link); await until(() => m.last(m.taken).state === 'ended', 2000)
    ok(m.last(m.taken).why === 'late' && m.giver.offer === null, 'and that code is dead')
  }
  { // somebody who speaks the protocol by hand
    const m = await meet(); const said = []
    const ch = Protomux.from(m.p.t).createChannel({ protocol: 'brocast/handover/1' })
    const say = ch.addMessage({ encoding: c.json, onmessage: (x) => said.push(x) }); ch.open()
    for (const x of [{ digits: '0417' }, { word: 'x' }, { word: null }, { word: newSecret().slice(0, 32) }, null, 7, [], { digits: { length: 4 } }]) say.send(x)
    await sleep(100)
    ok(m.given.length === 0 && !JSON.stringify(said).includes(m.secret) && m.giver.offer.left === 3, 'without the word from the code the digits don\'t count, and nobody is shown any')
    say.send({ word: handoverOf(m.offer.link).word }); say.send({ digits: 417 }); say.send({ digits: ['0', '4', '1', '7'] }); say.send({ digits: '0417 ' }); say.send({ digits: '0417' })
    await sleep(100)
    ok(m.given.at(-1).why === 'tries' && !JSON.stringify(said).includes(m.secret), 'strange tries are tries, and after three the right digits come too late')
  }
  { // two phones with the same photograph
    const m = await meet(); const q = await pair(); const other = []
    m.giver.attach(q.g)
    const second = new Taker({ connect: () => {}, leave: () => {}, keyOf, told: (x) => other.push(x) })
    m.taker.start(m.offer.link); await until(() => m.last(m.taken).state === 'ask', 2000)
    second.start(m.offer.link.replace(/cohost\/[\w-]{43}/, 'cohost/' + b4a.from(q.giver, 'hex').toString('base64url'))); second.attach(q.t)
    await until(() => other.at(-1).state === 'ended', 2000)
    ok(other.at(-1).why === 'taken' && m.given.length === 1, 'a second phone with the same code is turned away, and changes nothing for the first')
  }
  {
    const m = await meet({ scanMs: 60 }); await sleep(120)
    ok(m.last(m.given).why === 'late' && m.giver.offer === null, 'a code nobody scans goes by itself')
    const n = await meet({ reachMs: 60 }); n.taker.connect = () => {}; n.taker.start(n.offer.link); await sleep(120)
    ok(n.last(n.taken).why === 'away', 'a phone that can\'t be reached is given up')
    const w = await meet(); const wrong = newSecret(); w.giver.offer.secret = wrong; w.taker.start(w.offer.link)
    await until(() => w.last(w.taken).state === 'ask', 2000); w.taker.digits('0417'); await until(() => w.last(w.taken).state === 'ended', 2000)
    ok(w.last(w.taken).why === 'wrong' && !JSON.stringify(w.taken).includes(wrong), 'a key that isn\'t that station\'s is not taken')
    const s = await meet(); s.taker.start(s.offer.link); await until(() => s.last(s.taken).state === 'ask', 2000); s.giver.stop(); await until(() => s.last(s.taken).state === 'ended', 2000)
    ok(s.last(s.taken).why === 'stopped', 'the giver can stop it')
    n.giver.stop()
  }
}

// 2. Two phones, tuned to different stations, the giver on mobile data, so not announced anywhere.
const work = fs.mkdtempSync(path.join(os.tmpdir(), 'handover-'))
const kids = new Set()
const end = (code) => { for (const p of kids) p.kill('SIGKILL'); fs.rmSync(work, { recursive: true, force: true }); process.exit(code) }
const early = (why) => { console.log('EARLY-FAIL: ' + why); end(1) }
setTimeout(() => early('test: not finished in 90 s'), 90000)
const t0 = Date.now(); const el = () => ((Date.now() - t0) / 1000).toFixed(1) + ' s'
const testnet = await createTestnet(4)
const { phone } = simulator({ work, testnet, kids, early, el })
const MINE = 15; const mine = (p, op, more = {}) => p.call(MINE, { op, ...more })
const secret = newSecret(); const seed = newSecret()
const a = phone('a', keyOf(secret), { mine: { secret }, share: false, metered: true }); const b = phone('b', keyOf(newSecret()), { seed })
await Promise.all([a.ready, b.ready])
const news = (p) => p.events.filter((e) => e.ev === 'handover').map((e) => e.body)
const { link, ms } = await mine(a, 'give', { secret, about: { n: 'Pier Nine' } })
await mine(b, 'take', { link })
if (!await until(() => news(b).at(-1)?.state === 'ask', 40000)) early('the two phones are not connected 40 s after the scan: ' + JSON.stringify(news(b)))
const shown = news(a).at(-1)
ok(ms === 120000 && shown.state === 'digits' && shown.from === 'give' && shown.nym === nymText(nymOfPerson(keysFromSeed(b4a.from(seed, 'hex')).keyPair.publicKey)) && news(b)[0].me === shown.nym, 'both screens name the new phone alike, at ' + el())
const typed = String((Number(shown.digits) + 1) % 10000).padStart(4, '0')
await mine(b, 'digits', { digits: typed }); await until(() => news(b).at(-1).left === 2, 5000)
await mine(b, 'digits', { digits: shown.digits })
ok(await until(() => news(b).at(-1).state === 'have', 5000) && news(b).at(-1).secret === secret && news(b).at(-1).key === keyOf(secret), 'the key is there after the right digits, at ' + el())
ok(!!await until(() => news(a).at(-1).state === 'done', 5000), 'and the giver knows')
const logged = [...a.traces, ...b.traces, ...a.warnings, ...b.warnings].join('\n')
ok(logged.includes('handover, give: done') && !logged.includes(secret) && !logged.includes(shown.digits + ' ') && !logged.includes(link), 'neither the key nor the code is in the logs')
await mine(b, 'open', { secret }); ok((await mine(b, 'status')).key === keyOf(secret), 'the new phone has the station')
let no = null; try { await mine(b, 'take', { link: 'brocast://station/' + keyOf(secret) }) } catch (e) { no = e.code }
ok(no === 'LINK', 'another kind of code is refused')
await Promise.all([a.stop(), b.stop()]); await testnet.destroy()
console.log(process.exitCode ? 'FAILED' : 'ALL PASSED', el())
end(process.exitCode ?? 0)
