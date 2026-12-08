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

## Built (6 Dec 2026)

- **Item 1 (BL-103):** 25 stratum 1 hosts with city coordinates in `NtpServers` (`NtpSettings.kt`), re-checked from a laptop on
  6 Dec: `stdtime.gov.hk` now answers stratum 2 and was replaced by `time1.nimt.or.th`; `ntp.time.nl` added. Still a code
  constant, not a release-updated asset. No AU/NZ host answers stratum 1.
- **Item 2 (BL-112):** prior order by great-circle distance from the coarse position (else time zone); measured RTT overrides it.
- **Item 3 (BL-007, `NtpRank.kt`):**
  - Every survey and round result goes into one per-host book (RTT, wall time; no location), kept in prefs `ntp`/`surveyBook`.
    The ranking is read from the book, so a nearer host found between surveys moves up at once.
  - Each round between surveys gives its last of 12 slots to an unranked host: the nearest untried first, else the one tried
    longest ago.
  - Hosts with RTT over 3x the best and over best + 30 ms are dropped, but the nearest 6 always stay.
  - Results expire after 24 h; a lost packet between surveys doesn't drop a good host, but a survey's non-answer does.
  - Re-survey: hourly, and on a network change (NetWatch) no sooner than the hourly cap.
  - Not built: an asymmetry test. One client can't measure path asymmetry from a single server's answers.
