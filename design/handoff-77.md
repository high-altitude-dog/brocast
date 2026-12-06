# Hand-off 77: Chat moves into the React tile; new reaction emoji Bolt and Arooo (5 Dec)

From the user, 5 Dec: "Move the button for keet chat to the React tile. Replace … the hands emoji for newly created emojis." The user clarified that **Bolt replaces 🙌** and **Arooo replaces 👋**; 🌊 is left as it is.

**Boards:** React tile with Chat · new emoji, and New reaction emoji · Bolt and Arooo (canvas y 7600 from x 45500).

**Exports:**
- `design/screens/react-chat.png`
- `design/screens/react-emoji.png`
- `design/emoji/bolt.svg`
- `design/emoji/arooo.svg`

## 1. Chat in the React tile (replaces the placement in h75 §2)
- **Remove** the Chat chip from Now playing's station name line.
- **React tile header:**
  - `REACT` and the counts (`🔥 1.4 k · ⚡ 610 · last min`) on the left.
  - The Chat chip on the right: 32 dp high, 44 dp touch target, with a speech-bubble icon.
  - When space is short, the counts wrap under REACT and Chat stays on the first line.
- **States** (unchanged from h75):
  - **Chat:** outlined.
  - **Get Keet:** accent; opens the explainer with keet.io.
  - **Privacy mode:** grey with an amber ▲; the warning comes first.
  - **First tap:** opens the Keet explainer, once.
- **No `keet://chat/` link:** no chip; the header is counts only.
- **Send reactions off, with a chat link:** the tray hides; the tile keeps its header with counts and Chat.
- **Send off, Show off and no link:** no tile.
- **Minimal screen level:** tray and counts are hidden; Chat stays in a header-only tile.
- **Screen reader:** "Chat, opens <station>'s room in the Keet app", read after the reaction buttons.

## 2. New reaction emoji
- **Bolt** (replaces 🙌): a glass lightning bolt with a rainbow rim and a spark at the bend. Screen reader: "Bolt".
- **Arooo** (replaces 👋): a wolf, head back, howling. Screen reader: "Arooo". Draw it at 1.15× the slot size so it matches the weight of the font emoji.
- Both are drawn for Brocast, with no emoji-font fallback. Ship them as vector drawables from the SVGs (64×64 viewBox); the web player uses the SVGs directly.
- Bolt below 20 dp: drop the blur filter and the inner highlight line.
- **Wire ids** become `bolt` and `arooo`. During the change, a received 🙌 is shown and counted as Bolt, and a received 👋 as Arooo, so old and new phones count together.
- Counts, the one-every-3 s limit, on-the-beat landing and the Swarm rise are unchanged.
