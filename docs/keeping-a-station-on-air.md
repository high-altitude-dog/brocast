# Keeping a station on air when its phone isn't

27 Dec 2026. The user: "there is a risk of someone advertising an event, but then failing to seed the station." What can be done about it, what it costs, and in which order. Prices were read on the providers' own pages that day; **[inferred]** marks what wasn't.

## The risk

A station made on a phone is on air from that phone. Until a second phone has the sets, everything hangs on it: a flat battery, a lost signal or a closed app, and people who come to the beach find a name and no music. Afterwards listeners play on from each other, but somebody new still needs one phone that has it all and can be reached.

## What makes this easy

Whoever keeps a station's music needs **only its public code, never its key**. Sets, running order and record are signed by the station, so a keeper can pass them on and can't change them. A rented server that's broken into gives away nothing.

## Four ways, cheapest first

| Way | Costs | Good for | Limits |
|---|---|---|---|
| **A second phone** on Wi-Fi and charging, tuned in until it has every set | nothing | every event | someone has to do it; the poster page now says whether it's done |
| **A keeper on any computer** (BL-256, [built](keeper.md)): one command, the station's code | nothing at home | the station's owner, a friend, the default stations | needs a computer that stays on |
| **Backup copies on Blossom servers** (works today from a computer's station) | some are free; a server of one's own at LNVPS €2.50 a month, paid with Lightning | music that is free to share | only freely distributable music (a rule of ours); files only, no running order or record |
| **A rented keeper** (BL-257): the app orders a small server that runs the keeper and ends by itself | about $0.32 a day | an event with a date | see below |

## Where a rented keeper could run

One evening (3 hours) is about 216 MB for a phone that gets everything from the keeper. Phones pass sets on to each other, so real traffic is lower.

| | SporeStack | Render | Fly.io |
|---|---|---|---|
| Pay with | Bitcoin, Bitcoin Cash, Monero | card | card |
| Account | none: a token with a balance; $5 is the smallest deposit | yes | yes |
| Smallest that fits | $9.60 for 30 days, billed by the day (Vultr, 1 GB, 25 GB disk) | $7 a month and $0.25 per GB of disk | $2.19 a month and a disk |
| Traffic | 1 TB included, about 4,600 phones for an evening with no sharing at all | 5 GB included, then $0.15 per GB: about $32 for 1,000 phones | $0.02 per GB in Europe and North America: about $4 for 1,000 phones |
| Direct connections (UDP), which Pears needs | a whole server with its own address: yes | its pages mention none; a keeper would have to reach out itself, perhaps through a relay **[inferred]** | yes, with an address of its own |
| Can an app order it | yes: an open API, and a start-up script of up to 64 KB | yes, with the owner's account | yes, with the owner's account |

**TierHive** (BL-258) is cheaper than all of them: 2 GB of memory and 25 GB of disk for about $1.69 a month, billed by the hour, $3 smallest top-up, crypto through a reseller's vouchers. But its rules say "No BitTorrent or similar P2P file sharing protocols", and a keeper is close enough to that to need their yes first. Its servers share an address with others (a public one costs about $1.44 a month more), and its maker wrote that the API opens to the public with the beta, "probably early 2027" [their forum thread, not checked further]. SporeStack forbids torrents of copyrighted material only.

**Render doesn't fit well:** dear traffic, a card and an account, and no word on UDP. LNVPS takes Lightning and has ready-made Blossom servers, but its own servers were sold out that day. BitLaunch takes Bitcoin by the hour and has an API, but wants an account.

Pears has its own answer, **blind peers**: servers that keep anybody's data without being able to read it (`pear blind-peer start`). They would keep our sets, but not refresh the station's record or answer our own messages, so our phones might not find them **[inferred, worth a day's trial]**. The keeper is our own engine and does all of it.

## How renting would look

1. On the poster page, or in Your station: "Keep it on air while your phone is off". Pick the last day.
2. The price in dollars and in Bitcoin, and a code to pay with any wallet. Brocast never holds the money: it goes to the provider.
3. The app orders the server with a start-up script that holds the station's public code and nothing else.
4. The page says "A server has all 5 sets" once it's true, and not before. The poster page then has its answer.
5. The server ends on the day chosen. What's left of the deposit stays on the token, which the app keeps and shows.

To settle first: Bitcoin payments on the chain take some ten minutes or more, so this is for the day before, not for the beach; refunds are the provider's; music on a rented server is the renter's responsibility, and the page has to say so; and Google Play has rules of its own on paying inside an app, so the Play edition leaves it out until they're read.

## Order

1. Done: the poster page warns while only one phone has all the music.
2. Built, and tested on one computer only: the keeper (BL-256, [how to use it](keeper.md)). It solves the event for anyone with a computer, and the default stations need it anyway (BL-251).
3. Rent one from the app (BL-257), the keeper behind it.
4. Blossom from a phone's own station, for free music.

## Sources

[SporeStack prices](https://sporestack.com/pricing), [SporeStack API](https://api.sporestack.com/openapi.json), [Render prices](https://render.com/pricing), [Fly.io prices](https://fly.io/docs/about/pricing/), [Fly.io and UDP](https://fly.io/docs/networking/udp-and-tcp/), [TierHive](https://tierhive.com) and [its rules](https://tierhive.com/acceptable-use.php), [its forum thread](https://lowendspirit.com/discussion/11188/tierhive-now-in-14-locations-build-your-own-plan-hourly-vps-done-different-from-0-000135-hour), [LNVPS](https://lnvps.net), [BitLaunch](https://bitlaunch.io/bitcoin-vps/), [blind peering](https://docs.pears.com/how-to/blind-peering/keep-data-available-with-blind-peering/), [Blossom, paid uploads](https://github.com/hzrd149/blossom/blob/master/buds/07.md)
