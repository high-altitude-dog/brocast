// A station run from a phone (BL-025; docs/phone-station.md; design hand-offs 59, 60 and 72): the sets the listener picked put on the mesh, the running
// order published, and the station's record signed and renewed while the app is open.
//
// The phone goes on being a listener: its own key is what others connect to, and it holds and shares the sets as any listener does. The station's key
// only signs: the record (station-record.js) and the listing. So the station key is never on the network, one phone needs one connection to the mesh, and
// two phones that both have the key (co-hosts) can connect to each other.
//
// Forks. A set list is a Hypercore, and two devices that write to the same one break it for good. So no two ever do: each device writes a set list of its
// own, and the signed record says which one counts. The record with the higher number wins everywhere, and of two with the same number every phone picks the
// same (pointer.js newer). What is left to guard against is a co-host's order being lost under this phone's: a draft remembers which record it was made from,
// and isn't published over a newer one until the listener has looked at that (BEHIND, rebase()).
//
// A phone is the station only from its own Publish until a record signed elsewhere is newer: then it stands down, and goes on holding the sets.
// Bare-compatible. No timer runs before the station has been published.
import fs from '#fs'
import path from '#path'
import b4a from 'b4a'
import { OggWriter, blake2b, digest, serialOf } from './builder.js'
import { FORMAT, PACKETS } from './blocks.js'
import { opusBlocks } from './oggread.js'
import { publishOrder, running } from './schedule.js'
import { StationRecord } from './station-record.js'
import { CROPS, PHOTO_MAX, cleanPhoto, photoOf } from './photos.js'
import { openRecord, packRecord, newer } from './pointer.js'
import { directoryTopic } from './directory.js'
import { cleanFirefly, cleanListing, plain } from './listing.js'
import { nymOfKey, nymText } from './nym.js'
import { MAX_BLOCKS, MAX_SETS } from './safe.js'

export const BLOCK_S = 4 // as tools/station.js
const BATCH = 32 // blocks written at a time, about 2.5 MB
const DHT_MS = 10000
const LISTED_MS = 600000 // the DHT forgets an announce after 20 min
const TOLD_MS = 500
const PUBLISHED = 50 // remembered, for the station page
const TITLE_MAX = 200

const hexOf = (b) => b4a.toString(b, 'hex')
const breathe = () => new Promise((resolve) => setTimeout(resolve, 0)) // the engine has other work: music, neighbours
const no = (code, text) => { const e = new Error(text); e.code = code; return e }

export class Publisher {
  /**
   * keyPair: the station's. The secret stays with the app, which gives it at each start. dir: this station's own folder on this phone. host, the engine (host/worklet.js):
   *   mesh, store (the Corestore), music (the folder), me (this phone's key, hex), shares(): whether it passes sets on now
   *   now(): the time in ms, corrected by the app    room(bytes): whether that much more may be kept
   *   current(): { packed, rec, ed, edAt } the station's newest record here and the set list read by it (null each if there's none); null while the
   *     listener isn't tuned to this station
   *   peers(core): Hypercore's peers of one of its sets, by the core's key
   *   take(packed): the station's record from now on    told(status): something changed    log(text)
   */
  constructor ({ keyPair, dir, host }) {
    this.host = host
    this.keyPair = keyPair
    this.key = hexOf(keyPair.publicKey)
    fs.mkdirSync(dir, { recursive: true })
    this.file = path.join(dir, 'station.json')
    this.record = new StationRecord({ dir, keyPair, now: host.now, log: host.log })
    const s = this._read()
    this.about = s.about ?? { name: '', line: '', tags: [], color: null, firefly: null, country: null, listed: true, news: null }
    this.sets = (Array.isArray(s.sets) ? s.sets : []).map((x) => ({ ...x, state: x.state === 'ready' || x.state === 'failed' ? x.state : 'waiting', pct: x.state === 'ready' ? 100 : 0 }))
    this.order = Array.isArray(s.order) ? s.order : []
    this.photo = s.photo ?? null // the station's own picture, for the sets that have none: { tag, crops: { '1x1': { bytes, blake2b, core }, … } }
    this.base = Number.isSafeInteger(s.base) ? s.base : 0 // the number of the record the draft was made from
    this.published = Array.isArray(s.published) ? s.published : []
    this.leading = false
    this.busy = null // 'publishing' while it is
    this.closed = false
    this.catalog = host.store.get({ name: 'station/' + this.key + '/catalog' }) // from this phone's own store key: no other device can write to it
    this.ready = this.catalog.ready()
    this._work()
  }

