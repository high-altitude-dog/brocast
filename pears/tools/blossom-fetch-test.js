// Offline test of engine/blossom-fetch.js (the phone's Blossom fallback). No network: an in-memory fake server at *.example.invalid;
// corestores in a temp dir removed at the end. A synthetic set is published as WebM chunks the way the station does, then a phone core
// with no peer fills from the fake servers, chunk by chunk, and must end with the station's exact tree.
// Covers: offerOf / serverUrls / blossomInfo from the edition; listener settings win (privacy, Blossom off, allowance); not before the
// hedge or cold-start rule; thinning; chunk 0 first, then the needed chunk; every block checked (wrong bytes from a server refused and
// that server backed off; a chunk 0 that matches the catalog hash but not the core refused); the visual in chunk 0; status fields.
// Usage: node tools/blossom-fetch-test.js
import fs from 'fs'
import os from 'os'
import path from 'path'
import crypto from 'crypto'
import Corestore from 'corestore'
import { publishCoreWebm, bundleCore } from '../engine/blobs.js'
import { BlossomFetcher, offerOf, serverUrls, blossomInfo } from '../engine/blossom-fetch.js'

let passed = 0; let failed = 0
const ok = (c, w) => { console.log((c ? 'PASS ' : 'FAIL ') + w); if (c) passed++; else { failed++; process.exitCode = 1 } }
const work = fs.mkdtempSync(path.join(os.tmpdir(), 'blossomfetchtest-'))
const station = new Corestore(path.join(work, 'station'))
const phone = new Corestore(path.join(work, 'phone'))

const BS = 4
const prng = (seed) => { let h = crypto.createHash('sha256').update(seed).digest(); let at = 32; return (n) => { const out = Buffer.alloc(n); for (let i = 0; i < n; i++) { if (at === 32) { h = crypto.createHash('sha256').update(h).digest(); at = 0 } out[i] = h[at++] } return out } }
const rnd = prng('blossom-fetch-test')
const makeBlock = () => { const parts = []; for (let p = 0; p < 50 * BS; p++) { const n = 20 + rnd(1)[0] % 40; const l = Buffer.alloc(2); l.writeUInt16LE(n); parts.push(l, rnd(n)) } return Buffer.concat(parts) }
const set = station.get({ name: 'set/1' }); await set.ready(); await set.append(Array.from({ length: 60 }, makeBlock))
const vis = station.get({ name: 'vis/1' }); await vis.ready(); await vis.append([rnd(5000), rnd(3000)])
const pub = await publishCoreWebm(set, BS, { min: 8, max: 16, extras: [{ name: 'v', data: await bundleCore(vis) }] })
const blobs = new Map(pub.chunks.map((c) => [c.hash.toString('hex'), c.bytes]))
ok(pub.chunks.length >= 4, 'set published as ' + pub.chunks.length + ' chunks')

// ---- fake servers: GET by hash; opts.evil serves wrong bytes, opts.down throws ----
const reqs = []
function serverFetch (url, o = {}) {
  const u = new URL(url)
  reqs.push({ host: u.hostname, method: o.method || 'GET', path: u.pathname, ua: o.headers?.['User-Agent'], auth: o.headers?.Authorization })
  if (u.protocol !== 'https:') throw new Error('not https')
  if (u.hostname === 'down.example.invalid') return Promise.reject(new TypeError('fetch failed'))
  const b = blobs.get(u.pathname.slice(1))
  const body = !b ? null : u.hostname === 'evil.example.invalid' ? Buffer.concat([b.subarray(0, 100), Buffer.alloc(1, b[100] ^ 1), b.subarray(101)]) : b
  const h = new Map(body ? [['content-length', String(body.length)]] : [])
  return Promise.resolve({ ok: !!body, status: body ? 200 : 404, headers: { get: (k) => h.get(k.toLowerCase()) ?? null }, arrayBuffer: async () => body.buffer.slice(body.byteOffset, body.byteOffset + body.length), text: async () => '' })
}

const m = pub.first.toString('hex')
const edition = (servers, on = [0, 1], extra = {}) => ({
  edition: 2, block_seconds: BS,
  items: [{ id: 's1', core: set.key.toString('hex'), blocks: 60, blossom: { m, on } }, { id: 's2', core: 'ab'.repeat(32) }],
  blossom: { v: 1, free: true, licence: 'CC-BY-4.0', attribution: 'Test', servers, policy: { station: 3, blossom: 2, k: 3, hedge: [120, 15, 30] }, ...extra }
})

