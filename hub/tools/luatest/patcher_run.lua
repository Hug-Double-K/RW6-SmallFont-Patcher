-- rw6-patcher.lua 를 가짜 워치로 끝까지 돌려 본다.
-- 장치(/dev/resource)는 큰 빈 파일 DEVICE 로, curl 은 저장소 폴더 PACK 에서 복사, sh 는 우리가 쓰는 줄만 해석.
-- 환경: DEVICE, PACK(저장소 루트), WORK(임시 폴더), ITEM(고를 항목), FAIL(실패 넣기: dl3 / w1 / v2 / list / info)
os.execute_real = os.execute
local mock = dofile("mock.lua")
package.preload["lvgl"] = function() return mock end
local DEVICE, REPO, WORK = os.getenv("DEVICE"), os.getenv("PACK"), os.getenv("WORK")
local ITEM, FAIL = os.getenv("ITEM") or "NanumSmall85Body", os.getenv("FAIL") or ""
local URL = "https://raw.githubusercontent.com/Hug-Double-K/RW6-SmallFont-Patcher/main/"
local log, reboots, curls = {}, 0, 0
local failed = {}
local function once(tag) if FAIL:find(tag, 1, true) and not failed[tag] then failed[tag] = true return true end end

local function fsize(p) local f = io.open(p, "rb") if not f then return nil end local n = f:seek("end") f:close() return n end
local function copy(src, dst)
    local a = io.open(src, "rb") if not a then return false end
    local d = a:read("a") a:close()
    local b = io.open(dst, "wb") b:write(d) b:close() return true
end
local function dd(args)
    local function g(k) return args:match(k .. "=(%S+)") end
    local inf, outf, bs, cnt = g("if"), g("of"), tonumber(g("bs")), tonumber(g("count"))
    local seek, skip = tonumber(g("seek") or 0), tonumber(g("skip") or 0)
    if inf == "/dev/resource" then inf = DEVICE end
    if outf == "/dev/resource" then outf = DEVICE end
    local a = io.open(inf, "rb") if not a then return false end
    a:seek("set", skip * bs)
    local data = a:read(bs * cnt) a:close()
    if not data or #data ~= bs * cnt then return false end
    local b
    if outf == DEVICE then b = io.open(outf, "r+b") else b = io.open(outf, "wb") end
    if not b then return false end
    b:seek("set", seek * bs) b:write(data) b:close()
    return true
end
local function cmp(a, b)
    local x, y = io.open(a, "rb"), io.open(b, "rb")
    if not x or not y then return false end
    local r = x:read("a") == y:read("a") x:close() y:close() return r
end
local dfFree = os.getenv("FREE") or "4096 9000 100 8000 /data"
local function sh(path)
    for l in io.lines(path) do
        local cond, tail = l:match("^if (.-); then (.-); fi$")
        local function echo(t) local m, f = t:match("^echo (%S+) >> (%S+)$") local h = io.open(f, "ab") h:write(m .. "\n") h:close() end
        if cond then
            local ok
            if cond:match("^dd ") then
                ok = dd(cond)
                local n = cond:match("W?(%d*)")
                if ok and tail:match("echo W") then
                    local tag = "w" .. tail:match("echo W(%d+)")
                    if once(tag) then ok = false end
                end
            elseif cond:match("^cmp ") then
                local a, b = cond:match("^cmp (%S+) (%S+)$")
                ok = cmp(a, b)
                if ok and once("v" .. tail:match("echo V(%d+)")) then ok = false end
            else error("모르는 조건 " .. cond) end
            if ok then echo(tail) end
        elseif l:match("^dd ") then dd(l)
        elseif l:match("^rm ") then os.remove(l:match("^rm (%S+)$"))
        elseif l == "set +e" then
        else error("모르는 줄: " .. l) end
    end
