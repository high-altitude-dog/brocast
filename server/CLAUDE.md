# The servers (`server/`)

The test server and the upload page. The repo is public: no address, login or key of a server goes in it.

| Path | What it is |
|---|---|
| `server/beachsync_server.py` | The stream server (stdlib only). `--clicks` or `--source FILE` (needs ffmpeg). `--library DIR` plays what the upload page has put on air. Serves `/manifest.json`, `/seg/<n>.opus`, `/library.json`, `/file/<id>.opus` and `/on_air.opus`. Every transfer is compressed: no raw audio ever crosses a network. |
| `server/brocast_admin.py` | The upload page for test sets (stdlib, needs ffmpeg). No password, so only ever behind an SSH tunnel. `server/test_library.py` tests it with the stream server. |
| `server/dht/`, `server/Dockerfile.dht` | Reach the server by its ed25519 public key over HyperDHT: `gateway.js` on the server, `connect.js` as a test client. The key locates the server, so it stays out of this repo, like its address. |
