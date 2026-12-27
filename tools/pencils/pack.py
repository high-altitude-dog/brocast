#!/usr/bin/env python3
"""Packs the pencil drawings of hand-off 98 for the app: one still view of each thing, not all 96, so 40 KB instead of 1.6 MB.

    python3 tools/pencils/pack.py          (after design/assets/bluetooth changes)

Writes android/app/src/main/assets/pencils.bin: "BPK1", u8 count, then for each: u8 length, name, u8 views, and for each view u32 length and its strokes as in a .bpd file.
Writes android/app/src/main/assets/pencil-rules.txt: which drawing a Bluetooth name gets, "drawing<TAB>pattern", first match wins.
"""
import json, pathlib, struct
root = pathlib.Path(__file__).resolve().parents[2]
src = root / "design/assets/bluetooth"; out = root / "android/app/src/main/assets"
REST = 8   # the view it rests at (hand-off 98 section 2): 30 degrees round

def views(path):
    b = path.read_bytes(); assert b[:4] == b"BPD1", path
    n = struct.unpack_from("<H", b, 4)[0]; at = struct.unpack_from("<%dI" % (n + 1), b, 8)
    return [b[at[i]:at[i + 1]] for i in ([0, 1] if path.name.startswith("hold-") else [REST])]

files = sorted(src.glob("*.bpd")); body = b"BPK1" + bytes([len(files)])
for f in files:
    v = views(f); name = f.stem.encode(); body += bytes([len(name)]) + name + bytes([len(v)])
    for x in v: body += struct.pack("<I", len(x)) + x
(out / "pencils.bin").write_bytes(body)
rules = json.loads((src / "devices.json").read_text())["rules"]
(out / "pencil-rules.txt").write_text("".join(f"{r['drawing']}\t{r['match']}\n" for r in rules))
print(len(files), "drawings,", len(body), "bytes;", len(rules), "rules")
