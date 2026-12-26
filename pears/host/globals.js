// Node globals the engine uses, for Bare. Imported first, so they exist before any engine module runs.
import Buffer from 'bare-buffer'

if (typeof globalThis.Buffer === 'undefined') globalThis.Buffer = Buffer

// Bare has no TextEncoder/TextDecoder; @noble (Blossom/nostr) calls them at module load.
if (typeof globalThis.TextEncoder === 'undefined') {
  globalThis.TextEncoder = class TextEncoder {
    get encoding () { return 'utf-8' }
    encode (s = '') { const b = Buffer.from(String(s), 'utf8'); return new Uint8Array(b.buffer, b.byteOffset, b.byteLength) }
  }
}
if (typeof globalThis.TextDecoder === 'undefined') {
  globalThis.TextDecoder = class TextDecoder {
    get encoding () { return 'utf-8' }
    decode (u) { if (u === undefined) return ''; const v = ArrayBuffer.isView(u) ? u : new Uint8Array(u); return Buffer.from(v.buffer, v.byteOffset, v.byteLength).toString('utf8') }
  }
}
