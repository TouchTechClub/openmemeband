-- Facekit's stand-in for the band's Lua runtime, used for previews and checks. It records what a script draws
-- (a tree of objects with their properties) instead of drawing it, and notes anything it doesn't know.
-- lua/sandbox.lua loads it with a config table: app (true for an app-mode script), topics (dataman topic → value),
-- allowed (topic → true: the topics a face-mode script may subscribe to), now (seconds since 1970, the simulated local
-- time), imageSizes (packed image path → { w, h }) and scriptPath. It returns the OMB table the sandbox drives.
-- Everything here keeps its own copies of the library functions it uses, so a script that replaces them can't change
-- what the record says.

local CFG = ...
local G = _G
local getmetatable, setmetatable, pairs, ipairs, next, type, tostring, error, xpcall = getmetatable, setmetatable, pairs, ipairs, next, type, tostring, error, xpcall
local floor, huge, mathType, max = math.floor, math.huge, math.type, math.max
local concat, remove = table.concat, table.remove
local strFormat, strGsub, strByte, strSub, strFind = string.format, string.gsub, string.byte, string.sub, string.find
local SCRIPT_PATH = CFG.scriptPath
G.SCRIPT_PATH = SCRIPT_PATH

local OMB = { roots = {}, timers = {}, anims = {}, subs = {}, notes = {}, noted = {}, topics = {}, topicSeen = {}, screenCallback = false }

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
    if child == node then remove(list, i) return end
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
function lvgl.OPA(percent) return floor((percent or 0) * 255 / 100 + 0.5) end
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

-- A module the script can't change: fields come from `fields`, and setting one is an error.
local function readOnly(name, fields)
  return setmetatable({}, {
    __index = fields,
    __newindex = function() error(name .. " can't be changed", 2) end,
    __metatable = false,
  })
end

-- In a face, a subscription to a topic no band has confirmed is an error, whatever code reaches it: the static check
-- (src/lua/topics.ts) can only read what is written out, and this catches anything that runs.
local function checkTopic(module, name)
  if CFG.app or (type(name) == "string" and CFG.allowed[name]) then return end
  error(module .. ".subscribe(" .. (type(name) == "string" and ("\"" .. name .. "\"") or ("a " .. type(name))) .. "): no band has confirmed this topic; a bad topic in the active face can crash the band as it loads, at every boot", 3)
end

