# Bass (Woofer) analysis and changes — 6 Dec 2026

## What the user reported

A Galaxy A16 in Woofer mode drove a JBL portable (not a subwoofer) over Bluetooth. At high volume the bass overloaded or clipped. At low volume it sounded thin. Changing the Bass settings didn't help.

## The chain as it was (hand-off 78)

The chain was: mono sum (L+R)/2 → LR4 low-pass at 80–150 Hz → level from −12 to +6 dB → polarity → look-ahead limiter. The limiter had a hard ceiling at −1 dBFS, a 5 ms look-ahead and attack, and a 100 ms release. There was no high-pass, no EQ and no volume awareness.

Read from the Galaxy over adb (read-only):
- The codec was SBC at 44.1 kHz.
- AVRCP absolute volume was on, with pre-scale disabled. So Android sends full-scale audio and the speaker applies the volume.
- Dolby and SoundAlive were off.

## Likely causes, in order

1. **Speaker overload, not digital clipping.** With absolute volume, the JBL received bass-only audio at up to −1 dBFS at every volume step. That audio included everything down to DC. Below about 60–70 Hz the driver can't play it and only makes excursion, so at high volume it bottoms out or its own DSP pumps.
2. **The limiter's 5 ms attack is shorter than half a cycle of a 40–50 Hz note.** It changed gain inside each cycle, which distorts the waveform. This shows at +6 dB level.
3. **The −1 dBFS ceiling left almost no headroom.** That margin is thin for 48→44.1 kHz resampling and SBC coding of dense bass.
4. **Thin at low volume.** By the equal-loudness contours, the ear loses 50–100 Hz faster than the mids as level falls. The chain had no compensation, and a 60–150 Hz band on a small speaker has little bass left to lose.

## What changed (Woofer.kt, plain Kotlin, allocation-free)

The new chain:

    high-pass (off / 25–120 Hz, 12 or 24 dB/oct)
    → harmonic bass (overtones of what the high-pass removes)
    → low-pass (60–200 Hz, 12, 24 (LR4) or 48 (LR8) dB/oct)
    → low shelf + 3 parametric peaks
    → loudness shelf at 90 Hz (up to +N dB, fading out by 75% volume)
    → level, minus protection (up to −N dB, fading in above 50% volume), polarity
    → look-ahead limiter: 10 ms, soft knee, ceiling −1 to −6 dBFS, 250 ms release
    → hard clamp at the ceiling

- **Presets:** Classic (the original chain), Small speaker (the new default: high-pass 65 Hz, −3 dBFS, 6 dB knee, harmonics 40%, loudness +6, protection −9, crossover 120 Hz; was −6 and 150 Hz until 6 Dec 2026), Woofer, Loud-safe and Warm.
- **A/B switch:** it plays the Classic chain at the current crossover, level and flip.
- **The Renderer** gets the media volume from `SessionService`/`SpeakerGuard` and publishes the limiter's gain for a clip light.
- **Delay compensation** now uses the whole cascade's group delay at a reference frequency, plus the 10 ms look-ahead:
  - Classic: the crossover, as before.
  - Other presets: 1.25 × the high-pass frequency, kept between 60 Hz and 0.8 × the crossover.
- **Flag:** this changes heard-time compensation for the Woofer phone only. simtest shows that an 80 Hz burst is heard 0.6 ms early through Small speaker, and the classic pulse is within 0.23 ms.

## Speaker guard

`SpeakerGuardLogic` holds the decision logic; `SpeakerGuard` runs inside `SessionService`. In Woofer mode it listens for two things:
- an external output being removed (AudioDeviceCallback)
- becoming-noisy

When either happens it mutes the playout at once. One second later it checks again:
- If the speaker is back, it was a flap and the volume is left alone.
- Otherwise it lowers the media volume to 20% of the maximum, only if the volume is above that, then unmutes.

The event is logged and shown as a toast. A switch on the Bass equaliser screen turns the guard off (it is on by default).

## Screen and test

- **Screen:** `ui/BassEqScreen.kt`, under Settings → Bass equaliser and Stereo pair → Bass equaliser. Settings are saved in the `wooferEq` pref, which is not one of the keys the reboot reset clears.
- **Test:** `measure/bass_presets.py` switches presets on the Galaxy through `BassTestReceiver` (adb only). The Pixel records 15 s per preset through `MicCapture`, which writes a WAV that is pulled over USB. The script reports level, bass weight and a distortion figure (300–3000 Hz against 30–200 Hz). Five presets give about 90 s of sound.

