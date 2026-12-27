// Addresses as networks, for rules that must hold however many keys one person makes. No imports: Bare-compatible.

/** Private, CGNAT (100.64/10) or loopback: a connection to one of these did not cross the public internet. */
export const isPrivate = (h) => /^(10\.|127\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.|100\.(6[4-9]|[7-9]\d|1[01]\d|12[0-7])\.|::1|f[cd]|fe80)/.test(h || '')

const four = (h) => {
  const m = /^(?:::ffff:)?(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$/i.exec(String(h || ''))
  return m && m.slice(1).every((x) => x < 256) ? ((m[1] << 24) | (m[2] << 16) | (m[3] << 8) | m[4]) >>> 0 : null
}
/** A local network as the app names it, "192.168.43.0/24", for [inNets]; null if it isn't one, or is too wide to be a Wi-Fi. */
export function net4 (text) {
  const [h, n] = String(text).split('/')
  const a = four(h); const bits = Number(n)
  if (a === null || !Number.isInteger(bits) || bits < 8 || bits > 30 || !isPrivate(h)) return null
  const mask = (0xffffffff << (32 - bits)) >>> 0
  return { a: (a & mask) >>> 0, mask }
}
/** Whether address [host] is in one of [nets]. */
export const inNets = (host, nets) => { const a = four(host); return a !== null && nets.some((n) => ((a & n.mask) >>> 0) === n.a) }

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
