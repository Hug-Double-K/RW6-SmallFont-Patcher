-- 그 밖의 길: 공간 부족, 그만두기, Test- 고리, 지원 안 하는 기기
os.execute_real = os.execute
local mock = dofile("mock.lua")
package.preload["lvgl"] = function() return mock end
local REPO = os.getenv("PACK")
local cmds, dev = {}, os.getenv("DEVNAME") or "REDMI Watch 6"
os.execute = function(c)
    cmds[#cmds + 1] = c
    local p = c:match("^test %-d (%S+)$") if p then return os.rename(p, p) and 0 or 1 end
    p = c:match("^mkdir (%S+)$") if p then os.execute_real("mkdir -p " .. p) return 0 end
    p = c:match("^uname %-n > (%S+)$") if p then local f = io.open(p, "wb") f:write(dev .. "\n") f:close() return 0 end
    p = c:match("^getprop ro.build.version > (%S+)$") if p then local f = io.open(p, "wb") f:write("3.100.043\n") f:close() return 0 end
    p = c:match("^df > (%S+)$") if p then local f = io.open(p, "wb") f:write("Block Number Total Used Available Mounted\n4096 9000 100 1000 /data\n") f:close() return 0 end
    local url, dst = c:match("^curl (%S+) %-o (%S+)$")
    if url then
        local rel = url:match("/main/(.*)$")
        local a = io.open(REPO .. rel, "rb")
        local b = io.open(dst, "wb") b:write(a and a:read("a") or "404: Not Found") b:close() if a then a:close() end
        return 0
    end
    return 0
end
local function text(o) return o.props.text or "" end
local function find(kind, txt) for _, o in ipairs(mock.created) do if o.kind == kind and o.props.text == txt then return o end end end
local S = assert(loadfile(REPO .. "lua/rw6-patcher.lua"))()
local box for _, o in ipairs(mock.created) do if o.kind == "Textarea" then box = o end end
if dev ~= "REDMI Watch 6" then
    assert(text(box):find("지원하지 않아요", 1, true))
    print("통과: 다른 기기") return
end
local A = find("Label", "패치").parent
A:fire(mock.EVENT.CLICKED) mock.pump()
-- 공간 부족(4096*1000 = 4MB)
find("Label", "NanumSmall80Body").parent:fire(mock.EVENT.CLICKED) mock.pump()
local start = find("Label", "받기 시작") assert(start)
start.parent:fire(mock.EVENT.CLICKED) mock.pump()
assert(text(box):find("저장 공간이 부족해요", 1, true), text(box))
-- 그만두기
local stop = find("Label", "그만두기") stop.parent:fire(mock.EVENT.CLICKED) mock.pump()
assert(text(box):find("그만뒀어요", 1, true))
assert(not io.open(os.getenv("RW6P_STATE"), "rb"), "그만둔 뒤에도 이어서 할 일이 남음")
assert(find("Label", "패치") and find("Label", "되돌리기"))
-- Test- 고리: 목록에서 Test-Face 를 고르면 lua/Test-Face.lua 를 받음
cmds = {}
local A2 = find("Label", "패치").parent
A2:fire(mock.EVENT.CLICKED) mock.pump()
local rows = {} for _, o in ipairs(mock.created) do if o.kind == "Label" and o.props.text == "Test-Face" then rows[#rows + 1] = o end end
rows[#rows].parent:fire(mock.EVENT.CLICKED)
local got = false
local ok = pcall(mock.pump)
for _, c in ipairs(cmds) do if c:find("/lua/Test-Face.lua", 1, true) then got = true end end
assert(got, "Test-Face 를 받지 않음")
print("통과: 공간 부족·그만두기·Test- 고리")
