// Runs one Lua script for src/lua/run.ts in a child process, so a script that never finishes (one long pattern match,
// say) can be killed from outside. Reads a JSON request on stdin, { files: [{ name, base64 }], dir, sandbox, config,
// memoryMax }, and writes { json } or { failure }, with memoryRefused when the memory cap refused an allocation, on
// stdout after REPLY_MARK. Whatever the script prints (print, io.write) comes before it: the reply is written once the
// script is done.
import { LuaFactory } from 'wasmoon'

const REPLY_MARK = '\n\u0000omb-reply\u0000'

let input = ''
process.stdin.setEncoding('utf8')
for await (const chunk of process.stdin) input += chunk
let reply
let memoryRefused = false
try {
  const { files, dir, sandbox, config, memoryMax } = JSON.parse(input)
  const factory = new LuaFactory()
  for (const file of files) await factory.mountFile(`${dir}${file.name}`, Buffer.from(file.base64, 'base64'))
  const lua = await factory.createEngine({ injectObjects: false, enableProxy: false, traceAllocations: true })
  const { module } = lua.cmodule
  // Wasmoon's own allocator caps memory but keeps no record of saying no, and a script can catch the "not enough
  // memory" error with pcall and carry on. This one caps memory the same way (it takes over the count of what the
  // engine has allocated so far) and remembers every refusal, so a run that hit the cap fails however it ended.
  let used = lua.global.getMemoryUsed()
  const allocator = module.addFunction((_ud, pointer, oldSize, newSize) => {
    if (newSize === 0) {
      if (pointer) {
        used -= oldSize
        module._free(pointer)
      }
      return 0
    }
    const after = used + (pointer ? newSize - oldSize : newSize)
    if (newSize > oldSize && after > memoryMax) {
      memoryRefused = true
      return 0
    }
    const block = module._realloc(pointer, newSize)
    if (block) used = after
    return block
  }, 'iiiii')
  lua.cmodule.lua_setallocf(lua.global.address, allocator, null)
  try {
    lua.global.set('OMB_CONFIG', config)
    reply = { json: await lua.doString(sandbox) }
  } finally {
    lua.global.close()
    module.removeFunction(allocator)
  }
} catch (error) {
  const message = error instanceof Error ? error.message : String(error)
  // A Lua error can be an empty string (error("", 0)); it's still an error.
  reply = { failure: message.trim() ? message : 'the Lua run stopped with an error that has no message' }
}
if (memoryRefused) reply.memoryRefused = true
process.stdout.write(REPLY_MARK + JSON.stringify(reply), () => process.exit(0))
