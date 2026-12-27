// Which source a block comes from (BL-045; design: pears-spike docs/desktop-seeder.md "Seeding priority"). Two questions, answered apart:
//  - Which of those who hold it: the cheapest (RANK). hedge.js puts that to Hypercore, block by block.
//  - Whether to ask now, or leave it to a neighbour (verdict). Phones on one Wi-Fi that all want a set each used to fetch the whole of it through
//    the same uplink. Now every block has one phone among them to bring it in, and the others take it from that phone over the Wi-Fi. The phones
//    needn't talk about it: each works out the same lot from the keys. The same rule spares the station: phones that can reach each other split
//    a new set between them, so the station sends about one copy to the group, not one each.
// Music that will be heard within HEAD_S is never left to anyone. Nor does a neighbour that brings nothing hold a phone up: see the worklet's
// fetchMore(), which stops counting on it. Pure and Bare-compatible, no imports.

/**
 * The kinds of source, cheapest first. The order is the design's priorities: never spend another listener's paid data while anything else will do;
 * then not the station's paid traffic; then as little of a shared uplink as possible; then speed. Two steps of our own: a listener comes before the
 * station, whose upload serves everyone, and one that has been slow comes after those that aren't.
 */
export const KINDS = ['local', 'hairpin', 'listener', 'station', 'crowded', 'slow', 'relayed', 'billed', 'metered']
export const RANK = Object.fromEntries(KINDS.map((k, i) => [k, i]))

export const CROWD_FROM = 5 // this many neighbours on its own network: a phone says its uplink is shared
const BILLED_S = [120, 300] // the station's paid traffic only for music due within this many seconds; each phone's lot for the block says where between
const METERED_S = [60, 120] // and another listener's paid data

/** On the same Wi-Fi for certain: these ranges aren't given out by mobile networks. 10.x may be either, 100.64/10 is an operator's. */
const surelyLocal = (h) => /^(192\.168\.|172\.(1[6-9]|2\d|3[01])\.|169\.254\.|127\.|::1|fe80|f[cd])/i.test(String(h || '').replace(/^::ffff:(?=\d+\.)/i, ''))
const operators = (h) => /^(::ffff:)?100\.(6[4-9]|[7-9]\d|1[01]\d|12[0-7])\./i.test(h || '')

/**
 * What kind of source a connected peer is. path: as mesh.js records it; host: its address; mine: this phone's public address; seed: one of the
 * station's own (the catalog says); billed: its traffic costs the station money (the catalog says); net: what the peer says of its own link in its
 * hello, { m: on mobile data, c: shared uplink }, so a lie costs only the liar; slow: as measured here; near: the app says it's on this phone's own Wi-Fi.
 */
export function kindOf ({ path, host, mine, seed = false, billed = false, net = null, slow = false, near = false }) {
  const local = path === 'lan' && !operators(host)
  if (net?.m && !(local && (near || surelyLocal(host)))) return 'metered'
  if (local) return 'local'
  if (billed && seed) return 'billed'
  if (path === 'relayed') return 'relayed'
  if (mine && host === mine) return 'hairpin' // the same public address, but not over the Wi-Fi: the router turns it round (a guest network does)
  if (slow) return 'slow'
  if (seed) return 'station'
  return net?.c ? 'crowded' : 'listener'
}

const mix = (h) => { h = Math.imul(h ^ (h >>> 16), 0x85ebca6b); h = Math.imul(h ^ (h >>> 13), 0xc2b2ae35); return (h ^ (h >>> 16)) >>> 0 }
/** A key as one number, for lot(). */
export const word = (hexKey) => parseInt(String(hexKey).slice(0, 8), 16) >>> 0
/** The lot, 0 to 2^32 - 1, that key word [k] draws for block [i] of the core with key word [core]: the same on every phone, and different for each block. */
export const lot = (k, core, i) => mix((k ^ mix((core + Math.imul(i + 1, 0x9e3779b1)) | 0)) | 0)

/** Whether a paid source ([rank]) may be asked for music due in [dueS], given this phone's lot for it: the highest lot asks first, and the others find it there. */
export function mayPay (rank, dueS, myLot) {
  if (rank < RANK.billed) return true
  const [from, to] = rank === RANK.metered ? METERED_S : BILLED_S
  return dueS <= from + (to - from) * (myLot / 0x100000000)
}

/**
 * Whether to ask for block [i] of core word [core] now. dueS: seconds until it's heard (Infinity if it isn't due); best: the rank of the cheapest
 * who holds it (Infinity: nobody known); friends: neighbours who pass on what they fetch, [{ rank, w, k }]; me: this phone's key word; shares:
 * whether others can take blocks from this phone (if not, no one waits for it, so all the blocks are the others' to bring).
 * Returns { ask: 'yes' }, { ask: 'none' } (nobody known to hold it), { ask: 'save' } (only paid sources, and it isn't needed yet), or
 * { ask: 'wait', for: k }. Waiting is always for a higher lot, so phones can't wait for each other in a ring.
 */
export function verdict ({ core, i, dueS, best, friends, me, shares, headS = 60 }) {
  if (best === Infinity) return { ask: 'none' }
  if (best <= RANK.hairpin) return { ask: 'yes' }
  if (best >= RANK.billed) return { ask: mayPay(best, dueS, lot(me, core, i)) ? 'yes' : 'save' }
  if (dueS < headS) return { ask: 'yes' }
  let top = shares ? lot(me, core, i) : -1
  let who = null
  for (const f of friends) {
    if (f.rank >= best) continue // no cheaper to take it from them
    const l = lot(f.w, core, i)
    if (l > top) { top = l; who = f.k }
  }
  return who === null ? { ask: 'yes' } : { ask: 'wait', for: who }
}

/** Seconds until block [i] of set [s] is heard, by the due list [{ s, inS }]: 0 or less while it plays, Infinity if it isn't due. */
export function dueIn (due, s, i, bs) {
  for (const d of due) if (d.s === s && d.inS + (i + 1) * bs > 0) return d.inS + i * bs
  return Infinity
}

/**
 * How fast each source has lately been: the time a block takes from asking to arriving, evened out. The worklet
 * keeps about 16 s of music on its way, so SLOW_MS a block is four times as fast as it plays; one that takes longer is slow, for a minute.
 */
export const SLOW_MS = 4000
export class Pace {
  constructor ({ now = () => Date.now(), holdMs = 60000 } = {}) { this.now = now; this.holdMs = holdMs; this.of = new Map() }

  /** A block that another had to be asked for after [ms]. */
  late (k, ms) { this.took(k, Math.max(2 * ms, 1.2 * SLOW_MS)) }

  took (k, ms) {
    let p = this.of.get(k)
    if (!p || this.now() - p.at > this.holdMs) this.of.set(k, p = { ms, n: 0, at: 0, slow: false })
    p.ms += (ms - p.ms) * 0.3
    p.n++
    p.at = this.now()
    p.slow = p.n >= 3 && p.ms > SLOW_MS
    if (this.of.size > 500) for (const [x, q] of this.of) if (this.now() - q.at > this.holdMs) this.of.delete(x)
  }

  slow (k) { const p = this.of.get(k); return !!p && p.slow && this.now() - p.at < this.holdMs }
}
