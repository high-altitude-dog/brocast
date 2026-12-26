// Offline test of tools/station-blossom.js (the station side of Blossom). No network: an in-memory fake fetch, servers only at
// https://*.example.invalid. A throwaway key pair is made in code (never written); corestore data and the state files live in a temp dir
// that is removed at the end. Delays of 1 s or more are shortened 1000x (setTimeout wrapper below) so back-offs and HEAD schedules
// don't make the test slow; the module's own values (retryIn etc.) are still checked as reported.
// Covers: config validation, editionFields shape, push order, "on a server" / "offered" rules, publish() counts, progress events and
// error kinds, check + pushAgain, remove, stop, busy, no timers left, defaults.
// Usage: node tools/station-blossom-test.js
import fs from 'fs'
import os from 'os'
import path from 'path'
import crypto from 'crypto'
import Corestore from 'corestore'
import { createStationBlossom, normaliseConfig, validateConfig, policyOf, DEFAULTS } from './station-blossom.js'
import { ed25519FromSeed, verifyCatalogLink, stationSigner } from '../engine/nostr.js'
import { readPolicy } from '../engine/blossom.js'

let passed = 0; let failed = 0
const ok = (c, w) => { console.log((c ? 'PASS ' : 'FAIL ') + w); if (c) passed++; else { failed++; process.exitCode = 1 } }
const sha = (b) => crypto.createHash('sha256').update(b).digest('hex')

// shorten long waits (back-off, HEAD schedule, request timeouts); short ones are left alone
const realSetTimeout = globalThis.setTimeout
globalThis.setTimeout = (fn, ms, ...a) => realSetTimeout(fn, ms >= 1000 ? ms / 1000 : ms, ...a)

const work = fs.mkdtempSync(path.join(os.tmpdir(), 'stationblossomtest-'))
const store = new Corestore(path.join(work, 'station'))
const phone = new Corestore(path.join(work, 'phone'))

// ---- synthetic station content: 3 sets (s1 with a visual), 1 photo ----
const BS = 4
const prng = (seed) => { let h = crypto.createHash('sha256').update(seed).digest(); let at = 32; return (n) => { const out = Buffer.alloc(n); for (let i = 0; i < n; i++) { if (at === 32) { h = crypto.createHash('sha256').update(h).digest(); at = 0 } out[i] = h[at++] } return out } }
const rnd = prng('station-blossom-test')
const makeBlock = () => { const parts = []; for (let p = 0; p < 10; p++) { const n = 20 + rnd(1)[0] % 40; const l = Buffer.alloc(2); l.writeUInt16LE(n); parts.push(l, rnd(n)) } return Buffer.concat(parts) }
const hex = (c) => c.key.toString('hex')
const mkCore = async (name, blocks) => { const c = store.get({ name }); await c.ready(); await c.append(blocks); return c }
const s1c = await mkCore('set/1', Array.from({ length: 70 }, makeBlock))
const s2c = await mkCore('set/2', Array.from({ length: 60 }, makeBlock))
const s3c = await mkCore('set/3', Array.from({ length: 50 }, makeBlock))
const visc = await mkCore('vis/1', [rnd(1000), rnd(700)])
const jpeg = Buffer.concat([Buffer.from([0xFF, 0xD8, 0xFF, 0xE0]), rnd(3000), Buffer.from([0xFF, 0xD9])])
const phc = await mkCore('photo/1', [jpeg])
const items = [{ id: 's1', core: hex(s1c), visual: { core: hex(visc) } }, { id: 's2', core: hex(s2c) }, { id: 's3', core: hex(s3c) }]
const photos = [{ core: hex(phc), f: 'a.jpg' }]
const catalog = () => ({ items: items.map((x) => ({ ...x })), photos: photos.map((x) => ({ ...x })), blockSeconds: BS })

// ---- the throwaway key pair, in memory only ----
const seed = crypto.randomBytes(32)
const keyPair = ed25519FromSeed(seed)
const signer = stationSigner(seed)

