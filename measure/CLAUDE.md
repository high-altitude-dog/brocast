# Measuring (`measure/`)

Scripts that measure phones, by sound or over adb. **Sound only after the user's Go, with a 10 s countdown, and never at night.** Results (`*.csv`) stay out of git.

| Path | What it is |
|---|---|
| `measure/beachsync_measure.py` | Analyses a WAV recording (numpy). Modes: `ticks-stereo`, `ticks-tones`, `music-stereo`. |
| `measure/quicktest.py` | The acoustic two-phone test as one command: use this first. Phones stay silent until the test, then tick for about 10 s at five pitches, giving the gap at each. It logs to `measure/results.csv`, which git ignores. `measure/test_pattern.py` tests its analysis. |
| `measure/sync_proof.py` | The two-phone sync measurement for the released app, on whatever clock the phones have: ticks for 4 s every 50 s, heard by the laptop's microphones. `--prepare` is silent. Logs to `measure/sync-proof.csv`, which git ignores. |
| `measure/earcup_run.py` | Runs the earcup test over adb (10 s countdown, then about 15 s of clicks) and logs each result with the Bluetooth codec, adaptive-bitrate state and the headset's reported delay, to `measure/earcup-results.csv`, which git ignores. |

## The test rig

| Phone | Model | Connection |
|---|---|---|
| A | Galaxy A16 | Through a USB-C-to-3.5 mm adapter and cable, white plug into the interface's **left** line input |
| B | Pixel 10 Pro | The same way, white plug into the **right** input |

- Neither phone has a headphone jack.
- Both red plugs are left unplugged.
- The USB audio interface (for example a Behringer UCA222) connects to this machine. Record with `arecord -D plughw:<card>,0 -f S16_LE -r 48000 -c 2`.
- Installing the app uses each phone's USB-C port, so install before fitting the adapters.
