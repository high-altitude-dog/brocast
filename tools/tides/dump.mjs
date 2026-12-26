// Tide stations from @neaps/tide-database as JSON, for pack.py. See README.md.
import { stations } from './pkg/package/dist/node/index.js'
import { writeFileSync } from 'node:fs'
const tide = stations.filter(s => s.kind === 'tide')
writeFileSync('all.json', JSON.stringify(tide.map(s => ({
  id: s.id, name: s.name, cc: s.country_code, lat: s.latitude, lon: s.longitude, type: s.type, com: s.license.commercial_use, credit: s.attribution, src: s.source.name,
  cd: s.chart_datum, datums: s.datums, off: s.offsets, h: s.harmonic_constituents.map(c => [c.name, c.amplitude, c.phase, c.speed]),
}))))
console.log(tide.length, 'stations')
