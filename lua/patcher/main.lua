-- RW6 글꼴 패처 워치페이스의 시작 파일: 저장소에서 패처 본체(lua/rw6-patcher.lua)를 받아 실행한다.
-- 본체를 고치면 워치페이스를 다시 깔지 않아도 다음에 열 때 새 본체가 돈다.
local lvgl = require("lvgl")
local URL = "https://raw.githubusercontent.com/Hug-Double-K/RW6-SmallFont-Patcher/main/lua/rw6-patcher.lua"
local PATH = "/tmp/rw6-patcher.lua"

local root = lvgl.Object(nil, {
    w = lvgl.HOR_RES(), h = lvgl.VER_RES(), align = lvgl.ALIGN.CENTER,
    bg_color = "#0e1116", border_width = 0, pad_all = 0,
})
root:clear_flag(lvgl.FLAG.SCROLLABLE)
root:add_flag(lvgl.FLAG.EVENT_BUBBLE)
local msg = lvgl.Label(root, {
    x = 30, y = 200, w = lvgl.HOR_RES() - 60, text = "패처를 불러오는 중…",
    text_color = "#dfe4ec", text_font = lvgl.Font("MiSans-Medium", 18),
})
local again = lvgl.Object(root, {
    x = 116, y = 330, w = 200, h = 58, radius = 14,
    bg_color = "#1d222b", border_width = 2, border_color = "#8fd3ff", pad_all = 0,
})
again:clear_flag(lvgl.FLAG.SCROLLABLE)
again:add_flag(lvgl.FLAG.CLICKABLE)
again:add_flag(lvgl.FLAG.EVENT_BUBBLE)
again:add_flag(lvgl.FLAG.HIDDEN)
lvgl.Label(again, { text = "다시", align = lvgl.ALIGN.CENTER, text_color = "#8fd3ff", text_font = lvgl.Font("MiSans-Medium", 18) })

local trying = false
local function start()
    if trying then return end
    trying = true
    again:add_flag(lvgl.FLAG.HIDDEN)
    msg:set { text = "패처를 불러오는 중…" }
    lvgl.Timer { period = 100, repeat_count = 1, cb = function()
        os.remove(PATH)
        os.execute("curl " .. URL .. " -o " .. PATH)
        local chunk, err = loadfile(PATH)
        if chunk then
            root:add_flag(lvgl.FLAG.HIDDEN)
            local ok, e = pcall(chunk)
            if ok then return end
            err = e
            root:clear_flag(lvgl.FLAG.HIDDEN)
        end
        trying = false
        msg:set { text = "불러오지 못했어요.\n폰의 Mi Manager 연결을 확인하고 [다시] 를 누르세요.\n\n" .. tostring(err):sub(1, 120) }
        again:clear_flag(lvgl.FLAG.HIDDEN)
    end }
end
again:onevent(lvgl.EVENT.CLICKED, start)
start()
