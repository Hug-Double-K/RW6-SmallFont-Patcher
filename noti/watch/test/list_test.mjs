import fs from 'fs'
const src = fs.readFileSync(process.argv[2], 'utf8')
let js = src.match(/<script>([\s\S]*)<\/script>/)[1].replace(/^import .*$/mg, '').replace('export default', 'globalThis.PAGE =')
const sent = [], term = [], store = {}, timers = []
let now = 1000
globalThis.setTimeout = (f, ms) => { timers.push({ f, at: now + (ms || 0) }); return timers.length }
globalThis.clearTimeout = (id) => { if (timers[id - 1]) timers[id - 1].f = null }
Date.now = () => now
function run(ms) { const end = now + ms; for (;;) { const t = timers.filter(x => x.f && x.at <= end).sort((a, b) => a.at - b.at)[0]; if (!t) break; now = t.at; const f = t.f; t.f = null; f() } now = end }
const conn = { send(o) { sent.push(o.data) } }
const files = {}
globalThis.app = { terminate() { term.push(now) }, getInfo() { return { versionName: '5.9', source: {} } } }
globalThis.interconnect = { instance: () => conn }
globalThis.storage = { get(o) { o.success && o.success(store[o.key]) }, set(o) { store[o.key] = o.value; o.success && o.success() }, delete(o) { delete store[o.key] } }
globalThis.file = { readText(o) { if (files[o.uri] != null) o.success && o.success({ text: files[o.uri] }); else o.fail && o.fail() ; o.complete && o.complete() },
  writeText(o) { files[o.uri] = o.text; o.success && o.success(); o.complete && o.complete() },
  list(o) { o.success && o.success({ fileList: Object.keys(files).filter(k => k.startsWith(o.uri + '/')).map(uri => ({ uri })) }); o.complete && o.complete() },
  mkdir(o) { o.success && o.success(); o.complete && o.complete() }, delete(o) { delete files[o.uri]; o.success && o.success() },
  writeArrayBuffer(o) { files[o.uri] = 'bin'; o.success && o.success(); o.complete && o.complete() }, access(o) { o.fail && o.fail() } }
globalThis.router = { stack: 0, push() { this.stack++; page.onHide() }, back() { if (this.stack > 0) { this.stack--; page.onShow() } else term.push('EXIT') } }; globalThis.vibrator = { vibrate() {} }
globalThis.brightness = { setKeepScreenOn(o) { o && o.complete && o.complete() } }
globalThis.prompt = { showToast() {} }; globalThis.ka = { text: () => 'x', start() {} }
new Function(js)()
const P = globalThis.PAGE
var page; page = Object.assign({}, P, P.private, { $page: {}, from: '' })
for (const k of Object.keys(P)) if (typeof P[k] === 'function') page[k] = P[k].bind(page)
const msg = (nm, s, b) => conn.onmessage({ data: 'Ct000001' + nm + JSON.stringify({ a: '카카오톡', s, b, w: now }) })
// 6.1: 알림 30개 — 처음엔 앞 카드 몇 장만, 목록이 보인 뒤 나머지가 붙음
const DIR = 'internal://mass/rw6noti', META = 'internal://mass/rw6noti_meta'
const idx = []
for (let i = 0; i < 30; i++) {
  const name = String(1733300000100 - i)
  const uri = `${DIR}/${name}.json`
  files[uri] = JSON.stringify({ a: '카카오톡', s: '사람' + (i % 7), b: '내용' + i, w: 1733300000000 })
  idx.push({ name, kind: 'text', uri, a: '카카오톡', s: '사람' + (i % 7), b: '내용' + i, rk: '방' + i, w: 1733300000000 })
}
files[`${META}/index.json`] = JSON.stringify(idx)
files[`${META}/pins.json`] = JSON.stringify({ ['m:' + idx[20].name]: 5 })
const fails = []
// 화면 목록(page.list)이 워치에서 어떤 꼴인지 모르므로 세 가지를 다 흉내 냄 (WATCH=copy|proxy|same)
//  copy  = 넣은 카드의 사본을 가짐(FULL 의 카드와 다른 물체)
//  proxy = 같은 카드를 감싼 것 — '감싼 것을 거쳐 값이 바뀔 때'만 화면이 따라 바뀜(값이 그대로면 안 바뀜)
//  same  = 같은 물체 그대로
// SCREEN = 화면에 실제로 보이는 값 (uri → {gone, badge})
const WATCH = process.env.WATCH || 'copy'
const SCREEN = {}
{ let _l = []
  const see = (o) => { SCREEN[o.uri] = { gone: o.gone, badge: o.badge } }
  const one = (o) => {
    if (WATCH === 'same') { see(o); return o }
    if (WATCH === 'copy') { const c = { ...o }; see(c); return new Proxy(c, { set(t, k, v) { t[k] = v; see(t); return true } }) }
    see(o)
    return new Proxy(o, { set(t, k, v) { const ch = t[k] !== v; t[k] = v; if (ch) see(t); return true } })
  }
  const wrap = (arr) => { const c = arr.map(one); const p0 = c.push.bind(c); c.push = (o) => p0(one(o)); return c }
  Object.defineProperty(page, 'list', { get() { return _l }, set(v) { _l = wrap(v) }, configurable: true }) }
