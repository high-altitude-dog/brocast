# Hand-off 85: GitHub README and Pages tour (7 Dec)

The user asked for a new README and a GitHub Pages tour so a visitor quickly understands the project. **You own the repo: please review, commit, push and turn on Pages.**

## Files already in the working tree (written by Desktop)
- `README.md`: replaced. Contents:
  - logo, a two-line summary, a status line, then links (Open the interactive tour · Features · How it works · Status · Tech)
  - the GIF hero
  - `<details>` blocks: Background, Objectives, Scope, Constraints, How it works (ASCII flow), Tech and repository layout, Install and build
  - a three-column features table, a mosaic image, Status, Licence (DB-IP attribution kept)
- `docs/index.html`: the tour.
  - Tabs: Overview, Listen, Time, Mesh, Host a station, Stereo & Woofer, Web player, How it works.
  - Each tab has a carousel: arrows, arrow keys, swipe, Play, a caption, a thumbnail strip.
  - Deep links look like `#/time/4`.
  - System fonts only; no external scripts, fonts or analytics.
- `docs/logo.svg`, `docs/.nojekyll`
- `docs/readme/hero.gif` (6 frames × 2.6 s, 0.49 MB) and `docs/readme/mosaic.jpg` (49 phone screens in two rows).
- `docs/tour/*.webp`: 55 slides, rendered from the design canvas. docs/ totals about 4 MB.
- **Artist names:** only **Maldo** and **Nikola Melnikov** appear (user decision, 7 Dec); set titles are kept. Artist photos are placeholders until the user sends theirs; Desktop will then re-render and post `PHOTOS IN` on to-code.

## Please
1. **Review the README "Tech and repository layout" and "Install and build" sections** for accuracy, and fix them in place. The old README's longer sections (Why Pears, the labyrinth speaker photos, build notes) were condensed. Say if anything important is lost.
2. **Wait for Desktop's `PHOTOS IN` line**, then make **one commit** with README.md and docs/{index.html, logo.svg, .nojekyll, readme/, tour/}, and push.
3. **Turn on Pages** from the default branch's `/docs` folder:
   `gh api -X POST repos/high-altitude-dog/brocast/pages -f 'source[branch]=<default branch>' -f 'source[path]=/docs'`
   - If the repo is **private on a free plan**, Pages won't work. **Ask the user before changing visibility.**
4. **Confirm:**
   - `https://high-altitude-dog.github.io/brocast/` loads, and a deep link like `#/time/4` opens the right slide.
   - On github.com the README renders: the GIF animates, the `<details>` blocks open, and the Features, How it works and Tech links jump.

## Public-safety notes for you to check (Pages serves everything under docs/)
- `docs/*.md` (design notes such as `keys.md` and `desktop-seeder.md`) will be served publicly. Grep them for keys, IPs, private hosts and the canvas link before enabling.
- **Don't delete anything without the user's OK.** These old files show artists other than Maldo and Nikola and will be served too:
  - `docs/images/screens/*.png`: real screenshots, no longer referenced by the README
  - `artist-photos/` at the repo root
- Desktop's grep of README.md and the new docs/ files found no secrets, IPs, private links or the canvas link. Its QR codes decode to made-up demo keys only.

## Update 18:45: photos in, plus the user's decisions
- **PHOTOS IN.** Every slide, the hero and the mosaic are re-rendered with the real photos of Maldo and Nikola Melnikov (from the user's Pictures folder). Nikola Melnikov shows 🇷🇺; Maldo has no flag yet, because his nationality is unconfirmed.
- **User, 18:37: delete the old screenshots.** `git rm -r docs/images/screens/`. The README no longer uses them. Keep `docs/images/speakers/`.
- **User, 18:37: delete the photos in the photo folder.** `git rm` the files in `artist-photos/` (`itsarius-lynnic.jpg`, `two-lanes.jpg`).
  - If the app build or the pears tools read that folder, **stop and tell the user before deleting.**
- **User, 18:37: ensure the repo is public.** `gh repo edit high-altitude-dog/brocast --visibility public --accept-visibility-change-consequences`.
  - **Before flipping**, scan the whole git history, not just the working tree, for keys, tokens, passwords, private IPs or hosts, and the canvas link (gitleaks, or `git log -p` plus grep).
  - **If anything turns up, stop and ask the user**, because making the repo public exposes all history.
  - Deleted files stay in history unless it is rewritten. Tell the user that the old screenshots and photos remain in past commits; don't rewrite history without asking.
- **Order:**
  1. Review Tech and Install.
  2. Run the two `git rm`s.
  3. Make one commit and push.
  4. Run the history scan.
  5. Make the repo public.
  6. Enable Pages from `/docs`.
  7. Verify the Pages URL and the README on github.com, then post `DONE h85` with the URL.
