# Hand-off 91: the first five minutes (BL-180, design row BL-185, 26 Dec)

Request: user, 26 Dec: "Improve the UX, focusing particularly on new user onboarding."

**Boards** (design canvas, y 25400 and 26850): First five minutes · try it (clickable), today and new, the seven screens, after the first sound, when something is missing.
**Exports:** design/screens/h91-first-five-minutes-path.png, -screens.png, -after.png, -states.png.

**Goal:** music first, questions later. From a code to the first sound: 2 taps and 0 Android questions with internet (9 taps and 4 questions today, counted from the code, not timed on a phone).

| From → to | Target |
|---|---|
| Code → first sound, app installed | 15 s |
| Code → first sound, no app | 2 min |
| Android questions before sound | 0 with internet, at most 1 without |

## 1. Station codes open Brocast from any camera (BL-186, do this first)
- **Today:** the manifest registers `brocast://pass` only, and `onCreate`/`onNewIntent` parse only PassLink. A station code read by the phone's own camera does nothing, so the lamppost sticker is a dead end.
- **Change:** register `brocast://station` too and send it to the Joining screen (§4).
- **Any app can fire this link, so:**
  - Opening it never switches station by itself. It shows Joining with the name and waits for Listen.
  - Save the code's relay key when Listen is tapped. Today `FindStation.scan()` saves it before the person has agreed to anything.
  - If a set is playing, keep it playing until the new station is ready (as now).

## 2. One link in every code, and a join page (BL-187, needs the user's OK: it's a public page)
**Link:** `https://high-altitude-dog.github.io/brocast/join/#s=<station>&r=<relay>&w=<web player>`
- `s` and `r` are base64url (43 characters each), so the code is no denser than today's.
- `w` is optional and comes from the station. The page never contains a server address of its own.
- Everything after `#` stays in the browser. No analytics, no outside scripts or fonts, no storage.
- The app's scanner and Paste accept this link and the old `brocast://station/…` form, for good. Stickers already printed keep working (§1).
- Change the sticker, Share → QR and "Send a link" to the new link together.

**Page, top to bottom:** ring (§3), station's three words, "Headphones on. Same beat, same second.", then:

| Phone | Main button | Second button |
|---|---|---|
| Android 12+ | Listen in Brocast | Listen in this browser (only with `w`) |
| Older Android, iPhone, computer | Listen in this browser (only with `w`) | none |
| Same, no `w` | none: "Brocast needs Android 12 or later." | none |

- **Listen in Brocast** opens an `intent://station/…` link with scheme `brocast`, package `<applicationId>` and `S.browser_fallback_url` set to the same page, steps view. If the page is still in front after 1.5 s, show the steps anyway: not every browser follows the fallback.
- **Steps view:** 1 Download Brocast (latest release APK), 2 Open the file (with a drawing of "Allow from this source"), 3 Come back to this page → Listen in Brocast. The station stays in the page's address, so nothing is scanned twice.
- Compute the three words with the same function as the app (`nym.js`).

**Sticker:** headline unchanged. Under the code: the three words, **"Point your phone's camera at it."**, "Works before you have the app. Free, no account." The small GitHub line can go: the code covers it.

## 3. Welcome (BL-188)
Shown instead of Home while no station is saved. Kept music counts as something to show: with sets on the phone, go to Home.
- **Ring:** 13 + 21 small phones around the logo, all lit in the accent colour, with one dashed empty place at the bottom labelled "you". Phones pulse together at 124 BPM: opacity 1 → 0.62, ease out. Reduce motion: still.
- **Title:** "Same beat, same second, on every phone". **Line:** "Scan a station's code and yours falls in step."
- **Buttons:** Scan a code (primary, 54 dp) · Paste a link (48 dp; reads the clipboard only when tapped).
- **Row:** "No code? Play Brocast Radio · Dance sets, 24 hours a day". Only if the build has a default station. **User decision**; leave the row out until then.
- **Foot:** "No account. Nothing to set up." Settings icon top right.

**Also in BL-188:**
- **Find a station opens on the camera.** Listened before sits under it. "On the mesh" and its developer note come back when the station list exists.
- **No sample data in release builds:** remove `DemoMesh.NYM`, the "· demo" listener count, the demo Mesh glance, and "shared 1.2 GB today" / the demo name in Settings. A tile with nothing real to show stays off Home. Time sources stays: it's pinned (h90).
- **Scan screen:** full-bleed camera, close and torch (44 dp), "Point at a Brocast code", Paste a link instead.

## 4. Joining (BL-189; replaces FirstListenCard and the "A station" sheet)
**The name shows at once:** `nymOfHexKey(key, words)`, before any connection. The station's own name replaces it when the catalog arrives, with the three words under it.
Drop the 16 characters and "check these characters match": the sticker and the share sheet print words, so there's nothing to compare them with.

**Three rows, always in this order:**

| Row | Busy | Done | Missing (amber !, row opens with its fix) |
|---|---|---|---|
| **Music** | Getting the first minute · 62 % | First minute is here | §6 |
| **Time** | Setting the clock | From the internet · ±24 ms | §6 |
| **Sound** | Checking your headphones | Headphones, volume 60 % | Volume is off |

- **Listen** (58 dp) works from the first moment. Tapped early, it becomes "Starts by itself when it's ready" and starts as soon as Music, Time and Sound are done. Tap again to cancel.
- **Start on internet time.** Don't ask for Location here, even though satellites default to on: until it's granted, the Satellites subtile shows OFF with "Turn on for tighter time". If Location is already granted, use satellites as now.
- When a row needs fixing, the ring goes so the fixes and Listen fit a 360 × 800 screen.
- Line under Listen: "Usually 7 to 8 seconds. You can tap now." → "You come in on the next bar."

