# Engine API contract, version 1

7 Nov 2026. This is the contract between the app (the **host**: Kotlin, bare-kit, native add-ons) and the **engine** (the JS bundle in the worklet). It is the boundary from design note §11: a new engine bundle can change anything behind it. Status field names here are the ones screens should use. Design only; nothing in it is built yet.

## 1. Transport and encoding

- `bare-rpc` over the bare-kit worklet's IPC stream. Each request has a command name and a reply; events flow from the engine without a request.
- **Control, status and events are JSON**, so either side can add fields within a major version. **Every reader ignores unknown fields.** Mainline DHT has lasted 20 years on that rule.
- **Blocks are binary:** an 8-byte header (timeline second `g` as u64 LE), then the 1 s block in `opus-20ms-1s` format.
- **Units are always in the name:** `…Ms`, `…Sec`, `…Bytes`, `…Bps` (bytes a second), `…Pct`. Keys are 64-character hex. Times are flowtime in ns as strings (`…Ns`), since JSON numbers can't hold them exactly.

## 2. Versioning

- `hello` is always first. The host offers its API majors, the engine picks the highest one both support, and a mismatch is a refusal, not a guess.
- **Within a major:** new commands, fields and enum values only. A host that receives an enum value it doesn't know shows it neutrally, as `other`.
- **A new major** is needed to remove or rename anything, change a meaning or change a unit. Engines should support the current major and the one before it.
- The engine's manifest (`ENGINE` in `pears/engine/index.js`) also declares `wire`, `storage` and `native`. The host checks `native` against the add-ons in its APK before it starts the bundle at all.

## 3. Threads and timing (the one rule)

- The host never calls the engine from `Playout`, `Renderer` or the UI thread. Block requests come from the `stream` thread (`StreamClient` via `MeshSupply`). Everything else goes through one host thread, `mesh-rpc`.
- Status events arrive on `mesh-rpc`. The host publishes each as one immutable snapshot through a volatile reference, as `NudgeState` is, and Compose reads only that.
- `block` answers within its `timeoutMs` or fails with `NOT_HELD`. A late block plays silent and stays in sync, as today.
- **Playback order of choice:** a set built in `music/` plays from the file (`LocalSupply`), with no engine call. `MeshSupply` is used only for sets still building. With the engine stopped, built sets still play.

## 4. Commands (host to engine)

| Command | Request | Reply | Notes |
|---|---|---|---|
| `hello` | `{ api: [1], host: { app, native: {...} } }` | `{ api: 1, engine: { version, wire, storage, native } }` | Within 5 s of boot, or the health gate fails. |
| `makeSeed` | `{ sources: [{ name, bytes }] }` | `{ seed, report }` | **Built as command `mine` (15), op `new`** (`docs/keys.md`, "As built"). First run only, before `start`. Mixes the host's entropy sources with the engine's own OS draw (`docs/keys.md`). The host stores the seed, encrypted with a Keystore key. `report` is `{ used: [{ name, bytes }], dropped: [{ name, why }] }`, for the wizard, never values. Each sensor is its own source (`docs/keys.md`). |
| `start` | `{ seed, stationKey, dirs: { store, music }, profile, phone }` | `{ publicKey }` | `seed` is 32 bytes in hex. The host owns it and the engine never writes it to disk. `dirs.store` is per storage version (`store-v1/`). |
| `setPhone` | `{ metered, charging, batteryPct, thermal, dataSaver, playing, privacy, screen }` | `{}` | Sent on every change. `privacy: true` is acknowledged only after uploads, announces and listener connections have stopped. |
| `setProfile` | `{ name: light\|balanced\|generous\|auto, overrides }` | `{ effective }` | `overrides` uses the policy fields from design §6. |
| `tick` | `{ g, flowtimeNs }` | none (notify) | Once a second: the playhead in timeline seconds. The engine schedules from it. |
| `block` | `{ g, timeoutMs }` | binary block, or error | A 1 s block. The engine splits transport blocks (4 s by default). |
| `blockInfo` | `{ g }` | see §6 | Provenance for one block, on tap. |
| `keep` | `{ setId, keep }` | `{}` | A kept set is never cleared from the store. |
| `sketch` | `{}` | `{ registers, sharers }` | Raw registers (base64, 1024 bytes each), for the heatmap. |
| `shuffleNym` | | | **Never built, and not needed since 25 Nov:** a nym comes from the public key alone (`docs/nym.md`). |
| `prefs` | `{ showCountry }` | `{}` | Live settings. `blocked`: hex keys of listeners to refuse and stations the listener has hidden, which are neither listed nor passed on (also before `start`, with `find`, which takes it too). `showCountry` (hand-off 38) goes to every peer at once on the `brocast/country/1` channel; peers look up this phone's country only while it's on. `start` takes it too, with `countryTable`, the path of the IPv4 table (`pears/tools/country-table.js`, from DB-IP Lite, CC BY 4.0). Each peer's status then carries `country`: an ISO code, `hidden` (not allowed) or `unknown` (relayed, or not in the table). |
| `subscribe` | `{ hz: 0\|1\|4, arrivals: bool }` | `{}` | The status rate follows what's on screen: 4 on Buffer or Swarm, 1 elsewhere, 0 with the screen off (state changes only). |
| `suspend` / `resume` | `{}` | `{}` | Suspend stops the swarm and lets the radio sleep. The engine also suspends itself at the high watermark (design §6). |
| `stop` | `{}` | `{}` | Closes cleanly within 2 s. The host may kill the worklet after that. |

