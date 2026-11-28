# Flashmob at the library: design

23 Nov 2026. Design only: nothing here is built or tested. It reads `pears/engine/*.js`, `pears/host/worklet.js`, `pears/tools/station.js`, `pears/tools/relay.js`, `docs/work-queue.md`, and `../pears-spike/docs/{transport-selector-spec,udp-blocked-fallback}.md`, and does not change them.

**Labels.** **[C]** means confirmed, with a source (a URL in §9, or a file and line in this repo). **[I]** means inferred and still to be tested. **[F]** means a fact established in the user's tests, 15–23 Nov.

## 0. The situation and the answer in one page

**Scenario.** After the library closes, people hold a silent disco outside it. The library Wi-Fi stays on. People join by scanning a QR code from someone else's screen, or from a sticker on a lamppost that has to stay valid for months. There's no laptop or server on site.

**What we know about that Wi-Fi [F].** Client isolation drops ICMP and UDP between devices. Every device shares one public IP behind a randomized, firewalled NAT, so HyperDHT hole punching fails (both ends are randomized). There's no IPv6. The internet works and so does the public HyperDHT: a phone found the station's DHT record.

**Recommendations**

1. **Download before the event first.** A sticker scanned in daylight, or on home Wi-Fi, starts the download wherever hole punching works (home Wi-Fi, mobile data [F, work queue item 5]). Delivery at the event exists only to fill gaps and to serve late arrivals.
2. **Wi-Fi Direct is the local data path.** Phones stay on the library Wi-Fi for internet and DHT, and also join a Wi-Fi Direct group run by a phone (the group owner, or GO). Hypercore replicates over an **island swarm**, a second Hyperswarm whose DHT bootstrap node is the GO at `192.168.49.1`. Pears code stays unmodified: the island is our own code in `pears/engine/` (§2.5).
3. **HyperDHT records are the coordination channel.** Each GO announces on a meet topic and publishes its group details in an encrypted mutable record. Both are DHT RPCs, and those work on this Wi-Fi because they need no peer-to-peer connection. Marmot/White Noise isn't needed for an open flashmob (§3.3). Plain Nostr events are kept as a later fallback over TCP 443, for venues that block UDP.
4. **The sticker carries the root of trust, not session data.** It holds the station key, a meet id, a recovery-key fingerprint and a station signature. Everything that rotates (relay keys, catalog, schedule, revocation) lives in the station's signed pointer record (§4).
5. **A screen QR is a live ticket.** It adds the shower's current Wi-Fi Direct credentials and the catalog key, so a late arrival with no internet can still join (§1.3).
6. **Fallbacks follow cost order:** island, then a mobile-data phone fetching the set (paid from the listener's opt-in allowance), then **one** relayed copy per meet through the VM relay under the egress cap. Every other phone waits for the island and doesn't use the relay.

**Riskiest unknowns**

- **U1.** Does an Android phone keep its STA connection to the isolated guest Wi-Fi while it is in a P2P group, and do UDP and TCP pass over `p2p-*`? Phase 0 and Phase 1 answer this.
- **U2.** Does the Bare worklet's UDX socket see the p2p interface and route to `192.168.49.0/24` without binding to a network? Phase 2 answers this.
- **U3.** Real client limits per GO on the Galaxy A16 and the Pixel 10 Pro. The literature gives 4–10 per GO, depending on vendor (§2.2).
- **U4.** Does joining with credentials (`WifiP2pConfig.Builder` network name and passphrase) really skip every dialog on both phones?
- **U5.** The station's DHT record expires after 48 h if nobody refreshes it, which matters for a sticker that has to last months (§4.3).

## 1. End-to-end flow at the library

### 1.1 Actors and paths

| Actor | Internet path | Local path | Can reach the station? |
|---|---|---|---|
| Phone on library Wi-Fi | DHT RPC works; swarm connections to the station fail (double randomized NAT) [F] | Wi-Fi Direct group | Only through the blind relay [F, 15 Nov] |
| Phone on mobile data | DHT plus hole punching usually works [F, work queue item 5] | Wi-Fi Direct group | Yes, normally. Receive-only and capped (`policy.js`) [C] |
| Phone with no internet | none | Wi-Fi Direct, using credentials from a screen QR | No |
| Home station (`station.js`) | Serves the catalog topic and puts the pointer record [C] | none | n/a |
| VM blind relay | Forwards encrypted UDX; every byte is billed egress (about 57 MB per set-hour) [F] | none | n/a |

### 1.2 Arrival with the sticker (phone on library Wi-Fi)

1. **Scan.** In-app Scan or the camera opens `brocast://m/...` (§4.1). The app verifies the station's signature over the meet. It shows the station name and its three-word code, and says whether this is a station seen before.
2. **Station record.** `mutableGet(stationKey)`, which `worklet.js:151` already does [C], gives the catalog key, the relay keys, and the meet status (active, paused or revoked) with its next time (§4.2).
3. **Already held?** Sets and visuals already on the phone are never fetched again: the engine checks `<id>.opus` and the visual hashes [F]. A phone that preloaded skips to step 6.
4. **Who's here.** `lookup(meetTopic)` returns the GO keys. A `mutableGet` on each GO key returns that GO's sealed group record, and the phone opens it with the meet-day key (§3.2). Each GO record lists its network name, passphrase, band or frequency, client count, held percentage, an expiry time, and the GO's island key.
5. **Join or host.** The phone ranks the groups: one with a full holder and free capacity comes first, then the one with the highest held percentage. It calls `connect()` with that group's network name and passphrase (§2.3). If no group exists, or every group is full, and this phone is eligible (§2.1), it hosts a new one by calling `createGroup()` and publishing its own record.
6. **Fetch.** The engine joins the island swarm, bootstrapped at `192.168.49.1:<port>`, using the catalog key it already has. Fetch order: the on-air set's blocks from the playhead, then visuals and photos for that set (visuals are already fetched before their set's audio [C, work queue gap 1]), then the rest of the schedule.
7. **Play.** Flowtime comes from GPS outdoors, or from NTP, which works here because UDP to the internet is open. The playout path doesn't change.

