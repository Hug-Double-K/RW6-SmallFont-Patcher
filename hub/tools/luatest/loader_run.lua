-- lua/patcher/main.lua(시작 파일): 본체를 받아 실행, 못 받으면 [다시]
local real = os.execute
local mock = dofile("mock.lua")
package.preload["lvgl"] = function() return mock end
local REPO = os.getenv("PACK")
local fail = 1
os.execute = function(c)
    local url, dst = c:match("^curl (%S+) %-o (%S+)$")
    if url then
        if fail > 0 then fail = fail - 1 local f = io.open(dst, "wb") f:write("<html>오류") f:close() return 0 end
        local a = io.open(REPO .. url:match("/main/(.*)$"), "rb") local b = io.open(dst, "wb") b:write(a:read("a")) a:close() b:close() return 0
    end
    local p = c:match("> (%S+)$")
    if c:match("^uname") then local f = io.open(p, "wb") f:write("REDMI Watch 6\n") f:close() end
    if c:match("^getprop") then local f = io.open(p, "wb") f:write("3.100.043\n") f:close() end
    local d = c:match("^test %-d (%S+)$") if d then return os.rename(d, d) and 0 or 1 end
    d = c:match("^mkdir (%S+)$") if d then real("mkdir -p " .. d) return 0 end
    return 0
end
assert(loadfile(REPO .. "lua/patcher/main.lua"))()
mock.pump()
local function find(t) for _, o in ipairs(mock.created) do if o.props.text and tostring(o.props.text):find(t, 1, true) then return o end end end
assert(find("불러오지 못했어요"), "실패 안내 없음")
local again for _, o in ipairs(mock.created) do if o.kind == "Label" and o.props.text == "다시" then again = o.parent end end
assert(not again.flags[mock.FLAG.HIDDEN])
again:fire(mock.EVENT.CLICKED) mock.pump()
local m = find("불러오") assert(find("버전: 3.100.043"), "본체가 안 돎: " .. tostring(m and m.props.text))
print("통과: 시작 파일(실패 뒤 다시 → 본체 실행)")
