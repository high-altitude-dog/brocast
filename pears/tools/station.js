// The station's seed server for step 0: puts each Opus set in its own core as blocks of N seconds, publishes the
// catalog, and serves. Prints `READY <catalog key> <station key>`, then a JSON summary on SIGTERM.
// Usage: node tools/station.js --dir D --seed-file F --library DIR --block-seconds N  (BOOTSTRAP env: JSON host/port list)
// With --library-json FILE (the server's library.json for those sets), the catalog carries it, so the app's timeline comes over the mesh too.
// With --chat keet://chat/<invite> (handoff-75 §2), the catalog's optional `chat` field: listeners get a Chat button opening that Keet room. Never commit the link.
// Each set's visual (<id>.viz + <id>.nodes + optional <id>.ft.nodes, from --visuals DIR, default the library folder; plus optional <id>.beats + <id>.f32, the renderer's beat grid and features, from --beats DIR, default the visuals dir) goes in the catalog too (engine/visuals.js).
import fs from 'node:fs'
import path from 'node:path'
import crypto from 'hypercore-crypto'
import { Mesh, hex } from '../engine/mesh.js'
import { blocks, FORMAT } from '../engine/blocks.js'
import { buildOgg, serialOf, blake2b } from '../engine/builder.js'
import { topic, encodeRecord } from '../engine/index.js'
import { stationTopic, packRecord } from '../engine/pointer.js'
import Persistent from 'hyperdht/lib/persistent.js'
import { EgressGuard, defaultAlert } from '../seeder/egress-guard.js'
import { readVisual } from '../engine/visuals.js'
import { readPhotos } from '../engine/photos.js'
import { nymOfKey, nymText } from '../engine/nym.js'
import { Reports } from '../engine/reports.js'
import { BeatDesk } from './beat-desk.js'
import { chatLink, chatShort } from '../engine/chat.js'

const arg = (k, d) => { const i = process.argv.indexOf('--' + k); return i > 0 ? process.argv[i + 1] : d }
const dir = arg('dir')
const seedFile = arg('seed-file')
const library = arg('library')
const visuals = arg('visuals', library)
const beatsDir = arg('beats', visuals)
// Beat reports (docs/beat-reports.md): this many listeners on different keys agreeing applies a correction; corrected copies of .beats go in <dir>/beats-corrected.
const reportQuorum = Number(arg('report-quorum', 3))
// With --artists DIR (<aid>-<crop>-<v>.jpg, the app's names), the photos of the library json's artists go in the catalog too (engine/photos.js).
const artistsDir = arg('artists')
const blockSeconds = Number(arg('block-seconds', 4)) // 4 s is the step 0 recommendation
const libraryJson = arg('library-json') ? JSON.parse(fs.readFileSync(arg('library-json'), 'utf8')) : null
const bootstrap = process.env.BOOTSTRAP ? JSON.parse(process.env.BOOTSTRAP) : undefined
// A seed on egress-billed cloud (cost class 3) runs with a cap: 1 GB a month for now (user, 7 Nov).
const capBytes = arg('cloud-cap-bytes') ? Number(arg('cloud-cap-bytes')) : null
// The station's Keet room (engine/chat.js): only keet://chat/ links are accepted; anything else stops the station before it publishes.
const chat = arg('chat') ? chatLink(arg('chat')) : null
if (arg('chat') && !chat) { console.error("That isn't a Keet room link. It must start keet://chat/. Web links and other apps' links aren't accepted."); process.exit(2) }

if (!fs.existsSync(seedFile)) fs.writeFileSync(seedFile, crypto.randomBytes(32), { mode: 0o600, flag: 'wx' })
// Step 2: every connection to the station, with its path, printed as `CONN {json}`.
const mesh = new Mesh({ dir, seed: fs.readFileSync(seedFile), bootstrap, onconn: (r) => console.log('CONN', JSON.stringify(r)) })
// The station's nym (user, 25 Nov: stations have nyms every device can see; nyms come from the public key alone, v2).
const stationNym = nymText(nymOfKey(mesh.keyPair.publicKey))
mesh.setHello({ app: 'station', engine: 'station', heldPct: 100 })
const store = mesh.store.namespace('blocks-' + blockSeconds)

