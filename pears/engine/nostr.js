// The station's Nostr key, derived from its Ed25519 seed (blossom-design.md §1), and the few Nostr events Blossom needs.
// Ported from the Blossom spike (spike/lib/nostr.js, step 1: 42 checks passed); same exports, same derivation, same bytes.
//
// Derivation (user, 28 Nov: libsodium crypto_kdf): sk = crypto_kdf_derive_from_key(32, subkey_id = ctr, ctx = "brnostr1", key = seed),
// retried with the next ctr while sk is 0 or >= n. Only the secret seed yields it; the Ed25519 public key gives nothing.
// Signing: BIP-340 Schnorr via @noble/curves (MIT). Hashing: @noble/hashes (MIT). Encoding: NIP-19 bech32 and the auth header's
// base64 via @scure/base (MIT), so nothing depends on Node-only Buffer encodings or WebCrypto in Bare.
// The secret key never leaves the signer object: nothing here writes, logs or returns an nsec except nsecOf, which is for tests.
import sodium from 'sodium-universal'
import { schnorr } from '@noble/curves/secp256k1.js'
import { sha256 } from '@noble/hashes/sha2.js'
import { bech32, base64, base64urlnopad } from '@scure/base'

export const CTX = Buffer.from('brnostr1') // exactly crypto_kdf_CONTEXTBYTES (8)
export const LINK_TAG = 'brocast/nostr-link/v1'
const N = 0xFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEBAAEDCE6AF48A03BBFD25E8CD0364141n // secp256k1 group order (SEC 2)

const hex = (b) => Buffer.from(b).toString('hex')
const big = (b) => BigInt('0x' + (hex(b) || '0'))
const random32 = () => { const b = Buffer.alloc(32); sodium.randombytes_buf(b); return b }

