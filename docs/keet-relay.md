# The station's Keet conversation, read in Brocast

BL-286, 1 January 2027. A listener taps Chat and reads what is said in the station's Keet room, with no Keet on the phone. To write, they go to Keet ("Join in Keet").

## How it travels

1. **The relay** (`relay/relay.mjs`) is a member of the room, on one computer. It runs Keet's own engine through [keet-bot](https://github.com/dyKiU/keet-bot) and writes the newest 100 messages to `room.json`. It never posts, and never prints a message, a name or an invite.
2. **The station** (`pears/tools/station.js --chat-feed room.json`) cleans them and signs an index of them.
3. **Phones** pass the index and the messages on to each other (`pears/engine/talk.js`, channel `brocast/chat/1`), and check the station's signature.
4. **The app** shows them: `TalkPlan.kt`, `ui/TalkPage.kt`. Every Chat button in every look leads there once there is a message; before that it goes to Keet, as it did.

A new message costs each link the index (1.7 KB at most) and the message. All of it together is at most 64 KB, so a room of very long messages shows fewer than 100.

## Rules

- **Text only.** Pictures, voice, reactions and replies are left out.
- **Edits and deletions are followed:** the relay reads the newest messages again at every change and every 15 s. A deleted message leaves phones that are connected within seconds, others when they next connect. Nothing can take it from a phone that changed its app.
- **Taking it back:** a station started without `--chat-feed` clears the conversation from the phones.
- **Everyone listening can read it,** with the names people chose in Keet. Say so in the room before you turn it on. The relay doesn't.
- **A relay that stops** changes nothing on phones: they keep the last messages.

## Running it

It needs Keet's Linux app and keet-bot, which aren't in this repo. Keet 4.27.2 is the version keet-bot knows at commit `fb24a6b`; the relay refuses any other. **A Keet update can stop it** until keet-bot follows.

```sh
cd KEET-BOT/source/keet-connector
node --import tsx BROCAST/relay/relay.mjs --keet-bot KEET-BOT --app KEET/resources/app --store PRIVATE-DIR --out OUT-DIR --join INVITE-FILE
```

- `--join FILE` is for the first start: a file with the room's invite. `--create TITLE` makes a room and writes its invite to `OUT-DIR/invite`. After that, neither is needed.
- `--store` holds the relay's Keet identity and the room's keys: keep it private.
- `READY` means it is reading. It exits with `EARLY-FAIL` when it can't go on, so let whatever runs it start it again.
- With the relay and the station on two computers, copy `room.json` across every few seconds, to a temporary name first and then into place.

## What is known

| | |
|---|---|
| Tried, 1 Jan 2027, with a trial script and not with `relay.mjs` | Keet 4.27.2's engine in a 512 MB container on the cloud server: made a room, two phones joined, a message from one arrived. At most 135 MB of memory |
| Tested on a laptop, without Keet | The relay's rules, the station, the mesh and a simulated phone: `pears/tools/talk-test.js`, `chat-test.js` |
| Not tried | `relay.mjs` against Keet itself; `--join` with a room made elsewhere; a real edit or deletion; days of running; the screen on a phone |
