// A small Blossom client (blossom-design.md §4.2, §5) and the rule for when a phone may use it (§5.1, §5.2).
// Ported from the Blossom spike (spike/lib/blossom.js + thin.js; steps 11–13 on five real servers), with the push rules those runs taught.
//
// fetch is always injected: bare-fetch (Apache-2.0) in the worklet, the global fetch on Node. Server URLs only ever come from the
// signed catalog or the station's --blossom config at runtime; none are written here.
// Phone side: GET/HEAD by hash, no auth ever, User-Agent "Brocast", the SHA-256 checked before any byte is used.
// Station side: BUD-06 preflight, BUD-13 PUT /<sha256> falling back to BUD-02 PUT /upload, a no-auth HEAD check afterwards (the real
// judge: two servers said 200 at preflight, then refused the PUT), and BUD-12 DELETE. Every token is scoped to one server
// and one blob. Learnt on real servers (handoff-main.md §5):
//   - a timeout or a dropped connection means "maybe stored" (one server stored an upload whose answer never came): HEAD before retrying;
//   - 200/201, 409 and "400 already got that file" all mean present;
//   - Authorization in base64url first, standard base64 on a 401/400 that mentions base64 or padding, remembered per server + endpoint;
//   - a fresh upload may 404 on HEAD for a moment (seen on one server): HEAD at 0, 2, 5 and 15 s before calling it not public.
import { sha256 } from '@noble/hashes/sha2.js'
import { authToken, authHeader, hostOf } from './nostr.js'

export const UA = 'Brocast'
export const GET_TIMEOUT_MS = 20000
export const PUT_TIMEOUT_MS = 120000
export const HEAD_AT_S = [0, 2, 5, 15] // after an upload, HEAD at these times (s) until the blob is public
const shaHex = (b) => Buffer.from(sha256(b)).toString('hex')
const base = (server) => String(server).replace(/\/+$/, '')
const wait = (ms) => new Promise((resolve) => setTimeout(resolve, ms))
const hostSafe = (server) => { try { return hostOf(server) } catch { return String(server) } }
const lengthOf = (r) => { const v = r.headers.get('content-length'); return v == null || v === '' ? null : Number(v) }

export class BlossomError extends Error {
  constructor (status, reason, server) {
    super((server ? hostSafe(server) + ': ' : '') + status + (reason ? ' ' + reason : ''))
    this.status = status
    this.reason = reason
  }
}

/**
 * One request. The timeout rejects with BlossomError('timeout') whether or not this fetch honours AbortSignal (bare-fetch may not),
 * and aborts it where it can. No cookies, no referrer, redirects followed.
 */
async function call (fetch, url, { method = 'GET', headers = {}, body, timeoutMs = GET_TIMEOUT_MS } = {}) {
  const ctl = typeof AbortController === 'function' ? new AbortController() : null
  let timer
  const late = new Promise((resolve, reject) => {
    timer = setTimeout(() => { reject(new BlossomError('timeout', method + ' after ' + timeoutMs + ' ms')); if (ctl) ctl.abort() }, timeoutMs)
  })
  try {
    const opts = { method, headers: { 'User-Agent': UA, ...headers }, body, redirect: 'follow', credentials: 'omit', referrerPolicy: 'no-referrer' }
    if (ctl) opts.signal = ctl.signal
    return await Promise.race([fetch(url, opts), late])
  } finally { clearTimeout(timer) }
}

// A refusal's reason: the X-Reason header (BUD-01), else the start of the body. Read once per response.
const reasons = new WeakMap()
async function reasonOf (r) {
  if (reasons.has(r)) return reasons.get(r)
  let why = r.headers.get('x-reason') || ''
  if (!why && r.status >= 400 && typeof r.text === 'function') { try { why = String(await r.text()).slice(0, 200) } catch {} }
  reasons.set(r, why)
  return why
}

// ---- phone side ----

