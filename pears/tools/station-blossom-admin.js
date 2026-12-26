// The station's Blossom controls (handoff-73 §8, handoff-74 §6): a small page served by station.js itself on 127.0.0.1, plus JSON-line
// commands on stdin, both driving the one StationBlossom (tools/station-blossom.js). Reached like the upload page: through an SSH tunnel
// to the station's host, never published. Nothing here pushes by itself: every operation is one click (or one line).
//
// Why here and not in server/brocast_admin.py: that page runs in its own container with no channel to station.js (blossom-station-hooks.md
// §2 left the channel open); a page served by the station process needs none. The upload page links to it (its nav, Blossom ↗; user 11 Dec).
//
// Security, as brocast_admin.py: binds 127.0.0.1 only; the Host header must be localhost or 127.0.0.1 (so another website can't reach it
// through the browser), and every change needs the header X-Brocast: 1. No secrets pass through it: the config file holds server URLs,
// licence and settings only (the Nostr key is derived in memory inside StationBlossom). Bodies over 64 KB are refused.
import fs from 'node:fs'
import http from 'node:http'
import { normaliseConfig, validateConfig, policyOf } from './station-blossom.js'

const MAX_BODY = 64 * 1024
const OPS = { push: 'push', check: 'check', pushAgain: 'pushAgain', 'push-again': 'pushAgain', remove: 'remove' }
// The fields the page may change; anything else in the file (its _notes too) is kept as it is.
const EDITABLE = ['free', 'licence', 'attribution', 'publish', 'servers', 'serversPerSet', 'visuals', 'chunkSeconds', 'uploadMbps', 'parallelPerServer', 'mirror', 'remindDays', 'costs', 'use', 'phone']

/** The verdict line of h74 §6: which costs less per GB, from the cost settings. */
export function verdict (costs) {
  if (costs.blossom === 'free') return costs.station === 'flat' ? 'Your host is cheaper: already paid for' : 'Blossom is cheaper'
  if (costs.stationPricePerGB == null) return "Can't compare: add your host's price"
  if (costs.blossomPricePerGB == null) return "Can't compare: add Blossom's price"
  return costs.blossomPricePerGB < costs.stationPricePerGB ? 'Blossom is cheaper' : 'Your host is cheaper'
}

/** The resulting order chain (h74 §6): Nearby → Listeners → Blossom → Station, or the station before Blossom. */
export function orderChain (cfg) {
  const p = policyOf(cfg)
  return ['Nearby', 'Listeners', ...(p.blossom < p.station ? ['Blossom', 'Station'] : ['Station', 'Blossom'])]
}

export class BlossomAdmin {
  /** sb: the StationBlossom. configFile: its JSON (outside the repo); the page's saves go there, then sb.reload(). log: (line) => void. */
  constructor ({ sb, configFile, log = () => {} }) {
    this.sb = sb
    this.configFile = configFile
    this.log = log
    this.progress = [] // the last 40 progress events, for the page
    this.lastDone = null
    this.server = null
    sb.on('progress', (p) => { this.progress.push(p); if (this.progress.length > 40) this.progress.shift() })
    sb.on('done', (d) => { this.lastDone = d })
  }

  /** One command, as a stdin line or a page click: { blossom: 'push'|'check'|'pushAgain'|'remove'|'stop'|'status'|'reload', sets? }. */
  command (msg) {
    const op = msg?.blossom
    const sets = Array.isArray(msg?.sets) ? msg.sets.filter((x) => typeof x === 'string').slice(0, 500) : undefined
    if (OPS[op]) {
      const busy = this.sb.status().busy
      if (busy) return { ok: false, why: 'busy: ' + busy.op }
      this.progress = []
      this.lastDone = null
      this.sb[OPS[op]]({ sets }).catch((e) => this.log('BLOSSOM ' + op + ' failed: ' + (e?.message || e))) // the page polls status
      return { ok: true, started: OPS[op] }
    }
    if (op === 'stop') { this.sb.stop(); return { ok: true, stopping: true } }
    if (op === 'status') return { ok: true, status: this.view() }
    if (op === 'reload') return this.sb.reload()
    return { ok: false, why: 'unknown command' }
  }

  /** What the page shows: StationBlossom's status, the config it can edit, the verdict and order, recent progress. */
  view () {
    const raw = this.#readRaw()
    const cfg = normaliseConfig(raw)
    const st = this.sb.status()
    return { ...st, config: Object.fromEntries(EDITABLE.map((k) => [k, cfg[k]])), verdict: verdict(cfg.costs), order: orderChain(cfg), progress: this.progress.slice(-12), lastDone: this.lastDone }
  }