const onScreen = (uri) => (WATCH === 'same' ? (page.list.find((l) => l.uri === uri) || {}) : (SCREEN[uri] || {}))
const chk = (c, m) => { if (!c) fails.push(m) }
page.onInit(); page.onShow(); run(50)
console.log('미리 만든 카드', page.list.length, '모드', page.mode)
chk(page.list.length <= 6, '미리 만들 때 카드가 너무 많음 ' + page.list.length)
chk(page.list[0].pin && page.list[0].uri.indexOf(idx[20].name) > 0, '고정 카드가 맨 위가 아님')
conn.onmessage({ data: 'N' }); run(10)
chk(page.mode === 'list', '없음 답 뒤 목록 아님')
const first = page.list.length
run(3000)
console.log('보인 직후', first, '3초 뒤', page.list.length, '알림', page.notis)
chk(page.list.length === 30 && page.notis === 30, '나머지 카드가 다 안 붙음')
chk(new Set(page.list.map((l) => l.uri)).size === 30, '카드 겹침')
// 순서: 고정 → 나머지는 받은 순서
chk(page.list[1].uri === idx[0].uri && page.list[29].uri === idx[29].uri, '순서가 틀림')
// 하나 지우기 → 목록 다시 읽기(보던 위치 유지 경로)
page.deleteOne(page.list[3], 3); run(500)
chk(page.notis === 29, '지운 뒤 개수')
// 읽기 화면 갔다 돌아옴 → refreshList
page.refreshList(); run(1000)
chk(page.list.length >= 29, '돌아온 뒤 카드가 모자람 ' + page.list.length)
// 읽기 화면에서 하나 지우고 돌아옴(파일·목록 파일에서 빠짐) → 화면 카드가 숨겨져야 함
{ const victim = page.list[7].uri
  delete files[victim]
  files[`${META}/index.json`] = JSON.stringify(JSON.parse(files[`${META}/index.json`]).filter((e) => e.uri !== victim))
  page.refreshList(); run(1000)
  chk(onScreen(victim).gone === true, '읽기 화면에서 지운 카드가 화면에 그대로 남음') }
// 묶인 카드(같은 방 3건)에서 옛 메시지 하나만 지우고 돌아옴 → 화면의 'N개' 표시가 줄어야 함
{ const j = JSON.parse(files[`${META}/index.json`])
  j[10].rk = j[11].rk = j[12].rk = '묶음방'
  files[`${META}/index.json`] = JSON.stringify(j)
  page.refreshList(); run(10); page.applyList(); run(3000)
  const card = page.list.find((l) => l.cnt === 3)
  chk(!!card, '묶인 카드가 안 만들어짐')
  if (card) {
    const old = card.items[2]
    delete files[old]
    files[`${META}/index.json`] = JSON.stringify(JSON.parse(files[`${META}/index.json`]).filter((e) => e.uri !== old))
    page.refreshList(); run(1000)
    chk(onScreen(card.uri).badge === '2개', '묶인 카드의 개수 표시가 화면에서 안 줄어듦: ' + onScreen(card.uri).badge) } }
// 목록에서 '지우기'로 지운 카드도 화면에서 숨겨져야 함
{ const v = page.list[5]; const u = v.uri; page.deleteOne(v, 5); run(100)
  chk(onScreen(u).gone === true, "목록의 '지우기'로 지운 카드가 화면에 남음") }
// 모두 지우기 = 아직 안 붙은 카드의 파일까지 지움
page.applyList(); run(10)
page.deleteAll(); run(500)
const left = Object.keys(files).filter((k) => k.startsWith(DIR + '/'))
chk(left.length === 0, '모두 지우기 뒤 남은 파일 ' + left.length)
const tm = sent.find((d) => d && d.tm)
console.log('시간 줄', tm && tm.tm.slice(0, 60), (tm.tm.match(/fr=\S*/)||[])[0])
chk(tm && / ap=\d+ c=\d+/.test(tm.tm), '시간 줄에 ap/c 없음')
console.log(WATCH, fails.length ? 'X ' + fails.join(' / ') : 'O 모두 통과'); process.exit(fails.length ? 1 : 0)