// ---- 1. reading the edition ----
console.log('== edition')
{
  const ed = edition(['https://a.example.invalid/', 'http://plain.example.invalid', { u: 'https://b.example.invalid', w: 2 }], [0, 1, 2, 7])
  ok(JSON.stringify(serverUrls(ed)) === JSON.stringify(['https://a.example.invalid', null, 'https://b.example.invalid']), 'serverUrls: plain and profile entries, http dropped')
  const o = offerOf(ed, ed.items[0])
  ok(o && o.m === m && JSON.stringify(o.servers) === JSON.stringify(['https://a.example.invalid', 'https://b.example.invalid']), 'offer: servers ∩ on, bad index and http ignored')
  ok(offerOf(ed, ed.items[1]) === null, 'a set without blossom: no offer')
  ok(offerOf({ ...ed, blossom: { ...ed.blossom, free: false } }, ed.items[0]) === null, 'not marked free: no offer')
  ok(offerOf(ed, { blossom: { m: 'zz', on: [0] } }) === null, 'malformed m: no offer')
  const info = blossomInfo(ed)
  ok(info.free && info.licence === 'CC-BY-4.0' && info.attribution === 'Test' && JSON.stringify(info.servers) === '["a.example.invalid","b.example.invalid"]' && info.offered === 1, 'station page info: licence, attribution, hosts, 1 set offered')
  ok(blossomInfo({ items: [] }).free === false, 'no blossom field: not used')
}

const newFetcher = (o = {}) => { let t = 1e6; const f = new BlossomFetcher({ fetch: serverFetch, phoneKey: Buffer.alloc(32, 7), now: () => t, rnd: () => 0, ...o }); f.tick = (ms) => { t += ms }; return f }
const phoneCore = async (store) => { const c = store.get({ key: set.key }); await c.ready(); return c }
const visCore = async (store) => { const c = store.get({ key: vis.key }); await c.ready(); return c }

// ---- 2. when it may fetch ----
console.log('== rules')
{
  const f = newFetcher()
  f.edition(edition(['https://a.example.invalid', 'https://b.example.invalid']))
  const core = await phoneCore(phone)
  const cand = (o = {}) => [{ id: 's1', item: f.ed.items[0], core, need: 0, secondsAhead: 30, stalledS: 20, ...o }]
  f.phone({ privacy: true })
  ok((await f.round(cand(), { peers: 0, noPeerS: 999, N: 1 })).why === 'privacy' && reqs.length === 0, 'Privacy mode: no request at all')
  ok(f.status().enabled === false && f.status().why === 'privacy', 'status says off for privacy')
  f.phone({ privacy: false, blossomOff: true })
  ok((await f.round(cand(), { peers: 0, noPeerS: 999 })).why === 'off' && reqs.length === 0, '"Use Blossom servers" off: no request')
  f.phone({ blossomOff: false, meteredLeftBytes: 1000 })
  ok((await f.round(cand(), { peers: 0, noPeerS: 999 })).why === 'allowance' && reqs.length === 0, 'mobile allowance nearly used: no request')
  f.phone({ meteredLeftBytes: null })
  ok((await f.round(cand({ secondsAhead: 300 }), { peers: 3, noPeerS: 0, N: 1 })).go === false && reqs.length === 0, 'block needed in 300 s (> 120): peers may still bring it')
  ok((await f.round(cand({ stalledS: 5 }), { peers: 3, noPeerS: 0, N: 1 })).go === false && reqs.length === 0, 'stalled only 5 s (< 15 s -30%): wait')
  ok((await f.round(cand({ secondsAhead: null, stalledS: 0 }), { peers: 0, noPeerS: 10, N: 1 })).go === false && reqs.length === 0, 'no peer for 10 s (< 30 s cold start): wait')
  const thin = newFetcher({ rnd: () => 0.5 })
  thin.edition(f.ed)
  ok((await thin.round(cand(), { peers: 3, noPeerS: 0, N: 100 })).why === 'thinned' && reqs.length === 0, 'N = 100, k = 3: thinned this round')
  ok((await f.round(cand({ item: f.ed.items[1] }), { peers: 0, noPeerS: 999 })).why === 'set not on Blossom', 'a set not offered: skipped')
}

