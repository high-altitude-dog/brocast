# Hand-off 83: Small follow-ups from the bus (6 Dec)

## Lamppost sticker (h73 §5): the derived nym is 3 words (user decision, 29 Nov)
- The board now shows the station words as `cobalt · damson · heron` (colour · fruit · animal).
- The "Words to check" note now says "three words".
- The download line now reads `Get it free: github.com/high-altitude-dog/brocast/releases/latest`.
- The sticker PDF made from Your station › Share › Print a sticker should print the 3-word nym and this link.

## How the clock is set (h75 §1): the combine rule (user decision, 29 Nov 19:17)
- **Rule:** keep the overlap (Marzullo), then drop outliers by IQR among the survivors, then average what is left.
- **Steps:** now five: Ask · Each answer is a range · Keep the overlap · **Drop the odd ones (IQR)** · **Average the rest**.
- **Rejected rows** are **grey**, not amber. Each carries its reason as its label suffix:
  - `outside the overlap`
  - `outlier`
  - `round trip over 250 ms` (the new RTT cap)
- Tapping any row shows the technical caption, as in h75.
- The compare line stays: "Averaging the same answers would say ±41 ms."
- Main is building a first version; this replaces the amber treatment in h75.