  _read () { try { return JSON.parse(fs.readFileSync(this.file, 'utf8')) ?? {} } catch { return {} } }

  _save () {
    const v = { v: 1, about: this.about, sets: this.sets.map(({ pct, ...x }) => x), order: this.order, photo: this.photo, base: this.base, published: this.published.slice(-PUBLISHED) }
    fs.writeFileSync(this.file + '.tmp', JSON.stringify(v))
    fs.renameSync(this.file + '.tmp', this.file)
  }

  _tell () { this.teller ??= setTimeout(() => { this.teller = null; if (!this.closed) this.host.told(this.status()) }, TOLD_MS) }

  // The draft.

  /** The station's name and the rest of what the list of stations says. It goes out with the next edition. */
  setAbout (a) {
    const name = plain(a.name ?? this.about.name, 40)
    if (!name) throw no('NAME', 'a station needs a name')
    const next = { ...this.about, ...a, name }
    const l = cleanListing({ n: name, l: next.line, t: next.tags, c: next.color, cc: next.country })
    this.about = { name, line: l.l ?? '', tags: l.t ?? [], color: l.c ?? null, firefly: cleanFirefly(next.firefly), country: l.cc ?? null, listed: next.listed !== false, news: next.news ?? null }
    this._save()
    this._tell()
  }

  /**
   * A file to add: Ogg Opus, 20 ms packets, which the app has made if it was anything else. It's read once now and may be deleted when the set is ready
   * or has failed. Returns the number it goes by until its own id is known. ref: the app's own name for it, so that asking twice adds it once.
   */
  add ({ file, title = '', artist = '', color = null, ref = null }) {
    const had = ref == null ? null : this.sets.find((s) => s.ref === ref)
    if (had && had.state !== 'failed') return had.no
    if (had) this.remove(had.no) // another try: the file has been made again
    if (this.sets.length >= MAX_SETS) throw no('MANY', 'no more than ' + MAX_SETS + ' sets')
    const no_ = Math.max(0, ...this.sets.map((s) => s.no)) + 1
    this.sets.push({ no: no_, ref, id: null, file, title: plain(title, TITLE_MAX) || 'Untitled', artist: plain(artist, TITLE_MAX), color, state: 'waiting', pct: 0, why: null })
    this._save()
    this._tell()
    this._work()
    return no_
  }

  edit (n, { title, artist, color }) {
    const s = this._set(n)
    if (title != null) s.title = plain(title, TITLE_MAX) || s.title
    if (artist != null) s.artist = plain(artist, TITLE_MAX)
    if (color !== undefined) s.color = color
    this._save()
    this._tell()
  }

  /**
   * The picture of set [n], or the station's own (n 0), which stands in for sets that have none: files { '1x1', '9x16', '16x9' }, each a JPEG with nothing
   * in it but the picture, or null for none. They're read now and may be deleted after. tag: the app's own name for it, given back in the status.
   */
  async setPhoto (n, files, tag = null) {
    const s = n ? this._set(n) : this
    let photo = null
    if (files) {
      photo = { tag, crops: {} }
      for (const c of CROPS) {
        const b = fs.statSync(files[c]).size <= PHOTO_MAX ? fs.readFileSync(files[c]) : null
        if (!cleanPhoto(b)) throw no('PHOTO', 'not a picture that can go out')
        const hash = blake2b(b)
        const core = this.host.store.get({ name: 'photo/' + hash.slice(0, 32) }) // as tools/station.js: the same picture twice is one core
        await core.ready()
        if (core.length === 0) await core.append(b)
        photo.crops[c] = { bytes: b.length, blake2b: hash, core: hexOf(core.key) }
      }
    }
    if (s.gone) return
    s.photo = photo
    this._save()
    this._tell()
  }

