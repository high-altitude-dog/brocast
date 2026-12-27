// A phone's engine under Node, for laptop tests: host/node.js, driven over bare-rpc exactly as PearsEngine.kt does. Testnet only: pass `bootstrap`
// in the start command. Usage (from a test): spawn('node', ['tools/phone-sim.js'], { stdio: ['ignore', 'inherit', 'inherit', 'pipe'] })
await import('../host/node.js')
