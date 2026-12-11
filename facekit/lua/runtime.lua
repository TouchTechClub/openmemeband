-- Facekit's stand-in for the band's Lua runtime, used for previews and checks. It records what a script draws
-- (a tree of objects with their properties) instead of drawing it, and notes anything it doesn't know.
-- The host sets OMB_APP (true for an app-mode script), OMB_TOPICS (dataman topic → value), OMB_NOW (seconds since 1970, the simulated local time) and
-- OMB_IMAGE_SIZES (packed image path → { w, h }) before loading this file.

local OMB = { roots = {}, timers = {}, anims = {}, subs = {}, notes = {}, noted = {}, topics = {}, topicSeen = {}, screenCallback = false }
_G.OMB = OMB

-- Every topic name the script subscribes to, in order, so the build can refuse ones no band has confirmed.
local function sawTopic(name)
  name = tostring(name)
  if not OMB.topicSeen[name] then
    OMB.topicSeen[name] = true
    OMB.topics[#OMB.topics + 1] = name
  end
end

local function note(key, text)
  if not OMB.noted[key] then
    OMB.noted[key] = true
    OMB.notes[#OMB.notes + 1] = text
  end
end

-- Objects --------------------------------------------------------------------------------------------------------

local HIDDEN = 1
local Node = {}
local NodeMeta = {
  __index = function(self, key)
    local method = Node[key]
    if method then return method end
    note("method:" .. key, "obj:" .. key .. "() isn't known to the preview; it does nothing there")
    return function() return nil end
  end,
}

local nextId = 0
local function newNode(kind, parent, props)
  nextId = nextId + 1
  -- Every field a node can have is set here: reading a missing one would look like an unknown method.
  local node = setmetatable({ id = nextId, kind = kind, props = {}, children = {}, hidden = false, handlers = {}, parent = false, deleted = false }, NodeMeta)
  if type(props) == "table" then for k, v in pairs(props) do node.props[k] = v end end
  if parent ~= nil then
    if getmetatable(parent) ~= NodeMeta then error(kind .. ": the parent isn't an lvgl object", 3) end
    node.parent = parent
    parent.children[#parent.children + 1] = node
  else
    OMB.roots[#OMB.roots + 1] = node
  end
  return node
end

local function detach(node)
  local list = node.parent and node.parent.children or OMB.roots
  for i, child in ipairs(list) do
    if child == node then table.remove(list, i) return end
  end
end

function Node:set(props)
  if type(props) ~= "table" then error("obj:set expects a table of properties", 2) end
  for k, v in pairs(props) do self.props[k] = v end
end
function Node:set_style(a, b)
  if type(a) == "table" then self:set(a) elseif type(a) == "string" then self.props[a] = b end
end
function Node:add_flag(flag) if (flag or 0) & HIDDEN ~= 0 then self.hidden = true end end
function Node:clear_flag(flag) if (flag or 0) & HIDDEN ~= 0 then self.hidden = false end end
function Node:has_flag(flag) return (flag or 0) & HIDDEN ~= 0 and self.hidden end
function Node:is_visible() return not self.hidden end
function Node:onClicked(fn) self.handlers.clicked = fn end
function Node:onPressed(fn) self.handlers.pressed = fn end
function Node:onevent(code, fn) self.handlers[#self.handlers + 1] = { code = code, fn = fn } end
function Node:delete() detach(self) self.deleted = true end
function Node:clean() self.children = {} end
function Node:get_parent() return self.parent or nil end
function Node:set_parent(parent) detach(self) self.parent = parent parent.children[#parent.children + 1] = self end
function Node:get_child(i) return self.children[(i or 0) + 1] end
function Node:get_child_cnt() return #self.children end
function Node:get_screen() local n = self while n.parent do n = n.parent end return n end
function Node:get_pos() return self.props.x or 0, self.props.y or 0 end
function Node:get_coords()
  local x, y, n = 0, 0, self
  while n do x, y, n = x + (n.props.x or 0), y + (n.props.y or 0), n.parent end
  return { x1 = x, y1 = y, x2 = x + (self.props.w or 0) - 1, y2 = y + (self.props.h or 0) - 1 }
end
function Node:get_state() return 0 end
function Node:add_state() end
function Node:clear_state() end
function Node:add_style() end
function Node:remove_style() end
function Node:remove_all_anim() end
function Node:scroll_to() end
function Node:scroll_by() end
function Node:is_scrolling() return false end
function Node:align_to(base, align, x, y) self.props.x, self.props.y = (base.props.x or 0) + (x or 0), (base.props.y or 0) + (y or 0) end
function Node:set_src(src) self.props.src = src end
function Node:set_pivot(x, y) self.props.pivot = { x = x, y = y } end
function Node:set_offset() end
function Node:get_img_size()
  local size = OMB.imageSize(self.props.src)
  if size then return size.w, size.h end
  return 0, 0
end
function Node:Anim(p)
  local anim = { props = p or {}, node = self, running = p and p.run ~= false }
  function anim:start() self.running = true end
  function anim:stop() self.running = false end
  function anim:delete() self.running = false end
  function anim:set(q) for k, v in pairs(q) do self.props[k] = v end end
  OMB.anims[#OMB.anims + 1] = anim
  return anim
end

-- lvgl -------------------------------------------------------------------------------------------------------------

local lvgl = {
  FLAG = {
    HIDDEN = HIDDEN, CLICKABLE = 2, CLICK_FOCUSABLE = 4, CHECKABLE = 8, SCROLLABLE = 16, SCROLL_ELASTIC = 32,
    SCROLL_MOMENTUM = 64, SCROLL_ONE = 128, SCROLL_CHAIN_HOR = 256, SCROLL_CHAIN_VER = 512, SCROLL_ON_FOCUS = 1024,
    SCROLL_WITH_ARROW = 2048, SNAPPABLE = 4096, PRESS_LOCK = 8192, EVENT_BUBBLE = 16384, GESTURE_BUBBLE = 32768,
    ADV_HITTEST = 65536, IGNORE_LAYOUT = 131072, FLOATING = 262144, OVERFLOW_VISIBLE = 524288,
  },
  EVENT = {
    ALL = 0, PRESSED = 1, PRESSING = 2, PRESS_LOST = 3, SHORT_CLICKED = 4, LONG_PRESSED = 5, LONG_PRESSED_REPEAT = 6,
    CLICKED = 7, RELEASED = 8, SCROLL_BEGIN = 9, SCROLL_END = 10, SCROLL = 11, GESTURE = 12, KEY = 13,
    FOCUSED = 14, DEFOCUSED = 15, VALUE_CHANGED = 28,
  },
  ALIGN = {
    DEFAULT = 0, TOP_LEFT = 1, TOP_MID = 2, TOP_RIGHT = 3, BOTTOM_LEFT = 4, BOTTOM_MID = 5, BOTTOM_RIGHT = 6,
    LEFT_MID = 7, RIGHT_MID = 8, CENTER = 9,
  },
  DIR = { NONE = 0, LEFT = 1, RIGHT = 2, TOP = 4, BOTTOM = 8 },
  SIZE_CONTENT = 0x7fffffff,
  RADIUS_CIRCLE = 0x7fff,
}
function lvgl.OPA(percent) return math.floor((percent or 0) * 255 / 100 + 0.5) end
function lvgl.PCT(n) return { pct = n } end
function lvgl.HOR_RES() return 212 end
function lvgl.VER_RES() return 520 end
function lvgl.Font(name, size, weight) return { font = true, name = name, size = size, weight = weight } end
function lvgl.Object(parent, props) return newNode("obj", parent, props) end
function lvgl.Image(parent, props) return newNode("image", parent, props) end
function lvgl.Label(parent, props) return newNode("label", parent, props) end
function Node:Object(props) return newNode("obj", self, props) end
function Node:Image(props) return newNode("image", self, props) end
function Node:Label(props) return newNode("label", self, props) end
for _, kind in ipairs({ "Pointer", "AnalogTime", "ImageLabel", "ImageBar", "CurvedLabel", "Thumbnail", "ImageLineBar",
  "Led", "List", "Textarea", "Btnmatrix", "Keyboard", "Checkbox", "Calendar", "Roller", "Dropdown" }) do
  local make = function(parent, props)
    note("widget:" .. kind, "lvgl." .. kind .. " isn't drawn in previews")
    return newNode(kind, parent, props)
  end
  lvgl[kind] = make
  Node[kind] = function(self, props) return make(self, props) end
end
function lvgl.Timer(p)
  p = p or {}
  local timer = { period = p.period or 500, cb = p.cb, paused = p.paused == true, deleted = false }
  function timer:pause() self.paused = true end
  function timer:resume() self.paused = false end
  function timer:delete() self.deleted = true end
  function timer:ready() end
  function timer:set(q) for k, v in pairs(q or {}) do self[k] = v end end
  OMB.timers[#OMB.timers + 1] = timer
  return timer
end
local indev = {}
function indev:get_point() return 106, 260 end
function indev:get_gesture_dir() return 0 end
function indev:get_vect() return 0, 0 end
function indev:get_key() return 0 end
function indev:get_scroll_dir() return 0 end
function indev:wait_release() end
lvgl.indev = { get_act = function() return indev end }
setmetatable(lvgl, {
  __index = function(_, key)
    note("lvgl:" .. key, "lvgl." .. key .. " isn't known to the preview")
    return function() return nil end
  end,
})

-- Band modules -----------------------------------------------------------------------------------------------------

local dataman = {}
function dataman.subscribe(name, obj, cb)
  sawTopic(name)
  -- On a Band 10, dataman only exists for face-mode scripts; in a Lua app every subscribe fails like this.
  if OMB_APP then
    note("dataman:app", "dataman.subscribe fails in a Lua app on the band (\"null dataman\"); band data only reaches face-mode scripts")
    error("null dataman", 2)
  end
  if OMB_TOPICS[name] == nil then note("topic:" .. name, "dataman topic \"" .. tostring(name) .. "\" isn't simulated; the preview sends 0") end
  OMB.subs[#OMB.subs + 1] = { name = name, obj = obj, cb = cb }
  return { unsubscribe = function() end }
end

local topic = {}
function topic.subscribe(name, interval, cb)
  sawTopic(name)
  local handle = { name = name }
  function handle:unsubscribe() end
  return handle
end

local vibrator = {
  type = {
    CROWN = 0, KEY_BOARD = 1, WATCH_FACE = 2, SYSTEM_OPRATION = 3, HEALTH_ALERT = 4, SYSTEM_EVENT = 5, NOTIFICATION = 6,
    TARGET_DONE = 7, BREATHING_TRAINING = 8, INCOMING_CALL = 9, CLOCK_ALARM = 10, SLEEP_ALARM = 11,
  },
}
function vibrator.start() return 1 end
function vibrator.cancel() end

local function recorder(name)
  return setmetatable({}, {
    __index = function(_, key)
      note(name .. ":" .. key, name .. "." .. key .. " isn't known to the preview")
      return function() return nil end
    end,
  })
end

navigator = { finish = function() end }
local modules = {
  lvgl = lvgl, dataman = dataman, topic = topic, vibrator = vibrator, navigator = navigator,
  screen = recorder("screen"), miwear = recorder("miwear"), activity = recorder("activity"), animengine = recorder("animengine"),
}
local plainRequire = require
function require(name)
  if modules[name] then return modules[name] end
  return plainRequire(name)
end

-- Time and files ---------------------------------------------------------------------------------------------------

local plainDate = os.date
function os.time(t)
  if t == nil then return OMB_NOW end
  return OMB.timegm(t)
end
function os.date(format, t)
  format = format or "%c"
  if format:sub(1, 1) == "!" then format = format:sub(2) end
  -- OMB_NOW already holds local time; format it without a time-zone shift.
  return plainDate("!" .. format, t or OMB_NOW)
end
function os.clock() return OMB.clock or 0 end
for _, name in ipairs({ "remove", "rename", "execute", "exit", "getenv", "tmpname", "setlocale" }) do
  os[name] = function() note("os:" .. name, "os." .. name .. " isn't allowed in faces") return nil end
end

-- Days from 1970-01-01 to a date (proleptic Gregorian), for os.time { year, month, day, … }.
function OMB.timegm(t)
  local y, m = t.year, t.month
  if m <= 2 then y, m = y - 1, m + 12 end
  local days = 365 * y + y // 4 - y // 100 + y // 400 + (153 * (m - 3) + 2) // 5 + t.day - 719469
  return days * 86400 + (t.hour or 12) * 3600 + (t.min or 0) * 60 + (t.sec or 0)
end

local plainOpen = io.open
function io.open(path, mode)
  path = tostring(path)
  local inside = path:sub(1, #SCRIPT_PATH) == SCRIPT_PATH and not path:find("%.%.", 1)
  if not inside then
    note("io:" .. path, "io.open(\"" .. path .. "\") reaches outside the face's own folder; use SCRIPT_PATH .. name")
    return nil, path .. ": not allowed"
  end
  return plainOpen(path, mode)
end

function OMB.imageSize(src)
  if type(src) ~= "string" then return nil end
  local rel = src:sub(1, #SCRIPT_PATH) == SCRIPT_PATH and src:sub(#SCRIPT_PATH + 1) or src
  rel = rel:gsub("^/+", ""):gsub("//+", "/")
  return OMB_IMAGE_SIZES[rel]
end

-- Running ----------------------------------------------------------------------------------------------------------

local function call(where, fn, ...)
  local ok, err = xpcall(fn, function(e) return tostring(e) end, ...)
  if not ok then error(where .. ": " .. err, 0) end
end

-- Lets the script settle as the face appears: data arrives, timers run for `ms` of simulated time, and animations
-- reach their end.
function OMB.settle(ms)
  OMB.screenCallback = type(_G.ScreenStateChangedCB) == "function"
  -- Data arrives when the face appears and again every second (the band sends timeSecond every second).
  local function deliver()
    for _, sub in ipairs(OMB.subs) do
      if type(sub.cb) == "function" then call("dataman " .. tostring(sub.name), sub.cb, sub.obj, math.floor((OMB_TOPICS[sub.name] or 0) * 256)) end
    end
  end
  deliver()
  for _, timer in ipairs(OMB.timers) do
    if timer.period < 33 then note("period:" .. timer.period, "a timer runs every " .. timer.period .. " ms; 33 ms (30 a second) is the fastest the band draws, and slower saves battery") end
  end
  local elapsed = 0
  while elapsed < ms do
    elapsed = elapsed + 10
    OMB.clock = elapsed / 1000
    if elapsed % 1000 == 0 then deliver() end
    for _, timer in ipairs(OMB.timers) do
      if not timer.paused and not timer.deleted and type(timer.cb) == "function" and elapsed % math.max(10, timer.period // 10 * 10) == 0 then
        call("timer", timer.cb, timer)
      end
    end
  end
  for _, anim in ipairs(OMB.anims) do
    local p = anim.props
    if anim.running and type(p.exec_cb) == "function" then
      local endless = p.repeat_count == -1 or (p.repeat_count or 0) >= 0xffff
      call("animation", p.exec_cb, anim.node, endless and p.start_value or p.end_value)
      if not endless and type(p.done_cb) == "function" then call("animation", p.done_cb, anim, anim.node) end
    end
  end
end

-- The drawn tree as JSON (functions and the band's own handles left out).
local function encode(value, depth)
  depth = depth or 0
  if depth > 40 then return "null" end
  local kind = type(value)
  if kind == "number" then
    if value ~= value or value == math.huge or value == -math.huge then return "0" end
    if math.type(value) == "integer" then return tostring(value) end
    return string.format("%.4f", value)
  elseif kind == "string" then
    return '"' .. value:gsub('[%c"\\]', function(c) return string.format("\\u%04x", c:byte()) end) .. '"'
  elseif kind == "boolean" then
    return tostring(value)
  elseif kind == "table" then
    if getmetatable(value) == NodeMeta then
      if value.deleted then return "null" end
      local children = {}
      for _, child in ipairs(value.children) do
        if not child.deleted then children[#children + 1] = encode(child, depth + 1) end
      end
      return '{"kind":' .. encode(value.kind) .. ',"hidden":' .. tostring(value.hidden) .. ',"props":' .. encode(value.props, depth + 1)
        .. ',"children":[' .. table.concat(children, ",") .. "]}"
    end
    local parts = {}
    for k, v in pairs(value) do
      if type(k) == "string" and type(v) ~= "function" and type(v) ~= "userdata" and type(v) ~= "thread" then
        parts[#parts + 1] = encode(k) .. ":" .. encode(v, depth + 1)
      end
    end
    return "{" .. table.concat(parts, ",") .. "}"
  end
  return "null"
end

function OMB.snapshot(err)
  local roots = {}
  for _, root in ipairs(OMB.roots) do
    if not root.deleted then roots[#roots + 1] = encode(root) end
  end
  local notes = {}
  for _, text in ipairs(OMB.notes) do notes[#notes + 1] = encode(text) end
  local topics = {}
  for _, name in ipairs(OMB.topics) do topics[#topics + 1] = encode(name) end
  return '{"roots":[' .. table.concat(roots, ",") .. '],"notes":[' .. table.concat(notes, ",") .. '],"topics":[' .. table.concat(topics, ",") .. '],"timers":' .. #OMB.timers
    .. ',"screenCallback":' .. tostring(type(_G.ScreenStateChangedCB) == "function")
    .. (err and (',"error":' .. encode(tostring(err))) or "") .. "}"
end
