# Mesh gossip: design note

Written 28 Nov 2026, for the user's OK before any code, and revised the same day with the user's decisions (§13).

**Status, 26 Dec 2026 (BL-041): steps 0 to 5 of §11 are written, and not yet run.** Code: `pears/engine/gossip.js`, `peers.js`, `pointer.js`,
`host/worklet.js`, `engine/station-record.js`. Tests: `tools/engine-test.js` (pure), `tools/gossip-sim.js` (a crowd of 1,000), `tools/peer-state-test.js`
(testnet). Where the code differs from the text below, the code is right:

| Design | Built | Why |
|---|---|---|
| Three strikes: disconnect the peer, refuse its key for 1 h | Only its gossip channel is closed, for 1 h | Its music is checked block by block, so it can still be useful and can't do harm. Bans are in memory (§13, Q4). |
| §4: the first beat is accepted within ±1 h, then the index is tied to the boot clock | A beat counts as live at once only if it fits the clock (which the app corrects with flowtime). If it doesn't, the station is live only once later beats keep coming, in step with the clock, for 2 intervals; and never if the first was over 1 h out | With ±1 h accepted at once, a neighbour's stored beat from a station that stopped 50 min ago would have looked live to a phone that had just joined |
| BLAKE2b-128 | BLAKE2b-256 cut to 16 B | It's what `hypercore-crypto` offers on the phone; just as strong here |
| `filter` with `since` and `types` | `want`: 8 bytes that name the station, and whether announces are wanted | Two phones may follow different stations (Pass it on joins any two), and their listeners mustn't mix. Phones on mobile data that don't share ask for no announces. |
| §5: an announce is relayed once per node, "hop limit 2" | It carries a count of its steps: direct peers, then 2 peers, then 2 | One relay per node doesn't limit anything: with 2 onward peers each, every announce would reach about 80% of all listeners. At 1M listeners that is some 900 a second at each phone. |
| `peer_announce`: ms time, `stationLink`, tiers, `wire`, `rk` | 104 B: key, time in s, shares, % held, country, signature; signed for one station | Beats replace `stationLink`. `rk` no longer helps, since a report counts only from a listener the station has met (BL-197); the hello's list is down to 8 keys instead. |
| §9: buckets of `new` by the peer that told | By that peer's network | Keys are free. A person with 1,000 keys on one network still fills one bucket. |
| §9: a tried entry gives way after a failed test dial | It gives way after 12 h without a connection, or a failed dial | The same protection with no extra dials |
| §7: `joinPeer`, 8 explicit peers at most | One at a time, through the dial-back's queue (`dialback.js`) | Hyperswarm halves its own connection limit for one explicit peer and quarters it for four |
| §7: fewer topic look-ups when the tables are full | Not built | It saves nothing: hyperswarm's announce is the same DHT query as a look-up, every 10 min. Only shards (Q3) lower the DHT load. |
| §9: outbound slots | Topic look-ups first; then listeners heard of, up to three quarters of the places, one dial in three from the DHT. Two connections are always of the phone's own choosing. The two best neighbours of the last session are dialled first. | |
| §9: hyperswarm's `maxPeers`, unchanged | Over 3 × `maxPeers` connections, one made **to** the phone ends: never the station, the most useful, nearest or longest-connected | Nothing limited inbound connections. One person could fill a phone, and hyperswarm, which counts them, would then dial nobody. |
| §9: stale-beat rotation whenever 2 or more peers are connected | Only when every place is taken, waiting twice as long each time, up to 2 h | With places free, the phone looks for others anyway. A station that is off for the night would otherwise have every phone changing neighbours every 6 min. |
| Piggybacking rules 1 to 4 | Rules 2 and 4 (announces go with the beat) | A beat costs about 58 B, or 0.66 MB a day at 8 peers. Rule 1 needs `upload` listeners on every core; measure first (test 10). |
| §7: dial only with no fresh beat for 3 intervals and fewer than 2 gossip peers | Not dialled while beats are live, unless no music is coming ("starved": sets still to fetch, none arriving). Without beats, today's rule. | Neighbours can pass beats on and still have no music to give |
| Equal seq: the loser yields | A device yields to any newer record signed after it started; the one started last wins | It also settles two devices with one key that take turns raising the seq |

Models: Lightning BOLT 7 (signed announcements and updates, timestamps, `gossip_timestamp_filter`, staggered broadcast, pruning), Bitcoin addr
relay (`addr`/`addrv2`, `getaddr`, relay to 2 random peers, rate limits, new/tried tables, eclipse resistance), and TESLA/S-Key hash chains for
the heartbeat.

## 1. Goals and non-goals

**Goals**

- Phones learn the station's state (on air, off air, newest record) **from peers, authenticated by the station**. The record is signed; the
  heartbeat is a hash chain. So phones keep playing and show "connected" with the station unreachable (user, 28 Nov).
