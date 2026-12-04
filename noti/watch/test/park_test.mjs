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
page.onInit(); page.onShow(); run(100)
conn.onmessage({ data: 'A' }); msg('1733300000001', '엄마', '첫째'); run(300)
console.log('1:', page.mode, page.cur.sender, page.cur.parts && JSON.stringify(page.cur.parts).slice(0,40))
run(60000); console.log('비켜 둔 뒤:', page.mode)
page.onHide(); run(20000); page.onShow(); msg('1733300000002', '아빠', '둘째'); run(300)
console.log('2:', page.mode, page.cur.sender, page.cur.name)
// 경우 B: 화면이 도착 화면인 채로 숨었다가(5초 안에 꺼짐) 새 알림
run(1000); page.onHide(); run(500); page.onShow(); msg('1733300000003', '동생', '셋째'); run(300)
console.log('3:', page.mode, page.cur.sender, page.cur.name)
// 경우 C: 목록을 만진 뒤 비켜 둠 → 새 알림
run(60000); page.listTouch(); page.onHide(); run(20000); page.onShow(); msg('1733300000004', '친구', '넷째'); run(300)
console.log('4(목록 만진 뒤):', page.mode, page.cur.sender, page.cur.name)

const fails = []
const chk = (c, m) => { if (!c) fails.push(m) }
// 경우 4 고침 확인: 목록 만진 뒤 숨으면 browsing 풀려 새 알림이 뜸
chk(page.mode === 'arrive' && page.cur.sender === '친구', '4: 목록 만진 뒤 숨었다 온 새 알림이 안 뜸')
// 경우 5: 도착 화면에서 눌러 읽기 화면 → 30초 뒤 화면 꺼짐(숨음) → 새 알림
run(500); page.openCur(); run(30000); msg('1733300000005', '형', '다섯째'); run(1000)
console.log('5(읽기 화면 위):', page.mode, page.cur.sender, '쌓인 화면', router.stack)
chk(page.mode === 'arrive' && page.cur.sender === '형' && router.stack === 0, '5: 읽기 화면이 남아 새 알림이 가려짐')
// 경우 6: 막 연 읽기 화면(3초)에서는 그대로 둠
page.openCur(); run(3000); msg('1733300000006', '누나', '여섯째'); run(500)
chk(router.stack === 1, '6: 막 연 읽기 화면을 닫아 버림')
router.back(); run(60000)
// 경우 7: 비켜 둔 목록에 사진만 옴
page.onHide(); run(5000); page.onShow(); conn.onmessage({ data: 'Cj000001' + '1733300000007' + '/9j/AAAA' }); run(500)
console.log('7(사진):', page.mode, page.cur.name, page.cur.img)
chk(page.mode === 'arrive' && page.cur.name === '1733300000007', '7: 목록에 비켜 둔 앱에 사진이 와도 안 뜸')
chk(!term.includes('EXIT'), '앱을 뒤로 가다 끝내 버림')
console.log(fails.length ? 'X ' + fails.join(' / ') : 'O 모두 통과'); process.exit(fails.length ? 1 : 0)