Reserved for later: `publishHeadsetResult` (design §7).

**Storage (BL-195, 26 Dec, `pears/engine/space.js`).** `start` and `prefs` take `storageLimitBytes`: how much of this station's library the phone may hold (default 8 GB). Below 500 MB free nothing more is kept, whatever the limit; the block being played is still fetched and then dropped. Nothing already on the phone is deleted.

**A co-host (question 20, 27 Dec, `pears/engine/handover.js`, `docs/phone-station.md`).** `mine` takes `give` `{ secret, about: { n, l, t, c } }`, answered with `{ link, ms }`, `giveStop`, `take` `{ link }`, `digits` `{ digits }`, answered with `{ sent }`, and `takeStop`. Event 117 says how it goes: `{ from: "give", state: "digits"|"done"|"ended", digits, nym, left, why }` and `{ from: "take", state: "reaching"|"ask"|"have"|"ended", me, key, about, left, secret, why }`. **`have` holds the station's secret: never log this event.**

**The station's Keet conversation (1 Jan 2027, `pears/engine/talk.js`, `docs/keet-relay.md`).** Event 118, all of it at every change: `{ talk: { n, messages: [{ s, at, by, t, e }] } }`, oldest first, at most 100; `n` is when it last changed (ms), `s` the message's number in the room, `at` Unix seconds, `by` a name or empty, `e` 1 if edited. `talk: null` when another station is followed.

**Names (27 Dec, `docs/nym.md`, "People and stations").** Every `nym` is worked out by the engine that shows it, never sent. A person's (doing word, colour, breed): `me.nym`, peers that are listeners, the sources in `<id>.src`, event 117's `nym` and `me`, a room message, a reaction, a time answer, and `mine`'s `new`, `key` and `secret` with `kind: "listener"`. A station's (colour, fruit, animal): `mine` without that, `stations`, `successor`, and peers that are the station or a keeper.

**On a hotspot (question 15, 27 Dec, `docs/source-cost.md`).** With `share: false`, `start` takes `near`: the networks of the Wi-Fi this phone is on or gives, `["192.168.43.0/24"]`. It then shares with phones there and nobody else; the status says `sharesNear: true`. Ignored in Privacy mode.

**Sources (BL-045, 26 Dec, `pears/engine/cost.js`, `docs/source-cost.md`).** `start` takes `metered`: whether this phone is on mobile data (or anything Android calls metered). The hello tells neighbours, so they ask it last. In Privacy mode it isn't told.

