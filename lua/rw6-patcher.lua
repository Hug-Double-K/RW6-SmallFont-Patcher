-- RW6 글꼴 패처 (Hug-Double-K) — 워치 화면에서 저장소의 패치 묶음(RW6PATCH 1)을 받아 씀.
-- 흐름: 켜면 기기 확인 → [패치] 목록에서 고르기 → [시작] → 칸마다 받기·쓰기·확인 → 재시작
--       → 다시 켜면 [이어서]. [되돌리기] 는 원래 글꼴 묶음(_restore)을 같은 방법으로 씀.
-- 쓰기는 칸 하나씩만 하고, 칸마다 워치를 다시 켬(바뀐 글꼴을 읽게).
local lvgl = require("lvgl")

local REPO = "https://raw.githubusercontent.com/Hug-Double-K/RW6-SmallFont-Patcher/main/"
local env = os.getenv or function() return nil end
local TMP = env("RW6P_TMP") or "/tmp/rw6p"            -- 작은 임시 파일
local DL = env("RW6P_DL") or "/data/rw6p-dl"          -- 받은 조각(재시작해도 남게 /data)
local STATE = env("RW6P_STATE") or "/data/rw6p.state" -- 이어서 할 일
local MIN_FREE = 15 * 1024 * 1024

local W, H = lvgl.HOR_RES(), lvgl.VER_RES()
local F18 = lvgl.Font("MiSans-Medium", 18)

local S = {}            -- 상태 한곳에
S.busy = false

----------------------------------------------------------------- 화면
local root = lvgl.Object(nil, {
    w = W, h = H, align = lvgl.ALIGN.CENTER,
    bg_color = "#0e1116", border_width = 0, pad_all = 0,
})
root:clear_flag(lvgl.FLAG.SCROLLABLE)
root:add_flag(lvgl.FLAG.EVENT_BUBBLE)   -- 길게 누르기 → 워치페이스 바꾸기

lvgl.Label(root, {
    x = 24, y = 40, text = "RW6 글꼴 패처", text_color = "#8fd3ff", text_font = F18,
})
local stepLabel = lvgl.Label(root, {
    x = 24, y = 66, w = W - 48, text = "", text_color = "#ffd166", text_font = F18,
})

local box = lvgl.Textarea(root, {
    x = 20, y = 96, w = W - 40, h = H - 96 - 116,
    text = "", radius = 12, border_width = 1, border_color = "#2f3542",
    bg_color = "#171b22", text_color = "#dfe4ec", text_font = F18,
    pad_all = 12, pad_bottom = 40,
})
box:add_flag(lvgl.FLAG.SCROLLABLE)
box:add_flag(lvgl.FLAG.EVENT_BUBBLE)

