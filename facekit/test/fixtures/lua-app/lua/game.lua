-- A tiny Lua app: a dot on a dark screen.
local lvgl = require("lvgl")
local root = lvgl.Object(nil, { w = 212, h = 520, bg_color = "#000000", bg_opa = 255 })
lvgl.Image(root, { x = 100, y = 250, src = SCRIPT_PATH .. "img/dot.bin" })
