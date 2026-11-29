// Laptop test of engine/nostr.js, blobs.js and blossom.js (the Blossom port), fully offline: no network, no servers, no sound.
// Keys against the public vectors (blossom-research.md §1.2a); a synthetic set → WebM chunks → a fresh core with no peer, in reverse
// order, giving the station's exact tree; doctored and foreign chunks refused; a visual bundle in chunk 0 and a photo with its catalog
// proof; the upload/fetch logic against an in-memory fake server (BUD-13 → BUD-02 fallback, base64 retry, timeout then HEAD, "already
// got that file", HEAD retries); readPolicy bounds and mayFetch.
// Usage: node tools/blossom-test.js
// Optional: BLOSSOM_SPIKE=<path to blossom-spike/spike> also checks the output is byte-identical to the spike's (lib/webmchunks.js, lib/nostr.js).
import fs from 'fs'
import os from 'os'
import path from 'path'
import crypto from 'crypto'
import { pathToFileURL } from 'url'
import Corestore from 'corestore'
import { base64, base64urlnopad } from '@scure/base'
import { deriveNostrSecret, stationSigner, verifyCatalogLink, authToken, authHeader, serverList, checkServerList, verifyEvent, npubOf, hostOf } from '../engine/nostr.js'
import { publishCoreWebm, openFirst, applyWebmChunk, readWebm, blocksOf, chunkOf, chunkPlan, levelsToRoot, bundleCore, applyBundle, photoProof, applyPhoto, MIN_BLOCKS, MAX_BLOCKS } from '../engine/blobs.js'
import { getBlob, headBlob, fetchBlob, serverOrder, ServerHealth, preflight, upload, remove, readPolicy, mayFetch, DEFAULT_POLICY, UA } from '../engine/blossom.js'

const ok = (c, w) => { console.log((c ? 'PASS ' : 'FAIL ') + w); if (!c) process.exitCode = 1 }
const sha = (b) => crypto.createHash('sha256').update(b).digest('hex')
const work = fs.mkdtempSync(path.join(os.tmpdir(), 'blossomtest-'))
const spike = process.env.BLOSSOM_SPIKE ? path.resolve(process.env.BLOSSOM_SPIKE) : null