/** GET /<sha256>[.ext], no auth; the bytes only if their SHA-256 is [sha] (and the length [size], when given). */
export async function getBlob (fetch, server, sha, { ext, size, maxBytes = 32 * 1024 * 1024, timeoutMs } = {}) {
  const r = await call(fetch, `${base(server)}/${sha}${ext ? '.' + ext : ''}`, { timeoutMs }) // v3 chunks: no extension
  if (!r.ok) throw new BlossomError(r.status, await reasonOf(r), server)
  const len = lengthOf(r)
  if (len != null && Number.isFinite(len) && len > maxBytes) throw new BlossomError('too-big', len + ' bytes', server)
  const buf = Buffer.from(await r.arrayBuffer())
  if (buf.length > maxBytes) throw new BlossomError('too-big', buf.length + ' bytes', server)
  if (size != null && buf.length !== size) throw new BlossomError('size', buf.length + ' != ' + size, server)
  if (shaHex(buf) !== sha) throw new BlossomError('mismatch', null, server)
  return buf
}

/** HEAD /<sha256>, no auth: { ok, status, length (null if not sent), reason }. Used by the phone and by the station's Check servers. */
export async function headBlob (fetch, server, sha, { ext, timeoutMs } = {}) {
  const r = await call(fetch, `${base(server)}/${sha}${ext ? '.' + ext : ''}`, { method: 'HEAD', timeoutMs })
  return { ok: r.ok, status: r.status, length: lengthOf(r), reason: r.headers.get('x-reason') }
}

/** The order a phone tries servers in for chunk [index]: spread by hash(phone key ‖ index ‖ server), so phones don't all hit the first. */
export function serverOrder (servers, phoneKey, index) {
  return servers
    .map((s) => ({ s, h: shaHex(Buffer.concat([Buffer.from(phoneKey), Buffer.from(String(index)), Buffer.from(s)])) }))
    .sort((a, b) => (a.h < b.h ? -1 : 1))
    .map((x) => x.s)
}

/** Per-server back-off: 30 s doubling to 10 min on 429/503/timeouts, 1 h after a mismatch, the session for 401/402/403. */
export class ServerHealth {
  constructor (now = () => Date.now()) { this.now = now; this.until = new Map(); this.step = new Map() }
  usable (s) { return (this.until.get(s) ?? 0) <= this.now() }
  ok (s) { this.step.delete(s) }
  fail (s, status) {
    let ms
    if (status === 'mismatch' || status === 'size') ms = 3600e3
    else if (status === 401 || status === 402 || status === 403) ms = Infinity
    else if (status === 404) return // just this blob
    else { const n = (this.step.get(s) ?? 0) + 1; this.step.set(s, n); ms = Math.min(600e3, 30e3 * 2 ** (n - 1)) }
    this.until.set(s, this.now() + ms)
  }
}

/**
 * Phone side, design §5.3: the blob from the first usable server in serverOrder(servers, phoneKey, index) that serves the right bytes.
 * [servers] is already servers ∩ item.on. Returns { bytes, server }, or throws the last error. [health] is updated on the way.
 */
export async function fetchBlob (fetch, servers, sha, { phoneKey, index = 0, health, ...opts } = {}) {
  let last = new BlossomError('no-server', 'none usable')
  for (const s of serverOrder(servers, phoneKey ?? Buffer.alloc(0), index)) {
    if (health && !health.usable(s)) continue
    try {
      const bytes = await getBlob(fetch, s, sha, opts)
      if (health) health.ok(s)
      return { bytes, server: s }
    } catch (e) {
      last = e
      if (health) health.fail(s, e.status ?? 'error')
    }
  }
  throw last
}

// ---- station side ----

/** What each server + endpoint accepted for the Authorization header: "<host> <endpoint>" → 'url' | 'std'. Shared by default. */
export const authStyles = new Map()