const uploads = new Map()
const uploadHooks = [] // called on every upload of a served core (the egress guard)
const served = []
const serve = (hexKey) => { // counts uploads per peer for every core the station serves, new visual cores included
  if (served.includes(hexKey)) return
  served.push(hexKey)
  store.get({ key: Buffer.from(hexKey, 'hex') }).on('upload', (index, bytes, to) => {
    const k = hex(to.remotePublicKey).slice(0, 8)
    uploads.set(k, (uploads.get(k) || 0) + bytes)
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
  serve(hex(core.key))
}

let desk = null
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
  const value = encodeRecord({ catalog: hex(catalog.key), length: catalog.length, shards: 1 })
  mesh.setStation(packRecord(mesh.keyPair.publicKey, { seq: catalog.length, value, signature: Persistent.signMutable(catalog.length, value, mesh.keyPair) }))
  await mesh.swarm.dht.mutablePut(mesh.keyPair, value, { seq: catalog.length })
}
// A new edition whenever the sets or the library list change; phones always read the newest.
let items = []
async function publish () {
  items = await buildItems()
  const last = catalog.length ? JSON.parse(await catalog.get(catalog.length - 1)) : null
  const same = last && JSON.stringify(last.items) === JSON.stringify(items) && JSON.stringify(last.library ?? null) === JSON.stringify(libraryJson) && JSON.stringify(last.photos ?? []) === JSON.stringify(photos) && (last.chat ?? null) === chat
  if (same) return false
  await catalog.append(Buffer.from(JSON.stringify({
    edition: catalog.length + 1, start_ns: 0, block_format: FORMAT, block_seconds: blockSeconds, seeds: [hex(mesh.keyPair.publicKey)], items,
    ...(libraryJson ? { library: libraryJson } : {}), ...(photos.length ? { photos } : {}), ...(chat ? { chat } : {})
  })))
  return true
}
// The beat desk: listeners' beat reports, flooded over the mesh, come back here; enough agreement applies a correction and publishes a new edition.
desk = new BeatDesk({
  beatsDir, outDir: path.join(dir, 'beats-corrected'), quorum: reportQuorum, overridesFile: path.join(dir, 'beat-overrides.json'),
  publish: async () => {
    if (await publish()) {
      console.log('EDITION', catalog.length)
      await putRecord().catch(() => {})
    }
  }
})
const keysFile = path.join(dir, 'report-keys.json')
const reports = new Reports(mesh, {
  onreport: (rep, key) => desk.add(rep, key),
  onlearn: (k) => { try { const ks = new Set(JSON.parse(fs.readFileSync(keysFile, 'utf8'))); ks.add(k); fs.writeFileSync(keysFile, JSON.stringify([...ks])) } catch { fs.writeFileSync(keysFile, JSON.stringify([k])) } }
})
await reports.ready()
try { for (const k of JSON.parse(fs.readFileSync(keysFile, 'utf8'))) reports.learn(k) } catch {}
await publish()
desk.watch()
console.log('PHOTOS', photos.length)
console.log('CHAT', chat ? chatShort(chat) : 'none')
console.log('VISUALS', items.filter((it) => it.visual).length + ' of ' + items.length + ' sets')

mesh.swarm.join(topic(catalog.key), { server: true, client: false })
mesh.swarm.join(stationTopic(mesh.keyPair.publicKey), { server: true, client: false }) // where phones with only the station key look for holders
await mesh.swarm.flush()
// The pointer record: phones that know only the station key find the catalog through it (or through any peer's copy of it).
await putRecord()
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
  const st = writeStickers({ url: stationUrl, name: arg('name'), outDir: dir })
  console.log('STICKER-PDF', st.a6)
  console.log('STICKER-PDF', st.a5)
}
console.log('NAT', JSON.stringify(mesh.nat()))
// Auto-stop (user, 7 Nov): a seed server stops itself after --minutes, so none is left running by mistake; 60 by default. The laptop
// station's data is unmetered, so it may run without a limit (user, 25 Nov): --minutes 0 runs until it's stopped.
const minutes = Number(arg('minutes', 60))
if (minutes > 0) setTimeout(() => { console.log(`AUTOSTOP after ${minutes} min`); process.kill(process.pid, 'SIGTERM') }, minutes * 60e3)
else console.log('AUTOSTOP off: runs until stopped')

process.on('SIGTERM', async () => {
  clearInterval(gossip)
  const summary = { nat: mesh.nat(), uploads: Object.fromEntries(uploads), uploaded: [...uploads.values()].reduce((a, b) => a + b, 0), wire: mesh.wire(), sketch: mesh.sketch.estimate() }
  console.log('SUMMARY', JSON.stringify(summary))
  await mesh.close()
  process.exit(0)
})
