// A station's keys, by hand (docs/station-keys.md).
//   node tools/station-key.js new --out FILE    makes a new key and writes its secret to FILE (never over an existing file); prints the public key
//   node tools/station-key.js show --seed-file FILE    prints the public key of a secret, and nothing else
//   node tools/station-key.js record FILE    what a station-record.json says
// Make the next key on a computer that isn't the station, straight onto the stick that will hold it, and give the station only the public key (--next).
import fs from 'node:fs'
import b4a from 'b4a'
import crypto from 'hypercore-crypto'
import { keysFromSeed, hex } from '../engine/mesh.js'
import { openRecord } from '../engine/pointer.js'

const [cmd, file] = process.argv.slice(2)
const arg = (k) => { const i = process.argv.indexOf('--' + k); return i > 0 ? process.argv[i + 1] : null }
const stop = (why) => { console.error(why); process.exit(2) }

if (cmd === 'new') {
  const out = arg('out') ?? stop('new needs --out FILE')
  const seed = crypto.randomBytes(32)
  try { fs.writeFileSync(out, seed, { mode: 0o600, flag: 'wx' }) } catch (e) { stop(e.code === 'EEXIST' ? out + ' exists: not written' : String(e.message)) }
  if (!b4a.equals(fs.readFileSync(out), seed)) stop(out + ' did not read back the same: do not use it')
  console.log('PUBLIC', hex(keysFromSeed(seed).keyPair.publicKey))
} else if (cmd === 'show') {
  const seed = fs.readFileSync(arg('seed-file') ?? stop('show needs --seed-file FILE'))
  if (seed.length !== 32) stop('a station secret is 32 bytes; that file has ' + seed.length)
  console.log('PUBLIC', hex(keysFromSeed(seed).keyPair.publicKey))
} else if (cmd === 'record' && file) {
  const p = JSON.parse(fs.readFileSync(file, 'utf8'))
  const r = /^[0-9a-f]{64}$/.test(p?.key) ? openRecord(b4a.from(p.key, 'hex'), p) : null
  if (!r) stop('not a signed station record')
  console.log(JSON.stringify({ station: p.key, seq: r.seq, catalog: r.catalog, length: r.length, next: r.next, from: r.from }, null, 2))
} else stop('usage: station-key.js new --out FILE | show --seed-file FILE | record FILE')