const base64Complaint = async (r) => (r.status === 401 || r.status === 400) && /base64|padding/i.test(await reasonOf(r))

/**
 * Sends an authorised request with send(style). Starts with [authStyle] if given (then never switches), else what this server +
 * endpoint accepted last time, else base64url; on a 401/400 mentioning base64 or padding, tries the other style once and remembers
 * whichever wasn't refused for its encoding. Returns { r, style }.
 */
async function authed (server, endpoint, send, { authStyle, styles = authStyles } = {}) {
  const key = hostOf(server) + ' ' + endpoint
  let style = authStyle ?? styles.get(key) ?? 'url'
  let r = await send(style)
  if (!authStyle && await base64Complaint(r)) { style = style === 'url' ? 'std' : 'url'; r = await send(style) }
  if (!(await base64Complaint(r))) styles.set(key, style)
  return { r, style }
}

/** BUD-06 HEAD /upload: may this blob go up? { ok, status, reason }. A signed upload token is sent; nothing is stored. */
export async function preflight (fetch, server, signer, { sha, size, type, authStyle, styles }) {
  const { r } = await authed(server, 'HEAD /upload', (style) => call(fetch, `${base(server)}/upload`, {
    method: 'HEAD',
    headers: { 'X-SHA-256': sha, 'X-Content-Length': String(size), 'X-Content-Type': type, Authorization: authHeader(authToken(signer, { t: 'upload', x: sha, server }), style) }
  }), { authStyle, styles })
  return { ok: r.status === 200, status: r.status, reason: await reasonOf(r) }
}

/** The first of [types] this server's preflight accepts for the blob, or null. Advisory only: the PUT and the HEAD after it decide. */
export async function acceptedType (fetch, server, signer, { sha, size, types, authStyle, styles }) {
  const tried = []
  for (const type of types) {
    const p = await preflight(fetch, server, signer, { sha, size, type, authStyle, styles })
    tried.push({ type, ...p })
    if (p.ok) return { type, tried }
  }
  return { type: null, tried }
}

/** HEAD with no auth at [at] seconds (0, 2, 5, 15) until the blob is there at its full length. Returns the HEAD, or null. */
async function becomesPublic (fetch, server, sha, size, { at = HEAD_AT_S, sleep = wait } = {}) {
  let prev = 0
  let last = null
  for (const t of at) {
    if (t > prev) await sleep((t - prev) * 1000)
    prev = t
    const h = await headBlob(fetch, server, sha).catch((e) => ({ ok: false, status: e.status ?? 'error' }))
    last = h
    if (h.ok && (h.length == null || h.length === size)) return { ...h, found: true }
  }
  return { ...(last || {}), found: false }
}

/** How a PUT answer counts: 'stored' (200/201, check the descriptor), 'present' (409, "400 already got that file"), 'refused' or 'other'. */
async function outcomeOf (r) {
  if (r.status === 200 || r.status === 201) return 'stored'
  if (r.status === 409) return 'present'
  if (r.status === 400 && /already/i.test(await reasonOf(r))) return 'present'
  if (r.status === 402 || r.status === 413 || r.status === 415) return 'refused' // payment, too big, this type: final for this server
  return 'other' // 404/405, or 400/401 for a route the server doesn't have: try BUD-02
}

/**
 * Upload [buf] as [type] to [server]: BUD-13 PUT /<sha256>, else BUD-02 PUT /upload. A timeout or a drop is "maybe stored": HEAD before
 * the next try. It counts only once a HEAD with no auth finds it at its full length (HEAD at 0, 2, 5, 15 s).
 * Returns { status, descriptor, via, present, authStyle }: present = the server already had it, or it landed despite a timeout.
 * Throws BlossomError: the refusal's status, 'descriptor', 'timeout' or 'not-public'.
 * opts: { type, authStyle, styles, timeoutMs, headAt, sleep } (headAt and sleep let tests run without waiting).
 */