### 1.3 Arrival from someone's screen

The screen QR is `brocast://m/...` plus `&c=<catalog>&g=<sealed group record>&t=<expiry>`. It carries the shower's group credentials (valid for 10 minutes), so the phone joins straight away with no DHT lookup. This is the only way in for a phone with **no internet**. A screen QR is unsigned by the station, and that's acceptable: everything that arrives is still checked against the station's signed catalog. The worst it can do is send a phone to a useless group (§3.4).

### 1.4 Phones on mobile data

- They see the same DHT records and join a group the same way. Wi-Fi Direct doesn't depend on the STA interface. A phone with no Wi-Fi network at all can still form or join a P2P group [I].
- **They fetch for everyone.** With the listener's opt-in, a mobile-data phone gets a missing set from the station by hole punching, at a cost to its own allowance. It does not cost the host.
- **Policy change (decided, user 23 Nov: phones on mobile data may share over Wi-Fi Direct).** Sharing on the island costs nobody any data. Today `sharing()` turns sharing off whenever the phone is metered (`policy.js`) [C]. Instead, island sharing should follow the Wi-Fi rules (battery, Privacy mode), and the internet swarm should stay receive-only on metered networks.
- **No blind relay on the phone.** One download that is then shared over Wi-Fi Direct costs less than relaying through the phone, which spends its data twice.

### 1.5 Late arrivals, and nobody holding the set

| Case | Path |
|---|---|
| Group has a full holder | Island only. An hour-long set at about 18 Mbit/s takes about 25 s (§2.6) |
| No group has the set; a mobile-data phone is present | That phone fetches it (opt-in, capped), then the island spreads it |
| Only library-Wi-Fi phones, no holder | **One relay fetcher per meet:** the GO that has held its group longest pulls one copy through the relay, counted against the egress cap. Everyone else waits for the island. The fetcher's role goes in the GO record so others don't duplicate it |
| Relay cap reached | Play only what is held. The app says so in plain words and keeps retrying the cheaper paths |

**Groups don't bridge (§2.4).** A set reaches each group through its own holder: a preloaded phone, a mobile-data fetcher, or a holder hopping to another group. That's enough because the sets are static, signed files.

## 2. Wi-Fi Direct while staying on the library Wi-Fi

### 2.1 Who becomes group owner