- The station can move to another device without phones losing it (§6).
- Phones find more peers than the DHT hands them (peer exchange, PEX), and spend fewer DHT lookups.
- Per-phone cost stays **flat as the mesh grows** from 10 to 1M listeners.
- A lying or spamming peer can't forge state or flood a phone. Eclipse attacks are limited to denial of service and are detected.
- Everything is built on Holepunch's public APIs (Protomux channels, `swarm.joinPeer`, `join`/`refresh`, `mutableGet`/`mutablePut`). No Pears or
  Holepunch module is patched or forked (pears-code-isolation): the new code goes in `pears/engine/gossip.js` and a few lines in
  `engine/mesh.js`, `engine/pointer.js`, `host/worklet.js` and `tools/station.js`.
- No dependency on an NTP offset in the engine. A coarse phone clock is enough (§4).

**Non-goals**

- Relay and NAT traversal (out of scope, user 28 Nov). PEX never carries IP addresses, so it adds no new connection path.
- Audio. Gossip carries metadata only. Audio stays in signed Hypercores, and no raw audio goes over any network.
- Global membership. No phone needs to know every listener.
- A shared listener count. The count depends on where you stand: each phone shows its own HLL sketch estimate (`engine/sketch.js`), and the
  station never sends one.
- Now-playing over gossip. Each phone works out what's playing from the signed running order plus flowtime.
- Consensus. The station is the only source of station state. Beat-report acceptance (quorum of 3 plus the host override) stays as it is.

## 2. What we have today