export async function upload (fetch, server, signer, buf, { type, authStyle, styles, timeoutMs = PUT_TIMEOUT_MS, headAt = HEAD_AT_S, sleep = wait } = {}) {
  const sha = shaHex(buf)
  const put = (path, endpoint) => authed(server, endpoint, (style) => call(fetch, base(server) + path, {
    method: 'PUT',
    headers: { 'Content-Type': type, 'X-SHA-256': sha, Authorization: authHeader(authToken(signer, { t: 'upload', x: sha, server }), style) }, // fetch sets Content-Length
    body: buf,
    timeoutMs
  }), { authStyle, styles })
  const verify = async (r, via, style) => {
    const outcome = r ? await outcomeOf(r) : 'present'
    let descriptor = null
    if (outcome === 'stored') {
      try { descriptor = await r.json() } catch {}
      if (!descriptor || descriptor.sha256 !== sha || Number(descriptor.size) !== buf.length) throw new BlossomError('descriptor', JSON.stringify(descriptor)?.slice(0, 200), server)
    }
    const h = await becomesPublic(fetch, server, sha, buf.length, { at: headAt, sleep })
    if (!h.found) throw new BlossomError('not-public', 'HEAD ' + h.status, server)
    return { status: r ? r.status : h.status, descriptor, via, present: outcome !== 'stored', authStyle: style }
  }
  const maybeStored = async () => (await headBlob(fetch, server, sha).catch(() => ({ ok: false })))

  // BUD-13
  let first
  try { first = await put('/' + sha, 'PUT /<sha256>') } catch (e) {
    const h = await maybeStored()
    if (h.ok && (h.length == null || h.length === buf.length)) return verify(null, 'BUD-13 (' + (e.status || e.message) + ', present)', null)
    first = { error: e }
  }
  if (first.r) {
    const o = await outcomeOf(first.r)
    if (o === 'stored' || o === 'present') return verify(first.r, 'BUD-13', first.style)
    if (o === 'refused') throw new BlossomError(first.r.status, await reasonOf(first.r), server)
  }
  // BUD-02
  const note = first.error ? String(first.error.status || first.error.message) : String(first.r.status)
  const via = 'BUD-02 (BUD-13: ' + note + ')'
  let second
  try { second = await put('/upload', 'PUT /upload') } catch (e) {
    const h = await becomesPublic(fetch, server, sha, buf.length, { at: headAt, sleep })
    if (h.found) return { status: h.status, descriptor: null, via: via + ' (' + (e.status || e.message) + ', present)', present: true, authStyle: null }
    throw e instanceof BlossomError ? e : new BlossomError('dropped', String(e.message), server)
  }
  const o = await outcomeOf(second.r)
  if (o === 'stored' || o === 'present') return verify(second.r, via, second.style)
  throw new BlossomError(second.r.status, await reasonOf(second.r), server)
}

/** BUD-12 DELETE /<sha256> with a delete token scoped to this server and this blob. 404 counts as gone. Deletes are eventually consistent. */
export async function remove (fetch, server, signer, sha, { authStyle, styles } = {}) {
  const { r } = await authed(server, 'DELETE /<sha256>', (style) => call(fetch, `${base(server)}/${sha}`, {
    method: 'DELETE', headers: { Authorization: authHeader(authToken(signer, { t: 'delete', x: sha, server }), style) }
  }), { authStyle, styles })
  if (r.status !== 200 && r.status !== 204 && r.status !== 404) throw new BlossomError(r.status, await reasonOf(r), server)
  return { status: r.status }
}

// ---- when a phone may go to Blossom (design §5.1, §5.2; station-config.md §3) ----

export const T_NEED_S = 120 // a block needed within this many seconds...
export const D_STALL_S = 15 // ...with no peer or station progress for this long (±30%, the caller's jitter)
export const COLD_S = 30 // or: catalog known, no peer connection for this long
export const ROUND_S = 10 // a qualifying phone retries every round (±30%)
export const K = 3 // aimed-for Blossom downloads per chunk per round, swarm-wide

