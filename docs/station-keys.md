# A station's keys: changing, losing and having them stolen (BL-068)

26 Dec 2026. Built, syntax-checked only: neither the engine test nor the app build has been run.

## The idea

A station's key is its identity: the QR code, its name (the nym) and every signed record come from it. So the station names a **next key** in advance, inside its signed record. The next key's secret is made and kept somewhere else.

- A phone keeps the **first** next key it sees for a station, for good.
- To take over, the next key signs its own record, saying which key it takes over from. Phones find it on the DHT, or from any peer that has it, and move.

Because the takeover is signed by the next key and not the old one, it works when the old key is **lost**. Because the phone already knows the next key, a **thief** with the old key can neither name their own nor undo the move.

| Case | Phones that have seen the next key | New listeners with the old code |
|---|---|---|
| Planned change | Follow by themselves | Follow by themselves |
| Key lost | Follow by themselves | Follow while the new station runs |
| Key stolen | Follow by themselves | **May reach the thief: replace the codes** |
| Next key lost, station key fine | Nothing changes, but they can never follow a move | Follow a newly named key (`--replace-next`) |
| Both lost, or no next key named | **Need the new code** | Need the new code |

**So the one thing to do now is name a next key.** It only protects phones that see it before anything goes wrong.

## How to

**1. Name a next key (once).** On a computer that isn't the station, with the stick that will hold it:

```
node tools/station-key.js new --out /media/STICK/next.seed      # prints PUBLIC <key>
```

Start the station with `--next <key>`; it stays named after that. Then copy `station-record.json` from the station's `--dir` to the stick too. It holds no secret, and the takeover needs it. Keep a second stick somewhere else.

**2. Planned change, or the secret is lost but the disk is fine.** Stop the old station, then use the same `--dir`:

```
node tools/station.js --dir <same> --seed-file /path/next.seed --takes-over <same>/station-record.json --keep-store --next <a new next key> ...
```

`--keep-store` goes on with the same catalog and sets: nothing is rebuilt, and phones fetch nothing again.

**3. Stolen, or the disk is lost.** A new, empty `--dir`, no `--keep-store`, and the copy of `station-record.json` **from the stick** (the thief may have changed the one on the DHT):

```
node tools/station.js --dir <new> --seed-file /path/next.seed --takes-over /media/STICK/station-record.json --next <a new next key> ...
```

This rebuilds every set's core (about the size of the library). Phones keep the files they have, but store a second copy of the blocks as they re-share them. Replace the QR codes.

After any move: make the next next key, and destroy the old secret once the move has settled.

## What listeners notice

- The station's **name changes**, since the nym comes from the key. The event log says "The station moved to a new key". A proper notice needs a design.
- The move waits until music stops, because it restarts the engine and library. The app is told again every 10 min until it has moved.
- The old entry leaves Listened before; the new one takes its place.

## Warnings the station prints

`RECORD-WARNING`: the DHT, or a listener, has a record of this station that this data directory didn't sign. Either the directory is an old copy, a second device is running with the key, **or someone has stolen it**. If you can't explain it, do step 3.

`YIELDED`: another device signed a newer record with this same key after this one started. This device goes on serving music but signs nothing more, so listeners follow one of them. To take the station back, restart this one: the device started last wins.

## A planned stop

Write the minutes until the station is back into `<dir>/back-in`, then stop it (SIGTERM). It signs one last record that says so (`OFF-AIR`), and phones don't look for it before that time. The music goes on. If it's back sooner, phones hear of it from the first of them it reaches, or at the time it gave.

## Details

- Record value: `{ catalog, length, shards, next?, from? }`, an ordinary HyperDHT mutable record. Older apps ignore the new fields.
- `seq` used to be the catalog's length. It's now a counter that only goes up, so a field can change without a new edition.
- The new station puts the old key's last record back on the DHT every 12 h, and announces on the old key's topic, so old codes keep working. Its hello carries that record as `sp`.
- Phones ask the DHT once an hour whether the next key has taken over, or every 10 min once the station has been out of reach that long.
- Phone files: `<store>.succession.json`. Station files: `station-record.json`, `took-over.json`, with no secrets in them, and `beat-seed`, which is one: it makes this device's heartbeats (`docs/mesh-gossip-design.md` §4). Each device makes its own; don't copy it.
- Code: `engine/succession.js`, `engine/station-record.js`, `tools/station-key.js`; the app's part is `successor` in `MainActivity.kt`.
- The station's Blossom identity comes from the same key, so it changes too. Servers that allow uploads by key need the new one.

## Not built

- The next key in the QR code itself (`?next=`), which would also protect new listeners after a theft. This version of the app accepts such a code and ignores the extra part; older ones refuse it.
- Clearing old cores from phones after a move with a new store.
- The website's player, if it follows a station by key.

Test: `pears/tools/succession-test.js` (laptop, testnet, stops itself after 120 s).
