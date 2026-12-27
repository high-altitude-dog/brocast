// The keeper's rules and words (keep.js): what it was asked for, what it says, when it tries again, when it ends. No network, no files: tested in
// tools/keep-test.js.

export const HELP = `Keeps a Brocast station's music on air when its own phone or computer is off.

  node keeper/keep.js "brocast://station/…"      the station's link, or its 64-character code; several keep several stations

  --gb 20            the most disk space for each station, in GB (a set takes its size twice)
  --up-gb 900        stop for good after sending this much in a calendar month, in GB. Without it there is no limit
  --until 2026-12-31 end by itself after this day
  --share normal     how much of this computer to use: light, normal, generous, or all for a server that does nothing else
  --dir DIR          where the music goes. Without it: brocast-keeper in your home folder

It needs only the station's public code, never its secret words, and it can't change anything: every piece is checked against the station's signature.
Other listeners can see this computer's network address, as with any phone that shares.`

const LINK = /^brocast:\/\/station\/([0-9a-f]{64})\/?(?:\?(?:[\w=.-]*&)*relay=([0-9a-f]{64})(?:&[\w=&.-]*)?|\?[\w=&.-]*)?$/i

/** A station's link (what its QR code says) or its bare code: { key, relay }, or null. */
export function stationOf (text) {
  const t = String(text ?? '').trim()
  if (/^[0-9a-f]{64}$/i.test(t)) return { key: t.toLowerCase(), relay: null }
  const m = LINK.exec(t)
  return m ? { key: m[1].toLowerCase(), relay: m[2]?.toLowerCase() ?? null } : null
}

/** The last moment of a day written 2026-12-31, on this computer's clock; null if it isn't a day. */
export function endOf (day) {
  const m = /^(\d{4})-(\d\d)-(\d\d)$/.exec(day)
  if (!m) return null
  const d = new Date(+m[1], +m[2] - 1, +m[3], 23, 59, 59, 999)
  return d.getMonth() === +m[2] - 1 && d.getDate() === +m[3] ? d.getTime() : null
}

/** What was asked for, or { wrong: what to say }. */
export function asked (argv, now = Date.now()) {
  const o = { stations: [], dir: null, gb: 20, upGb: null, until: null, share: 'normal', help: false }
  const wrong = (text) => ({ wrong: text })
  for (let i = 0; i < argv.length; i++) {
    const a = argv[i]
    if (a === '--help' || a === '-h') { o.help = true; continue }
    if (!a.startsWith('--')) {
      const s = stationOf(a)
      if (!s) return wrong(`"${a.slice(0, 80)}" isn't a station. A station's link starts with brocast://station/ and has 64 letters and digits after it.`)
      if (!o.stations.some((x) => x.key === s.key)) o.stations.push(s)
      continue
    }
    const v = argv[++i]
    if (v === undefined || v.startsWith('--')) return wrong(`${a} needs something after it.`)
    if (a === '--dir') o.dir = v
    else if (a === '--gb' || a === '--up-gb') {
      const n = Number(v)
      if (!(n >= 1)) return wrong(`${a} is a number of GB, 1 or more.`)
      if (a === '--gb') o.gb = n; else o.upGb = n
    } else if (a === '--until') {
      o.until = endOf(v)
      if (o.until === null) return wrong('--until is a day, written like 2026-12-31.')
      if (o.until < now) return wrong(`${v} has passed.`)
    } else if (a === '--share') {
      if (!Object.hasOwn(SHARE, v)) return wrong('--share is light, normal, generous or all.')
      o.share = v
    } else return wrong(`There is no ${a}.`)
  }
  if (!o.help && !o.stations.length) return wrong('Which station? Give its link, brocast://station/… (in Brocast: Share, or the station\'s QR code).')
  return o
}

/** The part of the computer's memory it may take, and the most phones at once. */
const SHARE = { light: [0.05, 24], normal: [0.1, 64], generous: [0.25, 128], all: [0.6, 192] }
const MB = 1048576
/**
 * How many phones at once, and the engine's memory, in bytes. Measured 27 Dec 2026 with ten engines fetching at once: 130 MB alone, 0.4 MB more for each;
 * 1 MB is counted. Nobody has tried more than 20 yet, so the most is a guess on the safe side.
 */
export function room ({ memTotal, memAvailable }, share = 'normal') {
  const [part, most] = SHARE[share]
  const memory = Math.max(256 * MB, Math.min(part * memTotal, 0.6 * memAvailable))
  return { memory, phones: Math.max(12, Math.min(most, Math.floor(memory / MB) - 130)) }
}

/** How long to wait before the engine is started again, after [n] stops in a row: 1 s, 2 s, 4 s … up to 5 minutes. */
export const again = (n) => Math.min(300000, 1000 * 2 ** Math.min(n, 9))
/** It ran this long: the stops before it no longer count. */
export const STEADY_MS = 600000
/** The engine tells its state every 2 s. Quiet for this long, it hangs. */
export const QUIET_MS = 60000

const size = (b) => b >= 1e9 ? (b / 1e9).toFixed(1) + ' GB' : Math.round(b / 1e6) + ' MB'
const of = (n, one, many) => n === 1 ? '1 ' + one : n + ' ' + many

/** The engine's status in the few facts that matter here. */
export function facts (s) {
  const sets = s?.library?.sets ?? []
  const here = sets.filter((x) => x.state === 'built').length
  return {
    phase: s?.phase ?? 'starting',
    sets: sets.length,
    here,
    whole: sets.length > 0 && here === sets.length,
    pct: sets.length ? Math.floor(sets.reduce((a, x) => a + x.pct, 0) / sets.length) : 0,
    back: sets.filter((x) => x.state === 'held-back').length,
    diskFull: s?.space?.state === 'full',
    connected: s?.swarm?.connected ?? 0,
    station: s?.station?.off ? 'off' : s?.station?.connected ? 'here' : 'away',
    edition: s?.library?.edition ?? null
  }
}

/** Changes whenever there is something new to tell: how many sets, whether the station itself is there, room. Not for each phone that comes or goes. */
export const news = (f) => [f.phase === 'finding station' || !f.sets ? f.phase : 'sets', f.here, f.sets, f.back, f.diskFull, f.station].join()

/** One line for the person who runs it. [sent]: bytes this month. */
export function line (f, sent = 0) {
  if (!f.sets) {
    return f.phase === 'finding station'
      ? 'Looking for the station. The first time, its phone has to be on, on Wi-Fi, with Brocast open.'
      : 'Found it. Getting the list of its sets.'
  }
  const music = f.whole ? (f.here === 1 ? 'The only set is here' : f.here === 2 ? 'Both sets are here' : `All ${f.here} sets are here`) : `${f.here} of ${f.sets} sets are here, ${f.pct} % of the music`
  const who = f.station === 'off' ? 'The station is off air by its owner\'s choice.'
    : f.station === 'here' ? 'The station itself is connected.'
      : f.whole ? 'The station itself is away; its music goes on from here.' : 'The station itself is away; the rest comes from other listeners, if they have it.'
  const room = f.back ? ` ${of(f.back, 'set doesn\'t', 'sets don\'t')} fit: allow more with --gb.` : f.diskFull ? ' The disk is nearly full, so nothing more is kept until there is room.' : ''
  return `${music}. ${who}${room} ${of(f.connected, 'phone', 'phones')} connected, ${size(sent)} sent this month.`
}
