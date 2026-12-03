# NTP server selection: proposal (3 Dec 2026, for next session)

User report: the same NTP servers are picked every time, and some are far away.

## Why

- `NtpSettings` picks a region list from the phone's **time zone** (then locale): a coarse guess.
- `NtpClient.pick()` keeps whichever servers answered fastest before (`history`, lowest RTT, `TARGET`) and only tops up from that list. Nothing is explored and history never ages, so the first winners stay forever.

## Proposal

1. **Bigger list with locations.** Ship a curated list of public stratum 1 servers (no leap-smearing services), each with its city and coordinates. Store it as an asset that is updated with releases.
2. **Rank by real position.** Order candidates by great-circle distance from the phone's coarse position: GNSS if known, else time zone. The position never leaves the phone. RTT stays the final judge.
3. **Keep exploring.**
   - Each round spends 1 of its 8 slots on an untried nearby candidate.
   - Drop servers whose RTT is more than k× the best, or whose answers look asymmetric.
   - Results expire after 24 h.
   - Re-survey on a network or country change (NetWatch).
4. **Learn from neighbours.** Nearby phones share "best servers on this network" over the Pears mesh. A fresh phone starts with good servers. Only host names are shared.
5. **UX, in Time signals › Internet time** (Claude Desktop to design):
   - A server list with flag, city, distance, RTT and status (in use / testing / dropped, with the reason).
   - A "Find nearer servers" button.
   - A setting: Automatic (default) / Region / Custom server.

Plan: items 1–3 are engine work (M, opus medium) with no prompts and no visual change. Item 4 comes after. Item 5 is a request to Claude Desktop. Keep the user's NTP rule (stratum 1 only, nearest, IQR rejection, mean; see NtpRound.kt).