// ---- 1. keys (public vectors only; the seeds are the trivial test patterns all-zero and 0x01..0x20, never a real key) ----
const VECTORS = [
  { name: 'all-zero', seed: Buffer.alloc(32), edPub: '3b6a27bcceb6a42d62a3a8d02a6f0d73653215771de243a63ac048a18b59da29', pub: '0f818e7dc48cd54da195cea924e6ecb798c680fd32b3b5ab5d166248ad112847', npub: 'npub1p7qculwy3n25mgv4e65jfehvk7vvdq8ax2emt26aze3y3tg39prsrwtf24', ctr: 0 },
  { name: '01..20', seed: Buffer.from(Array.from({ length: 32 }, (_, i) => i + 1)), edPub: '79b5562e8fe654f94078b112e8a98ba7901f853ae695bed7e0e3910bad049664', pub: 'def5c7a60568777017b9c324d772cc26d1726514396b52dfff1393586b0b4a67', npub: 'npub1mm6u0fs9dpmhq9aecvjdwukvymghyeg589449hllzwf4s6ctffns7zuy3k', ctr: 0 }
]
const SERVER = 'https://blossom.example.invalid'
for (const v of VECTORS) {
  console.log('== keys, seed ' + v.name)
  ok(deriveNostrSecret(v.seed).ctr === v.ctr, 'ctr ' + v.ctr)
  const s = stationSigner(v.seed)
  ok(s.edPub.toString('hex') === v.edPub, 'ed25519 pub')
  ok(s.pub.toString('hex') === v.pub, 'nostr x-only pub = vector')
  ok(s.npub === v.npub && npubOf(s.pub) === v.npub, 'npub = vector')
  const link = s.catalogLink()
  ok(verifyCatalogLink(s.edPub, link), 'catalog link verifies')
  ok(!verifyCatalogLink(Buffer.alloc(32, 7), link), 'link refused for another station key')
  ok(!verifyCatalogLink(s.edPub, { ...link, pub: '11'.repeat(32) }), 'link refused with another npub')
  const tok = authToken(s, { t: 'upload', x: 'ab'.repeat(32), server: SERVER + '/' })
  const tag = (k) => tok.tags.find((t) => t[0] === k)?.[1]
  ok(tok.kind === 24242 && tag('t') === 'upload' && tag('x') === 'ab'.repeat(32), '24242 kind, t, x')
  ok(tag('server') === 'blossom.example.invalid', '24242 server is the domain')
  ok(Number(tag('expiration')) > Date.now() / 1000 && tok.created_at < Date.now() / 1000, '24242 expiration ahead, created_at behind')
  ok(verifyEvent(tok), '24242 signature verifies')
  ok(JSON.parse(Buffer.from(base64urlnopad.decode(authHeader(tok).slice(6))).toString()).id === tok.id, 'Authorization (base64url) decodes back')
  ok(JSON.parse(Buffer.from(base64.decode(authHeader(tok, 'std').slice(6))).toString()).id === tok.id, 'Authorization (standard base64) decodes back')
  ok(authHeader(tok, 'url').slice(6) === Buffer.from(JSON.stringify(tok)).toString('base64url'), 'base64url = Node\'s, no padding')
  ok(authHeader(tok, 'std').slice(6) === Buffer.from(JSON.stringify(tok)).toString('base64'), 'standard base64 = Node\'s, padded')
  let threw = false
  try { authToken(s, { t: 'delete' }) } catch { threw = true }
  ok(threw, 'delete token without x refused')
  const list = serverList(s, [SERVER], 1764288000)
  ok(verifyEvent(list), '10063 verifies')
  ok(JSON.stringify(checkServerList(s.edPub, link, list)) === JSON.stringify([SERVER]), '10063 accepted via the link')
  ok(checkServerList(s.edPub, { ...link, pub: '22'.repeat(32) }, list) === null, '10063 refused from another npub')
  const aux = Buffer.alloc(32)
  ok(s.sign({ kind: 1, created_at: 1, content: 'x' }, aux).sig === s.sign({ kind: 1, created_at: 1, content: 'x' }, aux).sig, 'fixed aux: same signature')
  ok(verifyEvent(s.sign({ kind: 1, content: 'x' })), 'random aux (libsodium) signs and verifies')
}
ok(hostOf('https://User@Blossom.Example.invalid:8443/x?y') === 'blossom.example.invalid', 'hostOf: userinfo, port, path, case')

