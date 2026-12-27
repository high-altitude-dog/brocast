// Reports of Brocast stopping by itself, phone to station (engine/stops.js), on a local testnet: a station, one that takes none, a phone. Silent, about 5 s.
import os from 'node:os'
import path from 'node:path'
import fs from 'node:fs'
import crypto from 'hypercore-crypto'
import b4a from 'b4a'
import { Mesh } from '../engine/mesh.js'
import { StopDesk, sendStop, cleanStop, MAX } from '../engine/stops.js'
import { stopFiles } from './stop-files.js'

const ok = (cond, what) => { console.log((cond ? '  ok   ' : '  FAIL ') + what); if (!cond) process.exitCode = 1 }
const { default: createTestnet } = await import('hyperdht/testnet.js')
const testnet = await createTestnet(3)
const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'stops-'))
const [station, other, phone] = ['s', 'o', 'p'].map((n) => new Mesh({ dir: path.join(tmp, n), seed: crypto.randomBytes(32), bootstrap: testnet.bootstrap }))
const lines = []
const desk = new StopDesk({ keep: stopFiles(tmp, { max: 4, log: (l) => lines.push(l) }) })
station.swarm.on('connection', (conn) => desk.attach(conn))
const t1 = crypto.randomBytes(32); const t2 = crypto.randomBytes(32)
station.swarm.join(t1, { server: true, client: false }); other.swarm.join(t2, { server: true, client: false })
await Promise.all([station.swarm.flush(), other.swarm.flush()])
phone.swarm.join(t1, { server: false, client: true }); phone.swarm.join(t2, { server: false, client: true })
const to = (m) => [...phone.swarm.connections].find((x) => b4a.equals(x.remotePublicKey, m.keyPair.publicKey))
for (let i = 0; i < 100 && !(to(station) && to(other)); i++) await new Promise((resolve) => setTimeout(resolve, 100))
ok(to(station) && to(other), 'the phone is connected to both')

const files = () => fs.existsSync(path.join(tmp, 'stops')) ? fs.readdirSync(path.join(tmp, 'stops')) : []
const read = () => files().map((f) => fs.readFileSync(path.join(tmp, 'stops', f), 'utf8'))
const text = 'Brocast: 0.2.0 (3)\nPhone: Fairphone 5, Android 15\nWhere: Identity.kt, line 81\n\njava.lang.IllegalStateException: café'
ok(await sendStop(to(station), text) === 'kept' && read().join() === text + '\n', 'the station keeps it, word for word')
ok((fs.statSync(path.join(tmp, 'stops', files()[0])).mode & 0o777) === 0o600, 'for its owner only')
const me = b4a.toString(phone.keyPair.publicKey, 'hex')
ok(![...files(), ...read(), ...lines].some((x) => x.includes(me.slice(0, 8))), 'with nothing that says who sent it')
ok(await sendStop(to(station), text) === 'kept' && files().length === 1, 'the same one again is one file')
ok(await sendStop(to(other), text) === 'refused', 'a station that takes none: the phone is told')
ok(await sendStop(to(station), 'hello') === 'refused' && files().length === 1, 'something else isn’t kept')
ok(await sendStop(to(station), 'Brocast: ' + 'x'.repeat(MAX)) === 'refused', 'nor one that is too long')
ok(!to(station).destroying && !to(other).destroying, 'and the music’s connection stays up through all of it')
ok(cleanStop(b4a.from('Brocast: \u001b[2Jab\u202ec\r\nd\u0007')) === 'Brocast: [2Jabc\nd\n', 'no characters that play tricks where it is read')

let t = 1e12
const d2 = new StopDesk({ keep: () => 'kept', perPeer: 2, perDay: 3, now: () => t })
const r = b4a.from(text)
ok([d2.take('a', r), d2.take('a', r), d2.take('a', r), d2.take('b', r), d2.take('c', r)].join() === 'kept,kept,full,kept,full', 'so many from one phone, and so many in a day')
t += 24 * 3600e3; ok(d2.take('a', r) === 'kept', 'and again the next day')
ok(new StopDesk({ keep: () => { throw new Error('disk') } }).take('a', r) === 'full', 'a disk that is full ends nothing')
const put = stopFiles(tmp, { max: 4, log: (l) => lines.push(l) })
ok(['1', '2', '3', '4'].map((n) => put('Brocast: ' + n)).join() === 'kept,kept,kept,full' && lines.at(-1).includes('read and clear'), 'the folder has an end, and the station’s log says so')

await Promise.all([station, other, phone].map((m) => m.close()))
await testnet.destroy()
fs.rmSync(tmp, { recursive: true, force: true })
console.log(process.exitCode ? 'FAILED' : 'ALL PASSED')
process.exit()
