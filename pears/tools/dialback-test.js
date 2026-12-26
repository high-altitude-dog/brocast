// Dial-back's rules (engine/dialback.js, BL-036) against a made-up swarm and clock: no network, no sound, under 1 s.
// Usage: node tools/dialback-test.js. Early failure: an import error, or no PASS line within 5 s.
import b4a from 'b4a'
import { DialBack, DIALBACK } from '../engine/dialback.js'

const ok = (c, w) => { console.log((c ? 'PASS ' : 'FAIL ') + w); if (!c) process.exitCode = 1 }
const key = (n) => b4a.alloc(32, n)
const hex = (k) => b4a.toString(k, 'hex')

function rig (o = {}) {
  const r = { t: 1e6, timers: [], joined: [], left: [], log: [] }
  r.swarm = { peers: new Map(), connections: new Set(), maxPeers: 8, suspended: false, destroyed: false, joinPeer: (k) => r.joined.push([r.t, hex(k)]), leavePeer: (k) => r.left.push(hex(k)) }
  r.d = new DialBack({
    swarm: r.swarm, now: () => r.t, rnd: () => 0, log: (x) => r.log.push(x),
    setTimer: (f, ms) => { const x = { f, at: r.t + ms }; r.timers.push(x); return x },
    clearTimer: (x) => { r.timers = r.timers.filter((y) => y !== x) }, ...o
  })
  r.run = (ms) => {
    const end = r.t + ms
    for (;;) {
      const x = r.timers.filter((y) => y.at <= end).sort((a, b) => a.at - b.at)[0]
      if (!x) break
      r.timers = r.timers.filter((y) => y !== x); r.t = Math.max(r.t, x.at); x.f()
    }
    r.t = end
  }
  r.link = (n) => { const c = { remotePublicKey: key(n) }; r.swarm.connections.add(c); return c }
  return r
}

{
  const r = rig(); r.d.knock(key(1)); r.run(DIALBACK.waitMs - 1)
  ok(r.joined.length === 0, 'no dial before the wait is over')
  r.run(1000)
  ok(r.joined.length === 1 && r.joined[0][1] === hex(key(1)), 'then the knocker is dialled')
  r.link(1); r.run(5000)
  ok(r.d.stats.linked === 1 && r.left.length === 1 && r.timers.length === 0, 'a link that lasts counts, the explicit peer is let go, and no timer is left')
}
{
  const r = rig(); r.d.knock(key(1)); r.link(1); r.run(60000)
  ok(r.joined.length === 0 && r.d.knocks.size === 0, 'a knocker that got through by itself is not dialled')
}
{
  const r = rig(); r.d.skip.add(hex(key(2))); r.d.knock(key(2)); r.run(60000)
  ok(r.joined.length === 0, 'the station is never dialled back')
  const b = rig({ refused: () => true }); b.d.knock(key(3)); b.run(60000)
  ok(b.joined.length === 0, 'nor a blocked peer')
}
{
  const r = rig()
  for (let i = 0; i < 6 * 60; i++) { r.d.knock(key(1)); r.run(10000) } // an hour of knocks from a peer that can't be reached
  const gaps = r.joined.slice(1).map((x, i) => x[0] - r.joined[i][0])
  ok(r.joined.length >= 4 && r.joined.length <= 8 && gaps.every((g, i) => i === 0 || g >= gaps[i - 1] - 15000), 'an unreachable knocker is dialled ever less often: ' + r.joined.length + ' dials in an hour')
}
{
  const r = rig()
  for (let i = 0; i < 1000; i++) { const k = b4a.alloc(32); k.writeUInt32LE(i, 0); r.d.knock(k); r.run(100) }
  ok(r.d.knocks.size <= DIALBACK.maxKnocks && r.joined.length <= 100000 / DIALBACK.gapMs, 'a flood of made-up keys: ' + r.d.knocks.size + ' remembered, ' + r.joined.length + ' dials in 100 s')
}
{
  const r = rig(); r.d.knock(key(1)); r.run(14000); r.d.failed(hex(key(1)), 'PEER_NOT_FOUND'); r.d.knock(key(1)); r.run(20 * 60000)
  ok(r.joined.length === 1, 'a knocker that is not on the DHT is left alone for ' + DIALBACK.maxMs / 60000 + ' min')
}
{
  const r = rig(); r.swarm.maxPeers = 1; r.link(9); r.d.knock(key(1)); r.run(60000)
  ok(r.joined.length === 0, 'no dial with no room')
  const s = rig(); s.d.knock(key(1)); s.run(14000); s.t -= 3600000; s.run(3700000)
  ok(s.d.active === null, 'a wall clock set back an hour does not hold a dial open')
}
console.log(process.exitCode ? 'FAILED' : 'ALL PASSED')
