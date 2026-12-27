// The keeper (BL-256): one command on any computer keeps a station's music on air while the station's own phone or computer is off.
// It is the app's own engine (host/node.js), sharing and never playing, so to the phones it is a listener that has everything and never leaves.
// It holds the station's public code only. What it says and when it tries again: plan.js. How to use it: docs/keeper.md.
import { spawn } from 'node:child_process'
import crypto from 'node:crypto'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import RPC from 'bare-rpc'
import b4a from 'b4a'
import { nymOfKey, nymText } from '../engine/nym.js'
import { probe } from '../seeder/assess.js'
import { EgressGuard } from '../seeder/egress-guard.js'
import { HELP, QUIET_MS, STEADY_MS, again, asked, facts, line, news, room } from './plan.js'

const HOST = fileURLToPath(new URL('../host/node.js', import.meta.url))
const CMD = { hello: 1, start: 2, subscribe: 3, stop: 5 }
const EV = { status: 100, warning: 103, fatal: 104, catalog: 105, successor: 110 }
const GB = 1e9
const say = (text) => console.log(new Date().toISOString().slice(0, 16).replace('T', ' ') + '  ' + text)
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms))

const o = asked(process.argv.slice(2))
if (o.wrong) { console.error(o.wrong + '\n\nnode keeper/keep.js --help tells the rest.'); process.exit(2) }
if (o.help) { console.log(HELP); process.exit(0) }
const root = path.resolve(o.dir ?? path.join(os.homedir(), 'brocast-keeper'))
fs.mkdirSync(root, { recursive: true })

/** One keeper per folder: two would write to the same files. */
const lock = path.join(root, 'running')
function taken () {
  try {
    const pid = Number(fs.readFileSync(lock, 'utf8'))
    if (!pid || pid === process.pid) return false
    process.kill(pid, 0)
    try { return fs.readFileSync(`/proc/${pid}/cmdline`, 'utf8').includes('keep.js') } catch { return process.platform !== 'linux' } // another program has the number by now
  } catch { return false }
}
if (taken()) { console.error('A keeper is already running in ' + root + '. Stop it first, or give this one another folder with --dir.'); process.exit(2) }
fs.writeFileSync(lock, String(process.pid))

/** This computer's key: phones know the keeper by it, so it stays the same from one start to the next. It is no station's key and signs nothing. */
function ownKey () {
  const f = path.join(root, 'keeper.seed')
  try { const s = fs.readFileSync(f, 'utf8').trim(); if (/^[0-9a-f]{64}$/.test(s)) return s } catch {}
  const s = crypto.randomBytes(32).toString('hex')
  fs.writeFileSync(f, s + '\n', { mode: 0o600 })
  return s
}

const mine = room(probe(root), o.share)

class Keeper {
  constructor ({ key, relay }, seed) {
    this.dir = path.join(root, key.slice(0, 16))
    fs.mkdirSync(path.join(this.dir, 'music'), { recursive: true })
    this.first = key
    this.relay = relay
    this.seed = seed
    this.stops = 0
    this.sent = 0 // by engines that have ended since this start
    this.sentNow = 0
    this.told = null
    this.last = null
    this.open()
  }

  /** The station may have moved on to its next key (docs/station-keys.md): that one is kept from then on. */
  open () {
    let now = this.first
    try { const s = fs.readFileSync(path.join(this.dir, 'moved'), 'utf8').trim(); if (/^[0-9a-f]{64}$/.test(s)) now = s } catch {}
    this.key = now
    this.nym = nymText(nymOfKey(b4a.from(now, 'hex')))
  }

  get name () { return this.called ? `${this.called} (${this.nym})` : this.nym }

  async run () {
    while (!ending) {
      const at = Date.now()
      const why = await this.engine().catch((e) => String(e?.message || e))
      this.sent += this.sentNow; this.sentNow = 0
      if (ending) return
      if (why === 'moved') { this.open(); say(`${this.name}: the station goes on under this name. Keeping it.`); continue }
      if (Date.now() - at > STEADY_MS) this.stops = 0
      const wait = again(this.stops++)
      say(`${this.name}: the engine stopped (${why.split('\n')[0].slice(0, 160)}). Starting it again in ${Math.round(wait / 1000)} s.`)
      await sleep(wait)
    }
  }

