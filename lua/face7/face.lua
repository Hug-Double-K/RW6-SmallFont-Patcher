-- DK_07(물결)을 Lua 워치페이스로 옮기는 첫 시험판. 패처 목록의 'Test-Face'로 실행(설치 없음).
-- 하는 일: 그림 묶음을 한 번 받아 풀고, 시간·날짜를 그리고, 용두를 돌리면(어느 쪽이든) 폰을 거쳐 RW6 알림을 연다.
-- 워치에서 이미 돈 기능만 씀: 화면 물체·그림(Image, 깔려 있는 Lua 워치페이스와 같은 꼴)·신호 듣기·타이머·파일·curl.
-- 아직 워치에서 안 돌려 본 것은 사용자가 버튼을 누를 때만, 한 번에 하나씩, 부르기 직전에 기록을 남기고 부른다:
--   '값 시험' = dataman.subscribe(키, 물체, 함수) 한 가지 키. 나가기는 화면 길게 누르기(워치페이스 바꾸기)로 — 사용자 확인 2026-11-27
local lvgl, root, log, mode = ...
local FACE_VER = 17
-- 같은 파일을 두 가지로 씀: 패처 목록의 Test-Face(시험 버튼 있음) / 정식 워치페이스(lua/face7/main.lua 가 "face" 로 부름: 버튼 없음, 스스로 새 판 확인)
local isFace = (mode == "face")
local FACE_BASE = "https://raw.githubusercontent.com/Hug-Double-K/RW6-SmallFont-Patcher/main/lua/face7/"
local W, H = 432, 514
local font = lvgl.Font("MiSans-Medium", 18)
local phone = "http://10.1.10.1"
local PAK_VER = "1"
local PAK_URL = "https://raw.githubusercontent.com/Hug-Double-K/RW6-SmallFont-Patcher/main/lua/face7/face7.pak"

local function safe(fn, ...)
    local ok, a, b = pcall(fn, ...)
    if ok then return a, b end
    return nil
end
local function readAll(path, limit)
    local file = io.open(path, "rb")
    if not file then return nil end
    local value = safe(function() return file:read(limit or "*a") end)
    file:close()
    return value
end
local function writeAll(path, text)
    local file = io.open(path, "wb")
    if not file then return false end
    local ok = pcall(function() file:write(text) end)
    file:close()
    return ok
end
local function now() return safe(os.time) or 0 end
local startTime = now()

---------------------------------------------------------------- 그림을 둘 곳
local dir = safe(os.getenv, "RW6FACE_DIR")
local function canWrite(prefix)
    return writeAll(prefix .. "probe", "1") and readAll(prefix .. "probe", 8) == "1"
end
if not dir then
    dir = "/data/rw6face/"
    if not canWrite(dir) then
        safe(os.execute, "mkdir -p /data/rw6face")
        if not canWrite(dir) then
            dir = "/data/rw6face_"
            if not canWrite(dir) then dir = "/tmp/rw6face_" end
        end
    end
end
local tmp = safe(os.getenv, "RW6FACE_TMP") or "/tmp/"

