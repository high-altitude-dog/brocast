// Laptop test of the catalog's `chat` field (handoff-75 §2, engine/chat.js), local testnet: no public DHT, no phones, no sound.
//  1. chatLink: only keet://chat/<letters and digits>, at most CHAT_MAX characters; everything else is null.
//  2. tools/station.js --chat with a web link stops before it publishes (exit 2).
//  3. the real station.js with --chat keet://chat/... publishes it in the signed catalog; a phone (host/worklet.js under tools/phone-sim.js)
//     gets it in its catalog event. Restarted without --chat: a new edition, and the phone's catalog event carries chat: null.
// The link here is made up: a real invite is never committed. Usage: node tools/chat-test.js
import createTestnet from 'hyperdht/testnet.js'
import { spawn, spawnSync, execFileSync } from 'node:child_process'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import crypto from 'node:crypto'
import b4a from 'b4a'
import RPC from 'bare-rpc'
import { chatLink, chatShort, CHAT_MAX } from '../engine/chat.js'

const ok = (c, w) => { console.log((c ? 'PASS ' : 'FAIL ') + w); if (!c) process.exitCode = 1 }
const sleep = (ms) => new Promise((r) => setTimeout(r, ms))
const until = async (f, ms) => { const t = Date.now(); while (Date.now() - t < ms) { const v = f(); if (v) return v; await sleep(200) } return null }

// 1. the check, both sides use it
const LINK = 'keet://chat/' + 'abcdefghijkmnopqrstuwxyz13456789'.repeat(6)
ok(chatLink(LINK) === LINK, 'a keet://chat/ invite is accepted')
for (const [v, why] of [
  ['https://keet.io/chat/abcdefghijklmnop', 'a web link'], ['keet://room/abcdefghijklmnop', 'another keet path'], ['KEET://chat/abcdefghijklmnop', 'an upper-case scheme'],
  ['intent://chat/abcdefghijklmnop#Intent;scheme=keet;end', 'an intent: link'], ['keet://chat/', 'an empty invite'], ['keet://chat/short', 'a too-short invite'],
  [LINK + '?x=1', 'a query'], [LINK + '/../x', 'a path'], [LINK + ' ', 'a trailing space'], [LINK + '\n', 'a newline'], ['keet://chat/' + 'a'.repeat(CHAT_MAX), 'over CHAT_MAX'],
  [null, 'null'], [undefined, 'absent'], [42, 'a number'], [{ toString: () => LINK }, 'an object']
]) ok(chatLink(v) === null, 'refused: ' + why)
ok(chatShort(LINK) === 'keet://chat/abcd…6789', 'shortened for logs: ' + chatShort(LINK))

