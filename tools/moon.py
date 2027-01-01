#!/usr/bin/env python3
"""Makes assets/moon/: the moon's surface and its named places, for the Moon tile (MoonPlan.kt, ui/MoonBall.kt).

  python3 tools/moon.py COLOUR.tif HEIGHTS.tif NAMES.kmz        (needs pillow with webp, and numpy)

COLOUR, HEIGHTS: lroc_color_poles_8k.tif and ldem_16_uint.tif of NASA's CGI Moon Kit, https://svs.gsfc.nasa.gov/4720/ (NASA's Scientific Visualization Studio; LRO's camera and laser).
NAMES: MOON_nomenclature_center_pts.kmz, the IAU's names kept by the USGS, https://planetarynames.wr.usgs.gov/ . The words in FACTS and LANDINGS are ours.
Both maps have longitude 0 in the middle. Steep ground is drawn a little darker, the same from every side, so that craters stay visible in full light.
"""
import re, sys, zipfile
from html import unescape
from pathlib import Path
import numpy as np
from PIL import Image

OUT = Path(__file__).resolve().parent.parent / 'android/app/src/main/assets/moon'
Image.MAX_IMAGE_PIXELS = None

SEAS = {'Mare Tranquillitatis': 'Sea of Tranquility', 'Mare Serenitatis': 'Sea of Serenity', 'Mare Imbrium': 'Sea of Rains', 'Oceanus Procellarum': 'Ocean of Storms', 'Mare Crisium': 'Sea of Crises',
        'Mare Nubium': 'Sea of Clouds', 'Mare Humorum': 'Sea of Moisture', 'Mare Nectaris': 'Sea of Nectar', 'Mare Fecunditatis': 'Sea of Fertility', 'Mare Frigoris': 'Sea of Cold', 'Mare Vaporum': 'Sea of Vapours',
        'Mare Cognitum': 'Known Sea', 'Mare Insularum': 'Sea of Islands', 'Mare Orientale': 'Eastern Sea', 'Mare Moscoviense': 'Sea of Moscow', 'Mare Ingenii': 'Sea of Cleverness', 'Mare Smythii': "Smyth's Sea",
        'Mare Marginis': 'Sea of the Edge', 'Mare Australe': 'Southern Sea', 'Mare Humboldtianum': "Humboldt's Sea", 'Mare Undarum': 'Sea of Waves', 'Mare Spumans': 'Foaming Sea', 'Mare Anguis': 'Serpent Sea',
        'Sinus Iridum': 'Bay of Rainbows', 'Sinus Medii': 'Bay of the Centre', 'Sinus Roris': 'Bay of Dew', 'Sinus Aestuum': 'Bay of Billows', 'Lacus Somniorum': 'Lake of Dreams', 'Lacus Mortis': 'Lake of Death',
        'Palus Putredinis': 'Marsh of Decay', 'Palus Somni': 'Marsh of Sleep'}