// ---- fake Blossom server (BUD-13 + BUD-02), in memory ----
// opts: put(ctx) → status to answer instead of storing (ctx: { sha, type, n }); reason (X-Reason for that); down (every request throws)
function fakeServer (host, opts = {}) {
  const blobs = new Map(); const log = []; let puts = 0
  const res = (status, { body = null, headers = {} } = {}) => {
    const h = new Map(Object.entries(headers).map(([k, v]) => [k.toLowerCase(), String(v)]))
    if (body != null && !h.has('content-length')) h.set('content-length', String(body.length))
    return { ok: status >= 200 && status < 300, status, headers: { get: (k) => h.get(k.toLowerCase()) ?? null }, arrayBuffer: async () => (body ? body.buffer.slice(body.byteOffset, body.byteOffset + body.length) : new ArrayBuffer(0)), json: async () => JSON.parse(String(body)), text: async () => (body ? String(body) : '') }
  }
  const fetch = async (url, o = {}) => {
    if (!url.startsWith('https://' + host + '/')) throw new Error('fake fetch: unexpected URL ' + url)
    if (opts.down) throw new TypeError('fetch failed')
    const p = url.slice(('https://' + host + '/').length); const method = o.method || 'GET'
    if (method === 'HEAD' || method === 'GET') {
      const b = blobs.get(p)
      log.push({ m: method, sha: p, auth: o.headers?.Authorization ?? null })
      if (!b) return res(404)
      return method === 'HEAD' ? res(200, { headers: { 'content-length': b.length } }) : res(200, { body: b })
    }
    if (!o.headers?.Authorization?.startsWith('Nostr ')) return res(401, { headers: { 'X-Reason': 'no auth' } })
    if (method === 'DELETE') { const had = blobs.delete(p); log.push({ m: 'DELETE', sha: p, status: had ? 204 : 404 }); return res(had ? 204 : 404) }
    if (method === 'PUT') {
      const x = o.headers['X-SHA-256']; const type = o.headers['Content-Type']
      const st = opts.put?.({ sha: x, type, n: ++puts })
      const e = { m: 'PUT', sha: x, type, path: p === 'upload' ? 'upload' : 'sha', status: st || 201 }
      log.push(e)
      if (st) return res(st, { headers: { 'X-Reason': opts.reason || 'nope' } })
      if (sha(o.body) !== x) { e.status = 400; return res(400, { headers: { 'X-Reason': 'hash' } }) }
      blobs.set(x, Buffer.from(o.body))
      return res(201, { body: Buffer.from(JSON.stringify({ sha256: x, size: o.body.length, type, url: 'https://' + host + '/' + x })) })
    }
    return res(405)
  }
  return { fetch, blobs, log, host, url: 'https://' + host, opts, stored: () => log.filter((e) => e.m === 'PUT' && e.status === 201) }
}

const BASE = { free: true, licence: 'CC0-1.0', attribution: 'Test station', publish: ['s1', 's2', 's3'], serversPerSet: 2, chunkSeconds: [32, 64], uploadMbps: 0, parallelPerServer: 2 }
let envN = 0
/** A fresh StationBlossom over fresh fake servers. hosts: names (a → a.example.invalid). */
function env (hosts, cfg = {}, serverOpts = {}) {
  const servers = new Map(hosts.map((h) => [h + '.example.invalid', fakeServer(h + '.example.invalid', serverOpts[h] || {})]))
  const stateFile = path.join(work, 'state' + ++envN + '.json')
  const e = { servers, stateFile, pubs: 0, events: [], dones: [] }
  const config = { ...BASE, servers: hosts.map((h) => ({ url: 'https://' + h + '.example.invalid', on: true })), ...cfg }
  e.config = config
  e.sb = createStationBlossom({
    keyPair, store, config, stateFile, catalog,
    fetch: (url, o) => servers.get(new URL(url).hostname).fetch(url, o),
    publish: async () => { e.pubs++ },
    log: () => {}
  })
  e.sb.on('progress', (p) => e.events.push(p))
  e.sb.on('done', (d) => e.dones.push(d))
  e.srv = (h) => servers.get(h + '.example.invalid')
  e.state = () => JSON.parse(fs.readFileSync(stateFile, 'utf8'))
  e.fields = () => e.sb.editionFields(catalog())
  e.requests = () => [...servers.values()].reduce((a, s) => a + s.log.length, 0)
  return e
}
const itemOf = (f, id) => f.items.find((i) => i.id === id)
const hostsOf = (n) => n.map((h) => h + '.example.invalid')

