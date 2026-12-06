# Hand-off 81: Now playing Mesh card, compact (6 Dec)

User, 29 Nov: "The mesh box is too large and suboptimally designed; it needs to be more interesting to the user and make better use of space."

**Board:** Now playing · Mesh card, compact (canvas x 45950, y 10000).

**Export:** `design/screens/mesh-card.png`.

## Layout: about 190 dp (was about 330)
- **Header:** as now, `MESH` plus the source chip (FROM LISTENERS cyan, FROM STATION accent, LOOKING grey).
- **Body: a 150×112 peer map on the left.**
  - YOU: white ring at the left middle, with a `YOU` label.
  - Up to 6 peers on an arc, nearest round trip first; more than that shows `+N`.
  - Each peer is a 21 dp round flag (circle-flags), with no names.
  - Line style shows the path: solid = direct, dashed = hole-punched, dotted = relay.
  - The peer serving the current block gets an accent ring and an accent line.
  - Blocks move along the lines at 1 s per line length (a block is 1 s of music). At most 2 in and 2 out per line.
    - Blocks in: filled accent squares, moving towards you.
    - Blocks you pass on: outlined T2 squares, moving away.
  - With Reduce motion the blocks sit still.
- **Body: three stacked figures on the right**, each a value over an 11 sp label:
  1. Rate (mono 16): `↓ 1.8  ↑ 0.6 MB/s` · "in · out".
  2. Peers (text 15 semibold): `5 peers` · "3 direct · 1 punched · 1 relay".
  3. Who served this block (text 15, ellipsised): a nym, "The station" or "This phone" · "this block, from Germany".

  Lines are fixed, so there is no layout jump. Values update every second.
- **One news line**, optional, with a top divider and a `›`. Only one shows at a time, in priority order:
  1. Station offline / order ends (amber): "Station offline since 15:00 · its order runs to 12:44"
  2. Relay only (amber): "Through a relay: slower, and it counts against the relay's allowance"
  3. Realignment in progress
  4. Alone (T3): "Others on this station will find you; nothing to do."

  Tapping it goes to the matching detail.
- **Mono footer**, optional: "Passed on 412 blocks · 38 MB today", and the number of reactions in the last minute.
- **Remove:** the explanatory paragraphs, the large amber box (now the news line) and the Connected / In / Passed on table.
- **Alone state:** the map shows YOU with three cyan rings (announcing). Figures: "No one yet", "Announcing · on the station's topic for 1 min" (beacons decision, 29 Nov), "↓ 0 ↑ 0".
- Tapping anywhere else opens Swarm.
- **TalkBack:** "Mesh. From listeners. 5 peers, 3 direct. Receiving 1.8 megabytes a second. This block from Opal Jackfruit Finch, Germany. Station offline since 15:00."