FACTS = {
    'Mare Tranquillitatis': 'A plain of dark lava. People first stood on the moon at its south-western edge, in July 1969.',
    'Mare Serenitatis': 'Nearly round: lava filled the hole left by a huge impact. Apollo 17 landed in a valley at its edge.',
    'Mare Imbrium': 'Lava in one of the largest impact basins on the near side, ringed by mountains.',
    'Oceanus Procellarum': 'The largest dark plain on the moon, and the only one called an ocean.',
    'Mare Crisium': 'The small dark oval near the edge, easy to find without a telescope. Luna 24 brought soil back from here in 1976.',
    'Mare Orientale': 'A bullseye of mountain rings, half hidden round the edge. From Earth only its rim can be seen.',
    'Mare Moscoviense': 'One of the few dark plains on the far side. First seen in the pictures of Luna 3 in 1959.',
    'Mare Humboldtianum': 'At the very edge: it comes into view and goes again as the moon rocks.',
    'Sinus Iridum': 'Half a crater, flooded by lava on its open side. At sunrise its mountain rim catches the light first.',
    'Sinus Medii': 'The middle of the side that faces us. Standing here, the Earth is always almost straight overhead.',
    'Tycho': 'One of the youngest large craters, about 108 million years old. The bright streaks thrown out when it was made reach across much of the near side.',
    'Copernicus': 'About 800 million years old, with walls in steps and mountains in the middle.',
    'Kepler': 'A young crater with bright streaks that cross the Ocean of Storms.',
    'Aristarchus': 'The brightest large spot on the moon. It can be seen even on the dark side, by light from the Earth.',
    'Plato': 'Its floor is smooth, dark lava. It stands out at the edge of the Sea of Rains.',
    'Clavius': 'So large that a curve of smaller craters crosses its floor.',
    'Ptolemaeus': 'A wide, flat-floored crater near the middle of the near side.',
    'Grimaldi': 'One of the darkest places on the moon, near the western edge.',
    'Langrenus': 'A large crater with a pair of peaks, by the Sea of Fertility.',
    'Theophilus': 'It cut into the older crater beside it, Cyrillus: which came first is there to see.',
    'Tsiolkovskiy': 'On the far side, which is never seen from Earth. Its dark floor was in the first pictures of it, in 1959.',
    'Shackleton': "The moon's south pole lies on its rim. The sun never reaches its floor, where there may be ice.",
    'Giordano Bruno': 'Just beyond the edge, on the far side. It is one of the youngest craters of its size.',
    'Aitken': 'At the northern edge of the South Pole-Aitken basin, which is named after it: about 2,500 km across.',
    'Montes Apenninus': 'The rim of the Sea of Rains. Its peaks stand some 5 km above the plain. Apollo 15 landed at its foot.',
    'Vallis Alpes': 'A straight valley through the mountains, about 166 km long.',
    'Rupes Recta': 'The Straight Wall: a slope more than 100 km long that throws a thin black shadow after sunrise.',
    'Mons Piton': 'A lone mountain that stands out of the lava plain.',
    'Vallis Schröteri': 'The largest winding valley on the moon, cut by flowing lava.',
}
LANDINGS = [
    ('Apollo 11', 0.674, 23.473, 'July 1969. The first people on the moon: Neil Armstrong and Buzz Aldrin walked here for about two and a half hours.'),
    ('Apollo 12', -3.012, -23.422, 'November 1969. It came down within walking distance of Surveyor 3, which had landed two years before.'),
    ('Apollo 14', -3.645, -17.471, 'February 1971. Alan Shepard hit two golf balls here.'),
    ('Apollo 15', 26.132, 3.634, 'July 1971. The first time people drove a car on the moon.'),
    ('Apollo 16', -8.973, 15.500, 'April 1972. The only landing with people in the highlands.'),
    ('Apollo 17', 20.191, 30.772, 'December 1972. The last time anyone stood on the moon.'),
    ('Luna 9', 7.08, -64.37, 'February 1966. The first soft landing, and the first pictures from the ground.'),
    ('Surveyor 1', -2.47, -43.34, 'June 1966. The first American soft landing.'),
    ('Lunokhod 1', 38.24, -35.00, 'November 1970. The first rover: driven from the Earth for some ten months.'),
    ('Lunokhod 2', 25.85, 30.45, 'January 1973. This rover drove about 39 km.'),
    ("Chang'e 3", 44.12, -19.51, "December 2013. China's first landing, with the rover Yutu."),
    ("Chang'e 4", -45.46, 177.60, 'January 2019. The first landing on the far side.'),
    ("Chang'e 5", 43.06, -51.92, 'December 2020. It brought 1.7 kg of the moon back to Earth.'),
    ("Chang'e 6", -41.64, -153.99, 'June 2024. It brought back the first soil from the far side.'),
    ('Chandrayaan-3', -69.37, 32.32, "August 2023. India's first landing, nearer to the south pole than anyone before."),
    ('SLIM', -13.32, 25.25, "January 2024. Japan's first landing, within about 55 m of its mark. It came to rest on its nose."),
    ('Blue Ghost 1', 18.56, 61.81, 'March 2025. A company landed here, and it worked for a whole lunar day.'),
]
KINDS = {'Mare': 'S', 'Oceanus': 'S', 'Sinus': 'S', 'Lacus': 'S', 'Palus': 'S', 'Crater': 'C', 'Mons': 'M', 'Montes': 'M', 'Vallis': 'M', 'Rupes': 'M'}

