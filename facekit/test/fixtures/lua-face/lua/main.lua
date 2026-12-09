-- A red box under the battery number, and a green one that the band's data moves.
local lvgl = require("lvgl")
local dataman = require("dataman")
local root = lvgl.Object(nil, { w = 212, h = 520, bg_opa = 0, border_width = 0, pad_all = 0 })
lvgl.Object(root, { x = 40, y = 280, w = 132, h = 80, radius = 0, bg_color = "#ff0000", bg_opa = 255, border_width = 0 })
local green = lvgl.Object(root, { x = 0, y = 100, w = 20, h = 20, radius = 0, bg_color = 0x00ff00, bg_opa = 255, border_width = 0 })
dataman.subscribe("batteryLevel", green, function(obj, value) obj:set { x = value // 256 } end)
