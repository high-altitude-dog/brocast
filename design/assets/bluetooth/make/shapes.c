// Twelve made-up devices as distance fields. Usage: ./shapes <shape 0-11> <frame> <frames> <size> <out>
#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
typedef struct { float x, y, z; } V; typedef struct { float d; int id; } H;
static inline V v(float x, float y, float z) { V a = {x, y, z}; return a; }
static inline V sub(V a, V b) { return v(a.x - b.x, a.y - b.y, a.z - b.z); }
static inline V add(V a, V b) { return v(a.x + b.x, a.y + b.y, a.z + b.z); }
static inline V mul(V a, float s) { return v(a.x * s, a.y * s, a.z * s); }
static inline float dot(V a, V b) { return a.x * b.x + a.y * b.y + a.z * b.z; }
static inline float len(V a) { return sqrtf(dot(a, a)); }
static inline V norm(V a) { return mul(a, 1.f / (len(a) + 1e-9f)); }
static inline float mx(float a, float b) { return a > b ? a : b; }
static inline float mn(float a, float b) { return a < b ? a : b; }
static inline float cl(float x, float a, float b) { return x < a ? a : x > b ? b : x; }
static inline float smn(float a, float b, float k) { float h = mx(k - fabsf(a - b), 0) / k; return mn(a, b) - h * h * k * .25f; }
static inline float hyp(float a, float b) { return sqrtf(a * a + b * b); }
static inline V rx(V p, float a) { float c = cosf(a), s = sinf(a); return v(p.x, c * p.y - s * p.z, s * p.y + c * p.z); }
static inline V ry(V p, float a) { float c = cosf(a), s = sinf(a); return v(c * p.x + s * p.z, p.y, -s * p.x + c * p.z); }
static inline V rz(V p, float a) { float c = cosf(a), s = sinf(a); return v(c * p.x - s * p.y, s * p.x + c * p.y, p.z); }
static float box(V p, V b, float r) { V q = v(fabsf(p.x) - b.x + r, fabsf(p.y) - b.y + r, fabsf(p.z) - b.z + r); return len(v(mx(q.x, 0), mx(q.y, 0), mx(q.z, 0))) + mn(mx(q.x, mx(q.y, q.z)), 0) - r; }
static float cylx(V p, float R, float h, float r) { float a = hyp(p.y, p.z) - R + r, b = fabsf(p.x) - h + r; return mn(mx(a, b), 0) + hyp(mx(a, 0), mx(b, 0)) - r; }
static float cyly(V p, float R, float h, float r) { return cylx(v(p.y, p.x, p.z), R, h, r); }
static float cylz(V p, float R, float h, float r) { return cylx(v(p.z, p.x, p.y), R, h, r); }
static float ell(V p, V r) { float k0 = len(v(p.x / r.x, p.y / r.y, p.z / r.z)), k1 = len(v(p.x / (r.x * r.x), p.y / (r.y * r.y), p.z / (r.z * r.z))); return k0 * (k0 - 1) / (k1 + 1e-6f); }
static float cap(V p, V a, V b, float r) { V pa = sub(p, a), ba = sub(b, a); float h = cl(dot(pa, ba) / dot(ba, ba), 0, 1); return len(sub(pa, mul(ba, h))) - r; }
static float cone(V p, V a, V b, float r1, float r2) { V pa = sub(p, a), ba = sub(b, a); float h = cl(dot(pa, ba) / dot(ba, ba), 0, 1); return (len(sub(pa, mul(ba, h))) - (r1 + (r2 - r1) * h)) * .9f; }
static float torz(V p, float R, float r) { return hyp(hyp(p.x, p.y) - R, p.z) - r; }
static inline void put(H *h, float d, int id) { if (d < h->d) { h->d = d; h->id = id; } }
// ear tip: soft cone at the end of a short nozzle, along direction n from o
static void tip(H *h, V p, V o, V n, float s, int id) {
  V q = sub(p, o); float t = dot(q, n); V c = sub(q, mul(n, t)); float r = len(c);
  float dn = mx(r - .055f * s, fabsf(t - .05f * s) - .06f * s); put(h, dn * .9f, id);
  float u = cl((t - .07f * s) / (.13f * s), 0, 1), R = (.125f - .055f * u * u) * s; float dt = mx(r - R, fabsf(t - .14f * s) - .07f * s); put(h, smn(dt, dt, .01f) * .75f - .01f * s, id + 1);
}
static float band(V p, float ax, float ay, float w, float t, float ylo) {   // flat strap bent over the head, in the xy plane
  float k = hyp(p.x / ax, p.y / ay), g = hyp(p.x / (ax * ax), p.y / (ay * ay)); float d = k * (k - 1) / (g + 1e-6f);
  float a = fabsf(d) - t, b = fabsf(p.z) - w; float s = mn(mx(a, b), 0) + hyp(mx(a, 0), mx(b, 0)) - .012f; return mx(s, ylo - p.y);
}
static float bez(V p, V a, V b, V c, float r) { float d = 1e9f; V q = a; for (int i = 1; i <= 14; i++) { float t = i / 14.f; V n = add(add(mul(a, (1 - t) * (1 - t)), mul(b, 2 * t * (1 - t))), mul(c, t * t)); d = mn(d, cap(p, q, n, r)); q = n; } return d; }