## Not yet proven

None of this has been heard on the rig yet. Run the test at the volume where the overload was heard, and once at a low volume. Expect the distortion figure to fall from Classic to Small speaker and Loud-safe.

## Low-mid / rumble for woofers (6 Dec 2026)

**Why.** A small speaker used as the Woofer can play well above the 120 Hz crossover. Adding about 120–400 Hz (kick body, rumble and reverse bass, bass-line fundamentals and lower harmonics) gives it more to do and, the user's idea, makes the 3D "surround" feel fuller. Stereo and main phones are unchanged. Small speaker stays the default preset.

**How the band is taken.** A separate band-pass in parallel, not a wider low-pass, so the bass and the low-mid have their own levels:

    mono sum (L+R)/2 ─┬─ main chain (high-pass … loudness) ─┐
                      └─ band-pass lo–hi → align delay → punch → auto-protect → level ─┴─ + → level, protection, polarity → limiter → clamp

- **Edges:** an LR2 (12 dB/oct, Q 0.5) or LR4 (24 dB/oct, two Butterworth stages) high-pass at the low edge (100–250 Hz) and low-pass at the high edge (200–500 Hz, at least 50 Hz above the low edge). Both edges are −6 dB, like the crossover. With the low edge at the crossover and both at 24 dB/oct, the band takes over where the LR4 low-pass leaves off.
- **Mono:** the band uses the same (L+R)/2 as the rest of the Woofer path.
- **Timing:** the band's group delay at its centre, √(lo·hi), plus an extra fractional delay line, equals the main filters' group delay at their reference frequency. So the band is heard on time with the other phones, like the bass. `delayStart`/`delayEnd` and the 10 ms look-ahead are unchanged. Classic (and the A/B classic chain) has the band off and the same delay as before (simtest).
- **Punch** (0–100%): a 1 ms envelope over a 30 ms envelope of the band rises on each attack. The band gets up to +6 dB while it does. Sustained rumble is left alone.
- **Auto-protect** (on by default): the band follows the limiter's gain, so it is cut twice as hard as the bass when the limiter works (5 ms down, 300 ms back). Above half volume it is also cut by up to 6 dB at full volume, on top of the chain's own protection.
- **Headroom:** the band joins before the level, protection and limiter, so the ceiling and the last hard clamp still hold. simtest drives full-scale 250 Hz and a kick-like 55+220 Hz signal through every low-mid preset, and +6/+6 dB with punch 100%. None of them clamps or passes its ceiling. The limiter statistics (`bassStats`) count the band like everything else.
- **Width: not built.** The Renderer's Woofer path is mono in, mono out, and both outputs carry the same signal. Decorrelating L−R into one small speaker's 120–400 Hz would cause comb and phase cancellation, and it would need a second output path through the timing code. Revisit only if a Woofer ever drives two speakers.
- **A/B for the band only:** it mutes the band (with a 20 ms glide) and keeps its settings.
- **Presets:** Small speaker: −3 dB, 120–400 Hz, 24 dB/oct, punch 30%, auto-protect on (shipped off since 6 Dec, see "More presets"). Loud-safe: on, −6 dB, 120–350 Hz, no punch. Warm: on, −2 dB, 150–300 Hz, punch 20%. Classic and Woofer (a real subwoofer): off. Settings saved before this change decode with the band off.
- **Screen:** the curve now runs from 20 to 1000 Hz. It sums the main chain and the delayed band as complex responses, so any dip where they overlap shows. A dotted line shows the band alone.
- **Test:** `measure/bass_presets.py --presets lowmid_off,lowmid_mod,lowmid_strong` (the Small speaker chain with the band off, at −3 dB, and at +3 dB with punch 60%). The script's distortion figure (300–3000 Hz against 30–200 Hz) will rise with the band on by design, so compare its clamps and gain reduction, not that figure.

**Confirmed vs inferred.**
- Confirmed in simtest: the band response at 100, 200, 300 and 500 Hz, no clamp at full scale, the classic delay unchanged, a 250 Hz burst heard within 1 ms, and the curve matching the processed band at 300 Hz.
- Inferred (psychoacoustics, not measured here): extra 120–400 Hz from several spread-out phones widens the sense of envelopment. Content in this range is partly localisable, unlike the sub-bass under about 80 Hz, so more sources carrying it give the ear more spatial cues. It also adds perceived bass through the ear's pitch-from-harmonics, as with the harmonic bass.
- Inferred: sound from several phones arriving on time (within about 1 ms) fuses rather than smearing.
- Not proven: none of this has been heard on the rig. It may also muddy the mids if the main phones already carry this range loudly. That is why the default level is −3 dB.

