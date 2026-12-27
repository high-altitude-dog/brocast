# Brocast on iPhone: which route (R20; 26 Dec 2026)

Research only; nothing built, and there's no iPhone or Mac here. Each line says how sure it is: **confirmed** = read in the maker's own pages or files today; **reported** = developers'
posts or a search summary; **inferred** = our own reasoning.

## Recommendation

**A native app, after Google Play, starting with a two-week trial that measures two things: how closely an iPhone agrees with an Android phone, and whether it keeps going for an hour with
the screen locked.** Not the web player: a browser can't hold the mesh open, iPhones have a history of stopping web sound when locked (`web/docs/analysis.md` §7), and iOS was left out of the
web work for those reasons.

## The four things that decide it

| Question | Answer | How sure |
|---|---|---|
| Does the Pears engine run on iPhones? | Yes. Its makers publish `bare-kit-swift` for iOS and an example app (`bare-ios`). All 19 native parts in our `pears/node_modules` come with iPhone builds, so `pears/engine/` should run unchanged. | Confirmed that they exist; inferred that ours runs |
| Do music and mesh go on with the screen locked? | While an app is really playing sound in the background it isn't suspended, and an Apple engineer says the usual socket limits are then no concern. Once the music stops, the app is suspended within seconds and must close its connections first. | Reported (Apple's forum); the second half confirmed in Pears' docs |
| Can it read satellite time? | No. An Apple engineer: no raw satellite data on iOS. So an iPhone has internet time, or **time borrowed from a phone nearby**, which on 26 Dec held a Moto within 0.62 ms of a Galaxy (half the rounds; `speaker-path.md`). | Reported (Apple's forum) |
| Does it know its own output delay? | For its own speaker, roughly (to be measured; few models, so one table could cover them). For Bluetooth, no: developers report AirPods giving 160 ms whatever the truth, and the real figure moving from 193 to 260 ms within a minute. The headphone test would be needed, as on Android. | Reported |

## What a listener would notice

- **A phone that isn't playing doesn't share.** An iPhone gives to the mesh only while it plays or is open. Android phones carry more of the load.
- **One more question at the start:** iOS asks before an app may reach phones on the same Wi-Fi. Without a yes, Party here, borrowed time and nearby copies don't work; internet neighbours do.
  (Confirmed in Apple's TN3179: outgoing to a local address needs it, incoming doesn't. Multicast and broadcast need Apple's special permission as well. Only the speaker test sends those, to find the
  phones beside it (`SpeakerTest.kt`); on iPhones it would have to find them over the mesh alone, as it can already.)
- **No satellites tile**, and no "satellites" in Time sources.

## What carries over

| Part | Size | Fate |
|---|---|---|
| Engine, `pears/` | all of it | as it is |
| Rules in plain Kotlin that use nothing from Java | 24 files, 2,700 lines | shared as they are with Kotlin Multiplatform |
| Rules in plain Kotlin that use some Java (JSON, text formats, dates) | 31 files, 6,300 lines | shared after small changes, with `simtest` to prove them |
| Screens, sound, services, storage | 124 files, 33,800 lines | screens could be shared with Compose Multiplatform (inferred); sound, lock screen and services are written again |

## The trial (two weeks; a yes or no at the end)

Smallest app that can answer: one Play button, the engine, one set, internet time, borrowed time, the existing `Renderer`. No design work.

| Test | Pass | Stop early if |
|---|---|---|
| Ticks beside a Galaxy, laptop microphones, `measure/sync_proof.py`, 8 rounds, iPhone's delay found by the speaker test | half within 5 ms, 95 in 100 within 15 ms (as on Android) | fewer than 10 pairs of clicks in the first round |
| One hour locked, in a pocket, on Wi-Fi then on mobile data | no gap over 1 s, at least one neighbour throughout | the sound stops in the first 5 minutes |
| Memory and battery over that hour | not closed by iOS; use noted | iOS closes it |

Two things to look at first, because either could end it: the engine's default JavaScript engine needs a special signing right on iPhones (Apple's "extended virtual addressing"; the makers offer a
second build that uses the phone's own engine instead: confirmed), and whether `rocksdb-native`, where the sets are stored, behaves inside iOS's memory limits (unknown).

## What it needs from the user

- An iPhone to test on (iOS 17 or later), a Mac or a rented one, and an Apple developer membership (yearly fee: check the price).
- The papers for the music (R21): Apple asks radio apps for them.

## Sources

- <https://github.com/holepunchto/bare-kit-swift>, <https://github.com/holepunchto/bare-kit>, <https://github.com/holepunchto/bare-ios> (read 26 Dec 2026; newest bare-kit 3.5.2, 15 Dec)
- <https://docs.pears.com/how-to/run-on-native/handle-app-suspension/>
- <https://developer.apple.com/documentation/technotes/tn3179-understanding-local-network-privacy>
- Sockets while playing: <https://developer.apple.com/forums/thread/840808>. Satellites: <https://developer.apple.com/forums/thread/19121>, <https://developer.apple.com/forums/thread/693229>
- Bluetooth delay: <https://developer.apple.com/forums/thread/679274>, <https://developer.apple.com/forums/thread/126277>, <https://developer.apple.com/forums/thread/764070> (forum posts read through search summaries, not in full)
