# One app, not two

Written 26 December 2026. Today most new work shows only while **Test features** is on: 76 places in the code ask, in 22 files. Listeners would
get the other app, the one nobody has opened for weeks. This list says what to do with each piece, so the switch can go.

**Passed** means seen working on a real phone, with what was checked in the backlog row. Nothing here is decided: the user decides (question 38).

## 1. Make it the normal app

| Piece | Row | On a phone |
|---|---|---|
| Local time and Time sources, two tiles instead of Time and sky | BL-184 | Passed, three phones |
| Time floods in, Clock colours | BL-219 | Passed with music, no sound gaps. Lock page dial left |
| Enter the set on Home, music in on the bar line | BL-090 | Passed with music. A set with no visual left |
| Compact Mesh card; Swarm as seen from here | BL-091, BL-029 | Passed with two phones, and with a third on 5G |
| Who sets the time | BL-214 | Passed |
| Internet time by place, Ask again, Choose, Add | BL-207 | Passed |
| Party here | BL-222 | Passed with music and with the speaker test |
| Speaker test, and pictures of how to place things | BL-218 | Passed, two and three phones |
| Goosebumps and Your moments | BL-168, BL-209 | Passed with music |
| Your name, Back up your name, Data and sharing | BL-215, BL-031 | Open and read right. The 24 words not tried |

## 2. One check first

| Piece | Row | What's left | Needs |
|---|---|---|---|
| First start: Welcome, Joining, the order questions are asked in | BL-188 to BL-190 | A phone that has never had Brocast | A clean phone, or a second user on one |
| A code opens Brocast from any camera | BL-186 | Scan one | Two phones and a hand |
| Lock screen player, Brocast over the lock screen | BL-020, BL-217 | With music, and unlock again | The PIN |
| I hear an echo; Bring someone in | BL-191, BL-192 | The whole way through | Two people |
| New-name notice, "from what you have" | BL-206, BL-190 | A station that changes its name or goes away for a day | The station |
| Beats per bar 3 to 7, Always count in 4 | BL-018 | A set in 3 or 6 | A set |
| Start a station from the phone | BL-025 | One whole broadcast | The user, 15 min |

## 3. Keep, for developers only

Under Developer options, with no switch: the test bench, Run a test (BL-088, BL-089; passed), the visualiser link, the satellite diagnostics lines.

## 4. Remove

The old forms, once their replacements are the normal app: the Time and sky card, the old Play row (`EnterDock`), the large Mesh card (`MeshCard`),
the server list (`NtpServersScreen`), the first-listen card, the country sheet, and every drawing marked DEMO. That's also less to test and to translate.

## How

1. Section 1 loses its `TestFeatures.on` questions and section 4 goes with it, in one build, looked at on each phone.
2. Section 2 joins piece by piece, as each passes.
3. When only section 3 is left, the switch becomes "Developer options", off for listeners.

The check from the store review: a release build with the switch off passes the whole phone test.
