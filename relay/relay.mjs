// Reads one Keet room and keeps its newest messages in a file, for a station to pass on (docs/keet-relay.md). It never posts, and never prints a message, a name or an
// invite. It runs Keet's own engine through keet-bot (github.com/dyKiU/keet-bot, ISC), which is fetched apart, as Keet is; nothing of either is in this repo.
//
//   cd KEET-BOT/source/keet-connector && node --import tsx /path/to/relay/relay.mjs --keet-bot KEET-BOT --app KEET/resources/app --store DIR --out DIR (--join FILE | --create TITLE)
//
// --store: the relay's own Keet identity and rooms: keep it private. --out: room.json (the station's --chat-feed) and relay.json (which room).
// --join FILE: a file with the room's invite, for the first start. --create TITLE: makes a room instead, and writes its invite to OUT/invite.
// --name NAME: what the room sees it as ("Brocast relay"). --minutes N: stop by itself. Exits 1 with an EARLY-FAIL line when it can't go on: let what started it start it again.
import fs from 'node:fs'
import path from 'node:path'
import { pathToFileURL } from 'node:url'
import { parseArgs } from 'node:util'
import { feedOf, KEEP } from './plan.mjs'

const { values: o } = parseArgs({ options: { 'keet-bot': { type: 'string' }, app: { type: 'string' }, store: { type: 'string' }, out: { type: 'string' }, join: { type: 'string' }, create: { type: 'string' }, name: { type: 'string', default: 'Brocast relay' }, minutes: { type: 'string' } } })
const say = (t) => console.log(new Date().toISOString().slice(0, 19) + 'Z ' + t)
const fail = (who, why) => { say('EARLY-FAIL: ' + who + ': ' + why); process.exit(1) }
for (const k of ['keet-bot', 'app', 'store', 'out']) if (!o[k] || !path.isAbsolute(o[k])) fail('start', '--' + k + ' needs a full path')

const wait = (ms) => new Promise((resolve) => setTimeout(resolve, ms))
const within = (p, ms, what) => { let t; return Promise.race([p, new Promise((_, no) => { t = setTimeout(() => no(new Error(what + ': no answer in ' + ms / 1000 + ' s')), ms) })]).finally(() => clearTimeout(t)) }
const write = (file, text) => { fs.writeFileSync(file + '.tmp', text, { mode: 0o600 }); fs.renameSync(file + '.tmp', file) }
const from = (f) => import(pathToFileURL(path.join(o['keet-bot'], 'source/keet-connector/src/keet', f)))

const core = await from('keet418-standalone-core.ts')
const { buildStandaloneNodePlan418, verifyStandaloneIndependence418 } = await from('keet418-standalone-node.ts')
const compat = await from('keet-current-compat.ts')
const { STREAM_METHOD_NAMES_418 } = await from('keet418-rpc.ts')
const { readBareBundleHeader, readBareBundleText, resolveBareBundleFile } = await from('bare-bundle.ts')
const { readQualifiedWorkerSha256, assertKeetWorkerSha256 } = await from('worker-integrity.ts')

let phase = 'check Keet'
let child = null
let ending = false
async function end (code) {
  if (ending) return
  ending = true
  try { engine?.endIpc() } catch {}
  await Promise.race([engine?.exited, wait(10000)])
  child?.kill('SIGKILL')
  process.exit(code)
}
let engine = null
for (const s of ['SIGTERM', 'SIGINT']) process.on(s, () => { say('STOPPING'); end(0) })

