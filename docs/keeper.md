# The keeper: a computer that keeps a station on air

27 Dec 2026 (BL-256). A station made on a phone is on air from that phone. Until another device has all its music, everything hangs on that one battery. The keeper is that other device: any computer that stays on, at home or rented, and one command.

```
node keeper/keep.js "brocast://station/…"
```

It says what it's doing in plain lines:

```
Pier Nine (LUNAR ORCHID WREN): 12 of 30 sets are here, 44 % of the music. The station itself is connected. 1 phone connected, 0 MB sent this month.
Pier Nine (LUNAR ORCHID WREN): All 30 sets are here. The station itself is away; its music goes on from here. 4 phones connected, 1.2 GB sent this month.
```

## What it is, and isn't

- **The app's own engine**, sharing and never playing. To the phones it's a listener that has everything and never leaves. On the owner's phone, *Your station* and the poster page count it among the phones that have every set.
- **It needs only the station's public link.** Never put a station's 24 words or secret file on it. Every piece is checked against the station's signature, so a keeper can pass music on and can't change it. A keeper that's broken into gives nothing away.
- **It goes on by itself.** New sets are fetched when the station publishes them. If its engine stops, it starts again. After a restart it knows the station from what it kept, even with the station's phone off. If the station moves on to its next key, so does the keeper.
- **It isn't counted as a listener**, and it can't publish: only the station can.
- Other listeners can see its network address, as with any phone that shares.

## Setting it up

It needs Node 22 or later, git, and about 300 MB for itself.

```
git clone --depth 1 --filter=blob:none --sparse https://github.com/high-altitude-dog/brocast && cd brocast
git sparse-checkout set pears && cd pears
npm ci --omit=dev
node keeper/keep.js "brocast://station/…"
```

The first time, the station's phone has to be on, on Wi-Fi, with Brocast open, until the keeper says that all sets are here.

| Option | What it does |
|---|---|
| `--gb 20` | The most disk space for each station. A set takes its size twice: once as a file, once as the pieces it passes on. 30 hours of music take about 5 GB. |
| `--up-gb 900` | Stops for good after sending this much in a calendar month: for a server with a traffic allowance. It stays off until you raise the number or delete `sent.json`. |
| `--until 2026-12-31` | Ends by itself after that day: for an event. |
| `--share normal` | How much of the computer it may use: `light` (24 phones at once), `normal` (64), `generous` (128), or `all` (192) for a server that does nothing else. Less if there's little memory. |
| `--dir DIR` | Where the music goes. Without it: `brocast-keeper` in your home folder. |

Several links keep several stations. In its folder, `status.json` under each station says the same as the lines, for other programs. It holds no names or addresses of listeners.

### As a service on Linux

`~/.config/systemd/user/brocast-keeper.service`, then `systemctl --user enable --now brocast-keeper` and `loginctl enable-linger` so that it runs with nobody signed in:

```
[Unit]
Description=Brocast keeper
After=network-online.target

[Service]
WorkingDirectory=%h/brocast/pears
ExecStart=/usr/bin/node keeper/keep.js "brocast://station/…"
Restart=on-failure
RestartSec=30
Nice=10

[Install]
WantedBy=default.target
```

It ends with code 0 when it's meant to (the last day, the traffic limit, a stop), so `on-failure` doesn't bring it back then.

## How far it's tested

On one computer, on a network of its own (`pears/tools/keep-test.js`, in `all-tests.sh`): it gets a phone's station, the phone goes off, a new listener gets everything from it, its engine is killed and comes back, it restarts with nobody else there and still serves a new listener, limits and mistakes end in plain words. Ten engines fetching at once cost it 4 MB of memory and 0.8 s of processor for 30 MB sent.

**Not yet:** the internet, a real phone, a fresh computer set up with the commands above, more than 20 phones at once, macOS and Windows.

## Later

- `--blossom`: fetch free music from Blossom servers too, so that a keeper can start after the station's phone has gone off.
- Keep a set once instead of twice.
- Renting a server for it from the app (BL-257), and the app showing this command under *Your station*.
