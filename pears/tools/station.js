// The station's seed server for step 0: puts each Opus set in its own core as blocks of N seconds, publishes the
// catalog, and serves. Prints `READY <catalog key> <station key>`, then a JSON summary on SIGTERM.
// Usage: node tools/station.js --dir D --seed-file F --library DIR --block-seconds N  (BOOTSTRAP env: JSON host/port list)
// With --library-json FILE (the server's library.json for those sets), the catalog carries it, so the app's timeline comes over the mesh too.
// With --chat keet://chat/<invite> (handoff-75 §2), the catalog's optional `chat` field: listeners get a Chat button opening that Keet room. Never commit the link.
// With --chat-feed FILE (docs/keet-relay.md), what a relay (relay/) read in that room, for listeners to read in Brocast; the file is looked at every second. Without
// it, a conversation this station passed on before is taken back from the phones.
// With --blossom FILE (docs/blossom-station-hooks.md; the JSON is kept out of the repo), the station can push freely distributable sets to Blossom
// servers, on a click only: with --blossom-stdin, JSON lines on stdin ({"blossom":"push"|"check"|"pushAgain"|"remove"|"stop"|"status"|"reload","sets":[...]}, answered
// `BLOSSOM-STATUS {json}`), and with --blossom-admin PORT a page on 127.0.0.1:PORT (tools/station-blossom-admin.js; reach it by SSH tunnel only).
// Changing the station's key (docs/station-keys.md): --next KEY names the key that will take over, whose secret is kept elsewhere (tools/station-key.js); it
// stays named without the flag. To take over: --seed-file with that key's secret, --takes-over FILE (the old station's station-record.json), and --keep-store
// to go on with the store in --dir (same catalog and cores: nothing to build or fetch again). After a theft leave --keep-store out and use a new --dir.
// --release-list FILE gives phones the app's release list (tools/release-list.js, docs/release-list.md); the file is read again every hour.
// --orbits gives phones the GPS and Galileo satellites' orbits, fetched every 6 h from a public service (tools/orbits-source.js, docs/orbits.md); off by default.
// --list-name NAME puts the station in every phone's list of stations (engine/directory.js), with --list-line "one line about it", --list-tags a,b,c,
// --list-color #RRGGBB (or the library json's colour) and --list-country GB if given. Without --list-name it isn't listed; started again without it, it's taken off.
// --name NAME is what its listeners' phones call the station (else --list-name, else the name in the library json); it needs --library-json, and goes on the sticker too.
// Each set's visual (<id>.viz + <id>.nodes + optional <id>.ft.nodes, from --visuals DIR, default the library folder; plus optional <id>.beats + <id>.f32, the renderer's beat grid and features, from --beats DIR, default the visuals dir) goes in the catalog too (engine/visuals.js).
import fs from 'node:fs'
import path from 'node:path'
import crypto from 'hypercore-crypto'
import { Mesh, keysFromSeed, hex } from '../engine/mesh.js'
import { blocks, FORMAT } from '../engine/blocks.js'
import { buildOgg, serialOf, blake2b } from '../engine/builder.js'
import { topic } from '../engine/index.js'
import { stationTopic, packRecord } from '../engine/pointer.js'
import { directoryTopic } from '../engine/directory.js'
import { fromFile } from '../engine/releases.js'
import { sign as signOrbits } from '../engine/orbits.js'
import { fetchOrbits, EVERY_MS } from './orbits-source.js'
import { StationRecord, keepsStore } from './station-record.js'
import { EgressGuard, defaultAlert } from '../seeder/egress-guard.js'
import { readVisual } from '../engine/visuals.js'
import { readPhotos } from '../engine/photos.js'
import { nymOfKey, nymText } from '../engine/nym.js'
import { Reports } from '../engine/reports.js'
import { StopDesk } from '../engine/stops.js'
import { stopFiles } from './stop-files.js'
import { BeatDesk } from './beat-desk.js'
import { BeatTrust, SERVED_S } from './beat-trust.js'
import { chatLink, chatShort } from '../engine/chat.js'
import { readFeed } from '../engine/talk.js'
import { createStationBlossom } from './station-blossom.js'
import { BlossomAdmin, stdinCommands } from './station-blossom-admin.js'
import { faults } from '../engine/guard.js'
import { plain, NAME_MAX } from '../engine/listing.js'

faults.onfault = (text) => { if (faults.n <= 20) console.log('DROPPED a message: ' + text) }