// ---- 2. WebM chunks ----
// A synthetic set: 4 s blocks of 200 packets (u16le length + bytes), as engine/blocks.js makes them. Not real Opus; the framing is what counts.
const BS = 4
const prng = (seed) => { let h = crypto.createHash('sha256').update(seed).digest(); let at = 32; return (n) => { const out = Buffer.alloc(n); for (let i = 0; i < n; i++) { if (at === 32) { h = crypto.createHash('sha256').update(h).digest(); at = 0 } out[i] = h[at++] } return out } }
const rnd = prng('blossom-test')
const makeBlock = () => { const parts = []; for (let p = 0; p < 50 * BS; p++) { const n = 20 + rnd(1)[0] % 40; const l = Buffer.alloc(2); l.writeUInt16LE(n); parts.push(l, rnd(n)) } return Buffer.concat(parts) }
const blocks = Array.from({ length: 150 }, makeBlock) // 600 s
const station = new Corestore(path.join(work, 'station'))
const phone = new Corestore(path.join(work, 'phone'))
const other = new Corestore(path.join(work, 'other'))
let sp = null
if (spike) {
  try { sp = { webm: await import(pathToFileURL(path.join(spike, 'lib/webmchunks.js')).href), nostr: await import(pathToFileURL(path.join(spike, 'lib/nostr.js')).href) } } catch (e) { ok(false, 'BLOSSOM_SPIKE given but the spike would not load: ' + e.message) }
}
try {
  console.log('== WebM chunks')
  ok(levelsToRoot(0, 1) === 0 && levelsToRoot(5, 8) === 3 && levelsToRoot(8, 9) === 0 && levelsToRoot(3, 9) === 3, 'levelsToRoot')
  const plan = chunkPlan(150, Buffer.alloc(32, 1))
  ok(plan.reduce((a, n) => a + n, 0) === 150 && plan.every((n, i) => n >= MIN_BLOCKS && (n <= MAX_BLOCKS || i === plan.length - 1)), 'chunkPlan: sums to the set, 8..45 each (the tail may absorb a short end)')
  ok(JSON.stringify(chunkPlan(150, Buffer.alloc(32, 1))) === JSON.stringify(plan), 'chunkPlan deterministic')
  const set = station.get({ name: 'set/test' }); await set.ready()
  await set.append(blocks)
  const pub = await publishCoreWebm(set, BS)
  const offs = []; { let a = 0; for (const n of pub.counts) { offs.push(a); a += n } }
  ok(pub.counts.reduce((a, n) => a + n, 0) === blocks.length, 'chunk lengths add up to the set (' + pub.counts.join(', ') + ')')
  ok(pub.counts.every((n, i) => n >= MIN_BLOCKS && (n <= MAX_BLOCKS || i === pub.counts.length - 1)), 'every chunk 8..45 blocks')
  ok(new Set(pub.counts).size > 1, 'chunk lengths vary')
  const again = await publishCoreWebm(set, BS)
  ok(again.chunks.every((x, i) => x.hash.equals(pub.chunks[i].hash)), 'rebuilt: same hashes (deterministic)')
  ok(pub.chunks.every((x) => { const back = blocksOf(readWebm(x.bytes).packets, BS); return back.length === pub.counts[x.k] && back.every((b, i) => b.equals(blocks[offs[x.k] + i])) }), 'every chunk: packets back into the same blocks')
  ok(pub.chunks.every((x) => x.bytes.subarray(0, 4).equals(Buffer.from([0x1A, 0x45, 0xDF, 0xA3])) && x.bytes.includes(Buffer.from('webm'))), 'every chunk starts as EBML, DocType webm')
  const words = ['brocast', 'Lavf', 'Lavc', 'title', 'TITLE', 'DURATION', 'OggS']
  ok(pub.chunks.every((x) => words.every((w) => !x.bytes.includes(Buffer.from(w)))), 'no names, tags or encoder strings in any chunk')

  const map = openFirst(pub.chunks[0].bytes, pub.first.toString('hex'))
  let threw = false
  try { openFirst(pub.chunks[0].bytes, '00'.repeat(32)) } catch { threw = true }
  ok(threw, 'chunk 0 with the wrong catalog hash refused')
  ok([0, offs[1], offs[1] - 1, blocks.length - 1].map((i) => chunkOf(map, i)).join() === [0, 1, 0, pub.counts.length - 1].join(), 'chunkOf finds each block')
  const core = phone.get({ key: set.key }); await core.ready()
  let all = true
  for (const k of [...pub.chunks.keys()].reverse()) {
    const r = await applyWebmChunk(core, map, k, pub.chunks[k].bytes)
    if (!r.ok) { all = false; console.log('     chunk ' + k + ': ' + r.why) }
  }
  ok(all, 'every chunk applied with no peer, in reverse order')
  let same = true
  for (let i = 0; i < blocks.length; i++) if (!(await core.get(i, { wait: false }))?.equals(blocks[i])) { same = false; break }
  ok(same, 'every block equals the original')
  ok((await core.treeHash()).equals(await set.treeHash()), 'same tree hash as the station')
  const flipped = Buffer.from(pub.chunks[1].bytes); flipped[flipped.length - 50] ^= 1
  ok(!(await applyWebmChunk(core, map, 1, flipped)).ok, 'doctored chunk refused')
  const fake = station.get({ name: 'set/other' }); await fake.ready()
  await fake.append(blocks.map((b) => Buffer.from(b).fill(7, 10, 20)))
  const fp = await publishCoreWebm(fake, BS, { seed: await set.treeHash() }) // same plan, so only Hypercore can tell
  const c2 = other.get({ key: set.key }); await c2.ready()
  const fmap = { ...map, hashes: [...map.hashes] }; fmap.hashes[1] = fp.chunks[1].hash
  const rf = await applyWebmChunk(c2, fmap, 1, fp.chunks[1].bytes)
  ok(!rf.ok, 'another core\'s chunk refused by Hypercore (' + rf.why + ')')

  // ---- 3. a visual in chunk 0, a photo with its catalog proof ----
  console.log('== visual bundle and photo')
  const visBytes = rnd(300 * 1024 + 12345)
  const vis = station.get({ name: 'vis/test' }); await vis.ready()
  const vblocks = []; for (let i = 0; i < visBytes.length; i += 64 * 1024) vblocks.push(visBytes.subarray(i, i + 64 * 1024)) // engine/visuals.js block size
  await vis.append(vblocks)
  const jpeg = Buffer.concat([Buffer.from([0xFF, 0xD8, 0xFF, 0xE0]), rnd(20000), Buffer.from([0xFF, 0xD9])]) // a JPEG-shaped stand-in
  const photo = station.get({ name: 'photo/test' }); await photo.ready()
  await photo.append(jpeg)
  const bundle = await bundleCore(vis)
  ok((await bundleCore(vis)).equals(bundle), 'rebuilt bundle: same bytes')
  const pubv = await publishCoreWebm(set, BS, { extras: [{ name: 'v', data: bundle }] })
  const proof = await photoProof(photo)
  ok((await photoProof(photo)).equals(proof) && proof.length < 400, 'photo proof deterministic, ' + proof.length + ' B')
  const mapv = openFirst(pubv.chunks[0].bytes, pubv.first.toString('hex'))
  ok(mapv.extras.v?.equals(bundle), 'chunk 0 carries the visual attachment')
  const pv = phone.get({ key: vis.key }); await pv.ready()
  const rv = await applyBundle(pv, mapv.extras.v)
  ok(rv.ok, 'visual into its core with no peer (' + (rv.why ?? rv.applied + ' blocks') + ')')
  if (rv.ok) {
    const got = []; for (let i = 0; i < pv.length; i++) got.push(await pv.get(i, { wait: false }))
    ok(Buffer.concat(got).equals(visBytes), 'visual bytes identical')
    ok((await pv.treeHash()).equals(await vis.treeHash()), 'visual tree hash = station')
  }
  const ps = other.get({ key: set.key }); await ps.ready() // c2's core: the head, no blocks
  ok((await applyWebmChunk(ps, mapv, 0, pubv.chunks[0].bytes)).ok, 'audio of chunk 0 with the visual still applies')
  const pp = phone.get({ key: photo.key }); await pp.ready()
  const rp = await applyPhoto(pp, jpeg, proof)
  ok(rp.ok, 'photo into its core with no peer (' + (rp.why ?? 'ok') + ')')
  if (rp.ok) ok((await pp.get(0, { wait: false })).equals(jpeg), 'photo bytes identical')
  const p2 = new Corestore(path.join(work, 'phone2'))
  try {
    const c3 = p2.get({ key: vis.key }); await c3.ready()
    const bad = Buffer.from(mapv.extras.v); bad[bad.length - 1000] ^= 1
    ok(!(await applyBundle(c3, bad)).ok, 'doctored visual bundle refused')
    const c4 = p2.get({ key: photo.key }); await c4.ready()
    const wrong = Buffer.from(jpeg); wrong[wrong.length - 100] ^= 1
    ok(!(await applyPhoto(c4, wrong, proof)).ok, 'wrong JPEG refused by the photo proof')
  } finally { await p2.close() }

  if (sp) {
    console.log('== byte-identical to the spike (' + spike + ')')
    const s1 = await sp.webm.publishCoreWebm(set, BS, { extras: [{ name: 'v', data: bundle }] })
    ok(s1.chunks.length === pubv.chunks.length && s1.chunks.every((x, i) => Buffer.from(x.bytes).equals(pubv.chunks[i].bytes)), 'publishCoreWebm: same bytes as the spike')
    ok(Buffer.from(await sp.webm.bundleCore(vis)).equals(bundle), 'bundleCore: same bytes as the spike')
    ok(Buffer.from(await sp.webm.photoProof(photo)).equals(proof), 'photoProof: same bytes as the spike')
    const seed = VECTORS[1].seed; const aux = Buffer.alloc(32, 9); const t = { kind: 24242, created_at: 1764288000, tags: [['t', 'get']], content: 'x' }
    ok(JSON.stringify(sp.nostr.stationSigner(seed).sign(t, aux)) === JSON.stringify(stationSigner(seed).sign(t, aux)), 'signed event: same as the spike')
    ok(JSON.stringify(sp.nostr.stationSigner(seed).catalogLink()) === JSON.stringify(stationSigner(seed).catalogLink()), 'catalog link: same as the spike')
  }
} finally { await other.close(); await phone.close(); await station.close() }

