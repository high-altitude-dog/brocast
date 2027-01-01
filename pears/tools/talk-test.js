// Laptop test of the station's Keet conversation (engine/talk.js) and of the relay's rules (../relay/plan.mjs): no network, no Keet, no sound. Usage: node tools/talk-test.js
// The way from a real station to a phone's engine is in chat-test.js.
import crypto from 'hypercore-crypto'
import b4a from 'b4a'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import { Talk, readFeed, readIndex, signIndex, cleanItem, plainLines, hashOf, MOST, ALL_MAX } from '../engine/talk.js'
import { link, later } from './fake-links.js'
import { feedOf, KEEP } from '../../relay/plan.mjs'

const ok = (c, w) => { console.log((c ? 'PASS ' : 'FAIL ') + w); if (!c) process.exitCode = 1 }
const hex = (b) => b4a.toString(b, 'hex')
const keys = crypto.keyPair(b4a.alloc(32, 7)); const other = crypto.keyPair(b4a.alloc(32, 8))
let clock = 1.8e12
const key = (n) => n.toString(16).padStart(64, '0')
let made = 0
const node = (o = {}) => { const t = new Talk({ station: () => o.station ?? hex(keys.publicKey), now: () => clock, stallMs: 150, ...o.talk }); const g = { t, id: key(++made), attach (c, f) { this.lastLink = t.attach(c, f) } }; t.events = []; t.ontalk = (v) => t.events.push(v); return g }
const join = (a, b) => link(a, b, { keyA: a.id, keyB: b.id })
const feed = (list) => readFeed(JSON.stringify({ messages: list })).items
const msg = (s, t, more) => ({ s, at: 1.8e9 + s, by: 'Ann', t, ...more })
const texts = (g) => g.t.view()?.messages.map((m) => m.t).join('|')

// 1. what's taken from a room
ok(JSON.stringify(cleanItem({ ...msg(1, ' hi\u202e there \n\n\n\nyou\u0000 '), e: 1, x: 5 })) === JSON.stringify({ s: 1, at: 1.8e9 + 1, by: 'Ann', t: 'hi there\n\nyou', e: 1 }), 'a message is cleaned, its lines stay and unknown fields go')
ok([null, 3, {}, msg(-1, 'x'), msg(1, ''), msg(1, '\u200b'), msg(1, 5), { ...msg(1, 'x'), at: 'now' }, msg(1.5, 'x')].every((v) => cleanItem(v) === null), 'what is no message is refused')
ok([...plainLines('é'.repeat(5000))].length === 1000 && plainLines('a\n'.repeat(500)).split('\n').length <= 30, 'long ones are cut')
ok(readFeed('{') === null && readFeed('{}') === null && readFeed('{"messages":[]}').items.length === 0, 'a broken file is not an empty room')
{
  const many = feed(Array.from({ length: 250 }, (_, i) => msg(i, 'm' + i)))
  ok(many.length === MOST && JSON.parse(b4a.toString(many[99])).s === 249 && JSON.parse(b4a.toString(many[0])).s === 150, 'the newest 100, oldest first')
  const big = feed(Array.from({ length: 100 }, (_, i) => msg(i, '漢'.repeat(1000))))
  ok(big.reduce((n, b) => n + b.length, 0) <= ALL_MAX && JSON.parse(b4a.toString(big.at(-1))).s === 99, 'at most 64 KB, the oldest go: ' + big.length)
  const p = signIndex(5, many, keys)
  ok(p.body.length < 1700 && readIndex(p.body).n === 5 && readIndex(p.body.subarray(1)) === null, 'the index of 100 is ' + p.body.length + ' bytes')
}

// 2. from the station through one phone to the next; new, edited, deleted
{
  const [s, a, b] = [node(), node(), node()]
  const l1 = join(s, a); join(a, b)
  await later(20)
  ok(s.t.publish(feed([msg(1, 'one'), msg(2, 'two')]), keys) && !s.t.publish(feed([msg(1, 'one'), msg(2, 'two')]), keys), 'signed once while nothing changes')
  await later(60)
  ok(texts(a) === 'one|two' && texts(b) === 'one|two', 'it reaches a phone that never met the station')
  const before = l1.a.bytes
  s.t.publish(feed([msg(1, 'one'), msg(2, 'two'), msg(3, 'three')]), keys)
  await later(60)
  ok(texts(b) === 'one|two|three' && l1.a.bytes - before < 300, 'a new message costs ' + (l1.a.bytes - before) + ' bytes a link')
  s.t.publish(feed([msg(1, 'ONE', { e: 1 }), msg(3, 'three')]), keys)
  await later(60)
  ok(texts(b) === 'ONE|three' && b.t.view().messages[0].e === 1 && b.t.items.size === 2, 'an edit replaces, and a deleted message is gone from the phone')
  s.t.publish([], keys); await later(60)
  ok(b.t.view().messages.length === 0, 'the station can take all of it back')
  const c = node(); join(b, c); await later(40)
  ok(c.t.view()?.messages.length === 0 && c.t.have() === s.t.have(), 'and a phone that comes later hears that too')
}