**Blossom (h73 §9, built 11 Dec, `pears/engine/blossom-fetch.js`).** `start` takes `blossom` (Use Blossom servers, default true) and `blossomLeftBytes` (metered allowance left, null = no cap); `prefs` takes the same two live, plus `due: [{ id, inS }]` (the set at the ear and the next two: seconds until each set's first second is heard, negative while it plays; PearsEngine sends it every 5 s). Privacy mode (`count: false`) turns Blossom off in the engine; the host refuses the requests too.

**Engine to host requests (bare-rpc requests with an id, answered by the host):**

| Command | Request | Reply | Notes |
|---|---|---|---|
| `http` (200) | `{ url, method: GET\|HEAD, timeoutMs, maxBytes }` | u32 LE header length, header JSON `{ status, headers: { content-length?, x-reason? } }`, then the body | Blossom's HTTPS, through the app's own client (the worklet has none). https only, no auth, no cookies, User-Agent `Brocast`. Error codes: `OFF` (Privacy mode or Use Blossom servers off), `NOT_HTTPS`, `BAD_METHOD`, `TOO_BIG`, `HTTP_FAILED`. The engine checks every byte: SHA-256 against the signed catalog, then Hypercore against the station's signature. |

`catalog` event: adds `blossom: { free, licence, attribution, servers: [domain], offered }` for the station page. Status snapshot: adds `blossom: { enabled, why, station, bytes, blocks, fetches, active: { host, id, k, since, forMs } | null, last: { host, id, k, bytes, ms, at } | null, lastError }`; Blossom bytes are added to `ledger.today.downBytes`. In `<id>.src` (engine/sources.js) a Blossom source has key `blossom:<domain>`, `route: "blossom"` and `blossom: "<domain>"`, no nym or country.

## 5. Events (engine to host)

| Event | Payload | When |
|---|---|---|
| `status` | the snapshot in §6 | At the subscribed rate, and at once on any state change |
| `arrivals` | `[{ g, bytes, peer, from: station\|listener, via, ms }]` | Batched at most 4 times a second, only while subscribed. Feeds the Buffer tiles in flight. |
| `built` | `{ setId, path, blake2b }` | A set has been verified and moved into `music/` |
| `warning` | `{ code, text }` | Recoverable, for example `MISMATCH` (a set isn't what the station's list says: left out, and after two failures not fetched again until the list gives it another hash; its state is `failed`), `EDITION` (the newest set list can't be used; the newest good one of the last 10 is), `BUILD` (writing a set's file failed) |
| `successor` (110) | `{ from, to, nym, foretold }` | The station's next key has taken over, checked (`docs/station-keys.md`). `foretold`: this phone had known it for over 10 min when it did; if not, don't say that it's the real one. Status `station.next`: the station has named one. Repeated about every 10 min until the host starts the engine with `to`. |
| `stations` (111) | `{ looking, total, stations: [{ key, nym, name, line, tags, color, cc, onAir, backAt, told }] }` | The list of stations (BL-026, `docs/station-directory.md`): sent whenever it changes, only after `find` (command 14) `{ on: true }`, for 10 min at most. `stations` holds the first 100. `find` also works before `start`, with `dirs.store` (and `clockOffsetMs`): then the engine does nothing else. `{ on: false }` when the screen closes. |
| `mine` (112) | the station's status | The listener's own station (BL-025, `docs/phone-station.md`): whenever something changes, once command `mine` (15) or `start`'s `mine: { secret }` has opened it. |
| status `station`, `listeners`, `countries` (BL-029) | `station.beatFrom`, `station.off`; `listeners.heardOf`; `countries.heard` | Who passed the newest heartbeat on (`station` or `listener`); whether the station said it was stopping; listeners heard of in the last 40 min and not connected; their countries, only while Show my country is on. |
| `release` (113) | `code, n, expired, newest, withdrawn, off` | What the signed release list says to version `code`, `start`'s `appCode` (BL-201, `docs/release-list.md`): at the start if there's a list, and when a newer one comes. |
| `fatal` | `{ code, text }` | The engine can't go on. The host counts it against the health gate and may roll back. |

## 6. Status snapshot

```
{
  at: { flowtimeNs, uptimeSec },
  engine: { version, api, wire, storage },
  me: { publicKey, nym, was, showCountry, country },   // nym: a person's, "LIFTING OPAL KEESHOND"; was: the same key's name before 27 Dec 2026, "OPAL BANANA SCALLOP" (docs/nym.md)
  profile: { chosen, effective, reason },              // reason e.g. "battery 18%", shown as MESH · LIGHT · battery 18%
  network: { kind: wifi|metered|none, lan: bool },
  sharing: { state: sharing|waiting|paused|off|privacy, why },   // why: not on Wi-Fi | not charging | playing | battery low | mobile cap reached
  station: { record: cache|dht|'peer <key8>', seq, connected, resolves,   // where the signed pointer record came from (engine/pointer.js); playback never waits on connected
             live, beatAgoS, backAt },   // live: by the station's own heartbeat, whoever passed it on (null: its record has none). beatAgoS: since the newest beat was due. backAt (Unix s): a planned stop
  swarm: {
    connected, relayed, foundNotConnected, shard, shards,
    from: { local, hairpin, listener, station, crowded, slow, relayed, billed, metered },   // built (BL-045): bytes of music and visuals since the start by kind of source, cheapest first (docs/source-cost.md)
    exchange: { known, tried, dials, linked, dropped },   // built (BL-041): listeners heard of from others, those connected to before, dials to them and how many opened, connections ended for want of room
    stations: [{ key, via, rttMs, toYouBps }],
    peers: [{ key, nym, was, role: listener|seeder|station-seed, link: one of the kinds in `from`, via: lan|direct|holepunched|relayed, rttMs, toYouBps, fromYouBps, engine, wire, sinceSec }]  // busiest 16. nym: a person's, or a station's for the station and a keeper, which have was: null
  },
  buffer: { aheadSec, setId },     // built (BL-044): music here from the playhead on without a gap, and the set the first missing block is in (null: all here). null before the running order is known
  space: { state: ok|full|limit, freeBytes, floorBytes, needBytes, limitBytes, heldBack },   // full: under the 500 MB floor; limit: heldBack sets don't fit the station's limit
  buffer (the rest, not built): {
    playheadG, aheadSec, holes: [[g, n]], fillX,       // fillX: arrival rate as a multiple of real time, null when steady
    state: filling|full|thin|missing|offline,
    watermarks: { lowSec, highSec }, burst: { active, sinceSec },
    radio: { awakeSec, asleepSec, windowSec }         // over the last 15 min
  },
  library: { edition, sets: [{ id, state: building|built|held-back|failed|missing, pct, kept }] },   // held-back: doesn't fit storageLimitBytes
  ledger: {                                           // per network, since local midnight and this calendar month
    today: { wifi: { downBytes, upBytes }, metered: { downBytes, upBytes } },
    month: { wifi: {...}, metered: {...} },
    overheadPct, duplicatePct, dhtBytes,
    byCost: { 0: { downBytes, upBytes }, 1: {...}, 2: {...}, 3: {...} }   // seeding priority (desktop-seeder.md)
  },
  listeners: { estimate, errorPct, sharers, censusSharers }   // censusSharers null until shards exist
  pears: { dhtNodesToday, relaysUsed, blindPeers }             // help from the wider Pears network (design §10)
}
```

**`blockInfo` reply:** `{ g, setId, index, transportSec, bytes, peer, from, via, ms, verified: true, proof: { nodes, bytes }, signedBy, treeLength }`. `verified` is always true, because an unverified block is never stored; the field is there to be shown.

**Screens:** `swarm` feeds Swarm, `buffer`, `arrivals` and `blockInfo` feed Buffer, and `listeners` feeds the header count. `ledger`, `profile` and `sharing` feed Settings › Delivery. `engine` together with the host's slot data feeds the Engine panel. Each `DemoMesh` value maps to a field: `NYM` to `me`, `LISTENERS` to `listeners.estimate`, `peers` to `swarm.peers`, `AHEAD_TEXT` to `buffer.aheadSec`, `SENT_TODAY_MB` to `ledger.today.*.upBytes`.

## 7. Errors

`NOT_HELD` (the block isn't here yet), `BAD_REQUEST`, `NOT_STARTED`, `API_MISMATCH`, `NATIVE_MISMATCH`, `STORAGE_MISMATCH` (the engine needs a fresh store; the host gives it a new `store-vN/`), `SUSPENDED`, `SHUTTING_DOWN`. Each reply carries `{ code, text }`. Hosts act on the code, never on the text.

## 8. The health gate (host-side, design §11)

A candidate engine passes only if all of these hold:

1. `hello` replies within 5 s.
2. `start` replies.
3. `status.library.edition` appears.
4. At least 20 blocks are verified (`arrivals`).
5. 10 minutes of playback pass with no `fatal` and no worklet crash.

Failing any step rolls back to the last good engine, and that version is blocked on this phone. The host owns the slots, rollback and pinning; the engine only reports.

## 9. Privacy and secrets

The seed crosses the IPC once, in `start`, and is never logged or echoed. `status` never contains network addresses: peers are listed by key, and `via` says only how they're connected. Under `privacy`, the engine reports `sharing.state: privacy` and no listener peers.

## 10. Visualiser display bridge (BL-179, hand-off 89 §2)

App to page, not engine IPC. The app calls `typeof window.setDisplay==='function'&&window.setDisplay({...})` (harmless if the page lacks it) with:

`{dpr, wPx, hPx, xdpi, ydpi, rotation, refresh, refreshMax, refreshModes[], wideColor, hdr, hdrTypes[], lowRam, batterySaver, thermal, thermalHeadroom?}`

- `wPx`/`hPx`: physical display size (current mode). `refresh`: current Hz. `refreshMax`: highest Hz at the current resolution. `refreshModes`: all distinct supported Hz, ascending.
- `wideColor`: `Display.isWideColorGamut`. `hdr`/`hdrTypes`: `Display.HdrCapabilities` (reported only). `lowRam`: `ActivityManager.isLowRamDevice`. `batterySaver`: `PowerManager.isPowerSaveMode`.
- `thermal`: `PowerManager.currentThermalStatus` (0 none, 1 light, 2 moderate, 3 severe, 4 critical, 5 emergency, 6 shutdown). `thermalHeadroom` (10 s forecast, 1.0 = throttling) only when the device reports it.
- Sent when the page has loaded (each page load), then on a thermal status change, battery saver change, or display change (rotation, mode, refresh), coalesced over 150 ms.
- Refresh: while the visualiser screen is started, the window's `preferredDisplayModeId` is the highest-refresh mode at the current resolution; restored on leaving and on backgrounding (re-set on return). Code: `ui/VisualiserDisplay.kt`.

### Visualiser shell bridge (BL-165, hand-off 88)

The app side of the immersive visualiser: `ui/VisualiserShell.kt` and `ui/VisualiserScreen.kt`. The WebView fills the whole window in both orientations, with no padding, under the cutout and the bars. The system bars are hidden on entry (a swipe from an edge shows them for a moment) and always shown again on leaving.

**App to page** (each call is guarded, so a page that lacks the function is unaffected):

| Call | Fields | When |
|---|---|---|
| `setSafeArea(t, r, b, l)` | Four numbers in CSS px (may be fractional): top, right, bottom, left. The display cutout on each side and the bottom system-gesture zone; with the phone's bars on, also the status and navigation bars. Bars swiped in for a moment don't count. | Each page load (after `Brocast.ready()`), then on every change (rotation, fold, window resize, `showBars`). Always set all four; values can be 0. |
| `setAutoHide(on)` | Boolean. `false` while TalkBack (touch exploration) or Switch Access is on: keep the controls shown. | Each page load, then on every change. |

**Page to app** (`window.Brocast`, absent in a browser):

| Call | Fields | Effect |
|---|---|---|
| `chrome(visible)` | Boolean | Shows or hides the native back button, and the Live Seam pull-down handle, in step with the page's controls (400 ms fade; instant when the phone's animations are off). Call it on every show and hide. They start shown on each page load, and stay shown with no picture or with TalkBack or Switch Access on, whatever the page says. |
| `showBars(on)` | Boolean | Settings > Display > "Show the phone's bars", off by default. `true` shows the status and navigation bars and adds them to the safe area. Call it on load and on change; the app remembers the last value. |
| `fullscreen(on)` | Boolean | Superseded by `showBars`; ignored. |

**Goosebumps** (hand-off 94; `ui/Goosebumps.kt`, `ui/Moments.kt`). The circle is the app's own, drawn over the page, so the page needs nothing. Once a page has loaded, the app puts a small script in it (`GOOSE_PROBE`) that reads the saved settings (`brocast.vis.settings`), the scene's name (`#look`), hand moves on `#c` and whether `#setPanel` is up, and adds the switch and "Your moments" to the panel's Display group. If any of those is renamed, change the script too. Three more page-to-app calls exist: `sheet(open)` hides the circle while a sheet is up, `goosebumps(on)` is the switch, and `moments()` opens Your moments. With Auto (BL-204), the page should have `window.momentState()` returning `{ scene, auto, cfg }`; whatever it returns wins over what the script reads. Your moments draws with the page's own `renderAt(t, { cfg, fx, noflash, reduced })`, `setFlowtime(s)` and `window.ready`, with `&pause=1&hud=0`, on the origin `moments.appassets.androidplatform.net`, so its saved settings are separate.

- **The native back button** is 44 CSS px, 8 px in from the safe area's top left, so it covers `left+8 … left+52` by `top+8 … top+52`. The page draws no back button of its own and keeps its header clear of that square. The seam handle is a 56 px strip along the top of the safe area.
- **The page's part:** the 3 s auto-hide, tap, key and swipe handling, camera fit, warning pills, Reduce motion for its own controls. Key and D-pad presses reach the page (the WebView takes focus).
- **Screen on:** the app keeps the screen on while a set is on air at the ear, and clears it 2 minutes after that stops (between sets, waiting for flowtime). The page does nothing.
- **Not provided:** the app sends no warning data yet (ms out, clock lost, set ending, downloads stalled).