const arg = (k, d) => { const i = process.argv.indexOf('--' + k); return i > 0 ? process.argv[i + 1] : d }
const dir = arg('dir')
const seedFile = arg('seed-file')
const library = arg('library')
const visuals = arg('visuals', library)
const beatsDir = arg('beats', visuals)
// Beat reports (docs/beat-reports.md): listeners on this many different networks agreeing, each sent at least --report-served-s seconds of music by this
// station, applies a correction; corrected copies of .beats go in <dir>/beats-corrected. Anything less is logged as WAITING, for the host to decide.
const reportQuorum = Number(arg('report-quorum', 3))
const reportServedS = Number(arg('report-served-s', SERVED_S))
// The heartbeat (engine/gossip.js): --beat-seconds is for tests; 121 s otherwise.
// A planned stop: write the minutes until the station is back in <dir>/back-in, then stop it. Phones then don't look for it until that time.
const beatSeconds = arg('beat-seconds') ? Number(arg('beat-seconds')) : undefined
// With --artists DIR (<aid>-<crop>-<v>.jpg, the app's names), the photos of the library json's artists go in the catalog too (engine/photos.js).
const artistsDir = arg('artists')
const blockSeconds = Number(arg('block-seconds', 4)) // 4 s is the step 0 recommendation
const libraryJson = arg('library-json') ? JSON.parse(fs.readFileSync(arg('library-json'), 'utf8')) : null
// As a phone's own station does (engine/publisher.js): the name travels with the set list.
const ownName = plain(arg('name') ?? arg('list-name') ?? libraryJson?.name ?? '', NAME_MAX)
if (libraryJson) { if (ownName) libraryJson.name = ownName; else delete libraryJson.name }
const bootstrap = process.env.BOOTSTRAP ? JSON.parse(process.env.BOOTSTRAP) : undefined
// A seed on egress-billed cloud (cost class 3) runs with a cap: 1 GB a month for now (user, 7 Nov).
const capBytes = arg('cloud-cap-bytes') ? Number(arg('cloud-cap-bytes')) : null
// --egress-billed: what this station sends costs it money for each byte (most clouds). Phones then ask it only for music about to be heard that nobody
// else has (engine/cost.js); they no longer fetch whole sets from it ahead of time.
const billed = process.argv.includes('--egress-billed')
const listing = arg('list-name') ? { n: arg('list-name'), l: arg('list-line'), t: arg('list-tags')?.split(','), c: arg('list-color') ?? libraryJson?.color?.hex, cc: arg('list-country')?.toUpperCase() } : null
// The station's Keet room (engine/chat.js): only keet://chat/ links are accepted; anything else stops the station before it publishes.
const chat = arg('chat') ? chatLink(arg('chat')) : null
const blossomFile = arg('blossom') // --blossom FILE: the station's Blossom settings, kept out of the repo (never commit it)
const blossomAdminPort = arg('blossom-admin') ? Number(arg('blossom-admin')) : null
if (arg('chat') && !chat) { console.error("That isn't a Keet room link. It must start keet://chat/. Web links and other apps' links aren't accepted."); process.exit(2) }

if (!fs.existsSync(seedFile) && arg('takes-over')) { console.error('--takes-over needs the next key’s own secret: there is no ' + seedFile); process.exit(2) }
if (!fs.existsSync(seedFile)) fs.writeFileSync(seedFile, crypto.randomBytes(32), { mode: 0o600, flag: 'wx' })
// Step 2: every connection to the station, with its path, printed as `CONN {json}`.
let mesh, record
try {
  const keepStore = keepsStore(dir, process.argv.includes('--keep-store'))
  const seed = fs.readFileSync(seedFile)
  record = new StationRecord({ dir, keyPair: keysFromSeed(seed).keyPair, next: arg('next')?.toLowerCase(), replaceNext: process.argv.includes('--replace-next'), takesOver: arg('takes-over'), keepStore, beatS: beatSeconds, listing })
  mesh = new Mesh({ dir, seed, keepStore, bootstrap, stationsFile: path.join(dir, 'stations.json'), releasesFile: path.join(dir, 'release.json'), orbitsFile: path.join(dir, 'orbits.bin'), talkFile: path.join(dir, 'chat.json'), onconn: (r) => console.log('CONN', JSON.stringify(r)), onlog: (t) => console.log('TRACE', t) })
} catch (e) { console.error(e.message); process.exit(2) }
// The station's nym (user, 25 Nov: stations have nyms every device can see; nyms come from the public key alone, v2).
const stationNym = nymText(nymOfKey(mesh.keyPair.publicKey))
mesh.setHello({ app: 'station', engine: 'station', heldPct: 100 })
const store = mesh.store.namespace('blocks-' + blockSeconds)