  /**
   * The pictures of the sets [ids], as phones know them (LibraryStore.kt): each set has an artist, and each artist a photo in three crops. Here a set's artist
   * is its own picture and the name with it, so another picture is another file on the phones. What another phone published for its sets stays.
   */
  _pictures (ids, ed) {
    const lib = ed?.library ?? {}
    const artists = {}
    const sets = {}
    const photos = []
    const mine = new Map(this.sets.map((s) => [s.id, s]))
    const theirs = new Map()
    for (const p of Array.isArray(ed?.photos) ? ed.photos : []) { const a = photoOf(p?.f); if (a) theirs.set(a, [...(theirs.get(a) ?? []), p]) }
    for (const id of ids) {
      const s = mine.get(id)
      if (!s) {
        for (const a of Array.isArray(lib.set_artists?.[id]) ? lib.set_artists[id] : []) {
          if (!lib.artists?.[a]) continue
          if (!artists[a]) { artists[a] = lib.artists[a]; photos.push(...(theirs.get(a) ?? [])) }
          sets[id] = [...(sets[id] ?? []), a]
        }
        continue
      }
      const p = s.photo ?? this.photo
      if (!p) continue
      const a = 'p' + blake2b(b4a.from(CROPS.map((c) => p.crops[c].blake2b).join() + '|' + s.artist)).slice(0, 24)
      if (!artists[a]) {
        artists[a] = { name: s.artist, v: 1 }
        for (const c of CROPS) photos.push({ f: a + '-' + c + '-1.jpg', ...p.crops[c] })
      }
      sets[id] = [a]
    }
    return { artists, sets, photos }
  }

  /** Leaves set [n] out. If it was published its blocks stay, for those still fetching it. */
  remove (n) {
    const s = this._set(n)
    this.sets = this.sets.filter((x) => x !== s)
    this.order = this.order.filter((id) => id !== s.id)
    s.gone = true
    if (s.coreKey && !s.out) {
      this.host.store.get({ key: b4a.from(s.coreKey, 'hex') }).clear(0, s.blocks).catch(() => {})
      fs.rmSync(path.join(this.host.music, s.id + '.opus'), { force: true }) // this phone's own copy, made from the listener's file
    }
    this._save()
    this._tell()
  }

  /** The running order: ids of sets of this phone's, and of those already on the station. */
  setOrder (ids) {
    const all = this._items()
    this.order = [...new Set(ids)].filter((id) => all.has(id))
    this._save()
    this._tell()
  }

  _set (n) { const s = this.sets.find((x) => x.no === n); if (!s) throw no('NO_SET', 'no such set'); return s }

  // Getting sets ready, one at a time.

  _work () {
    if (this.working || this.closed) return
    this.working = this._loop().catch((e) => this.host.log('station: ' + (e?.message || e))).finally(() => { this.working = null })
  }

  async _loop () {
    await this.ready
    for (let s; !this.closed && (s = this.sets.find((x) => x.state === 'waiting'));) {
      try { await this._prepare(s) } catch (e) {
        if (this.closed) return
        if (s.gone) { this.part?.clear(0, this.part.length).catch(() => {}); continue }
        s.state = 'failed'
        s.why = e.code && !/^E[A-Z]+$/.test(e.code) ? e.code : e.code === 'ENOSPC' ? 'SPACE' : 'READ'
        this.host.log('station: ' + s.title + ' not added: ' + (e?.message || e))
      }
      if (this.closed) return
      this._save()
      this._tell()
    }
  }