def places(kmz):
    z = zipfile.ZipFile(kmz); text = z.read(next(n for n in z.namelist() if n.endswith('.kml'))).decode('utf8'); rows = []; got = set()
    for p in text.split('<Placemark')[1:]:
        f = dict(re.findall(r'<SimpleData name="(\w+)">([^<]*)<', p)); name = unescape(re.search(r'<name>([^<]*)<', p)[1]); first = f.get('type', '').split(',')[0]
        kind = KINDS.get(first)
        if not kind or 'Adopted' not in f.get('approval', ''): continue
        km = float(f['diameter']); fact = FACTS.get(name, '')
        if kind == 'C' and km < 55 and not fact: continue
        if kind != 'C' and km < 60 and not fact and name not in SEAS: continue
        lon, lat = map(float, re.search(r'<coordinates>([^<]*)<', p)[1].split(',')[:2])
        who = re.sub(r'\s+', ' ', unescape(unescape(f.get('origin', '')))).strip().rstrip('.')
        if kind != 'C': who = ''
        elif len(who) > 110: who = who[:110].rsplit(',', 1)[0].rsplit(';', 1)[0]
        rows.append((kind, name, SEAS.get(name, ''), lat, lon, round(km), fact, who)); got.add(name)
    missing = (set(FACTS) | set(SEAS)) - got
    if missing: sys.exit(f'not in the list of names: {sorted(missing)}')
    rows += [('L', n, '', la, lo, 0, t, '') for n, la, lo, t in LANDINGS]
    # What has something to tell comes first, then by size: the order labels are given room in.
    rows.sort(key=lambda r: (r[6] == '', -r[5]))
    return rows

def main(colour, heights, names):
    OUT.mkdir(parents=True, exist_ok=True)
    rows = places(names)
    (OUT / 'places.tsv').write_text(''.join('\t'.join([k, n, e, f'{la:.2f}', f'{lo:.2f}', str(d), t, w]) + '\n' for k, n, e, la, lo, d, t, w in rows), 'utf8')
    im = Image.open(colour).convert('RGB'); w, h = im.size
    d = np.asarray(Image.open(heights), np.float32) * 0.5          # metres, 16 to a degree
    step = 1737400 * np.pi / 180 / 16; lat = np.radians(90 - (np.arange(d.shape[0]) + 0.5) / 16)[:, None]
    dx = (np.roll(d, -1, 1) - np.roll(d, 1, 1)) / (2 * step * np.maximum(np.cos(lat), 0.15)); dy = np.gradient(d, step, axis=0)
    dark = 1 - 0.42 * np.clip(np.hypot(dx, dy) / 0.55, 0, 1)
    k = np.asarray(Image.fromarray((dark * 255).astype(np.uint8)).resize((w, h), Image.BICUBIC), np.float32) / 255
    a = np.asarray(im, np.float32); top = np.percentile(a.mean(2)[::8, ::8], 99.5); a = 255 * np.clip(a / top * 0.94, 0, 1) ** 1.3 * k[..., None]
    out = Image.fromarray(np.clip(a, 0, 255).astype(np.uint8))
    out.resize((3072, 1536), Image.LANCZOS).save(OUT / 'all.webp', quality=82, method=6)
    for j in range(2):
        for i in range(4): out.crop((i * 2048, j * 2048, (i + 1) * 2048, (j + 1) * 2048)).save(OUT / f'{j * 4 + i}.webp', quality=74, method=6)
    print(len(rows), 'places;', ', '.join(f'{p.name} {p.stat().st_size // 1024} kB' for p in sorted(OUT.iterdir())))
    return out

if __name__ == '__main__': main(*sys.argv[1:4])
