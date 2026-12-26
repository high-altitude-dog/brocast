// Duplicate blocks (steps 1 and 2: 55 to 68% extra on a phone with two sources). Hypercore 11's replicator "hotswaps":
// every block in flight is a candidate, and any peer with fewer than max(16, maxInflight / 2) requests in flight asks
// for it too. Our fetch keeps about 4 blocks in flight, so a second peer is never busy and re-requests nearly every
// block; the loser is cancelled, but a 4 s block (~72 KB) is usually already on the wire. Read from hypercore 11.40's
// lib/replicator.js and lib/hotswap-queue.js; these are private methods, so pin the version and re-check on upgrade.
//   mode 'default': Hypercore as shipped.   'off': never hotswap (a block on a stalled peer waits for our timeout).
//   'delayed' (default here): hedge only blocks that have been in flight for afterMs, so a stalled peer still loses them.

//
// steer (BL-045): Hypercore gives each block to whichever peer that holds it comes up first, at random. With steer(core, ...) the cheapest one that
// holds it and has room gets it instead (cost.js says what's cheap); equals still take turns, which spreads the load.

export function hedge (core, { mode = 'delayed', afterMs = 1000, rank = null, late = null } = {}) {
  const r = core.replicator
  if (!r || mode === 'default') return
  if (mode === 'off') { r._updateHotswap = () => {}; return }
  const q = r.hotswaps
  const add = q.add.bind(q)
  q.add = (b) => { if (b.inflight.length === 1) b.firstSentAt = Date.now(); add(b) }
  r._updateHotswap = (peer) => {
    const max = peer.getMaxHotswapInflight()
    if (!peer.isActive() || peer.inflight >= max) return
    const now = Date.now()
    for (const b of q.pick(peer)) {
      const first = b.inflight[0]?.peer
      const dearer = rank && first ? rank(peer) > rank(first) : false
      if (now - (b.firstSentAt ?? now) < (dearer ? DEARER * afterMs : afterMs)) continue // the loser's copy is often sent all the same: not lightly, if it costs more
      if (late && first && b.lateSaid !== b.firstSentAt) { b.lateSaid = b.firstSentAt; late(first, now - b.firstSentAt) }
      if (peer._requestBlock(b) === false) continue
      peer.stats.hotswaps++
      r.stats.hotswaps++
      if (peer.inflight >= max) break
    }
  }
  // Hotswaps are otherwise checked only when a message arrives, so look again while blocks are in flight.
  const t = setInterval(() => {
    if (r.peers.length < 2 || r._blocks.isEmpty()) return
    for (const peer of r.peers) r._updateHotswap(peer)
  }, Math.max(200, afterMs / 4))
  t.unref?.()
  core.once('close', () => clearInterval(t))
}
const DEARER = 3

/**
 * rank(peer): how dear a replicator peer is, lowest first; may(index, rank): whether so dear a one may be asked for this block at all. A block no one
 * may be asked for stays queued until someone else can give it, or its get() times out. If Hypercore's private methods aren't as expected (an
 * upgrade), nothing is changed. Returns whether it took hold.
 */
export function steer (core, { rank, may = () => true }) {
  const r = core.replicator
  if (!r || typeof r._updatePeer !== 'function' || !Array.isArray(r.peers)) return false
  const asks = new WeakMap() // peer -> its own _requestBlock
  const free = (x) => x.isActive() && x.remoteUploading && x.inflight < x.getMaxInflight()
  const has = (b, x) => b.inflight.some((q) => q.peer === x)
  const take = (peer) => {
    if (asks.has(peer) || typeof peer._requestBlock !== 'function') return
    const own = peer._requestBlock.bind(peer)
    asks.set(peer, own)
    peer._requestBlock = (b) => {
      const mine = rank(peer)
      if (r.peers.length > 1) {
        const cheaper = []
        for (const x of r.peers) if (x !== peer) { const c = rank(x); if (c < mine) cheaper.push([c + Math.random() / 2, x]) }
        cheaper.sort((a, b) => a[0] - b[0])
        // One that doesn't hold it refuses, and is told of the interest, so it says when it has it.
        for (const [, x] of cheaper) { take(x); if (asks.has(x) && free(x) && !has(b, x) && may(b.index, rank(x)) && asks.get(x)(b) === true) return true }
      }
      return may(b.index, mine) ? own(b) : false
    }
  }
  const update = r._updatePeer.bind(r)
  r._updatePeer = (peer) => { take(peer); return update(peer) }
  return true
}

/** Whether replicator peer [x] can give block [i] now, as far as it has said. If it hasn't got it, it's asked to say when it has. */
const NOTE = { addWant () {}, removeWant () {}, wants: null }
export function holds (x, i) {
  if (!x.isActive() || !x.remoteUploading) return false
  if (x._remoteHasBlock(i)) return true
  if (typeof x._maybeWant === 'function') x._maybeWant(i, NOTE)
  return false
}

/** The first block from [i] on that one of replicator peers [list] holds, or Infinity. */
export function nextHeld (list, i) {
  let next = Infinity
  for (const x of list) {
    if (!x.isActive() || !x.remoteUploading) continue
    const n = x._remoteHasBlock(i) ? i : x.remoteBitfield.findFirst(true, i)
    if (n >= i && n < next) next = n
  }
  return next
}
