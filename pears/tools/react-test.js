// Silent reactions on a local testnet (hand-off 53): three nodes in a line A–B–C; A's reaction reaches C through B, signed, once each;
// a second within 3 s is refused; a blocked sender is dropped.
import os from 'node:os'
import path from 'node:path'
import fs from 'node:fs'
import crypto from 'hypercore-crypto'
import b4a from 'b4a'
import { Mesh, hex } from '../engine/mesh.js'

const { default: createTestnet } = await import('hyperdht/testnet.js')
const testnet = await createTestnet(3)
const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'react-'))
const node = (n) => new Mesh({ dir: path.join(tmp, n), seed: crypto.randomBytes(32), bootstrap: testnet.bootstrap })
const [a, b, c] = ['a', 'b', 'c'].map(node)
const got = { a: [], b: [], c: [] }
for (const [n, m] of [['a', a], ['b', b], ['c', c]]) m.onreaction = (k, e, mine, how) => got[n].push({ k: k.slice(0, 4), e, mine, how })
// A line: A only knows B, C only knows B (each joins a pair topic).
const ab = crypto.randomBytes(32); const bc = crypto.randomBytes(32)
const both = { server: true, client: true }
a.swarm.join(ab, both); b.swarm.join(ab, both); b.swarm.join(bc, both); c.swarm.join(bc, both)
await Promise.all([a.swarm.flush(), b.swarm.flush(), c.swarm.flush()])
const wait = (ms) => new Promise((r) => setTimeout(r, ms))
for (let i = 0; i < 300 && (a.reactChannels.size < 1 || c.reactChannels.size < 1 || b.reactChannels.size < 2); i++) await wait(100)
const ok = (cond, what) => { console.log((cond ? '  ok   ' : '  FAIL ') + what); if (!cond) process.exitCode = 1 }
ok(a.react(2), 'A sends 🙌')
await wait(500)
ok(got.b.length === 1 && got.b[0].e === 2, 'B gets it once')
ok(got.c.length === 1 && got.c[0].k === hex(a.keyPair.publicKey).slice(0, 4), 'C gets it through B, from A')
ok(!a.react(1), 'a second within 3 s is refused')
ok(got.a[0]?.how.phones === 1, 'A knows it went to one phone')
ok(got.b[0]?.how.hops === 0 && got.c[0]?.how.hops === 1, 'B got it straight, C after one passing on')
ok(got.c[0]?.how.took >= 0 && got.c[0].how.took < 2000, 'and C knows how long it took (' + got.c[0]?.how.took + ' ms)')
c.setBlocked([hex(a.keyPair.publicKey)])
await wait(3100)
ok(a.react(0), 'A sends again after 3 s')
await wait(500)
ok(got.b.length === 2, 'B gets the second')
ok(got.c.length === 1, 'C, which blocked A, drops it')
// A phone whose own clock is 20 min fast (no network time: the Motorola, 29 Nov) drops everyone's and has its own dropped, both ways.
c.setBlocked([])
c.setClockOffset(20 * 60000) // stands in for the wrong clock: C stamps and checks 20 min ahead
await wait(3100)
const before = { b: got.b.length, c: got.c.length }
ok(a.react(3), 'A sends with C 20 min fast')
await wait(500)
ok(got.c.length === before.c && c.reactDrops.clock >= 1, 'C drops it for its clock (' + c.reactDrops.clock + ')')
ok(c.react(4), 'C sends with its clock 20 min fast')
await wait(500)
ok(got.b.length === before.b + 2 - 1 && b.reactDrops.clock >= 1, 'B gets A\'s but drops C\'s for the clock')
// The app's flowtime offset cancels the wrong clock: C is back on true time.
c.setClockOffset(0)
await wait(3100)
ok(a.react(5), 'A sends after C\'s clock is corrected')
await wait(500)
ok(got.c.at(-1)?.e === 5, 'C gets it')
ok(c.react(1), 'C sends after the correction')
await wait(500)
ok(got.a.at(-1)?.e === 1 && !got.a.at(-1).mine, 'A gets C\'s through B')
for (const m of [a, b, c]) await m.close()
await testnet.destroy()
console.log(process.exitCode ? 'FAILED' : 'ALL PASSED')
