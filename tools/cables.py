#!/usr/bin/env python3
"""Makes the sea cables of Internet time (android/app/src/main/assets/cables/) for everybody, from open data only:  python3 tools/cables.py [a folder to keep the downloads in]

  Cables and landing places   TeleGeography, as published by FAO under CC BY-SA 4.0 (its catalogue's label says CC BY 4.0; the stricter one is kept to):
                              https://data.apps.fao.org/catalog/dataset/3905afa0-dc1a-4e36-9a65-e3ac50f503e5 and .../805dfe40-4088-4cc4-8333-790505d46105
  Year, owner, length         Wikidata (CC0)
  Cities                      Natural Earth (public domain): the N lines of type p and c, and the l lines between them, are kept from the route-graph.txt that's there

Never take cables from map.kmcd.dev or submarinecablemap.com: the same lines, but with no licence to pass them on, or not for an app that may earn money.
Cables that are only planned (grey in the source) are left out. Nothing of OpenStreetMap is mixed in: its licence and this one don't go together in one set.
"""
import csv, io, json, math, os, pathlib, re, sys, time, urllib.parse, urllib.request
root = pathlib.Path(__file__).resolve().parents[1]; out = root / "android/app/src/main/assets/cables"; keep = pathlib.Path(sys.argv[1]) if len(sys.argv) > 1 else None
FAO = "https://data.apps.fao.org/"
SPARQL = """SELECT ?c ?l (GROUP_CONCAT(DISTINCT ?al;separator="|") AS ?als) (SAMPLE(?len) AS ?km) (MIN(YEAR(?d)) AS ?y) (GROUP_CONCAT(DISTINCT ?ol;separator=", ") AS ?own) WHERE {
 ?c wdt:P31/wdt:P279* wd:Q506572 . ?c rdfs:label ?l . FILTER(LANG(?l)="en") OPTIONAL{?c skos:altLabel ?al . FILTER(LANG(?al)="en")}
 OPTIONAL{?c p:P2043/psn:P2043/wikibase:quantityAmount ?len} OPTIONAL{?c wdt:P1619|wdt:P729|wdt:P571 ?d}
 OPTIONAL{?c wdt:P127 ?o . ?o rdfs:label ?ol . FILTER(LANG(?ol)="en")} } GROUP BY ?c ?l"""
def get(name, url):
    if keep and (keep / name).exists(): return (keep / name).read_text(encoding="utf-8")
    with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "cable-map-builder/1.0", "Accept": "application/json, text/csv"}), timeout=90) as r: s = r.read().decode("utf-8")
    if keep: (keep / name).write_text(s, encoding="utf-8")
    return s
lines = json.loads(get("fao-cables.json", FAO + "map/gsrv/edit/cable_geo_sub/wfs?service=WFS&version=2.0.0&request=GetFeature&typeNames=cable-geo-subarine-cables&outputFormat=application/json"))["features"]
landing = list(csv.DictReader(io.StringIO(get("landing.csv", FAO + "catalog/dataset/1b75ff21-92f2-4b96-9b7b-98e8aa65ad5d/resource/b6071077-d1d4-4e97-aa00-42e902847c87/download/landing-point-geo.csv"))))
wiki = json.loads(get("wikidata.json", "https://query.wikidata.org/sparql?format=json&query=" + urllib.parse.quote(SPARQL)))["results"]["bindings"]

def km(a, b):
    r = math.radians; h = math.sin(r(b[0] - a[0]) / 2) ** 2 + math.cos(r(a[0])) * math.cos(r(b[0])) * math.sin(r(b[1] - a[1]) / 2) ** 2; return 12742 * math.asin(math.sqrt(min(1, h)))
def long(p): return sum(km(a, b) for a, b in zip(p, p[1:]))
def far(p, a, b):
    k = math.cos(math.radians(p[0])); dx, dy = (b[1] - a[1]) * k, b[0] - a[0]; l = dx * dx + dy * dy
    t = 0 if l == 0 else max(0, min(1, (((p[1] - a[1]) * k) * dx + (p[0] - a[0]) * dy) / l)); return math.hypot((p[1] - a[1]) * k - t * dx, p[0] - a[0] - t * dy)