// 3. what a peer can't do
{
  const a = node(); const liar = node(); const l = join(liar, a); await later(20)
  const items = feed([msg(1, 'lie')])
  const send = (p) => l.a.link.indexMsg.send(p)
  const mine = signIndex(clock, items, other)
  send({ ...mine, key: keys.publicKey }); await later(20)
  ok(!a.t.have() && a.t.stats.bad === 1, 'an index the station did not sign is refused')
  send(mine); await later(20)
  ok(!a.t.have() && a.t.stats.bad === 1, 'another station\'s is passed over, and is no lie')
  send(signIndex(clock + 2 * 3600e3, items, keys)); await later(20)
  ok(a.t.stats.bad === 2, 'one from the future is refused')
  send(signIndex(clock, items, keys)); await later(20)
  l.a.link.itemMsg.send(b4a.from(JSON.stringify(msg(1, 'swapped')))); await later(20)
  ok(!a.t.have() && a.t.next, 'a message that is not in the index is not taken')
  await later(200)
  ok(!a.t.links.size && !a.t.next, 'a third fault, here promising and not giving, and its channel is closed')
}
{
  const s = node(); const stuck = node(); const a = node()
  s.t.publish(feed([msg(1, 'old')]), keys); const old = s.t.packed
  const l = join(stuck, a); await later(20)
  clock += 1000; s.t.publish(feed([msg(1, 'old'), msg(2, 'new')]), keys)
  l.a.link.indexMsg.send(s.t.packed); await later(20)
  join(s, a); await later(40)
  ok(!a.t.have(), 'while one peer keeps it waiting, it waits')
  await later(250)
  ok(texts(a) === 'old|new', 'then it gets them from another')
  l.a.link.indexMsg.send(old); await later(20)
  ok(texts(a) === 'old|new', 'an old index can\'t be played back')
}

// 4. kept, and another station
{
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'talktest-')); const file = path.join(dir, 'chat.json')
  const o = { station: hex(keys.publicKey), talk: { file } }
  const a = node(o); a.t.publish(feed([msg(1, 'kept')]), keys); a.t.close()
  const b = node(o); b.t.followed(); ok(texts(b) === 'kept' && b.t.events.length === 1, 'it is there again after a restart')
  const c = node({ station: hex(other.publicKey), talk: { file } }); c.t.followed(); ok(c.t.view() === null, 'not for another station')
  fs.writeFileSync(file, fs.readFileSync(file, 'utf8').replace('kept', 'KEPT')); const d = node(o); d.t.followed(); ok(d.t.view() === null, 'not if the file was changed')
  o.station = hex(other.publicKey); b.t.followed(); ok(b.t.view() === null && b.t.events.at(-1) === null, 'and it goes when the listener changes station')
  fs.rmSync(dir, { recursive: true })
}

// 5. the relay's rules: Keet's raw messages to the file
{
  const raw = (seq, text, more) => ({ seq, timestamp: 1.8e12 + seq, member: { displayName: 'Ann' }, chat: { text }, editedAt: 0, deleted: false, ...more })
  const f = feedOf([raw(3, 'c'), raw(1, 'a', { editedAt: 1.8e12 }), raw(2, 'b', { deleted: true }), { seq: 4, event: { joined: 1 } }, raw(5, 'pic', { chat: null, files: [{}] }), null, raw(6, 'n', { member: { displayName: '-' } })])
  ok(JSON.stringify(f.messages) === JSON.stringify([{ s: 1, at: 1.8e9, by: 'Ann', t: 'a', e: 1 }, { s: 3, at: 1.8e9, by: 'Ann', t: 'c' }, { s: 6, at: 1.8e9, by: '', t: 'n' }]), 'deleted, joins and pictures are left out; edited is marked; a name of only signs is none')
  ok(feedOf([raw(1, 'x', { member: null })]).messages[0].by === '' && feedOf(Array.from({ length: 300 }, (_, i) => raw(i, 'x'))).messages.length === KEEP && feedOf('?') === null, 'no name, too many, and nonsense')
  ok(feed(f.messages).length === 3 && hashOf(feed(f.messages)[0]).length === 16, 'the station takes what the relay writes')
}
process.exit()