  /** Checks file [s.file], puts it on the mesh as a set, and writes the file every phone will build into the music folder, for this phone to play. */
  async _prepare (s) {
    const step = (state, pct) => { if (this.closed || s.gone) throw no('GONE', 'left out'); if (state !== s.state || pct !== s.pct) { s.state = state; s.pct = pct; this._tell() } }
    // Read through once first: a file that is cut short half-way must not be half on the mesh. The set's name comes from its sound, so the same one
    // added twice is found out.
    this.part = null // not the last set's, if this one is left out before it has a core
    step('reading', 0)
    const bytes = fs.statSync(s.file).size
    if (!this.host.room(2 * bytes)) throw no('SPACE', 'not enough room')
    const sum = digest()
    let blocks = 0
    let sound = 0
    for (const b of opusBlocks(s.file, BLOCK_S)) {
      sum.update(b)
      sound += b.length
      if (++blocks > MAX_BLOCKS) throw no('LONG', 'too long')
      if (blocks % 64 === 0) { await breathe(); step('reading', Math.min(99, Math.floor(100 * sound / bytes))) }
    }
    const id = 's' + sum.hex().slice(0, 24)
    if (this.sets.some((x) => x !== s && x.id === id) || this._published().has(id)) throw no('DUPLICATE', 'already added')
    step('storing', 0)
    let core
    for (let k = 0; ; k++) { // one that was cleared when the set was left out can't be filled again: the next name is used
      core = this.host.store.get({ name: 'station/set/' + id + '/' + BLOCK_S + '/' + k })
      await core.ready()
      if (core.contiguousLength === core.length) break
    }
    this.part = core
    if (core.length > blocks) throw no('READ', 'other blocks under the same name')
    let batch = []
    let at = 0
    for (const b of opusBlocks(s.file, BLOCK_S)) { // from where it was, if the app was closed half-way
      if (at++ < core.length) continue
      batch.push(b)
      if (batch.length < BATCH && at < blocks) continue
      await core.append(batch)
      batch = []
      step('storing', Math.floor(50 * at / blocks))
    }
    if (core.length !== blocks) throw no('READ', 'the file changed while it was read')
    const { hash, size } = await this._write(core, id, blocks, (i) => step('storing', 50 + Math.floor(50 * i / blocks)))
    s.id = id
    s.coreKey = hexOf(core.key)
    Object.assign(s, { state: 'ready', pct: 100, why: null, blocks, seconds: blocks * BLOCK_S, bytes: size, blake2b: hash, file: null })
    if (!this.order.includes(id)) this.order.push(id)
  }

  async _write (core, id, blocks, step) {
    const dir = path.join(this.host.music, '.building')
    fs.mkdirSync(dir, { recursive: true })
    const tmp = path.join(dir, id + '.mine')
    const fd = fs.openSync(tmp, 'w')
    const sum = digest()
    let size = 0
    try {
      const w = new OggWriter(serialOf(core.key), blocks, (b) => { fs.writeSync(fd, b); sum.update(b); size += b.length }, PACKETS * BLOCK_S)
      for (let i = 0; i < blocks; i++) { w.add(await core.get(i, { wait: false })); if (i % 32 === 0) { await breathe(); step(i) } }
      fs.fsyncSync(fd)
    } catch (e) { fs.closeSync(fd); fs.rmSync(tmp, { force: true }); throw e }
    fs.closeSync(fd)
    fs.renameSync(tmp, path.join(this.host.music, id + '.opus'))
    return { hash: sum.hex(), size }
  }

  // Publishing.

  /** The sets on the station now, by id, as its set list has them. */
  _published () { return new Map((this.host.current()?.ed?.items ?? []).map((i) => [i.id, i])) }

  /** Every set an order may name, by id: as the set list has it, and as the running order does. */
  _items () {
    const out = new Map()
    const cur = this.host.current()
    const told = new Map((cur?.ed?.library?.editions ?? []).flatMap((e) => e.items ?? []).map((i) => [i.id, i]))
    for (const [id, item] of this._published()) if (told.has(id)) out.set(id, { item, line: told.get(id) })
    for (const s of this.sets) {
      if (s.state !== 'ready') continue
      const about = { id: s.id, title: s.title, artist: s.artist }
      out.set(s.id, {
        item: { ...about, blocks: s.blocks, seconds: s.seconds, block_seconds: BLOCK_S, core: s.coreKey, blake2b: s.blake2b },
        line: { ...about, seconds: s.seconds, bytes: s.bytes, sha256: '', ...(s.color ? { color: s.color } : {}) } // sha256: only the test server's downloads use it
      })
    }
    return out
  }

