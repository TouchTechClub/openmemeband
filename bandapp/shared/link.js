// The phone link for our band apps (system.interconnect), shared by every app in bandapp/.
//
// The band drops what an app sends in its first moments, before its link is really up, so a
// single "hello" often never reaches the phone. Here the hello repeats until the phone answers
// "welcome" (BandAppLink.kt answers every hello from our apps): right away, every
// HELLO_EVERY_MS, and as soon as any message from the phone shows the link works. At most
// HELLO_TRIES per connection, so an older phone app that never welcomes can't start a ping-pong.
// "welcome" itself is not passed on to the app.
//
// Messages are JSON objects with a "t" field naming them; on the band, onmessage gets
// {data: "<JSON text>"}.

const HELLO_EVERY_MS = 1500
const HELLO_TRIES = 6

/**
 * interconnect: the page's require('@system.interconnect'), or null. The page loads it: the
 * toolkit only maps @system modules inside the app's own folder, not in this shared file.
 * opts.hello: extra fields for the hello (optional).
 * opts.onMessage(msg): a parsed message from the phone.
 * opts.onOpen(), opts.onClose(): the link came up / went away (optional).
 * Returns { send(obj), stop() }; call stop() from onDestroy.
 */
export function createLink(interconnect, opts) {
  let conn = null
  let welcomed = false
  let timer = null
  let left = 0

  function send(obj) {
    if (!conn) return
    try { conn.send({ data: obj, success: () => {}, fail: () => {} }) } catch (e) {}
  }

  function sayHello() {
    if (welcomed || left <= 0) return
    left--
    const hello = { t: 'hello' }
    const extra = opts.hello || {}
    Object.keys(extra).forEach((k) => { hello[k] = extra[k] })
    send(hello)
  }

  function stopRetries() {
    if (timer) { clearInterval(timer); timer = null }
  }

  function startHello() {
    welcomed = false
    left = HELLO_TRIES
    stopRetries()
    sayHello()
    timer = setInterval(() => {
      if (welcomed || left <= 0) { stopRetries(); return }
      sayHello()
    }, HELLO_EVERY_MS)
  }

  function onMessage(res) {
    const raw = res && typeof res === 'object' && res.data !== undefined ? res.data : res
    let msg = null
    if (typeof raw === 'string') { try { msg = JSON.parse(raw) } catch (e) { return } } else msg = raw
    if (!msg || typeof msg !== 'object') return
    if (msg.t === 'welcome') { welcomed = true; stopRetries(); return }
    // The phone reached us, so the link is up: a hello sent now gets through.
    sayHello()
    if (opts.onMessage) opts.onMessage(msg)
  }

  if (interconnect) {
    try {
      conn = interconnect.instance()
      if (conn) {
        conn.onopen = () => {
          startHello()
          if (opts.onOpen) opts.onOpen()
        }
        conn.onclose = () => {
          welcomed = false
          stopRetries()
          if (opts.onClose) opts.onClose()
        }
        conn.onmessage = onMessage
        startHello()
      }
    } catch (e) {}
  }

  return {
    send,
    stop: stopRetries
  }
}
