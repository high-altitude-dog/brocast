# Hand-off 78: Channel picker with speaker pictograms, and a new Woofer channel (5 Dec)

From the user, 5 Dec:
- "Improve the UI of the 'Stereo, Left, Right' switch so the user sees a line drawing pictogram of speakers when they hold the button for two seconds."
- "Create a 'Woofer' option … equalises the music so that the phone is effectively a bass speaker channel that will drive an external speaker."
- The user asked for this to be **built**.

**Boards:** Channel picker · pictograms, and Woofer channel (canvas y 7600 from x 46450).

**Exports:** `design/screens/channel-picker.png`, `design/screens/woofer.png`.

The app's current code is in `ui/ChannelControl.kt` and `ui/StereoScreen.kt` (h29 / h31 / h33 era).

## 1. The hold
- The channel chip on Now playing still ignores plain taps; the hint is now "Hold 2 s to change channel".
- **Hold:**
  - It now takes **2 s**, measured from touch-down (it was 0.8 s). A ring fills round the chip.
  - Haptics: a light tick at 1 s and a firmer one when the picker opens.
  - Moving the finger more than 12 dp cancels the hold. Letting go early does nothing.
- **Pocket guard** is unchanged: touches are ignored while the screen is off, locked or covered, and for 1 s after the screen turns on.
- **TalkBack:** the chip's custom action is "Change channel", with no hold needed.

## 2. The picker (bottom sheet "This phone plays")
- **Layout:** 2×2 tiles. Left · Right on the top row, Stereo · Woofer below. Each tile has a 120×72 dp line drawing, a name and one line of description.
- **Drawings:** stroke only, 1.8 dp, no fills except the cone centre.
  - **Left:** left speaker drawn with sound waves; the right speaker dashed.
  - **Right:** the mirror of Left.
  - **Stereo:** both speakers, with waves meeting in the middle.
  - **Woofer:** one square cabinet with a big cone (surround, cone, dust cap), two port dots and low waves either side.
- **Selected tile:** accent outline, tinted fill and accent drawing. The others are grey.
- **Tapping a tile:** applies **at once** with a 150 ms crossfade (not at the next Play). The sheet closes and an Undo toast shows for 6 s:
  - "Playing Left only"
  - "Playing bass only · below 120 Hz", with "Bass settings ›"
- **Chip:** Stereo is plain. Left, Right and Woofer are accent. The Woofer chip icon is a small cone in a box; the label is `WOOFER`.
- The **Stereo pair** screen in Settings uses the same four tiles instead of the 3-way switch.
- The channel returns to Stereo at every app start, as now.

## 3. Output rules
- **Phone's own speaker:** the Woofer tile is greyed and reads "Needs a speaker plugged in or on Bluetooth". Tapping it shows that line as a toast and changes nothing.
- **Wired or Bluetooth output:** Android can't tell headphones from a cable to a speaker, so Woofer is offered. Left and Right stay locked as now, with the note "Locked: may be headphones".

## 4. Woofer signal path (build this)
Applied to the PCM after decode and before the output, in this order:
1. Mono sum: `(L+R)/2` to both output channels.
2. **4th-order Linkwitz-Riley low-pass** (two cascaded 2nd-order Butterworth biquads, Q 0.707) at the crossover. The default is **120 Hz**; choices are 80 / 100 / 120 / 150 Hz.
3. **Bass level** gain, from −12 to +6 dB. The default is 0.
4. Optional **polarity flip** (×−1). The default is off.
5. **Look-ahead limiter** with its ceiling at −1 dBFS (about 5 ms look-ahead), so +6 dB on a loud set doesn't clip.

On the clock:
- Add the filter's group delay at the crossover (about 2.6 ms at 120 Hz for LR4) and the limiter look-ahead to the output-latency figure, so the bass lands on the beat with the other phones.
- When the crossover changes, recompute that delay.

Other behaviour:
- Coefficients are recalculated on a crossover change; reset state on a seek or a set change.
- **Persist** crossover, level and polarity. The channel itself is not persisted.
- **Bluetooth speaker:** until Headphone lag has been measured for that device, the Woofer sheet shows "Bluetooth adds ~180 ms; set it in Headphone lag".

## 5. Woofer · bass settings (sheet)
- **Opens from:** the toast's "Bass settings ›", a long-press on the Woofer tile, or Settings › Stereo pair › Woofer.
- **Contents:**
  - The pictogram and an explainer.
  - A response curve with the crossover marked.
  - Crossover chips, with the hint "Match the bass speaker: small portable 150 Hz, a real subwoofer 80–100 Hz."
  - The bass level slider.
  - The Flip polarity switch, with the sub-line "Try it if the bass gets thinner next to the other speakers".

## Not in this pass
- High-passing the other phones when a woofer is playing nearby. This could be a later setting.

## Test (please add to work-queue)
- Play a set on phone A in Woofer on a wired or Bluetooth speaker, with phone B in Stereo next to it.
- By ear: A gives bass only, and the kick lands with B's beat.
- Switch the crossover from 80 to 150 Hz: the change is audible and there are no clicks.
- At +6 dB on a loud track: no clipping.
- Phone A on its own speaker: the Woofer tile is greyed.
