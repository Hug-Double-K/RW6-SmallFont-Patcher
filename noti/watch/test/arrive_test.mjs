// 6.2: 누가 열었는지 화면 이름으로 가리기 (index = 직접 누름, arrive = 폰이 알림 때문에 엶)
import fs from 'fs'
const src = fs.readFileSync(process.argv[2], 'utf8')
const js = src.match(/<script>([\s\S]*)<\/script>/)[1].replace(/^import .*$/mg, '').replace('export default', 'globalThis.PAGE =')
let now = 1000, timers = []
globalThis.setTimeout = (f, ms) => { timers.push({ f, at: now + (ms || 0) }); return timers.length }
globalThis.clearTimeout = (id) => { if (timers[id - 1]) timers[id - 1].f = null }
Date.now = () => now
function run(ms) { const end = now + ms; for (;;) { const t = timers.filter(x => x.f && x.at <= end).sort((a, b) => a.at - b.at)[0]; if (!t) break; now = t.at; const f = t.f; t.f = null; f() } now = end }
const store = {}, files = {}
let term = [], backs = 0, depth = 1, conn
globalThis.app = { terminate() { term.push(now) }, getInfo() { return { source: {} } } }
globalThis.interconnect = { instance: () => conn }
globalThis.storage = { get(o) { setTimeout(() => o.success && o.success(store[o.key]), 5) }, set(o) { store[o.key] = o.value; o.success && o.success() }, delete(o) { delete store[o.key] } }
globalThis.file = { readText(o) { setTimeout(() => { if (files[o.uri] != null) o.success && o.success({ text: files[o.uri] }); else o.fail && o.fail(); o.complete && o.complete() }, 20) },
  writeText(o) { files[o.uri] = o.text; o.success && o.success(); o.complete && o.complete() },
  list(o) { o.success && o.success({ fileList: Object.keys(files).filter(k => k.startsWith(o.uri + '/')).map(uri => ({ uri })) }); o.complete && o.complete() },
  mkdir(o) { o.success && o.success(); o.complete && o.complete() }, delete(o) { delete files[o.uri]; o.success && o.success() },
  writeArrayBuffer(o) { files[o.uri] = 'bin'; o.success && o.success(); o.complete && o.complete() }, access(o) { o.fail && o.fail() } }
globalThis.router = { push() {}, back() { backs++ }, getLength() { return depth } }
globalThis.vibrator = { vibrate() {} }; globalThis.brightness = { setKeepScreenOn(o) { o && o.complete && o.complete() } }
globalThis.prompt = { showToast() {} }; globalThis.ka = { text: () => 'x', start() {} }
const DIR = 'internal://mass/rw6noti', META = 'internal://mass/rw6noti_meta'
const idx = []
for (let i = 0; i < 20; i++) { const name = String(1733300000100 - i), uri = `${DIR}/${name}.json`; files[uri] = '{}'; idx.push({ name, kind: 'text', uri, a: '카톡', s: 's' + i, b: 'b' + i, rk: 'r' + i }) }
files[`${META}/index.json`] = JSON.stringify(idx)
function open(pageName) {
  timers = []; term = []; backs = 0
  conn = { sent: [], send(o) { this.sent.push(o.data) } }
  new Function(js)()
  const P = globalThis.PAGE
  const page = Object.assign({}, P, P.private, { $page: { name: pageName, path: '/' + pageName }, from: '' })
  for (const k of Object.keys(P)) if (typeof P[k] === 'function') page[k] = P[k].bind(page)
  page.onInit(); page.onShow()
  return page
}
const fails = [], chk = (c, m) => { if (!c) fails.push(m) }
const msg = (nm) => conn.onmessage({ data: 'Ct000001' + nm + JSON.stringify({ a: '카톡', s: '엄마', b: '안녕', w: now }) })

// 1) 처음(aOK 없음) 직접 누름: 예전처럼 기다림 → N 오면 목록
let p = open('pages/index'); run(100)
chk(p.mode === 'wait', '1: aOK 없을 때 기다리지 않음')
conn.onmessage({ data: 'N' }); run(10); chk(p.mode === 'list', '1: N 뒤 목록 아님')
// 2) 폰이 arrive 로 엶: 목록 안 보이고 알림 기다림, aOK 적힘
p = open('pages/arrive'); run(300)
chk(p.mode === 'wait', '2: arrive 인데 목록이 먼저 뜸'); chk(store.aOK === '1', '2: aOK 안 적힘')
msg('1733300000200'); run(500); chk(p.mode === 'arrive' && p.cur.sender === '엄마', '2: 알림 안 뜸')
run(1000); chk(p.mode === 'arrive', '2: 3초 전에 목록으로 바뀜')
// 3) aOK 있는 워치에서 직접 누름: 폰 답 없이 바로 목록
p = open('pages/index'); run(60)
chk(p.mode === 'list', '3: 바로 목록 아님 (' + p.mode + ')')
run(3000); chk(p.list.length === 21, '3: 카드가 다 안 붙음 ' + p.list.length)
const tm = conn.sent.find((d) => d && d.tm); chk(tm && /,P pre=/.test(tm.tm) && / d=1 /.test(tm.tm), '3: 시간 줄 ' + (tm && tm.tm.slice(0, 50)))
// 4) 앱이 살아 있는데 arrive 가 위에 겹침: 바로 물러나고, 끝내지 않음, 연결을 가로채지 않음
const live = open('pages/index'); run(100); const liveHandler = conn.onmessage
depth = 2
const ex = open('pages/arrive'); run(50)
chk(backs === 1, '4: 물러나지 않음'); chk(conn.onmessage === undefined || conn.onmessage === liveHandler, '4: 연결을 가로챔')
ex.onHide(); ex.onDestroy(); chk(term.length === 0, '4: 겹친 화면이 앱을 끝냄')
depth = 1
// 5) getLength 가 없는 워치: 죽지 않음
delete globalThis.router.getLength; p = open('pages/arrive'); run(100); chk(p.mode === 'wait', '5: getLength 없을 때')
console.log(fails.length ? 'X ' + fails.join(' / ') : 'O 모두 통과'); process.exit(fails.length ? 1 : 0)
