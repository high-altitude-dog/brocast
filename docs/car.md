# Brocast in the car

The user's idea of 26 December 2026, agreed on the 27th (question 44): (a) Brocast as a player in Android Auto; (b) a widget on the car's dashboard, once Google
says how. This is (a). **Built on 27 December; no car and no phone has shown it yet.** It waits behind `Waiting.CAR`, so it shows only while Test features is on.

## What the driver gets

- **A list of stations:** the one in use first, with what's on it now, then the others this phone knows, up to 12. A tap plays one.
- **The player:** the set, the artist, the set's photo, Stop, and a heart that sends one silent reaction. After a tap the heart is filled for three seconds, which is
  as long as the engine takes no other.
- **By voice:** "Play Pier Nine on Brocast". A name this phone doesn't know, or "play Brocast", plays the station in use.
- **No pause.** The station's time doesn't wait, so the car's pause button is Stop, as on the lock screen. There's no time bar either.
- **It never starts by itself** when the phone is plugged in. Google asks for that, and so would we.

The same service gives Android a Play button **in the shade after Stop** (Android 11 and later, if the phone keeps players there), and lets a Bluetooth car ask for the list.

## Not in time, and it says so

Android Auto carries the sound to the car in its own way, which takes a time nobody has measured. So in the car the player says "Live · the car’s delay isn’t measured" where the
lock screen says "In sync". **An open question:** in a car the sound still gets the delay of the phone's own speaker, because Android gives the car no name of its own. No delay
at all would be just as wrong. Nothing about the timing was changed; it needs a measurement in a car first (work queue, 0-androidauto).

## How it's built

| Part | What it does |
|---|---|
| `CarPlan.kt` | The rules and words, plain Kotlin, `testCar` in simtest |
| `CarService.kt` | The list. Also `OnePlayer`: one `MediaSession` for the run and the list, because a car keeps the one it was given from run to run |
| `Listening.kt` | Starts the music with no screen: does what MainActivity does first, from what's `Saved`, and asks for nothing. If the screen exists, its own Play is used |
| `Saved.kt` | The settings a run needs, read in one place by MainActivity and `Listening` |
| `CarLink.kt` | Whether the phone is on a car's screen. Android Auto tells any app that asks |
| `LockPlayer.kt` | The words, picture and buttons, as for the lock screen; in a car the photo and the heart |

**No Google code.** Android Auto finds the service by its name in the manifest and reads two lines there. Only the phone needs Android Auto.

**Who may ask.** The service must be open to other apps, so it answers only Brocast itself, Android's own parts, and Android Auto, Google's voice and Wear OS by the certificate that
signed them (`CarPlan.allowed`). Any other app gets nothing: which stations somebody listens to is their own business.

**Satellites.** Started with Brocast off the screen, a run gets no satellites from Android, so it goes by internet time or the last fix. Opening Brocast gives them back
(`Listening.away`).

**If Android refuses the start,** or there's no station yet, or a test is running, the player says what to do on the phone.

## Trying it

- **In a car:** Android Auto on the phone (the Galaxy has it, the Pixel doesn't). An app from outside Google Play shows only after this: Android Auto's settings, tap Version ten times, then the
  menu, Developer settings, Unknown sources.
- **Without a car:** Google's Desktop Head Unit on this laptop (Android SDK, "Android Auto Desktop Head Unit Emulator"), with the phone on a cable.

## Google Play

The line that declares Android Auto makes Google review the app for use while driving too. The Play edition leaves it out (`src/play/AndroidManifest.xml`) until this has been tried in a car.

Sources: Google's pages [media apps for cars](https://developer.android.com/training/cars/media), [playback controls](https://developer.android.com/training/cars/media/enable-playback),
[content hierarchy](https://developer.android.com/training/cars/media/create-media-browser/content-hierarchy), [distraction safeguards](https://developer.android.com/training/cars/media/distraction-safeguards), read 27 December 2026.
The certificates come from Google's sample player, [android/uamp](https://github.com/android/uamp).
