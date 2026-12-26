# station.js hooks for Blossom (for main)

**Done 11 Dec (BL-042):** §1 is in `tools/station.js` as written. §2: commands are JSON lines on stdin with `--blossom-stdin` (opt-in, because reading stdin stops a background job of a terminal), answered `BLOSSOM-STATUS {json}`, and a page on 127.0.0.1 with `--blossom-admin PORT` (`tools/station-blossom-admin.js`, same guards as the upload page: Host localhost, `X-Brocast: 1` on changes; reach it by SSH tunnel). The page edits the `--blossom` file and reloads it. New config field `publish`: the per-set box (set ids), default none; unticked sets are never pushed nor offered. **Artist photos never go to Blossom** (user, 11 Dec): `photos` is fixed off and a config file's value is ignored; the photo code stays only to Check/Remove photos a state file from before lists. The upload page (`server/brocast_admin.py`) links to this page: nav Blossom ↗ → `http://127.0.0.1:<port>/`, port from `--blossom-admin-port` (default 8771); the operator tunnels that port to the station's host as well.

29 Nov 2026, blossom-spike. Module: `port/pears/tools/station-blossom.js` → `pears/tools/`; config shape: `station-blossom.example.json` (its `_notes`). Engine files it imports: `../engine/{nostr,blobs,blossom}.js`. Only `node --check` was run.

## 1. Lines to add to `tools/station.js`

```js
import { createStationBlossom } from './station-blossom.js'                     // with the imports
const blossomFile = arg('blossom')                                              // --blossom FILE, kept OUT of the repo (git-ignore it)
// after `let items = []` (the closure reads it) and before the first `await publish()`:
const sb = blossomFile ? createStationBlossom({
  keyPair: mesh.keyPair,               // NOT fs.readFileSync(seedFile): mesh.js hashes the file seed ('brocast/swarm') into the Ed25519 seed
  store, configFile: blossomFile, stateFile: path.join(dir, 'blossom-state.json'), fetch: globalThis.fetch,
  catalog: () => ({ items, photos, blockSeconds }),                            // the undecorated items as buildItems() makes them
  publish: async () => { if (await publish()) { console.log('EDITION', catalog.length); await putRecord().catch(() => {}) } },
  log: (l) => console.log(l)
}) : null
sb?.on('progress', (p) => console.log('BLOSSOM-PROGRESS', JSON.stringify(p)))
```

In `publish()`, build the edition's tail through the module and compare it too (else a Blossom change never makes a new edition):

```js
const tail = sb ? sb.editionFields({ items, photos }) : { items, ...(photos.length ? { photos } : {}) }
const same = last && JSON.stringify(last.items) === JSON.stringify(tail.items) && JSON.stringify(last.library ?? null) === JSON.stringify(libraryJson)
  && JSON.stringify(last.photos ?? []) === JSON.stringify(tail.photos ?? []) && JSON.stringify(last.blossom ?? null) === JSON.stringify(tail.blossom ?? null)
// append: { edition, start_ns, block_format, block_seconds, seeds, ...tail, ...(libraryJson ? { library: libraryJson } : {}) }
```

On SIGTERM: `await sb?.stop()` before `mesh.close()` (Stop is safe mid-push: chunk 0 goes last, a set is listed only when verified).

## 2. Commands (station.js has no command channel today)

The module only acts on `sb.push({sets?})`, `sb.check()`, `sb.pushAgain()`, `sb.remove({sets?})`, `sb.stop()`, `sb.status()`, `sb.reload()`; it never starts anything by itself (no timers; the reminder is `status().checkDue`). Proposal: station.js reads JSON lines on stdin (`{"blossom":"push","sets":[…]}`), answers with `BLOSSOM-STATUS {json}`, and prints `BLOSSOM-PROGRESS` lines. The admin page (`server/brocast_admin.py`, separate process) would need a local-only channel (a Unix socket in `--dir`, or a 127.0.0.1 port behind the same SSH tunnel); undecided, main's call. Each call is one click: one operation at a time, a second returns `{ ok: false, why: 'busy' }`.

## 3. Engine API v1 additions (`engine-api.md`)

- Station only: `blossomPush({ sets? , again? })` (again = Push again), `blossomCheck()`, `blossomRemove({ sets? })`, `blossomStop()`, `blossomStatus()` → `status()` above.
- Event `blossomProgress { op, blob, what, set, server, done, total, error?, reason?, retryIn?, skipped?, deduped? }`; `error` kinds: `full`, `refuses-audio`, `refuses-photos`, `rate-limited` (with `retryIn`, carries on), `wants-payment`, `unreachable`, `refused`, `not-public`, `missing`. Event `blossomDone { op, ok, stopped?, published?, done, total, bytesSent }`.
- Server words in `status().servers[].word`: OK · N chunks missing · refuses audio · unreachable · wants payment · full · rate-limited · not checked · off.

## 4. Catalog encodings chosen here (the worklet must read the same)

- `photos[i].blossom = { sha256: hex, proof: base64 }` (design §3.0b doesn't fix the encoding). `items[i].blossom = { m, on }` only when ≥ `serversPerSet` servers verified every blob; `blossom.servers` = switched-on servers holding at least one listed set or photo, in config order.
- `blossom.policy.hedge = [hedgeWindowS, stallS, coldStartS]` (our reading of station-config §3's `[120, 15, 30]`); `readPolicy(edition)` in engine/blossom.js reads it so. It clamps both classes to 2–3, so "Blossom first" is always sent as `{ station: 3, blossom: 2 }` (even for a flat-rate host) and "station first" as `{ station: 2|3, blossom: 3 }`.

## 5. Open for the user: h74 §6 vs station-config.md defaults

| Setting | station-config.md | h74 §6 | Module default |
|---|---|---|---|
| Phone timing: hedge window / stall / cold start | 120 s / 15 s ±30% / 30 s | 30 s / 4 s / 10 min | 120 / 15 / 30 |
| Automatic order, billed host, free Blossom, no price | Blossom → station | "Per GB with no price: behaves like Station first" | Blossom first |
| Upload speed cap | half the measured uplink | 4 MB/s | 32 Mbit/s (= 4 MB/s; uplink not measured) |
| Check reminder | every N days, 30 | Off / Weekly / Monthly, Weekly | 30 days |
| Copy between servers (mirror) | On | listed, no default | read, not used (untested; design §4.2 says Off) |
| Parallel uploads per server | 2 | listed, no default | 2 |
| Same in both | servers per set 2, Blossom Free, use Normal (k = 3) | | |