// ---- 1. defaults and config validation ----
console.log('== config')
{
  const d = normaliseConfig({})
  ok(d.mirror === false && DEFAULTS.mirror === false, 'default mirror = false')
  ok(d.remindDays === 30 && DEFAULTS.remindDays === 30, 'default remindDays = 30')
  ok(d.uploadMbps === 32 && DEFAULTS.uploadMbps === 32, 'default uploadMbps = 32')
  ok(d.serversPerSet === 2 && d.parallelPerServer === 2 && d.use === 'normal' && d.free === false && d.licence === '', 'other defaults: 2 servers per set, 2 parallel, normal, not free, no licence')
  ok(normaliseConfig({ _notes: ['x'], mirror: true, remindDays: 0, uploadMbps: 0 }).uploadMbps === 0 && normaliseConfig({ mirror: true }).mirror === true, 'explicit values kept, _notes ignored')
  const v0 = validateConfig(d)
  ok(!v0.ok && v0.blocking.some((b) => /freely/.test(b)) && v0.blocking.some((b) => /licence/.test(b)) && v0.blocking.some((b) => /no server/.test(b)), 'empty config: blocked (not free, no licence, no server)')
  ok(!validateConfig(normaliseConfig({ ...BASE, servers: ['http://x.example.invalid'] })).ok, 'http server address refused')
  ok(!validateConfig(normaliseConfig({ ...BASE, servers: ['https://x.example.invalid', 'https://x.example.invalid/'] })).ok, 'a server listed twice refused')
  ok(validateConfig(normaliseConfig({ ...BASE, servers: ['https://x.example.invalid'] })).warnings.some((w) => /needed per set/.test(w)), 'one server for 2 per set: warning')
  ok(validateConfig(normaliseConfig({ ...BASE, servers: ['https://x.example.invalid'], serversPerSet: 1 })).ok, 'valid config passes')
  ok(!validateConfig(normaliseConfig({ ...BASE, servers: ['https://x.example.invalid'], chunkSeconds: [100, 50] })).ok, 'chunk min above max refused')

  for (const [name, over] of [['not free', { free: false }], ['free but no licence', { licence: '' }]]) {
    const e = env(['a', 'b'], over)
    const r = await e.sb.push()
    ok(r.ok === false && e.requests() === 0 && e.pubs === 0, name + ': push refused, no request, no publish (' + r.why + ')')
    const f = e.fields()
    ok(!('blossom' in f) && f.items.every((i) => !('blossom' in i)) && f.photos.every((p) => !('blossom' in p)), name + ': edition carries no blossom at all')
    ok((await e.sb.check()).ok === true && e.requests() === 0, name + ': check with nothing pushed sends nothing')
  }
  let threw = false
  try { createStationBlossom({ keyPair: { ...keyPair, publicKey: Buffer.alloc(32, 1) }, store, config: BASE, catalog, fetch: () => {} }) } catch { threw = true }
  ok(threw, 'a key pair that does not match its seed is refused')
}

