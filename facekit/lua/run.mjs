// Runs one Lua script for src/lua/run.ts in a child process, so a script that never finishes (one long pattern match,
// say) can be killed from outside. Reads a JSON request on stdin, { files: [{ name, base64 }], dir, sandbox, config,
// memoryMax }, and writes { json } or { failure } on stdout after REPLY_MARK. Whatever the script prints (print,
// io.write) comes before it: the reply is written once the script is done.
import { LuaFactory } from 'wasmoon'

const REPLY_MARK = '\n\u0000omb-reply\u0000'

let input = ''
process.stdin.setEncoding('utf8')
for await (const chunk of process.stdin) input += chunk
let reply
try {
  const { files, dir, sandbox, config, memoryMax } = JSON.parse(input)
  const factory = new LuaFactory()
  for (const file of files) await factory.mountFile(`${dir}${file.name}`, Buffer.from(file.base64, 'base64'))
  const lua = await factory.createEngine({ injectObjects: false, enableProxy: false, traceAllocations: true })
  try {
    lua.global.setMemoryMax(memoryMax)
    lua.global.set('OMB_CONFIG', config)
    reply = { json: await lua.doString(sandbox) }
  } finally {
    lua.global.close()
  }
} catch (error) {
  reply = { failure: error instanceof Error ? error.message : String(error) }
}
process.stdout.write(REPLY_MARK + JSON.stringify(reply), () => process.exit(0))
