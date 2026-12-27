# The list of stations (BL-026)

Written 26 Dec 2026, compiled, **never run**. Code: `pears/engine/listing.js`, `pears/engine/directory.js`; design hand-offs 60, 62 and 91.

## What it does

Any station can list itself, and nobody approves it. There's no list held anywhere: each phone puts its own together.

1. A station started with `--list-name` puts a listing in the record it already signs (at least once a day), and announces its key on one DHT topic shared by all listed stations.
2. A phone looks only while **Find a station** is open. It looks the topic up, gets each key's record from the DHT, and checks the signature. It connects to no station.
3. It also asks its neighbours, and its own station, for the records they hold. That needs no DHT and is usually quicker.

A phone with no station yet can look too: it starts an engine that does only this.

## Listing your station

```
node tools/station.js … --list-name "Reef Radio" --list-line "House by the sea" --list-tags house,beach --list-country NZ
```

| Option | Limit |
|---|---|
| `--list-name` | 40 characters. Without it the station isn't listed; restart without it and phones drop it as they next hear its record |
| `--list-line` | 80 characters |
| `--list-tags` | 5, of 16 characters each |
| `--list-color` | `#RRGGBB`; the library's colour if left out |
| `--list-country` | Two letters |

The whole listing is at most 360 bytes, because the record has to fit in one DHT packet. The station prints `LISTED {…}` or `LISTED no`.

## What can be trusted

| Claim | Trust |
|---|---|
| This listing is from the station with this key | Proved by the signature |
| It was on air in the last day | Proved: older records aren't shown |
| Its name, line, tags, country | Only its own word. Two stations can use one name, so the app always shows the key's words with it |
| How many listen | Not shown. It would be the station's own word, and the first thing to be made up |

**Order:** on air first, then stations told of by more different networks, then by name. The design asked for most-listened first; see the last row above.

**Floods.** Keys are free, so one person can list thousands. A phone keeps 256 stations: at most 32 that only one network told it of, and 160 that only the DHT did. A false record, or a list nobody asked for, counts as a strike; three and that neighbour isn't listened to for an hour.

**Known limit.** Each DHT node returns at most 20 keys for a topic, so someone announcing many keys can crowd real stations out of that look-up. Stations then still reach phones through neighbours. When there are more than about 100 real stations, add topics: `directoryTopic(shard)` has room for it, and older apps keep working if stations also stay on topic 0.

**Bad names.** Nobody approves listings, so nothing stops an offensive one. A listener can hide a station from their own lists (question 18, 27 Dec: `HidePlan.kt`); the engine then neither lists it nor passes it on (`hidden`).

## On the wire

- Record value: `list: { n, l, t, c, cc }`, cleaned by the same rules on both sides. Invisible and text-reversing characters are removed.
- `brocast/gossip/1`: message 6 asks for up to N records, message 7 carries up to 8. A neighbour is asked every 5 min at most and answers once a minute at most; a phone on mobile data doesn't answer.
- Kept in `<store>.stations.json`, records and signatures as they came, checked again when read.

## Tests, not run yet

- `node tools/engine-test.js`, section 11: rules, floods and exchange, no network.
- `node tools/directory-test.js`: three stations and two phones on a local testnet, silent, about 40 s, stops itself after 120 s.