local lines = {}
local function say(text)
    lines[#lines + 1] = text
    if #lines > 60 then table.remove(lines, 1) end
    box:set { text = table.concat(lines, "\n") }
end
local function step(text) stepLabel:set { text = text or "" } end

local function button(x, w, text, color)
    local b = lvgl.Object(root, {
        x = x, y = H - 108, w = w, h = 58, radius = 14,
        bg_color = "#1d222b", border_width = 2, border_color = color, pad_all = 0,
    })
    b:clear_flag(lvgl.FLAG.SCROLLABLE)
    b:add_flag(lvgl.FLAG.CLICKABLE)
    b:add_flag(lvgl.FLAG.EVENT_BUBBLE)
    local l = lvgl.Label(b, { text = text, align = lvgl.ALIGN.CENTER, text_color = color, text_font = F18 })
    return { obj = b, label = l, color = color }
end
local half = (W - 40 - 10) // 2
local btnA = button(20, half, "패치", "#7ee0a1")
local btnB = button(30 + half, half, "되돌리기", "#ff9f95")

local function show(b, on) if on then b.obj:clear_flag(lvgl.FLAG.HIDDEN) else b.obj:add_flag(lvgl.FLAG.HIDDEN) end end
local function setButtons(aText, bText)
    show(btnA, aText ~= nil); show(btnB, bText ~= nil)
    if aText then btnA.label:set { text = aText } end
    if bText then btnB.label:set { text = bText } end
end

----------------------------------------------------------------- 도움 함수
local function run(cmd)
    local a, _, c = os.execute(cmd)
    return a == 0 or (a == true and (c == nil or c == 0))
end
local function slurp(path)
    local f = io.open(path, "rb")
    if not f then return nil end
    local s = f:read("a")
    f:close()
    return s
end
local function spit(path, s)
    local f = io.open(path, "wb")
    if not f then return false end
    f:write(s)
    f:close()
    return true
end
local function fsize(path)
    local f = io.open(path, "rb")
    if not f then return nil end
    local n = f:seek("end")
    f:close()
    return n
end
local function firstLine(path)
    local s = slurp(path)
    return s and s:match("^[^\r\n]*") or nil
end
-- 워치의 curl 은 옵션을 적게 씀(주소와 -o 만). 받은 내용은 부르는 쪽이 크기·모양으로 확인.
local function fetch(url, path)
    os.remove(path)
    run("curl " .. url .. " -o " .. path)
    return fsize(path) ~= nil
end
local function mkdir(path)
    if not run("test -d " .. path) then run("mkdir " .. path) end
    return run("test -d " .. path)
end
local function after(ms, fn)
    S.timer = lvgl.Timer { period = ms, repeat_count = 1, cb = function()
        S.timer = nil
        local ok, err = pcall(fn)
        if not ok then
            S.busy = false
            say("오류: " .. tostring(err))
            say("버튼을 다시 누르면 이어서 해요.")
        end
    end }
end
local function freeBytes()
    local out = TMP .. "/df.txt"
    if not run("df > " .. out) then return nil end
    for l in (slurp(out) or ""):gmatch("[^\r\n]+") do
        local bs, avail = l:match("^%s*(%d+)%s+%d+%s+%d+%s+(%d+)%s+/data%s*$")
        if bs then return tonumber(bs) * tonumber(avail) end
    end
    return nil
end

----------------------------------------------------------------- 묶음 설명서
-- info.txt → { slot, target, device, start, stop, pieces = { {name, at, len, bs} … } }
local function parseInfo(text)
    if not text or not text:match("^RW6PATCH 1\n") or not text:match("\nend\n?$") then return nil end
    local t = { pieces = {} }
    for l in text:gmatch("[^\n]+") do
        local k, rest = l:match("^(%S+)%s*(.*)$")
        if k == "slot" or k == "target" or k == "device" then t[k] = rest
        elseif k == "range" then
            local a, b = rest:match("^(%d+) (%d+)$")
            t.start, t.stop = tonumber(a), tonumber(b)
        elseif k == "pieces" then t.count = tonumber(rest)
        elseif k == "piece" then
            local n, at, len, bs = rest:match("^(%w+) (%d+) (%d+) (%d+) %x+$")
            if not n then return nil end
            t.pieces[#t.pieces + 1] = { name = n, at = tonumber(at), len = tonumber(len), bs = tonumber(bs) }
        end
    end
    if t.device ~= "/dev/resource" or not t.start or t.count ~= #t.pieces or t.count == 0 then return nil end
    local total = 0
    for _, p in ipairs(t.pieces) do
        if (p.bs ~= 16 and p.bs ~= 65536) or p.at % p.bs ~= 0 or p.len % p.bs ~= 0
            or p.at < t.start or p.at + p.len > t.stop then return nil end
        total = total + p.len
    end
    if total ~= t.stop - t.start or t.pieces[#t.pieces].at ~= t.start then return nil end
    t.total = total
    return t
end

----------------------------------------------------------------- 이어서 할 일
-- 한 줄씩: 묶음 이름, 칸 목록(쉼표), 끝낸 칸 수, 기기, 버전
local function saveState(done)
    return spit(STATE, table.concat({ S.item, table.concat(S.slots, ","), tostring(done), S.product, S.version }, "\n") .. "\n")
end
local function loadState()
    local s = slurp(STATE)
    if not s then return nil end
    local item, slots, done, product, version = s:match("^([^\n]+)\n([^\n]+)\n(%d+)\n([^\n]+)\n([^\n]+)\n")
    if not item then return nil end
    local list = {}
    for x in slots:gmatch("[^,]+") do list[#list + 1] = x end
    return { item = item, slots = list, done = tonumber(done), product = product, version = version }
end

----------------------------------------------------------------- 기기 확인
local function checkDevice()
    mkdir(TMP)
    run("uname -n > " .. TMP .. "/dev.txt")
    run("getprop ro.build.version > " .. TMP .. "/ver.txt")
    local dev = firstLine(TMP .. "/dev.txt") or ""
    local ver = firstLine(TMP .. "/ver.txt") or ""
    say("기기: " .. dev)
    say("버전: " .. ver)
    if not dev:find("REDMI Watch 6", 1, true) or ver == "" then
        say("이 기기는 지원하지 않아요.")
        return false
    end
    S.product, S.version = "miwear.watch.p65", ver
    S.base = REPO .. "pack/" .. S.product .. "/" .. S.version .. "/"
    return true
end

----------------------------------------------------------------- 목록
local listBox
local function closeList()
    if listBox then listBox:add_flag(lvgl.FLAG.HIDDEN) end
    box:clear_flag(lvgl.FLAG.HIDDEN)
end
local idle, chooseItem, runTest, prepare

local function openList()
    say("목록을 받는 중…")
    local path = TMP .. "/list.txt"
    if not fetch(S.base .. "list.txt", path) then
        say("목록을 못 받았어요. 폰 연결(Mi Manager)을 확인하고 다시 눌러 주세요.")
        return
    end
    local items = {}
    for l in (slurp(path) or ""):gmatch("[^\r\n]+") do
        local name, slots = l:match("^%s*([%w_%-]+)%s*([%w,]*)%s*$")
        if name and name:sub(1, 1) ~= "_" then items[#items + 1] = { name = name, slots = slots } end
    end
    if #items == 0 then
        say("목록을 못 받았어요. 폰 연결(Mi Manager)을 확인하고 다시 눌러 주세요.")
        return
    end
    box:add_flag(lvgl.FLAG.HIDDEN)
    setButtons(nil, nil)
    step("고르세요")
    if listBox then listBox:add_flag(lvgl.FLAG.HIDDEN) end
    listBox = lvgl.Object(root, { x = 20, y = 96, w = W - 40, h = H - 130, pad_all = 0, border_width = 0, bg_opa = 0 })
    listBox:add_flag(lvgl.FLAG.SCROLLABLE)
    listBox:add_flag(lvgl.FLAG.EVENT_BUBBLE)
    table.insert(items, 1, { name = "취소" })
    for i, it in ipairs(items) do
        local row = lvgl.Object(listBox, {
            x = 0, y = (i - 1) * 66, w = W - 48, h = 58, radius = 12,
            bg_color = "#1d222b", border_width = 1, border_color = i == 1 and "#5c6370" or "#8fd3ff", pad_all = 0,
        })
        row:clear_flag(lvgl.FLAG.SCROLLABLE)
        row:add_flag(lvgl.FLAG.CLICKABLE)
        row:add_flag(lvgl.FLAG.EVENT_BUBBLE)
        lvgl.Label(row, { text = it.name, align = lvgl.ALIGN.CENTER, text_color = "#dfe4ec", text_font = F18 })
        row:onevent(lvgl.EVENT.CLICKED, function()
            if S.busy then return end
            closeList()
            if i == 1 then idle() else chooseItem(it) end
        end)
    end
end

----------------------------------------------------------------- 조사용 스크립트(Test-…)
function runTest(name)
    say(name .. " 받는 중…")
    S.busy = true
    after(100, function()
        local path = "/tmp/rw6-test.lua"
        os.remove(path)
        run("curl " .. REPO .. "lua/" .. name .. ".lua -o " .. path)
        local chunk, err = loadfile(path)
        if not chunk then
            S.busy = false
            say("받지 못했거나 읽기 오류: " .. tostring(err))
            return
        end
        box:add_flag(lvgl.FLAG.HIDDEN)
        stepLabel:set { text = "" }
        setButtons(nil, nil)
        local ok, e = pcall(chunk, lvgl, root, say)
        if not ok then
            box:clear_flag(lvgl.FLAG.HIDDEN)
            say("실행 오류: " .. tostring(e))
        end
        S.busy = false
    end)
end

----------------------------------------------------------------- 준비 → 받기 → 쓰기 → 확인
function chooseItem(it)
    if it.name:match("^Test") then return runTest(it.name) end
    local slots = {}
    for x in (it.slots or ""):gmatch("[^,]+") do slots[#slots + 1] = x end
    if #slots == 0 then say("이 항목은 칸 정보가 없어요.") idle() return end
    S.item, S.slots, S.done = it.name, slots, 0
    if not saveState(0) then say("진행 상태를 저장하지 못했어요.") return end
    prepare()
end

local function slotUrl() return S.base .. S.item .. "/" .. S.slots[S.done + 1] .. "/" end

function prepare()
    local slot = S.slots[S.done + 1]
    step(S.item .. "  " .. (S.done + 1) .. "/" .. #S.slots .. "  " .. slot)
    say("")
    say(slot .. " 설명서를 받는 중…")
    local path = TMP .. "/info.txt"
    if not fetch(slotUrl() .. "info.txt", path) then
        say("설명서를 못 받았어요. 다시 눌러 주세요.")
        setButtons("다시", "그만두기")
        S.next = prepare
        return
    end
    local info = parseInfo(slurp(path))
    if not info then
        say("설명서를 제대로 못 받았어요. 다시 눌러 주세요.")
        setButtons("다시", "그만두기")
        S.next = prepare
        return
    end
    S.info = info
    say(info.target .. "  " .. #info.pieces .. "조각 · " .. (info.total // 1024) .. " KB")
    setButtons("받기 시작", "그만두기")
    S.next = function() S.got = 0; S.download() end
end

function S.download()
    if not mkdir(DL) then say("임시 폴더를 만들지 못했어요.") setButtons("다시", "그만두기") S.next = S.download return end
    if S.got == 0 then
        local free = freeBytes()
        if not free then say("저장 공간을 확인하지 못했어요. 다시 눌러 주세요.") setButtons("다시", "그만두기") S.next = S.download return end
        if free < MIN_FREE then say("저장 공간이 부족해요. 워치페이스·녹음을 지우고 다시 해 주세요.") setButtons("다시", "그만두기") S.next = S.download return end
    end
    S.busy = true
    setButtons(nil, nil)
    local function one()
        local p = S.info.pieces[S.got + 1]
        if not p then
            S.busy = false
            say("받기 끝. 쓰기를 시작하면 끝날 때까지 그대로 두세요.")
            setButtons("쓰기 시작", "그만두기")
            S.next = S.write
            return
        end
        local dest = DL .. "/" .. p.name
        if fsize(dest) ~= p.len then
            if not fetch(slotUrl() .. p.name, dest) or fsize(dest) ~= p.len then
                os.remove(dest)
                S.busy = false
                say(p.name .. " 받기 실패. 다시 누르면 이어 받아요.")
                setButtons("이어 받기", "그만두기")
                S.next = S.download
                return
            end
        end
        S.got = S.got + 1
        step(S.item .. "  " .. (S.done + 1) .. "/" .. #S.slots .. "  받기 " .. S.got .. "/" .. #S.info.pieces)
        after(80, one)
    end
    after(80, one)
end

-- 쓰기 스크립트: 조각마다 dd, 성공하면 표시 한 줄. 머리 조각이 설명서 맨 끝이라 마지막에 써짐.
local function script(kind)
    local out = { "set +e" }
    local status = DL .. "/" .. kind .. ".status"
    os.remove(status)
    local rb = DL .. "/rb.tmp"
    for i, p in ipairs(S.info.pieces) do
        local f = DL .. "/" .. p.name
        if kind == "write" then
            out[#out + 1] = string.format("if dd if=%s of=%s bs=%d seek=%d count=%d conv=notrunc; then echo W%d >> %s; fi",
                f, S.info.device, p.bs, p.at // p.bs, p.len // p.bs, i, status)
        else
            out[#out + 1] = "rm " .. rb
            out[#out + 1] = string.format("dd if=%s of=%s bs=%d skip=%d count=%d", S.info.device, rb, p.bs, p.at // p.bs, p.len // p.bs)
            out[#out + 1] = string.format("if cmp %s %s; then echo V%d >> %s; fi", f, rb, i, status)
        end
    end
    if kind ~= "write" then out[#out + 1] = "rm " .. rb end
    local path = DL .. "/" .. kind .. ".sh"
    if not spit(path, table.concat(out, "\n") .. "\n") then return nil end
    return path, status
end

local function allMarked(status, letter)
    local s = slurp(status) or ""
    for i = 1, #S.info.pieces do
        if not s:find("\n" .. letter .. i .. "\n", 1, true) and not s:find("^" .. letter .. i .. "\n") then return false end
    end
    return true
end

local function clearDownloads()
    for _, p in ipairs(S.info and S.info.pieces or {}) do os.remove(DL .. "/" .. p.name) end
    for _, n in ipairs({ "write.sh", "check.sh", "write.status", "check.status", "rb.tmp" }) do os.remove(DL .. "/" .. n) end
end

function S.write()
    for _, p in ipairs(S.info.pieces) do
        if fsize(DL .. "/" .. p.name) ~= p.len then
            say("받은 조각이 모자라요. 다시 받아요.")
            S.got = 0
            return S.download()
        end
    end
    S.busy = true
    setButtons(nil, nil)
    say("쓰는 중… (화면을 끄지 마세요)")
    after(150, function()
        local sh, status = script("write")
        if not sh then error("쓰기 스크립트를 만들지 못했어요") end
        run("sh " .. sh)
        if not allMarked(status, "W") then
            S.busy = false
            say("쓰기가 끝까지 안 됐어요. 다시 눌러 주세요(같은 조각을 다시 써요).")
            setButtons("다시 쓰기", nil)
            S.next = S.write
            return
        end
        say("쓰기 끝. 확인하는 중…")
        after(150, function()
            local sh2, status2 = script("check")
            run("sh " .. sh2)
            if not allMarked(status2, "V") then
                S.busy = false
                say("확인에서 다른 곳이 있어요. 다시 써요.")
                setButtons("다시 쓰기", nil)
                S.next = S.write
                return
            end
            clearDownloads()
            S.done = S.done + 1
            if not saveState(S.done) then say("진행 상태를 저장하지 못했어요.") end
            local last = S.done >= #S.slots
            if last then os.remove(STATE) end
            say(last and "모두 끝났어요. 5초 뒤 워치를 다시 켭니다."
                or ("O " .. S.info.slot .. " 끝. 5초 뒤 워치를 다시 켭니다.\n켜지면 패처를 다시 열고 [이어서] 를 누르세요."))
            step(last and "완료" or ("다음: " .. S.slots[S.done + 1]))
            after(5000, function() run("reboot") end)
        end)
    end)
end

----------------------------------------------------------------- 처음 화면
function idle()
    S.next = nil
    closeList()
    local st = loadState()
    if st and st.product == S.product and st.version == S.version and st.done < #st.slots then
        S.item, S.slots, S.done = st.item, st.slots, st.done
        step("이어서 할 일이 있어요")
        say("")
        say((S.item == "_restore" and "되돌리기" or S.item) .. " : " .. S.done .. "/" .. #S.slots .. " 칸 끝남")
        setButtons("이어서", "그만두기")
        S.next = prepare
        return
    end
    step("")
    setButtons("패치", "되돌리기")
end

local function stopAll()
    os.remove(STATE)
    clearDownloads()
    S.item, S.info = nil, nil
    say("그만뒀어요. (이미 쓴 칸은 그대로예요. 원래대로 하려면 [되돌리기])")
    idle()
end

btnA.obj:onevent(lvgl.EVENT.CLICKED, function()
    if S.busy then return end
    if S.next then local f = S.next; S.next = nil; return f() end
    if not S.product then return end
    openList()
end)
btnB.obj:onevent(lvgl.EVENT.CLICKED, function()
    if S.busy then return end
    if S.item then return stopAll() end
    if not S.product then return end
    S.item, S.slots, S.done = "_restore", { "Medium", "Demibold", "Regular" }, 0
    if not saveState(0) then say("진행 상태를 저장하지 못했어요.") return end
    say("원래 글꼴로 되돌립니다.")
    prepare()
end)

say("저장소에서 글꼴 묶음을 받아 워치에 씁니다.")
say("쓰는 동안 화면을 켜 두고, 폰과 가까이 두세요.")
say("")
if checkDevice() then idle() else setButtons(nil, nil) end

-- 시험용으로 안을 들여다볼 수 있게
return S
