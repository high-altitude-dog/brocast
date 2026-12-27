// Every message a peer can send goes through [guarded], so that nothing it says can end the engine.
//
// Protomux closes a connection when a message can't be read. But safety-catch, which it uses for that, throws the errors a programmer makes again
// where nobody can catch them, and JSON.parse on a stranger's bytes gives just that kind (SyntaxError), as does a handler tripping over a strange
// value (TypeError). One bad message from anyone then stopped the engine, on phones and on the station (found by attack-test.js, 26 Dec 2026).
// Hypercore's own channel has the same trouble and a worse one: see [shield]. Its code stays as it is; this stands in front of it.
// tools/hypercore-fuzz.js tries both. Run it after every update of hypercore or protomux.
// Bare-compatible, no imports.

/** What handlers have tripped over. onfault(text): told of each, for the log; it's this code that is wrong then, or a peer that is trying things. */
export const faults = { n: 0, onfault: null }

/** The kinds that safety-catch throws again. */
const programmers = (e) => e instanceof TypeError || e instanceof SyntaxError || e instanceof ReferenceError || e instanceof EvalError || e instanceof RangeError || e instanceof URIError ||
  e?.code === 'ERR_ASSERTION' || e?.name === 'AssertionError'
/** The same error, of a kind that only ends the connection. */
const plain = (e) => programmers(e) ? new Error('a message that makes no sense: ' + String(e.message).slice(0, 80)) : e

const fault = (e) => { faults.n++; try { faults.onfault?.(String(e?.stack || e).slice(0, 300)) } catch {} }

/**
 * For channel.addMessage. A message that can't be read ends that connection and no more; a handler that fails costs that message.
 */
export const guarded = ({ encoding, onmessage }) => ({
  encoding: {
    preencode: (s, m) => encoding.preencode(s, m),
    encode: (s, m) => encoding.encode(s, m),
    decode (s) { try { return encoding.decode(s) } catch (e) { throw plain(e) } }
  },
  onmessage (m, ch) {
    try {
      const r = onmessage(m, ch)
      if (typeof r?.catch === 'function') r.catch(fault)
    } catch (e) { fault(e) }
  }
})

// The largest numbers a Hypercore message may hold here. A set has at most 100,000 blocks (safe.js), a catalog one per edition; honest peers ask
// for up to 2^21 blocks at a time, whatever there is. Fields that aren't named are byte counts and request ids.
const MOST = { index: 2 ** 22, start: 2 ** 22, length: 2 ** 22, remoteLength: 2 ** 22, nodes: 2 ** 22 }
const MOST_ELSE = 2 ** 50
const MOST_HELD = 2 ** 20 // blocks a peer can say it has: Hypercore writes down every one

/** Whether the numbers in a Hypercore message could be about one of our cores. */
export function fits (m, depth = 0) {
  if (m === null || typeof m !== 'object' || ArrayBuffer.isView(m)) return true
  if (depth > 5) return false
  if (Array.isArray(m)) return m.every((x) => fits(x, depth + 1))
  if (depth === 0 && ('drop' in m || 'bitfield' in m) && m.start + (m.length ?? 0) > MOST_HELD) return false
  for (const k in m) {
    const v = m[k]
    if (typeof v === 'number' ? !(v >= 0 && v <= (MOST[k] ?? MOST_ELSE)) : !fits(v, depth + 1)) return false
  }
  return true
}

const shielded = new WeakSet()

/**
 * Stands between a connection's Protomux and Hypercore, whose channel anyone who knows a core's key can open, so every listener. Without it one
 * message of 11 bytes ("I have 2^40 blocks") froze the engine for 16 s and took 1.4 GB, and a request for block 2^53 ended it (both measured,
 * hypercore 11, 26 Dec 2026). Call it before the store replicates. A message out of bounds, or one that Hypercore trips over, ends the connection.
 * muted(discoveryKey): whether nothing of that core goes out over this connection, as on a phone that shares with its own Wi-Fi only. The other side
 * is told so in Hypercore's own words (uploading: false), so it doesn't ask; if it asks all the same, it hears nothing.
 */
export function shield (mux, muted = () => false) {
  if (shielded.has(mux)) return mux
  shielded.add(mux)
  const create = mux.createChannel.bind(mux)
  mux.createChannel = (o) => create(o?.protocol !== 'hypercore/alpha' || !o.messages ? o : { ...o, messages: o.messages.map((m, i) => watched(m, i === REQUEST, () => muted(o.id))) })
  return mux
}

const REQUEST = 1 // its place among Hypercore's messages; the first, sync, is known by its field. near-test.js finds out if an update changes either
const watched = (o, request, muted) => ({
  ...o,
  encoding: {
    preencode: (s, m) => o.encoding.preencode(s, said(m, muted)),
    encode: (s, m) => o.encoding.encode(s, said(m, muted)),
    decode (s) {
      let m
      try { m = o.encoding.decode(s) } catch (e) { throw plain(e) }
      if (!fits(m)) throw new Error('a Hypercore message with numbers out of bounds')
      return m
    }
  },
  onmessage (m, ch) {
    if (request && muted()) return
    try {
      const r = o.onmessage(m, ch)
      return typeof r?.then === 'function' ? r.then(null, (e) => { throw plain(e) }) : r
    } catch (e) { throw plain(e) }
  }
})

const said = (m, muted) => m?.uploading === true && muted() ? { ...m, uploading: false } : m