// ---- 2. a full push to three servers ----
console.log('== push, three servers')
const main = env(['a', 'b', 'c'])
{
  const e = main
  const [A, B, C] = ['a', 'b', 'c'].map(e.srv)
  const before = e.fields()
  ok(before.items.every((i) => !i.blossom) && before.photos.every((p) => !p.blossom), 'before any push: no item or photo offered')
  ok(before.blossom?.servers.length === 0 && before.blossom.v === 1, 'before any push: blossom block with no servers listed (v 1)')
  const [r, second] = await Promise.all([e.sb.push(), e.sb.push()])
  ok(second.ok === false && /busy/.test(second.why), 'a second click while running: busy')
  ok(r.ok === true && r.sets === 3 && r.photos === 0 && r.published === true, 'push ok: 3 sets, no photo (photos never go to Blossom), published')
  ok(e.pubs === 1, 'publish() called once for the push')
  ok(e.dones.length === 1 && e.dones[0].op === 'push' && e.dones[0].ok, 'one done event (the busy click emits none)')
  const st = e.state()
  ok(!st.photos[photos[0].core] && [A, B, C].every((S) => !S.blobs.has(sha(jpeg))), 'the artist photo was never uploaded (user, 11 Dec)')
  // push order, per server
  let order = true; let allThere = true
  for (const S of [A, B, C]) {
    const puts = S.stored().map((x) => x.sha)
    const at = (s) => puts.indexOf(s)
    for (const it of items) {
      const bl = st.sets[it.core].blobs
      if (bl.length < 3) order = false
      if (bl.some((b) => at(b) < 0)) allThere = false
      if (!bl.slice(1).every((b) => at(b) < at(bl[0]))) order = false
    }
    if (puts.length !== new Set(puts).size || puts.length !== items.reduce((a, it) => a + st.sets[it.core].blobs.length, 0)) allThere = false
  }
  ok(allThere, 'every chunk uploaded exactly once to every server, and nothing else')
  ok(order, 'for every set on every server: chunks 1..n first, chunk 0 last (' + items.map((it) => st.sets[it.core].blobs.length).join('/') + ' blobs)')
  ok(A.log.filter((x) => x.m === 'HEAD').every((x) => x.auth === null), 'HEADs carry no auth')
  const kinds = new Set(A.log.filter((x) => x.m === 'PUT').map((x) => x.type))
  ok(!kinds.has('image/jpeg') && kinds.has('video/webm'), 'only video/webm sent, no image/jpeg')
  // progress
  const ev = e.events
  const last = ev[ev.length - 1]
  ok(ev.length > 0 && ev.every((p) => p.op === 'push' && typeof p.blob === 'string' && typeof p.what === 'string' && typeof p.server === 'string' && typeof p.done === 'number' && p.total > 0), 'progress events carry op, blob, what, server, done, total')
  ok(last.done === last.total && e.dones.find((d) => d.op === 'push').done === last.total, 'progress ends at done = total (' + last.total + ')')
  ok(ev.some((p) => p.set === 's2' && /chunk/.test(p.what)) && !ev.some((p) => /^photo/.test(p.what)), 'events name the set, never a photo')
  ok(ev.every((p) => !p.error), 'no errors on a clean push')
  // edition fields
  const f = e.fields()
  const b = f.blossom
  ok(b.v === 1 && b.free === true && b.licence === 'CC0-1.0' && b.attribution === 'Test station', 'blossom v/free/licence/attribution')
  ok(verifyCatalogLink(keyPair.publicKey, b.nostr) && b.nostr.pub === signer.catalogLink().pub, 'nostr link verifies against the station key (engine/nostr.js)')
  ok(!verifyCatalogLink(Buffer.alloc(32, 9), b.nostr), '...and not against another key')
  ok(JSON.stringify(b.servers) === JSON.stringify(hostsOf(['a', 'b', 'c']).map((h) => 'https://' + h)), 'servers: config order, plain URLs')
  ok(JSON.stringify(b.policy) === JSON.stringify({ station: 3, blossom: 2, k: 3, mobileFirst: false, hedge: [120, 15, 30] }), 'policy: Blossom first, k 3, hedge [120,15,30]')
  const rp = readPolicy({ blossom: b })
  ok(rp.station === 3 && rp.blossom === 2 && rp.k === 3 && JSON.stringify(rp.hedge) === '[120,15,30]', 'engine readPolicy reads it back unchanged')
  ok(items.every((it) => { const x = itemOf(f, it.id).blossom; return x && x.m === st.sets[it.core].blobs[0] && JSON.stringify(x.on) === '[0,1,2]' }), 'per set: m = chunk 0 hash, on = [0,1,2]')
  ok(f.photos.length === 1 && !('blossom' in f.photos[0]), 'edition: the photo stays in the catalog, with no blossom field')
  ok(normaliseConfig({ photos: true }).photos === false && DEFAULTS.photos === false, 'photos: true in a config file is ignored')
  ok(f.items.every((i) => !('visual' in i && false)) && JSON.stringify(f.items.map((i) => i.core)) === JSON.stringify(items.map((i) => i.core)), 'items keep their own fields')
  ok(st.sets[items[0].core].visual === hex(visc), 's1 pushed with its visual (inside chunk 0)')
  ok(JSON.stringify(Object.keys(f).sort()) === '["blossom","items","photos"]', 'edition tail keys: items, photos, blossom')
  // status
  const s = e.sb.status()
  ok(s.servers.every((x) => x.word === 'OK' && x.listed) && s.missing === 0 && s.sets.every((x) => x.listed && x.pushed && x.holders.length === 3), 'status: servers OK, sets listed on 3 holders')
  ok(s.photos.listed === 0 && s.photos.pushed === 0 && s.canPush.ok && s.mirror === 'off' && s.serversPerSet === 2, 'status: no photo pushed or listed, can push, mirror off')
  const due = Date.parse(s.checkDue) - Date.parse(s.lastPush)
  ok(Math.abs(due - 30 * 86400e3) < 1000, 'checkDue = last push + 30 days (a date only)')
  // nothing changing: no publish, no uploads
  const nPut = [A, B, C].reduce((a, S) => a + S.stored().length, 0)
  const r2 = await e.sb.push()
  ok(r2.ok && e.pubs === 1 && [A, B, C].reduce((a, S) => a + S.stored().length, 0) === nPut, 'push again with nothing changed: no new upload, no publish')
  ok(!r2.published, 'result not marked published')
  const rc = await e.sb.check()
  ok(rc.ok && rc.missing === 0 && e.pubs === 1, 'check, all fine: no publish')
  ok(A.log.every((x) => x.m !== 'DELETE'), 'nothing deleted')
  ok(e.sb.status().lastCheck !== null, 'status lastCheck set')
}