// ---- 3. fetching: chunk 0 first, then the needed chunk, whole set to the station's tree ----
console.log('== fetch')
{
  const f = newFetcher()
  f.edition(edition(['https://a.example.invalid', 'https://b.example.invalid']))
  const core = await phoneCore(phone)
  const vc = await visCore(phone)
  const n0 = reqs.length
  const r0 = await f.round([{ id: 's1', item: f.ed.items[0], core, need: 40, secondsAhead: 0, stalledS: 20, vis: vc }], { peers: 2, noPeerS: 0, N: 1 })
  ok(r0.go && r0.k === 0 && r0.reason === 'hedge' && r0.from === 0 && r0.count === pub.counts[0] && r0.applied === pub.counts[0], 'hedge: chunk 0 first (' + r0.count + ' blocks)')
  ok(r0.visual === true && vc.length === vis.length && (await vc.treeHash()).equals(await vis.treeHash()), 'the visual in chunk 0 went into its core (station tree)')
  const rq = reqs.slice(n0)
  ok(rq.length === 1 && rq[0].method === 'GET' && rq[0].path === '/' + m && rq[0].ua === 'Brocast' && !rq[0].auth, 'one GET /<m>, User-Agent Brocast, no auth')
  const r1 = await f.round([{ id: 's1', item: f.ed.items[0], core, need: 40, secondsAhead: 0, stalledS: 20 }], { peers: 2, noPeerS: 0, N: 1 })
  ok(r1.go && r1.from <= 40 && 40 < r1.from + r1.count, 'then the chunk holding block 40 (chunk ' + r1.k + ')')
  for (let i = 0; i < 60; i++) {
    if (await core.has(i)) continue
    const r = await f.round([{ id: 's1', item: f.ed.items[0], core, need: i, secondsAhead: null, stalledS: 0 }], { peers: 0, noPeerS: 60, N: 500 })
    if (!r.go) { ok(false, 'cold start fetch of block ' + i + ': ' + r.why); break }
  }
  let all = true; for (let i = 0; i < 60; i++) if (!(await core.has(i))) all = false
  ok(all && (await core.treeHash()).equals(await set.treeHash()), 'cold start (no peer, N = 500 ignored): every block in, tree = station')
  let same = true; for (let i = 0; i < 60; i++) if (!(await core.get(i, { wait: false })).equals(await set.get(i))) same = false
  ok(same, 'every block byte-identical')
  const st = f.status()
  ok(st.blocks === 60 && st.fetches === pub.chunks.length && st.bytes === pub.chunks.reduce((a, c) => a + c.bytes.length, 0), 'status: 60 blocks, ' + st.fetches + ' fetches, ' + st.bytes + ' bytes')
  ok(st.last && /example\.invalid$/.test(st.last.host) && st.active === null && st.enabled, 'status: last host, nothing active')
}

// ---- 4. bad servers ----
console.log('== bad servers')
{
  const p2 = new Corestore(path.join(work, 'phone2'))
  const f = newFetcher()
  f.edition(edition(['https://evil.example.invalid', 'https://down.example.invalid']))
  const core = await phoneCore(p2)
  const c = [{ id: 's1', item: f.ed.items[0], core, need: 0, secondsAhead: 0, stalledS: 60 }]
  const r = await f.round(c, { peers: 1, noPeerS: 0, N: 1 })
  ok(!r.go && /fetch failed/.test(r.why) && core.contiguousLength === 0, 'wrong bytes and a dead server: nothing applied (' + r.why + ')')
  ok(!f.health.usable('https://evil.example.invalid') && !f.health.usable('https://down.example.invalid'), 'both servers backed off')
  const n = reqs.length
  ok((await f.round(c, { peers: 1, noPeerS: 0, N: 1 })).why === 'servers backing off' && reqs.length === n, 'next round: no request while backing off')
  f.tick(3600e3 + 1)
  ok(f.health.usable('https://down.example.invalid'), 'back-off ends')
  // a chunk 0 whose hash is the catalog's but whose content is for another core: Hypercore refuses it, and the set is not asked again
  const other = station.get({ name: 'set/other' }); await other.ready(); await other.append(Array.from({ length: 20 }, makeBlock))
  const pubo = await publishCoreWebm(other, BS, { min: 8, max: 16 })
  for (const ch of pubo.chunks) blobs.set(ch.hash.toString('hex'), ch.bytes)
  const f2 = newFetcher()
  const ed = edition(['https://a.example.invalid', 'https://b.example.invalid'])
  ed.items[0].blossom.m = pubo.first.toString('hex')
  f2.edition(ed)
  const r2 = await f2.round([{ id: 's1', item: ed.items[0], core, need: 0, secondsAhead: 0, stalledS: 60 }], { peers: 1, noPeerS: 0, N: 1 })
  ok(!r2.go && /refused/.test(r2.why) && core.contiguousLength === 0, 'a chunk for another core: refused by Hypercore (' + r2.why + ')')
  const n2 = reqs.length
  ok((await f2.round([{ id: 's1', item: ed.items[0], core, need: 0, secondsAhead: 0, stalledS: 60 }], { peers: 1, noPeerS: 0, N: 1 })).why === 'set refused before' && reqs.length === n2, '...and not asked for again')
  ok(reqs.every((q) => q.method === 'GET' && !q.auth && q.host.endsWith('.example.invalid')), 'only no-auth GETs, only to *.example.invalid')
  await p2.close()
}

await station.close()
await phone.close()
fs.rmSync(work, { recursive: true, force: true })
ok(!fs.existsSync(work), 'temp dir removed')
console.log(`${passed} passed, ${failed} failed`)
console.log(failed ? 'SOME FAILED' : 'all passed')
