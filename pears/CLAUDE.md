# The engine (`pears/`)

Hyperswarm, HyperDHT and Hypercore under the app. `engine/` is ours and runs in the app's worklet (`host/worklet.js`), in Node (`host/node.js`) and in the tests (`tools/`). `node_modules/` stays as it came: ours goes beside it, so that updates apply. `docs/engine-api.md` is what the app says to it and hears from it.

- Tests: `bash tools/all-tests.sh`, or some by name without "-test" (`directory engine attack`). All of them take 5 to 6 minutes, silent, on a network of their own.
- After a change to `engine/guard.js`, or an update of hypercore or protomux: `node tools/hypercore-fuzz.js`.
- Never print or log a secret: event 117 and the `mine` command may hold one.

| Path | What it is |
|---|---|
| `pears/engine/guard.js` | Stands in front of every message channel, ours and Hypercore's: register new ones with `guarded(…)`. After updating hypercore or protomux, run `pears/tools/hypercore-fuzz.js`. |
| `simtest/run.sh`, `pears/tools/all-tests.sh`, `.github/workflows/checks.yml` | All desktop tests and all engine tests, each as one command; GitHub runs them and builds the app on every push |
| `pears/keeper/`, `pears/host/node.js`, `docs/keeper.md` | The keeper (BL-256): `node keeper/keep.js "brocast://station/…"` on any computer keeps a station on air while its phone is off. The app's own engine on Node, with the public link only. `keeper/plan.js` is its rules and words; `tools/keep-test.js` tests all of it. In the app, `ui/KeeperPage.kt` gives the line to type, with the station's link in it. |
