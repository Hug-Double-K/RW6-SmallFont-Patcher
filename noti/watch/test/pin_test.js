// 5.6 고정 시험: index.ux 의 실제 함수 글을 잘라 그대로 돌림
const fs = require('fs')
const src = fs.readFileSync(process.argv[2], 'utf8')
const dsrc = fs.readFileSync(process.argv[3], 'utf8')
const cut = (s, a, b) => { const i = s.indexOf(a); const j = s.indexOf(b, i); if (i < 0 || j < 0) throw new Error('못 찾음 ' + a); return s.slice(i, j) }
const top = cut(src, 'function pinKey(e)', 'let idxWaiters')
const apply = cut(src, '  applyList() {', src.includes('  fillRest() {') ? '  // 목록이 보인 뒤' : '  scrollToTop() {')
let FULL = [], FIRST = 999, restTimer = null, tAp = 0
let PINS = {}, maxSave = 40, PIN_KEEP = 30, IDX = null, pinsSig = ''
const fmtTime = (w) => w ? 'T' + w : ''
eval(top.replace(/^function (\w+)/gm, 'var $1 = function $1'))
const page = { alert: { fs: 26, group: true }, mode: 'x', report() {}, fillRest() {}, list: [] }
eval('page.applyList = function ' + apply.trim().replace(/^applyList/, '').replace(/,\s*$/, ''))
let reportTm = () => {}
function msg(name, rk, b) { return { name, rk, uri: `internal://mass/rw6noti/${name}.json`, kind: 'text', a: '카톡', s: rk, b } }
// 최신이 앞: 민수 3개, 영희 2개
IDX = [msg('1700000000005', 'k|민수', '다섯'), msg('1700000000004', 'k|영희', '넷'), msg('1700000000003', 'k|민수', '셋'), msg('1700000000002', 'k|민수', '둘'), msg('1700000000001', 'k|영희', '하나')]
const ok = (c, m) => { if (!c) { console.error('실패: ' + m); process.exit(1) } }
// 1) 민수의 '셋' 하나만 고정
PINS = { 'm:1700000000003': 100 }
page.applyList()
const L = page.list.map((li) => `${li.pin ? '[고정]' : ''}${li.b}${li.badge ? '(' + li.badge + ')' : ''}`).join(' / ')
console.log('묶기 켬:', L)
ok(page.list[0].pin && page.list[0].b === '셋' && page.list[0].cnt === 1, '고정 카드는 그 메시지 하나')
ok(page.list.filter((li) => li.pin).length === 1, '다른 민수 메시지는 고정 안 됨')
const minsu = page.list.find((li) => !li.pin && li.s === 'k|민수'); ok(minsu && minsu.cnt === 2 && minsu.b === '다섯', '민수 나머지 2개는 묶임')
ok(page.notis === 5, '개수는 메시지 수')
// 2) 묶기 끔
page.alert.group = false; page.applyList()
console.log('묶기 끔:', page.list.map((li) => `${li.pin ? '[고정]' : ''}${li.b}`).join(' / '))
ok(page.list.length === 5 && page.list[0].b === '셋' && page.list.filter((li) => li.pin).length === 1, '묶기 끔도 하나만')
page.alert.group = true
// 3) 옛 고정(대화방 키) → 그 대화의 가장 최근 메시지 하나로
IDX[3].rk = ''  // 대화방 키가 없는 알림(옛 키 = '#이름')
PINS = { 'k|영희': 50, '#1700000000002': 60 }
ok(pinsMigrate(IDX) === true, '옮김')
console.log('옮긴 고정:', JSON.stringify(PINS))
ok(PINS['m:1700000000004'] === 50 && PINS['m:1700000000002'] === 60 && Object.keys(PINS).length === 2, '옛 키 옮기기')
ok(pinsMigrate(IDX) === false, '두 번째는 안 바꿈')
IDX[3].rk = 'k|민수'
PINS = { 'k|없는방': 9 }; pinsMigrate(IDX); ok(Object.keys(PINS).length === 0, '없는 방의 옛 키는 버림')
// 4) 보관: 고정한 메시지는 보관 수와 따로
maxSave = 2; PINS = { 'm:1700000000001': 1 }
const kept = keepList(IDX).map((e) => e.b); console.log('보관(최대 2):', kept.join(' '))
ok(kept.includes('하나') && kept.length === 3, '가장 오래된 고정 메시지도 남음')
maxSave = 40
// 5) 읽기 화면: 한 메시지를 열면 그 메시지 키, 방 전체를 열면 넘겨 받은 키
const initPin = cut(dsrc, '  initPin() {', "  // '고정' = ")
const nameOfUri = (u) => (u || '').replace(/^.*\//, '').replace(/\.[a-z]+$/, '')
function detailPk(uri, room, pk) {
  const d = { uri, room, pk, pinned: null }
  const readPins = (cb) => cb({ 'm:1700000000003': 1 })
  const file = { readText() {} }
  eval('d.initPin = function ' + initPin.trim().replace(/^initPin/, '').replace(/,\s*$/, ''))
  d.initPin(); return d
}
let d = detailPk('internal://mass/rw6noti/1700000000003.json', '', 'k|민수'); ok(d.pk === 'm:1700000000003' && d.pinned === true, '한 메시지 열기(옛 키가 넘어와도)')
d = detailPk('internal://mass/rw6noti/1700000000005.json', '', 'm:1700000000005'); ok(d.pinned === false, '다른 민수 메시지는 고정 아님')
d = detailPk('internal://mass/rw6noti/1700000000005.json', 'k|민수', 'm:1700000000005'); ok(d.pk === 'm:1700000000005', '방 전체 열기 = 최근 메시지 키')
d = detailPk('internal://mass/rw6noti/1700000000005.jpg', '', ''); ok(d.pk === 'm:1700000000005', '사진 알림')
console.log('통과')