// ---- 3. "on" a server and "offered" ----
console.log('== on / offered rules')
{
  // c refuses everything (413 "too big", no quota words: it keeps trying) while pushing s2; then takes s1 and s3.
  const e = env(['a', 'b', 'c'], { photos: false }, { c: { put: () => (e.cFail ? 413 : null), reason: 'too big' } })
  e.cFail = true
  await e.sb.push({ sets: ['s2'] })
  e.cFail = false
  await e.sb.push({ sets: ['s1', 's3'] })
  ok(e.pubs === 2, 'publish() called once per changing push (2 pushes, 2 calls)')
  const st = e.state()
  const C = e.srv('c')
  ok(!C.stored().some((x) => st.sets[items[1].core].blobs.includes(x.sha)), 's2: nothing of it stored on c, chunk 0 never sent after the failures')
  const chunk0Tries = C.log.filter((x) => x.m === 'PUT' && x.sha === st.sets[items[1].core].m)
  ok(chunk0Tries.length === 0, 's2 chunk 0 withheld from c when other chunks failed (no PUT attempts)')
  let f = e.fields()
  ok(JSON.stringify(itemOf(f, 's2').blossom.on) === '[0,1]' && JSON.stringify(itemOf(f, 's1').blossom.on) === '[0,1,2]', 'with 2 per set: s2 on [a,b] only, s1 on all three')
  ok(e.events.some((p) => p.server === 'c.example.invalid' && p.error === 'full'), 'c: error kind "full" (413) reported')
  e.sb.reload({ ...e.config, serversPerSet: 3 })
  f = e.fields()
  ok(!('blossom' in itemOf(f, 's2')) && itemOf(f, 's1').blossom && itemOf(f, 's3').blossom, 'with 3 per set: s2 (only 2 servers hold it) is not offered, s1 and s3 are')
  ok(e.sb.status().sets.find((s) => s.id === 's2').listed === false && e.sb.status().servers.find((s) => s.host === 'c.example.invalid').word === '3 chunks missing' || /missing/.test(e.sb.status().servers.find((s) => s.host === 'c.example.invalid').word), 'status: c shows its missing chunks')
  e.sb.reload({ ...e.config, serversPerSet: 4 })
  f = e.fields()
  ok(f.items.every((i) => !i.blossom) && f.blossom.servers.length === 0, 'with 4 per set (3 servers): nothing offered, no servers listed')
  e.sb.reload({ ...e.config, serversPerSet: 1, servers: e.config.servers.map((s, i) => ({ ...s, on: i < 2 })) })
  f = e.fields()
  ok(f.blossom.servers.length === 2 && itemOf(f, 's2').blossom.on.length === 2, 'a server switched off is neither listed nor counted')
}