  /** Whether a record signed elsewhere is newer than the one the draft was made from: { edition, atMs, sets } of it (null for what isn't known), or null. */
  behind () {
    const cur = this.host.current()
    if (!cur?.rec || cur.rec.seq <= this.base || cur.rec.catalog === this._catalogKey()) return null
    const e = cur.ed?.library?.editions?.at(-1)
    return { edition: e?.n ?? null, atMs: e?.published_ns > 0 ? Math.round(e.published_ns / 1e6) : null, sets: e?.items?.length ?? null }
  }

  _catalogKey () { return this.catalog.key ? hexOf(this.catalog.key) : null }

  /**
   * The draft put on top of the station's newest edition, for the listener to look through: that order, then what only the draft has.
   * Returns { edition, added: ids }.
   */
  rebase () {
    const cur = this.host.current()
    if (!cur?.rec || !cur.ed) throw no('FETCHING', 'the newest set list is still coming')
    const theirs = (cur.ed.library?.editions?.at(-1)?.items ?? []).map((i) => i.id)
    const added = this.order.filter((id) => !theirs.includes(id) && this.sets.some((s) => s.id === id && !s.out))
    this.base = cur.rec.seq
    this.setOrder([...theirs, ...added])
    return { edition: cur.ed.library?.editions?.at(-1)?.n ?? null, added }
  }

  /**
   * The draft goes on air: at the next set boundary at least 10 minutes away, or at [atMs] (Unix ms, as heard). Nothing goes out unless this phone has
   * heard from the mesh and has the station's newest edition. Throws with a code: NOT_TUNED, NAME, NOT_READY, OFFLINE, BEHIND, FETCHING, or schedule.js's.
   */
  async publish ({ atMs = null, message = '' } = {}) {
    if (this.busy) throw no('BUSY', 'already publishing')
    this.busy = 'publishing'
    this._tell()
    try { return await this._publish(atMs, message) } finally { this.busy = null; this._tell() }
  }

  async _publish (atMs, message) {
    await this.ready
    if (!this.host.current()) throw no('NOT_TUNED', 'tune in to your own station first')
    if (!this.about.name) throw no('NAME', 'the station has no name yet')
    if (!this.order.length || this.order.some((id) => !this._items().has(id))) throw no('NOT_READY', 'not every set in the order is ready')
    if (!(await this._ask())) throw no('OFFLINE', 'the mesh can’t be reached')
    if (this.closed) throw no('GONE', 'closed')
    const behind = this.behind()
    if (behind) throw Object.assign(no('BEHIND', 'another phone published' + (behind.edition ? ' edition ' + behind.edition : '') + ' meanwhile'), behind)
    const cur = this.host.current()
    if (cur.rec && (!cur.ed || cur.edAt < cur.rec.length)) throw no('FETCHING', 'the newest set list is still coming')
    if (cur.ed && cur.ed.block_seconds !== BLOCK_S) throw no('BLOCKS', 'this station is made of blocks of another length')
    const nowMs = this.host.now()
    const all = this._items()
    const color = this.about.color ?? cur.ed?.library?.color?.hex ?? null
    const was = cur.ed?.library?.color?.hex ?? color
    const { library, edition } = publishOrder(cur.ed?.library ?? null, this.order.map((id) => all.get(id).line), { nowMs, atMs, message })
    if (color) library.color = { hex: color, prev: was, at_ns: was === color ? cur.ed?.library?.color?.at_ns ?? 0 : edition.start_ns + library.D_ms * 1e6, tell: false }
    const four = this.about.firefly ?? cleanFirefly(library.firefly) // a phone that hasn't been told of any leaves them as they were
    if (four?.length) library.firefly = four
    else delete library.firefly
    library.name = this.about.name // what its listeners' phones call it
    if (this.about.news) library.news = this.about.news
    // Every set of every edition still to be heard, not only of the new one: phones are playing the old order until the new one starts.
    const ids = [...new Set(library.editions.flatMap((e) => e.items.map((i) => i.id)))].filter((id) => all.has(id))
    const { items: _, library: __, edition: ___, seeds: ____, photos: _____, ...rest } = cur.ed ?? {}
    const pics = this._pictures(ids, cur.ed)
    library.artists = pics.artists
    library.set_artists = pics.sets
    const list = { ...rest, edition: Math.max(this.catalog.length, cur.ed?.edition ?? 0) + 1, start_ns: 0, block_format: FORMAT, block_seconds: BLOCK_S, seeds: [this.host.me], items: ids.map((id) => all.get(id).item), ...(pics.photos.length ? { photos: pics.photos } : {}), library }
    await this.catalog.append(b4a.from(JSON.stringify(list)))
    this.record.lead(cur.packed)
    for (const s of this.sets) if (ids.includes(s.id)) s.out = true
    this.published.push({ n: edition.n, atMs: Math.round(nowMs), startMs: Math.round(edition.start_ns / 1e6) + library.D_ms })
    this.leading = true
    this.off = null
    const r = this._sign()
    this.base = r.seq
    this.published.at(-1).seq = r.seq
    this._save()
    this.host.log('station: edition ' + edition.n + ' published, record ' + r.seq + ', ' + ids.length + ' sets')
    return { edition: edition.n, onAirMs: this.published.at(-1).startMs, seq: r.seq }
  }