| Piece | Where | What it does | Gap |
|---|---|---|---|
| Station pointer record | `engine/pointer.js` | DHT mutable record `{catalog, length, shards}`, seq = catalog length, signed by the station key. Passed as `st` in every hello, announced on the station topic, cached in `store.station.json`. | Good. It changes only when a new edition comes out, so it says nothing about whether the station is up **now**. Its seq is tied to the catalog length, so a handover can't raise it. |
| Station sighting | `host/worklet.js` `heard()`/`sawStation()` | `seen` (an age in ms, so clocks needn't agree) and `up` (connected to the station now) go in the hello. A stale-to-fresh step is passed on once, and a phone without the station looks it up again after 0–10 s, at most once a minute. | **Unsigned**: one peer can fake a sighting (bounded only by the 1/min limit). It spreads only when a hello is re-sent. At 1M listeners, every phone with fewer than 2 `up` neighbours dials the station within 10 s of its return: a thundering herd. |
| Station backoff | `watch()`/`resolve()` | 30 s, then 60 s steps for the first 10 min, then doubling to 10 min, each ±30%. The dial is skipped when 2 or more neighbours say `up`. | It assumes phones should dial the station. At scale they shouldn't (§7). |
| Beat reports | `engine/reports.js` | Each phone's own Hypercore. The hello carries `reportsKey` plus up to 64 keys it has learned. | 64 hex keys (about 8 KB of JSON) in every hello, sent again on every change. |
| Reactions | `mesh.js` `react()` | Ed25519-signed, 3 hops, deduplicated by id, 1 per 3 s per sender. | This is already the pattern we want: signed, hop-limited, rate-limited. |
| Hello transport | `brocast/hello/1` | JSON, re-sent whole at most twice a second. | Not incremental, and a filter is impossible. |
| Laptop test | `tools/peer-state-test.js` | Testnet with a station plus 2 phones: forged records, record from a peer, restart re-find within 15 s, cache-only start. | No heartbeat, no handover, no PEX, no spam or eclipse cases. |

## 3. Message types

A new Protomux channel, **`brocast/gossip/1`**, is added in `_onconnection` next to the hello. An older engine never opens it, so both versions
run side by side. Encoding is `compact-encoding` binary, not JSON (hex JSON doubles the size). The Protomux message id gives the type, so there
is no type byte. Ed25519 signatures (`hypercore-crypto`) cover `"brocast/gossip/1/" ‖ type ‖ body`. The domain tag keeps a gossip signature from
being replayed as a reaction. Nyms are never sent: every phone derives a peer's nym from its public key (v2).

| # | Type | Analogue | Authenticated by | Fields | Size |
|---|---|---|---|---|---|
| 1 | `beat` | `channel_update` keep-alive, TESLA key disclosure | the station's hash chain (§4), with no signature | `tag` u8 (record seq mod 256, naming the chain) · `i` uint (beat index) · `h` 16 B (chain preimage) · `flags` u8 (state 2 bits: on air / off air, planned / maintenance; bit 2 = `backAt` set) | ~21 B |
| 2 | `station_record` | `channel_announcement` | the station key: hyperdht's mutable-record signature, as today | the packed pointer record: `key` 32 · `seq` uint · `value` (512 B or less) · `sig` 64. Its value gains `chain` and `state` (§4). | ~220 B |
| 3 | `peer_announce` | `node_announcement` / `addrv2` entry | the peer's swarm key (`mesh.keyPair`) | `key` 32 · `ts` uint ms · `flags` u8 (share, announce, stationLink, tier 2 bits, country present) · `wire` uint · `held` u8 (% of the library held) · `cc` 2 B ISO 3166 alpha-2, optional · `rk` 32, optional (beat-reports core key) · `sig` 64 | ~145–147 B |
| 4 | `filter` | `gossip_timestamp_filter` | not signed (it concerns this link only) | `since` uint ms · `types` bitmask | 8 B |
| 5 | `getpeers` | `getaddr` | not signed | `max` u8 (16 or fewer) | 2 B |
| 6 | `peers` | `addr` | each entry carries its own signature | a list of 16 or fewer `peer_announce` | 2.4 KB or less |

**Country (`cc`):** included only while the listener has **Show my country** on, and never in Privacy mode. Since it rides in the announce, it may
reach phones beyond direct neighbours (user, 28 Nov). A receiver shows it only when it's present and the flag bit is set. The existing
`brocast/country/1` flag channel stays for direct neighbours.

**Limits:** a frame over 2.5 KB, a list over 16 entries, a record value over 512 B or an unknown `state` closes the channel. An unknown **type**
number is ignored, so new types can be added later. The station record also stays in the hello (`st`), sent once per connection, as the way a
phone starts up.

**No IP addresses** in `peer_announce`. A phone dials a learned key with `swarm.joinPeer(key)`, and HyperDHT finds the address. This keeps
listeners' IPs away from strangers 10 hops off, and stays inside "relay/NAT out of scope".

## 4. Heartbeat hash chain, freshness and supersession

**The chain.** For each record it publishes, the station device makes a chain of n = **1024** values from its own device seed:

```
h_n = BLAKE2b-128("brocast/beat/seed" ‖ deviceSeed ‖ stationKey ‖ seq)        secret, never sent
h_k = BLAKE2b-128("brocast/beat/1"    ‖ stationKey ‖ seq ‖ k ‖ h_(k+1))        for k = n−1 … 0
```

`h_0` is the **anchor**. The signed record's value carries `chain: { a: h_0, t0: start (Unix s), iv: 121, n: 1024 }` and `state`, plus
`backAt` if a return is planned. Beat i reveals `h_i`. A phone checks it by hashing `h_i` forward (i − j) times to the last value it accepted,
`h_j` (`h_0` to begin with). Anyone can pass a revealed value on, but nobody can make the next one: the station releases `h_i` only at its time,
and `h_(i+1)` can't be computed from `h_i`.

- **The schedule.** Beat i goes out at `t0 + i·121 s`, randomly shifted by up to ±10% (±12.1 s), so beats from many stations or devices never
  line up. A restart of the same device with the same seq rebuilds the same chain, so the chain needs no saved state.
- **Why 16 B (truncated BLAKE2b) is enough.** Forging beat i+1 means finding a preimage of a fixed, known `h_i`: about 2^128 work. The birthday
  bound (2^64) doesn't apply, because the attacker can't choose the target. Every link's input names the station key, seq and index, so no
  precomputed table covers two chains or two positions (no multi-target or Hellman-table attack). The worst result of a break would be faking
  "station live", never audio or catalog data, which stay under Ed25519 and the Hypercore Merkle trees.
- **Why 1024 beats, with a new chain at least once a day.** 1024 × 121 s ≈ 34.4 h. The station starts a new chain (a new record, seq + 1) with
  every new edition and, failing that, 24 h after `t0`, which leaves about 10 h spare before a chain runs out. This choice:
  - bounds a returning phone's catch-up to 1024 hashes or fewer (well under 1 ms);
  - limits a leaked device seed to one day's chain;
  - rides on the record re-signing the station already does (about 200 B flooded once a day);
  - lets the station hold the whole chain in memory (16 KB).

  A chain per edition alone wouldn't do, because editions can be days apart.
- **Record seq is decoupled from the catalog length.** The value already carries `length`, so seq becomes a plain counter that only goes up. It
  rises with each edition, each new chain and each handover. Older engines only compare seq, so they keep working.

**Freshness from the index, not from a synced clock.** No NTP offset is needed in the engine.

- Expected index `e = floor((now − t0) / 121 s)`, from the phone's own wall clock. A phone's network-set clock is accurate to seconds; this check
  is coarse.
- **First beat after start:** accepted if `e − 30 ≤ i ≤ e + 30` (±1 h, so even a badly set clock works). From then on the phone ties index to
  its **boot clock**: `e' = i_first + (boot elapsed / 121 s)`, and later beats must fall within `e' − 3 … e' + 3`. Wall-clock errors stop
  mattering once the first beat has arrived.
- **"Station live"** = the newest accepted index ≥ `e' − 2` (about 4 min, allowing for the ±10% shift and up to 7 hops of relay) and a state of
  on air. Liveness counts **indexes**, not arrival times, so a replayed old beat can't extend it. Playback never waits on it: phones play off
  flowtime regardless.

**Flags are hints.** The chain authenticates only the index, so a relay could flip `flags`. A phone never acts on beat flags alone. A flag that
differs from the signed record's `state` only prompts it to fetch the record: from the sender's `st`, or with a `mutableGet` jittered 0–10 s.
Planned off air and `backAt` live only in the signed record, which is flooded at once when it changes (§5). The beat flags just let a change be
noticed within one hop.

**Supersession and dedupe** (BOLT 7 style: older is ignored and not relayed):

| What | Kept | Newer means | Dedupe |
|---|---|---|---|
| `station_record` | the newest per station | higher `seq` (hyperdht's own rule). A record with the same seq but a different value: the lower BLAKE2b of the value wins (deterministic). | by seq |
| `beat` | the newest per chain | same `tag` as the current record, and higher `i`. A beat for an older chain is dropped. | by (tag, i): nothing more is stored |
| `peer_announce` | the newest per key | higher `ts`, within `now − 2 h ≤ ts ≤ now + 60 s` (coarse clock; a future ts is a strike) | BLAKE2b-128 hash set, 1 h, 8k entries or fewer (128 KB) |

| Type | Relay only if | Keep for | Pruned when |
|---|---|---|---|
| `beat` | `i` is newer and within the window | the newest index only | its chain is replaced |
| `station_record` | `seq` is newer | for good (the cache file, as today) | replaced by a higher seq |
| `peer_announce` (new table) | under 10 min old (Bitcoin's addr rule) | 2 h | no fresher announce for 2 h |
| `peer_announce` (tried table) | n/a, never relayed from tried | 24 h after the last successful connection | 24 h, or 3 failed dials in a row |

## 5. Propagation

| | `beat` | `station_record` | `peer_announce` |
|---|---|---|---|
| Origin | The active station device, to its direct peers, on the schedule above. | The station: on every new seq (edition, new chain, state change, handover). | Each phone, to its direct peers: on connect, then every 30 min ±30%. |
| Who relays | Every node, to every gossip peer except the sender, and only peers whose `filter` asks for type 1. | Every node, to every gossip peer except the sender, **at once**, with no filter and no stagger: it's rare and urgent. | A bounded random walk (Bitcoin): a fresh announce goes on to **2 random peers**, chosen per `(key, day)` with a salted hash so repeats take the same path. Hop limit 2, enforced by the receiver as at most 1 relay per announce per node. |
| Stagger | 0–1 s at random per relay, then held per link until it can ride other traffic: up to 2 s on a busy link, or until the next keepalive tick on an idle one (§5.1). A newer index arriving in that wait replaces the queued beat. | none | A batch queue flushed **with the next beat** on each link (BOLT's staggered broadcast), so it goes in the same frame. If no beat comes for 2 intervals, a 30 s ±30% timer flushes it instead. Duplicates in the queue merge. |
| Reach | The whole mesh (flood), in about log(N)/log(d−1) hops. | The whole mesh. | About 7d nodes per announce, the same at any N. |
| Answering `getpeers` | n/a | n/a | Once per connection (Bitcoin `getaddr`). Up to 16 entries: 8 from tried, 8 from new, at random. Never the asker's own entry. |

**Filter:** on channel open each side sends `filter`. Until it arrives, only the newest `station_record` and `beat` are sent (BOLT 7). A fresh
phone sends `since = now − 10 min`. A phone resuming from its cache sends its last receive time.

### 5.1 Piggybacking (user, 28 Nov)

A 21 B beat sent on its own costs about **70 B of overhead** in its own packet. Checked in `pears/node_modules` (hyperdht 6.36,
@hyperswarm/secret-stream 6.9.2, protomux 3.13.0, hypercore 11.40.3, udx-native 1.22.1); nothing there is modified:

| Layer | Overhead per frame or packet | Status |
|---|---|---|
| IPv4 + UDP | 28 B (48 B on IPv6) | standard |
| UDX packet header | 20 B | **inferred**: the libudx C source isn't vendored, only prebuilt `.node` binaries |
| secret-stream frame | 20 B: a 3 B length plus ABYTES = 17 (a 1 B tag and a 16 B Poly1305 MAC) per `write()`. See `_write` in `@hyperswarm/secret-stream/index.js`. | confirmed |
| Protomux message | about 2 B alone (channel id and message type); about 4 B inside a batch (a length varint, plus a channel switch) | confirmed (`protomux/index.js` `_sendBatch`) |
| **A beat alone** | 21 + 2 + 20 + 20 + 28 ≈ **91 B** on IPv4, and the receiver's UDX ack on top (inferred) | |

**What actually coalesces:**

- **UDX packets (inferred, not confirmed).** udx-native's JS `_writev` passes each streamx batch to `udx_stream_write` as a single request. The
  packetiser is in the C library, which can't be read here. No Nagle-like timer is visible in the JS or the bindings. So assume each separate
  secret-stream write becomes its own packet or packets, and that two writes made in the same tick are **not** reliably merged into one packet.
- **Protomux batching (confirmed).** `mux.cork()`/`uncork()` merges every channel's messages on a connection into **one secret-stream write**.
  Our gossip channel and Hypercore replication share that mux, because `Protomux.from(conn)` returns the same instance.
- **Hypercore corks while serving blocks (confirmed).** `replicator.js` `_handleRequests` keeps the mux corked through the request loop. It emits
  the public `upload` event on the core session synchronously, **just before** `wireData.send` of the block. A session becomes a monitor simply
  by listening for `upload` (`maybeAddMonitor`).
- **Keepalive (confirmed).** HyperDHT sets `connectionKeepAlive: 5000`. secret-stream sends an empty 20 B frame after 5 s with no writes, and
  restarts that timer on every write. So an idle link already puts out a frame of about 68 B every 5 s, and the radio is already waking for it.

**Rules, all in our plugin (`engine/gossip.js`):**

1. **Busy link (blocks going to that peer).** Queue the beat for the link, and listen for `upload` on the catalog and set cores. In that handler,
   send the queued beat and any queued announces on the gossip channel. They join the corked batch and go out in the block's secret-stream frame
   and UDX packets. Cost: about **25 B per beat** (21 B plus about 4 B of batch framing), and only rarely an extra packet when the batch tips
   over an MTU boundary. If no `upload` comes within **2 s**, fall back to rule 2.
2. **Idle link, or no upload in 2 s.** `mux.cork()`, send the beat and every queued announce, then `mux.uncork()`: one frame, one packet. That
   write restarts secret-stream's keepalive timer, so the next empty keepalive moves back. On average the beat costs its bytes plus about half a
   keepalive frame: about **58 B per beat** (inferred).
3. **Option (needs the user's OK, §13 Q5): own the keepalive.** Take over the keepalive with the public `conn.setKeepAlive(0)`, and have our
   plugin send a gossip-channel frame every 5 s of silence instead. Queued beats and announces wait for that tick (5 s or less per hop, about
   35 s over 7 hops at 1M, well inside the 242 s liveness limit). Every beat then rides a frame that would be sent anyway, at about **25 B**.
   The risk: NAT bindings now depend on our timer.
4. **Announces never get their own frame.** They are flushed with the beat on that link (above), so a link sees one gossip frame per beat,
   not one per beat plus one every 30 s.

**Radio wakeups saved.** Every gossip byte rides a packet that already exists (a block, or a keepalive frame under rule 3) or replaces most of
one (rule 2). A beat adds **no wakeups** on busy links or under rule 3, and at most about 0.5 frame per link per beat under rule 2. Announce
flushes drop from 2,880 timer frames a day per link (every 30 s) to none of their own.

## 6. Station handover between devices

Only the **station key** moves to the new device. Each device's chain comes from its own device seed.

1. The new device builds a fresh chain (§4) and publishes a record with **seq = the highest seen + 1** and its own anchor and `t0` = now. It
   publishes with `mutablePut` and floods it as a `station_record` to its peers.
2. Peers flood the higher-seq record at once (about 220 B, rare). Each phone switches to the new chain as soon as the record arrives. Beats with
   the old `tag` are dropped from then on, **even if the old device stays up**.
3. The old device yields when it sees a higher seq it didn't sign: it stops beating and logs it for the host. If the new device's record didn't
   reach it, phones still ignore its beats.
4. **Forks.** Two devices publishing at once are settled by the higher seq. With equal seqs, the rule in §4 decides (the lower value hash wins),
   and the loser yields.
5. **Gap.** There is about one interval between the old device's last beat and the new device's first, which goes out right after its record.
   That is under the 2-interval liveness threshold, so phones keep showing "connected".

**The catalog must move too.** The record names the catalog key, and the catalog Hypercore is signed by its own key (from the station's Corestore
primary key). So either that key moves with the station key, or the new device starts a new catalog. A new catalog makes today's phones warn
"restart to follow it" (`CATALOG_KEY` in the worklet). Since 26 Dec they follow it instead (§13, Q2).

**Future option: delegation.** The master station key could sign short-lived per-device delegations, `{deviceKey, from, until}`, and each
device would then sign its own records and chains. The master key would never leave a safe place. This fits the h59/h60 co-host handover work. It
isn't proposed for the first build.

## 7. Station dialling and the DHT

This is the change that makes 1M listeners work. **Phones stop dialling the station** to find out whether it is up. Its beats reach them
through the mesh.

- A phone dials the station (lookup plus topic refresh) only if **all** of these hold: no fresh beat for 3 intervals (about 6 min), fewer
  than 2 gossip peers, and its backoff timer has run out (today's 30 s → 60 s → 10 min ±30% stays the same).
- **Planned off air** (the signed record says off air, with `backAt`): phones go straight to the 10-min backoff until `backAt`, then look once
  within `backAt` + 0–60 s at random. This takes the herd out of a station restart.
- A peer with `stationLink` set is a candidate path to the station. The unsigned `up` from the hello stays only as a hint, and is ignored when no
  fresh beat exists (§9, stale-beat rotation).
- A `station_record` with a higher seq is taken straight from the mesh. A beat with an unknown `tag` prompts one fetch of the record from the
  sender's `st` or the DHT, jittered 0–10 s.

**Hyperswarm and HyperDHT.** The DHT is still the root of discovery and the only source of addresses. PEX feeds it candidates through public
APIs only:

| Need | API used |
|---|---|
| Dial a key learned from PEX | `swarm.joinPeer(key)`, then `swarm.leavePeer(key)` once connected or after it fails, so hyperswarm's explicit-peer list stays at 8 or fewer |
| Fewer topic lookups | With 8 or more fresh table entries, `join(topic, { server, client: false })`; `refresh({ client: true })` only when the tables run low |
| Connection cap | Hyperswarm's own `maxPeers` (4/8/24 per profile in `policy.js`), unchanged |

At 1M listeners, one catalog topic would put about 1.7k announces/s on the roughly 20 DHT nodes nearest its hash. Topics should be sharded
before that (the pointer record already has `shards`; §13, Q3). PEX makes the shards cheap to bridge: shard peers swap keys across shards.

## 8. Rate limits and anti-spam

Checks run in order of cost, so a spammer pays more than the phone it spams.

1. **Frame size and type** (above).
2. **Per-connection token bucket:** 2 KB/s average, 16 KB burst, for all gossip types. Over the limit, messages are dropped and the drops are
   counted.
3. **Cheap supersession:** a beat at or below the known index, or a record at or below the known seq, is dropped before any hashing or
   signature check. So are announce hashes already seen.
4. **Per-origin limits** before verifying:
   - beats: 1 per 10 s per chain;
   - records: 1 per 10 s per station;
   - `peer_announce`: 1 per 10 min per key.

   Anything more is dropped without a check.
5. **Checks:** a beat costs 1–3 BLAKE2b hashes normally, and 1024 at most (the window caps the step). A signature costs about 0.1 ms on a phone.
6. **Strikes:** each of these costs 1: a beat that fails its chain check while the sender's record has the same seq, a bad signature, a future
   ts, a malformed message, an unsolicited `peers`. Three strikes in 10 min: disconnect, and the key is refused for 1 h (in memory for now, next
   to `mesh.blocked`; §13, Q4). Blocked keys (the listener's own blocklist) are never relayed or stored.
7. **`peers` replies:** taken only in answer to our own `getpeers`, once per connection, 16 entries or fewer (Bitcoin ignores large unsolicited
   addr messages).

## 9. Peer tables and selection

Bitcoin's new/tried design, scaled to a phone. Persisted next to the record cache (`store.gossip.json`, about 60 KB).

| Table | Size | Bucketed by | Holds |
|---|---|---|---|
| new | 16 buckets × 16 = 256 | salted hash of the **source** (the peer that told us) | keys heard about, never connected |
| tried | 8 buckets × 8 = 64 | salted hash of the **netgroup** seen at connection (IPv4 /16, IPv6 /32; LAN counts as its own group) | keys we've connected to and got a valid gossip channel from |

- The salt is random per phone and never sent, so an attacker can't aim at a bucket.
- One source can fill **at most one new bucket** (16 of 256 slots), so 1,000 Sybil keys from one peer push out only 16 entries.
- When a bucket is full, the oldest entry is evicted. A tried entry gives way only after a test dial to it fails (Bitcoin's anti-eviction rule).

**Outbound selection** (filling hyperswarm's free slots, `maxPeers` m):

| Slot | Count | Rule |
|---|---|---|
| DHT-sourced | 1 or more | Always at least one connection that came from a topic lookup, not PEX |
| Anchor | 1 (m ≥ 4) | One tried peer remembered from the last session (Bitcoin's anchors) |
| Rest | m − 2 | Half tried, half new. At most ⌈m/2⌉ from one netgroup, but LAN peers are exempt: at a beach, same-Wi-Fi peers are the best ones |

**Eclipse at phone scale.** Everything an attacker could feed a phone (records, beats, catalog, audio blocks) is signed or chained, so an eclipse
can only **withhold**. The audio plays silent and stays in sync, and state goes stale. Detection: **stale-beat rotation.** With no fresh beat
for 3 intervals while connected to 2 or more peers, the phone drops one peer at random and dials a new one from a DHT lookup. It does this at
most once per 3 intervals, which is Bitcoin's stale-tip extra outbound. A Sybil swarm on the topic is limited by the DHT slot and the netgroup
caps. A phone near a big attacker can still be starved, but never misled.

## 10. Battery and data budget

Assumptions:

- d = `maxPeers` = 8 (balanced profile), and every copy is counted both received and sent (worst case).
- 714 beats a day (86,400 s / 121 s), so 714 × 8 × 2 = **11,424 beat copies per phone per day**.
- Per-copy wire costs come from §5.1:

  | What | Per copy |
  |---|---|
  | beat, piggybacked (rule 1 or rule 3) | 25 B |
  | beat, alone (rule 2, on top of the keepalive it displaces) | 58 B |
  | beat, sent naively in its own packet (no piggybacking) | 91 B |
  | announce, riding a beat's frame | about 150 B (147 B plus batch framing) |

- 1–3 record floods a day at about 300 B.
- 50 new connections a day, with 16-entry `peers` replies.

Sets are pre-downloaded, so a phone that holds the whole library mostly has **idle** links. Busy links (fetching or seeding blocks) are the
exception, so rule 2 is the realistic default unless rule 3 is approved.

| Mesh size | Beat hops (latency) | Beats: rule 1/3, 25 B | Beats: rule 2, 58 B | Beats: naive, 91 B | Records | Announces | `getpeers` | **Total, rule 1/3** | **Total, rule 2** |
|---|---|---|---|---|---|---|---|---|---|
| 10 | 1–2 (≤ 2 s; ≤ 10 s under rule 3) | 0.29 MB | 0.66 MB | 1.04 MB | ~15 KB | ~0.2 MB | ~0.05 MB | **~0.55 MB** | **~0.9 MB** |
| 1k | ~4 (≤ 4 s; ≤ 20 s) | 0.29 MB | 0.66 MB | 1.04 MB | ~15 KB | ~0.8 MB (≈ 7d × 48 × 2 × 150 B) | ~0.24 MB | **~1.35 MB** | **~1.7 MB** |
| 1M | ~7 (≤ 7 s; ≤ 35 s) | 0.29 MB | 0.66 MB | 1.04 MB | ~15 KB | ~0.8 MB | ~0.24 MB | **~1.35 MB** | **~1.7 MB** |

- The cost is **flat in N**: one beat per interval whatever the size, and announces have bounded reach.
- Compared with earlier drafts:
  - the first draft (a signed 125 B status every 60 s) cost about 4.5 MB a day;
  - the hash chain without piggybacking cost about 2.5 MB;
  - piggybacking brings it to 1.35–1.7 MB.

  Announces are now the larger part. Lengthening the 30 min re-announce is the next lever if needed.
- **For scale:**
  - Hyperswarm's own keepalives already cost about 8 × 68 B × 17,280 ≈ **9.4 MB a day sent** on 8 idle links (inferred framing, before
    acks), so gossip adds about 15–20% to traffic a phone already pays for;
  - a 1 h set at 160 kbps is 72 MB, downloaded once.
- **Radio wakeups:** gossip adds no wakeups of its own on busy links or under rule 3, and at most about 0.5 frame per link per beat under
  rule 2. Idle links already wake every 5 s for keepalives.
- **CPU:**
  - beats: about 714 × 1–3 hashes a day, a few ms in total;
  - announces: about 2,700 signature checks a day after dedupe, about 0.3 s.
- **Station side:**
  - one beat per interval with no signature, sent to its direct peers only, plus one record signature a day or so;
  - today the station gets about 1M dials when it restarts; with this design it gets about as many as it has direct peers.
- **DHT:** topic lookups drop from about 1 per phone per 10 min to only when the tables run low (§7).

## 11. Migration from the hello-based gossip

Each step ships on its own. Older engines keep working because Protomux opens a channel only when both sides open it.

| Step | Change | Hello fields |
|---|---|---|
| 0 | `engine/gossip.js`: encoding, chain build and check, index window, signatures, dedupe, token buckets, tables. Pure code, tested without a network. | unchanged |
| 1 | `pointer.js`: seq becomes a counter, and the value gains `chain`/`state`/`backAt`. Older engines check only seq, so they keep working. `tools/station.js` builds chains and re-anchors daily or with each edition. | `st` gains the new fields |
| 2 | Open `brocast/gossip/1` in `mesh.js`. Flood `station_record`, relay `beat`, apply the filter. Piggybacking rules 1, 2 and 4 (§5.1): `upload` listeners plus a cork fallback. Rule 3 only after the user's OK. | unchanged |
| 3 | The worklet takes liveness from beats when present, falling back to the hello's `seen`. Then the dial rules of §7, the planned-off-air backoff, and the old device yielding (§6). | `seen`/`up` still sent |
| 4 | PEX: `peer_announce` (with `cc` under the country rule), `getpeers`/`peers`, the tables, `joinPeer` feeding, the DHT/anchor slots, stale-beat rotation. | unchanged |
| 5 | Beat-report keys travel as `rk` in announces. The hello's `reports` list shrinks to 8 keys. The station's quorum and override are untouched. | `reports` trimmed |
| 6 | With a `wire` bump, once no engine older than step 3 is seen: drop `seen`/`up` from the hello. `st` stays. | `seen`, `up` removed |

## 12. Test plan

Laptop only, on a HyperDHT testnet, with no sound and no phones. `tools/station.js` gets a `--beat-seconds` test flag, so tests run 5 s
intervals instead of 121 s. Phone runs are queued in the work queue's "Tests waiting" and done together.

**Extend `tools/peer-state-test.js`:**

1. **Forgery:** each of these must be refused:
   - a beat with a random `h`;
   - a beat whose index has been raised;
   - a beat from another station's or an older seq's chain;
   - a record with a tampered chain anchor;
   - a `peer_announce` with a changed field or `cc`;
   - a gossip signature replayed as a reaction body;
   - an announce `ts` 2 min in the future.
2. **Replay and clock:**
   - replaying captured old beats doesn't make "station live" fresh;
   - a phone whose clock is 20 min wrong still accepts current beats (the first-beat window), then tracks them by boot clock.
3. **Chain:** A–B–C, where C has no DHT topic results.
   - C sees beats within 10 s and never dials the station.
   - A station restart (the same device, same seq, same chain) reaches C within one interval.
   - A daily re-anchor (forced early) moves every phone to the new chain without a gap.
4. **Handover:**
   - Station device S1 is beating. S2 takes the station key and publishes seq + 1 with its own chain, and S1 stays up.
   - Every phone follows S2 within one interval and drops S1's beats. S1 yields.
   - "Station live" never drops during the switch.
   - Equal-seq fork: S1 and S2 publish the same seq. The deterministic winner is kept everywhere, and the loser yields.
5. **Planned off air:** the station publishes off air with `backAt` = +60 s and stops beating. No phone dials it before `backAt`. All are back
   within `backAt` + 75 s.
6. **PEX:**
   - Phone D joins with client lookups off and reaches 3 or more peers through `getpeers` alone. Its tables survive a restart.
   - `cc` appears only while Show my country is on, and never in Privacy mode.
7. **Spam:**
   - A phone-sim "spammer" sends 1,000 beats with bad `h`, 1,000 announces and a 50 KB frame.
   - It is cut off after 3 strikes and nothing is relayed.
   - The victim does 3 or fewer chain checks and 20 or fewer signature checks.
8. **Sybil:** a spammer gives 500 keys from one source. They take up 16 or fewer new-table slots.
9. **Budget:** 6 phones for 10 min at a 121 s interval. The gossip bytes counted on the channel stay within 20% of the 10-node row in §10.
10. **Piggyback overhead:** station plus 3 phones on the testnet, at a 5 s beat interval.
    - Count UDP packets and bytes per connection from the UDX stream counters (`rawStream.bytesTransmitted`/`packetsTransmitted`, as
      `mesh.wire()` already reads them). A `tcpdump -i lo` capture is the cross-check, if the user allows it.
    - Runs: piggybacking off (naive) and on, each on a **playing link** (a phone fetching a set) and on an **idle link**.
    - Pass: on a playing link, beats add 25 B per beat or less, and the packet count doesn't change. Record the idle-link figure, which should
      be about 58 B under rule 2.
    - The same counters settle the UDX coalescing question (§5.1, inferred): do two separate writes in one tick go out as one packet or two?

**New `tools/gossip-sim.js`** (in-process, no sockets): random d-regular graphs at 1k and 1M (sampled), checking reach, hop latency,
per-node bytes and the table spread under a 10% Sybil share, against the figures in §10.

## 13. Decisions and open questions

**Decided by the user (28 Nov)**

| Question | Answer |
|---|---|
| Heartbeat interval | 121 s, each beat randomly shifted by up to ±10% |
| Heartbeat form | A hash chain anchored in the signed record, about 21 B, with no signature (§4) |
| NTP offset in the worklet | Not needed: freshness comes from the index against a coarse clock, then the boot clock |
| `backAt` | Only in the signed record, never in every beat |
| Station handover | Must work: a higher-seq record with a new chain, the old chain ignored, forks settled by seq (§6) |
| Listener count in the status | No: the count depends on each phone's view, and each phone shows its own sketch estimate |
| Now-playing in the status | No: each phone works it out from the signed running order plus flowtime |
| Country in `peer_announce` | An optional 2 B ISO code, only with Show my country on, never in Privacy mode. It may spread beyond neighbours. |

**Still open**

1. **Liveness delay:** with 121 s beats, "station not live" shows about 4–6 min after a station dies without warning (the first draft took
   3 min). A planned off air shows at once. Is that delay acceptable?
2. **Catalog key at handover:** answered 26 Dec (BL-025, written, untested): each device writes its own catalog, the record says which counts, and
   phones follow a new one without a restart (`docs/phone-station.md`).
3. **Topic sharding for 1M:** a decision is needed before a large event (the number of shards and how a phone picks one, using the pointer's
   `shards`).
4. **Strike bans:** in memory only (proposed), or kept on the phone across restarts?
5. **Own the keepalive (§5.1 rule 3)?** This replaces secret-stream's 5 s empty keepalive with our own gossip frame, through the public
   `setKeepAlive(0)`. Idle links would then carry beats for about 25 B rather than 58 B (about 0.35 MB a day less), but NAT bindings would
   depend on our timer. The proposal: decide after test 10.