// ---- 4. the Blossom client against a fake server ----
// fakeServer(opts) returns a fetch. opts: bud13 (PUT /<sha> works), stdOnly (refuses base64url with a padding complaint),
// hangPut (store the blob but never answer the PUT: a timeout), already ('400' | '409': the PUT answer when the blob is there),
// headMiss (the first N HEADs of a blob 404), refuse (status for every PUT), corrupt (GET serves other bytes).
function fakeServer (host, opts = {}) {
  const blobs = new Map(); const log = []; let heads = 0
  const res = (status, { body = null, headers = {} } = {}) => {
    const h = new Map(Object.entries(headers).map(([k, v]) => [k.toLowerCase(), String(v)]))
    if (body != null && !h.has('content-length')) h.set('content-length', String(body.length))
    return { ok: status >= 200 && status < 300, status, headers: { get: (k) => h.get(k.toLowerCase()) ?? null }, arrayBuffer: async () => body ? body.buffer.slice(body.byteOffset, body.byteOffset + body.length) : new ArrayBuffer(0), json: async () => JSON.parse(String(body)), text: async () => (body ? String(body) : '') }
  }
  const authOk = (a, t, x) => {
    if (!a?.startsWith('Nostr ')) return { status: 401, why: 'no auth' }
    const v = a.slice(6)
    const style = /[-_]/.test(v) || v.length % 4 ? 'url' : 'std'
    if (opts.stdOnly && style === 'url') return { status: 401, why: 'invalid base64: bad padding' }
    let e
    try { e = JSON.parse(Buffer.from(style === 'url' ? base64urlnopad.decode(v) : base64.decode(v)).toString()) } catch { return { status: 401, why: 'bad token' } }
    const tag = (k) => e.tags.find((q) => q[0] === k)?.[1]
    if (!verifyEvent(e) || e.kind !== 24242 || tag('t') !== t || tag('x') !== x || tag('server') !== host) return { status: 401, why: 'token' }
    return null
  }
  const fetch = async (url, o = {}) => {
    const m = /^https:\/\/([^/]+)\/(.*)$/.exec(url); const p = m[2]; const method = o.method || 'GET'
    log.push({ method, path: p.length === 64 ? '<sha>' : p, auth: o.headers?.Authorization ?? null, ua: o.headers?.['User-Agent'] })
    if (method === 'HEAD' && p === 'upload') return res(200) // BUD-06 preflight: always yes here
    if (method === 'GET' || method === 'HEAD') {
      const b = blobs.get(p)
      if (method === 'HEAD' && b && opts.headMiss && heads++ < opts.headMiss) return res(404)
      if (!b) return res(404)
      if (method === 'HEAD') return res(200, { headers: { 'content-length': b.length } })
      return res(200, { body: opts.corrupt ? Buffer.from(b).fill(0, 0, 10) : b })
    }
    if (method === 'PUT' || method === 'DELETE') {
      if (method === 'PUT' && p.length === 64 && !opts.bud13) return res(405)
      const x = method === 'PUT' ? o.headers['X-SHA-256'] : p
      const bad = authOk(o.headers?.Authorization, method === 'PUT' ? 'upload' : 'delete', x)
      if (bad) return res(bad.status, { headers: { 'X-Reason': bad.why } })
      if (method === 'DELETE') return res(blobs.delete(p) ? 204 : 404)
      if (opts.refuse) return res(opts.refuse, { headers: { 'X-Reason': 'nope' } })
      if (sha(o.body) !== x) return res(400, { headers: { 'X-Reason': 'hash' } })
      if (blobs.has(x) && opts.already) return opts.already === '409' ? res(409) : res(400, { body: Buffer.from('already got that file') })
      blobs.set(x, Buffer.from(o.body))
      if (opts.hangPut) return new Promise(() => {}) // stored, but the answer never comes
      return res(201, { body: Buffer.from(JSON.stringify({ sha256: x, size: o.body.length, type: o.headers['Content-Type'], url: 'https://' + host + '/' + x })) })
    }
    return res(404)
  }
  return { fetch, blobs, log, url: 'https://' + host }
}
const signer = stationSigner(crypto.randomBytes(32)) // a throwaway key, in memory only
const blob = rnd(5000); const blobSha = sha(blob)
const noWait = []; const sleep = async (ms) => { noWait.push(ms) }
const fast = { type: 'video/webm', sleep, styles: new Map() }

