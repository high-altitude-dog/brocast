// Made-up links between Gossip nodes, for tests without a network: what one side sends, the other's own handlers get, a moment later.
// link(a, b, { groupA, groupB, delay }): b as a sees it is on network groupB, and the other way round. a dialled b.
import b4a from 'b4a'

export const later = (ms) => new Promise((resolve) => setTimeout(resolve, ms))

/** One side's end: its messages in the order they were registered, as Protomux numbers them. */
const side = (key, group, out) => ({ conn: { remotePublicKey: b4a.from(key, 'hex'), isInitiator: out }, group, messages: [], opts: null, closed: false, bytes: 0, sent: 0 })

/** onsend(bytes, message number) sees every message, encoded and decoded as it would be on the wire. delay null: at once, for big simulations. */
export function link (a, b, { keyA, keyB, groupA = 'v4 1.1', groupB = 'v4 2.2', delay = 0, onsend = () => {} }) {
  const A = side(keyB, groupB, true)
  const B = side(keyA, groupA, false)
  const channel = (s, o) => ({
    addMessage ({ encoding, onmessage }) {
      const i = s.messages.push(onmessage) - 1
      return {
        send: (m) => {
          const st = { start: 0, end: 0, buffer: null }
          encoding.preencode(st, m); st.buffer = b4a.alloc(st.end); encoding.encode(st, m)
          s.bytes += st.end; s.sent++; onsend(st.end, i)
          const deliver = () => { if (o.closed || s.closed) return; o.messages[i]?.(encoding.decode({ start: 0, end: st.end, buffer: st.buffer })) }
          if (delay === null) queueMicrotask(deliver)
          else setTimeout(deliver, delay)
        }
      }
    },
    open () {},
    cork () {},
    uncork () {},
    close () { if (s.closed) return; s.closed = true; s.opts.onclose() }
  })
  for (const [g, s, o] of [[a, A, B], [b, B, A]]) {
    g.attach(s.conn, (opts) => { s.opts = opts; return channel(s, o) })
    s.link = g.lastLink
    s.link.group = s.group
  }
  A.opts.onopen(); B.opts.onopen()
  return { a: A, b: B, close () { for (const s of [A, B]) { s.closed = true; s.opts.onclose() } } }
}
