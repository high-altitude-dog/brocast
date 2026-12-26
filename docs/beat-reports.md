# Beat reports

Listeners can say that a set's beat is wrong. When enough of them agree, the station corrects its copy of the beats and publishes a new edition. The original file from the renderer is never changed.

## A report

Each phone keeps its reports in a Hypercore of its own, signed by that core's key. Its hello names the core, and the cores it has learned of, so reports reach the station through other phones too (`pears/engine/reports.js`).

| Field | Meaning |
|---|---|
| `set`, `grid` | The set, and a hash of the beats the listener heard. A report on beats that have since changed is ignored. |
| `kind` | `bar1` (which beat starts the bar), `beat` (the beat is early or late, ms) or `tempo` (bpm) |
| `at_ms`, `value` | Where in the set, and what the listener says is right |

A phone gives each neighbour a fair share of the places for reporters it follows, so one that names thousands can't push the others out.

## Whose reports count (BL-197)

Keys are free, so three agreeing keys proved nothing: one person could make them in a second and change the beat for everyone. A report now counts only if:

- the station itself has sent that listener at least 60 s of music (`--report-served-s`); and
- the listener named its report key on that same connection. One listener vouches for one key.

Then **three different networks** must agree (`--report-quorum`), not three keys. An IPv4 /24 or an IPv6 /56 is one network, however many listeners are on it. On the station's own network, each address counts. Everyone who comes through a relay counts as one.

Somebody who can use three real networks can still get a wrong correction through. The host can undo it. A listener who has only ever had music from other listeners doesn't count, however honest.

The station keeps who counts in `<dir>/beat-trust.json`, with salted hashes in place of addresses.

## The host decides

Reports that agree but don't count are logged once:

```
WAITING {"set":"s1","kind":"bar1","reporters":4,"networks":1,"need":3,"override":{"s1":{"bar1":{"at_ms":5000,"value":1}}}}
```

To apply one, put its `override` into `<dir>/beat-overrides.json`. The station reads it when it changes.

| Value for a set's kind | Effect |
|---|---|
| `{ "at_ms": N, "value": V }` | Applied as it stands, whoever reported it |
| `"accept"` | What most networks say is applied, if at least one listener that counts is among them |
| `"reject"` | Nothing is applied, and an earlier correction is undone |

Other log lines: `REPORT` (one came in), `APPLIED` (a correction made or undone), `OVERRIDE` (the file was read).

**After updating a station from before 26 Dec 2026:** corrections that were applied under the old rule are worked out again. One that doesn't have three networks behind it goes back to `WAITING` until enough listeners count, or the host pastes its override.

Code: `pears/tools/beat-desk.js` (agreement and corrections), `beat-trust.js` (who counts), `pears/engine/beatgrid.js` (the arithmetic). Tests: `tools/engine-test.js`, `tools/report-test.js`.
