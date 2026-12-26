# Tides on the phone (BL-157, 26 December 2026)

**Recommendation: work them out on the phone, from the Neaps tide database.** No network, no service, no account. The data is 725 KB (about 590 KB in the APK). Built and tested on the desktop: `Tides.kt`, `assets/tides.bin`, `tools/tides/`. Nothing shows it yet: the Sky tile waits for its design (BL-155).

## The data
[Neaps tide database](https://github.com/openwatersio/tide-database), version 0.10.20260924: the regular waves that make up the tide at each place.

| Source | Places used | Terms |
|---|---|---|
| NOAA, United States | 3,463 | Public domain |
| [TICON-4](https://doi.org/10.17882/109129), worldwide | 2,139 | CC BY 4.0: the credit must show wherever a tide does |
| Kartverket, Norway | 32 | CC BY 4.0, the same |

- **Left out:** 282 places that don't allow commercial use, and places with under 10 cm of tide (lakes, rivers, much of the Mediterranean).
- **Canada's own tables can't be used in the app.** [Their licence](https://tides.gc.ca/en/licence-agreement) forbids passing the data on. They only served as a check, and stay outside this public repo.
- **Not settled:** TICON-4 is built from GESLA-4 records, whose owners have terms of their own. TICON-4's authors publish the result as CC BY 4.0, and we rely on that.

## How good it is
Against official tables for one week each:

| Check | Result |
|---|---|
| NOAA, nine ports: six in January 2027 and three in July 2031 | Heights within 8 cm. All 240 times shown are within their margin |
| BL-157's own test: Point Atkinson and two more within 10 min and 20 cm | Point Atkinson 26 of 27 within 10 min, the other one 12 min. Prince Rupert and Saint John: all. Heights within 11 cm |
| Canada, ten ports | Heights within 11 cm. 255 of 260 times shown are within their margin |

- **Each time has a margin,** at least 10 min and usually 10 to 14. It's wider where the water hardly turns: there a 2 cm difference moves the time by half an hour. It was set on five Canadian ports and held on the other five.
- **The weak spot is a tide with a flat top,** as in Victoria: 13 of 16 within the margin, the worst 49 min out.
- **The test was changed once after seeing results.** It first scored every turn, and Victoria failed with 19 of 24. Four of the five misses moved the water by 10 cm or less, which the app doesn't show. It now scores what the app shows, and fails if a turn of 20 cm or more is left out. The smallest margin also went from 5 to 10 min. The pass marks stayed.
- **Weather isn't in it.** Wind and air pressure can move the water by tens of centimetres. It's for the beach, not for boats.

## When a tide shows
1. Only with the phone's own position, never the time zone's city.
2. The nearest place within 25 km.
3. **Not where places nearby disagree,** unless the nearest is within 3 km and the other three times as far. At Saint John the tide is 4 m in the harbour and 30 cm just up the river.
4. Turns that move the water by under 10 cm are left out.

Beaches tried. **With a tide:** Kitsilano, Bondi, Copacabana, Miami, Santa Monica, Brighton, Zandvoort, Camps Bay, Tarifa, Kuta, Waikiki, Byron Bay, Enoshima, Lagos (Nigeria). **None near enough:** Ibiza, Barcelona, Goa, Koh Phangan, Tulum, Tel Aviv, Dubai, Mykonos, Hvar, Busan, Punta del Este, Watamu, Boracay. In the Mediterranean that hardly matters. For Goa, Thailand, Dubai, Kenya and the Philippines a worldwide model could fill in; EOT20 may be free enough. Not looked into.

Seven English places carry each other's names in the database (Brighton is called Teignmouth Pier). `pack.py` puts them right. Worth reporting to its makers, if the user agrees.