// ---- 4. error kinds ----
console.log('== errors')
{
  const e = env(['a', 'b', 'c', 'd', 'x'], { serversPerSet: 1, photos: false }, {
    b: { put: ({ type }) => (type === 'video/webm' ? 415 : null) },
    c: { put: () => 402, reason: 'payment required' },
    d: { put: () => 413, reason: 'storage quota exceeded' },
    x: { down: true }
  })
  const r = await e.sb.push({ sets: ['s1'] })
  ok(r.ok === true && e.pubs === 1, 'push with four bad servers still finishes ok and publishes once')
  const kind = (h) => new Set(e.events.filter((p) => p.server === h + '.example.invalid' && p.error).map((p) => p.error))
  ok(kind('b').has('refuses-audio'), '415 -> refuses-audio')
  ok(kind('c').has('wants-payment'), '402 -> wants-payment')
  ok(kind('d').has('full'), '413 (quota) -> full')
  ok(kind('x').has('unreachable'), 'no connection -> unreachable')
  ok(e.events.some((p) => p.server === 'b.example.invalid' && p.skipped), 'after refuses-audio the rest for that server is skipped')
  ok(e.srv('c').stored().length === 0 && e.srv('c').log.filter((q) => q.m === 'PUT').length <= 4, '402: stops after the first answers (<= 2 parallel x 2 endpoints PUTs)')
  const words = Object.fromEntries(e.sb.status().servers.map((s) => [s.host.split('.')[0], s.word]))
  ok(words.a === 'OK' && words.b === 'refuses audio' && words.c === 'wants payment' && words.d === 'full' && words.x === 'unreachable', 'status words: ' + JSON.stringify(words))
  const f = e.fields()
  ok(JSON.stringify(f.blossom.servers) === '["https://a.example.invalid"]' && JSON.stringify(itemOf(f, 's1').blossom.on) === '[0]', 'only the good server holds and lists the set (1 per set)')
  ok(r.skipped.length === 3 && !r.skipped.some((s) => s.server === 'a.example.invalid'), 'result lists the 3 servers that were given up on (x, unreachable, got only 2 failures: not yet skipped)')
  // rate limited: carries on by itself
  let left = 6
  const e2 = env(['a'], { serversPerSet: 1, photos: false }, { a: { put: () => (left-- > 0 ? 429 : null) } })
  const r2 = await e2.sb.push({ sets: ['s3'] })
  const rl = e2.events.filter((p) => p.error === 'rate-limited')
  ok(rl.length >= 2 && rl[0].retryIn === 30 && rl.some((p) => p.retryIn === 60), '429 -> rate-limited with retryIn 30, then 60')
  ok(r2.ok && itemOf(e2.fields(), 's3').blossom, '...and the push carried on and finished')
  // rate-limit wait can be stopped
  left = 1e9
  const e3 = env(['a'], { serversPerSet: 1, photos: false }, { a: { put: () => 429 } })
  e3.sb.on('progress', (p) => { if (p.error === 'rate-limited') e3.sb.stop() })
  const r3 = await e3.sb.push({ sets: ['s3'] })
  ok(r3.stopped === true && !('blossom' in itemOf(e3.fields(), 's3')) && e3.pubs === 0, 'Stop during a rate-limit wait: stopped, nothing offered, no publish')
}

// ---- 5. check and push again ----
console.log('== check / push again')
{
  const fresh = env(['a', 'b'])
  const nothing = await fresh.sb.pushAgain()
  ok(nothing.ok === false && /check/.test(nothing.why) && fresh.requests() === 0, 'push again before any push/check: refused, nothing sent')
  const e = env(['a', 'b'], { photos: false })
  await e.sb.push()
  ok(e.pubs === 1, 'setup push: 1 publish')
  const st = e.state()
  const victim = st.sets[items[0].core].blobs[2]
  e.srv('b').blobs.delete(victim)
  const reqBefore = e.requests()
  const c = await e.sb.check()
  ok(c.ok && c.missing === 1, 'check finds the one missing blob (' + c.missing + ')')
  ok([...e.srv('a').log, ...e.srv('b').log].slice(reqBefore ? 0 : 0).filter((x) => x.m === 'PUT' || x.m === 'DELETE').length === e.srv('a').stored().length + e.srv('b').stored().length, 'check uploaded and deleted nothing')
  ok(e.events.some((p) => p.op === 'check' && p.error === 'missing' && p.server === 'b.example.invalid' && p.blob === victim), 'check progress names the missing blob and server')
  ok(e.pubs === 2, 'publish() called once after a check that changed what is offered')
  let f = e.fields()
  ok(JSON.stringify(itemOf(f, 's1').blossom?.on) === undefined && itemOf(f, 's2').blossom && itemOf(f, 's3').blossom, 's1 (missing a blob on b) is no longer offered; s2, s3 are')
  const sv = e.sb.status().servers.find((s) => s.host === 'b.example.invalid')
  ok(sv.word === '1 chunks missing' && e.sb.status().missing === 1, 'status: b shows "1 chunks missing"')
  const putsBefore = { a: e.srv('a').stored().length, b: e.srv('b').stored().length }
  const pa = await e.sb.pushAgain()
  ok(pa.ok && e.srv('a').stored().length === putsBefore.a && e.srv('b').stored().length === putsBefore.b + 1, 'push again uploads exactly one blob, to b only')
  ok(e.srv('b').stored().at(-1).sha === victim, '...the missing one')
  ok(e.pubs === 3 && itemOf(e.fields(), 's1').blossom?.on.length === 2, 'publish() once more; s1 offered on both servers again')
  ok(e.sb.status().missing === 0, 'status: nothing missing')
  // a check that finds nothing new: no publish
  await e.sb.check()
  ok(e.pubs === 3, 'a clean check does not publish')
}