---------------------------------------------------------------- 기록 (폰으로 올릴 것)
local notes, events = {}, {}
local uploadAt = nil            -- 이 시각이 되면 기록을 폰으로 올림
local function note(text)
    if #notes >= 60 then table.remove(notes, 1) end
    notes[#notes + 1] = "+" .. (now() - startTime) .. "s " .. text
end
local keyOrder = { "systemStatusBattery", "healthStepCount", "healthHeartRate" }
local keyTitle = { systemStatusBattery = "배터리", healthStepCount = "걸음", healthHeartRate = "심박" }
local keyState, keyRaw, keyCount = {}, {}, {}
local function loadKeys()
    local text = readAll(dir .. "keys.txt", 2000) or ""
    for key, state in string.gmatch(text, "([%w_]+)=(%a+)") do keyState[key] = state end
end
local function saveKeys()
    local out = {}
    for _, key in ipairs(keyOrder) do if keyState[key] then out[#out + 1] = key .. "=" .. keyState[key] end end
    writeAll(dir .. "keys.txt", table.concat(out, "\n") .. "\n")
end
local curlOpts, phoneSeen = nil, "아직 안 물어봄"
if isFace then curlOpts = "--connect-timeout 2 -m 5 " end   -- 이 워치의 curl 이 아는 옵션(2026-11-27 확인). 정식판은 옵션 없는 꼴(오래 멈출 수 있음)을 쓰지 않음
local imageErrors = 0
local lastAnswer = ""
local swipeStateText = nil
local function buildReport()
    local lines = { "== RW6 Lua 워치페이스 " .. FACE_VER .. "판 (" .. tostring(safe(os.date, "%m-%d %H:%M:%S")) .. ") ==",
        "그림 폴더 " .. dir .. " / 그림 오류 " .. imageErrors .. " / curl 꼴 " .. tostring(curlOpts) .. " / 폰 " .. phoneSeen,
        "마지막 열기 답: " .. lastAnswer .. " / 밀기 " .. tostring(swipeStateText and swipeStateText() or ""), "", "[값 키]" }
    for _, key in ipairs(keyOrder) do
        lines[#lines + 1] = key .. " = " .. tostring(keyState[key]) .. " / 받은 횟수 " .. (keyCount[key] or 0) .. " / 받은 값 "
            .. table.concat(keyRaw[key] or {}, " ")
    end
    lines[#lines + 1] = ""
    lines[#lines + 1] = "[한 일]"
    for _, text in ipairs(notes) do lines[#lines + 1] = text end
    lines[#lines + 1] = ""
    lines[#lines + 1] = "[화면 신호: 최근] " .. table.concat(events, " ")
    return table.concat(lines, "\n") .. "\n"
end

---------------------------------------------------------------- 폰과 말하기
local function curlRaw(arguments, respName)
    local resp = tmp .. (respName or "rw6-face-resp.txt")
    os.remove(resp)
    safe(os.execute, "curl " .. arguments .. " -o " .. resp)
    local got = readAll(resp, 300) or ""
    os.remove(resp)
    return got
end
-- 폰이 없을 때 오래 멈추지 않게 시간 제한을 붙인다. 워치의 curl이 그 옵션을 모르면 옵션 없이.
local function askPhone(path)
    if curlOpts == nil then
        local got = curlRaw("--connect-timeout 2 -m 5 " .. phone .. path)
        if #got > 0 then curlOpts = "--connect-timeout 2 -m 5 " return got end
        got = curlRaw(phone .. path)
        if #got > 0 then curlOpts = "" end
        return got
    end
    return curlRaw(curlOpts .. phone .. path)
end
local function uploadReport()
    local path = tmp .. "rw6-face.txt"
    if not writeAll(path, buildReport()) then return false end
    local got = curlRaw((curlOpts or "") .. "-T " .. path .. " " .. phone .. "/r/face.txt")
    return string.match(got, "^ok") ~= nil
end

---------------------------------------------------------------- 화면 바탕
-- 화면 전체를 덮되(아래 깔린 패처 버튼이 눌리지 않게) 신호는 위로 넘긴다 → 길게 누르기 등 워치 기본 동작이 살아 있게.
-- 2026-11-27 사용자 결정: 용두는 안 써도 됨. 화면을 위에서 아래로 내리면 기본 알림 센터처럼 우리 알림을 보여 주기.
-- 방법: 시계 화면을 '위아래로 밀리는 틀' 안에 넣고 그 바로 위(y = -H)에 알림 쪽을 둔다 → 아래로 밀면 알림 쪽이 내려옴(앱을 켜지 않으니 바로 보임).
-- 틀이 스스로 밀릴 수 있는 동안에는 그 밀기가 워치(기본 알림 목록)로 넘어가지 않을 것으로 기대 — 워치에서 확인 필요.
local scroller = lvgl.Object(root, { x = 0, y = 0, w = W, h = H, border_width = 0, pad_all = 0, radius = 0, bg_color = "#071B33" })
if lvgl.FLAG.EVENT_BUBBLE then scroller:add_flag(lvgl.FLAG.EVENT_BUBBLE) end
-- 7판(2026-11-29): 아래로 밀기는 워치가 먼저 가져가 기본 알림 센터를 내림(6판에서 확인) → 틀은 밀리지 않게 하고 알림 쪽은 숨김.
-- 대신 '밀거나 용두를 돌린 뒤' 폰을 거쳐 RW6 알림 앱을 엶(아래 '밀기 → RW6 알림').
-- 9판(2026-11-30): Test-Swipe 로 확인 — 위쪽에 실제 내용이 있는 틀이면 아래로 쓸어내릴 때 우리 쪽이 내려온다(틀 설정은 기본값 그대로).
-- 알림 쪽을 y=0, 시계 쪽을 y=H 에 두고 처음에 시계 쪽이 보이게 밀어 둔다. 자리 옮기기는 워치에서 된 꼴 <쪽>:scroll_to_view() 만 씀(scroll_to 는 안 먹었음).
local LIST_ON = true
local SWIPE_OPEN = false      -- '밀거나 용두를 돌린 뒤 폰을 거쳐 앱 열기'(7·8판)는 끔: 이제 쓸어내리면 목록이 바로 내려옴
local scrollNotes = {}
local function constant(group, name)          -- lvgl.<group>.<name> 이 있으면 그 값 (없으면 nil)
    return safe(function() return lvgl[group][name] end)
end
local function tryFlag(object, name, on)
    local flag = constant("FLAG", name)
    if flag == nil then scrollNotes[#scrollNotes + 1] = name .. " 없음" return end
    local ok = pcall(function() if on then object:add_flag(flag) else object:clear_flag(flag) end end)
    scrollNotes[#scrollNotes + 1] = name .. (ok and (on and " 켬" or " 끔") or " X")
end
local function trySet(object, key, group, name)
    local value = constant(group, name)
    if value == nil then scrollNotes[#scrollNotes + 1] = group .. "." .. name .. " 없음" return end
    local ok = pcall(function() object:set { [key] = value } end)
    scrollNotes[#scrollNotes + 1] = key .. (ok and " O" or " X")
end
trySet(scroller, "scrollbar_mode", "SCROLLBAR_MODE", "OFF")
local panel = lvgl.Object(scroller, { x = 0, y = H, w = W, h = H, border_width = 0, pad_all = 0, radius = 0, bg_color = "#071B33" })
panel:clear_flag(lvgl.FLAG.SCROLLABLE)
if lvgl.FLAG.EVENT_BUBBLE then panel:add_flag(lvgl.FLAG.EVENT_BUBBLE) end
local listPage = lvgl.Object(scroller, { x = 0, y = 0, w = W, h = H, border_width = 0, pad_all = 0, radius = 0, bg_color = "#101114" })
listPage:clear_flag(lvgl.FLAG.SCROLLABLE)
if not LIST_ON then listPage:add_flag(lvgl.FLAG.HIDDEN) end
if lvgl.FLAG.EVENT_BUBBLE then listPage:add_flag(lvgl.FLAG.EVENT_BUBBLE) end
-- 시계 쪽의 화면 위 y (0 = 시계가 보임, H = 알림 쪽이 보임). 못 읽으면 nil. (get_coords 는 Test-Swipe 에서 워치가 받아들인 꼴)
local function topOf(object)
    local value = safe(function()
        local a, b = object:get_coords()
        if type(a) == "table" then return a.y1 or a.y or a[2] end
        if type(b) == "number" then return b end
        return nil
    end)
    if type(value) == "number" then return value end
    return nil
end
local function panelTop()
    local a, b = topOf(panel), topOf(scroller)
    if a == nil then return nil end
    return a - (b or 0)
end
-- 화면이 다 짜였는지: 두 쪽의 y 차이가 H 여야 함. (9판 실수: 짜이기 전에는 둘 다 0 으로 읽혀 '시계가 보임'으로 잘못 알았고, 알림 쪽이 먼저 보였음)
local function laidOut()
    local a, b = topOf(panel), topOf(listPage)
    if a == nil or b == nil then return nil end
    return a - b == H
end
local function goPage(object, anim)
    return pcall(function() object:scroll_to_view(anim and true or false) end)
end
local side, placed, placeTries = "clock", false, 0     -- 지금 멈춰 있는 쪽 / 처음 자리(시계)를 맞췄는지
local lastTouch, snapAt, snapCount = 0, nil, 0
local statusLabel
local function setStatus(text)
    if statusLabel then statusLabel:set { text = text } end
end
local function image(x, y, name)
    local object = safe(function() return panel:Image { x = x, y = y } end)
    if not object then imageErrors = imageErrors + 1 return nil end
    if name and not pcall(function() object:set { src = dir .. name .. ".png" } end) then imageErrors = imageErrors + 1 end
    return object
end

---------------------------------------------------------------- 숫자 칸
local function slots(prefix, x, y, w, count)
    local group = { prefix = prefix, x = x, w = w, count = count, images = {}, shown = {} }
    for i = 1, count do
        group.images[i] = image(x + (i - 1) * w, y, nil)
        if group.images[i] then group.images[i]:add_flag(lvgl.FLAG.HIDDEN) end
        group.shown[i] = false
    end
    return group
end
-- text: 숫자 글자(음수는 '-'), align: "r" 오른쪽 / "l" 왼쪽 / "c" 가운데. text 가 nil 이면 비움.
local function show(group, text, align)
    text = text or ""
    if #text > group.count then text = string.sub(text, -group.count) end
    local offset = 0
    if align == "r" then offset = (group.count - #text) * group.w
    elseif align == "c" then offset = ((group.count - #text) * group.w) // 2 end
    for i = 1, group.count do
        local object, ch = group.images[i], string.sub(text, i, i)
        if object then
            if ch == "" then
                if group.shown[i] ~= false then object:add_flag(lvgl.FLAG.HIDDEN) group.shown[i] = false end
            else
                local x = group.x + offset + (i - 1) * group.w
                local want = (ch == "-" and "minus" or ch) .. "@" .. x
                if group.shown[i] ~= want then
                    pcall(function()
                        object:set { x = x }
                        object:set { src = dir .. group.prefix .. "_" .. (ch == "-" and "minus" or ch) .. ".png" }
                    end)
                    if group.shown[i] == false then object:clear_flag(lvgl.FLAG.HIDDEN) end
                    group.shown[i] = want
                end
            end
        end
    end
end
local function single(x, y)       -- 그림 한 장짜리 칸 (이름이 바뀔 때만 다시 그림)
    local slot = { object = image(x, y, nil), name = false }
    if slot.object then slot.object:add_flag(lvgl.FLAG.HIDDEN) end
    return slot
end
local function showOne(slot, name)
    if not slot.object or slot.name == name then return end
    if not name then slot.object:add_flag(lvgl.FLAG.HIDDEN) slot.name = false return end
    pcall(function() slot.object:set { src = dir .. name .. ".png" } end)
    if slot.name == false then slot.object:clear_flag(lvgl.FLAG.HIDDEN) end
    slot.name = name
end

---------------------------------------------------------------- 값 (시계·날짜는 os.date, 나머지는 받은 값)
local face = nil
local values = {}            -- battery / steps / heart / temp (숫자 또는 nil)
local function weekday(y, m, d)   -- 0 = 일요일 (계산으로 — 워치의 %w 지원 여부를 모르므로)
    local t = { 0, 3, 2, 5, 0, 3, 5, 1, 4, 6, 2, 4 }
    if m < 3 then y = y - 1 end
    return (y + y // 4 - y // 100 + y // 400 + t[m] + d) % 7
end
local batteryLevels = { 5, 10, 20, 30, 40, 50, 60, 70, 80, 90, 100 }
local lastMinute = nil
local function drawClock(force)
    if not face then return end
    local text = safe(os.date, "%Y %m %d %H %M") or ""
    local y, mo, d, h, mi = string.match(text, "^(%d+) (%d+) (%d+) (%d+) (%d+)")
    if not y then return end
    if not force and lastMinute == text then return end
    lastMinute = text
    show(face.hour, h, "l")
    show(face.minute, mi, "l")
    showOne(face.month, "date_m" .. tonumber(mo))
    showOne(face.day, "date_d" .. tonumber(d))
    showOne(face.week, "date_w" .. weekday(tonumber(y), tonumber(mo), tonumber(d)))
end
local function whole(value)
    if type(value) ~= "number" then return nil end
    return string.format("%d", math.floor(value + 0.5))
end
local function drawValues()
    if not face then return end
    local battery = values.battery
    if battery and battery >= 0 and battery <= 100 then
        local text = whole(battery)
        local level = 100
        for _, p in ipairs(batteryLevels) do if battery <= p then level = p break end end
        showOne(face.batteryIcon, "bi_" .. level)
        show(face.battery, text, "l")
        showOne(face.batteryPct, "bpct_" .. #text)
    else
        showOne(face.batteryIcon, "bi_100") show(face.battery, nil) showOne(face.batteryPct, nil)
    end
    show(face.steps, values.steps and values.steps >= 0 and values.steps <= 99999 and whole(values.steps) or nil, "c")
    show(face.heart, values.heart and values.heart > 0 and values.heart < 256 and whole(values.heart) or nil, "l")
    show(face.temp, values.temp and whole(values.temp) or nil, "r")
end

---------------------------------------------------------------- 값 받기 (dataman — 사용자가 누를 때만 새 키를 시험)
local dataman = nil
local valueName = { systemStatusBattery = "battery", healthStepCount = "steps", healthHeartRate = "heart" }
local function onValue(key, raw)
    keyCount[key] = (keyCount[key] or 0) + 1
    local list = keyRaw[key] or {}
    keyRaw[key] = list
    if #list < 6 then list[#list + 1] = tostring(raw) end
    if keyCount[key] <= 2 and not uploadAt then uploadAt = now() + 5 end      -- 처음 받은 값은 폰으로 알려 줌
    if type(raw) ~= "number" then return end
    local value = raw
    if raw == 2147483647 then value = nil                                  -- 값 없음
    else value = raw // 256 end      -- 값은 256배로 옴 (워치 확인 2026-11-27: 배터리 24064 = 94)
    values[valueName[key]] = value
    pcall(drawValues)
end
-- 한 가지 키를 듣기 시작. 부르기 전에 '시험 중'이라고 적어 두므로, 여기서 워치가 재시작되면 다음부터 그 키는 건너뜀.
local function subscribe(key)
    if not dataman then dataman = safe(require, "dataman") end
    if type(dataman) ~= "table" or type(dataman.subscribe) ~= "function" then keyState[key] = "none" return "dataman 없음" end
    keyState[key] = "trying"
    saveKeys()
    local ok, err = pcall(dataman.subscribe, key, panel, function(_, raw) onValue(key, raw) end)
    keyState[key] = ok and "ok" or "error"
    saveKeys()
    note("값 듣기 " .. key .. " -> " .. (ok and "O" or ("X " .. tostring(err))))
    return ok and "O" or "X"
end

---------------------------------------------------------------- 용두 → RW6 알림 (폰을 거쳐서)
local crownOn = true
local lastPair, lastLaunch = -100, -100        -- 62·63 한 쌍이 온 때 / 마지막으로 연 때
local armed, tickCount, lastNoiseTick, lastTickTime = true, 0, 0, nil
local lastStamp, lastStampCount = nil, 0
-- 밀기·용두로 여는 것은 폰(Mi Manager '쓸어내리면 RW6 알림 열기' 스위치)이 정함: /do/swipe-noti 의 답이 off 면 60초 동안 묻지 않음.
-- 폰이 답이 없을 때도 60초 쉼(밀 때마다 몇 초씩 멈추지 않게). 옛 Mi Manager(0.96 이하)는 swipe-noti 를 몰라 launch-noti 로 바꿔 씀.
local eventNames = {}
pcall(function() for k, v in pairs(lvgl.EVENT) do eventNames[v] = tostring(k) end end)
local SWIPE_PATH, TAP_PATH = "/do/swipe-noti", "/do/launch-noti"
local swipePath, swipeOffUntil, swipeState = SWIPE_PATH, -100, "아직 안 물어봄"
swipeStateText = function() return swipeState end
local lastDir, lastDirAt = nil, ""          -- 밀기 방향값(기록만; 가릴 수 있는지 알아보는 중)
local launchCount = 0
local function launchNow(path)
    -- '열어 줘'는 이 함수의 맨 마지막 일. 이 뒤에 오래 걸리는 일을 하면 워치가 재시작됨(2026-11-27 사고).
    lastAnswer = string.gsub(askPhone(path), "%s+", " ")
    if path == TAP_PATH and swipePath == SWIPE_PATH then return end
    if string.find(lastAnswer, "^off") then swipeOffUntil = now() + 60 swipeState = "폰에서 끔"
    elseif string.find(lastAnswer, "^err unknown") then swipePath = TAP_PATH swipeState = "옛 Mi Manager(늘 켬)"
    elseif #lastAnswer == 0 or lastAnswer == " " then swipeOffUntil = now() + 60 swipeState = "폰 답 없음"
    else swipeState = "켬" end
end
local function requestLaunch(why, path)
    local t = now()
    if t - lastLaunch < 8 then return end
    lastLaunch = t
    armed = false
    launchCount = launchCount + 1
    note("열기 요청 (" .. why .. ") 직전 신호: " .. table.concat(events, " ", math.max(1, #events - 5)) .. " / 방향값 " .. tostring(lastDir) .. lastDirAt .. " / 지난 답 " .. tostring(lastAnswer) .. " / 밀기 " .. swipeState)
    if launchCount <= 12 then uploadAt = t + 20 end          -- 기록 올리기는 처음 12번까지만(평소엔 워치페이스를 멈추지 않게)
    local target = path or TAP_PATH
    __rw6FaceLaunch = lvgl.Timer { period = 40, repeat_count = 1, cb = function() __rw6FaceLaunch = nil launchNow(target) end }
end
-- 밀기 방향값: 조사 1(Test-Crown)에서 워치가 받아들인 꼴 그대로(lvgl.indev.get_act():get_gesture_dir()). 기록만 함.
local function readDir(tag)
    local value = safe(function()
        local indev = lvgl.indev
        local act = indev and indev.get_act and indev.get_act()
        return act and act:get_gesture_dir()
    end)
    if value ~= nil then lastDir, lastDirAt = value, "@" .. tag end
    return value
end
-- 8판(2026-11-29): 손가락으로 밀 때는 62·63 이 안 오고 '누름(P) → 145 → 뗌(R)'만 옴(7판 기록). 용두와 규칙을 따로 둠.
-- 손가락: 누른 동안 145(화면이 움직임)가 왔고, 뗄 때 읽은 밀기 방향값이 '아래'일 때만 엶 → 좌우·위로 밀 때는 안 엶.
-- 방향값이 이 워치에서 제대로 나오는지는 모름 → 밀 때마다(처음 10번) 값을 적어 폰으로 올림.
local DIR_DOWN = safe(function() return lvgl.DIR.BOTTOM end) or 8          -- LVGL: 왼쪽 1, 오른쪽 2, 위 4, 아래 8
local pressAt, pressDir, pressMoves, pressNames, swipeNotes = nil, nil, 0, {}, 0
local quietNames = {}           -- 그리기 등 자주 오는 신호는 이름 기록에서 뺌
local function otherName(code)
    local known = quietNames[code]
    if known == nil then
        local name = eventNames and eventNames[code] or tostring(code)
        if string.find(name, "DRAW") or string.find(name, "COVER") or string.find(name, "REFR") or string.find(name, "SIZE")
            or string.find(name, "STYLE") or string.find(name, "LAYOUT") or string.find(name, "HIT") or string.find(name, "CHILD") then name = false end
        quietNames[code] = name
        known = name
    end
    return known
end
local EV_PRESSED, EV_RELEASED = lvgl.EVENT.PRESSED, lvgl.EVENT.RELEASED
local function onEvent(code)
    -- 누름(P)·뗌(R)도 기록만 함: 터치와 용두를 62·63 만으로 가를 수 있는지 알아보려고(더 빨리 열기 위한 조사)
    local shown = (code == EV_PRESSED and "P") or (code == EV_RELEASED and "R") or nil
    if not shown and code ~= 62 and code ~= 63 and code ~= 145 and code ~= 149 then
        if pressAt then local name = otherName(code) if name then pressNames[name] = (pressNames[name] or 0) + 1 end end   -- 누른 동안 온 다른 신호 이름(조사용)
        return
    end
    local t = now()
    lastNoiseTick = tickCount
    local stamp = (shown or code) .. "@" .. (t - startTime)
    if lastStamp == stamp then
        lastStampCount = lastStampCount + 1
        events[#events] = stamp .. "x" .. lastStampCount
    else
        if #events >= 80 then table.remove(events, 1) end
        events[#events + 1] = stamp
        lastStamp, lastStampCount = stamp, 1
    end
    if code == EV_PRESSED then
        pressAt, pressMoves, pressNames = t, 0, {}
        pressDir = readDir("P")
        return
    end
    if code == EV_RELEASED then
        local dir = readDir("R")
        if not pressAt then return end
        local moved, held = pressMoves, t - pressAt
        pressAt = nil
        if moved == 0 or held > 4 then return end              -- 톡 누른 것(화면이 안 움직임)이나 오래 누른 것은 밀기가 아님
        swipeNotes = swipeNotes + 1
        if swipeNotes <= 10 then
            local names = {}
            for name, count in pairs(pressNames) do if #names < 8 then names[#names + 1] = name .. "x" .. count end end
            note("밀기 " .. swipeNotes .. ": 뗄 때 방향값 " .. tostring(dir) .. " (누를 때 " .. tostring(pressDir) .. ", 아래=" .. tostring(DIR_DOWN) .. ") / 145 " .. moved .. "번 / 다른 신호 " .. table.concat(names, " "))
            uploadAt = uploadAt or (t + 6)
        end
        if SWIPE_OPEN and dir == DIR_DOWN and armed and face and t >= swipeOffUntil then requestLaunch("쓸어내림", swipePath) end
        return
    end
    if code == 62 or code == 63 then readDir(code) lastPair = t return end
    if code == 145 and pressAt then pressMoves = pressMoves + 1 return end
    -- 145 = 화면이 움직일 때(기본 알림 센터가 내려올 때 등) 옴. 터치(62·63뿐)나, 기본 알림 목록이 닫힐 때 혼자 오는 145 와 가리려고 '62·63 뒤 2초 안의 145'만 침.
    -- armed: 한 번 연 뒤에는 화면이 4초쯤 조용해질 때까지 다시 열지 않음(앱에서 돌아올 때 오는 신호로 되풀이해 여는 것 막기).
    -- 7판(사용자 요청 2026-11-29): 다시 켬. 켜고 끄기는 폰(Mi Manager)에서.
    if SWIPE_OPEN and code == 145 and armed and face and t - lastPair <= 2 and t >= swipeOffUntil then requestLaunch("밀기", swipePath) end
end
local all = safe(function() return lvgl.EVENT.ALL end)
if all ~= nil then pcall(function() root:onevent(all, function(_, code) if type(code) == "number" then onEvent(code) end end) end) end

---------------------------------------------------------------- 버튼 (시험용, 맨 아래 줄)
local function button(x, text, color)
    local object = lvgl.Object(panel, { x = x, y = 456, w = 92, h = 40, radius = 10, border_width = 1, border_color = color,
        bg_color = "#252830", pad_all = 0 })
    object:clear_flag(lvgl.FLAG.SCROLLABLE)
    object:add_flag(lvgl.FLAG.CLICKABLE)
    local label = lvgl.Label(object, { text = text, align = lvgl.ALIGN.CENTER, text_color = color, text_font = font })
    return object, label
end
local lastPress = -100
local function pressOnce()          -- 같은 누름이 두 번 오는 것 막기
    local t = now()
    if t - lastPress < 2 then return false end
    lastPress = t
    return true
end
local function nextKey()
    for _, key in ipairs(keyOrder) do if keyState[key] == nil then return key end end
    return nil
end
local function keysLine()
    local out = {}
    for _, key in ipairs(keyOrder) do
        local state = keyState[key]
        out[#out + 1] = keyTitle[key] .. " " .. ((state == "ok" and ((keyCount[key] or 0) > 0 and "O" or "대기")) or (state == nil and "-") or "X")
    end
    return table.concat(out, "  ")
end

---------------------------------------------------------------- 화면 만들기 (그림이 준비된 뒤)
local tick
local detail = {}             -- 16판: 날씨·심박·걸음을 누르면 뜨는 우리 화면 (아래 '누르면 뜨는 화면'에서 채움)
local faceVerLabel = nil      -- 시계 쪽 오른쪽 위 '판 N' (새 판을 받으면 '판 N > M')
local function buildFace()
    image(0, 0, "bg")
    local f = {}
    f.batteryIcon = single(40, 30)
    f.battery = slots("bat", 94, 27, 16, 3)
    f.batteryPct = single(94, 27)
    f.month, f.day, f.week = single(143, 90), single(204, 90), single(265, 90)
    f.hour, f.minute = slots("time", 80, 122, 62, 2), slots("time", 228, 122, 62, 2)
    f.temp = slots("val", 104, 272, 20, 2)
    f.heart = slots("val", 288, 272, 20, 3)
    f.steps = slots("st", 248, 370, 29, 5)
    face = f
    -- 말풍선 그림 자리를 누르면 RW6 알림 (그림 방식 DK_07 의 253번 버튼 자리). 다른 앱(날씨·심박·타이머 등)은 Lua 에서 열 길이 없음.
    local chatTap = lvgl.Object(panel, { x = 22, y = 366, w = 96, h = 96, radius = 0, border_width = 0, bg_opa = 0, pad_all = 0 })
    chatTap:clear_flag(lvgl.FLAG.SCROLLABLE)
    chatTap:add_flag(lvgl.FLAG.CLICKABLE)
    if lvgl.FLAG.EVENT_BUBBLE then chatTap:add_flag(lvgl.FLAG.EVENT_BUBBLE) end
    chatTap:onevent(lvgl.EVENT.CLICKED, function() requestLaunch("터치") end)
    -- 16판(사용자 요청): 날씨·심박·걸음 자리를 누르면 우리 화면(기본 앱은 Lua 에서 못 엶). 자리는 DK_07 그림의 알약·걸음 숫자 자리.
    for _, zone in ipairs({ { "weather", 40, 258, 168, 68 }, { "heart", 224, 258, 168, 68 }, { "steps", 236, 362, 170, 100 } }) do
        local tap = lvgl.Object(panel, { x = zone[2], y = zone[3], w = zone[4], h = zone[5], radius = 0, border_width = 0, bg_opa = 0, pad_all = 0 })
        tap:clear_flag(lvgl.FLAG.SCROLLABLE)
        tap:add_flag(lvgl.FLAG.CLICKABLE)
        if lvgl.FLAG.EVENT_BUBBLE then tap:add_flag(lvgl.FLAG.EVENT_BUBBLE) end
        tap:onevent(lvgl.EVENT.CLICKED, function() if detail.open then safe(detail.open, zone[1]) end end)
    end
    local keyLabel = nil
    if not isFace then
        statusLabel = lvgl.Label(panel, { x = 190, y = 30, w = 222, h = 26, text = "", text_color = "#ffd166", text_font = font })
        local keyButton
        keyButton, keyLabel = button(170, "값 시험", "#78d99b")
        keyButton:onevent(lvgl.EVENT.CLICKED, function()
            if not pressOnce() then return end
            local key = nextKey()
            if not key then setStatus(keysLine()) return end
            local result = subscribe(key)
            setStatus(keyTitle[key] .. " 듣기 " .. result)
            if not nextKey() then keyLabel:set { text = "값 상태" } end
            uploadAt = now() + 5
        end)
    end
    faceVerLabel = lvgl.Label(panel, { x = W - 110, y = 62, w = 80, h = 22, text = "판 " .. FACE_VER, text_color = "#5f7896", text_font = font })
    pcall(drawClock, true)
    pcall(drawValues)
    -- 지난번에 됐던 키는 바로 듣기 시작 (재시작을 일으킨 키는 'trying' 으로 남아 있어 건너뜀)
    for _, key in ipairs(keyOrder) do
        if keyState[key] == "trying" then keyState[key] = "bad" saveKeys()
        elseif keyState[key] == "ok" or (isFace and keyState[key] == nil) then subscribe(key) end
    end
    if keyLabel and not nextKey() then keyLabel:set { text = "값 상태" } end
    note("화면 만듦, 그림 오류 " .. imageErrors)
end

---------------------------------------------------------------- 새 판 확인 (정식 워치페이스일 때만) — 다시 설치하지 않고 고칠 수 있게
local function checkUpdate()
    if curlOpts == nil then return end                      -- 폰과 한 번도 말이 안 됐으면 인터넷도 없음
    -- (5판까지는 폰에 묻는 것과 같은 5초 제한을 썼는데, 저장소는 폰을 거친 HTTPS 라 연결에만 몇 초가 걸려 늘 실패했을 수 있음 → 25초)
    local limit = (curlOpts ~= "") and "--connect-timeout 6 -m 25 " or ""
    local before = now()
    local got = curlRaw(limit .. FACE_BASE .. "version.txt", "rw6-face-ver.txt")
    local remote = tonumber(string.match(got, "^(%d+)"))
    note("새 판 확인: 지금 " .. FACE_VER .. " / 저장소 " .. tostring(remote) .. " (" .. (now() - before) .. "초, 받은 " .. #got .. "바이트)")
    if not remote or remote <= FACE_VER then return end
    local path = tmp .. "rw6-face-new.lua"
    os.remove(path)
    safe(os.execute, "curl " .. (curlOpts ~= "" and "--connect-timeout 6 -m 120 " or "") .. FACE_BASE .. "face.lua -o " .. path)
    local text = readAll(path)
    local good = text and #text > 1000 and string.find(text, "-- RW6FACE END", 1, true)
        and string.find(text, "local FACE_VER = " .. remote .. "\n", 1, true) and loadfile(path)
    os.remove(path)
    if good and writeAll(dir .. "face.lua", text) then
        note("새 판 " .. remote .. " 받음 (다음에 켜질 때부터)")
        -- 지금 화면은 옛 판이므로 알려 줌: 다른 워치페이스로 바꿨다가 다시 고르면 새 판이 뜸
        -- (5·6판은 여기서 아직 없는 이름을 써서 표시가 안 바뀌었음 → 7판에서 고침)
        pcall(function() faceVerLabel:set { text = "판 " .. FACE_VER .. " > " .. remote } end)
        pcall(function()
            lvgl.Label(panel, { x = 30, y = 468, w = W - 60, h = 44, text = "새 판을 받았습니다\n워치페이스를 다시 고르면 적용", text_color = "#ffd166", text_font = font })
        end)
    else
        note("새 판 받기 X")
    end
    uploadAt = uploadAt or (now() + 3)
end

---------------------------------------------------------------- 알림 쪽: RW6 알림 앱이 워치에 적어 둔 목록 파일을 직접 읽어 그림 (앱을 안 켬)
local function sh(command, limit)
    local out = tmp .. "rw6-face-sh.txt"
    os.remove(out)
    safe(os.execute, command .. " > " .. out)
    local text = readAll(out, limit or 3000) or ""
    os.remove(out)
    return (string.gsub(text, "%s+", " "))
end
-- 작은 JSON 풀이 (목록 파일 = [{name, kind, a 앱, s 보낸 사람, b 내용, w 받은 시각(ms) …}], 최신이 앞)
local function encodeUtf8(code)          -- (워치의 Lua 에 utf8 묶음이 없을 수도 있어 직접 만듦)
    if code < 0x80 then return string.char(code) end
    if code < 0x800 then return string.char(0xC0 + code // 64, 0x80 + code % 64) end
    if code < 0x10000 then return string.char(0xE0 + code // 4096, 0x80 + (code // 64) % 64, 0x80 + code % 64) end
    return string.char(0xF0 + code // 262144, 0x80 + (code // 4096) % 64, 0x80 + (code // 64) % 64, 0x80 + code % 64)
end
local function decodeJson(text)
    local pos = 1
    local value
    local function skip() pos = string.find(text, "%S", pos) or (#text + 1) end
    local function str()
        local out = {}
        pos = pos + 1
        while true do
            local c = string.sub(text, pos, pos)
            if c == "" then error("끝나지 않은 글") end
            if c == '"' then pos = pos + 1 break end
            if c == "\\" then
                local n = string.sub(text, pos + 1, pos + 1)
                if n == "u" then
                    local code = tonumber(string.sub(text, pos + 2, pos + 5), 16) or 63
                    pos = pos + 6
                    if code >= 0xD800 and code <= 0xDBFF and string.sub(text, pos, pos + 1) == "\\u" then      -- 두 칸짜리 글자(그림 문자 등)
                        local low = tonumber(string.sub(text, pos + 2, pos + 5), 16) or 0xDC00
                        code = 0x10000 + (code - 0xD800) * 0x400 + (low - 0xDC00)
                        pos = pos + 6
                    end
                    out[#out + 1] = encodeUtf8(code)
                else
                    out[#out + 1] = ({ n = "\n", t = " ", r = "", b = "", f = "" })[n] or n
                    pos = pos + 2
                end
            else
                local stop = string.find(text, '["\\]', pos) or (#text + 1)
                out[#out + 1] = string.sub(text, pos, stop - 1)
                pos = stop
            end
        end
        return table.concat(out)
    end
    value = function()
        skip()
        local c = string.sub(text, pos, pos)
        if c == "{" then
            local t = {}
            pos = pos + 1 skip()
            if string.sub(text, pos, pos) == "}" then pos = pos + 1 return t end
            while true do
                skip()
                if string.sub(text, pos, pos) ~= '"' then error("칸 이름 자리 " .. pos) end
                local key = str()
                skip()
                if string.sub(text, pos, pos) ~= ":" then error(": 자리 " .. pos) end
                pos = pos + 1
                t[key] = value()
                skip()
                local d = string.sub(text, pos, pos)
                pos = pos + 1
                if d == "}" then return t elseif d ~= "," then error("} 자리 " .. pos) end
            end
        elseif c == "[" then
            local t = {}
            pos = pos + 1 skip()
            if string.sub(text, pos, pos) == "]" then pos = pos + 1 return t end
            while true do
                t[#t + 1] = value()
                skip()
                local d = string.sub(text, pos, pos)
                pos = pos + 1
                if d == "]" then return t elseif d ~= "," then error("] 자리 " .. pos) end
            end
        elseif c == '"' then return str()
        else
            local word = string.match(text, "^[%w%.%-%+]+", pos)
            if not word then error("모르는 글자 자리 " .. pos) end
            pos = pos + #word
            if word == "true" then return true elseif word == "false" then return false elseif word == "null" then return nil end
            return tonumber(word)
        end
    end
    return value()
end
-- 글자 수로 자르기 (워치 글꼴이 못 그리는 4바이트 글자 = 그림 문자는 뺌)
local function cut(text, count)
    local plain = string.gsub(tostring(text or ""), "[\240-\244][\128-\191]*", "")
    plain = string.gsub(string.gsub(plain, "%s+", " "), "^ ", "")
    local out, n = {}, 0
    for ch in string.gmatch(plain, "[%z\1-\127\194-\239][\128-\191]*") do
        n = n + 1
        if n > count then out[#out + 1] = ".." break end
        out[#out + 1] = ch
    end
    return table.concat(out)
end
local notiPath = readAll(dir .. "notipath.txt", 300)
local searchedAt = -1000
local function findIndex()
    if notiPath and readAll(notiPath, 1) then return notiPath end
    local t = now()
    if t - searchedAt < 300 then return nil end           -- 못 찾았으면 5분에 한 번만 다시 찾음
    searchedAt = t
    notiPath = nil
    for base in string.gmatch(safe(os.getenv, "RW6NOTI_BASES") or "/data/quickapp/mass /data/quickapp/files /data/quickapp/file", "%S+") do
        local top = sh("ls " .. base)
        note("찾기 " .. base .. ": " .. string.sub(top, 1, 400))
        for name in string.gmatch(top, "%S+") do
            name = string.gsub(name, "/$", "")
            if string.find(name, "wechat", 1, true) or string.find(name, "rw6noti", 1, true) then
                local path = base .. "/" .. name .. "/rw6noti_meta/index.json"
                if readAll(path, 1) then
                    notiPath = path
                    writeAll(dir .. "notipath.txt", path)
                    note("목록 파일 O " .. path)
                    return path
                end
                note("찾기 " .. base .. "/" .. name .. ": " .. string.sub(sh("ls " .. base .. "/" .. name), 1, 300))
            end
        end
    end
    -- 못 찾았으면 한 번 깊이 훑음(폴더 짜임이 예상과 다를 때): 'ls -R' 결과에서 '…/rw6noti_meta:' 줄을 찾음. 위챗 자리 판 것을 먼저.
    local found = nil
    for base in string.gmatch(safe(os.getenv, "RW6NOTI_BASES") or "/data/quickapp/mass /data/quickapp/files /data/quickapp/file", "%S+") do
        local out = tmp .. "rw6-face-lsr.txt"
        os.remove(out)
        safe(os.execute, "ls -R " .. base .. " > " .. out)
        local text = readAll(out, 300000) or ""
        os.remove(out)
        for folder in string.gmatch(text, "(/[^%s:]*rw6noti_meta):") do
            local path = folder .. "/index.json"
            if readAll(path, 1) and (found == nil or (string.find(path, "wechat", 1, true) and not string.find(found, "wechat", 1, true))) then found = path end
        end
    end
    if found then
        notiPath = found
        writeAll(dir .. "notipath.txt", found)
        note("목록 파일 O(깊이 찾음) " .. found)
        return found
    end
    note("목록 파일 X")
    uploadAt = uploadAt or (now() + 3)
    return nil
end
local listTitle = lvgl.Label(listPage, { x = 60, y = 34, w = W - 120, h = 26, text = "알림", text_color = "#ffd166", text_font = font })
-- 10판(사용자 요청): 목록 글자를 조금 크게(22). 이 워치에서 확인된 크기는 18 뿐이라, 22 가 안 만들어지면 18 로.
local listFont, LIST_FS = font, 18
do
    -- 12판(사용자 요청): 더 크게 26. 안 만들어지면 22, 그것도 안 되면 18.
    local failed = ""
    for _, size in ipairs({ 26, 22 }) do
        local ok, made = pcall(lvgl.Font, "MiSans-Medium", size)
        if ok and made ~= nil then listFont, LIST_FS = made, size break end
        failed = failed .. " (" .. size .. " X " .. tostring(made) .. ")"
    end
    note("목록 글자 크기 " .. LIST_FS .. failed)
end
local LINE_H = LIST_FS + 6
local GROUP_ROOMS = false                     -- 12판(사용자 요청): 대화방으로 묶지 않고 알림마다 한 장
local ROW_W, MAX_ROWS = W - 32, 60           -- 카드는 RW6 알림 앱과 같게: 같은 대화방은 하나로 묶고 고정한 것이 위(카드 40장까지)
local BOX_H = 8 + 3 * (LINE_H + 2) + 6
local ROW_H = BOX_H + 8
local PER_LINE = (ROW_W - 28) // LIST_FS      -- 한 줄에 들어가는 한글 글자 수
local listBox = lvgl.Object(listPage, { x = 16, y = 70, w = ROW_W, h = H - 70 - 76, border_width = 0, pad_all = 0, radius = 0, bg_opa = 0 })
trySet(listBox, "scrollbar_mode", "SCROLLBAR_MODE", "OFF")
if lvgl.FLAG.EVENT_BUBBLE then listBox:add_flag(lvgl.FLAG.EVENT_BUBBLE) end      -- 길게 누르기(나가는 길)
local backButton = lvgl.Object(listPage, { x = 136, y = H - 66, w = W - 272, h = 40, radius = 10, border_width = 1, border_color = "#71b7ff",
    bg_color = "#252830", pad_all = 0 })
backButton:clear_flag(lvgl.FLAG.SCROLLABLE)
backButton:add_flag(lvgl.FLAG.CLICKABLE)
lvgl.Label(backButton, { text = "시계로", align = lvgl.ALIGN.CENTER, text_color = "#71b7ff", text_font = font })
local versionLabel = lvgl.Label(listPage, { x = 24, y = H - 56, w = 100, h = 24, text = "판 " .. FACE_VER, text_color = "#666b75", text_font = font })
local scrollToNoted = false
backButton:onevent(lvgl.EVENT.CLICKED, function()
    local ok, err = goPage(panel, true)
    snapAt = now()
    if not scrollToNoted then scrollToNoted = true note("시계로 버튼: " .. (ok and "O" or ("X " .. tostring(err)))) uploadAt = uploadAt or (now() + 3) end
end)
local rows = {}
local function rowAt(index)
    local row = rows[index]
    if row then return row end
    local box = lvgl.Object(listBox, { x = 0, y = (index - 1) * ROW_H, w = ROW_W, h = BOX_H, radius = 14, border_width = 0, bg_color = "#1C1E24", pad_all = 0 })
    box:clear_flag(lvgl.FLAG.SCROLLABLE)
    box:add_flag(lvgl.FLAG.CLICKABLE)
    if lvgl.FLAG.EVENT_BUBBLE then box:add_flag(lvgl.FLAG.EVENT_BUBBLE) end
    row = { box = box, shown = true,
        head = lvgl.Label(box, { x = 14, y = 8, w = ROW_W - 28, h = LINE_H, text = "", text_color = "#9aa0aa", text_font = listFont }),
        sender = lvgl.Label(box, { x = 14, y = 8 + LINE_H + 2, w = ROW_W - 28, h = LINE_H, text = "", text_color = "#ffffff", text_font = listFont }),
        body = lvgl.Label(box, { x = 14, y = 8 + 2 * (LINE_H + 2), w = ROW_W - 28, h = LINE_H, text = "", text_color = "#c8ccd4", text_font = listFont }) }
    box:onevent(lvgl.EVENT.CLICKED, function() requestLaunch("목록") end)       -- 누르면 RW6 알림 앱(자세히 보기)
    rows[index] = row
    return row
end
local function timeText(entry)
    local ms = tonumber(entry.w) or 0
    if ms <= 0 then ms = tonumber(entry.name) or 0 end
    if ms <= 0 then return "" end
    local secs = ms // 1000
    local day, today = safe(os.date, "%m/%d", secs), safe(os.date, "%m/%d")
    local clock = safe(os.date, "%H:%M", secs) or ""
    return (day and day ~= today) and (day .. " " .. clock) or clock
end
local lastListText, lastPinsText, listShown = nil, nil, 0
local listNow = 0             -- 지금 보이는 카드 수
-- RW6 알림 앱의 목록과 같은 규칙으로 카드를 만든다(index.ux applyList): 같은 대화방(rk)은 가장 최근 것 하나로 묶고 'N개',
-- 고정한 메시지(pins.json)는 맨 위(나중에 고정한 것이 더 위), 나머지는 받은 순서. 머리줄의 숫자는 앱처럼 '메시지 수'.
-- (앱 설정에서 '묶기'를 껐는지는 여기서 알 수 없어 묶는 쪽으로 그림)
local function buildCards(list, pins)
    local cards, byRoom, pinned, rest = {}, {}, {}, {}
    for order, entry in ipairs(list) do
        if type(entry) == "table" then
            -- 17판: 고정은 메시지 하나(RW6 알림 5.6 과 같게, 키 'm:'+이름). 옛 대화방 키가 남아 있으면 그 대화의 가장 최근 메시지 하나만.
            local roomKey = (type(entry.rk) == "string" and entry.rk ~= "") and entry.rk or ("#" .. tostring(entry.name))
            local pinAt = tonumber(pins["m:" .. tostring(entry.name)])
            if not pinAt and pins[roomKey] and not byRoom["legacy:" .. roomKey] then pinAt = tonumber(pins[roomKey]) byRoom["legacy:" .. roomKey] = true end
            local key = (pinAt and pinAt > 0) and ("m:" .. tostring(entry.name)) or (GROUP_ROOMS and roomKey or ("#" .. tostring(entry.name) .. "#" .. order))
            local card = byRoom[key]
            if card then card.count = card.count + 1
            else
                card = { entry = entry, count = 1, order = order, pin = pinAt }
                byRoom[key] = card
                if card.pin and card.pin > 0 then pinned[#pinned + 1] = card else card.pin = nil rest[#rest + 1] = card end
            end
        end
    end
    table.sort(pinned, function(a, b) if a.pin ~= b.pin then return a.pin > b.pin end return a.order < b.order end)
    for _, card in ipairs(pinned) do cards[#cards + 1] = card end
    for _, card in ipairs(rest) do cards[#cards + 1] = card end
    return cards
end
local function refreshList()
    local path = findIndex()
    if not path then listTitle:set { text = "알림 목록을 못 찾음" } return end
    local text = readAll(path, 400000) or ""
    local pinsText = readAll((string.gsub(path, "index%.json$", "pins.json")), 40000) or ""
    if text == lastListText and pinsText == lastPinsText then return end
    lastListText, lastPinsText = text, pinsText
    local ok, list = pcall(decodeJson, text)
    if not ok or type(list) ~= "table" then
        listTitle:set { text = "알림 목록 읽기 X" }
        note("목록 풀기 X " .. tostring(list))
        uploadAt = uploadAt or (now() + 3)
        return
    end
    local okPins, pins = pcall(decodeJson, pinsText)
    if not okPins or type(pins) ~= "table" then pins = {} end
    local cards = buildCards(list, pins)
    listTitle:set { text = (#list > 0) and ("알림 " .. #list) or "수신된 알림이 없습니다" }
    for index = 1, math.max(listShown, math.min(#cards, MAX_ROWS)) do
        local card = (index <= MAX_ROWS) and cards[index] or nil
        if card or rows[index] then
            local row = rowAt(index)
            if card then
                local entry = card.entry
                local when = timeText(entry)
                local tail = (when ~= "" and ("  " .. when) or "") .. (card.count > 1 and ("  " .. card.count .. "개") or "") .. (card.pin and "  고정" or "")
                row.head:set { text = cut((type(entry.a) == "string" and entry.a ~= "") and entry.a or "알림", math.max(4, PER_LINE - 10)) .. tail }
                row.sender:set { text = cut(entry.kind == "img" and ((type(entry.s) == "string" and entry.s ~= "") and entry.s or "사진 알림") or entry.s, PER_LINE) }
                row.body:set { text = cut(entry.b, PER_LINE) }
                if not row.shown then row.box:clear_flag(lvgl.FLAG.HIDDEN) row.shown = true end
            elseif row.shown then
                row.box:add_flag(lvgl.FLAG.HIDDEN)
                row.shown = false
            end
        end
    end
    if listShown == 0 then note("목록 그림: 메시지 " .. #list .. "개 / 카드 " .. #cards .. "장 / 틀 설정: " .. table.concat(scrollNotes, ", ")) uploadAt = uploadAt or (now() + 3) end
    listShown = math.max(listShown, math.min(#cards, MAX_ROWS))
    listNow = math.min(#cards, MAX_ROWS)
end
-- 손을 놓아 밀기가 끝나면(SCROLL_END) 중간에 멈추지 않게 가까운 쪽으로 붙인다. 붙이는 일은 신호 안에서 바로 하지 않고 타이머로.
-- 목록은 밀 때 읽지 않음(읽고 푸는 동안 손가락을 못 따라오므로) → 1초 일에서 10초마다 미리 읽어 둠.
---------------------------------------------------------------- 누르면 뜨는 화면 (16판: 날씨·심박·걸음)
-- 기본 앱은 Lua 에서 열 수 없어서, 시계 쪽 위에 우리 화면을 덮어 보여 줌. 지금 값은 워치에서 받은 것, 기록(시간대별 걸음·심박, 최고·최저, 예보)은
-- 폰(Mi Manager 0.98 의 /do/health, /do/weather2)에 물어 옴. 워치에서 이미 쓴 기능만 씀: 물체·글자·HIDDEN·set·타이머·curl.
-- 닫기 = 화면 아무 데나 누르기(또는 30초 뒤). 화면에는 특수문자를 쓰지 않음.
do
    local page, title, big, line2, status, hint
    local bars, axis, days = {}, {}, {}
    local shown, openedAt, asks, askKind = nil, -100, 0, nil
    local BAR_X, BAR_W, BAR_STEP, BAR_BASE, BAR_MAX = 36, 12, 15, 392, 170
    local function comma(n)
        local text = string.format("%d", n)
        local out = string.gsub(string.reverse(text), "(%d%d%d)", "%1,")
        out = string.reverse(out)
        return (string.gsub(out, "^,", ""))
    end
    local function build()
        page = lvgl.Object(panel, { x = 0, y = 0, w = W, h = H, border_width = 0, pad_all = 0, radius = 0, bg_color = "#101114" })
        page:clear_flag(lvgl.FLAG.SCROLLABLE)
        page:add_flag(lvgl.FLAG.CLICKABLE)
        if lvgl.FLAG.EVENT_BUBBLE then page:add_flag(lvgl.FLAG.EVENT_BUBBLE) end      -- 길게 누르기·쓸어내림은 그대로
        title = lvgl.Label(page, { x = 40, y = 44, w = W - 80, h = 26, text = "", text_color = "#9aa0aa", text_font = font })
        big = lvgl.Label(page, { x = 40, y = 78, w = W - 80, h = 36, text = "", text_color = "#ffffff", text_font = listFont })
        line2 = lvgl.Label(page, { x = 40, y = 124, w = W - 80, h = 26, text = "", text_color = "#c8ccd4", text_font = font })
        for i = 1, 24 do
            local bar = lvgl.Object(page, { x = BAR_X + (i - 1) * BAR_STEP, y = BAR_BASE - 2, w = BAR_W, h = 2, border_width = 0, pad_all = 0, radius = 2, bg_color = "#71b7ff" })
            bar:clear_flag(lvgl.FLAG.SCROLLABLE)
            pcall(function() bar:clear_flag(lvgl.FLAG.CLICKABLE) end)
            bars[i] = bar
        end
        for i, hour in ipairs({ 0, 6, 12, 18 }) do
            axis[i] = lvgl.Label(page, { x = BAR_X + hour * BAR_STEP, y = BAR_BASE + 6, w = 60, h = 22, text = hour .. "시", text_color = "#666b75", text_font = font })
        end
        for i = 1, 5 do
            days[i] = lvgl.Label(page, { x = 40, y = 176 + (i - 1) * 42, w = W - 80, h = 26, text = "", text_color = "#e2e5eb", text_font = font })
        end
        status = lvgl.Label(page, { x = 40, y = 428, w = W - 80, h = 24, text = "", text_color = "#ffd166", text_font = font })
        hint = lvgl.Label(page, { x = 40, y = 462, w = W - 80, h = 24, text = "화면을 누르면 닫힘", text_color = "#666b75", text_font = font })
        page:onevent(lvgl.EVENT.CLICKED, function()
            if now() - openedAt < 1 then return end            -- 연 누름이 한 번 더 온 것
            safe(detail.close)
        end)
    end
    local function hide(object, on)
        pcall(function() if on then object:add_flag(lvgl.FLAG.HIDDEN) else object:clear_flag(lvgl.FLAG.HIDDEN) end end)
    end
    local function chart(on)
        for i = 1, 24 do hide(bars[i], not on) end
        for i = 1, 4 do hide(axis[i], not on) end
        for i = 1, 5 do hide(days[i], on) end
    end
    local function setBars(list, low, high)       -- 값 0 = 없음(바닥에 가는 줄)
        for i = 1, 24 do
            local v = list[i] or 0
            local h = 2
            if v > 0 and high > low then h = 14 + math.floor((v - low) * (BAR_MAX - 14) / (high - low)) end
            if v > 0 and high <= low then h = BAR_MAX // 2 end
            if h > BAR_MAX then h = BAR_MAX end
            if h < 2 then h = 2 end
            pcall(function() bars[i]:set { y = BAR_BASE - h, h = h } end)
        end
    end
    local function numbers(text)
        local out = {}
        for n in string.gmatch(text or "", "%-?%d+") do out[#out + 1] = tonumber(n) end
        return out
    end
    local function local_(kind)        -- 폰 없이도 보이는 것: 워치에서 받은 지금 값
        if kind == "steps" then
            title:set { text = "걸음" }
            big:set { text = values.steps and (comma(values.steps) .. " 걸음") or "걸음 값 없음" }
        elseif kind == "heart" then
            title:set { text = "심박" }
            big:set { text = (values.heart and values.heart > 0 and values.heart < 256) and ("지금 " .. values.heart) or "심박 값 없음" }
        else
            title:set { text = "날씨" }
            big:set { text = values.temp and (whole(values.temp) .. "도") or "기온 값 없음" }
        end
        line2:set { text = "" }
        chart(kind ~= "weather")
        if kind ~= "weather" then setBars({}, 0, 1) else for i = 1, 5 do days[i]:set { text = "" } end end
    end
    local function fill(kind, got)      -- 폰의 답을 화면에. 돌려주는 값: true = 다 됨 / false = 조금 뒤 다시 물어볼 것
        if #got == 0 then status:set { text = "폰 연결 없음 - 지금 값만 보임" } return true end
        if string.find(got, "^err unknown") then status:set { text = "기록은 Mi Manager 0.98 부터" } return true end
        if string.find(got, "^wait") then status:set { text = "기록을 받는 중" } return false end
        if not string.find(got, "^ok") or string.find(got, "\nnone") then status:set { text = "폰에 기록이 아직 없음" } return string.find(got, "fresh 1") ~= nil end
        if kind == "weather" then
            local t, hum, wind, text = string.match(got, "\nnow (%-?%d+) hum (%d+) wind (%d+) txt ([^\n]*)")
            local hi, lo = string.match(got, "\ntoday (%-?%d+) (%-?%d+)")
            if t then big:set { text = t .. "도  " .. text } values.temp = tonumber(t) pcall(drawValues) end
            if hi then line2:set { text = "최고 " .. hi .. "  최저 " .. lo .. (hum and ("  습도 " .. hum .. "%") or "") } end
            local i = 0
            for date, week, dhi, dlo, dtext in string.gmatch(got, "\nd (%S+) (%S+) (%-?%d+) (%-?%d+) ([^\n]*)") do
                i = i + 1
                if days[i] then days[i]:set { text = date .. " " .. week .. "   " .. dhi .. " / " .. dlo .. "   " .. dtext } end
            end
            status:set { text = "폰 날씨 " .. (string.match(got, "\nat (%S+)") or "") .. " 기준" }
            return true
        end
        local sync = string.match(got, "\nsync (%S+)") or "?"
        if kind == "steps" then
            local steps, kcal, stand = string.match(got, "\nsteps (%d+) kcal (%d+) stand (%-?%d+)")
            local list = numbers(string.match(got, "\nhs ([^\n]*)"))
            local most = 0
            for _, v in ipairs(list) do if v > most then most = v end end
            if steps then
                local mine = values.steps or 0                  -- 워치의 지금 값이 더 새것이면 그것을 보임
                big:set { text = comma(math.max(tonumber(steps), mine)) .. " 걸음" }
                line2:set { text = kcal .. " kcal" .. (tonumber(stand) >= 0 and ("   서 있기 " .. stand .. "시간") or "") .. "   한 시간 최대 " .. comma(most) }
            end
            setBars(list, 0, most)
        else
            local lo, hi, rest, avg = string.match(got, "\nhr min (%d+) max (%d+) rest (%d+) avg (%d+)")
            local list = numbers(string.match(got, "\nhh ([^\n]*)"))
            local low, high = 999, 0
            for _, v in ipairs(list) do if v > 0 then if v < low then low = v end if v > high then high = v end end end
            if lo and tonumber(hi) > 0 then
                line2:set { text = "최저 " .. lo .. "  최고 " .. hi .. (tonumber(rest) > 0 and ("  안정 " .. rest) or "") .. (tonumber(avg) > 0 and ("  평균 " .. avg) or "") }
            end
            setBars(list, low - 8, high)
        end
        status:set { text = "폰 기록 " .. sync .. " 기준" }
        return string.find(got, "^ok fresh 1") ~= nil
    end
    local function ask()
        __rw6FaceDetail = nil
        if shown == nil or shown ~= askKind then return end
        asks = asks + 1
        local resp = tmp .. "rw6-face-data.txt"
        os.remove(resp)
        safe(os.execute, "curl " .. (curlOpts ~= nil and curlOpts or "--connect-timeout 2 -m 5 ") .. phone .. (shown == "weather" and "/do/weather2" or "/do/health") .. " -o " .. resp)
        local got = readAll(resp, 3000) or ""
        os.remove(resp)
        local ok, done = pcall(fill, shown, got)
        if asks == 1 then
            note("누른 화면 " .. shown .. ": 폰 답 " .. #got .. "바이트 " .. string.gsub(string.sub(got, 1, 40), "%s+", " ") .. (ok and "" or (" / 채우기 X " .. tostring(done))))
            uploadAt = uploadAt or (now() + 8)
        end
        if ok and done == false and asks < 4 and #got > 0 then
            __rw6FaceDetail = lvgl.Timer { period = 4000, repeat_count = 1, cb = function() safe(ask) end }
        end
    end
    detail.open = function(kind)
        if side ~= "clock" then return end
        if now() - openedAt < 1 then return end                 -- 같은 누름이 두 번 옴
        if not page then build() end
        shown, askKind, openedAt, asks = kind, kind, now(), 0
        local_(kind)
        status:set { text = "폰에 묻는 중" }
        hide(page, false)
        lastTouch = now()
        if not __rw6FaceDetail then __rw6FaceDetail = lvgl.Timer { period = 80, repeat_count = 1, cb = function() safe(ask) end } end
    end
    detail.close = function()
        if not shown then return end
        shown = nil
        hide(page, true)
    end
    detail.tick = function(t)                                   -- 1초마다: 30초 지나면 닫음
        if shown and t - openedAt >= 30 then detail.close() end
    end
end
local lastRefresh = -100
local EV_SCROLL, EV_SCROLL_END = constant("EVENT", "SCROLL"), constant("EVENT", "SCROLL_END")
local settleNoted = {}
local function settleNote(text) if not settleNoted[text] then settleNoted[text] = true note(text) uploadAt = uploadAt or (now() + 5) end end
-- 13판(사용자 요청 2026-11-30): 용두. 사용자 확인 = 용두는 손가락처럼 틀과 목록을 밀어 준다(시계에서 아래로 = 우리 목록, 목록에서는 카드가 넘어감).
--  · 용두로는 조금만(12px) 움직여도 그쪽으로 넘어감('한 번 내리면 알림') - 손가락은 예전처럼 22%.
--  · 목록을 끝까지 내린 뒤 용두를 위로 돌리면 목록을 거슬러 올라가지 않고 바로 시계로.
--  · 시계에서 한 번 더 위로 = 틀이 더 못 가므로 워치 기본 동작(위젯)으로 넘어감 - 우리는 손대지 않음.
-- 손가락인지 용두인지는 '누르고 있는지'로 가림(뗀 뒤 1초까지는 손가락이 튕긴 움직임으로 봄).
local fingerDown, pressAtS, releaseAtS = false, -100, -100
local function byFinger()
    local t = now()
    return (fingerDown and t - pressAtS <= 10) or (t - releaseAtS <= 1)
end
local lastMoveFinger = true
local function nearEdge() return lastMoveFinger and (H * 0.22) or 12 end
local function wantList(top)
    if side == "clock" then return top > nearEdge() end
    return top > H - nearEdge()
end
local atListEnd = false
local function listTop()            -- 목록을 맨 위로 되돌림(다음에 내렸을 때 최신 알림부터)
    atListEnd = false
    if rows[1] then pcall(function() rows[1].box:scroll_to_view(false) end) end
end
local function setSide(value)
    if side == value then return end
    side = value
    if value == "list" then settleNote("알림 쪽이 내려옴") else safe(listTop) end
end
local function settle()
    local top = panelTop()
    if top == nil then settleNote("자리를 못 읽음(붙이기 안 함)") return end
    if not placed then return end                  -- 처음 자리를 맞추는 중에는 붙이지 않음
    if top <= 2 then setSide("clock") snapAt = nil return end
    if top >= H - 2 then setSide("list") snapAt = nil return end
    local toList = wantList(top)
    local t = now()
    if snapAt == t then snapCount = snapCount + 1 else snapCount = 1 end
    if snapCount > 3 then return end               -- 같은 초에 세 번 넘게는 붙이지 않음(되풀이 방지)
    snapAt = t
    local ok, err = goPage(toList and listPage or panel, true)
    settleNote((lastMoveFinger and "놓았을 때 붙이기 " or "용두로 넘기기 ") .. (ok and "O" or ("X " .. tostring(err))))
end
local function onScrollerEvent(code)
    if code == EV_SCROLL or code == EV_PRESSED or code == EV_RELEASED then lastTouch = now() end
    if code == EV_PRESSED then fingerDown, pressAtS = true, now() return end
    if code == EV_RELEASED then fingerDown, releaseAtS = false, now() return end
    if code == EV_SCROLL then
        lastMoveFinger = byFinger()
        -- 용두로 민 것이면 끝나기를 기다리지 않고 곧(0.15초 뒤) 그쪽으로 넘김
        if not lastMoveFinger and placed and not __rw6FaceSettle then
            __rw6FaceSettle = lvgl.Timer { period = 150, repeat_count = 1, cb = function() __rw6FaceSettle = nil safe(settle) end }
        end
        return
    end
    if code == EV_SCROLL_END and EV_SCROLL_END ~= nil and not __rw6FaceSettle then
        __rw6FaceSettle = lvgl.Timer { period = 30, repeat_count = 1, cb = function() __rw6FaceSettle = nil safe(settle) end }
    end
end
pcall(function() scroller:onevent(lvgl.EVENT.ALL, function(_, code) if type(code) == "number" then onScrollerEvent(code) end end) end)
-- 목록 안: 얼마나 내려갔는지 = 목록 상자 y - 첫 카드 y. 끝(더 못 내려감)에 닿은 뒤 용두로 24px 넘게 올리면 시계로.
local LIST_VIEW_H = H - 70 - 76
local endNoted = false
local function onListScroll()
    if listNow < 1 or not rows[1] then return end
    local boxTop, firstTop = topOf(listBox), topOf(rows[1].box)
    if boxTop == nil or firstTop == nil then return end
    local pos = boxTop - firstTop
    local most = (listNow - 1) * ROW_H + BOX_H - LIST_VIEW_H
    if most <= 0 then return end                 -- 한 화면에 다 들어가면 끝이 따로 없음(용두를 올리면 틀이 바로 시계로 감)
    if pos >= most - 2 then
        atListEnd = true
    elseif atListEnd and pos <= most - 24 then
        atListEnd = false
        if not byFinger() and side == "list" then
            if not endNoted then endNoted = true note("목록 끝에서 용두 위로: 시계로 (자리 " .. pos .. "/" .. most .. ")") uploadAt = uploadAt or (now() + 5) end
            lastMoveFinger = false
            __rw6FaceToClock = lvgl.Timer { period = 30, repeat_count = 1, cb = function() __rw6FaceToClock = nil goPage(panel, true) snapAt = now() end }
        end
    end
end
pcall(function() listBox:onevent(lvgl.EVENT.ALL, function(_, code)
    if code == EV_PRESSED then fingerDown, pressAtS = true, now() lastTouch = now()
    elseif code == EV_RELEASED then fingerDown, releaseAtS = false, now()
    elseif code == EV_SCROLL then lastTouch = now() safe(onListScroll) end
end) end)
-- 처음 자리(시계 쪽) 맞추기와, 1초마다 보는 뒷정리
local function keepPlace(t)
    local top = panelTop()
    if not placed then
        if top ~= nil and top <= 2 and top >= -2 and laidOut() then
            placed = true side = "clock"
            note("처음 자리: 시계 확인 (" .. placeTries .. "번 옮김)")
            return
        end
        placeTries = placeTries + 1
        local ok, err = goPage(panel, false)
        if placeTries == 1 or not ok then settleNote("처음 자리 옮기기 " .. (ok and "O" or ("X " .. tostring(err))) .. " / 그 전 y=" .. tostring(top) .. " 짜임 " .. tostring(laidOut())) end
        if top == nil and placeTries >= 2 then placed = true settleNote("처음 자리: 확인할 길 없음") end
        if placeTries >= 20 then placed = true settleNote("처음 자리: 못 맞춤 y=" .. tostring(top)) end
        return
    end
    if top == nil then return end
    -- 붙이기를 시킨 지 1초가 지났는데 아직 중간이면(움직임 효과가 안 먹는 워치) 바로 옮김
    if top > 2 and top < H - 2 and t - lastTouch >= 2 then
        local toList = wantList(top)
        goPage(toList and listPage or panel, false)
        settleNote("중간에 멈춰 있어 바로 옮김 y=" .. top)
        setSide(toList and "list" or "clock")
        return
    end
    if top <= 2 then setSide("clock") elseif top >= H - 2 then setSide("list") end
    -- 알림 쪽을 20초 동안 건드리지 않으면 시계로 돌아감(손목을 들었을 때 늘 시계가 보이게)
    if side == "list" and t - lastTouch >= 20 then
        goPage(panel, false)
        side = "clock"
    end
end

-- 조사(한 번만): 워치에 깔린 퀵앱 이름 목록을 폰으로 올림(apps.txt) — 날씨·심박 같은 기본 앱이 폰을 거쳐 열 수 있는 '퀵앱'인지 보려고.
-- 파일 두 개를 읽어 점(.)이 든 이름만 뽑음. 읽기만 함.
local function probeApps()
    if readAll(dir .. "apps_probe.txt", 4) then return end
    writeAll(dir .. "apps_probe.txt", "1")
    local seen, names = {}, {}
    local lines = { "== 워치 퀵앱 이름 조사 ==" }
    local files = { "/data/quickapp/apps.json", "/data/quickapp/rpk_info.json", "/data/quickappconfig.json" }
    local override = safe(os.getenv, "RW6APPS_FILES")
    if override then files = {} for path in string.gmatch(override, "%S+") do files[#files + 1] = path end end
    for _, path in ipairs(files) do
        local text = readAll(path, 120000)
        lines[#lines + 1] = path .. " : " .. (text and (#text .. "바이트") or "못 읽음")
        for name in string.gmatch(text or "", "[%a][%w_]*%.[%w_]+[%w_%.]*") do
            if not seen[name] and #names < 150 and not string.find(name, "%.png$") and not string.find(name, "%.js") and not string.find(name, "%.rpk$") then
                seen[name] = true
                names[#names + 1] = name
            end
        end
    end
    lines[#lines + 1] = table.concat(names, "\n")
    local out = tmp .. "rw6-apps.txt"
    if not writeAll(out, table.concat(lines, "\n") .. "\n") then return end
    curlRaw((curlOpts or "") .. "-T " .. out .. " " .. phone .. "/r/apps.txt")
    os.remove(out)
    note("퀵앱 이름 조사 올림: " .. #names .. "개")
end

---------------------------------------------------------------- 1초마다
local weatherAt = 0           -- 다음에 기온을 물어볼 때
local probed = false
local updateAt = now() + 8    -- 다음에 새 판을 확인할 때
tick = function()
    local t = now()
    tickCount = tickCount + 1
    -- 1초마다 도는 이 일이 3초 넘게 건너뛰었으면 = 화면이 가려져 있었음(앱이 떠 있었거나 화면 꺼짐) → 기록하고, 조용해질 때까지 열지 않음
    if lastTickTime and t - lastTickTime >= 3 then
        note("쉬었다 옴 " .. (t - lastTickTime) .. "초")
        armed = false
        lastNoiseTick = tickCount
    end
    lastTickTime = t
    if not armed and tickCount - lastNoiseTick >= 4 and t - lastLaunch >= 8 then armed = true note("다시 열 준비 됨") end
    pcall(drawClock, false)
    safe(keepPlace, t)
    if detail.tick then safe(detail.tick, t) end
    if face and t >= weatherAt and t - lastLaunch > 6 then
        weatherAt = t + 1800
        local got = askPhone("/do/weather")
        local temp = string.match(got, "^temp (%-?%d+)")
        phoneSeen = (#got > 0) and ("답 " .. string.gsub(string.sub(got, 1, 30), "%s+", " ")) or "답 없음"
        if temp then values.temp = tonumber(temp) pcall(drawValues) elseif #got == 0 then weatherAt = t + 600 end
        note("기온 물음: " .. phoneSeen)
        if not uploadAt then uploadAt = t + 3 end
    elseif LIST_ON and face and t - lastRefresh >= 10 and t - lastTouch >= 3 and t - lastLaunch > 6 then
        lastRefresh = t
        pcall(refreshList)
    elseif face and side == "clock" and t - startTime >= 25 and t - lastTouch >= 5 and not probed then
        probed = true
        safe(probeApps)
    elseif isFace and face and t >= updateAt and t - lastLaunch > 6 then
        updateAt = t + 6 * 3600
        safe(checkUpdate)
    elseif uploadAt and t >= uploadAt and t - lastLaunch > 6 then
        uploadAt = nil
        safe(uploadReport)
    end
    __rw6FaceTimer = lvgl.Timer { period = 1000, repeat_count = 1, cb = function() __rw6FaceTimer = nil tick() end }
end

---------------------------------------------------------------- 그림 묶음 받기·풀기
local waitLabel = lvgl.Label(panel, { x = 40, y = 200, w = W - 80, h = 120, text = "", text_color = "#e2e5eb", text_font = font })
local function start()
    waitLabel:add_flag(lvgl.FLAG.HIDDEN)
    loadKeys()
    local ok, err = pcall(buildFace)
    if not ok then      -- 그림 위에 보이도록 새 글자 칸을 만든다
        lvgl.Label(panel, { x = 40, y = 200, w = W - 80, h = 120, text = "화면 만들기 X\n" .. tostring(err), text_color = "#ffd166", text_font = font })
        note("화면 만들기 X " .. tostring(err))
    end
    weatherAt = now() + 2
    if LIST_ON then pcall(refreshList) end
    tick()
end
local function ready()
    return readAll(dir .. "ver.txt", 16) == PAK_VER and readAll(dir .. "bg.png", 4) == "\137PNG"
end
local function unpack(data)
    local count = tonumber(string.match(data, "^RW6PAK 1 (%d+)\n"))
    if not count then return nil, "묶음 꼴이 다름 (" .. #data .. "바이트)" end
    local pos = string.find(data, "\n", 1, true) + 1
    local done = 0
    local function step()
        for _ = 1, 12 do
            if done >= count then
                if not writeAll(dir .. "ver.txt", PAK_VER) or not ready() then waitLabel:set { text = "그림 저장 X\n" .. dir } return end
                start()
                return
            end
            local lineEnd = string.find(data, "\n", pos, true)
            local name, size = string.match(string.sub(data, pos, (lineEnd or pos) - 1), "^(%S+) (%d+)$")
            size = tonumber(size)
            if not lineEnd or not name or lineEnd + size > #data then waitLabel:set { text = "묶음이 잘림 X\n" .. done .. "/" .. count } return end
            if not writeAll(dir .. name, string.sub(data, lineEnd + 1, lineEnd + size)) then
                waitLabel:set { text = "그림 저장 X\n" .. dir .. name } return
            end
            pos = lineEnd + size + 1
            done = done + 1
        end
        waitLabel:set { text = "그림 푸는 중 " .. done .. "/" .. count }
        __rw6FaceTimer = lvgl.Timer { period = 30, repeat_count = 1, cb = function() __rw6FaceTimer = nil step() end }
    end
    step()
    return true
end
-- 시계 쪽이 보이게 먼저 옮겨 둠(그림을 받는 동안의 안내 글도 시계 쪽에 있음). 화면이 덜 짜였으면 안 먹을 수 있어 1초 일에서 다시 확인.
safe(keepPlace, now())
local quickTries = 0
local function quickPlace()
    __rw6FacePlace = nil
    if placed or quickTries >= 10 then return end
    quickTries = quickTries + 1
    safe(keepPlace, now())
    if not placed then __rw6FacePlace = lvgl.Timer { period = 200, repeat_count = 1, cb = quickPlace } end
end
__rw6FacePlace = lvgl.Timer { period = 100, repeat_count = 1, cb = quickPlace }
if ready() then
    start()
else
    waitLabel:set { text = "그림을 받는 중입니다\n(처음 한 번, 10초쯤)" }
    __rw6FaceTimer = lvgl.Timer { period = 300, repeat_count = 1, cb = function()
        __rw6FaceTimer = nil
        local path = tmp .. "rw6-face.pak"
        os.remove(path)
        safe(os.execute, "curl " .. PAK_URL .. " -o " .. path)
        local data = readAll(path)
        os.remove(path)
        if not data or #data < 1000 then waitLabel:set { text = "그림을 못 받음 X\n인터넷(폰 Mi Manager 연결)을 확인하세요" } return end
        local ok, err = unpack(data)
        if not ok then waitLabel:set { text = "그림 풀기 X\n" .. tostring(err) } end
    end }
end
-- 패처 목록(Test-Face)으로 돌렸으면: 방금 받은 이 파일을 정식 워치페이스(DK_07 Lua)가 쓰는 자리에도 넣어 둠 → 그쪽도 다음에 켜질 때 이 판
if not isFace then
    pcall(function()
        local mine = readAll(safe(os.getenv, "RW6FACE_SELF") or "/tmp/rw6-test.lua", 400000)
        if mine and string.find(mine, "local FACE_VER = " .. FACE_VER .. "\n", 1, true) and string.find(mine, "-- RW6FACE " .. "END", 1, true)
            and readAll(dir .. "face.lua", 400000) ~= mine then
            note("정식판 파일을 " .. FACE_VER .. "판으로 바꿔 둠: " .. tostring(writeAll(dir .. "face.lua", mine)))
        end
    end)
end
log("Lua 워치페이스 시험판을 띄웠습니다.")
-- RW6FACE END
