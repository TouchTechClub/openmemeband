-- Runs a face's script in Facekit's stand-in runtime (lua/runtime.lua), for src/lua/run.ts by way of lua/run.mjs.
-- The host sets OMB_CONFIG: the runtime's config (see runtime.lua) plus runtime (its source), source and chunk (the
-- script and its chunk name, "@main.lua"), settle (ms of simulated time to run timers for) and budget (steps).
--
-- The script runs on a step budget, so an endless loop ends with an error instead of hanging the build. Everything the
-- limit depends on is kept in locals here before the script loads, where the script can't reach or replace it, and
-- every coroutine the script makes gets the same limit. The host's wall-clock limit covers what steps can't count,
-- such as one long pattern match.

local CFG = OMB_CONFIG
OMB_CONFIG = nil

local sethook, getinfo = debug.sethook, debug.getinfo
local load, error, type, xpcall = load, error, type, xpcall
local strSub, strFind = string.sub, string.find
local cocreate, coresume = coroutine.create, coroutine.resume
local pack, unpack = table.pack, table.unpack
local G = _G

local OMB = load(CFG.runtime, "=runtime", "t")(CFG)

-- What a face's script may not use (src/lua/topics.ts refuses it in the source too): code from text, the global table
-- by name, and the library internals.
for _, name in ipairs({ "load", "loadstring", "dofile", "loadfile", "rawget", "rawset", "rawequal", "rawlen", "getmetatable", "collectgarbage", "debug", "package" }) do
  G[name] = nil
end
string.dump = nil
G._G = nil

local budget, used, over = CFG.budget, 0, false
local message = "the script ran for more than " .. budget // 1000000 .. " million steps (an endless loop?); the band would hang on it too"
-- Steps are counted in intervals: a thread's hook runs after every MAIN (the script's own thread) or CO (a coroutine)
-- of its steps and adds them to `used`. What a thread does after its last full interval never reaches a hook, so each
-- coroutine is charged one full interval when it's made: a script can't hide work in many short coroutines, and a
-- script is charged at most CO steps more than it took for each one.
local MAIN, CO = 1000, 100
local guards = {}
-- Past the budget the hook runs at every step of the thread it fires in, so a pcall around a loop can't swallow the
-- error: the next step after it raises it again. It raises it only in the script's own code (chunks named "@…"); the
-- runtime and this file finish what they were doing. A script that catches it anyway (coroutine.resume returns it
-- instead of raising it) still ends with it: going over the budget always fails the run.
local function guardFor(every)
  return function()
    used = used + every
    if used <= budget then return end
    over = true
    if every > 1 then sethook(guards[1], "", 1) end
    local info = getinfo(2, "S")
    if info and strSub(info.source, 1, 1) == "@" then error(message, 2) end
  end
end
guards[1], guards[MAIN], guards[CO] = guardFor(1), guardFor(MAIN), guardFor(CO)

-- Debug hooks belong to one thread, so each new coroutine gets its own.
function coroutine.create(fn)
  local co = cocreate(fn)
  local every = over and 1 or CO
  used = used + every
  sethook(co, guards[every], "", every)
  return co
end
function coroutine.wrap(fn)
  local co = coroutine.create(fn)
  return function(...)
    local result = pack(coresume(co, ...))
    if result[1] then return unpack(result, 2, result.n) end
    error(result[2], 0)
  end
end

local function describe(err)
  if type(err) == "string" then return err end
  return "error object is a " .. type(err) .. " value"
end

local chunk, err = load(CFG.source, CFG.chunk, "t")
if not chunk then return OMB.snapshot(err) end
sethook(guards[MAIN], "", MAIN)
local ok, runErr = xpcall(chunk, describe)
local settleErr
if ok then
  local settled, e = xpcall(OMB.settle, describe, CFG.settle)
  if not settled then settleErr = e end
end
sethook()
-- What coroutines were charged when they were made may cross the budget after the last check.
if used > budget then over = true end
local failure = (not ok and runErr) or settleErr
if over and not (failure and strFind(failure, message, 1, true)) then failure = message end
return OMB.snapshot(failure)