def thin(c, by=0.1):
    hold = {0, len(c) - 1}; todo = [(0, len(c) - 1)]
    while todo:
        a, b = todo.pop()
        if b - a < 2: continue
        i = max(range(a + 1, b), key=lambda k: far(c[k], c[a], c[b]))
        if far(c[i], c[a], c[b]) > by: hold.add(i); todo += [(a, i), (i, b)]
    return [c[i] for i in sorted(hold)]
def plain(s): return re.sub(r"[^a-z0-9]", "", s.lower())
def ways(name):
    """What a cable may be called: its name, the name without its brackets, and what's in them."""
    return {plain(x) for x in [name, re.sub(r"\(.*?\)", "", name)] + re.findall(r"\((.*?)\)", name) if len(plain(x)) > 2}
def clean(s): return " ".join(s.split()).replace("\t", " ")

# What Wikidata knows, by every name that only one cable has.
known, twice = {}, set()
for w in wiki:
    v = {k: x["value"] for k, x in w.items()}
    if re.fullmatch(r"Q\d+", v["l"]): continue
    for n in set().union(*[ways(x) for x in [v["l"]] + v.get("als", "").split("|") if x]):
        if n in known and known[n]["c"] != v["c"]: twice.add(n)
        known[n] = v
# The landing places, and a quick way to those near a point.
places = [(float(r["lat"]), float(r["lon"]), clean(r["name"])) for r in landing]; grid = {}
for i, p in enumerate(places): grid.setdefault((round(p[0]), round(p[1])), []).append(i)
def ashore(p, by=12):
    near = [i for a in (-1, 0, 1) for b in (-1, 0, 1) for i in grid.get((round(p[0]) + a, round(p[1]) + b), [])]
    best = min(near, key=lambda i: km(p, places[i]), default=None); return best if best is not None and km(p, places[best]) < by else None

nodes, edges, where = [], {}, {}
old = [l.split(" ", 4) for l in (out / "route-graph.txt").read_text(encoding="utf-8").splitlines() if l and l[0] != "#"]
was = [l for l in old if l[0] == "N"]; moved = {}
for i, l in enumerate(was):
    if l[3] in "pc": moved[i] = len(nodes); nodes.append((float(l[1]), float(l[2]), l[3], l[4] if len(l) > 4 else ""))
towns = list(range(len(nodes)))
def edge(a, b, d, kind, via=()):
    k = (min(a, b), max(a, b), kind)
    if a != b and (k not in edges or edges[k][2] > d): edges[k] = (a, b, d, kind, via)
for l in old:
    if l[0] == "E":
        f = " ".join(l).split(" ")
        if f[4] == "l" and int(f[1]) in moved and int(f[2]) in moved: edge(moved[int(f[1])], moved[int(f[2])], float(f[3]), "l", tuple(tuple(map(float, p.split(","))) for p in (f[5].split(";") if len(f) > 5 and f[5] else [])))
def node(p, cable):
    i = ashore(p); key = ("l", i) if i is not None else ("j", cable, round(p[0], 1), round(p[1] if p[1] > -179.95 else 180.0, 1))
    if key not in where: where[key] = len(nodes); nodes.append((places[i][0], places[i][1], "l", places[i][2]) if i is not None else (p[0], p[1], "j", ""))
    return where[key]

named, drawn, planned, told = [], [], 0, 0; by = {}
for f in lines:
    p = f["properties"]
    if p["color"].lower() == "#939597": planned += 1; continue
    by.setdefault(p["id"], [clean(p["name"]), []])[1].extend([[(y, x) for x, y in c] for c in f["geometry"]["coordinates"] if len(c) > 1])