/** The edition's blossom.policy when absent or unusable. station/blossom are cost classes (lower = asked first; equal = station first). */
export const DEFAULT_POLICY = Object.freeze({ station: 3, blossom: 2, k: K, mobileFirst: false, hedge: Object.freeze([T_NEED_S, D_STALL_S, COLD_S]) })
/** Bounds for a station's policy. Cost classes 2–3: LAN peers (0) and listeners (1) always come first (station-config.md §1). */
export const POLICY_BOUNDS = { station: [2, 3], blossom: [2, 3], k: [1, 10], hedge: [[15, 3600], [2, 600], [5, 3600]] }

/**
 * The edition's blossom.policy merged over DEFAULT_POLICY. A field of the wrong type keeps its default; a number out of bounds is
 * clamped into them (station, blossom and k must be integers). The listener's own settings (Privacy, Blossom off, Data Saver,
 * metered caps) always win over this, in mayFetch and the worklet.
 */
export function readPolicy (edition) {
  const out = { ...DEFAULT_POLICY, hedge: [...DEFAULT_POLICY.hedge] }
  const p = edition?.blossom?.policy
  if (!p || typeof p !== 'object' || Array.isArray(p)) return out
  const num = (v, [lo, hi], int, dflt) => (typeof v === 'number' && Number.isFinite(v) && (!int || Number.isInteger(v)) ? Math.min(hi, Math.max(lo, v)) : dflt)
  out.station = num(p.station, POLICY_BOUNDS.station, true, out.station)
  out.blossom = num(p.blossom, POLICY_BOUNDS.blossom, true, out.blossom)
  out.k = num(p.k, POLICY_BOUNDS.k, true, out.k)
  if (typeof p.mobileFirst === 'boolean') out.mobileFirst = p.mobileFirst
  if (Array.isArray(p.hedge) && p.hedge.length === 3) out.hedge = p.hedge.map((v, i) => num(v, POLICY_BOUNDS.hedge[i], false, out.hedge[i]))
  return out
}

/** ±30% jitter around [s] seconds. */
export const jitter = (s, rnd = Math.random) => s * (0.7 + 0.6 * rnd())

/** The chance a qualifying phone fetches this round, from its listener estimate N (the HyperLogLog sketch; ≥ 1). */
export const fetchChance = (N, k = K) => Math.min(1, k / Math.max(1, N))

/**
 * Whether to fetch the chunk now. phone = { privacy, blossomOff, meteredLeftBytes }, edition = the catalog edition,
 * need = { secondsAhead, stalledS, peers, noPeerS }, N = listener estimate. k and the hedge timings [need-within, stall, cold] come
 * from the edition's policy (readPolicy), unless [policy] is passed.
 */
export function mayFetch ({ phone, edition, need, N, chunkBytes, rnd = Math.random, policy = readPolicy(edition) }) {
  if (phone.privacy) return { go: false, why: 'privacy' }
  if (phone.blossomOff) return { go: false, why: 'off' }
  if (!edition?.blossom?.free || !edition.blossom.servers?.length) return { go: false, why: 'not on blossom' }
  if (phone.meteredLeftBytes != null && phone.meteredLeftBytes < chunkBytes) return { go: false, why: 'allowance' }
  const [tNeed, dStall, coldS] = policy.hedge
  const cold = need.peers === 0 && need.noPeerS >= coldS
  const hedged = need.secondsAhead <= tNeed && need.stalledS >= dStall
  if (!cold && !hedged) return { go: false, why: 'peers may still bring it' }
  if (rnd() >= fetchChance(cold ? 1 : N, policy.k)) return { go: false, why: 'thinned' }
  return { go: true, why: cold ? 'cold start' : 'hedge' }
}