- **Autonomous GO, chosen by the app.** Use `createGroup(config)` with our own network name and passphrase rather than letting the system negotiate. Negotiation (`groupOwnerIntent`) needs both phones to discover each other and can show dialogs [C, guide].
- **Who is eligible:** charging, or above 50% battery; Android 10 or later (the app's minSdk 31 already covers this); not in Privacy mode; the listener hasn't turned off "Host a group" (it uses more battery). Prefer a phone that already holds the sets.
- **When to make another group:** a new arrival creates a group only if no group has free capacity (clients below `cap` - 1, where `cap` is measured per model in Phase 1, default 4).
- **Handover.** If the GO leaves, the group ends and must be formed again from scratch [C, paper via search]. The GO publishes `leaving` 30 s ahead when it can, and its clients move to another group or one of them hosts. Hypercore resumes, so nothing already verified is lost.
- **Network name and passphrase.** Each group gets its own random `DIRECT-<2 chars>-bc<6 hex>` and a 20-character passphrase, which aren't saved (`enablePersistentMode(false)`). The name must start with `DIRECT-xy` [C].

### 2.2 Group size

| Source | Clients per GO |
|---|---|
| wpa_supplicant compiled default for AP and P2P GO (`max_num_sta`) | 128, a software ceiling only [C] |
| Study on Nexus 5 and Nexus 6 (DHCP on the GO stopped handing out addresses) | 4 [C] |
| Same study, Nexus 5X and Mi5 as GO | up to 10 [C] |
| Thesis survey | "most GOs support 6–10 clients" [C] |
| Apps can change it on stock Android | no [C, search summary] |

**Design for 4 clients per GO by default,** with a per-model table filled in from Phase 1 and sent in the hello. Forty people means about 8 to 10 groups.

### 2.3 Joining without prompts, by Android version

| Android | What's possible | Permissions |
|---|---|---|
| 10+ (API 29) | `WifiP2pConfig.Builder().setNetworkName().setPassphrase()` then `connect()`. Briar's testbed reports joining **without user interaction**, and only the joining phone needs Android 10 or later [C, Briar via search]. The GO side shows no dialog for a credential join [I, U4] | |
| 12 (API 31–32; the app's minSdk) | Same | `ACCESS_FINE_LOCATION` (runtime), `CHANGE_WIFI_STATE`, `ACCESS_WIFI_STATE`, `INTERNET` [C, guide]. Location mode must be on for `discoverPeers` and `discoverServices`; we avoid both [C]. Whether `connect` needs Location mode is unknown [I] |
| 13+ (API 33) | Same | `NEARBY_WIFI_DEVICES` with `usesPermissionFlags="neverForLocation"`; location capped by `maxSdkVersion="32"` [C, guide] |
| 14 (API 34) | Can also use `setGroupClientIpProvisioningMode` (IPv6 link-local instead of DHCP) [C]. Not used: HyperDHT's `localAddresses` reads only IPv4 (`holepuncher.js:343`) [C] | |
| 16 (API 36) | New: `setPccModeConnectionType`, R2 pairing bootstrapping, `setAuthorizeConnectionFromPeerEnabled` for BLE-assisted pairing [C] | Local network protection is opt-in [C] |
| 17 (target 37) | Same | `ACCESS_LOCAL_NETWORK` is enforced. It's in the NEARBY_DEVICES group, so a phone that granted `NEARBY_WIFI_DEVICES` isn't asked again. Denial shows up as EPERM (UDP) or a timeout (TCP) [C]. Our target is 35, so this doesn't apply until we raise it |

**The one dialog is the runtime `NEARBY_WIFI_DEVICES` (or location) grant, asked once** at the first Join. After that, joining needs no taps [I, U4].

**Don't use these:**
- `WifiNetworkSpecifier` (joining a GO as a legacy client on the STA interface): it shows a system dialog every time, and it would drop the library Wi-Fi [C, bootstrap guide].
- Wi-Fi Direct service discovery: it needs Location mode on API 32 and below, and Briar saw it conflict with hosting [C, Briar via search].

### 2.4 Several groups and bridging

- **One P2P group per phone.** Android manages one group per phone [I]. To be in a second group, a phone has to join it as a legacy client over the STA interface, as SWARNET's relays do [C]. That drops the library Wi-Fi and needs the `WifiNetworkSpecifier` dialog, so **we don't bridge**.
- **Every GO is `192.168.49.1`** [C, SWARNET]. Groups can't be routed to each other on stock Android, and the island swarm never assumes they can.
- **Hopping, not bridging.** A full holder in a group whose members are all full can leave and join the group with the lowest held percentage. That's two `connect()` calls with no prompt. Phase 5 decides the rule.
- **Address clash.** If the library Wi-Fi itself uses `192.168.49.0/24`, routing is ambiguous. Detect this and don't host [I].

### 2.5 How Hypercore rides on it

Three options. HyperDHT and Hyperswarm are used as they are, with no patches.

| Option | How | Verdict |
|---|---|---|
| A. **Island swarm** | The GO runs a HyperDHT bootstrap node on `192.168.49.1:<port>`. Every member runs a second `Hyperswarm({ bootstrap: [GO], keyPair })`, joins `topic(catalog)` and calls `store.replicate(conn)` on the **same Corestore**. Our `Mesh` gains `attachSwarm()`, which reuses `_onconnection` (hello, blocklist, sketch, reactions) [C, `mesh.js`] | **Recommended.** It keeps UDX congestion control and needs no new wire code, and it's a clean Pears showcase. Needs U2 |
| B. Rely on HyperDHT's LAN shortcut on the internet DHT | It fires only when both ends share a public IP and the handshake was relayed (`connect.js:251`) [C]. It then pings **one** address picked by `matchAddress`, which returns the first exact /24 match over the interface list (`holepuncher.js:356`) [C]. So if the isolated library subnet comes first in the list, it pings that address, the ping fails, and so does the punch. It also never fires for a phone on mobile data (different public IP) | Not reliable. It may work by luck; don't build on it |
| C. TCP plus secret stream | `bare-tcp` and `@hyperswarm/secret-stream` are already in `node_modules` [C]. The GO listens on TCP at `192.168.49.1`, clients dial it, and Noise gives the remote key the same way | Fallback if UDP on `p2p-*` is filtered or the island bootstrap misbehaves |

**Does Bare see the p2p interface? [I, U2]** `udx.networkInterfaces()` comes from libuv's `getifaddrs`, which Android 11+ still allows for IP addresses (MAC addresses are hidden). The DHT socket binds to `0.0.0.0`. On Android, Wi-Fi P2P interfaces sit in netd's local network, which every app can route to. So sending to `192.168.49.x` should work without `bindProcessToNetwork`. SWARNET needed binding only because it ran two `192.168.49.x` interfaces at once [C]. Phase 2 checks all of this.

**Engine restarts.** `PearsEngine` halts and restarts on a network change [C, transport spec §4.4]. A P2P group isn't a `ConnectivityManager` default-network change [I], but Phase 1 must show that joining a group doesn't restart the engine.

### 2.6 Throughput and battery (estimates)

- **Measured elsewhere:** 16–20 Mbit/s at the application layer with one group, Galaxy A10s on Android 11; 19, 8.4 and 5.0 Mbit/s for 2, 3 and 4 devices across 1 or 2 groups in Casetti et al. [C, SWARNET].
- **Library Wi-Fi on the same channel helps.** The STA and the P2P group share one radio. On the same channel [I] that costs little; on different channels the radio time-slices and throughput roughly halves [I]. Ask for `GROUP_OWNER_BAND_AUTO`, or pin the GO to the STA's frequency.
- **One set-hour** is about 57 MB, which is about 25 s at 18 Mbit/s. Four clients all pulling from the GO share its airtime: about 2 min for 4 × 57 MB. Client-to-client blocks cross the air twice through the GO [I].
- **Battery [I].** A GO beacons and can't doze. Guess 0.1–0.2 W idle, which is about 1% an hour of a roughly 19 Wh battery, and 0.5–1 W while sending. The visualiser's screen costs more than the GO. Measure in Phase 7 with `dumpsys batterystats`.

### 2.7 When Wi-Fi Direct fails

`TransportPlan` gains an `ISLAND` state ahead of `DIRECT` (transport spec §4.3). If there's no group, or `connect()` fails three times, or there's no block progress on the island for 20 s, it falls back in this order:

1. The internet swarm (which works on mobile data).
2. The mobile-data fetcher.
3. One relay copy per meet, under the cap.
4. Offline: play what is held.

Retry the island every 60 s, and immediately when a new GO record appears. The relay cap is the existing `EgressGuard` on the station and VM [C, `station.js`], plus a per-meet budget in the pointer record (for example `relayBudgetMB: 120`). The phone refuses to start a relayed fetch once the meet's relay fetcher is named in a GO record.

## 3. Coordination channel: group details and presence

### 3.1 What has to be exchanged

GO records (network name, passphrase, frequency, capacity, held percentage, relay-fetcher flag, island key, expiry), refreshed about every 60 s. Presence beyond GOs is optional. The listener count rides on the island's existing sketch gossip [C, `sketch.js`].

### 3.2 Option (a): HyperDHT, recommended

- **Meet-day key** `K = HKDF(meetId, "brocast/meet/1", UTC date)`. The topic is `H(K, "topic")`.
- **Each GO** uses a fresh keypair that is not the listener's identity key. It does `announce(topic, goKeyPair)` and `mutablePut(goKeyPair, seal(K, record), {seq})`. The record (about 200 bytes) fits a DHT value [I].
- **Lifetimes.** Announces last 20 min and mutable records 48 h in the DHT cache (`hyperdht/index.js:622-642`) [C]. Expiry is set inside the record (10 min), so a stale record is ignored.
- **It works on this Wi-Fi.** DHT RPCs don't need a peer connection, and the phone already found the station record [F].
- **Cost.** About 2 DHT round trips per join, each roughly 1–3 s [I]. No server, no new dependency, already in the stack.
- **Limits.** It needs UDP to the internet, so it fails on UDP-blocked venues. Browsers on the relayed DHT have no `mutableGet` [C, transport spec §2].

### 3.3 Option (b): Marmot / White Noise over Nostr

**Facts:**
- The Marmot spec repo and MDK are **MIT** [C]. The legacy White Noise Flutter app is AGPL-3.0, and each platform client has its own licence [C].
- The MIP-era documents are deprecated in favour of a reorganised spec [C].
- MDK ships UniFFI Kotlin and Swift bindings (MarmotKit), a C ABI, and WASM marked compile-only [C].
- A TypeScript implementation exists, `@internet-privacy/marmot-ts`, which brings its own Nostr adapter (applesauce or nostr-tools) [C]. Its licence and whether it runs in Bare are unverified [I].
- Encrypted media uses the `blossom-v1` locator (BUD-01 GET, BUD-02 upload, http(s) only) with ChaCha20-Poly1305 keys taken from the MLS epoch. **A device that joins later can't open media from an epoch whose secret it never had** [C].
- MDK had a Least Authority audit, final report March 2026 [C].

| | (a) HyperDHT records | (b) Marmot over Nostr |
|---|---|---|
| Works at the library | Yes [F] | Yes: Nostr is WSS on 443 [I] |
| Works where UDP is blocked | No | **Yes.** Its main advantage |
| Joining strangers | Anyone with the sticker reads the records | MLS needs a current member to fetch the newcomer's KeyPackage, commit, then send a Welcome [C, marmot-ts]. With no organiser on site, members would have to auto-add anyone with the sticker, so MLS confidentiality equals sticker secrecy: none |
| What it would add | n/a | Forward secrecy and removal, which matter for private crews, not for a lamppost |
| Integration cost | None | Rust `.so` via JNI with SQLCipher storage, or marmot-ts in Bare (needs a WebSocket and TLS client in Bare: unknown, transport spec §6.1). A Kotlin WebSocket needs a third-party library, against the framework-only rule |
| Metadata | DHT nodes see the topic hash, GO keys and the library IP | Relays see IP, pubkey and timing. The content is sealed |
| Operations | none | Public relays have rate limits, size limits (published in NIP-11), retention rules and sometimes NIP-42 auth or payment [C exists, I for values] |
| Fallback for files | Island, then relay | Blossom over HTTPS. But someone pays the egress, and public Blossom servers' policies probably bar DJ sets, so in practice it means self-hosting [I] |

**Recommendation.** Use (a) now. Later, for UDP-blocked venues, add **plain Nostr events**, not MLS: an addressable kind (30000–39999) with a `d` tag for each GO record, or an ephemeral kind (20000–29999) for presence, sealed with the same `K` and with NIP-40 expiration [C, kinds per NIP-01]. Keep Marmot for "private meets" with a named organiser, after the MVP. A Blossom mirror of visuals and photos only (small files) is a possible HTTPS fallback: put SHA-256 beside BLAKE2b in the catalog. Never put sets on third-party Blossom servers.

### 3.4 Security

| Threat | Effect | Mitigation |
|---|---|---|
| Hostile attendee publishes fake GO records (it knows `K`, because the sticker is public) | Phones waste joins, or join a group with nothing in it | After joining, the island Noise key must equal the record's `island` key, or the phone leaves. Rank groups by held percentage confirmed in hellos. At most 3 failed joins per GO key, then ignore that key for the meet. Choose GOs at random among the qualifying ones, so flooding a topic doesn't capture everyone |
| Malicious GO | It sees encrypted traffic and IPs only. It can't forge sets, because blocks are verified against the station-signed Hypercore and the catalog BLAKE2b [C, `builder.js`] | Isolation is already done by Noise. The island accepts only `brocast` swarm connections |
| Spoofed screen QR | Same as a fake GO record | Same checks. The UI shows the station from the sticker part, verified |
| Sybil flood of reactions or sketch on the island | Noise | Existing limits: 3 s rate, 3 hops, blocklist [C, `mesh.js`] |
| Malformed visual or photo blobs | Parser bugs | Hash-checked against the catalog before parsing [C, `visuals.js`]. Keep size limits on everything |
| **Who attends** | DHT nodes can link the library's public IP to a topic hash. Anyone holding the sticker can watch the GO count | Daily topic rotation. GO keys are throwaway, not the nym key, so attendance doesn't link to a listener. Clients never announce. Privacy mode never hosts |

## 4. The long-lived sticker QR

### 4.1 What it carries

`brocast://m/<meetId>?s=<stationKey>&k=<recoveryFp>&v=1&sig=<sig>` in base32: about 200 characters, which is QR version 9 or 10 at level M [I]. It prints reliably at 3 cm or more.

| Field | Why |
|---|---|
| `s` station key (32 B) | Root of trust, as in today's `brocast://station/<key>` [C, `station.js`] |
| `meetId` (16 B random) | Names this place's meets. Derives `K` and the topic. **Public by design** |
| `k` recovery-key fingerprint (8 B) | Allows station key rotation even if the station key is stolen (§4.2) |
| `sig` station signature over (`meetId`, label, created) | Stops a fake sticker that uses a real station key with a meet it never made |
| Printed text beside it | The station's three-word code and the meet label, so a person can check them by eye |

**Not on the sticker:** relay keys, the catalog key, schedules. They rotate, and a sticker can't. A `?relay=` hint, as today, may appear on **screen** QRs only.

### 4.2 Rotation and revocation without reprinting

Pointer record v2, which replaces today's `{catalog, length, shards}` (`station.js` mutablePut) [C]: `{v:2, catalog, length, shards, relays:[keys], meets:{<meetId>:{status, next, relayBudgetMB}}, successor?, expires}`.

- **Relay rotation:** edit `relays`. Phones always read the latest record. Today's `?relay=` in the QR becomes a hint only.
- **Revoking or pausing a meet:** set its `status`. The app shows "this meet is paused or ended" and doesn't host or join.
- **Station key rotation:** a `successor` record signed by the old key, as in the work-queue backlog [C]. If the old key is stolen, the **recovery key** (kept offline, its fingerprint on every sticker) signs the successor, and a record signed only by the recovery key wins.
- **Revoking a stolen key:** the recovery key signs `revoked`, and the app then distrusts the old key's catalog.

### 4.3 Keeping the record alive for months (U5)

Mutable records expire from DHT caches after 48 h [C]. So:

1. The home station refreshes the record every 12 h, which it can do only while it runs.
2. Any phone that holds the latest signed record re-puts it unchanged every 24 h. A HyperDHT node accepts a correctly signed value from anyone (`persistent.js` `onmutableput` checks the signature) [C]. Doing it needs a low-level `dht.request` in our plugin, because the public `mutablePut` wants the secret key [I].
3. The VM relay could re-put the record too [I].

`expires` inside the value stops an old record from being replayed forever.

### 4.4 Abuse: a fake sticker pasted over a real one

- **A fake station key:** the app works but plays the attacker's station. Mitigations:
  - "First time seeing this station" and the three-word code shown big, to compare with the printed text and the meet's public channels.
  - Stations seen before are pinned.
  - Later, the station directory (h62).
- **A non-brocast URL** (phishing through the camera app): tell people to scan in-app. In-app Scan accepts only `brocast://`.
- **A real station key with a made-up meet:** rejected, because `sig` fails.
- **Physical measures:** tamper-evident vinyl, and the station's public page lists where its stickers are.
- **Stated limit:** a QR can't stop someone covering a sticker. The design only makes the substitution visible.

## 5. Phased build plan

Every test needs the user's go-ahead first (token rule; no tests unprompted), and the sound etiquette applies. Station and relay runs auto-stop after 10 min, and relay tests are capped at one set. A subagent briefing for each phase: the rules in CLAUDE.md and memory, the files it may touch, the report format (≤8 lines: result, decision needed, next).

| # | Phase | Model / effort | Output | Cheap check |
|---|---|---|---|---|
| 0 | **Manual Wi-Fi Direct test**: laptop ↔ Pixel, both on the guest Wi-Fi | Main session, or Haiku / low writing the command list | Notes in this doc | Below |
| 1 | **Wi-Fi Direct probe** in the Test bench: `WifiDirect.kt`, plain Kotlin plus framework; `createGroup` and `connect` with credentials; logs group, clients, IPs, frequency, STA state; driven by an adb broadcast like `TickWindowReceiver` | Sonnet / medium | Kotlin, manifest permissions | Galaxy as GO, Pixel as client: no taps after the one-time grant; both keep the guest Wi-Fi; `ping 192.168.49.1`; client cap measured with the laptop as a third client |
| 2 | **Island swarm** in the engine: GO bootstrap node, `Mesh.attachSwarm()`, worklet RPC `island {role, host, port}`, `via: island` | Sonnet / high (Opus review) | `pears/engine/island.js`, worklet wiring | Laptop: `tools/island-test.js` across two network namespaces, station off, byte-identical set and visual. Then phones: one set and visuals over P2P while the internet swarm logs no path |
| 3 | **Coordination over HyperDHT**: meet-day key, sealed GO records, announce, lookup, rank, Noise-key check | Sonnet / medium | `pears/engine/meet.js` | Laptop on the public DHT: put, look up, open the record; a forged record is rejected; finishes in under 10 s |
| 4 | **Sticker QR and pointer record v2**: format, signatures, recovery key, re-put keeper | Opus / medium (design), Sonnet / low (code) | `station.js --meet`, app parser | Unit tests: parse and verify, bad signature, revoked, successor; `station-qr.png` scans in the app |
| 5 | **Group policy and transport**: GO eligibility, capacity, hopping, on-air-first fetch, island sharing on metered phones, `TransportPlan` `ISLAND` state | Opus / medium (plan), Sonnet / medium (code) | `TransportPlan.kt`, `policy.js` | `simtest` timelines: no group → host; full → new group; GO leaves → rejoin; metered phone shares on the island only |
| 6 | **Fallbacks under caps**: relay fetcher per meet, mobile-data fetcher, refusal once the budget is spent | Sonnet / medium | worklet and plan | Laptop: one set through the relay, egress counted; a second phone refuses to relay |
| 7 | **Field test** on healthguest: Galaxy and Pixel, with the laptop as a third peer and no station on site | Main session | Results in this doc | All sets and visuals byte-identical; plays in sync (quicktest); battery per hour noted |
| 8 | Later: plain Nostr fallback for coordination; BLE beacon of the sealed group record for phones with no internet; Marmot for private meets | Opus / high, design first | Separate note | n/a |

### Phase 0 in detail (no app code)

**Laptop (Intel; managed plus P2P-GO at the same time [F]):**
1. `nmcli -f GENERAL.STATE dev show wlp0s20f3` confirms it is on the guest Wi-Fi. `iw dev wlp0s20f3 link` gives the frequency F.
2. Make the laptop the GO on F, so the channel is shared: `wpa_cli -i p2p-dev-wlp0s20f3 p2p_group_add freq=F`. Then `wpa_cli -i p2p-wlp0s20f3-0 wps_pbc`, or read the passphrase with `p2p_get_passphrase`. NetworkManager may contend for wpa_supplicant. If it does, use `nmcli con add type wifi-p2p ifname p2p-dev-wlp0s20f3 wifi-p2p.peer <Pixel MAC>` instead, which uses WPS PBC. Check both syntaxes on the machine first [I].

**Pixel:** Settings › Network & internet › Internet › Network preferences › Wi-Fi Direct, then pick the laptop and accept PBC. This menu is unconfirmed on Android 16 Pixel builds [I]. If it's missing, use the Galaxy (Settings › Wi-Fi › ⋮ › Wi-Fi Direct) for Phase 0 and do the Pixel in Phase 1.

**Pass if all of these hold:**
- `adb shell ip -4 addr` shows `p2p-*` with `192.168.49.x` **and** `wlan0` still on the guest Wi-Fi.
- `adb shell ping -c3 192.168.49.1` succeeds.
- UDP passes: `nc -u` both ways on any port.
- TCP: `nc` sends a 50 MB **Opus** test file (no raw audio), then `sha256sum` matches. Log Mbit/s.
- The guest internet still works on the phone during the test (`adb shell ping -c1` to a public host). Compare with the client isolation already seen on `wlan0` (ICMP dropped).

**Stop if** the phone drops the guest Wi-Fi when it joins. That's U1; record the model and the frequency.

## 6. Changes to existing designs

- **Transport selector spec §4.3:** add `ISLAND` ahead of `DIRECT`. Add `via: island` to `docs/engine-api.md`.
- **`policy.js`:** island sharing follows the Wi-Fi rules even on metered phones (§1.4). Flag it to the user, because it changes a stated rule.
- **Station pointer record:** v1 becomes v2 (§4.2). Old phones read `catalog` and ignore the rest.
- **Work queue item 3** ("Nearby phone-to-phone transport") becomes Phases 1–2 here. **Item 4** (peers as blind relays) gives way to mobile-data fetchers for this scenario.
- **Design §262** says nearby sync uses Wi-Fi Aware, but neither test phone supports it [F]. Time sync stays on GPS and NTP, and this design adds no timing path.

## 7. Open questions for the user

1. Is island sharing on metered phones acceptable (it costs no data, only battery)?
2. What is the per-meet relay budget (suggested 120 MB, about 2 set-hours)?
3. Who holds the recovery key offline, and is a second signer needed?
4. Is a "Host a group" switch on by default, given its battery cost?

## 8. What this design does not cover

- Browsers. They can't do Wi-Fi Direct.
- iOS.
- Live shows.
- Moving the station off the payments VM, which is still in the backlog.

## 9. Sources

- WifiP2pConfig.Builder (network name rule, passphrase, band, API 34/36/37 methods): https://developer.android.com/reference/android/net/wifi/p2p/WifiP2pConfig.Builder
- Wi-Fi Direct guide (permissions, Location mode, GO selection): https://developer.android.com/develop/connectivity/wifi/wifi-direct
- Wi-Fi Network Request API (prompts the user): https://developer.android.com/develop/connectivity/wifi/wifi-bootstrap
- Local network permission (Android 16 opt-in, 17 enforced, NEARBY_DEVICES group, EPERM): https://developer.android.com/privacy-and-security/local-network-permission
- wpa_supplicant `max_num_sta` default: https://android.googlesource.com/platform/external/wpa_supplicant_8/+/master/wpa_supplicant/config.h
- Client limits 4 and 10 by device: https://arxiv.org/abs/2307.03126
- Thesis, 6–10 clients: https://etd.ohiolink.edu/acprod/odb_etd/ws/send_file/send?accession=osu1511994424634554&disposition=inline
- SWARNET, stock-Android multi-group (shared 192.168.49.1, legacy-client relays, throughput): https://arxiv.org/abs/2604.07889
- Briar public-mesh research (join with credentials without interaction on Android 10+; service discovery conflicts with hosting), seen only through search snippets, since the pages returned 403: https://code.briarproject.org/briar/public-mesh-research/-/issues/5
- MDK (MIT, MarmotKit UniFFI, C ABI, WASM compile-only): https://github.com/marmot-protocol/mdk
- Marmot spec (MIT, MIP-era deprecated): https://github.com/marmot-protocol/marmot
- Marmot encrypted media (blossom-v1, epoch keys, later joiners): https://github.com/marmot-protocol/marmot/blob/master/features/encrypted-media.md
- White Noise legacy app (AGPL-3.0, per-platform licences): https://github.com/marmot-protocol/whitenoise
- marmot-ts (KeyPackage, commit, Welcome order): https://marmot-protocol.github.io/marmot-ts/getting-started.html
- MDK audit: https://leastauthority.com/blog/audit-of-white-noise-marmot-development-kit-mdk/
- Nostr kinds (NIP-01): https://github.com/nostr-protocol/nips/blob/master/01.md (NIP-11 relay limits and NIP-40 expiration are in the same repo)
- In this repo: `pears/node_modules/hyperdht/lib/{connect.js,holepuncher.js,persistent.js}`, `hyperdht/index.js:622-642` (hyperdht 6.36.0)
