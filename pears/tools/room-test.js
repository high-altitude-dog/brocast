// Short messages between phones on one Wi-Fi (engine/room.js), on a local testnet: three nodes in a line A-B-C. Silent, about 10 s.
import os from 'node:os'
import path from 'node:path'
import fs from 'node:fs'
import crypto from 'hypercore-crypto'
import b4a from 'b4a'
import { Mesh } from '../engine/mesh.js'

const { default: createTestnet } = await import('hyperdht/testnet.js')
const testnet = await createTestnet(3)
const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'room-'))
const [a, b, d] = ['a', 'b', 'c'].map((n) => new Mesh({ dir: path.join(tmp, n), seed: crypto.randomBytes(32), bootstrap: testnet.bootstrap }))
const got = { a: [], b: [], c: [] }
const from = {}
const host = {}
for (const [n, m] of [['a', a], ['b', b], ['c', d]]) { m.room.onmessage = (x, k, h) => { got[n].push(b4a.toString(x)); from[n] = k; host[n] = h }; m.room.on = true }
const ab = crypto.randomBytes(32); const bc = crypto.randomBytes(32); const both = { server: true, client: true }
a.swarm.join(ab, both); b.swarm.join(ab, both); b.swarm.join(bc, both); d.swarm.join(bc, both)
await Promise.all([a.swarm.flush(), b.swarm.flush(), d.swarm.flush()])
const wait = (ms) => new Promise((resolve) => setTimeout(resolve, ms))
const up = (m, n) => [...m.room.links].filter((l) => l.ch.opened && l.conn.brocastPath).length >= n
for (let i = 0; i < 200 && !(up(a, 1) && up(d, 1) && up(b, 2)); i++) await wait(100)
const ok = (cond, what) => { console.log((cond ? '  ok   ' : '  FAIL ') + what); if (!cond) process.exitCode = 1 }
const paths = [...b.room.links].map((l) => l.conn.brocastPath)
ok(paths.every((p) => p === 'lan'), 'both links are on the same network: ' + paths.join(', '))
ok(a.room.send(b4a.from('look')) === 1, 'A sends to the one phone it is connected to')
await wait(300)
ok(got.b.join() === 'look' && got.c.length === 0, 'B gets it, and it goes no further')
ok(b4a.equals(from.b, a.swarm.keyPair.publicKey), 'and knows whose it is, from the key the connection proved')
ok(/^(::ffff:)?[0-9.]+$/.test(host.b), 'and its address here: ' + host.b)
ok(b.room.send(b4a.from('result')) === 2, 'B sends to both')
await wait(300)
ok(got.a.join() === 'result' && got.c.join() === 'result', 'and both get it')
d.room.on = false
b.room.send(b4a.from('x')); await wait(300)
ok(got.c.length === 1 && got.a.length === 2, 'a phone with no room open takes nothing')
for (const l of b.room.links) l.conn.brocastPath = 'relayed'
ok(b.room.send(b4a.from('far')) === 0, 'nothing goes to phones reached any other way')
const n0 = got.b.length
a.room.send(b4a.from('y')); await wait(300)
ok(got.b.length === n0, 'nor is anything taken from them')
for (const l of b.room.links) l.conn.brocastPath = 'lan'
for (let i = 0; i < 400; i++) a.room.send(b4a.from('flood'))
await wait(500)
ok(got.b.length - n0 <= 130, 'a flood of 400 is cut to ' + (got.b.length - n0))
ok(a.room.send(b4a.alloc(5000)) === 0 && a.room.send(b4a.alloc(0)) === 0, 'too long or empty: not sent')
for (const m of [a, b, d]) await m.close()
await testnet.destroy()
fs.rmSync(tmp, { recursive: true, force: true })
console.log(process.exitCode ? 'FAILED' : 'ALL PASSED')