  /** Signs what is so now, gives the record to the mesh and the DHT, and keeps the beat and the listing going. */
  _sign (state = 'on', backAt = null) {
    this.record.setListing(this.about.listed ? { n: this.about.name, l: this.about.line, t: this.about.tags, c: this.about.color, cc: this.about.country } : null)
    const r = this.record.make({ catalog: hexOf(this.catalog.key), length: this.catalog.length, state, backAt })
    this.host.take(packRecord(this.keyPair.publicKey, r))
    this.record.beats((i, h) => this.host.mesh.heart.release(i, h), () => this._renew())
    this._put(r, 0)
    this._list()
    return r
  }

  /** The heartbeat's chain is used up, once a day: a new record, but not blindly. A co-host may have published while this phone was out of reach. */
  async _renew () {
    const asked = await this._ask()
    if (this.closed || !this.leading || this.busy) return
    if (asked) this._sign()
    else this.waitTimer = setTimeout(() => this._renew(), 60000)
  }

  _put (r, tries) {
    if (this.closed || this.record.last !== r) return
    this.host.mesh.swarm.dht.mutablePut({ publicKey: this.keyPair.publicKey }, r.value, { seq: r.seq, signMutable: () => r.signature }).then(() => { this.onDht = r.seq; this._tell() }, () => {
      if (tries < 20 && !this.closed) this.putTimer = setTimeout(() => this._put(r, tries + 1), 30000)
    })
  }

  /** The station's own key on the topic all listed stations share (directory.js), for as long as it is on air here and others can reach this phone. */
  _list () {
    clearTimeout(this.listTimer)
    if (this.closed || !this.leading || this.off || !this.about.listed) return
    if (this.host.shares()) this.host.mesh.swarm.dht.announce(directoryTopic(), this.keyPair, []).finished().catch(() => {})
    this.listTimer = setTimeout(() => this._list(), LISTED_MS * (0.8 + 0.2 * Math.random()))
  }

  _unlist () {
    clearTimeout(this.listTimer)
    return this.host.mesh.swarm.dht.unannounce(directoryTopic(), this.keyPair).catch(() => {})
  }

  /** Asks the DHT for the station's record; the host takes it if it's newer. False if nobody could be asked. */
  async _ask () {
    const dht = this.host.mesh.swarm.dht
    let timer
    const late = new Promise((resolve, reject) => { timer = setTimeout(() => reject(new Error('no answer')), DHT_MS) })
    try {
      const r = await Promise.race([dht.mutableGet(this.keyPair.publicKey), late])
      const p = r && packRecord(this.keyPair.publicKey, r)
      const cur = this.host.current()
      const rec = p && openRecord(this.keyPair.publicKey, p)
      if (rec && cur && (!cur.rec || newer(rec, cur.rec))) { this.host.take(p); this.heard(p) }
      return true
    } catch {
      return [...this.host.mesh.heart.links].some((l) => l.up) // neighbours pass on the newest record they know as soon as they connect
    } finally { clearTimeout(timer) }
  }