## More presets (6 Dec 2026)

**Evidence used** (measure/bass-presets-r2/r3/r4.csv; one speaker, one room, phone microphone, so weak):
- The app never clamped in any take (clamp_samples 0); what was heard as clipping is the JBL overloading.
- Lower ceilings didn't help: lim6 read worse than lim3 (−18.6 vs −20.2 dB at volume 14) and made the limiter work 78% of the time.
- A high-pass plus protection read best: hp60p9 −24.7 and −28.8 dB in round 2, about level with Classic in round 3. hp80h50 (high-pass 80, harmonics 50%) was best at volume 14 (−26.5 dB).
- Round 4: the low-mid band at −3 dB made Small speaker read about 10–20 dB worse on the distortion figure, and still 6–13 dB worse with 120–400 Hz left out (distortion_ex_lowmid_db). That may be real intermodulation in the speaker, or the band's skirt above 400 Hz. Not settled. Strong (+3 dB, punch 60%) at volume 8 made the limiter work 76% of the time.

**Small speaker (default) now ships with the low-mid band off,** until the user has listened. Its band settings (−3 dB, 120–400 Hz, punch 30%) are kept, so the switch alone turns it back on. A saved, unedited "Small speaker" with the band on loads as today's (band off). Any edit renames it Custom, so a band the user switched on stays on.

**New presets.** Each runs at a 120 Hz LR4 crossover with a high-pass, so its delay compensation uses the same non-classic reference as Small speaker (simtest: 19–22 ms). Classic and the A/B classic chain are unchanged.

| Preset | Settings | Why |
|---|---|---|
| **Tight** | hp 60 Hz, protection 9, ceiling −3, knee 6; no harmonics, loudness, EQ or low-mid | The cleanest reading so far (hp60p9) with nothing added, so the kick stays clean. The safest start for a small speaker, and the reference to compare the others against. |
| **Rumble** | hp 60, low-mid on −3 dB 120–350 Hz, punch 30%, auto-protect, loudness +3, protection 6, harmonics 20% | The user's EDM rumble and 3D feel: the band on, but stopped at 350 Hz to keep its skirt out of the 400 Hz+ region the distortion figure reads. Protection is gentler, so it stays big at middle volume. Listen first: round 4 read worse with the band. |
| **Club** | hp 50, shelf +3 dB at 100 Hz, loudness +9, protection 9, harmonics 30%, low-mid −2 dB 120–300 Hz, punch 60% | A big-room feel at low volume. The shelf and strong loudness contour make up for the ear's bass loss when quiet, then fade out as the volume rises, and protection 9 takes over above half volume. The narrow, punchy band gives kick body without a broad mid lift. |
| **Night** | hp 55, loudness +12, protection 12, harmonics 50%, ceiling −6; no low-mid | Quiet listening: the most low-volume boost, with harmonics so a small speaker still sounds deep. Turning the volume up past half cuts the bass hard, so a careless volume step doesn't overload. The −6 ceiling keeps it gentle, and at low volume a lower ceiling costs nothing. |
| **Speaker-safe max** | level −2, hp 80, harmonics 50%, protection 12, ceiling −6, knee 8; no low-mid | The loudest levels. hp80h50 was the best at volume 14. Removing the deep notes stops excursion, and the harmonics give back their pitch. Protection 12 and a −2 dB level keep the limiter mostly idle. The −6 ceiling is the reading's weak point (lim6), so protection, not the limiter, does the work here. |

All presets, at +6 dB level, full-scale 60 Hz, 250 Hz and a kick-like 55+220 Hz signal, at 100% and 10% volume: no clamp, peak at or under the ceiling (simtest). The exceptions are Classic (hard knee) and Warm (at 10% volume), which graze the ceiling by float rounding on 2–5 samples. Both are unchanged presets.

**Screen:** the preset chips wrap (FlowRow), and the selected chip is filled with a ✓. Its name and a one-line description sit underneath. TalkBack reads each chip's name and description. QUICK COMPARE has Previous / Next (wrapping) and two slots, A and B: "Set A = this" / "Set B = this" store the current settings (a preset or Custom), and one tap on the swap button flips between them. The Stereo pair screen shows the preset's description under its name.

**Test:** `measure/bass_presets.py --presets tight,rumble,club,safemax` at the overload volume, then `night@6`.