end
os.execute = function(cmd)
    log[#log + 1] = cmd
    local p = cmd:match("^test %-d (%S+)$")
    if p then local ok = os.rename(p, p) return ok and 0 or 1 end
    p = cmd:match("^mkdir (%S+)$")
    if p then os.execute_real("mkdir -p " .. p) return 0 end
    p = cmd:match("^uname %-n > (%S+)$")
    if p then local f = io.open(p, "wb") f:write("REDMI Watch 6\n") f:close() return 0 end
    p = cmd:match("^getprop ro.build.version > (%S+)$")
    if p then local f = io.open(p, "wb") f:write("3.100.043\n") f:close() return 0 end
    p = cmd:match("^df > (%S+)$")
    if p then local f = io.open(p, "wb") f:write("Block Number Total Used Available Mounted\n" .. dfFree .. "\n") f:close() return 0 end
    local url, dst = cmd:match("^curl (%S+) %-o (%S+)$")
    if url then
        curls = curls + 1
        local rel = url:sub(#URL + 1)
        if (FAIL:find("list", 1, true) and rel:match("list%.txt$") and once("list"))
            or (rel:match("info%.txt$") and once("info")) then
            local f = io.open(dst, "wb") f:write("404: Not Found") f:close() return 0
        end
        local piece = rel:match("/(p%d%d)$")
        if piece and FAIL:find("dl", 1, true) then
            local n = tonumber(piece:sub(2)) if once("dl" .. n) then local f = io.open(dst, "wb") f:write("half") f:close() return 0 end
        end
        if not copy(REPO .. rel, dst) then local f = io.open(dst, "wb") f:write("404: Not Found") f:close() end
        return 0
    end
    p = cmd:match("^sh (%S+)$")
    if p then sh(p) return 0 end
    if cmd == "reboot" then reboots = reboots + 1 return 0 end
    error("모르는 명령: " .. cmd)
end

local function boot()
    mock.created, mock.timers = {}, {}
    local chunk = assert(loadfile(REPO .. "lua/rw6-patcher.lua"))
    local S = chunk()
    local btnA, btnB, box
    local objs = {}
    for _, o in ipairs(mock.created) do
        if o.kind == "Textarea" then box = o end
        if o.kind == "Object" and o.props.h == 58 and o.props.y == mock.VER_RES() - 108 then objs[#objs + 1] = o end
    end
    btnA, btnB = objs[1], objs[2]
    return S, btnA, btnB, box
end
local function pumpAll(limit)
    for _ = 1, limit or 400 do
        if #mock.timers == 0 then return end
        mock.pump()
    end
end
local function text(box) return box.props.text or "" end
local function labelOf(btn) for _, o in ipairs(mock.created) do if o.kind == "Label" and o.parent == btn then return o.props.text end end end
local function hidden(o) return o.flags[mock.FLAG.HIDDEN] end
local function press(btn) assert(not hidden(btn), "숨은 버튼을 누름") btn:fire(mock.EVENT.CLICKED) pumpAll() end

-- 한 바퀴: 패치(목록에서 ITEM) 또는 되돌리기(ITEM=_restore)
local S, A, B, box = boot()
assert(text(box):find("버전: 3.100.043", 1, true), text(box))
assert(labelOf(A) == "패치" and labelOf(B) == "되돌리기")
if ITEM == "_restore" then
    press(B)
else
    press(A)
    if FAIL:find("list", 1, true) then
        assert(text(box):find("목록을 못 받았어요", 1, true)); press(A)
    end
    -- 목록 줄 찾기
    local row
    for _, o in ipairs(mock.created) do
        if o.kind == "Label" and o.props.text == ITEM and o.parent and o.parent.kind == "Object" then row = o.parent end
    end
    assert(row, "목록에 " .. ITEM .. " 없음")
    row:fire(mock.EVENT.CLICKED) pumpAll()
end
local rounds, seen = 0, 0
while true do
    rounds = rounds + 1
    assert(rounds < 60, "끝나지 않음")
    if hidden(A) then
        -- 끝난 칸이면 재시작이 이미 일어났음
        pumpAll()
        if reboots > seen then
            seen = reboots
            if text(box):find("모두 끝났어요", 1, true) then break end
            S, A, B, box = boot()                -- 다시 켬
            assert(labelOf(A) == "이어서", "재시작 뒤 이어서가 아님: " .. tostring(labelOf(A)))
        else
            error("멈춤: " .. text(box):sub(-300))
        end
    end
    -- 받기를 마친 뒤(쓰기 전) 전원이 꺼진 것처럼: 한 번만
    if os.getenv("MIDBOOT") and labelOf(A) == "쓰기 시작" and not failed.midboot then
        failed.midboot = true
        S, A, B, box = boot()
        assert(labelOf(A) == "이어서", "중간 재시작 뒤 이어서가 아님")
    end
    press(A)
end
local fired = {}
for k in pairs(failed) do fired[#fired + 1] = k end
table.sort(fired)
print(string.format("통과 %s FAIL=%s (일어난 것: %s) 재시작 %d curl %d", ITEM, FAIL, table.concat(fired, ","), reboots, curls))