  /** The listener is tuned to this station (again): if this phone was the last to publish, it is the station once more. */
  async resume () {
    await this.ready
    if (this.closed || this.leading || !this.published.length || !this.host.current()) return
    // Not before the mesh has been asked: signing over a co-host's edition this phone hasn't heard of would undo it.
    if (!(await this._ask())) { if (!this.closed) this.waitTimer = setTimeout(() => this.resume(), 30000); return }
    if (this.closed || this.leading || this.busy || !this.host.current()) return
    const cur = this.host.current()
    if (cur.rec && cur.rec.catalog !== this._catalogKey()) { this.host.log('station: another device runs it now'); return this._tell() }
    this.record.lead(cur.packed)
    this.leading = true
    this.off = null
    this._sign()
    this._tell()
  }

  /** The station's newest record as the host has it, from anywhere. */
  heard (packed) {
    if (!this.leading || this.closed) return
    const r = openRecord(this.keyPair.publicKey, packed)
    if (!r || !newer(r, this.record.last)) return
    this.leading = false
    this.record.close()
    this._unlist()
    // Signed here all the same, before this app's files were put back from a copy: go on above it, but never in a race with another copy.
    if (r.catalog === this._catalogKey() && !(this.host.now() - this.raisedAt < 600000)) {
      this.raisedAt = this.host.now()
      this.record.lead(packed)
      this.leading = true
      this._sign()
      return
    }
    this.host.log('station: another device published, record ' + r.seq + ': this phone stands down')
    this._tell()
  }

  /** A planned stop, for [minutes]; null: for good, as far as anyone knows. Phones that have the music go on playing. */
  stop (minutes = null) {
    if (!this.leading) throw no('NOT_LEADING', 'this phone isn’t running the station')
    this.off = { backAt: minutes ? Math.floor(this.host.now() / 1000 + minutes * 60) : null }
    this._sign('off', this.off.backAt)
    this._unlist()
    this._tell()
  }

  /** On again after stop(). */
  start () {
    if (!this.leading) throw no('NOT_LEADING', 'this phone isn’t running the station')
    this.off = null
    this._sign()
    this._tell()
  }

  /** How many listeners connected to this phone have all of the set. */
  _holders (s) {
    return this.host.peers(s.coreKey).filter((p) => p.remoteContiguousLength >= s.blocks).length
  }

  status () {
    const cur = this.host.current()
    const lib = cur?.ed?.library ?? null
    const { live, queued, locked } = running(lib, this.host.now())
    const brief = (e) => e && { n: e.n, startMs: Math.round(e.start_ns / 1e6) + (lib.D_ms ?? 0), sets: e.items.length }
    return {
      key: this.key, nym: nymText(nymOfKey(this.keyPair.publicKey)), about: this.about,
      // leading: this phone is the station. Else, if it has been published, another device is, or nobody.
      tuned: !!cur, leading: this.leading, off: this.off ?? null, busy: this.busy, onDht: !!this.onDht && this.onDht === this.record.last?.seq, reachable: this.host.shares(),
      live: brief(live), queued: brief(queued), locked, behind: this.behind(), order: this.order,
      photo: this.photo?.tag ?? null, firefly: cleanFirefly(lib?.firefly), // the four that are out, for a phone that hasn't been told of any
      sets: this.sets.map((s) => ({ no: s.no, ref: s.ref ?? null, photo: s.photo?.tag ?? null, id: s.id, title: s.title, artist: s.artist, color: s.color, state: s.state, pct: s.pct, why: s.why, seconds: s.seconds ?? null, bytes: s.bytes ?? null, out: !!s.out, holders: s.out && s.coreKey ? this._holders(s) : null })),
      published: this.published.slice(-10)
    }
  }

  async close () {
    if (this.closed) return
    this.closed = true
    clearTimeout(this.teller)
    clearTimeout(this.putTimer)
    clearTimeout(this.listTimer)
    clearTimeout(this.waitTimer)
    this.record.close()
    if (this.leading && !this.off && this.about.listed) await Promise.race([this._unlist(), new Promise((resolve) => setTimeout(resolve, 300))]) // the engine has 2 s to stop in
    this._save()
  }
}