/** The lowercase host of an http(s) URL. Bare has no URL global, so this is parsed by hand (scheme://[user@]host[:port]/...). */
export function hostOf (server) {
  const m = /^https?:\/\/(?:[^@/?#]*@)?(\[[^\]]+\]|[^:/?#]+)/i.exec(String(server))
  if (!m) throw new Error('not an http(s) URL: ' + server)
  return m[1].toLowerCase()
}

/** The 32-byte Nostr secret for a 32-byte Ed25519 seed (= libsodium sk[0..32]), and the counter used. */
export function deriveNostrSecret (seed) {
  if (!seed || seed.length !== 32) throw new Error('need the 32-byte Ed25519 seed')
  for (let ctr = 0; ctr < 256; ctr++) {
    const sk = Buffer.alloc(32)
    sodium.crypto_kdf_derive_from_key(sk, ctr, CTX, seed)
    const d = big(sk)
    if (d > 0n && d < N) return { sk, ctr }
  }
  throw new Error('unreachable: 256 rejections')
}

/** The Ed25519 key pair for a seed, as libsodium makes it (the engine's keysFromSeed path ends the same way). */
export function ed25519FromSeed (seed) {
  const publicKey = Buffer.alloc(32)
  const secretKey = Buffer.alloc(64)
  sodium.crypto_sign_seed_keypair(publicKey, secretKey, seed)
  return { publicKey, secretKey }
}

export const npubOf = (xonly) => bech32.encode('npub', bech32.toWords(xonly))
export const nsecOf = (sk) => bech32.encode('nsec', bech32.toWords(sk)) // tests only; never log or store a real one

/** The link message the station's Ed25519 key signs (design §1.2). */
export const linkMessage = (edPub, xonly) => Buffer.concat([Buffer.from(LINK_TAG), Buffer.from(edPub), Buffer.from(xonly)])

/** The station side: everything about its Nostr identity, from its Ed25519 seed. Keeps the secrets in this object only. */
export function stationSigner (seed) {
  const ed = ed25519FromSeed(seed)
  const { sk } = deriveNostrSecret(seed)
  const pub = Buffer.from(schnorr.getPublicKey(sk))
  const link = linkMessage(ed.publicKey, pub)
  const edSig = Buffer.alloc(64)
  sodium.crypto_sign_detached(edSig, link, ed.secretKey)
  return {
    edPub: ed.publicKey,
    pub,
    npub: npubOf(pub),
    /** The catalog's blossom.nostr field. */
    catalogLink: () => ({ pub: hex(pub), sig: hex(edSig), v: 1 }),
    /**
     * A signed event from a template { kind, tags, content, created_at? }. aux is BIP-340's aux_rand: from libsodium's CSPRNG unless
     * a test fixes it (Bare has no WebCrypto, which @noble's own default would need).
     */
    sign (t, aux) {
      const e = { pubkey: hex(pub), created_at: t.created_at ?? Math.floor(Date.now() / 1000), kind: t.kind, tags: t.tags ?? [], content: t.content ?? '' }
      e.id = eventId(e)
      e.sig = hex(schnorr.sign(Buffer.from(e.id, 'hex'), sk, aux ?? random32()))
      return e
    },
    edSigHex: hex(edSig)
  }
}

/** The phone side: is { pub, sig } in the catalog really signed by this station's Ed25519 key? */
export function verifyCatalogLink (stationEdPub, link) {
  try {
    if (!link || link.v !== 1 || !/^[0-9a-f]{64}$/.test(link.pub) || !/^[0-9a-f]{128}$/.test(link.sig)) return false
    const m = linkMessage(stationEdPub, Buffer.from(link.pub, 'hex'))
    return sodium.crypto_sign_verify_detached(Buffer.from(link.sig, 'hex'), m, Buffer.from(stationEdPub))
  } catch { return false }
}

/** NIP-01 event id: sha256 of the canonical JSON array. */
export function eventId (e) {
  return hex(sha256(Buffer.from(JSON.stringify([0, e.pubkey, e.created_at, e.kind, e.tags, e.content]))))
}

export function verifyEvent (e) {
  try { return eventId(e) === e.id && schnorr.verify(Buffer.from(e.sig, 'hex'), Buffer.from(e.id, 'hex'), Buffer.from(e.pubkey, 'hex')) } catch { return false }
}

/**
 * A BUD-11 kind 24242 token, always scoped: t = upload | delete | list | get, x = the blob's sha256 (required for upload and delete),
 * server = the server's lowercase domain, expiration = now + ttl seconds.
 */
export function authToken (signer, { t, x, server, ttl = 600, content }) {
  if ((t === 'upload' || t === 'delete') && !x) throw new Error(t + ' token needs x')
  const now = Math.floor(Date.now() / 1000)
  const tags = [['t', t], ['expiration', String(now + ttl)]]
  if (x) tags.push(['x', x])
  if (server) tags.push(['server', hostOf(server)])
  return signer.sign({ kind: 24242, created_at: now - 1, tags, content: content ?? (t + ' blob') })
}

/**
 * The Authorization header for a token. BUD-11 (read 28 Nov) says base64url without padding ('url'); older servers take standard
 * base64 with padding ('std'). engine/blossom.js tries 'url' first and remembers what each server accepts.
 */
export function authHeader (event, style = 'url') {
  const b = Buffer.from(JSON.stringify(event))
  return 'Nostr ' + (style === 'url' ? base64urlnopad.encode(b) : base64.encode(b))
}

/** The station's kind 10063 server list (BUD-03), with the brocast link tag so the Nostr side can check it (design §1.2). */
export function serverList (signer, servers, created_at) {
  return signer.sign({ kind: 10063, created_at, tags: [...servers.map((s) => ['server', s]), ['brocast', hex(signer.edPub), signer.edSigHex]], content: '' })
}

/** The phone side of a 10063: signed by the npub the catalog link names, and carrying a valid link for this station. */
export function checkServerList (stationEdPub, link, e) {
  if (!verifyEvent(e) || e.kind !== 10063 || e.pubkey !== link?.pub || !verifyCatalogLink(stationEdPub, link)) return null
  return e.tags.filter((t) => t[0] === 'server' && /^https:\/\//.test(t[1])).map((t) => t[1])
}