**You're in step:** at the first sound, the empty place fills and "you" pulses with the rest. "with 213 phones, to within 24 ms" and "In 24 ms, sound travels about 8 metres."
- Both figures are real: the listener count Home shows, and this phone's own "heard within" figure, rounded up. No count: "to within 24 ms". Alone: "You're the first one here."
- Metres = ms × 0.343, whole metres; under 3 m in centimetres.
- Holds 6 s or until Carry on, once per phone. Later joins go straight to Home.

## 5. After the first sound: one card at a time (BL-190, BL-191, BL-192)
**One slot,** under the station line on Home. It replaces MusicNoticeCard, FindHelpCard, CountryAskSheet and the headphones-name card as separate things.
- Never a sheet or pop-up over the music. Never two at once. At most two in the first session.
- Not now = 7 days. Twice = never. All of them stay reachable in Settings; Settings › Tips shows them again.

| Order | Card | When | Buttons |
|---|---|---|---|
| 1 | **With a friend? Listen to both.** One of your headphones on one ear, one of theirs on the other. It should sound like one pair. (On the speaker: "Hold your phones together. They should sound like one phone.") | 20 s after the first sound | They match · I hear an echo |
| 2 | **Tighter time, from satellites** | 1 min in, while time is looser than ±5 ms | Use satellites · Not now |
| 3 | **Someone asking what you're hearing?** Show them your code. Any phone's camera can read it. | 10 min of listening | Show my code · Not now |
| 4 | **It kept playing.** Want the controls in your notifications? | first return after leaving the app | Show it in notifications · Not now |
| 5 | **Show your country to others?** | day 2 | Show it · Keep it private |

**I hear an echo → "Let's close the gap":** the clock and the headphones with this phone's own ± for each, the larger first and primary: Use satellites / Measure mine (Calibration). If the time is already under ±5 ms, show only the headphones. Last line: "Still an echo after this? Try the same on the other phone: it may be the one that's out."

**Before Android asks for Location** (sheet, always first): the gain in this phone's numbers; "Android calls this permission Location. Brocast only reads the time. Where you are stays on this phone."; "On Android's question, keep Precise and tap While using the app."
- **Approximate chosen:** say so. "Approximate isn't enough for satellite time. Change it to Precise in Android settings." with Open settings. Today `satellitesOff()` runs and nothing is said.
- **Granted:** card "Now within 1 ms. Listen to both again."

**Bring someone in:** the join code, Send a link (share sheet), Send the app itself (this phone's own APK through Android's share sheet, so it works over Quick Share with no internet).

## 6. When something is missing (part of BL-189)
| State | Row | Text | Fix |
|---|---|---|---|
| No internet | Music | No internet here. Join the Wi-Fi or hotspot of anyone already listening. The music comes from their phone. | Open Wi-Fi |
| No internet, no nearby time | Time | No internet to take the time from. Satellites can give it instead. Works best outdoors. | Use satellites |
| Network up, no phone reached in 20 s | Music | This Wi-Fi blocks phones from reaching each other. Guest and café Wi-Fi often does. Mobile data gets round it: about 1.2 MB a minute. | Use mobile data · Keep trying |
| 60 s, nobody has it | Music | Nobody has this station's music right now. It may be switched off. Brocast keeps looking. | Tell me when it's on · Other stations |
| Time looser than ±40 ms | Time | Loose: you may hear an echo next to a friend. The connection is slow. Satellites fix it outdoors. | Use satellites |
| Volume 0 | Sound | Volume is off. You'd be in step, in silence. | Turn it up to 40 % |
| Phone speaker | Sound | This phone's speaker, volume 60 % (a tick, not a warning) | none |
| Camera refused | Scan | Use your phone's own camera. Open the Camera app, point it at the code and tap the link. Or let Brocast use the camera. | Allow the camera · Paste a link |
| Not a Brocast code | Scan | That code isn't from Brocast. Look for one that says Brocast above it. (strip, 3 s, camera stays on) | none |
| Pasted text isn't a link | Welcome | No Brocast link in what you copied. | Paste again · Scan a code |

- A loose clock and a quiet speaker never block Listen. Only missing music or no time at all does.
- **Allow the camera:** once Android stops showing its question, open Brocast's page in Android settings. Today "Try again" does nothing then. Same rule for every permission.
- "Tell me when it's on" is the other place where the Notifications question may appear.

## 7. Battery (BL-193)
`FLAG_KEEP_SCREEN_ON` is set for the whole app. Keep it for the visualiser (h88), Joining, and the calibration and sync tests. Elsewhere, let the phone's own timeout apply.

## 8. Measuring it (part of BL-189)
Event log lines, on the phone only: code read, name shown, Music / Time / Sound done, Listen tapped, first sound, each card shown and answered. One summary line: `FIRST SOUND 11.4 s after the code · 2 taps · 0 questions`. BL-180's fresh-phone test reads that line.

## Screen readers and large text
- Ring: "A ring of phones lit together, with one empty place" / "…yours among them". The pulse isn't announced.
- Rows: "Music, getting the first minute, 62 percent". Announce each row once when it's done, and a problem as soon as it appears.
- At font scale 1.3 the ring shrinks first, then the page scrolls. Listen stays pinned at the bottom.
- Every button is at least 44 dp.

## Plain words
See the table on the "when something is missing" board. In listener-facing text avoid: mesh, key, catalog, verified, peer-to-peer, NTP.

## Decisions for the user
1. The join page on the public GitHub site (§2).
2. Whether the app ships with a default station (§3).
3. Registering as an Android developer (BL-194): Google is extending its rules on apps installed from outside the Play Store.
