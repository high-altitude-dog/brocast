// The app's engine (host/worklet.js, unmodified) under Node, for laptop tests: a small Bare shim (Bare.IPC on fd 3, Bare.on) and
// bare-buffer mapped to Node's Buffer. The test drives it over bare-rpc exactly as PearsEngine.kt does. Testnet only: pass `bootstrap`
// in the start command. Usage (from a test): spawn('node', ['tools/phone-sim.js'], { stdio: ['ignore', 'inherit', 'inherit', 'pipe'] })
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
await import('../host/worklet.js')