let desk = null
const trust = new BeatTrust({ file: path.join(dir, 'beat-trust.json'), needS: reportServedS, onchange: () => desk?.soon() })
const uploads = new Map()
const uploadHooks = [] // called on every upload of a served core (the egress guard)
const served = []
const serve = (hexKey, seconds = 0) => { // counts uploads per peer for every core the station serves, new visual cores included; seconds of music per block, for a set
  if (served.includes(hexKey)) return
  served.push(hexKey)
  store.get({ key: Buffer.from(hexKey, 'hex') }).on('upload', (index, bytes, to) => {
    const peer = hex(to.remotePublicKey)
    const k = peer.slice(0, 8)
    uploads.set(k, (uploads.get(k) || 0) + bytes)
    if (seconds) trust.served(peer, seconds, () => mesh.where(peer))
    for (const h of uploadHooks) h()
  })
}

// The sets' audio items are built once (hashing every block is slow); the visuals are re-read at each publish, since a corrected .beats is a new visual core.
const base = []
for (const name of fs.readdirSync(library).filter((f) => f.endsWith('.opus')).sort()) {
  const id = name.replace(/\.opus$/, '')
  const core = store.get({ name: 'set/' + id })
  await core.ready()
  if (core.length === 0) {
    const all = blocks(path.join(library, name), blockSeconds)
    for (let i = 0; i < all.length; i += 256) await core.append(all.slice(i, i + 256))
  }
  mesh.proofs.offer(core) // phones holding the set from HTTP prove their copy against it (proofs.js)
  const all = []
  for (let i = 0; i < core.length; i++) all.push(await core.get(i))
  const b2 = blake2b(buildOgg(serialOf(core.key), all)) // the hash of the file every phone will build
  base.push({ id, title: id, artist: '', blocks: core.length, seconds: core.length * blockSeconds, core: hex(core.key), blake2b: b2 })
  serve(hex(core.key), blockSeconds)
}

async function buildItems () {
  const items = []
  for (const b of base) {
    const item = { ...b }
    // Its visual, if rendered: a core named by the files' hashes, so a new render (or a corrected beat grid) is a new core and an old phone's copy is never mixed in.
    const vis = readVisual(visuals, b.id, desk ? desk.dirFor(b.id) : beatsDir)
    if (vis) {
      const vc = store.get({ name: 'vis/' + b.id + '/' + vis.meta.viz.blake2b.slice(0, 16) + vis.meta.nodes.blake2b.slice(0, 16) + (vis.meta['ft.nodes']?.blake2b.slice(0, 16) || '') + (vis.meta.beats?.blake2b.slice(0, 16) || '') + (vis.meta.f32?.blake2b.slice(0, 16) || '') })
      await vc.ready()
      if (vc.length === 0) await vc.append(vis.blocks)
      item.visual = { core: hex(vc.key), blocks: vc.length, ...vis.meta }
      serve(item.visual.core)
    }
    items.push(item)
  }
  return items
}

// Artist photos: one core each, named by the hash; absent flag or no library json = none.
const photos = []
for (const p of artistsDir && libraryJson ? readPhotos(artistsDir, libraryJson.artists) : []) {
  const pc = store.get({ name: 'photo/' + p.blake2b.slice(0, 32) })
  await pc.ready()
  if (pc.length === 0) await pc.append(p.buf)
  photos.push({ f: p.f, bytes: p.bytes, blake2b: p.blake2b, core: hex(pc.key) })
  serve(hex(pc.key))
}

