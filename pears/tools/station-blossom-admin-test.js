// Offline test of tools/station-blossom-admin.js (the station's Blossom page and stdin commands) over a real StationBlossom. No socket is
// opened: requests go straight to handle(). No network: the fetch given to StationBlossom never answers until aborted. Throwaway key pair
// in memory; corestore and config file in a temp dir removed at the end.
// Usage: node tools/station-blossom-admin-test.js
import fs from 'fs'
import os from 'os'
import path from 'path'
import crypto from 'crypto'
import { EventEmitter } from 'events'
import Corestore from 'corestore'
import { createStationBlossom } from './station-blossom.js'
import { BlossomAdmin, stdinCommands, verdict, orderChain } from './station-blossom-admin.js'
import { normaliseConfig } from './station-blossom.js'
import { ed25519FromSeed } from '../engine/nostr.js'

let passed = 0; let failed = 0
const ok = (c, w) => { console.log((c ? 'PASS ' : 'FAIL ') + w); if (c) passed++; else { failed++; process.exitCode = 1 } }
const work = fs.mkdtempSync(path.join(os.tmpdir(), 'blossomadmintest-'))
const store = new Corestore(path.join(work, 'station'))
const core = store.get({ name: 'set/1' }); await core.ready()
await core.append(Array.from({ length: 20 }, () => crypto.randomBytes(200)))
const items = [{ id: 's1', core: core.key.toString('hex') }, { id: 's2', core: 'cd'.repeat(32) }]
const configFile = path.join(work, 'blossom.json')
fs.writeFileSync(configFile, JSON.stringify({ _notes: ['kept'], free: false, licence: '', servers: [] }))

let requests = 0
const fetch = (url, o = {}) => { requests++; return new Promise((resolve, reject) => o.signal?.addEventListener('abort', () => reject(new Error('aborted')), { once: true })) }
const sb = createStationBlossom({ keyPair: ed25519FromSeed(crypto.randomBytes(32)), store, configFile, stateFile: path.join(work, 'state.json'), fetch, catalog: () => ({ items, photos: [], blockSeconds: 4 }), publish: async () => {}, log: () => {} })
const admin = new BlossomAdmin({ sb, configFile })
const H = { host: '127.0.0.1:8770' }
const W = { ...H, 'x-brocast': '1' }
const req = (method, p, headers = H, body = '') => { const r = admin.handle({ method, path: p, headers, body }); return { ...r, json: r.type.startsWith('application/json') ? JSON.parse(r.body) : null } }

console.log('== guards')
ok(req('GET', '/', { host: 'evil.example.invalid' }).status === 403, 'another Host: refused')
ok(req('GET', '/api/status', { host: 'localhost:9' }).status === 200, 'localhost Host: allowed')
ok(req('POST', '/api/push', H, '{}').status === 403 && requests === 0, 'a change without X-Brocast: refused')
ok(req('POST', '/api/config', W, 'x'.repeat(70000)).status === 413, 'a body over 64 KB: refused')
ok(req('POST', '/api/config', W, '{nope').status === 400, 'not JSON: refused')
const page = req('GET', '/')
ok(page.status === 200 && /Push to Blossom/.test(page.body) && /freely distributable/.test(page.body) && !/https:\/\/[a-z]/.test(page.body.replace(/placeholder="https:\/\/…"/, '')), 'page: the buttons, the licence box, no server address in it')
ok(!/innerHTML/.test(page.body), 'page sets station data with textContent only')

console.log('== status and settings')
let st = req('GET', '/api/status').json
ok(st.config.free === false && st.config.publish.length === 0 && st.canPush.ok === false, 'fresh: not free, nothing ticked, push off')
ok(st.verdict === 'Blossom is cheaper' && JSON.stringify(st.order) === '["Nearby","Listeners","Blossom","Station"]', 'defaults: billed host, free Blossom → Blossom is cheaper, Blossom before the station')
ok(verdict({ station: 'flat', blossom: 'free' }).startsWith('Your host') && /Can't compare/.test(verdict({ station: 'billed', blossom: 'paid', stationPricePerGB: null })) && verdict({ station: 'billed', blossom: 'paid', stationPricePerGB: 0.09, blossomPricePerGB: 0.01 }) === 'Blossom is cheaper', 'verdict line: flat, no price, prices')
ok(orderChain(normaliseConfig({ costs: { station: 'flat' } }))[2] === 'Station', 'flat-rate host: the station before Blossom')
ok(req('POST', '/api/config', W, JSON.stringify({ servers: [{ url: 'http://plain.example.invalid' }] })).status === 400, 'an http server: refused, not saved')
ok(JSON.parse(fs.readFileSync(configFile, 'utf8')).servers.length === 0, '...file unchanged')
const save = req('POST', '/api/config', W, JSON.stringify({ free: true, licence: 'CC-BY-4.0', attribution: 'Test', publish: ['s1'], servers: [{ url: 'https://a.example.invalid', on: true }], serversPerSet: 1, uploadMbps: 0, secretThing: 'x', photos: true }))
ok(save.status === 200 && save.json.saved && save.json.validation.ok, 'valid settings saved and reloaded')
const file = JSON.parse(fs.readFileSync(configFile, 'utf8'))
ok(file._notes[0] === 'kept' && file.licence === 'CC-BY-4.0' && !('secretThing' in file), 'file: notes kept, fields written, unknown keys ignored')
ok(!('photos' in file) && !('photos' in req('GET', '/api/status').json.config), 'photos: not a setting the page can write or show (never on Blossom)')
ok((fs.statSync(configFile).mode & 0o777) === 0o600, 'file mode 600')
st = req('GET', '/api/status').json
ok(st.canPush.ok && st.sets.find((x) => x.id === 's1').publish === true && st.sets.find((x) => x.id === 's2').publish === false, 'status: push on, s1 ticked, s2 not')

console.log('== commands')
ok(req('POST', '/api/nothing', W, '{}').status === 404, 'unknown path: 404')
const r = req('POST', '/api/push', W, '{}')
ok(r.status === 200 && r.json.started === 'push', 'Push: started (the page polls status)')
await new Promise((resolve) => setTimeout(resolve, 200))
ok(req('POST', '/api/check', W, '{}').status === 409 && /busy/.test(req('POST', '/api/check', W, '{}').json.why), 'a second operation while one runs: busy')
ok(req('POST', '/api/config', W, '{"use":"high"}').status === 400, 'settings refused while busy')
ok(req('GET', '/api/status').json.busy?.op === 'push', 'status shows the push running')
const lines = []
const input = new EventEmitter()
stdinCommands(admin, input, (l) => lines.push(l))
input.emit('data', 'not json\n{"blossom":"status"}\n{"blossom":"stop"}\n{"other":1}\n')
ok(lines.length === 2 && lines[0].startsWith('BLOSSOM-STATUS ') && JSON.parse(lines[0].slice(15)).status.busy.op === 'push' && JSON.parse(lines[1].slice(15)).stopping, 'stdin: status and stop answered, other lines ignored')
await sb.stop()
await new Promise((resolve) => setTimeout(resolve, 50))
const after = req('GET', '/api/status').json
ok(after.busy === null && after.lastDone?.stopped === true, 'after Stop: idle, last operation stopped')
ok(requests > 0 && requests <= 4, 'only the fake fetch was called (' + requests + ' requests, all aborted)')

await core.close()
await store.close()
fs.rmSync(work, { recursive: true, force: true })
ok(!fs.existsSync(work), 'temp dir removed')
console.log(`${passed} passed, ${failed} failed`)
console.log(failed ? 'SOME FAILED' : 'all passed')