console.log('== Blossom client (fake servers)')
{
  const A = fakeServer('a.example.invalid', { bud13: true })
  const u = await upload(A.fetch, A.url, signer, blob, fast)
  ok(u.via === 'BUD-13' && u.status === 201 && !u.present && u.descriptor.sha256 === blobSha, 'BUD-13 server: PUT /<sha256> 201, descriptor checked')
  ok(A.log.filter((r) => r.method === 'PUT').length === 1 && A.log.some((r) => r.method === 'HEAD' && r.path === '<sha>' && !r.auth), 'one PUT, then a HEAD with no auth')
  ok(A.log.every((r) => r.ua === UA), 'User-Agent Brocast on every request')
  ok((await getBlob(A.fetch, A.url, blobSha, { size: blob.length })).equals(blob), 'getBlob: verified bytes')
  ok(A.log.filter((r) => r.method === 'GET').every((r) => !r.auth), 'no auth on GET')
  const h = await headBlob(A.fetch, A.url, blobSha)
  ok(h.ok && h.length === blob.length, 'headBlob: 200 with the length')
  const d = await remove(A.fetch, A.url, signer, blobSha, { styles: fast.styles })
  ok(d.status === 204 && !A.blobs.has(blobSha), 'remove: DELETE with a delete token')
  ok((await remove(A.fetch, A.url, signer, blobSha, { styles: fast.styles })).status === 404, 'remove again: 404 counts as gone')
  ok((await preflight(A.fetch, A.url, signer, { sha: blobSha, size: blob.length, type: 'video/webm', styles: fast.styles })).ok, 'preflight HEAD /upload')
}
{
  const B = fakeServer('b.example.invalid')
  const u = await upload(B.fetch, B.url, signer, blob, fast)
  ok(u.via === 'BUD-02 (BUD-13: 405)' && u.status === 201, 'no BUD-13: 405 then BUD-02 PUT /upload')
  ok(B.log.filter((r) => r.method === 'PUT').map((r) => r.path).join() === '<sha>,upload', 'PUT /<sha256> then PUT /upload')
  const again = await upload(B.fetch, B.url, signer, blob, { ...fast })
  ok(again.status === 201 || again.present, 'upload again: fine')
}
{
  const B = fakeServer('b2.example.invalid', { already: '400' }); B.blobs.set(blobSha, blob)
  const u = await upload(B.fetch, B.url, signer, blob, fast)
  ok(u.present && u.status === 400, '"400 already got that file" counts as present (then HEAD-checked)')
  const C = fakeServer('c2.example.invalid', { already: '409', bud13: true }); C.blobs.set(blobSha, blob)
  const v = await upload(C.fetch, C.url, signer, blob, fast)
  ok(v.present && v.status === 409 && v.via === 'BUD-13', '409 counts as present')
}
{
  const S = fakeServer('std.example.invalid', { stdOnly: true })
  const u = await upload(S.fetch, S.url, signer, blob, fast)
  const puts = S.log.filter((r) => r.method === 'PUT' && r.path === 'upload')
  ok(u.authStyle === 'std' && puts.length === 2, 'base64url refused with a padding complaint (401), retried in standard base64')
  ok(fast.styles.get('std.example.invalid PUT /upload') === 'std', 'remembered per server + endpoint')
  const n = S.log.length
  const blob2 = rnd(3000)
  await upload(S.fetch, S.url, signer, blob2, fast)
  ok(S.log.slice(n).filter((r) => r.method === 'PUT' && r.path === 'upload').length === 1, 'next upload goes straight to standard base64')
  ok((await remove(S.fetch, S.url, signer, sha(blob2), { styles: fast.styles })).status === 204, 'DELETE learns its own style too')
}
{
  const T = fakeServer('slow.example.invalid', { hangPut: true })
  const u = await upload(T.fetch, T.url, signer, blob, { ...fast, timeoutMs: 50 })
  ok(u.present && /timeout, present/.test(u.via), 'BUD-02 timed out, but a HEAD finds it: present (' + u.via + ')')
  const T2 = fakeServer('slow13.example.invalid', { hangPut: true, bud13: true })
  const u2 = await upload(T2.fetch, T2.url, signer, blob, { ...fast, timeoutMs: 50 })
  ok(u2.present && /^BUD-13 \(timeout, present\)/.test(u2.via) && T2.log.filter((r) => r.method === 'PUT').length === 1, 'BUD-13 timed out, HEAD before retrying finds it: no second PUT')
  const L = fakeServer('lost.example.invalid', { hangPut: true }); L.blobs.set = () => {} // the upload never lands
  let err = null
  try { await upload(L.fetch, L.url, signer, blob, { ...fast, timeoutMs: 50 }) } catch (e) { err = e }
  ok(err?.status === 'timeout', 'timed out and not there afterwards: a timeout error')
}
{
  noWait.length = 0
  const H = fakeServer('lag.example.invalid', { headMiss: 2 })
  const u = await upload(H.fetch, H.url, signer, blob, fast)
  ok(u.status === 201 && noWait.join() === '2000,3000', 'first HEADs 404: retried at 2 and 5 s, then public')
  const N = fakeServer('never.example.invalid', { headMiss: 99 })
  noWait.length = 0
  let err = null
  try { await upload(N.fetch, N.url, signer, blob, fast) } catch (e) { err = e }
  ok(err?.status === 'not-public' && noWait.join() === '2000,3000,10000', 'never public after HEADs at 0, 2, 5, 15 s: not counted')
  const R = fakeServer('refuse.example.invalid', { bud13: true, refuse: 415 })
  err = null
  try { await upload(R.fetch, R.url, signer, blob, fast) } catch (e) { err = e }
  ok(err?.status === 415 && R.log.filter((r) => r.method === 'PUT').length === 1, '415 on BUD-13 is final: no BUD-02 try')
}
{
  const good = fakeServer('good.example.invalid', { bud13: true }); good.blobs.set(blobSha, blob)
  const bad = fakeServer('bad.example.invalid', { corrupt: true }); bad.blobs.set(blobSha, blob)
  let err = null
  try { await getBlob(bad.fetch, bad.url, blobSha) } catch (e) { err = e }
  ok(err?.status === 'mismatch', 'wrong bytes: mismatch, nothing returned')
  err = null
  try { await getBlob(good.fetch, good.url, '00'.repeat(32)) } catch (e) { err = e }
  ok(err?.status === 404, 'missing blob: 404')
  const both = (url, o) => (url.startsWith(bad.url) ? bad.fetch : good.fetch)(url, o)
  let t = 0; const health = new ServerHealth(() => t)
  const servers = [bad.url, good.url]
  const key = Buffer.alloc(32, 3)
  let idx = 0; while (serverOrder(servers, key, idx)[0] !== bad.url) idx++ // a chunk index where the bad server comes first
  const r = await fetchBlob(both, servers, blobSha, { phoneKey: key, index: idx, health })
  ok(r.server === good.url && r.bytes.equals(blob), 'fetchBlob: past the bad server to the good one')
  ok(!health.usable(bad.url) && health.usable(good.url), 'the bad server is backed off')
  t = 3600e3 + 1
  ok(health.usable(bad.url), '...for an hour')
  health.fail(good.url, 503); t += 29e3; ok(!health.usable(good.url), '503: 30 s back-off'); t += 2e3; ok(health.usable(good.url), '...then usable')
  health.fail(good.url, 404); ok(health.usable(good.url), '404: no back-off (just this blob)')
  const many = Array.from({ length: 4 }, (_, i) => 'https://s' + i + '.example.invalid')
  const orders = new Set(Array.from({ length: 20 }, (_, i) => serverOrder(many, key, i).join()))
  ok(orders.size > 1 && serverOrder(many, key, 5).join() === serverOrder(many, key, 5).join() && serverOrder(many, key, 5).slice().sort().join() === many.join(), 'serverOrder: a deterministic permutation that varies by chunk')
}