  /** Saves the page's settings over the config file (other keys kept) and reloads it. Refused while an operation runs or if it won't parse. */
  saveConfig (patch) {
    if (!patch || typeof patch !== 'object' || Array.isArray(patch)) return { ok: false, why: 'not a settings object' }
    if (this.sb.status().busy) return { ok: false, why: 'busy: wait for the running operation, or Stop it' }
    const raw = this.#readRaw()
    for (const k of EDITABLE) if (k in patch) raw[k] = patch[k]
    const cfg = normaliseConfig(raw)
    const bad = cfg.servers.find((s) => !/^https:\/\//i.test(s.url))
    if (bad) return { ok: false, why: 'not an https server address: ' + bad.url }
    const tmp = this.configFile + '.tmp'
    fs.writeFileSync(tmp, JSON.stringify(raw, null, 2) + '\n', { mode: 0o600 })
    fs.renameSync(tmp, this.configFile)
    const r = this.sb.reload()
    return { ...r, ok: r.ok !== false, saved: true, validation: validateConfig(cfg) }
  }

  #readRaw () {
    try { const j = JSON.parse(fs.readFileSync(this.configFile, 'utf8')); return j && typeof j === 'object' && !Array.isArray(j) ? j : {} } catch { return {} }
  }

  /**
   * One HTTP request, as plain values so it can be tested without a socket: { method, path, headers (lower-case keys), body (string) }.
   * Returns { status, type, body }.
   */
  handle ({ method, path, headers = {}, body = '' }) {
    const json = (status, o) => ({ status, type: 'application/json', body: JSON.stringify(o) })
    const host = String(headers.host || '').replace(/:\d+$/, '')
    if (host !== 'localhost' && host !== '127.0.0.1') return json(403, { error: 'not allowed' })
    const changing = method !== 'GET'
    if (changing && headers['x-brocast'] !== '1') return json(403, { error: 'not allowed' })
    if (body.length > MAX_BODY) return json(413, { error: 'too big' })
    let msg = {}
    if (changing && body) { try { msg = JSON.parse(body) } catch { return json(400, { error: 'not JSON' }) } }
    if (method === 'GET' && path === '/') return { status: 200, type: 'text/html; charset=utf-8', body: PAGE }
    if (method === 'GET' && path === '/api/status') return json(200, this.view())
    if (method === 'POST' && path === '/api/config') { const r = this.saveConfig(msg); return json(r.ok ? 200 : 400, r) }
    const m = /^\/api\/(push|check|push-again|remove|stop)$/.exec(path)
    if (method === 'POST' && m) { const r = this.command({ blossom: m[1], sets: msg.sets }); return json(r.ok ? 200 : 409, r) }
    return json(404, { error: 'not found' })
  }

  /** Serves the page on 127.0.0.1:[port] only. Returns the http.Server. */
  listen (port) {
    this.server = http.createServer((req, res) => {
      let body = ''
      let size = 0
      req.on('data', (c) => { size += c.length; if (size <= MAX_BODY) body += c })
      req.on('end', () => {
        const url = new URL(req.url, 'http://localhost')
        const r = this.handle({ method: req.method, path: url.pathname, headers: req.headers, body: size > MAX_BODY ? 'x'.repeat(MAX_BODY + 1) : body })
        res.writeHead(r.status, { 'Content-Type': r.type, 'Content-Length': Buffer.byteLength(r.body), 'Cache-Control': 'no-store', 'X-Frame-Options': 'DENY', 'Content-Security-Policy': "default-src 'self'; script-src 'unsafe-inline'; style-src 'unsafe-inline'" })
        res.end(r.body)
      })
    })
    this.server.listen(port, '127.0.0.1')
    return this.server
  }

  close () { return new Promise((resolve) => (this.server ? this.server.close(() => resolve()) : resolve())) }
}

/** stdin JSON lines → commands; each answer is printed as `BLOSSOM-STATUS {json}`. Lines that aren't a { blossom } object are ignored. */
export function stdinCommands (admin, input, print = (l) => console.log(l)) {
  let buf = ''
  input.setEncoding?.('utf8')
  input.on('data', (c) => {
    buf += c
    for (let at; (at = buf.indexOf('\n')) >= 0;) {
      const line = buf.slice(0, at).trim()
      buf = buf.slice(at + 1)
      let msg = null
      try { msg = JSON.parse(line) } catch {}
      if (msg && typeof msg === 'object' && typeof msg.blossom === 'string') print('BLOSSOM-STATUS ' + JSON.stringify(admin.command(msg)))
    }
    if (buf.length > MAX_BODY) buf = ''
  })
}

