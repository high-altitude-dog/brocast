// The app's engine (worklet.js, unmodified) under Node on a computer: a small Bare shim (Bare.IPC on fd 3, Bare.on) and bare-buffer mapped to Node's
// Buffer. Whoever starts it drives it over bare-rpc on that pipe exactly as PearsEngine.kt does, and it ends when the pipe closes.
// Used by the keeper (keeper/keep.js) and, as tools/phone-sim.js, by the laptop tests.
// spawn('node', ['host/node.js'], { stdio: ['ignore', 'inherit', 'inherit', 'pipe'] })
import net from 'node:net'
import { register } from 'node:module'

register('data:text/javascript,' + encodeURIComponent(`
export async function resolve (spec, ctx, next) {
  if (spec === 'bare-buffer') return { url: 'data:text/javascript,export default Buffer', shortCircuit: true }
  return next(spec, ctx)
}`))

globalThis.Bare = {
  platform: process.platform, // device-file (corestore) reads it
  IPC: new net.Socket({ fd: 3, readable: true, writable: true }),
  on: (ev, fn) => process.on(ev, fn)
}
Bare.IPC.on('close', () => process.exit(0))
await import('./worklet.js')