local dataman = readOnly("dataman", {
  subscribe = function(name, obj, cb)
    sawTopic(name)
    checkTopic("dataman", name)
    -- On a Band 10, dataman only exists for face-mode scripts; in a Lua app every subscribe fails like this.
    if CFG.app then
      note("dataman:app", "dataman.subscribe fails in a Lua app on the band (\"null dataman\"); band data only reaches face-mode scripts")
      error("null dataman", 2)
    end
    if CFG.topics[name] == nil then note("topic:" .. tostring(name), "dataman topic \"" .. tostring(name) .. "\" isn't simulated; the preview sends 0") end
    OMB.subs[#OMB.subs + 1] = { name = name, obj = obj, cb = cb }
    return { unsubscribe = function() end }
  end,
})

local topic = readOnly("topic", {
  subscribe = function(name, interval, cb)
    sawTopic(name)
    checkTopic("topic", name)
    local handle = { name = name }
    function handle:unsubscribe() end
    return handle
  end,
})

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
-- Only the band's modules: Lua's own libraries are globals, and there is nothing else to load.
function G.require(name)
  local module = modules[name]
  if module then return module end
  error("module " .. tostring(name) .. " isn't available on the band", 2)
end

-- Time and files ---------------------------------------------------------------------------------------------------

local plainDate = os.date
function os.time(t)
  if t == nil then return CFG.now end
  return OMB.timegm(t)
end
function os.date(format, t)
  format = format or "%c"
  if format:sub(1, 1) == "!" then format = format:sub(2) end
  -- CFG.now already holds local time; format it without a time-zone shift.
  return plainDate("!" .. format, t or CFG.now)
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
  local inside = strSub(path, 1, #SCRIPT_PATH) == SCRIPT_PATH and not strFind(path, "%.%.", 1)
  if not inside then
    note("io:" .. path, "io.open(\"" .. path .. "\") reaches outside the face's own folder; use SCRIPT_PATH .. name")
    return nil, path .. ": not allowed"
  end
  return plainOpen(path, mode)
end

function OMB.imageSize(src)
  if type(src) ~= "string" then return nil end
  local rel = strSub(src, 1, #SCRIPT_PATH) == SCRIPT_PATH and strSub(src, #SCRIPT_PATH + 1) or src
  rel = strGsub(strGsub(rel, "^/+", ""), "//+", "/")
  return CFG.imageSizes[rel]
end

-- Running ----------------------------------------------------------------------------------------------------------

local function call(where, fn, ...)
  local ok, err = xpcall(fn, function(e) return tostring(e) end, ...)
  if not ok then error(where .. ": " .. (err ~= "" and err or "an error with no message"), 0) end
end

-- Lets the script settle as the face appears: data arrives, timers run for `ms` of simulated time, and animations
-- reach their end.
function OMB.settle(ms)
  OMB.screenCallback = type(G.ScreenStateChangedCB) == "function"
  -- Data arrives when the face appears and again every second (the band sends timeSecond every second).
  local function deliver()
    for _, sub in ipairs(OMB.subs) do
      if type(sub.cb) == "function" then call("dataman " .. tostring(sub.name), sub.cb, sub.obj, floor((CFG.topics[sub.name] or 0) * 256)) end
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
      if not timer.paused and not timer.deleted and type(timer.cb) == "function" and elapsed % max(10, timer.period // 10 * 10) == 0 then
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

-- The drawn tree as JSON (functions and the band's own handles left out). It runs after the step limit is off, so it
-- reads tables with next rather than pairs: a script's __pairs never runs here.
local function encode(value, depth)
  depth = depth or 0
  if depth > 40 then return "null" end
  local kind = type(value)
  if kind == "number" then
    if value ~= value or value == huge or value == -huge then return "0" end
    if mathType(value) == "integer" then return strFormat("%d", value) end
    return strFormat("%.4f", value)
  elseif kind == "string" then
    return '"' .. strGsub(value, '[%c"\\]', function(c) return strFormat("\\u%04x", strByte(c)) end) .. '"'
  elseif kind == "boolean" then
    return value and "true" or "false"
  elseif kind == "table" then
    if getmetatable(value) == NodeMeta then
      if value.deleted then return "null" end
      local children = {}
      for _, child in ipairs(value.children) do
        if not child.deleted then children[#children + 1] = encode(child, depth + 1) end
      end
      return '{"kind":' .. encode(value.kind) .. ',"hidden":' .. (value.hidden and "true" or "false") .. ',"props":' .. encode(value.props, depth + 1)
        .. ',"children":[' .. concat(children, ",") .. "]}"
    end
    local parts = {}
    for k, v in next, value do
      if type(k) == "string" and type(v) ~= "function" and type(v) ~= "userdata" and type(v) ~= "thread" then
        parts[#parts + 1] = encode(k) .. ":" .. encode(v, depth + 1)
      end
    end
    return "{" .. concat(parts, ",") .. "}"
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
  return '{"roots":[' .. concat(roots, ",") .. '],"notes":[' .. concat(notes, ",") .. '],"topics":[' .. concat(topics, ",") .. '],"timers":' .. #OMB.timers
    .. ',"screenCallback":' .. (type(G.ScreenStateChangedCB) == "function" and "true" or "false")
    .. (err and (',"error":' .. encode(type(err) == "string" and err or "error object is a " .. type(err) .. " value")) or "") .. "}"
end

return OMB