// The page (h73 §8 and h74 §6, laptop layout, plain HTML). Everything from the station is set with textContent, never as HTML.
const PAGE = `<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Blossom · station</title>
<style>
body{margin:0;background:#0b0d10;color:#e8eaed;font:15px system-ui,sans-serif}main{max-width:1304px;margin:auto;padding:24px}
h1{font-size:22px;margin:0 0 4px}h2{font-size:12px;letter-spacing:.14em;color:#9aa3ad;margin:26px 0 8px;text-transform:uppercase}
.card{background:#14181d;border:1px solid #262b33;border-radius:14px;padding:14px 16px;margin:8px 0}.mono{font-family:ui-monospace,monospace}
.muted{color:#9aa3ad;font-size:13px}.row{display:flex;gap:12px;align-items:center;flex-wrap:wrap;margin:6px 0}
button{background:#c8ff4d;color:#0b0d10;border:0;border-radius:999px;padding:9px 18px;font:600 14px system-ui;cursor:pointer}
button.out{background:none;color:#e8eaed;border:1px solid #3a414b}button.red{background:none;color:#ff6b6b;border:1px solid #ff6b6b}
button:disabled{opacity:.35;cursor:not-allowed}.chip{border:1px solid #3a414b;border-radius:999px;padding:5px 12px;cursor:pointer}.chip.on{border-color:#c8ff4d;color:#c8ff4d}
table{width:100%;border-collapse:collapse}td,th{padding:7px 6px;border-bottom:1px solid #262b33;text-align:left;font-size:14px}
.dot{display:inline-block;width:9px;height:9px;border-radius:50%;margin-right:6px}.ok{background:#4ade80}.amber{background:#f5b041}.redd{background:#ff6b6b}.cyan{background:#5ce1e6}.grey{background:#6b7280}
.bar{height:6px;background:#262b33;border-radius:3px;overflow:hidden;min-width:140px}.bar i{display:block;height:100%;background:#c8ff4d}
.chain span{border:1px solid #c8ff4d;border-radius:8px;padding:3px 9px;margin-right:6px}.chain span.b{border-color:#9aa3ad}
input[type=text],input[type=number]{background:#0b0d10;color:#e8eaed;border:1px solid #3a414b;border-radius:8px;padding:6px 8px;font:14px system-ui}
.warn{color:#f5b041}.err{color:#ff6b6b}
</style></head><body><main>
<h1>Blossom</h1><div class="muted">Fallback copies of your sets on Blossom servers, for when the station and listeners can't be reached. Only freely distributable audio; artist photos never go up; nothing is pushed until you click.</div>
<h2>1 · Licence</h2><div class="card">
<label class="row"><input type="checkbox" id="free"> All of this station's audio is freely distributable</label>
<div class="row" id="lic"></div>
<div class="row"><input type="text" id="attr" size="60" placeholder="Attribution line, shown on the station page"></div></div>
<h2>Costs and order</h2><div class="card"><div class="row"><b id="verdict"></b></div>
<div class="row">Station host <select id="cstation"><option value="flat">Flat rate</option><option value="billed">Per GB</option></select>
<input type="number" id="cprice" step="0.001" min="0" placeholder="€ per GB" style="width:110px">
Blossom <select id="cblossom"><option value="free">Free</option><option value="paid">Paid</option></select>
Order <select id="corder"><option value="auto">Automatic</option><option value="station-first">Station first</option><option value="blossom-first">Blossom first</option></select></div>
<div class="row chain" id="chain"></div>
<div class="row">Blossom use <select id="use"><option value="low">Low</option><option value="normal">Normal</option><option value="high">High</option></select>
Servers needed per set <input type="number" id="per" min="1" max="16" style="width:60px">
Remind me to check servers <select id="remind"><option value="0">Off</option><option value="7">Weekly</option><option value="30">Monthly</option></select></div>
<div class="row muted">Upload cap <input type="number" id="cap" min="0" style="width:80px"> Mbit/s (0 = none) · parallel uploads <input type="number" id="par" min="1" max="4" style="width:50px">
· phone timing: hedge <input type="number" id="hw" style="width:60px"> s, stall <input type="number" id="hs" style="width:50px"> s, cold start <input type="number" id="hc" style="width:60px"> s</div>
<div class="row"><button class="out" id="save">Save settings</button><span id="saved" class="muted"></span></div></div>
<h2>2 · Servers</h2><div class="card"><table><thead><tr><th>On</th><th>Server</th><th>Status</th></tr></thead><tbody id="servers"></tbody></table>
<div class="row"><input type="text" id="newsrv" class="mono" size="40" placeholder="https://…"><button class="out" id="add">+ Add a server</button></div></div>
<h2>3 · Sets</h2><div class="card"><div class="muted">Tick each set whose audio may go on Blossom. An unticked set is never pushed and stops being offered to phones (Remove deletes its copies).</div><table><tbody id="sets"></tbody></table></div>
<h2>Push</h2><div class="card"><div class="row"><b id="head"></b></div><div id="prog" class="muted"></div>
<div class="row"><button id="push">Push to Blossom</button><button class="out" id="check">Check servers</button><button class="out" id="again">Push again</button><button class="red" id="remove">Remove from Blossom</button><button class="out" id="stop">Stop</button></div>
<div id="why" class="muted"></div><div id="warn" class="warn"></div></div>
</main><script>
const $=(i)=>document.getElementById(i);let V=null,edit=null
const api=(p,o)=>fetch(p,{method:o?'POST':'GET',headers:o?{'X-Brocast':'1','Content-Type':'application/json'}:{},body:o?JSON.stringify(o):undefined}).then(r=>r.json())
const el=(t,txt,cls)=>{const e=document.createElement(t);if(txt!=null)e.textContent=txt;if(cls)e.className=cls;return e}
const LIC=[['CC0-1.0','CC0'],['CC-BY-4.0','CC BY'],['CC-BY-SA-4.0','CC BY-SA'],['other','Other open licence']]
const dotOf=(w)=>w==='OK'?'ok':/payment|full/.test(w)?'amber':/rate/.test(w)?'cyan':/refuses|refused|unreachable|not public/.test(w)?'redd':'grey'
const HINT={'full':'Server full','refuses-audio':"Won't take audio",'refuses-photos':"Won't take photos",'rate-limited':'Rate-limited: carries on by itself','wants-payment':"Wants payment: Brocast doesn't pay servers",'unreachable':'Unreachable','not-public':'Not public yet','missing':'Missing'}
function cfg(){return edit||(edit=JSON.parse(JSON.stringify(V.config)))}
function draw(){const c=cfg();$('free').checked=c.free;$('attr').value=c.attribution
 const lic=$('lic');lic.replaceChildren();for(const[id,n]of LIC){const s=el('span',n,'chip'+((c.licence===id||(id==='other'&&c.licence&&!LIC.slice(0,3).some(x=>x[0]===c.licence)))?' on':''));s.onclick=()=>{c.licence=id==='other'?(prompt('SPDX id of the open licence','')||''):id;draw()};lic.append(s)}
 $('cstation').value=c.costs.station;$('cprice').value=c.costs.stationPricePerGB??'';$('cblossom').value=c.costs.blossom;$('corder').value=c.costs.order
 $('use').value=c.use;$('per').value=c.serversPerSet;$('remind').value=String(c.remindDays>=30?30:c.remindDays>=7?7:0);$('cap').value=c.uploadMbps;$('par').value=c.parallelPerServer
 $('hw').value=c.phone.hedgeWindowS;$('hs').value=c.phone.stallS;$('hc').value=c.phone.coldStartS
 $('verdict').textContent=V.verdict;const ch=$('chain');ch.replaceChildren();V.order.forEach((n)=>ch.append(el('span',n,n==='Blossom'?'b':'')))
 const tb=$('servers');tb.replaceChildren();c.servers.forEach((s,i)=>{const st=V.servers.find(x=>x.url===s.url);const tr=el('tr');const on=el('input');on.type='checkbox';on.checked=s.on!==false;on.onchange=()=>{s.on=on.checked}
  const td0=el('td');td0.append(on);const w=st?st.word:'not saved';const td2=el('td');td2.append(el('span','',  'dot '+dotOf(w)),el('span',w));if(st&&st.lastError)td2.append(el('div',HINT[st.lastError.kind]||st.lastError.kind,'muted'))
  const rm=el('button','Remove','out');rm.onclick=()=>{c.servers.splice(i,1);draw()};const td3=el('td');td3.append(rm);tr.append(td0,el('td',s.url,'mono'),td2,td3);tb.append(tr)})
 const sb=$('sets');sb.replaceChildren();for(const s of V.sets){const tr=el('tr');const cb=el('input');cb.type='checkbox';cb.checked=c.publish.includes(s.id)||c.publish.includes(s.core)
  cb.onchange=()=>{c.publish=c.publish.filter(x=>x!==s.id&&x!==s.core);if(cb.checked)c.publish.push(s.id)};const td=el('td');td.append(cb)
  const per=Object.values(s.perServer||{});const have=per.length?Math.min(...per):0;const bar=el('div','','bar');const fill=el('i');fill.style.width=(s.chunks?100*have/s.chunks:0)+'%';bar.append(fill)
  const line=s.pushed?(have+' of '+s.chunks+' chunks · '+s.holders.length+' of '+V.servers.filter(x=>x.on).length+' servers'+(s.listed?' · offered':'')+(s.stale?' · visual changed: push again':'')+(!s.publish?' · unticked: Remove to delete':'')):'not pushed'
  const t2=el('td');t2.append(el('div',s.id),el('div',line,'muted'));const t3=el('td');t3.append(bar);tr.append(td,t2,t3);sb.append(tr)}
 const b=V.busy;$('head').textContent=b?(b.op==='push'?'Pushing to '+V.servers.filter(x=>x.on).length+' servers · '+b.done+' of '+b.total+' · '+(b.bytesSent/1e6).toFixed(1)+' MB':b.op+' · '+b.done+' of '+b.total)+(b.stopping?' · stopping':''):(V.lastDone?V.lastDone.op+(V.lastDone.stopped?' stopped':V.lastDone.ok?' done':' failed: '+(V.lastDone.why||''))+' · '+V.lastDone.done+' of '+V.lastDone.total:'Idle')
 const pr=$('prog');pr.replaceChildren();for(const p of V.progress.slice(-6))pr.append(el('div',p.what+' · '+p.server+(p.error?' · '+(HINT[p.error]||p.error)+(p.retryIn?' (again in '+p.retryIn+' s)':''):' ✓'),p.error?'warn':''))
 $('push').disabled=!!b||!V.canPush.ok;$('check').disabled=!!b;$('again').disabled=!!b||!V.missing;$('again').textContent='Push again'+(V.missing?' · '+V.missing+' chunks missing':'');$('remove').disabled=!!b;$('stop').disabled=!b
 $('why').textContent=V.canPush.ok?(V.checkDue?'Check reminder: '+V.checkDue.slice(0,10):''):'Push is off: '+V.canPush.why.join('; ');$('warn').textContent=V.warnings.join(' · ')}
function collect(){const c=cfg();c.free=$('free').checked;c.attribution=$('attr').value;c.costs.station=$('cstation').value;c.costs.stationPricePerGB=$('cprice').value===''?null:Number($('cprice').value);c.costs.blossom=$('cblossom').value;c.costs.order=$('corder').value
 c.use=$('use').value;c.serversPerSet=Number($('per').value);c.remindDays=Number($('remind').value);c.uploadMbps=Number($('cap').value);c.parallelPerServer=Number($('par').value);c.phone={hedgeWindowS:Number($('hw').value),stallS:Number($('hs').value),coldStartS:Number($('hc').value)};return c}
$('save').onclick=async()=>{const r=await api('/api/config',collect());$('saved').textContent=r.ok?'Saved':(r.why||'not saved');if(r.ok){edit=null;await load()}}
$('add').onclick=()=>{const u=$('newsrv').value.trim();if(!/^https:\\/\\//i.test(u)){$('saved').textContent='A server address starts https://';return}cfg().servers.push({url:u,on:true});$('newsrv').value='';draw()}
const click=(p)=>async()=>{if(p==='remove'&&!confirm('Delete every copy from the Blossom servers?'))return;const r=await api('/api/'+p,{});if(!r.ok)$('why').textContent=r.why;load()}
$('push').onclick=click('push');$('check').onclick=click('check');$('again').onclick=click('push-again');$('remove').onclick=click('remove');$('stop').onclick=click('stop')
async function load(){V=await api('/api/status');if(!edit)edit=null;draw()}
load();setInterval(()=>{if(V&&V.busy)load()},2000)
</script></body></html>`
