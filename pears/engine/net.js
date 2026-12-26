// Addresses as networks, for rules that must hold however many keys one person makes. No imports: Bare-compatible.

/** Private, CGNAT (100.64/10) or loopback: a connection to one of these did not cross the public internet. */
export const isPrivate = (h) => /^(10\.|127\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.|100\.(6[4-9]|[7-9]\d|1[01]\d|12[0-7])\.|::1|f[cd]|fe80)/.test(h || '')

/**
 * The network of an address, as one word, or null if there is none. v4: how many of its four numbers count; v6: how many hex digits of its 32.
 * On the same local network each address is its own; everyone who comes through a relay is one, because they can't be told apart.
 */
export function networkOf (host, path, { v4 = 3, v6 = 14 } = {}) {
  if (path === 'relayed') return 'relayed'
  if (!host) return null
  const h = String(host).replace(/^::ffff:(?=\d+\.)/i, '').replace(/%.*$/, '').toLowerCase()
  if (isPrivate(h)) return 'lan ' + h
  if (!h.includes(':')) return 'v4 ' + h.split('.').slice(0, v4).join('.')
  const [a, b] = h.split('::')
  const left = a ? a.split(':') : []
  const right = b ? b.split(':') : []
  const all = h.includes('::') ? [...left, ...Array(Math.max(0, 8 - left.length - right.length)).fill('0'), ...right] : left
  return 'v6 ' + all.map((x) => x.padStart(4, '0')).join('').slice(0, v6)
}