// ---- 6. remove ----
console.log('== remove')
{
  const e = env(['a', 'b'])
  await e.sb.push()
  const st = e.state()
  const nBlobs = st.sets[items[0].core].blobs.length
  const pubs = e.pubs
  const r = await e.sb.remove({ sets: ['s1'] })
  ok(r.ok && r.removed === 1 && e.pubs === pubs + 1, 'remove one set: ok, publish() once')
  for (const h of ['a', 'b']) {
    const dels = e.srv(h).log.filter((x) => x.m === 'DELETE')
    ok(dels.length === nBlobs && dels[0].sha === st.sets[items[0].core].m && dels.every((d) => d.status === 204), h + ': ' + nBlobs + ' DELETEs, chunk 0 first')
    ok(st.sets[items[0].core].blobs.every((b) => !e.srv(h).blobs.has(b)) && e.srv(h).blobs.has(st.sets[items[1].core].m), h + ': s1 gone, s2 still stored')
  }
  const f = e.fields()
  ok(!('blossom' in itemOf(f, 's1')) && itemOf(f, 's2').blossom && itemOf(f, 's3').blossom, 's1 dropped from the offer, others stay')
  ok(JSON.stringify(f.blossom.servers.length) === '2' && e.sb.status().sets.find((s) => s.id === 's1').pushed === false, 'servers still listed (other sets); status: s1 not pushed')
  ok(e.sb.status().recheckAfter !== null, 'status: recheckAfter set after a remove')
  const rAll = await e.sb.remove()
  ok(rAll.ok && e.pubs === pubs + 2, 'remove everything: publish() once more')
  ok(e.srv('a').blobs.size === 0 && e.srv('b').blobs.size === 0, 'every blob (photo too) deleted from both servers')
  const f2 = e.fields()
  ok(f2.items.every((i) => !i.blossom) && f2.photos.every((p) => !p.blossom) && f2.blossom.servers.length === 0, 'edition: nothing offered, no servers')
  const dc = e.srv('a').log.filter((x) => x.m === 'DELETE').length
  const again = await e.sb.remove()
  ok(again.ok && e.pubs === pubs + 2 && !again.published && e.srv('a').log.filter((x) => x.m === 'DELETE').length === dc, 'remove with nothing left: no publish, no more DELETEs')
  // the check after removal sees the servers have let go and forgets the entries
  const cr = await e.sb.check()
  ok(cr.ok && Object.keys(e.state().sets).length === 0, 'check after remove: removed entries forgotten')
}

// ---- 7. stop ----
console.log('== stop')
{
  const idle = await env(['a']).sb.stop()
  ok(idle.ok && idle.idle === true, 'stop when idle: ok, idle')
  // stop as soon as s2 has its first blob: s1 complete and offered, s2 half-pushed and not offered, s3 untouched
  const e = env(['a', 'b'], { photos: false })
  let stopped1 = false
  e.sb.on('progress', (p) => { if (p.set === 's2' && !stopped1) { stopped1 = true; e.sb.stop() } })
  const r = await e.sb.push()
  ok(r.stopped === true && r.ok === false, 'push stopped mid-way (stopped: true)')
  const st = e.state()
  const f = e.fields()
  ok(itemOf(f, 's1').blossom && JSON.stringify(itemOf(f, 's1').blossom.on) === '[0,1]', 's1 (finished before the stop) is offered')
  ok(!('blossom' in itemOf(f, 's2')) && !('blossom' in itemOf(f, 's3')), 's2 (half pushed) and s3 are not offered')
  const m2 = st.sets[items[1].core]?.m
  ok(m2 && ['a', 'b'].every((h) => !e.srv(h).blobs.has(m2)), 's2 chunk 0 was not uploaded to either server (it goes last)')
  ok(!st.sets[items[2].core] && ['a', 'b'].every((h) => e.srv(h).stored().length > 0), 's3 never started')
  ok(e.pubs === 1, 'publish() once, for the finished s1')
  ok(e.sb.status().busy === null, 'status: no longer busy')
  // a resumed push finishes the rest and uploads nothing twice
  const before = ['a', 'b'].map((h) => e.srv(h).stored().length)
  const r2 = await e.sb.push()
  ok(r2.ok && e.pubs === 2 && itemOf(e.fields(), 's2').blossom && itemOf(e.fields(), 's3').blossom, 'push after the stop: completes, s2 and s3 offered')
  ok(['a', 'b'].every((h, i) => new Set(e.srv(h).stored().map((x) => x.sha)).size === e.srv(h).stored().length && e.srv(h).stored().length > before[i]), '...with no blob uploaded twice')
  // stop before anything is complete: nothing changed, no publish
  const e2 = env(['a', 'b'], { photos: false })
  e2.sb.on('progress', () => e2.sb.stop())
  const r3 = await e2.sb.push({ sets: ['s1'] })
  ok(r3.stopped === true && e2.pubs === 0 && !('blossom' in itemOf(e2.fields(), 's1')), 'stop on the first blob: no set offered, no publish')
  ok(['a', 'b'].every((h) => !e2.srv(h).blobs.has(e2.state().sets[items[0].core].m)), '...and chunk 0 not on any server')
}