const catalog = store.get({ name: 'catalog' })
await catalog.ready()
// The pointer record, on the DHT and in every hello (engine/pointer.js): the same signed record either way, so a phone that has only the
// station key can get it from any peer that holds it, with the station and its DHT record gone.
async function putRecord () {
  await record.check(mesh.swarm.dht)
  const r = record.make({ catalog: hex(catalog.key), length: catalog.length })
  mesh.setStation(packRecord(mesh.keyPair.publicKey, r), record.old.at(-1))
  record.beats((i, h) => mesh.heart.release(i, h), () => putRecord().catch(() => {}))
  await mesh.swarm.dht.mutablePut(mesh.keyPair, r.value, { seq: r.seq, signMutable: () => r.signature })
}
// On a planned stop (<dir>/back-in holds the minutes until it's back): one last record says so, sent to every connected phone and the DHT, 3 s at most.
async function offAir () {
  const file = path.join(dir, 'back-in')
  if (!fs.existsSync(file)) return
  const min = Number(fs.readFileSync(file, 'utf8').trim())
  fs.rmSync(file)
  if (!(min > 0 && min <= 7 * 1440)) { console.log('OFF-AIR ignored: back-in must be a number of minutes, up to 7 days'); return }
  const r = record.make({ catalog: hex(catalog.key), length: catalog.length, state: 'off', backAt: Math.floor(Date.now() / 1000 + min * 60) })
  mesh.setStation(packRecord(mesh.keyPair.publicKey, r), record.old.at(-1))
  console.log('OFF-AIR', JSON.stringify({ seq: r.seq, backInMin: min }))
  const put = mesh.swarm.dht.mutablePut(mesh.keyPair, r.value, { seq: r.seq, signMutable: () => r.signature }).catch(() => {})
  await Promise.all([Promise.race([put, new Promise((resolve) => setTimeout(resolve, 3000))]), new Promise((resolve) => setTimeout(resolve, 500))])
}
// A new edition whenever the sets or the library list change; phones always read the newest.
let items = []
// Blossom (docs/blossom-station-hooks.md §1): never pushes by itself; after an operation that changed what phones may use, it calls publish.
const sb = blossomFile
  ? createStationBlossom({
    keyPair: mesh.keyPair, // not the seed file: mesh.js hashes it into the Ed25519 seed
    store,
    configFile: blossomFile,
    stateFile: path.join(dir, 'blossom-state.json'),
    fetch: globalThis.fetch,
    catalog: () => ({ items, photos, blockSeconds }), // the undecorated items, as buildItems() makes them
    publish: async () => { if (await publish()) { console.log('EDITION', catalog.length); await putRecord().catch(() => {}) } },
    log: (l) => console.log(l)
  })
  : null
sb?.on('progress', (p) => console.log('BLOSSOM-PROGRESS', JSON.stringify(p)))
async function publish () {
  items = await buildItems()
  const last = catalog.length ? JSON.parse(await catalog.get(catalog.length - 1)) : null
  // The edition's tail through Blossom, so a Blossom change (a set now offered, or withdrawn) is a new edition too.
  const tail = sb ? sb.editionFields({ items, photos }) : { items, ...(photos.length ? { photos } : {}) }
  const same = last && last.seeds?.[0] === hex(mesh.keyPair.publicKey) && JSON.stringify(last.items) === JSON.stringify(tail.items) && JSON.stringify(last.library ?? null) === JSON.stringify(libraryJson) &&
    JSON.stringify(last.photos ?? []) === JSON.stringify(tail.photos ?? []) && JSON.stringify(last.blossom ?? null) === JSON.stringify(tail.blossom ?? null) && (last.chat ?? null) === chat && !!last.billed?.length === billed
  if (same) return false
  await catalog.append(Buffer.from(JSON.stringify({
    edition: catalog.length + 1, start_ns: 0, block_format: FORMAT, block_seconds: blockSeconds, seeds: [hex(mesh.keyPair.publicKey)], ...tail,
    ...(libraryJson ? { library: libraryJson } : {}), ...(chat ? { chat } : {}), ...(billed ? { billed: [hex(mesh.keyPair.publicKey)] } : {})
  })))
  return true
}
// The beat desk: listeners' beat reports, flooded over the mesh, come back here; enough agreement applies a correction and publishes a new edition.
desk = new BeatDesk({
  beatsDir, outDir: path.join(dir, 'beats-corrected'), quorum: reportQuorum, overridesFile: path.join(dir, 'beat-overrides.json'), network: (key) => trust.network(key),
  publish: async () => {
    if (await publish()) {
      console.log('EDITION', catalog.length)
      await putRecord().catch(() => {})
    }
  }
})
const keysFile = path.join(dir, 'report-keys.json')
let restored = false
const reports = new Reports(mesh, {
  onreport: (rep, key) => desk.add(rep, key),
  onlearn: () => { if (restored) fs.writeFileSync(keysFile, JSON.stringify(reports.known())) },
  onlink: (key, peer) => trust.link(key, peer),
  keep: (key) => trust.network(key) !== null
})
await reports.ready()
// Reports of Brocast stopping by itself, which listeners send after reading them: kept as text files in <dir>/stops, with nothing that says who sent them.
const stopDesk = new StopDesk({ keep: stopFiles(dir, { log: (l) => console.log(l) }) })
mesh.swarm.on('connection', (conn) => stopDesk.attach(conn))
// The reporters followed last time, with the peer that named each (a file from before 26 Dec 2026 has the keys alone).
try { for (const x of JSON.parse(fs.readFileSync(keysFile, 'utf8'))) reports.learn(x.k ?? x, x.from ?? null) } catch {}
restored = true
await publish()
desk.watch()
console.log('PHOTOS', photos.length)
console.log('CHAT', chat ? chatShort(chat) : 'none')
console.log('VISUALS', items.filter((it) => it.visual).length + ' of ' + items.length + ' sets')