static H map(V p, int s) {
  H h = {1e9f, 0}; V m = v(fabsf(p.x), p.y, p.z);
  switch (s) {
  case 0: {   // over the ear
    V q = rz(sub(m, v(.60f, -.30f, 0)), -.10f); V o = v(q.x, q.y * .84f, q.z);
    put(&h, cylx(sub(o, v(.075f, 0, 0)), .345f, .085f, .075f) * .86f, 1);
    put(&h, cylx(sub(o, v(-.085f, 0, 0)), .335f, .075f, .07f) * .86f, 2);
    put(&h, cylx(sub(o, v(.152f, 0, 0)), .215f, .018f, .012f) * .86f, 3);
    put(&h, band(sub(p, v(0, -.05f, 0)), .655f, .82f, .05f, .012f, -.02f), 4);
    put(&h, band(sub(p, v(0, -.06f, 0)), .625f, .79f, .105f, .035f, .50f), 5);
    put(&h, box(rz(sub(m, v(.668f, .02f, 0)), .04f), v(.03f, .15f, .06f), .025f), 6);
    break; }
  case 1: {   // on the ear
    V q = rz(sub(m, v(.56f, -.40f, 0)), -.12f);
    put(&h, cylx(sub(q, v(.05f, 0, 0)), .25f, .045f, .035f), 1);
    put(&h, cylx(sub(q, v(-.055f, 0, 0)), .255f, .06f, .055f), 2);
    put(&h, cylx(sub(q, v(.10f, 0, 0)), .10f, .014f, .01f), 3);
    put(&h, cap(m, v(.68f, -.38f, 0), v(.655f, .02f, 0), .024f), 4);
    put(&h, band(sub(p, v(0, -.04f, 0)), .65f, .80f, .012f, .010f, .02f), 5);
    put(&h, band(sub(p, v(0, -.045f, 0)), .635f, .785f, .06f, .022f, .56f), 6);
    put(&h, len(sub(m, v(.672f, -.36f, 0))) - .05f, 7);
    break; }
  case 2: {   // buds with stems
    V q = rz(sub(m, v(.45f, .16f, 0)), .13f); q = ry(q, .35f);
    float head = ell(sub(q, v(0, .16f, 0)), v(.205f, .215f, .19f)); V st = sub(q, v(.055f, -.30f, .0f)); float stem = box(v(st.x, st.y, st.z), v(.060f, .40f, .088f), .055f);
    put(&h, smn(head, stem, .13f) * .9f, 1); put(&h, box(sub(q, v(.112f, -.26f, 0)), v(.010f, .19f, .045f), .008f), 2);
    tip(&h, q, v(-.155f, .22f, .03f), norm(v(-.90f, .20f, .28f)), 1.05f, 3); break; }
  case 3: {   // round buds
    V q = rz(sub(m, v(.56f, 0, 0)), .22f); q = ry(q, .30f);
    float b = ell(q, v(.235f, .335f, .285f)); put(&h, b * .9f, 1); V f = sub(q, v(.165f, .03f, .0f)); put(&h, cylx(f, .19f, .075f, .03f), 2);
    put(&h, ell(sub(q, v(-.10f, -.10f, .06f)), v(.18f, .17f, .16f)) * .9f, 3); tip(&h, q, v(-.23f, -.12f, .10f), norm(v(-.92f, -.12f, .36f)), 1.15f, 4); break; }
  case 4: {   // buds with a hook
    V q = rz(sub(m, v(.47f, -.10f, 0)), -.08f); q = ry(q, .25f);
    put(&h, box(sub(q, v(.02f, -.14f, 0)), v(.105f, .15f, .25f), .10f), 1); put(&h, box(sub(q, v(.118f, -.14f, 0)), v(.014f, .08f, .15f), .012f), 2);
    V k = sub(q, v(.02f, .22f, -.06f)); V kk = v(k.z, k.y, k.x); float a = atan2f(kk.y, kk.x); float t = torz(kk, .30f, .036f); float cut = (a > -2.2f && a < -.55f) ? 1.f : -1.f;
    if (cut < 0) put(&h, t, 3); else { put(&h, len(sub(kk, v(.30f * cosf(-.55f), .30f * sinf(-.55f), 0))) - .036f, 3); put(&h, len(sub(kk, v(.30f * cosf(-2.2f), .30f * sinf(-2.2f), 0))) - .050f, 3); }
    tip(&h, q, v(-.075f, -.10f, .10f), norm(v(-.94f, .05f, .30f)), 1.05f, 4); break; }
  case 5: {   // open ear, band behind the neck
    V q = rx(sub(p, v(0, -.02f, -.05f)), .18f); V qm = v(fabsf(q.x), q.y, q.z);
    float zz = q.z; float arc = hyp(hyp(q.x / 1.0f, (zz + .02f) * .92f) - .64f, q.y - .02f) - .026f; if (zz < .10f) put(&h, arc * .92f, 1);
    put(&h, bez(qm, v(.632f, .02f, .10f), v(.64f, .03f, .28f), v(.625f, .20f, .40f), .027f), 1);
    put(&h, bez(qm, v(.625f, .20f, .40f), v(.605f, .36f, .56f), v(.575f, .10f, .66f), .027f), 1);
    put(&h, box(ry(sub(qm, v(.545f, -.01f, .67f)), -.25f), v(.055f, .125f, .085f), .05f), 2); put(&h, box(ry(sub(qm, v(.492f, -.01f, .665f)), -.25f), v(.016f, .08f, .055f), .014f), 3);
    put(&h, box(rx(sub(qm, v(.636f, -.03f, .14f)), .1f), v(.036f, .075f, .15f), .034f), 4); break; }
  case 6: {   // neckband with small buds
    V q = rx(sub(p, v(0, .26f, .0f)), -.42f); V qm = v(fabsf(q.x), q.y, q.z);
    float r = hyp(hyp(q.x, (q.z + .05f) * .95f) - .60f, q.y * .62f) - .034f; if (q.z < .12f) put(&h, r * .62f, 1);
    put(&h, bez(qm, v(.585f, 0, .10f), v(.60f, 0, .34f), v(.50f, 0, .58f), .046f), 2); put(&h, cap(qm, v(.545f, .0f, .46f), v(.47f, .0f, .64f), .058f), 3);
    V a = v(.468f, -.03f, .575f);
    put(&h, bez(m, a, v(.40f, -.62f, .62f), v(.115f, -.60f, .50f), .015f), 4);
    V b = rz(sub(m, v(.105f, -.60f, .50f)), .0f); put(&h, cylx(b, .085f, .055f, .03f), 5); tip(&h, m, v(.14f, -.575f, .52f), norm(v(.62f, .42f, .60f)), .66f, 6); break; }
  case 7: {   // speaker lying down
    put(&h, cylx(p, .335f, .66f, .06f), 1 + 16); put(&h, cylx(v(m.x - .665f, m.y, m.z), .275f, .028f, .02f), 2); put(&h, cylx(v(m.x - .69f, m.y, m.z), .13f, .022f, .015f), 3);
    put(&h, box(sub(p, v(0, .318f, 0)), v(.40f, .034f, .062f), .03f), 4); put(&h, box(sub(m, v(.36f, -.335f, 0)), v(.13f, .035f, .16f), .02f), 5);
    for (int i = -1; i <= 1; i++) put(&h, cyly(sub(p, v(i * .17f, .355f, 0)), .034f, .012f, .006f), 6); break; }
  case 8: {   // speaker standing up
    put(&h, cyly(sub(p, v(0, -.02f, 0)), .36f, .60f, .07f), 1 + 16); put(&h, cyly(sub(p, v(0, .585f, 0)), .275f, .030f, .02f), 2); put(&h, cyly(sub(p, v(0, .615f, 0)), .085f, .018f, .012f), 3);
    put(&h, cyly(sub(p, v(0, -.60f, 0)), .335f, .055f, .02f), 4); put(&h, box(ry(sub(p, v(0, -.02f, .355f)), 0), v(.055f, .30f, .022f), .02f), 5);
    V l = sub(p, v(0, .47f, -.37f)); put(&h, hyp(hyp(l.y, l.z) - .085f, l.x) - .02f, 6); break; }
  case 9: {   // small box
    put(&h, box(p, v(.70f, .37f, .27f), .09f), 1); put(&h, box(sub(p, v(0, -.02f, .262f)), v(.62f, .285f, .022f), .02f), 2 + 16);
    put(&h, cyly(sub(p, v(.42f, .385f, .02f)), .085f, .042f, .015f), 3); put(&h, cyly(sub(p, v(.18f, .38f, .02f)), .052f, .03f, .012f), 4); put(&h, box(sub(p, v(.52f, -.22f, .288f)), v(.055f, .014f, .008f), .006f), 5);
    float a = band(v(p.x + .20f, p.y - .33f, p.z), .36f, .24f, .05f, .012f, .03f); put(&h, a, 6); break; }
  case 10: {  // round, with a loop
    V q = rx(p, -.16f); put(&h, cylz(sub(q, v(0, -.10f, 0)), .53f, .16f, .12f), 1); put(&h, cylz(sub(q, v(0, -.10f, .135f)), .43f, .040f, .03f), 2 + 16); put(&h, cylz(sub(q, v(0, -.10f, .175f)), .10f, .014f, .01f), 3);
    V l = sub(q, v(0, .47f, -.02f)); float t = hyp(hyp(l.x * .8f, l.y) - .165f, l.z) - .028f; put(&h, t * .85f, 4); put(&h, box(sub(q, v(0, .43f, -.02f)), v(.10f, .05f, .07f), .03f), 5); break; }
  case 12: case 13: case 14: {  // how to hold it: 12 a cup, 13 a bud, 14 a speaker
    V w = p; if (s != 14) w = rz(w, .30f); V q = s == 14 ? v(p.x, p.z - .62f, -(p.y + .52f)) : sub(w, v(0, .30f, 0));   // the phone's own axes: x wide, y long, z thick
    if (s == 14) q = v(p.x + .02f, -(p.z - .66f), p.y + .545f);
    put(&h, box(q, v(.30f, .60f, .042f), .038f), 1); put(&h, box(sub(q, v(0, 0, .040f)), v(.272f, .572f, .006f), .004f), 2);
    if (s != 14) { put(&h, box(sub(q, v(0, -.600f, 0)), v(.050f, .006f, .016f), .005f), 3); for (int i = 0; i < 3; i++) put(&h, len(sub(q, v(.13f + .045f * i, -.600f, 0))) - .013f, 4); }
    if (s == 12) { V c = sub(w, v(.0f, -.395f, .0f)); put(&h, cyly(c, .285f, .085f, .075f), 5); put(&h, cyly(sub(c, v(0, -.165f, 0)), .295f, .10f, .085f), 6); put(&h, cyly(sub(c, v(0, -.265f, 0)), .17f, .016f, .012f), 7);
      put(&h, bez(w, v(.285f, -.56f, 0), v(.56f, -.62f, -.02f), v(.80f, -.28f, -.10f), .034f), 8); }
    if (s == 13) { V c = sub(w, v(-.02f, -.47f, .0f)); put(&h, smn(ell(sub(c, v(0, -.06f, 0)), v(.165f, .135f, .15f)), cap(c, v(.06f, -.08f, 0), v(.36f, -.34f, 0), .062f), .09f) * .9f, 5); tip(&h, w, v(-.02f, -.45f, 0), v(0, 1, 0), .80f, 6); }
    if (s == 14) { V c = sub(p, v(0, -.10f, -.32f)); put(&h, box(c, v(.74f, .47f, .24f), .09f), 5); put(&h, box(sub(c, v(0, -.02f, .232f)), v(.66f, .375f, .022f), .02f), 6 + 16); put(&h, cyly(sub(c, v(.42f, .485f, .02f)), .085f, .042f, .015f), 7); put(&h, cyly(sub(c, v(.18f, .48f, .02f)), .052f, .03f, .012f), 8); }
    break; }
  case 15: case 16: {  // 15 a small car, 16 a pickup. +x is the front
    int T = s == 16; float hl = T ? 1.06f : .97f, hw = T ? .40f : .385f, wx = T ? .66f : .60f, wr = T ? .205f : .180f, wy = T ? -.285f : -.265f, za = fabsf(p.z);
    // lower body: narrower towards the nose and the roof line, bonnet slopes a little
    float nose = cl((p.x - .30f) / .75f, 0, 1), tail = cl((-p.x - .45f) / .6f, 0, 1), top = (T ? .115f : .085f) - (T ? .025f : .075f) * nose * nose - (T ? 0 : .02f) * tail;
    V b = v(p.x, p.y, p.z * (1 + .10f * nose * nose + (T ? 0 : .05f) * tail)); float yc = (top - .27f) * .5f, yh = (top + .27f) * .5f;
    float body = box(sub(b, v(0, yc, 0)), v(hl, yh, hw), T ? .075f : .11f) * .86f;
    float arch = hyp(fabsf(p.x) - wx, p.y - wy) - wr - .038f; body = mx(body, -arch);
    if (T) body = mx(body, -box(sub(p, v(-.60f, .16f, 0)), v(.415f, .19f, .325f), .02f));      // the bed
    put(&h, body, 1);
    // cabin: leans in at the front, the back and the sides
    float cx = T ? .10f : -.10f, ch = T ? .245f : .225f, cy = T ? .10f : .06f, q = cl((p.y - cy) / ch, 0, 1.2f);
    float fr = T ? .36f - .20f * q : .47f - .34f * q, bk = T ? -.36f + .05f * q : -.62f + .20f * q; float mid = (fr + bk) * .5f, hx = (fr - bk) * .5f, hz = (T ? .365f : .35f) - .075f * q; float ycc = cy + ch * .42f;
    V k = v(p.x - cx - mid, p.y - ycc, p.z); float cab = box(k, v(hx, ch * .58f, hz), T ? .065f : .085f) * .80f; put(&h, cab, 2);
    float wy0 = T ? .165f : .115f, wy1 = cy + ch - (T ? .050f : .045f), wv = mx(wy0 - p.y, p.y - wy1);   // the band of the windows
    float X = p.x - cx, pil = T ? .02f : -.05f;
    float side = mx(mx(cab - .006f, wv), mx(hz - .055f - za, mx(X - (fr - .075f), (bk + .070f) - X))); side = mx(side, .018f - fabsf(X - pil)); put(&h, side, 3);
    float scr = mx(mx(cab - .006f, wv), mx(za - (hz - .055f), fr - .075f - X)); put(&h, scr, 4); float rear = mx(mx(cab - .006f, wv), mx(za - (hz - .065f), X - (bk + .06f))); put(&h, rear, 5);
    // doors, handles, mirrors, lights, bumpers
    float dx0 = cx + (T ? -.33f : -.40f), dx1 = cx + (T ? .33f : .36f), dy = mx(-.205f - p.y, p.y - (top - .012f)); float dm = cx + pil;
    float door = mx(mx(body - .004f, dy), mx(p.x - dx1, dx0 - p.x)); door = mx(door, mx(hw * .55f - za, .006f - fabsf(p.x - dm))); put(&h, door, 6);
    V m2 = v(p.x, p.y, za);
    put(&h, box(sub(m2, v(dm + .085f, .030f, hw + .002f)), v(.038f, .010f, .012f), .008f), 7); put(&h, box(sub(m2, v(dx0 + .075f, .030f, hw - .001f)), v(.038f, .010f, .012f), .008f), 7);
    put(&h, ell(sub(m2, v(cx + fr - .045f + (T ? .02f : -.01f), T ? .185f : .135f, hw + .045f)), v(.040f, .040f, .058f)) * .8f, 8);
    put(&h, box(sub(m2, v(hl - (T ? .030f : .075f), T ? -.005f : -.035f, T ? .295f : .235f)), T ? v(.050f, .050f, .085f) : v(.075f, .034f, .085f), .025f), 9);
    put(&h, box(sub(m2, v(-hl + .030f, T ? .010f : .005f, T ? .345f : .285f)), T ? v(.040f, .080f, .040f) : v(.050f, .040f, .070f), .02f), 10);
    put(&h, box(sub(p, v(hl - .015f, -.175f, 0)), v(.050f, .046f, hw * .86f), .035f), 11); put(&h, box(sub(p, v(-hl + .010f, -.175f, 0)), v(.050f, .046f, hw * .90f), .035f), 11);
    if (T) { put(&h, box(sub(p, v(hl - .004f, .000f, 0)), v(.018f, .042f, .185f), .012f), 12); put(&h, mx(mx(body - .004f, mx(p.x + hl - .10f, za - .29f)), mx(-.115f - p.y, p.y - .08f)), 13); }
    else put(&h, box(sub(p, v(hl - .02f, -.095f, 0)), v(.030f, .018f, .150f), .012f), 12);
    // wheels: tyre, rim, hub
    V w = v(fabsf(p.x) - wx, p.y - wy, za - (hw - .062f)); put(&h, cylz(w, wr, .066f, .028f), 14 + 16); put(&h, cylz(sub(w, v(0, 0, .058f)), wr * .66f, .014f, .008f), 15); put(&h, cylz(sub(w, v(0, 0, .072f)), wr * .20f, .010f, .006f), 33);
    float ph = atan2f(w.y, w.x), rr = hyp(w.x, w.y); float sp5 = fabsf(fmodf(ph + 6.2831853f, 6.2831853f / 5) - 6.2831853f / 10) * rr; if (w.z > 0) put(&h, mx(mx(sp5 - .022f, fabsf(rr - wr * .40f) - wr * .19f), fabsf(w.z - .070f) - .007f), 34);
    break; }
  default: {  // big one with a handle
    put(&h, box(sub(p, v(0, -.08f, 0)), v(.45f, .68f, .33f), .08f), 1); put(&h, box(sub(p, v(0, -.08f, .325f)), v(.385f, .61f, .016f), .014f), 2);
    for (int i = 0; i < 2; i++) { V c = sub(p, v(0, i ? -.38f : .16f, .335f)); float r = i ? .255f : .225f; float a = hyp(hyp(c.x, c.y) - r, c.z) - .026f; put(&h, a, 3); float R = hyp(c.x, c.y); float cn = mx(fabsf(c.z + .05f * (1 - R / r) - .0f) - .012f, R - r); put(&h, cn * .8f, 4 + 16); put(&h, ell(sub(c, v(0, 0, -.02f)), v(.085f, .085f, .045f)) * .9f, 5); }
    put(&h, cylz(sub(p, v(0, .47f, .335f)), .062f, .016f, .01f), 6);
    put(&h, cap(m, v(.30f, .58f, 0), v(.30f, .755f, 0), .034f), 7); put(&h, cap(p, v(-.30f, .755f, 0), v(.30f, .755f, 0), .045f), 8); break; }
  }
  return h;
}
int main(int c, char **a) {
  int s = atoi(a[1]), f0 = atoi(a[2]), F = atoi(a[3]), N = atoi(a[4]); FILE *o = fopen(a[5], "wb"); int step = c > 6 ? atoi(a[6]) : 1; float scv = atof(a[7]), cyv = atof(a[8]);
  static const float EL[17] = {.22f, .22f, .20f, .22f, .22f, .42f, .40f, .30f, .32f, .30f, .20f, .26f, .10f, .10f, .42f, .24f, .24f};
  float *buf = malloc(sizeof(float) * 6 * N * N);
  for (int f = f0; f < F; f += step) {
    float th = 6.2831853f * f / F; memset(buf, 0, sizeof(float) * 6 * N * N); float el = EL[s], D = 5.2f;
    for (int y = 0; y < N; y++) for (int x = 0; x < N; x++) {
      float u = (2.f * (x + .5f) / N - 1) * scv, w = -(2.f * (y + .5f) / N - 1) * scv + 0;
      V ro = v(0, 0, D), rd = norm(v(u, w, -D)); ro = rx(ro, -el); rd = rx(rd, -el); ro = ry(ro, th); rd = ry(rd, th); ro.y += cyv;
      V cc = v(0, cyv, 0); V oc = sub(ro, cc); float b = dot(oc, rd), q = b * b - dot(oc, oc) + 1.9f; float *px = buf + 6 * (y * N + x); if (q < 0) continue;
      float t = -b - sqrtf(q), te = -b + sqrtf(q); int hit = 0; H h; for (int i = 0; i < 160 && t < te; i++) { h = map(add(ro, mul(rd, t)), s); if (h.d < .0007f) { hit = 1; break; } t += h.d * .92f; }
      if (!hit) continue; V p = add(ro, mul(rd, t)); float e = .0015f; V n = norm(v(map(v(p.x + e, p.y, p.z), s).d - map(v(p.x - e, p.y, p.z), s).d, map(v(p.x, p.y + e, p.z), s).d - map(v(p.x, p.y - e, p.z), s).d, map(v(p.x, p.y, p.z + e), s).d - map(v(p.x, p.y, p.z - e), s).d));
      n = rx(ry(n, -th), el); px[0] = h.id; px[1] = t; px[2] = n.x; px[3] = n.y; px[4] = n.z; px[5] = p.y;
    }
    fwrite(buf, sizeof(float), 6 * N * N, o);
  }
  fclose(o); return 0;
}
