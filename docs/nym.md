# Nym: spec

What holds now: "v2" for how a name is made, and "People and stations" for which kind it is. The rest is how it came about.

7 Nov 2026. Each listener's colour-fruit-animal name, for example `AMBER FIG HERON`. It's built in `pears/engine/nym.js`, with the word lists in `pears/engine/nym-words.json` (version 1).

## Derivation (user, 7 Nov: favour Ed25519 and X25519 over SHA-256)

1. The message is `"brocast/nym/v1" ‖ shuffle`, with shuffle as a u32, little-endian, starting at 0.
2. The proof is the listener's **Ed25519 signature** of that message. Ed25519 signatures are deterministic (RFC 8032), so the same key and counter always give the same proof.
3. Each word is picked from `BLAKE2b-256(proof)`: colour = byte 0 & 63, fruit = byte 1 & 63, animal = byte 2. Every list has a power-of-two length, so each word is equally likely.
4. On screen, the three words are shown in capitals, separated by spaces.

**Shuffle** adds 1 to the counter and makes a new proof. The keypair never changes. The host stores the counter (engine API `start` and `shuffleNym`). The engine sends the counter and proof in its hello to each peer, and the peer checks the proof against the key before showing the nym. The result:

- No one can show a nym for a key they don't hold.
- A nym stays verifiable when it travels: in peer lists, or in published headset results (design §7).
- There is no SHA-256 anywhere. Ed25519 uses SHA-512 internally, which is part of the algorithm itself.

## Collisions

There are 64 × 64 × 256 = 1,048,576 names, so at millions of listeners collisions are certain. The key is the identity and the nym is only a label. When two peers on one screen share a nym, both also show the first 4 hex digits of their key. The design note's earlier figure of 64 × 128 × 256 changed to 64 × 64 × 256 because 128 well-known fruits are hard to find.

## Word rules

Each word:

- is lower case ASCII, one word, 2 to 10 letters;
- appears in only one list (so `orange`, `lime`, `plum`, `peach`, `olive` and `lemon` are fruits, not colours; `salmon` is an animal);
- is family-friendly whatever it's paired with. So there are **no primates** and **no skin-tone colour words** (black, white, brown, tan, yellow). Otherwise a colour and an animal attached to a person could make a slur. Bird names with rude readings are left out too;
- isn't **`pear`**, and doesn't contain it. A nym like `AMBER PEAR HERON` could read as Pears branding, which stays out until the user says otherwise.

`python3 -I` on the check script (kept outside the repo) enforces these rules and the counts. Adding or changing a word needs a new list version, because it changes existing nyms. The version is part of the signed message (`v1`).

## On the phone

The engine computes nyms; the host only shows them (`me.nym`, `swarm.peers[].nym` in the engine API). So there's no `Nym.kt`, and no crypto needed in Kotlin.

## v2: from the public key alone (user, 25 Nov 2026: "deterministic for everyone")

Replaces v1's signed proof and shuffle. Any device can show anyone's nym from their key, including a station's straight from its link or QR.

    h = BLAKE2b-256( utf8("brocast/nym/v2") ‖ publicKey[32] )      (hypercore-crypto: crypto.hash([CONTEXT, key]))
    nym = colours[h[0] & 63], fruits[h[1] & 63], animals[h[2]]      (the v1 word lists, unchanged), shown in capitals

Test vector: key 00 01 … 1f gives `OPAL BANANA SCALLOP`. Code: `pears/engine/nym.js` `nymOfKey`; the web page matches it (`web/src/engine/station-nym.ts`). The hello no longer carries a proof. Anyone could generate keys until one gives a nym that looks like someone else's, as with v1, so the key prefix stays the real identity.


## Naming (user, 28 Nov 2026)

Call it the **derived nym** from now on: it is derived from the public key (v2), never sent, and has no shuffle; a different derived nym needs a different key. Users may later be allowed to add a **nickname** of their own. A nickname would be self-chosen and unverified, so the UI must keep it visibly distinct from the derived nym.

## People and stations (user, 27 Dec 2026)

A **person** (a listener's phone) is called by a doing word, a colour and a dog breed, such as `DANCING AMBER BEAGLE`. A **station** keeps its colour, fruit and animal. Both come from the same hash of the public key, so one key's two names share their colour:

    h = BLAKE2b-256( utf8("brocast/nym/v2") ‖ publicKey[32] )
    person  = doings[h[3]], colours[h[0] & 63], breeds[h[4] & 63]       (nymOfPerson)
    station = colours[h[0] & 63], fruits[h[1] & 63], animals[h[2]]      (nymOfKey, unchanged)

Test vector: key 00 01 … 1f gives `LIFTING OPAL KEESHOND` as a person and `OPAL BANANA SCALLOP` as a station. Code: `pears/engine/nym.js`, and `Nym.kt` for a station's code and for this phone's own name before the engine has started. The lists are `doings` and `breeds` in `nym-words.json`.

**Which is which.** A person: this phone, listeners in the swarm, and whoever sends a reaction, a message in the room, the time, or takes a station as a co-host. A station: anything in the directory, a sticker, a link, the station's next key, the listener's own station, and in the swarm the station itself and a keeper (it says `keeper` in its hello). A phone that runs a station is the station in the swarm and a person in Party here.

**The old name** isn't dropped: a phone's own name page and the page of one listener say `Before: Opal Banana Scallop`. The engine gives it as `was`.

**Older versions.** Nyms are never sent, so each phone shows the names its own version works out: an older one shows everybody's old name. Between the two, a co-host's name differs on the two screens; both should have the same version for that.

**Count:** 256 × 64 × 64 = 1,048,576 names, as many as before. The key stays the identity, as under Collisions.

**The two lists' rules**, on top of the word rules above:

- a doing word is a present participle, and a breed one word;
- no breed named after a people or a place;
- nothing rude or unkind in any pairing;
- no word that is a term in Brocast, such as rushing or dragging, or that reads like something the app says about a person, such as listening, playing or searching.
- **the order is fixed once a version with it is out:** a word moved or changed renames people.
