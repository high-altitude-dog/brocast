# The release list (BL-201)

Written 26 Dec 2026, compiled, **never run, and off**: it does nothing until three public keys are in `pears/engine/release-keys.json`.

Android can't call an APK back, and no app store stands behind this app. So the app has to be told, over the mesh, when there's a newer version or when its own was withdrawn. Code: `pears/engine/releases.js`, `tools/release-list.js`, `ReleaseNews.kt`, `ui/ReleaseNotice.kt`.

## What it can and can't do

| It can | It can't, even with every key stolen |
|---|---|
| Show a notice that this version has a fault | Install anything |
| Name the newest version and its SHA-256 | Send anyone to another website: the one address is in the app |
| Turn off `blossom`, `time` (from nearby phones), `reactions`, `find` or `own-station` in the versions it names | Stop the music, satellite time or internet time |

- **Any two of the three keys** must sign. They aren't the key that signs the APK. One stolen or lost key changes nothing.
- **Its number only goes up**, so nobody can play an old list back. Never sign two lists with the same number.
- **After its expiry date** the app adds "can't check for updates". That's all that happens.
- It passes from phone to phone. A phone that isn't on the mesh, or has no station, isn't told.

## Making one

1. Once: each of three people runs `node tools/release-list.js key FILE` on their own computer, with FILE on a stick. The three public halves go in `release-keys.json`, in an order that never changes, and ship with the next app.
2. Write `LIST.json` (the top of the tool shows one). `show` says how phones will read it.
3. Two people each run `sign LIST.json KEY`; then `pack LIST.json OUT`.
4. Give OUT to a station: `station.js --release-list OUT`. It's read again every hour.

`versionCode` must go up with every release (BL-200): the list tells versions apart by it. Today it's always 1.

To change a key, ship an app with the new three. Phones on older versions go on trusting the old ones.
