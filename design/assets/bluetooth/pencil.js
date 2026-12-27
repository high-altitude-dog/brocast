// Brocast pencil drawings (hand-off 98): reader for .bpd files and the drawing rule. Reference for the Kotlin version.
// A file: "BPD1", u16 frames, u16 grid (4096); u32 offsets[frames + 1]; then strokes: u8 kind << 6 | pressure (0-63), u8 points, u16 x, u16 y, then i8 dx/2, i8 dy/2 per further point.
function readBpd(buf) {
  const d = new DataView(buf), F = d.getUint16(4, true), G = d.getUint16(6, true) - 1, at = (f) => d.getUint32(8 + 4 * f, true);
  return { frames: F, strokes(f) {
    const out = []; let i = at(f); const end = at(f + 1);
    while (i < end) { const k = d.getUint8(i), n = d.getUint8(i + 1); let x = d.getUint16(i + 2, true), y = d.getUint16(i + 4, true); i += 6; const q = [[x / G, y / G]]; for (let j = 1; j < n; j++) { x += 2 * d.getInt8(i); y += 2 * d.getInt8(i + 1); i += 2; q.push([x / G, y / G]); } out.push({ kind: k >> 6, p: (k & 63) / 63, q }); }
    return out;
  } };
}
// points about 1/60 of the drawing apart, along a Catmull-Rom curve
function along(q, S) {
  q = q.map(([x, y]) => [x * S, y * S]); const st = S / 60, D = (a, b) => Math.hypot(a[0] - b[0], a[1] - b[1]);
  if (q.length === 2) { const n = Math.max(1, Math.floor(D(q[0], q[1]) / st)); return Array.from({ length: n + 1 }, (_, i) => [q[0][0] + (q[1][0] - q[0][0]) * i / n, q[0][1] + (q[1][1] - q[0][1]) * i / n]); }
  const e = q.length - 1, shut = D(q[0], q[e]) < 0.5, P = [shut ? q[e - 1] : [2 * q[0][0] - q[1][0], 2 * q[0][1] - q[1][1]], ...q, shut ? q[1] : [2 * q[e][0] - q[e - 1][0], 2 * q[e][1] - q[e - 1][1]]], o = [q[0]];
  for (let i = 1; i < P.length - 2; i++) { const [a, b, c, d] = [P[i - 1], P[i], P[i + 1], P[i + 2]], n = Math.max(1, Math.floor(D(b, c) / st)); for (let j = 1; j <= n; j++) { const t = j / n, f = (k) => 0.5 * (2 * b[k] + (c[k] - a[k]) * t + (2 * a[k] - 5 * b[k] + 4 * c[k] - d[k]) * t * t + (3 * b[k] - a[k] - 3 * c[k] + d[k]) * t * t * t); o.push([f(0), f(1)]); } }
  return o;
}
// Pass more = true to draw a second object, in its own colour, on top of the first.
// a line whose weight breathes and lightens at both ends; outlines get a second, looser line
function pencil(g, strokes, S, col, more) {
  const u = S / 300, W = [2.1, 1.62, 1.26, 1.26]; if (!more) g.clearRect(0, 0, S, S); g.strokeStyle = col; g.lineCap = 'round';
  strokes.forEach((s, n) => {
    let r = (n * 7919 + s.kind * 104729 + 12345) >>> 0; const rnd = () => (r = (Math.imul(r, 1664525) + 1013904223) >>> 0) / 4294967296; const q = along(s.q, S), m = q.length, L = [0]; for (let i = 1; i < m; i++) L.push(L[i - 1] + Math.hypot(q[i][0] - q[i - 1][0], q[i][1] - q[i - 1][1]));
    const T = L[m - 1], shut = m > 3 && Math.hypot(q[0][0] - q[m - 1][0], q[0][1] - q[m - 1][1]) < 0.5;
    for (let j = 0; j < (s.kind ? 1 : 2); j++) {
      const ph = rnd() * 6.28, off = (0.8 + 0.7 * rnd()) * u * j, a = rnd() * 6.28, ox = Math.cos(a) * off, oy = Math.sin(a) * off;
      for (let i = 0; i < m - 1; i++) {
        const l = (L[i] + L[i + 1]) / 2, e = shut ? 1 : Math.min(1, (Math.min(l, T - l) + 2 * u) / ((s.kind < 2 ? 14 : 8) * u)); let b = 0.82 + 0.18 * Math.sin(l / (23 * u) + ph) * Math.cos(l / (9.7 * u) + ph); if (j) b *= Math.max(0, 0.5 + 0.5 * Math.sin(l / (31 * u) + ph * 2));
        g.globalAlpha = Math.min(1, s.p * (0.35 + 0.65 * e) * b * (j ? 0.38 : 1)); g.lineWidth = W[s.kind] * u * (0.55 + 0.45 * e) * b; g.beginPath(); g.moveTo(q[i][0] + ox, q[i][1] + oy); g.lineTo(q[i + 1][0] + ox, q[i + 1][1] + oy); g.stroke();
      }
    }
  });
  g.globalAlpha = 1; if (more) return; g.globalCompositeOperation = 'destination-in'; g.fillStyle = grain(g); g.fillRect(0, 0, S, S); g.globalCompositeOperation = 'source-over';
}
// paper: one 256 px tile of fine noise, alpha 0.6 to 1
function grain(g) {
  if (grain.t) return grain.t; const c = document.createElement('canvas'); c.width = c.height = 256; const x = c.getContext('2d'), im = x.createImageData(256, 256); let r = 99; const v = Array.from({ length: 65536 }, () => (r = (Math.imul(r, 1664525) + 1013904223) >>> 0) / 4294967296);
  for (let i = 0; i < 65536; i++) { const m = (v[i] * 2 + v[(i + 1) % 65536] + v[(i + 256) % 65536]) / 4; im.data[4 * i + 3] = 255 * Math.min(1, Math.max(0.5, 0.88 + 0.75 * (m - 0.5))); } x.putImageData(im, 0, 0); return grain.t = g.createPattern(c, 'repeat');
}