// ---- 5. policy and mayFetch ----
console.log('== policy')
const ed = (policy) => ({ blossom: { v: 1, free: true, servers: [SERVER], policy } })
ok(JSON.stringify(readPolicy({})) === JSON.stringify(DEFAULT_POLICY) && JSON.stringify(readPolicy(ed(undefined))) === JSON.stringify({ station: 3, blossom: 2, k: 3, mobileFirst: false, hedge: [120, 15, 30] }), 'no policy: the defaults')
ok(JSON.stringify(readPolicy(ed({ station: 2, blossom: 3, k: 5, mobileFirst: true, hedge: [60, 10, 20] }))) === JSON.stringify({ station: 2, blossom: 3, k: 5, mobileFirst: true, hedge: [60, 10, 20] }), 'a valid policy is taken as is')
ok(JSON.stringify(readPolicy(ed({ station: 9, blossom: 0, k: 0, hedge: [1, 1e9, 5000] }))) === JSON.stringify({ station: 3, blossom: 2, k: 1, mobileFirst: false, hedge: [15, 600, 3600] }), 'out of bounds: clamped')
ok(JSON.stringify(readPolicy(ed({ station: '2', blossom: 2.5, k: NaN, mobileFirst: 'yes', hedge: [120, 'x', null] }))) === JSON.stringify({ station: 3, blossom: 2, k: 3, mobileFirst: false, hedge: [120, 15, 30] }), 'wrong types: defaults')
ok(JSON.stringify(readPolicy(ed({ hedge: [1, 2] }))) === JSON.stringify(DEFAULT_POLICY) && JSON.stringify(readPolicy(ed([1, 2]))) === JSON.stringify(DEFAULT_POLICY), 'malformed hedge or policy: defaults')
readPolicy(ed(undefined)).hedge.push(1); ok(DEFAULT_POLICY.hedge.length === 3, 'readPolicy returns a copy')
const ph = { privacy: false, blossomOff: false, meteredLeftBytes: null }
const stall = { secondsAhead: 90, stalledS: 20, peers: 2, noPeerS: 0 }
ok(mayFetch({ phone: { ...ph, privacy: true }, edition: ed(), need: stall, N: 1, chunkBytes: 1, rnd: () => 0 }).why === 'privacy', 'never in Privacy mode')
ok(mayFetch({ phone: ph, edition: { blossom: { free: false, servers: [SERVER] } }, need: stall, N: 1, chunkBytes: 1, rnd: () => 0 }).why === 'not on blossom', 'never when the edition is not free')
ok(mayFetch({ phone: { ...ph, meteredLeftBytes: 10 }, edition: ed(), need: stall, N: 1, chunkBytes: 11, rnd: () => 0 }).why === 'allowance', 'never past the metered allowance')
ok(mayFetch({ phone: ph, edition: ed(), need: stall, N: 1, chunkBytes: 1, rnd: () => 0 }).why === 'hedge', 'default policy: a stalled block 90 s ahead is hedged')
ok(mayFetch({ phone: ph, edition: ed({ hedge: [60, 10, 30] }), need: stall, N: 1, chunkBytes: 1, rnd: () => 0 }).go === false, 'policy hedge [60, 10, 30]: 90 s ahead waits for peers')
ok(mayFetch({ phone: ph, edition: ed(), need: { secondsAhead: 999, stalledS: 0, peers: 0, noPeerS: 31 }, N: 1000, chunkBytes: 1, rnd: () => 0.99 }).why === 'cold start', 'cold start: no peer for 30 s, not thinned')
ok(mayFetch({ phone: ph, edition: ed({ k: 5 }), need: stall, N: 10, chunkBytes: 1, rnd: () => 0.49 }).go && !mayFetch({ phone: ph, edition: ed({ k: 5 }), need: stall, N: 10, chunkBytes: 1, rnd: () => 0.51 }).go, 'thinning uses the policy\'s k (5 / 10)')
ok(!mayFetch({ phone: ph, edition: ed(), need: stall, N: 10, chunkBytes: 1, rnd: () => 0.31 }).go, 'default k = 3: 3 / 10')

fs.rmSync(work, { recursive: true, force: true })
console.log(process.exitCode ? 'SOME FAILED' : 'all passed')
process.exit()
