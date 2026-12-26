# Tide data for the phone (BL-157)

`pack.py` makes `android/app/src/main/assets/tides.bin`: tide constants for about 5,800 places, for `Tides.kt`. The research is in `docs/tides-research.md`.

To make it again, in an empty folder outside the repo:

    npm pack @neaps/tide-database@0.10.20260924 && mkdir pkg && tar -xzf neaps-tide-database-*.tgz -C pkg
    echo '{"private":true,"type":"module"}' > package.json
    npm install --ignore-scripts flatbuffers@^25.9.23 geokdbush@^2.0.1 kdbush@^4.0.2 minisearch@^7.2.0
    cp <repo>/tools/tides/dump.mjs . && node dump.mjs
    python3 -I <repo>/tools/tides/pack.py all.json <repo>/android/app/src/main/assets/tides.bin

Then run simtest, which compares it with NOAA's own tables. The credits in the file must stay visible wherever a tide is shown (CC BY 4.0), and are also in `assets/licenses/tides-CC-BY-4.0.txt`.