try {
  for (const d of [o.store, o.out]) fs.mkdirSync(d, { recursive: true, mode: 0o700 })
  const plan = buildStandaloneNodePlan418({ appBundlePath: o.app, storageDir: o.store })
  const apart = verifyStandaloneIndependence418(plan)
  if (!apart.independent) throw new Error(apart.violations.join('; '))
  await assertKeetWorkerSha256(plan.coreWorkerPath, await readQualifiedWorkerSha256())
  const { methodIds, profile } = await compat.assertCurrentKeetBundleCompatible(plan.appBundlePath)
  // The commands keet-bot doesn't use, by their numbers in this Keet's own table.
  const table = compat.parseCurrentKeetMethodIds(await readBareBundleText(plan.coreWorkerPath, resolveBareBundleFile(await readBareBundleHeader(plan.coreWorkerPath), '/node_modules/@holepunchto/keet-core/lib/rpc/server.js')))
  const ids = { ...methodIds }
  for (const k of ['core.subscribeActivateRoom', 'core.getRecentRooms', 'core.startPairingRoom', 'core.updateIdentityProfile']) {
    if (!Number.isInteger(table[k])) throw new Error('this Keet has no ' + k)
    ids[k] = table[k]
  }
  STREAM_METHOD_NAMES_418.add('core.subscribeActivateRoom')
  const version = compat.currentKeetProfileSuppliesAppVersion(profile) ? JSON.parse(fs.readFileSync(path.join(o.app, 'package.json'), 'utf8')).version : undefined

  phase = 'start Keet'
  child = core.spawnCoreWorker418(plan, version)
  child.once('error', (e) => fail('Keet', e.message))
  engine = core.attachClient418(child, plan, ids)
  engine.exited.then((x) => { if (!ending) fail('Keet', 'its engine stopped ' + JSON.stringify(x)) })
  await core.bootStandaloneCore418(engine.api, 45000)
  await within(engine.api.swarm.ready(), 30000, 'connecting')
  const api = engine.api.core
  say('PROGRESS Keet is up')

  const state = path.join(o.out, 'relay.json')
  const rooms = async () => ((await within(api.getRecentRooms({}), 20000, 'the rooms'))?.rooms ?? []).map((r) => r.roomId)
  let room = null
  try { room = JSON.parse(fs.readFileSync(state, 'utf8')).room } catch {}
  if (!room) {
    await within(api.updateIdentityProfile({ displayName: o.name }), 20000, 'its name').catch((e) => say('EARLY-WARN: relay: has no name in the room: ' + e.message))
    const had = new Set(await rooms())
    if (o.join) {
      phase = 'join'
      const invite = fs.readFileSync(o.join, 'utf8').trim().replace(/^keet:\/\/chat\//, '')
      await within(api.startPairingRoom(invite, {}), 60000, 'the invite')
      for (let i = 0; i < 180 && !room; i++) { room = (await rooms()).find((r) => !had.has(r)) ?? null; if (!room) await wait(1000) }
      if (!room) throw new Error('not let in within 3 minutes. Somebody in the room must have Keet open')
    } else if (o.create) {
      phase = 'make a room'
      const made = await within(api.createRoom({ config: { title: o.create, description: '', roomType: '0' } }), 20000, 'the room')
      room = typeof made === 'string' ? made : made?.roomId ?? made?.id
      if (!room) throw new Error('Keet gave no room')
      const invite = await within(api.createInvitation(room, {}), 20000, 'the invite') // one that doesn't expire: it goes in the station's catalog
      if (typeof invite !== 'string') throw new Error('Keet gave no invite')
      write(path.join(o.out, 'invite'), 'keet://chat/' + invite.replace(/^keet:\/\/chat\//, ''))
      say('INVITE in ' + path.join(o.out, 'invite'))
    } else throw new Error('no room yet: give --join FILE or --create TITLE')
    write(state, JSON.stringify({ room }))
  }

  // Without this the room is there but nobody can reach it (1 Jan 2027: two phones waited at the door until it was called).
  phase = 'open the room'
  const active = api.subscribeActivateRoom(room)
  await within(new Promise((resolve, reject) => { active.on('open', resolve); active.on('error', reject) }), 20000, 'the room')

  phase = 'read'
  const file = path.join(o.out, 'room.json')
  let last = null
  try { last = fs.readFileSync(file, 'utf8') } catch {}
  let busy = false; let again = false; let misses = 0
  // All of the newest are read each time, so an edit or a deletion is seen without a rule of its own.
  const read = async () => {
    if (busy) { again = true; return }
    busy = true
    try {
      const f = feedOf(await within(api.getChatMessages(room, { reverse: true, limit: 2 * KEEP }), 20000, 'the messages'))
      if (!f) throw new Error('no list of messages')
      const text = JSON.stringify(f)
      if (text !== last) { write(file, text); last = text; say('ROOM ' + f.messages.length + ' messages') }
      misses = 0
    } catch (e) { say('EARLY-WARN: relay: ' + e.message); if (++misses >= 5) fail('relay', 'the room can’t be read') }
    busy = false
    if (again) { again = false; setTimeout(read, 500) }
  }
  let soon = null
  const feed = api.subscribeChatMessages(room)
  feed.on('data', () => { soon ??= setTimeout(() => { soon = null; read() }, 500) })
  feed.on('error', (e) => fail('relay', 'the room’s messages stopped: ' + e.message))
  await read()
  say('READY')
  setInterval(read, 15000)
  setInterval(() => say('ALIVE'), 600000)
  if (o.minutes) setTimeout(() => { say('DONE'); end(0) }, Number(o.minutes) * 60000)
} catch (e) { say('EARLY-FAIL: ' + phase + ': ' + (e?.message || e)); await end(1) }
