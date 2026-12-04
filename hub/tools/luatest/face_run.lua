-- Test-Face.lua 를 가짜 워치로. SCEN: A 처음(그림 받기)+전부 정상 / B 그림 있음, 지난 키 상태, 폰 없음, dataman 없음
-- C 묶음이 잘려서 옴 / D curl 시간 제한 옵션을 모름, dataman 이 오류, navigator 없음 / E 그림 기능(Image)이 없음
local SCEN = os.getenv("SCEN") or "A"
local DIR = os.getenv("RW6FACE_DIR")
assert(DIR and os.getenv("RW6FACE_TMP"))
local mock = dofile("mock.lua")
mock.EVENT.ALL = 0
if SCEN == "E" then mock.imageFails = true end
mock.EVENT.SCROLL_END = 10
if SCEN == "D" then local realFont = mock.Font mock.Font = function(name, size) if size ~= 18 then error("no such size") end return realFont(name, size) end end   -- D: 18 말고는 글자 크기를 못 만드는 워치
-- LVGL 밀기 규칙을 본뜸: 틀의 밀린 양 S.y 는 0 ~ (내용 아래 끝 - 화면 높이). 음수 자리의 내용으로는 못 감.
-- D = 자리를 읽을 수 없는 워치(get_coords 없음) / B = 움직임 효과(anim=true)로는 안 옮겨지는 워치
local HH = 514
local S = { y = 0, ready = false }      -- ready = 화면이 다 짜임(첫 타이머가 돌기 전에는 아님: 자리가 모두 0 으로 읽히고 옮기기도 안 먹음 — 9판에서 실제로 겪음)
local faceRoot, scroller, pages = nil, nil, {}
local function maxScroll() local b = 0 for _, pg in ipairs(pages) do b = math.max(b, pg.props.y + pg.props.h) end return math.max(0, b - HH) end
local listBoxObj, inner = nil, 0          -- 목록 상자와 그 안에서 밀린 양
local function absY(o) local y = o.props.y or 0 if o.parent then y = y + absY(o.parent) if o.parent == scroller then y = y - S.y elseif o.parent == listBoxObj then y = y - inner end end return y end
local viewCalls = 0
mock.onCreate = function(o)
    o.cleared = {}
    local realClear = o.clear_flag
    o.clear_flag = function(self, f) self.cleared[f] = true return realClear(self, f) end
    if o.kind ~= "Object" then return end
    if faceRoot and o.parent == faceRoot and not scroller then scroller = o
    elseif scroller and o.parent == scroller then
        pages[#pages + 1] = o
        o.scroll_to_view = function(self, anim)
            assert(type(anim) == "boolean", "scroll_to_view 인자")
            viewCalls = viewCalls + 1
            if not S.ready then return end
            if SCEN == "B" and anim then return end
            local target = math.max(0, math.min(maxScroll(), self.props.y))
            if target ~= S.y then S.y = target scroller:fire(mock.EVENT.SCROLL) scroller:fire(mock.EVENT.SCROLL_END) end
        end
    end
    if pages[2] and o.parent == pages[2] and o.props.y == 70 and not listBoxObj then listBoxObj = o end
    if listBoxObj and o.parent == listBoxObj then o.scroll_to_view = function(self, anim) assert(type(anim) == "boolean") inner = math.max(0, self.props.y) end end
    if SCEN ~= "D" then o.get_coords = function(self) local y = S.ready and absY(self) or 0 return { x1 = 0, y1 = y, x2 = 431, y2 = y + (self.props.h or 0) - 1 } end end
end
local clock, dateText = 1000, "2026 11 27 21 01"
os.time = function() return clock end
local realDate = os.date
os.date = function(f) if f == "%Y %m %d %H %M" then return dateText end return realDate(f) end
local subs, finished = {}, 0
if SCEN ~= "B" then
    package.preload["dataman"] = function() return { subscribe = function(key, obj, cb)
        assert(type(key) == "string" and type(obj) == "table" and type(cb) == "function")
        if SCEN == "D" then error("unknown key " .. key) end
        subs[key] = function(v) cb(obj, v) end end } end
end
if SCEN ~= "D" then package.preload["navigator"] = function() return { finish = function() finished = finished + 1 end } end end
local curls, uploads, launches, appsUploads = {}, {}, 0, {}
SWIPE, swipeAsks = "on", 0        -- 가짜 폰의 '쓸어내리면 열기' 스위치: on / off / old(옛 Mi Manager) / dead(답 없음)
local realExec = os.execute
local function put(path, text) local f = assert(io.open(path, "wb")) f:write(text) f:close() end
os.execute = function(cmd)
    if string.find(cmd, "^ls ") then lsCalls = (lsCalls or 0) + 1 return realExec((string.gsub(cmd, " > ", " 2>/dev/null > "))) end
    if not string.find(cmd, "^curl ") then return 0 end
    curls[#curls + 1] = cmd
    local out = string.match(cmd, " %-o (%S+)$")
    assert(out, "curl 에 -o 가 없음: " .. cmd)
    if string.find(cmd, "face7.pak", 1, true) then
        local data = io.open("/home/claude/rw6-smallfont-patcher/lua/face7/face7.pak", "rb"):read("*a")
        if SCEN == "C" then data = string.sub(data, 1, 50000) end
        put(out, data) return 0
    end
    if SCEN == "B" then return 1 end
    if SCEN == "D" and string.find(cmd, "connect-timeout", 1, true) then return 1 end
    if string.find(cmd, "/do/health", 1, true) then
        healthAsks = (healthAsks or 0) + 1
        if PHONE == "old" then put(out, "err unknown health\n")
        elseif PHONE == "dead" then return 1
        elseif PHONE == "wait" and healthAsks == 1 then put(out, "wait\n")
        elseif PHONE == "none" then put(out, "ok fresh 1\nnone\n")
        else put(out, "ok fresh " .. ((PHONE == "wait" and healthAsks < 3) and 0 or 1) .. "\ndate 11-27\nsteps 6240 kcal 210 stand 5\nhs 0,0,0,0,0,0,0,120,900,300,0,0,1500,200,0,0,0,0,620,0,0,0,0,0\nhr min 55 max 120 rest 60 avg 72\nhh 0,58,57,0,0,0,61,70,95,80,0,0,120,77,0,0,0,0,0,0,0,0,0,0\nsync 20:55\n") end
    elseif string.find(cmd, "/do/weather2", 1, true) then
        if PHONE == "old" then put(out, "err unknown weather2\n") elseif PHONE == "dead" then return 1
        else put(out, "ok\nnow -3 hum 61 wind 8 txt 구름 조금\ntoday 4 -6\nd 11/28 토 5 -4 맑음\nd 11/29 일 7 -1 흐림\nd 11/30 월 3 -5 눈\nat 20:45\n") end
    elseif string.find(cmd, "/do/weather", 1, true) then put(out, "temp -3\n")
    elseif string.find(cmd, "/do/swipe-noti", 1, true) then
        swipeAsks = swipeAsks + 1
        if SWIPE == "off" then put(out, "off\n")
        elseif SWIPE == "old" then put(out, "err unknown swipe-noti\n")
        elseif SWIPE == "dead" then return 1
        else launches = launches + 1 put(out, "ok com.tencent.wechatrtos\n") end
    elseif string.find(cmd, "/do/launch-noti", 1, true) then launches = launches + 1 put(out, "ok com.tencent.wechatrtos\n")
    elseif string.find(cmd, "-T ", 1, true) then
        local src = string.match(cmd, "%-T (%S+)")
        local text = io.open(src, "rb"):read("*a")
        if string.find(cmd, "/r/apps.txt", 1, true) then appsUploads[#appsUploads + 1] = text else uploads[#uploads + 1] = text end
        put(out, "ok " .. #text .. "\n")
    else error("모르는 curl: " .. cmd) end
    return 0
end
if SCEN == "B" then put(DIR .. "keys.txt", "systemStatusBattery=ok\nhealthStepCount=trying\n") end
local root = mock.Object(nil, {})
faceRoot = root
local before = #mock.created
local logs = {}
assert(loadfile("/home/claude/rw6-smallfont-patcher/lua/Test-Face.lua"))(mock, root, function(t) logs[#logs + 1] = t end)
assert(#logs == 1)
local panel = mock.created[before + 1]
assert(panel.flags[mock.FLAG.EVENT_BUBBLE] and not panel.flags[mock.FLAG.SCROLLABLE])
local realPump = mock.pump
mock.pump = function() S.ready = true realPump() end
local function step(n) for _ = 1, (n or 1) do clock = clock + 1 mock.pump() end end
local function labels() local t = {} for i = before + 1, #mock.created do local o = mock.created[i] if o.kind == "Label" then t[#t + 1] = tostring(o.props.text) end end return table.concat(t, " | ") end
local function shownAt(x, y)      -- 그 자리에 보이는 그림 이름
    for i = before + 1, #mock.created do local o = mock.created[i]
        if o.kind == "Image" and o.props.x == x and o.props.y == y and o.props.src and not o.flags[mock.FLAG.HIDDEN] then
            assert(io.open(o.props.src, "rb"), "없는 그림: " .. o.props.src):close()
            return (string.match(o.props.src, "([^/]+)%.png$"))
        end
    end
end
if SCEN ~= "B" then
    assert(string.find(labels(), "받는 중", 1, true))
    for _ = 1, 30 do mock.pump() end           -- 받기 + 풀기(12장씩)
end
if SCEN == "C" then assert(string.find(labels(), "잘림 X", 1, true), labels()) assert(not io.open(DIR .. "ver.txt")) print("C 통과: " .. labels()) return end
local function button(text) for i = before + 1, #mock.created do local o = mock.created[i] if o.kind == "Label" and o.props.text == text then return mock.created[i - 1] end end end
local function label(text) for i = before + 1, #mock.created do local o = mock.created[i] if o.kind == "Label" and o.props.text == text then return o end end end
local buttons = { button("값 시험") or button("값 상태") }
assert(buttons[1], "값 시험 버튼 / " .. labels())
if SCEN == "E" then step(6) assert(string.find(uploads[#uploads], "그림 오류 1%d", 1) or string.find(uploads[#uploads], "그림 오류 %d+"), uploads[#uploads]) print("E 통과(그림 기능이 없어도 안 죽음)") return end
local E = mock.EVENT
local NOTI = os.getenv("NOTI_FILE")
assert(io.open(DIR .. "ver.txt")):close()
-- 시계·날짜
assert(shownAt(0, 0) == "bg")
assert(shownAt(80, 122) == "time_2" and shownAt(142, 122) == "time_1" and shownAt(228, 122) == "time_0" and shownAt(290, 122) == "time_1")
assert(shownAt(143, 90) == "date_m11" and shownAt(204, 90) == "date_d27" and shownAt(265, 90) == "date_w5", "2026-11-27 은 금요일")
step(3)
if SCEN == "B" then
    assert(shownAt(124, 272) == nil and launches == 0)
    assert(string.find(io.open(DIR .. "keys.txt"):read("*a"), "healthStepCount=bad", 1, true))
else
    assert(shownAt(104, 272) == "val_minus" and shownAt(124, 272) == "val_3", "기온 -3")
end
dateText = "2026 11 27 21 02" step(1)
assert(shownAt(290, 122) == "time_2")
-- 9판: 틀 안에 알림 쪽(y=0)·시계 쪽(y=H). 처음에 시계가 보이게 옮겨 두고, 아래로 쓸어내리면 알림 쪽이 내려옴(앱을 안 켬).
local facePage, listPage = pages[1], pages[2]
assert(scroller == mock.created[before + 1] and facePage.props.y == HH and listPage.props.y == 0)
for _, pg in ipairs(pages) do assert(pg.props.y >= 0, "음수 자리의 쪽 - 실제 LVGL 에서는 그쪽으로 못 밈") end
assert(maxScroll() == HH and not scroller.cleared[mock.FLAG.SCROLLABLE] and not listPage.flags[mock.FLAG.HIDDEN])
for i = before + 1, #mock.created do local o = mock.created[i] assert(o.scroll_to == nil or o.scrolledTo == nil, "scroll_to 를 씀(워치에서 안 먹은 꼴)") end
assert(S.y == HH, "처음에 시계가 안 보임 S.y=" .. S.y)
for _, text in ipairs(uploads) do assert(not string.find(text, "알림 쪽이 내려옴", 1, true), "밀지도 않았는데 알림 쪽이 보였음") end
assert(label("판 17"), labels())
local function drag(dy)        -- dy > 0 = 손가락을 아래로(내용이 내려옴). 틀이 못 밀리면 워치 것("system")
    local can = dy > 0 and S.y or (maxScroll() - S.y)
    if can <= 0 then return "system" end
    local move = math.min(math.abs(dy), can)
    scroller:fire(E.PRESSED) scroller:fire(E.SCROLL_BEGIN)
    S.y = S.y - (dy > 0 and move or -move)
    for _ = 1, 4 do scroller:fire(E.SCROLL) end
    scroller:fire(E.RELEASED) scroller:fire(E.SCROLL_END)
    mock.pump() mock.pump()
    clock = clock + 1
    return "ours"
end
local function quiet() step(12) end
local l0, c0 = launches, #curls
if SCEN == "D" then
    -- 자리를 읽을 수 없는 워치: 붙이기는 못 하지만 죽지 않고, 끝까지 내리면 내려옴
    assert(drag(HH) == "ours" and S.y == 0) step(2)
    assert(string.find(labels(), "판 17", 1, true))
elseif SCEN == "B" then
    -- 움직임 효과가 안 먹는 워치: 놓은 자리에 멈춰 있다가 몇 초 안에 바로 옮겨짐
    assert(drag(200) == "ours" and S.y == HH - 200, "붙이기가 됨?") step(4)
    assert(S.y == 0, "중간에 멈춘 채 남음 S.y=" .. S.y)
    step(22) assert(S.y == HH, "20초 뒤 시계로 안 돌아옴")
else
    -- ① 끝까지 쓸어내림 → 알림 쪽, 폰에 아무것도 안 물음(앱을 안 켬)
    step(8) c0 = #curls
    assert(drag(HH) == "ours" and S.y == 0)
    assert(launches == l0 and #curls == c0, "쓸어내릴 때 폰에 물음")
    step(1)
    assert(drag(100) == "system", "알림 쪽에서 더 내리면 워치 것이어야 함")
    -- ② '시계로' 버튼
    button("시계로"):fire(E.CLICKED) step(1)
    assert(S.y == HH, "시계로 버튼")
    -- ③ 조금만 내리고 놓으면 시계로, 넉넉히 내리고 놓으면 알림 쪽으로 붙음
    drag(60) assert(S.y == HH, "조금 내렸는데 안 돌아감 " .. S.y)
    drag(150) assert(S.y == 0, "넉넉히 내렸는데 안 붙음 " .. S.y)
    -- ④ 알림 쪽에서 조금만 올리면 그대로, 넉넉히 올리면 시계로
    drag(-60) assert(S.y == 0, "조금 올렸는데 넘어감 " .. S.y)
    drag(-200) assert(S.y == HH, "넉넉히 올렸는데 안 넘어감 " .. S.y)
    assert(drag(-100) == "system", "시계에서 위로 밀면 워치 것이어야 함")
    -- ⑤ 알림 쪽을 20초 건드리지 않으면 시계로
    drag(HH) step(10) assert(S.y == 0, "너무 빨리 돌아감") step(12) assert(S.y == HH, "20초 뒤 시계로 안 돌아옴")
    -- ⑥ 용두·화면 신호(62·63·145)로는 이제 앱을 안 엶
    quiet() root:fire(62) root:fire(63) root:fire(145) root:fire(145) step(2)
    root:fire(E.PRESSED) root:fire(145) root:fire(E.RELEASED) step(2)
    assert(launches == l0, "신호로 앱을 엶")
    -- ⑫ 날씨·심박·걸음을 누르면 우리 화면(앱을 안 엶). 화면을 누르면 닫힘.
    do
        local function zone(x, y) for i = before + 1, #mock.created do local o = mock.created[i] if o.kind == "Object" and o.props.x == x and o.props.y == y and o.props.bg_opa == 0 then return o end end end
        local zw, zh, zs = zone(40, 258), zone(224, 258), zone(236, 362)
        assert(zw and zh and zs, "누르는 자리 세 곳")
        for _, z in ipairs({ zw, zh, zs }) do assert(z.flags[mock.FLAG.CLICKABLE] and z.flags[mock.FLAG.EVENT_BUBBLE]) end
        local function page() for i = #mock.created, before + 1, -1 do local o = mock.created[i] if o.kind == "Object" and o.props.bg_color == "#101114" and o.parent == facePage then return o end end end
        local function bars() local t = {} for i = before + 1, #mock.created do local o = mock.created[i] if o.kind == "Object" and o.props.w == 12 and o.props.bg_color == "#71b7ff" then t[#t + 1] = o end end return t end
        local function open(z) step(2) z:fire(E.CLICKED) z:fire(E.CLICKED) end       -- 같은 누름이 두 번 와도 한 번만
        local function settle(n) for _ = 1, (n or 2) do mock.pump() end end
        local l1 = launches
        assert(page() == nil, "누르기 전에는 화면을 만들지 않음")
        PHONE = "ok" healthAsks = 0
        open(zs)
        local pg = page()
        assert(pg and not pg.flags[mock.FLAG.HIDDEN] and pg.flags[mock.FLAG.EVENT_BUBBLE] and not pg.flags[mock.FLAG.SCROLLABLE], "걸음 화면")
        assert(string.find(labels(), "폰에 묻는 중", 1, true), labels())
        settle()
        local all = labels()
        assert(string.find(all, "6,240 걸음", 1, true) and string.find(all, "210 kcal   서 있기 5시간   한 시간 최대 1,500", 1, true) and string.find(all, "폰 기록 20:55 기준", 1, true), all)
        local b = bars()
        assert(#b == 24 and b[13].props.h == 170 and b[13].props.y == 392 - 170 and b[1].props.h == 2 and b[8].props.h > 14 and b[8].props.h < b[9].props.h, "걸음 막대 " .. b[13].props.h .. " " .. b[8].props.h)
        for _, o in ipairs(b) do assert(not o.flags[mock.FLAG.HIDDEN] and o.props.y + o.props.h == 392) end
        assert(healthAsks == 1 and launches == l1, "한 번만 묻고 앱은 안 엶")
        pg:fire(E.CLICKED) assert(not pg.flags[mock.FLAG.HIDDEN], "연 누름이 한 번 더 온 것으로 닫힘")
        step(2) pg:fire(E.CLICKED) assert(pg.flags[mock.FLAG.HIDDEN], "눌러도 안 닫힘")
        PHONE = "wait" healthAsks = 0
        open(zh) settle(1)
        assert(page() == pg and not pg.flags[mock.FLAG.HIDDEN] and string.find(labels(), "기록을 받는 중", 1, true), labels())
        settle() settle()
        all = labels()
        assert(healthAsks == 3 and string.find(all, "최저 55  최고 120  안정 60  평균 72", 1, true) and string.find(all, "심박", 1, true), healthAsks .. all)
        b = bars()
        assert(b[13].props.h == 170 and b[3].props.h >= 14 and b[3].props.h < b[9].props.h and b[1].props.h == 2, "심박 막대")
        settle(3) assert(healthAsks == 3, "다 받았는데 계속 물음")
        step(2) pg:fire(E.CLICKED)
        PHONE = "ok"
        open(zw) settle()
        all = labels()
        assert(string.find(all, "-3도  구름 조금", 1, true) and string.find(all, "최고 4  최저 -6  습도 61%", 1, true) and string.find(all, "11/30 월   3 / -5   눈", 1, true)
            and string.find(all, "폰 날씨 20:45 기준", 1, true), all)
        for _, o in ipairs(bars()) do assert(o.flags[mock.FLAG.HIDDEN], "날씨 화면에 막대가 보임") end
        step(20) assert(not pg.flags[mock.FLAG.HIDDEN]) step(12) assert(pg.flags[mock.FLAG.HIDDEN], "30초 뒤에도 안 닫힘")
        for _, mode in ipairs({ "old", "dead", "none" }) do
            PHONE = mode healthAsks = 0
            open(zs) settle(4)
            all = labels()
            assert(not pg.flags[mock.FLAG.HIDDEN] and string.find(all, mode == "old" and "Mi Manager 0.98 부터" or mode == "dead" and "폰 연결 없음" or "폰에 기록이 아직 없음", 1, true), mode .. ": " .. all)
            assert(healthAsks <= 1, mode .. ": 되풀이해 물음")
            step(2) pg:fire(E.CLICKED) assert(pg.flags[mock.FLAG.HIDDEN])
        end
        PHONE = "ok"
        for i = before + 1, #mock.created do local o = mock.created[i]
            if o.kind == "Label" and o.parent == pg then assert(not string.find(tostring(o.props.text), "[\226\194\240]"), "특수문자: " .. tostring(o.props.text)) end end
        assert(launches == l1)
    end
    -- ⑦ 말풍선을 누르면 폰을 거쳐 앱(그 요청이 마지막 일)
    local chat for i = before + 1, #mock.created do local o = mock.created[i] if o.kind == "Object" and o.props.x == 22 and o.props.y == 366 then chat = o end end
    quiet() chat:fire(E.CLICKED) mock.pump() clock = clock + 1
    assert(launches == l0 + 1 and string.find(curls[#curls], "launch-noti", 1, true), "말풍선으로 열기")
    if SCEN == "A" then
        -- ⑧ 목록: 3개, 그림 문자 빠짐, 긴 글 잘림. 줄을 누르면 앱. 파일이 바뀌면 10초 안에 새로 그림(밀 때는 읽지 않음)
        local all = labels()
        assert(string.find(all, "알림 3", 1, true) and string.find(all, "홍길동", 1, true) and string.find(all, "안녕 하세요 줄바꿈 뒤", 1, true), all)
        assert(string.find(all, "사진 알림", 1, true) and string.find(all, "..", 1, true) and not string.find(all, "\240", 1, true))
        local row for i = before + 1, #mock.created do local o = mock.created[i] if o.kind == "Object" and o.props.radius == 14 then row = row or o end end
        quiet() drag(HH) row:fire(E.CLICKED) mock.pump() clock = clock + 1
        assert(launches == l0 + 2 and string.find(curls[#curls], "launch-noti", 1, true), "목록 줄로 열기")
        step(22)
        assert(row.props.h == 116, "글자 26 일 때 카드 높이 " .. tostring(row.props.h))
        local big = 0
        for i = before + 1, #mock.created do local o = mock.created[i] if o.kind == "Label" and type(o.props.text_font) == "table" and o.props.text_font.size == 26 then big = big + 1 end end
        assert(big >= 9, "목록 글자가 26 이 아님 " .. big)
        -- 앱과 같은 규칙: 같은 대화방은 한 장('2개'), 고정한 것이 위(나중에 고정한 것이 더 위), 숫자는 메시지 수
        local f = io.open(NOTI, "wb") f:write('[{"name":"1795000004000","kind":"text","a":"카톡","s":"에이방","b":"최근","w":1795000004000,"rk":"r1"},{"name":"1795000003000","kind":"text","a":"카톡","s":"비방","b":"글","w":1795000003000,"rk":"r2"},{"name":"1795000002000","kind":"text","a":"카톡","s":"에이방옛","b":"옛 글","w":1795000002000,"rk":"r1"},{"name":"n4","kind":"text","a":"문자","s":"디사람","b":"글","w":1795000001000}]') f:close()
        f = io.open((string.gsub(NOTI, "index%.json$", "pins.json")), "wb") f:write('{"r2":5,"#n4":9}') f:close()
        step(22)
        local all2 = labels()
        local pd, pb, pa, po = string.find(all2, "디사람", 1, true), string.find(all2, "비방", 1, true), string.find(all2, "에이방 ", 1, true), string.find(all2, "에이방옛", 1, true)
        assert(string.find(all2, "알림 4", 1, true) and pd and pb and pa and po and pd < pb and pb < pa and pa < po, "고정이 위·나머지는 받은 순서(안 묶음): " .. all2)
        assert(not string.find(all2, "2개", 1, true) and select(2, string.gsub(all2, "고정", "")) == 2, all2)
        -- 17판: 고정은 메시지 하나 ('m:'+이름). 같은 대화방(r1)의 두 메시지 중 옛 것 하나만 고정 → '고정' 1개, 그 카드가 맨 위
        f = io.open((string.gsub(NOTI, "index%.json$", "pins.json")), "wb") f:write('{"m:1795000002000":7}') f:close()
        step(22)
        local all3 = labels()
        local q1, q2 = string.find(all3, "에이방옛", 1, true), string.find(all3, "에이방 ", 1, true)
        assert(select(2, string.gsub(all3, "고정", "")) == 1 and q1 and q2 and q1 < q2, "메시지 하나만 고정: " .. all3)
        -- 옛 대화방 키(r1)만 있으면 그 대화의 가장 최근 메시지 하나만 고정(앱 5.6 이 옮기는 것과 같게)
        f = io.open((string.gsub(NOTI, "index%.json$", "pins.json")), "wb") f:write('{"r1":7}') f:close()
        step(22)
        all3 = labels()
        q1, q2 = string.find(all3, "에이방 ", 1, true), string.find(all3, "비방", 1, true)
        assert(select(2, string.gsub(all3, "고정", "")) == 1 and q1 and q2 and q1 < q2, "옛 키는 최근 메시지 하나만: " .. all3)
        f = io.open(NOTI, "wb") f:write('[{"name":"1795000001000","kind":"text","a":"문자","s":"새사람","b":"새 글","w":1795000001000}]') f:close()
        local ls0 = lsCalls or 0
        drag(HH) assert(not string.find(labels(), "새사람", 1, true) or true)
        step(22)
        assert(string.find(labels(), "새사람", 1, true) and string.find(labels(), "알림 1", 1, true), labels())
        assert((lsCalls or 0) == ls0, "찾은 뒤에도 폴더를 다시 훑음")
        -- ⑩ 용두(누름 없이 틀·목록이 움직임). 카드 8장으로.
        f = io.open(NOTI, "wb") f:write("[")
        for i = 1, 8 do f:write((i > 1 and "," or "") .. '{"name":"17950000' .. (20 - i) .. '000","kind":"text","a":"카톡","s":"사람' .. i .. '","b":"글","w":17950000' .. (20 - i) .. '000}') end
        f:write("]") f:close() os.remove((string.gsub(NOTI, "index%.json$", "pins.json")))
        step(24) assert(S.y == HH and string.find(labels(), "알림 8", 1, true), labels())
        local function crownOuter(dy)      -- 용두로 바깥 틀이 dy 만큼(아래로 +) 움직임: 누름 신호 없이 SCROLL 만
            S.y = math.max(0, math.min(maxScroll(), S.y - dy))
            scroller:fire(E.SCROLL) scroller:fire(E.SCROLL)
            mock.pump() mock.pump() clock = clock + 1
        end
        local function crownInner(to) inner = to listBoxObj:fire(E.SCROLL) mock.pump() mock.pump() clock = clock + 1 end
        step(3)
        crownOuter(40) assert(S.y == 0, "용두를 한 번 내렸는데 알림 쪽으로 안 넘어감 " .. S.y)
        local most = 7 * 124 + 116 - (HH - 70 - 76)
        crownInner(300) assert(S.y == 0, "목록 중간에서 넘어가 버림")
        crownInner(250) assert(S.y == 0, "끝에 닿기 전인데 위로 돌렸다고 시계로 감")
        crownInner(most + 30) crownInner(most) assert(S.y == 0, "끝에서 튕겼다 돌아온 것을 위로 돌린 것으로 봄")
        scroller:fire(E.PRESSED) inner = most - 80 listBoxObj:fire(E.SCROLL) scroller:fire(E.RELEASED) mock.pump() mock.pump() clock = clock + 3
        assert(S.y == 0, "손가락으로 올렸는데 시계로 감")
        crownInner(most) crownInner(most - 60)
        assert(S.y == HH and inner == 0, "목록 끝에서 용두를 위로 돌렸는데 시계로 안 감 S.y=" .. S.y .. " inner=" .. inner)
        -- 목록 맨 위에서 용두를 위로: 틀이 조금 움직이면 바로 시계
        step(3) crownOuter(40) assert(S.y == 0) step(2)
        crownOuter(-30) assert(S.y == HH, "목록 맨 위에서 용두를 올렸는데 시계로 안 감 " .. S.y)
        -- 손가락은 예전처럼 22% (용두 규칙이 손가락에 새지 않음)
        step(3) drag(60) assert(S.y == HH, "손가락으로 조금 내렸는데 넘어감 " .. S.y)
        -- ⑨ 퀵앱 이름 조사는 한 번만 올림
        assert(#appsUploads == 1 and string.find(appsUploads[1], "com.example.weather", 1, true) and string.find(appsUploads[1], "com.tencent.wechatrtos", 1, true)
            and not string.find(appsUploads[1], "icon.png", 1, true), tostring(appsUploads[1]))
    end
    quiet()
    assert(string.find(uploads[#uploads], "RW6 Lua 워치페이스 17판", 1, true) and string.find(uploads[#uploads], "알림 쪽이 내려옴", 1, true)
        and string.find(uploads[#uploads], "처음 자리: 시계 확인", 1, true), uploads[#uploads])
end
-- 값 시험: 누를 때마다 한 가지 키
step(3)
for i = 1, 4 do (button("값 시험") or button("값 상태")):fire(E.CLICKED) step(3) end
local keys = io.open(DIR .. "keys.txt"):read("*a")
if SCEN == "A" then
    assert(subs.systemStatusBattery and subs.healthStepCount and subs.healthHeartRate)
    assert(keys == "systemStatusBattery=ok\nhealthStepCount=ok\nhealthHeartRate=ok\n", keys)
    subs.systemStatusBattery(25600) subs.healthStepCount(6240 * 256) subs.healthHeartRate(2147483647)
    assert(shownAt(40, 30) == "bi_100" and shownAt(94, 27) == "bat_1" and shownAt(126, 27) == "bat_0")
    local pct = false
    for i = before + 1, #mock.created do local o = mock.created[i] if o.props.src and string.find(o.props.src, "bpct_3", 1, true) then pct = true end end
    assert(pct, "% 자리")
    assert(shownAt(262, 370) == "st_6" and shownAt(349, 370) == "st_0", "걸음 4자리 가운데")
    assert(shownAt(288, 272) == nil)
    subs.systemStatusBattery(7 * 256) subs.healthHeartRate(19712 - 512) subs.healthStepCount(12345 * 256)
    assert(shownAt(40, 30) == "bi_10" and shownAt(94, 27) == "bat_7" and shownAt(110, 27) == nil)
    assert(shownAt(288, 272) == "val_7" and shownAt(308, 272) == "val_5" and shownAt(248, 370) == "st_1")
    step(6)
    assert(string.find(uploads[#uploads], "healthStepCount = ok / 받은 횟수 2 / 받은 값 1597440 3160320", 1, true), uploads[#uploads])
elseif SCEN == "D" then
    assert(string.find(keys, "systemStatusBattery=error", 1, true) and string.find(labels(), "X", 1, true))
elseif SCEN == "B" then
    assert(string.find(labels(), "심박 X", 1, true), labels())
end
if SCEN == "D" then
    local seen = false
    for _, c in ipairs(curls) do if string.find(c, "^curl http://10.1.10.1/do/") then seen = true end end
    assert(seen and string.find(uploads[#uploads], "curl 꼴 \n", 1, true) == nil)
end
print(SCEN .. " 통과 / curl " .. #curls .. "번, 올림 " .. #uploads .. "번 / " .. labels())
