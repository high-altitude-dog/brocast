# Blossom port: notes for the main session

29 Nov 2026, blossom-spike session. New files only, mirroring `pears/`; nothing in `beachsync-prototype/` was touched. Copy them in as they are. Only `node --check` was run on them. **The test has not been run.**

## Files

| File | From | What |
|---|---|---|
| `pears/engine/nostr.js` | `spike/lib/nostr.js` | Nostr key from the Ed25519 seed (`crypto_kdf`, ctx `brnostr1`, retry while 0 or ≥ n), catalog link, BUD-11 tokens, auth header, kind 10063 |
| `pears/engine/blobs.js` | `spike/lib/webmchunks.js` + `levelsToRoot` | v3 WebM chunks, chunk plan, `publishCoreWebm`/`openFirst`/`applyWebmChunk`/`chunkOf`, `bundleCore`/`applyBundle`, `photoProof`/`applyPhoto` |
| `pears/engine/blossom.js` | `spike/lib/blossom.js` + `thin.js` | GET/HEAD with SHA-256 check, `serverOrder`, `ServerHealth`, `fetchBlob`, preflight, upload, remove, `readPolicy`, `mayFetch` |
| `pears/tools/blossom-test.js` | spike tests 01, 10, 12 + new | Offline test (below) |

## package.json (pears/), dependencies, pinned

```
"@noble/curves": "2.4.0",
"@noble/hashes": "2.4.0",
"@scure/base": "2.4.0",
"flat-tree": "1.13.0",
```
All MIT. `flat-tree` is already installed (via hypercore) at 1.13.0. Adding it directly pins what `blobs.js` imports. `hypercore/lib/messages.js` is imported the way `proofs.js` already does (hypercore 11.40.3). The worklet also needs `bare-fetch` (Apache-2.0): pin whichever version you install. These files don't import it, because `fetch` is passed in. Check that the three @noble/@scure packages bundle with bare-pack: they're ESM-only and use `exports` subpaths (`@noble/curves/secp256k1.js`, `@noble/hashes/sha2.js`).

## Differences from the spike

- **Same bytes:** chunks, bundles, photo proofs, signatures with a fixed `aux`, links and tokens. The encoding steps are copied unchanged. SHA-256 now comes from `@noble/hashes` instead of `node:crypto`, and libsodium from `sodium-universal`. The float in the WebM header is written with DataView (big-endian, same as `writeDoubleBE`). Set `BLOSSOM_SPIKE` to compare byte for byte (below).
- **No Node-only APIs:** no `node:crypto`, no `URL` global (`hostOf()` in nostr.js parses the host), no `Buffer` base64 (`@scure/base`). BIP-340 `aux_rand` comes from `sodium.randombytes_buf` when none is given, because @noble's default needs WebCrypto. `Buffer` is the global that `host/globals.js` sets.
- **Timeouts:** `call()` races the fetch against a timer, so a timeout works even if bare-fetch ignores `AbortSignal`. It also aborts where it can.
- **Upload** now follows the rules learnt on real servers (handoff §5), which the spike did only in its test scripts:
  - Authorization is base64url first; on a 401/400 that mentions base64 or padding, standard base64. The style that worked is remembered per `"<host> <endpoint>"` in `authStyles` (a shared Map; pass `styles` to scope it).
  - 200/201 are checked against the descriptor; 409 and `400 …already…` count as present.
  - 402/413/415 on BUD-13 are final. Anything else falls back to BUD-02.
  - A timeout or dropped connection gets a HEAD before the next PUT.
  - The blob counts only once a no-auth HEAD finds it at its full length, tried at 0/2/5/15 s.
  - The result also has `present` and `authStyle`. **Change:** the spike counted 409 as a refusal; it now means present, per the handoff.
- **`remove`/`preflight`** use the same base64 retry. **`headBlob().length`** is `null` when no Content-Length is sent. The spike gave 0, which would have failed the verify.
- **`applyWebmChunk`** now refuses an out-of-range `k` cleanly (the spike threw).
- **New:** `fetchBlob(fetch, servers, sha, { phoneKey, index, health })`, design §5.3 steps 1–5; `servers` must already be `servers ∩ on`. `readPolicy(edition)` merges `blossom.policy` over `{ station: 3, blossom: 2, k: 3, mobileFirst: false, hedge: [120, 15, 30] }`. The wrong type keeps the default; out-of-range numbers are clamped: station/blossom are integers in 2–3, k an integer in 1–10, and hedge `[need 15–3600, stall 2–600, cold 5–3600]` in seconds. `mayFetch` takes k and the hedge timings from it, or from `policy` if you pass one.
- **Unchanged:** the ±30% jitter on the stall time is still up to the caller (`jitter()`), as in the spike.

## Not ported

- `acceptedType`'s Ogg type list. The function is kept, but v3 uploads only `video/webm` (`TYPE`).
- The v1/v2 formats (`chunks.js`, `rawchunks.js`, `proofblob.js` apart from `levelsToRoot`); `Retry-After` on 429 and the BUD-13 mirror (not in the spike either).
- Station commands, worklet wiring, provenance and `status.blossom` are yours (handoff §5–§7).

## Open questions

1. Cost-class bounds 2–3 assume LAN peers (0) and listeners (1) always come first. Widen them if the station manager may rank Blossom elsewhere.
2. Check on Android that bare-fetch's Response has `headers.get`, `arrayBuffer`, `json` and `text`, and that bare-buffer's `toString('ascii', start, end)` works as on Node.

## Running the test (needs your yes; offline, writes only to a temp dir)

```
cd pears && node tools/blossom-test.js
BLOSSOM_SPIKE=../../blossom-spike/spike node tools/blossom-test.js   # also: same bytes as the spike
```
PASS/FAIL per check, exit code 1 on any FAIL. Covers: key vectors (public values; seeds are the all-zero and 0x01..0x20 test patterns); a synthetic 600 s set applied with no peer in reverse order (same tree hash), doctored and foreign chunks refused; visual bundle and photo proof; a fake in-memory server (BUD-13→BUD-02, base64 retry, timeout then HEAD, 400/409 present, HEAD retries, 415 final, mismatch back-off); `readPolicy` bounds and `mayFetch`. Server URLs are `*.example.invalid` only.