  /** One engine from start to end; says why it ended. */
  engine () {
    return new Promise((resolve) => {
      const p = this.p = spawn(process.execPath, ['--max-old-space-size=' + Math.round(mine.memory / 1048576), HOST], { stdio: ['ignore', 'inherit', 'pipe', 'pipe'] })
      let why = null
      let errors = ''
      let heard = Date.now()
      const end = (reason) => { why ??= reason; p.kill('SIGKILL') }
      p.stderr.on('data', (d) => { errors = (errors + d).slice(-2000) })
      const quiet = setInterval(() => { if (Date.now() - heard > QUIET_MS && !ending) end('it said nothing for a minute') }, 5000)
      p.on('error', (e) => { why ??= e.message })
      p.on('exit', (code, signal) => { clearInterval(quiet); resolve(why ?? (/^\w*Error.*$/m.exec(errors)?.[0] || (signal ? 'ended by ' + signal : 'code ' + code))) })
      p.stdio[3].on('error', () => {})
      const rpc = new RPC(p.stdio[3], (req) => {
        const body = req.data?.byteLength ? JSON.parse(b4a.toString(req.data)) : {}
        heard = Date.now()
        if (req.command === EV.status) this.status(body)
        else if (req.command === EV.catalog) this.called = String(body.library?.name ?? '').replace(/[\p{C}]/gu, '').slice(0, 40) || null
        else if (req.command === EV.fatal) end(String(body.text))
        else if (req.command === EV.successor && body.from === this.key) { fs.writeFileSync(path.join(this.dir, 'moved'), body.to + '\n'); end('moved') }
        else if (req.command === EV.warning && process.env.VERBOSE) say('  ' + body.text)
      })
      this.call = async (cmd, body) => { const r = rpc.request(cmd); r.send(JSON.stringify(body)); return JSON.parse(b4a.toString(await r.reply())) }
      this.begin().catch((e) => end(String(e?.message || e)))
    })
  }

  async begin () {
    await this.call(CMD.hello, { api: [1] })
    await this.call(CMD.start, {
      seed: this.seed,
      stationKey: this.key,
      relayThrough: this.relay ?? undefined,
      profile: 'keeper',
      maxPeers: Math.floor(mine.phones / 3), // the engine takes three times as many before it ends one
      share: true,
      count: false, // a keeper listens to nothing, so it isn't one of the listeners
      privacy: false,
      blossom: false,
      app: 'keeper',
      dirs: { store: path.join(this.dir, 'store'), music: path.join(this.dir, 'music') },
      storageLimitBytes: Math.round(o.gb * GB),
      bootstrap: process.env.BROCAST_BOOTSTRAP ? JSON.parse(process.env.BROCAST_BOOTSTRAP) : undefined // tests only: a network on this computer
    })
    await this.call(CMD.subscribe, { hz: 0.5 })
  }

  status (s) {
    this.sentNow = s.ledger?.today?.upBytes ?? 0
    const f = facts(s)
    const at = Date.now()
    if (news(f) !== this.told?.news ? at - (this.told?.at ?? 0) > 5000 || f.whole : at - this.told.at > 3600000) {
      say(`${this.name}: ${line(f, monthly())}`)
      this.told = { news: news(f), at }
    }
    const tmp = path.join(this.dir, 'status.json.tmp')
    fs.writeFileSync(tmp, JSON.stringify({ at: new Date().toISOString(), station: this.key, nym: this.nym, name: this.called ?? null, ...f, sentThisMonth: monthly() }, null, 1) + '\n')
    fs.renameSync(tmp, path.join(this.dir, 'status.json'))
  }

  async stop () {
    if (!this.p || this.p.exitCode !== null || this.p.signalCode) return
    const gone = new Promise((resolve) => this.p.on('exit', resolve))
    await Promise.race([this.call?.(CMD.stop, {}).catch(() => {}), sleep(4000)])
    this.p.kill('SIGTERM')
    await Promise.race([gone, sleep(2000).then(() => this.p.kill('SIGKILL'))])
  }
}

let ending = false
async function finish (text, code = 0) {
  if (ending) return
  ending = true
  say(text)
  await Promise.all(keepers.map((k) => k.stop()))
  guard.stop()
  fs.rmSync(lock, { force: true })
  process.exit(code)
}

const sentTotal = () => keepers.reduce((a, k) => a + k.sent + k.sentNow, 0)
const seed = ownKey()
const keepers = o.stations.map((s) => new Keeper(s, seed))
// The month's total is counted even with no limit, for the line it says. A limit reached stays reached until the owner clears it, as for the station.
const sentFile = path.join(root, 'sent.json')
const guard = new EgressGuard({
  capBytes: o.upGb ? o.upGb * GB : Infinity,
  stateFile: sentFile,
  name: 'The keeper',
  sent: sentTotal,
  alert: (level, text) => say(text),
  shutdown: () => { for (const k of keepers) k.p?.kill('SIGKILL'); setImmediate(() => finish('Stopped: the limit of --up-gb is reached.')) }
})
const monthly = () => guard.state.bytes + Math.max(0, sentTotal() - guard.base)
try { guard.start() } catch { fs.rmSync(lock, { force: true }); process.exit(0) }

for (const s of ['SIGINT', 'SIGTERM', 'SIGHUP']) process.on(s, () => finish('Stopping. The music stays in ' + root + ' for next time.'))
if (o.until) setInterval(() => { if (Date.now() > o.until) finish('The last day has passed, so it ends here.') }, 5000).unref()
say(`Keeping ${keepers.map((k) => k.name).join(' and ')} in ${root}: up to ${o.gb} GB${keepers.length > 1 ? ' each' : ''} and ${mine.phones} phones at once.`)
await Promise.all(keepers.map((k) => k.run()))