// 2. a bad --chat stops the station before anything is published
const work = fs.mkdtempSync(path.join(os.tmpdir(), 'chattest-'))
const lib = path.join(work, 'lib'); const sdir = path.join(work, 'station')
for (const d of [lib, path.join(sdir, 'db')]) fs.mkdirSync(d, { recursive: true })
{
  const r = spawnSync('node', [path.resolve('tools/station.js'), '--dir', path.join(sdir, 'db'), '--seed-file', path.join(sdir, 'seed'), '--library', lib, '--chat', 'https://keet.io/x'], { encoding: 'utf8', env: { ...process.env, BOOTSTRAP: '[]' } })
  ok(r.status === 2 && /isn't a Keet room link/.test(r.stderr), 'station.js --chat https://… exits 2 with the error, publishing nothing')
  ok(!fs.existsSync(path.join(sdir, 'seed')), 'and creates nothing')
}

// 3. the real station and a simulated phone on a local testnet
execFileSync('ffmpeg', ['-nostdin', '-v', 'error', '-y', '-f', 'lavfi', '-i', 'anoisesrc=color=pink:amplitude=0.2:duration=12:seed=3', '-ac', '2', '-ar', '48000', '-c:a', 'libopus', '-b:a', '64k', '-frame_duration', '20', '-page_duration', '1000000', '-f', 'ogg', path.join(lib, 's1.opus')])
const testnet = await createTestnet(4)
const env = { ...process.env, BOOTSTRAP: JSON.stringify(testnet.bootstrap) }
function station (extra) {
  const p = spawn('node', [path.resolve('tools/station.js'), '--dir', path.join(sdir, 'db'), '--seed-file', path.join(sdir, 'seed'), '--library', lib, '--block-seconds', '4', '--minutes', '0', ...extra], { env, cwd: path.resolve('.') })
  p.out = []
  let buf = ''
  p.stdout.on('data', (d) => { buf += d; const l = buf.split('\n'); buf = l.pop(); p.out.push(...l) })
  p.stderr.on('data', (d) => process.stderr.write(d))
  p.line = (re, ms = 40000) => until(() => p.out.find((l) => re.test(l)), ms)
  return p
}
const stop = (p) => new Promise((resolve) => { p.on('exit', resolve); p.kill('SIGTERM') })
function phone (stationKey) {
  const dir = path.join(work, 'phone'); fs.mkdirSync(path.join(dir, 'music'), { recursive: true })
  const p = spawn('node', [path.resolve('tools/phone-sim.js')], { cwd: path.resolve('.'), stdio: ['ignore', 'inherit', 'inherit', 'pipe'] })
  const ph = { p, cats: [], talks: [] }
  ph.rpc = new RPC(p.stdio[3], (req) => { if (req.command === 105) ph.cats.push(JSON.parse(b4a.toString(req.data))); if (req.command === 118) ph.talks.push(JSON.parse(b4a.toString(req.data)).talk) })
  const call = async (cmd, o) => { const r = ph.rpc.request(cmd); r.send(JSON.stringify(o)); return JSON.parse(b4a.toString(await r.reply())) }
  ph.ready = (async () => {
    await call(1, { api: [1] })
    await call(2, { seed: crypto.randomBytes(32).toString('hex'), stationKey, profile: 'balanced', share: true, count: true, dirs: { store: path.join(dir, 'store'), music: path.join(dir, 'music') }, bootstrap: testnet.bootstrap, app: 'test' })
    await call(3, { hz: 2 })
  })()
  ph.stop = async () => { try { await call(5, {}) } catch {} ; p.kill('SIGTERM'); await new Promise((resolve) => p.exitCode !== null ? resolve() : p.on('exit', resolve)) }
  return ph
}

const feed = path.join(work, 'room.json')
const room = (...t) => { fs.writeFileSync(feed + '.tmp', JSON.stringify({ messages: t.map((x, i) => ({ s: i + 1, at: 1.8e9, by: 'Ann', t: x })) })); fs.renameSync(feed + '.tmp', feed) }
room('hello from Keet')
let st = station(['--chat', LINK, '--chat-feed', feed])
const stationKey = (await st.line(/^READY /))?.split(' ')[2]
ok(!!stationKey, 'station is up')
ok(st.out.includes('CHAT ' + chatShort(LINK)), 'station prints CHAT with the link cut short, never in full')
ok(!st.out.some((l) => l.includes(LINK)), 'the full link is not on stdout')
const A = phone(stationKey)
await A.ready
const first = await until(() => A.cats.find((c) => c.edition === 1), 60000)
ok(first?.chat === LINK, "the phone's catalog event carries the signed chat link")

const says = (t) => until(() => A.talks.at(-1)?.messages.map((m) => m.t).join('|') === t, 30000)
ok(await says('hello from Keet'), 'the conversation a relay read reaches the phone')
room('hello from Keet', 'and again')
ok(await says('hello from Keet|and again'), 'and so does the next message')
ok(!st.out.some((l) => l.includes('hello')), 'the station prints no message')

await stop(st)
st = station([])
await st.line(/^READY /)
ok(st.out.includes('CHAT none'), 'restarted without --chat: CHAT none')
const second = await until(() => A.cats.find((c) => c.edition === 2), 60000)
ok(await until(() => A.talks.at(-1)?.messages.length === 0, 30000), 'without --chat-feed the station takes the conversation back')
ok(!!second && second.chat === null, 'a new edition without chat reaches the phone with chat: null (the Chat control goes away)')

// 4. the station's own name (question 30) travels with its set list, cleaned
const lj = path.join(work, 'library.json'); fs.writeFileSync(lj, JSON.stringify({ edition: 1, items: [], name: 'from the file' }))
await stop(st)
st = station(['--library-json', lj, '--name', 'Pier\u202e  Nine\n'])
await st.line(/^READY /)
ok(!!await st.line(/^NAME Pier Nine$/), 'station prints its NAME, with nothing hidden in it')
const third = await until(() => A.cats.find((c) => c.edition === 3), 60000)
ok(third?.library?.name === 'Pier Nine', 'and the phone gets it with the set list')
await stop(st)
st = station(['--library-json', lj])
await st.line(/^READY /)
ok((await until(() => A.cats.find((c) => c.edition === 4), 60000))?.library?.name === 'from the file', 'without --name: the one in the library json')

await A.stop(); await stop(st); await testnet.destroy()
fs.rmSync(work, { recursive: true, force: true })
process.exit()
