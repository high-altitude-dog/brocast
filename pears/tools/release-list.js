// Makes the release list (docs/release-list.md): for the people who hold the release-list keys. No network, and it never publishes anything.
//   node tools/release-list.js key FILE              a new key, kept in FILE (keep it on a stick, never on this computer); prints its public half
//   node tools/release-list.js show LIST.json        what a list you've written says, to each version it's about
//   node tools/release-list.js sign LIST.json KEY    this holder's signature, into LIST.json.sig<place>
//   node tools/release-list.js pack LIST.json OUT    list and signatures together, once enough have signed: give OUT to a station with --release-list
//   node tools/release-list.js check OUT [CODE]      what a packed list says, and to version CODE
// LIST.json: { "v": 1, "n": 3, "exp": "2027-06-30", "newest": { "code": 7, "name": "0.7", "sha256": "…" }, "withdrawn": [{ "from": 5, "to": 6, "why": "…", "off": ["find"] }] }
// n goes up by one each time: never sign two lists with the same number. off: a feature to turn off in those versions (docs/release-list.md has the names).
import crypto from 'hypercore-crypto'
import b4a from 'b4a'
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import KEYS from '../engine/release-keys.json' with { type: 'json' }
import { readBody, openList, saysTo, toSign, toFile, fromFile, NEED, LEAST } from '../engine/releases.js'

const [what, a, b] = process.argv.slice(2)
const stop = (m) => { console.error(m); process.exit(1) }
const repo = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..')

/** The bytes that are signed: the same for every holder, however their copy of the file is laid out. */
function body (file) {
  const j = JSON.parse(fs.readFileSync(file, 'utf8'))
  const exp = typeof j.exp === 'string' ? Math.floor(Date.parse(j.exp + 'T00:00:00Z') / 1000) : j.exp
  const out = b4a.from(JSON.stringify({ v: 1, n: j.n, exp, newest: j.newest ? { code: j.newest.code, name: j.newest.name, sha256: j.newest.sha256 } : null, withdrawn: (j.withdrawn ?? []).map((w) => ({ from: w.from, to: w.to, why: w.why, off: w.off ?? [] })) }))
  const list = readBody(out)
  if (!list) stop('This list has a mistake in it: a missing or wrong field, or it is too long.')
  // What phones will show is not exactly what was written if it had to be cut or cleaned.
  for (const [i, w] of list.withdrawn.entries()) if (w.why !== j.withdrawn[i].why || w.off.length !== (j.withdrawn[i].off ?? []).length) stop('Withdrawn, entry ' + (i + 1) + ': the text is too long or has characters phones leave out, or a feature name is wrong.')
  return { out, list }
}

function tell (list, code) {
  console.log('List ' + list.n + ', good until ' + new Date(list.exp * 1000).toISOString().slice(0, 10))
  console.log(list.newest ? 'Newest: ' + list.newest.name + ' (version code ' + list.newest.code + '), SHA-256 ' + list.newest.sha256 : 'Names no newest version')
  for (const w of list.withdrawn) console.log('Withdrawn: codes ' + w.from + ' to ' + w.to + ': "' + w.why + '"' + (w.off.length ? ' · turns off: ' + w.off.join(', ') : ''))
  if (code) console.log('To version code ' + code + ': ' + JSON.stringify(saysTo(list, code, Date.now() / 1000)))
}

if (what === 'key' && a) {
  const at = path.resolve(a)
  if (at.startsWith(repo + path.sep)) stop('Not inside the project folder: it is published on GitHub.')
  if (fs.existsSync(at)) stop(at + ' exists already.')
  const seed = crypto.randomBytes(32)
  fs.writeFileSync(at, b4a.toString(seed, 'hex') + '\n', { mode: 0o600, flag: 'wx' })
  console.log('Secret half: ' + at + '\nPublic half, for engine/release-keys.json: ' + b4a.toString(crypto.keyPair(seed).publicKey, 'hex'))
} else if (what === 'show' && a) tell(body(a).list, Number(b) || null)
else if (what === 'sign' && a && b) {
  const { out, list } = body(a)
  const pair = crypto.keyPair(b4a.from(fs.readFileSync(b, 'utf8').trim(), 'hex'))
  const k = KEYS.indexOf(b4a.toString(pair.publicKey, 'hex'))
  if (k < 0) stop('This key is not one of those in engine/release-keys.json.')
  tell(list)
  fs.writeFileSync(a + '.sig' + k, b4a.toString(crypto.sign(toSign(out), pair.secretKey), 'hex') + '\n')
  console.log('Signed with key ' + k + ': ' + a + '.sig' + k)
} else if (what === 'pack' && a && b) {
  if (KEYS.length < LEAST) stop('engine/release-keys.json has ' + KEYS.length + ' keys; it needs ' + LEAST + '.')
  const { out, list } = body(a)
  const sigs = KEYS.flatMap((_, k) => fs.existsSync(a + '.sig' + k) ? [{ k, sig: b4a.from(fs.readFileSync(a + '.sig' + k, 'utf8').trim(), 'hex') }] : [])
  const p = { body: out, sigs: sigs.filter((s) => crypto.verify(toSign(out), s.sig, b4a.from(KEYS[s.k], 'hex'))) }
  if (p.sigs.length < sigs.length) console.log('Left out: a signature that is not for this text. Was the list changed after it was signed?')
  if (!openList(p)) stop(p.sigs.length + ' good signatures; ' + NEED + ' are needed.')
  fs.writeFileSync(b, toFile(p))
  tell(list)
  console.log('Ready: ' + b)
} else if (what === 'check' && a) {
  const list = openList(fromFile(fs.readFileSync(a, 'utf8')))
  if (!list) stop('Phones will not take this list: it is not signed by ' + NEED + ' of the keys, or has a mistake in it.')
  tell(list, Number(b) || null)
} else stop('Use: key FILE | show LIST | sign LIST KEY | pack LIST OUT | check OUT [CODE]. The top of this file says more.')
