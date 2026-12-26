// Reads an Ogg Opus file of any length a piece at a time (blocks.js holds the whole file in memory: fine on a computer, not for six hours of music on
// a phone), and says what's wrong with one a station can't use. The blocks are the same, byte for byte, as those of blocks.js.
// Every packet must be 20 ms: the phones count time in packets. The app converts anything else first. Bare-compatible.
import fs from '#fs'
import b4a from 'b4a'
import { PACKETS } from './blocks.js'

const CHUNK = 256 * 1024
const SILENCE = b4a.from([0xf8, 0xff, 0xfe]) // one 20 ms stereo packet of silence
const MAX_TAGS = 32 * 1024 * 1024 // a cover picture can be in the tags

export class BadFile extends Error { constructor (code, text) { super(text); this.code = code } }

/** How many ms of sound one Opus packet holds (RFC 6716, 3.1), or 0 if it isn't one. */
export function packetMs (p) {
  if (!p.length) return 0
  const config = p[0] >> 3
  const frame = config < 12 ? [10, 20, 40, 60][config & 3] : config < 16 ? [10, 20][config & 1] : [2.5, 5, 10, 20][config & 3]
  const code = p[0] & 3
  const frames = code === 0 ? 1 : code < 3 ? 2 : p.length > 1 ? p[1] & 63 : 0
  return frame * frames
}

/** The audio packets of [file], in order. Throws BadFile: NOT_OPUS, CUT_SHORT, FRAMES (packets that aren't 20 ms) or CHANNELS. */
export function * opusPackets (file) {
  const fd = fs.openSync(file, 'r')
  try {
    let buf = b4a.alloc(0)
    let pos = 0
    let from = 0 // where in the file the next read starts
    const need = (n) => {
      while (buf.length - pos < n) {
        const more = b4a.allocUnsafe(Math.max(CHUNK, n))
        const got = fs.readSync(fd, more, 0, more.length, from)
        if (!got) return false
        from += got
        buf = b4a.concat([buf.subarray(pos), more.subarray(0, got)])
        pos = 0
      }
      return true
    }
    let serial = null
    let count = 0 // packets so far, the two headers included
    let open = [] // the pieces of a packet that goes on over a page's end
    let held = 0
    while (need(27)) {
      if (b4a.toString(buf.subarray(pos, pos + 4), 'latin1') !== 'OggS') throw new BadFile(count ? 'CUT_SHORT' : 'NOT_OPUS', 'not an Ogg page')
      const s = buf.readUInt32LE(pos + 14)
      if (serial === null) serial = s
      else if (s !== serial) throw new BadFile('NOT_OPUS', 'more than one stream in the file')
      const laces = buf[pos + 26]
      if (!need(27 + laces)) throw new BadFile('CUT_SHORT', 'the file ends inside a page')
      const table = buf.subarray(pos + 27, pos + 27 + laces)
      const size = table.reduce((n, l) => n + l, 0)
      if (!need(27 + laces + size)) throw new BadFile('CUT_SHORT', 'the file ends inside a page')
      let at = pos + 27 + laces // after need(): the buffer may have moved
      let piece = 0
      for (let i = 0; i < laces; i++) {
        piece += table[i]
        if (table[i] === 255 && i < laces - 1) continue
        const part = buf.subarray(at, at + piece)
        at += piece
        piece = 0
        if (table[i] === 255) { // it goes on over the page
          open.push(part)
          held += part.length
          if (held > MAX_TAGS) throw new BadFile('NOT_OPUS', 'a packet too large for sound')
          continue
        }
        const packet = open.length ? b4a.concat([...open, part]) : part
        open = []
        held = 0
        if (++count === 1) {
          if (packet.length < 19 || b4a.toString(packet.subarray(0, 8), 'latin1') !== 'OpusHead') throw new BadFile('NOT_OPUS', 'not an Opus stream')
          if (packet[18] !== 0 || packet[9] > 2) throw new BadFile('CHANNELS', 'more than two channels')
        } else if (count === 2) {
          if (b4a.toString(packet.subarray(0, 8), 'latin1') !== 'OpusTags') throw new BadFile('NOT_OPUS', 'not an Opus stream')
        } else {
          if (packetMs(packet) !== 20 || packet.length > 1275) throw new BadFile('FRAMES', 'packet ' + (count - 2) + ' is not one of 20 ms')
          yield packet
        }
      }
      pos += 27 + laces + size
    }
    if (buf.length > pos || open.length) throw new BadFile('CUT_SHORT', 'the file ends inside a page')
    if (count < 3) throw new BadFile(count ? 'CUT_SHORT' : 'NOT_OPUS', 'no sound in the file')
  } finally { fs.closeSync(fd) }
}

/** The file as blocks of [seconds] each, the last one filled up with silence. */
export function * opusBlocks (file, seconds) {
  const per = PACKETS * seconds
  let parts = []
  const put = (p) => { const n = b4a.alloc(2); n.writeUInt16LE(p.length); parts.push(n, p) }
  for (const p of opusPackets(file)) {
    put(p)
    if (parts.length === 2 * per) { yield b4a.concat(parts); parts = [] }
  }
  if (!parts.length) return
  while (parts.length < 2 * per) put(SILENCE)
  yield b4a.concat(parts)
}