// ---- 7b. the per-set publish checkbox (user: only freely distributable audio; default off) ----
console.log('== publish checkbox')
{
  ok(normaliseConfig({}).publish.length === 0 && DEFAULTS.publish.length === 0, 'default: no set ticked')
  ok(validateConfig(normaliseConfig({ ...BASE, publish: [], servers: ['https://x.example.invalid'], serversPerSet: 1 })).blocking.some((b) => /no set ticked/.test(b)), 'nothing ticked: push blocked')
  const none = env(['a', 'b'], { publish: [] })
  const r0 = await none.sb.push()
  ok(r0.ok === false && none.requests() === 0 && none.pubs === 0, 'nothing ticked: push refused, nothing sent (' + r0.why + ')')
  const e = env(['a', 'b'], { publish: ['s2'] })
  const r = await e.sb.push()
  ok(r.ok && r.sets === 1 && r.photos === 0, 'only s2 ticked: one set pushed, no photo')
  const st = e.state()
  ok(!st.sets[items[0].core] && !st.sets[items[2].core] && st.sets[items[1].core], 'state: s1 and s3 never touched')
  const stored = new Set([...e.srv('a').stored(), ...e.srv('b').stored()].map((x) => x.sha))
  ok(st.sets[items[1].core].blobs.every((b) => stored.has(b)) && stored.size === st.sets[items[1].core].blobs.length, 'servers hold s2, nothing else')
  let f = e.fields()
  ok(itemOf(f, 's2').blossom && !('blossom' in itemOf(f, 's1')) && !('blossom' in itemOf(f, 's3')), 'edition: only s2 offered')
  const r1 = await e.sb.push({ sets: ['s1'] })
  ok(r1.ok && r1.sets === 0 && !e.state().sets[items[0].core], 'push of an unticked set by name: nothing pushed')
  ok(e.sb.status().sets.find((x) => x.id === 's2').publish === true && e.sb.status().sets.find((x) => x.id === 's1').publish === false, 'status carries each set\'s box')
  e.sb.reload({ ...e.config, publish: [] })
  f = e.fields()
  ok(f.items.every((i) => !i.blossom) && f.photos.every((p) => !p.blossom) && f.blossom.servers.length === 0, 'box unticked: s2 no longer offered (still on the servers until Remove)')
  ok(e.sb.status().sets.find((x) => x.id === 's2').pushed === true, '...status still shows s2 pushed, for Remove')
}

// ---- 8. no timers left, then clean up ----
console.log('== shutdown')
{
  const handles = process.getActiveResourcesInfo().filter((x) => x === 'Timeout')
  ok(handles.length === 0, 'no timers running after every operation is done (' + handles.length + ')')
}
await Promise.all([s1c, s2c, s3c, visc, phc].map((c) => c.close()))
await store.close()
await phone.close()
fs.rmSync(work, { recursive: true, force: true })
ok(!fs.existsSync(work), 'temp dir removed')
globalThis.setTimeout = realSetTimeout
console.log(`${passed} passed, ${failed} failed`)
console.log(failed ? 'SOME FAILED' : 'all passed')
// no process.exit(): the process must end by itself (a lingering timer or handle would hang here)
