const fs = require('fs')
const src = fs.readFileSync(process.argv[2], 'utf8')
const i = src.indexOf('  onMsg(d) {'), j = src.indexOf('\n  },\n', i)
const body = src.slice(i, j + 4).trim().replace(/^onMsg/, 'function').replace(/,\s*$/, '')
let done = {}, receiving = {}, needS = false, gotSetting = true, maxSave = 40, waitTimer = null, tNone = 0, how = ''
const got = []
const page = { mode: 'list', alert: {}, ack(n) { got.push('ack ' + n) }, gotText(n, j) { got.push(['t', n, j]) }, gotImage(n, k, d) { got.push(['i', n, k, d]) }, needSetting() {}, ready() {}, applyList() {}, trim() {}, showList() {} }
eval('page.onMsg = ' + body)
const ok = (c, m) => { if (!c) { console.error('실패: ' + m); process.exit(1) } }
for (const [f, kind] of [['text', 't'], ['jpg', 'i'], ['png', 'i'], ['huge', 'i']]) {
  got.length = 0; done = {}; receiving = {}
  const want = fs.readFileSync(f + '.txt', 'utf8')
  const lines = fs.readFileSync(f + '.out', 'utf8').split('\n').filter((x) => x).filter((x) => x[0] === 'C')
  for (const l of lines) page.onMsg(l)
  const r = got.find((g) => Array.isArray(g))
  ok(r && r[0] === kind && r[1] === '1700000000123', f + ' 받음')
  ok((kind === 't' ? r[2] : r[3]) === want, f + ' 내용 같음')
  ok(got.includes('ack 1700000000123'), f + ' 받음 확인')
  // 같은 것 다시 → 다시 받음 확인만
  got.length = 0; for (const l of lines) page.onMsg(l)
  ok(!got.find((g) => Array.isArray(g)) && got.includes('ack 1700000000123'), f + ' 중복은 받음 확인만')
  if (lines.length > 2) { // 순서 어긋남 → 버림, 처음부터 다시 오면 받음
    got.length = 0; done = {}; receiving = {}
    page.onMsg(lines[0]); page.onMsg(lines[2]); page.onMsg(lines[1])
    ok(!got.find((g) => Array.isArray(g)), f + ' 순서 어긋나면 안 받음')
    for (const l of lines) page.onMsg(l)
    ok(got.find((g) => Array.isArray(g)), f + ' 다시 보내면 받음')
  }
  console.log('O', f, lines.length + '조각')
}
// 옛 형식 줄은 무시
got.length = 0; page.onMsg('00E1700000000123{"a":1}'); ok(got.length === 0, '옛 형식 무시')
console.log('모두 통과')