mesh.swarm.join(topic(catalog.key), { server: true, client: false })
mesh.swarm.join(stationTopic(mesh.keyPair.publicKey), { server: true, client: false }) // where phones with only the station key look for holders
for (const o of record.old) mesh.swarm.join(stationTopic(Buffer.from(o.key, 'hex')), { server: true, client: false }) // and those with a key it replaced
if (record.listing) mesh.swarm.join(directoryTopic(), { server: true, client: false }) // phones look here for stations; they don't connect
await mesh.swarm.flush()
// The pointer record: phones that know only the station key find the catalog through it (or through any peer's copy of it).
await putRecord()
mesh.onstation = (p, k) => { if (record.heard(p, k)) putRecord().catch(() => {}) }
console.log('LISTED', record.listing ? JSON.stringify(record.listing) : 'no')
// It keeps the list too, so its listeners have it at once when they look: one look an hour.
const lookout = () => { mesh.dir.look(); setTimeout(lookout, 3600e3 * (0.7 + 0.6 * Math.random())).unref() }
setTimeout(lookout, 60000).unref()
if (arg('release-list')) {
  const give = () => {
    let r = 'unreadable'
    try { r = mesh.releases.on ? mesh.releases.offer(fromFile(fs.readFileSync(arg('release-list'), 'utf8'))) : 'no keys in this version' } catch {}
    if (r !== 'old') console.log('RELEASE-LIST', r, mesh.releases.n)
  }
  give()
  setInterval(give, 3600e3).unref()
}
{
  mesh.heart.follow(hex(mesh.keyPair.publicKey))
  const feed = arg('chat-feed')
  let seen = null
  const give = () => {
    let text = null
    try { const s = fs.statSync(feed); const now = s.mtimeMs + ' ' + s.size + ' ' + s.ino; if (now === seen || s.size > 4e6) return; text = fs.readFileSync(feed, 'utf8'); seen = now } catch { return } // not there yet, or being replaced
    const r = readFeed(text)
    if (!r) console.log('CHAT-FEED unreadable: the last good one stays')
    else if (mesh.talk.publish(r.items, mesh.keyPair)) console.log('CHAT-FEED', r.items.length, 'messages') // never what they say
  }
  if (feed) { give(); setInterval(give, 1000).unref() } else if (mesh.talk.publish([], mesh.keyPair)) console.log('CHAT-FEED taken back')
}
if (process.argv.includes('--orbits')) {
  mesh.heart.follow(hex(mesh.keyPair.publicKey))
  const give = async () => {
    try { const r = await fetchOrbits(); console.log('ORBITS', mesh.orbits.offer(signOrbits(r.body, mesh.keyPair)), r.best.length + ' satellites') } catch (e) { console.log('ORBITS none:', e?.message || e) }
  }
  give()
  setInterval(give, EVERY_MS).unref()
}
if (record.next) console.log('NEXT-KEY', record.next)
if (record.from) console.log('TOOK-OVER-FROM', record.from)
record.keepOld(mesh.swarm.dht)
if (record.old.length) setInterval(() => record.keepOld(mesh.swarm.dht), 12 * 3600e3)
const gossip = setInterval(() => mesh.gossip(), 2000)
if (capBytes) {
  const guard = new EgressGuard({
    capBytes,
    stateFile: path.join(dir, 'egress.json'),
    sent: () => mesh.wire().tx,
    alert: defaultAlert({ alertFile: path.join(dir, 'egress-alerts.log'), webhook: process.env.EGRESS_WEBHOOK }),
    shutdown: () => { // synchronous first: cut every connection now, then close the rest. Exit 0: nothing to retry.
      for (const conn of mesh.swarm.connections) conn.destroy()
      console.log('SHUTDOWN egress cap')
      mesh.close().finally(() => process.exit(0))
    }
  })
  try { guard.start() } catch { await mesh.close(); process.exit(0) }
  uploadHooks.push(() => guard.check())
}
console.log('READY', hex(catalog.key), hex(mesh.keyPair.publicKey))
// The station QR (critical path gap 3): brocast://station/<key>, plus ?relay=<key> when --relay KEY is given (gap 5; the relay key stays out of the repo and the APK).
const stationUrl = 'brocast://station/' + hex(mesh.keyPair.publicKey) + (arg('relay') ? '?relay=' + arg('relay') : '')
console.log('STATION-URL', stationUrl)
console.log('NYM', stationNym)
console.log('NAME', ownName || 'none: phones show the nym')
{
  const QR = (await import('qrcode')).default
  console.log(await QR.toString(stationUrl, { type: 'terminal', small: true }))
  const png = path.join(dir, 'station-qr.png')
  await QR.toFile(png, stationUrl, { width: 640, margin: 2 })
  console.log('QR-PNG', png)
  // A page to show people: the nym, the QR and the link (the PNG alone can't say whose station it is).
  const svg = await QR.toString(stationUrl, { type: 'svg', margin: 2 })
  const page = path.join(dir, 'station-qr.html')
  const esc = (s) => String(s).replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]))
  fs.writeFileSync(page, `<!doctype html><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>${esc(stationNym)}</title>` +
    `<body style="margin:0;background:#0b0d10;color:#e8eaed;font:16px system-ui;display:grid;place-items:center;min-height:100vh;text-align:center">` +
    `<div><div style="letter-spacing:.2em;font-size:13px;opacity:.7">BROCAST STATION</div><h1 style="letter-spacing:.12em;margin:.3em 0 1em">${esc(stationNym)}</h1>` +
    `<div style="background:#fff;border-radius:16px;padding:12px;width:min(80vw,420px);margin:auto">${svg}</div>` +
    `<p style="font:12px ui-monospace,monospace;opacity:.7;word-break:break-all;max-width:420px;margin:1em auto">${esc(stationUrl)}</p></div></body>`)
  console.log('QR-PAGE', page)
  // Lamppost sticker (h73 §5): A6 and A5 PDFs of the same QR, next to the PNG.
  const { writeStickers } = await import('./sticker.js')
  const st = writeStickers({ url: stationUrl, name: ownName || undefined, outDir: dir })
  console.log('STICKER-PDF', st.a6)
  console.log('STICKER-PDF', st.a5)
}
console.log('NAT', JSON.stringify(mesh.nat()))
// Blossom controls: stdin lines always (with --blossom), the page only with --blossom-admin PORT, on 127.0.0.1.
let blossomAdmin = null
if (sb) {
  blossomAdmin = new BlossomAdmin({ sb, configFile: blossomFile, log: (l) => console.log(l) })
  if (process.argv.includes('--blossom-stdin')) stdinCommands(blossomAdmin, process.stdin) // opt-in: reading stdin stops a background job of a terminal (SIGTTIN)
  const st = sb.status()
  console.log('BLOSSOM', JSON.stringify({ free: st.free, licence: st.licence, servers: st.servers.length, ticked: st.sets.filter((x) => x.publish).length, canPush: st.canPush.ok, checkDue: st.checkDue }))
  if (blossomAdminPort) { blossomAdmin.listen(blossomAdminPort); console.log('BLOSSOM-ADMIN 127.0.0.1:' + blossomAdminPort) }
}
// Auto-stop (user, 7 Nov): a seed server stops itself after --minutes, so none is left running by mistake; 60 by default. The laptop
// station's data is unmetered, so it may run without a limit (user, 25 Nov): --minutes 0 runs until it's stopped.
const minutes = Number(arg('minutes', 60))
if (minutes > 0) setTimeout(() => { console.log(`AUTOSTOP after ${minutes} min`); process.kill(process.pid, 'SIGTERM') }, minutes * 60e3)
else console.log('AUTOSTOP off: runs until stopped')

process.on('SIGTERM', async () => {
  clearInterval(gossip)
  record.close()
  trust.save()
  await offAir().catch(() => {})
  const summary = { nat: mesh.nat(), uploads: Object.fromEntries(uploads), uploaded: [...uploads.values()].reduce((a, b) => a + b, 0), wire: mesh.wire(), sketch: mesh.sketch.estimate() }
  console.log('SUMMARY', JSON.stringify(summary))
  await sb?.stop() // safe mid-push: chunk 0 goes last, and a set is listed only once verified
  await blossomAdmin?.close()
  await mesh.close()
  process.exit(0)
})