for ident, (name, parts) in sorted(by.items(), key=lambda x: x[1][0].lower()):
    at = len(named); lands = []
    # Where one part ends on the middle of another, that one is cut, so that the way can go on.
    ends = [q for c in parts for q in (c[0], c[-1])]
    for c in parts:
        cuts = {0, len(c) - 1}; c = list(c)
        for q in ends:
            if min(km(q, c[0]), km(q, c[-1])) < 2: continue
            i = min(range(len(c) - 1), key=lambda k: far(q, c[k], c[k + 1]))
            if far(q, c[i], c[i + 1]) < 0.02 and abs(c[i][1] - c[i + 1][1]) < 180 and q not in c: c.insert(i + 1, q)
        cuts = [i for i, q in enumerate(c) if i in (0, len(c) - 1) or q in ends]
        for i, j in zip(cuts, cuts[1:]):
            part = c[i:j + 1]; a, b = node(part[0], ident), node(part[-1], ident); edge(a, b, max(1.0, long(part)), "m", tuple(thin(part)[1:-1]))
            lands += [nodes[n][3] for n in (a, b) if nodes[n][2] == "l"]
        q = [(round(y * 10), round(x * 10)) for y, x in thin(c)]; q = [v for i, v in enumerate(q) if i == 0 or v != q[i - 1]]
        if len(q) > 1: drawn.append(f"{at}|" + " ".join(["%d,%d" % q[0]] + ["%d,%d" % (b[0] - a[0], b[1] - a[1]) for a, b in zip(q, q[1:])]))
    w = next((known[n] for n in sorted(ways(name), key=len, reverse=True) if n in known and n not in twice), {}); told += bool(w)
    length = float(w.get("km") or 0) / 1000; mapped = sum(long(c) for c in parts); year = w.get("y", "")
    if not 0.5 * mapped < length < 2.5 * mapped: length = 0   # another cable's, or a part's
    if not (year.isdigit() and 1985 <= int(year) <= time.gmtime().tm_year): year = ""
    own = w.get("own", ""); own = own if len(own) < 90 else ", ".join(own.split(", ")[:3]) + " and others"
    named.append("\t".join([str(at), name, str(round(length) or ""), str(round(mapped)), year, clean(own), ";".join(x.replace(";", ",") for x in dict.fromkeys(lands))]))

# From each landing place over land to what's near it: guesses, like the lines between the cities. A way may cross water only as wide as the Channel.
shore = [i for i, n in enumerate(nodes) if n[2] == "l"]
for i in shore:
    n = nodes[i]
    for group, most, much in ((towns, 2, 450), (shore, 3, 120)):
        for d, k in sorted((km(n, nodes[k]), k) for k in group if k != i and abs(nodes[k][0] - n[0]) < 5)[:most]:
            if d < much: edge(i, k, max(1.0, d * 1.2), "l")
credit = "# Sea cables (c) TeleGeography, published by FAO, CC BY-SA 4.0 https://creativecommons.org/licenses/by-sa/4.0/ . Changed: thinned, joined up, planned ones left out. Made by tools/cables.py\n"
num = lambda v: ("%.2f" % v).rstrip("0").rstrip(".")
(out / "route-graph.txt").write_text(credit + "# Cities: Natural Earth (public domain). Ways over land are our guesses.\n# N lat lon type(p server place,c city,l landing,j junction) [name]   (node id = order of N lines, from 0)\n# E a b km kind(m sea cable, l land guessed) [lat,lon;...]\n"
    + "".join(f"N {num(a)} {num(b)} {t}{' ' + s if s and t in 'pc' else ''}\n" for a, b, t, s in nodes) + "".join(f"E {a} {b} {round(d)} {k}{' ' + ';'.join(num(y) + ',' + num(x) for y, x in via) if via else ''}\n" for a, b, d, k, via in edges.values()), encoding="utf-8")
(out / "cables-lines.txt").write_text(credit + "\n".join(drawn) + "\n", encoding="utf-8")
(out / "cables-named.tsv").write_text(credit + "# Year, owner and published length: Wikidata (CC0). index name published_km mapped_km year owner landings\n" + "\n".join(named) + "\n", encoding="utf-8")
print(len(named), "cables in service,", planned, "planned left out,", told, "known to Wikidata,", len(drawn), "lines,", len(nodes), "nodes,", len(edges), "edges")
