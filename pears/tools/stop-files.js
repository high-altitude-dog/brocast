// Where a station keeps the reports of Brocast stopping by itself (engine/stops.js): one text file each in <dir>/stops, readable by its owner only.
// The name is the day it came and a hash of the text, so the same report twice is one file. Nothing says who sent it.
import fs from 'node:fs'
import path from 'node:path'
import { createHash } from 'node:crypto'

export function stopFiles (dir, { max = 1000, now = () => Date.now(), log = () => {} } = {}) {
  const at = path.join(dir, 'stops')
  return (text) => {
    fs.mkdirSync(at, { recursive: true, mode: 0o700 })
    const all = fs.readdirSync(at).filter((f) => f.endsWith('.txt'))
    const id = createHash('sha256').update(text).digest('hex').slice(0, 12)
    if (all.some((f) => f.endsWith('-' + id + '.txt'))) return 'kept'
    if (all.length >= max) { log('STOP-REPORT not kept: ' + all.length + ' are here already, read and clear them'); return 'full' }
    const name = new Date(now()).toISOString().slice(0, 10) + '-' + id + '.txt'
    fs.writeFileSync(path.join(at, name), text, { mode: 0o600 })
    log('STOP-REPORT ' + name)
    return 'kept'
  }
}
