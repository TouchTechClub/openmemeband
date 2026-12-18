package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AlertsTest {
    private val at = LocalDateTime.of(2026, 11, 13, 14, 25, 30)

    @Test
    fun `notification is wrapped twice and always carries app name and body`() {
        val bytes = Alerts.notify(
            BandNotification(
                id = 7,
                packageName = "com.example.chat",
                appName = "",
                title = "Asha",
                body = "",
                postedAt = at,
                key = "0|com.example.chat|1|null|10234",
                openOnPhone = true,
            ),
        )
        val cmd = ProtoMessage.parse(bytes)
        assertEquals(7, cmd.int(1))
        assertEquals(0, cmd.int(2))
        val n3 = cmd.message(9)!!.message(3)!!.message(1)!!
        assertEquals("com.example.chat", n3.string(1))
        assertEquals("UNKNOWN", n3.string(2))
        assertEquals("Asha", n3.string(3))
        assertTrue(n3.has(4) && n3.has(5), "unknown4 and body must be present even when empty")
        assertEquals("", n3.string(5))
        assertEquals("20261113T142530", n3.string(6))
        assertEquals(7, n3.int(7))
        assertEquals("0|com.example.chat|1|null|10234", n3.string(12))
        assertEquals(true, n3.bool(13))
        assertNull(n3.int(8), "a normal notification has no call type")
    }

    @Test
    fun `incoming call uses the phone package, id 0 and the call flag`() {
        val n3 = ProtoMessage.parse(Alerts.incomingCall(null, "+911234", at, repliesAllowed = false))
            .message(9)!!.message(3)!!.message(1)!!
        assertEquals("phone", n3.string(1))
        assertEquals("+911234", n3.string(3), "falls back to the number when there's no name")
        assertEquals("+911234", n3.string(5))
        assertEquals(0, n3.int(7))
        assertTrue(n3.has(7), "id 0 must be written explicitly")
        // Field 8 is the call type; 1 (incoming) is the same byte the band has always been sent.
        assertEquals(Alerts.CALL_TYPE_INCOMING, n3.int(8))
        assertEquals(true, n3.bool(8))
        assertNull(n3.bool(11))
    }

    @Test
    fun `dismiss lists every id`() {
        val bytes = Alerts.dismiss(listOf(NotificationRef(3, "a.b"), NotificationRef(4, "c.d", key = "k")))
        val ids = ProtoMessage.parse(bytes).message(9)!!.message(4)!!.messages(1)
        assertEquals(listOf(3, 4), ids.map { it.int(1) })
        assertEquals(listOf("a.b", "c.d"), ids.map { it.string(2) })
        assertEquals("k", ids[1].string(4))
    }

    @Test
    fun `find band writes the zero for start`() {
        val start = ProtoMessage.parse(Alerts.findBand(start = true))
        assertEquals(2, start.int(1))
        assertEquals(18, start.int(2))
        assertEquals(0, start.message(4)!!.int(5))
        assertEquals(1, ProtoMessage.parse(Alerts.findBand(start = false)).message(4)!!.int(5))
    }

    @Test
    fun `silent mode and sms ack shapes`() {
        val silent = ProtoMessage.parse(Alerts.phoneSilentMode(true))
        assertEquals(44, silent.int(2))
        assertEquals(true, silent.message(4)!!.message(37)!!.message(1)!!.bool(1))
        val failed = ProtoMessage.parse(Alerts.smsReplyResult(sent = false))
        assertEquals(14, failed.int(2))
        assertEquals(setOf(13), failed.message(9)!!.fieldNumbers, "an SMS reply result is Notification.13 alone")
        assertEquals(4, failed.message(9)!!.int(13), "4 = failed")
        val sent = ProtoMessage.parse(Alerts.smsReplyResult(sent = true)).message(9)!!
        assertTrue(sent.has(13), "0 must be written explicitly")
        assertEquals(0, sent.int(13))
    }

    @Test
    fun `clip keeps whole characters and marks the cut`() {
        assertEquals("short", Alerts.clip("short", 64))
        val long = "😀".repeat(40) // 4 bytes each
        val clipped = Alerts.clip(long, 64)
        assertTrue(clipped.toByteArray().size <= 64)
        assertTrue(clipped.endsWith("…"))
        assertEquals(0, clipped.removeSuffix("…").length % 2, "no split surrogate pairs")
        assertEquals("a b", Alerts.clip("a\u0000b", 64))
    }

    // --- band → phone ---

    private fun notificationCmd(subtype: Int, body: ProtoWriter) =
        ProtoWriter().uint(1, 7).uint(2, subtype).message(9, body).toByteArray()

    private fun systemCmd(subtype: Int, body: ProtoWriter) =
        ProtoWriter().uint(1, 2).uint(2, subtype).message(4, body).toByteArray()

    @Test
    fun `parses dismissals from the band`() {
        val list = ProtoWriter()
            .message(1, ProtoWriter().uint(1, 3).string(2, "com.exam"))
            .message(1, ProtoWriter().uint(1, 9).string(2, "org.x").string(4, ""))
        val parsed = Incoming.parse(7, 1, notificationCmd(1, ProtoWriter().message(4, list)))
        assertEquals(
            Incoming.DismissedOnBand(listOf(NotificationRef(3, "com.exam"), NotificationRef(9, "org.x"))),
            parsed,
        )
    }

    @Test
    fun `parses call buttons, sms reply and icon flow`() {
        assertEquals(Incoming.RejectCall, Incoming.parse(7, 2, ProtoWriter().uint(1, 7).uint(2, 2).toByteArray()))
        assertEquals(Incoming.MuteCall, Incoming.parse(7, 5, ProtoWriter().uint(1, 7).uint(2, 5).toByteArray()))
        val reply = Incoming.parse(7, 13, notificationCmd(13, ProtoWriter().message(12, ProtoWriter().uint(1, 1).string(2, "Busy").uint(3, 1).string(4, "+91"))))
        assertTrue(reply is Incoming.SmsReply)
        assertEquals("+91", reply.number)
        assertEquals("Busy", reply.message)
        assertEquals(mapOf(1 to 1L, 3 to 1L), reply.values)
        assertEquals(mapOf(2 to "Busy", 4 to "+91"), reply.texts)
        assertTrue("Busy" !in reply.shape && "+91" !in reply.shape && "Busy" !in reply.toString(), "no text in what may be logged")
        assertEquals(
            Incoming.IconQuery("com.whats"),
            Incoming.parse(7, 16, notificationCmd(16, ProtoWriter().message(16, ProtoWriter().string(1, "com.whats")))),
        )
        assertEquals(
            Incoming.IconRequest(ok = true, pixelFormat = 7, size = 64),
            Incoming.parse(7, 15, notificationCmd(15, ProtoWriter().message(15, ProtoWriter().uint(1, 0).uint(2, 7).uint(3, 64)))),
        )
        assertEquals(
            Incoming.CannedReplies(listOf("Busy", "Later"), min = 1, max = 5),
            Incoming.parse(7, 9, notificationCmd(9, ProtoWriter().message(9, ProtoWriter().uint(1, 1).string(2, "Busy").string(2, "Later").uint(3, 5)))),
        )
    }

    @Test
    fun `parses find and silent mode`() {
        assertEquals(Incoming.FindPhone(start = true), Incoming.parse(2, 17, systemCmd(17, ProtoWriter().uint(5, 0))))
        assertEquals(Incoming.FindPhone(start = false), Incoming.parse(2, 17, systemCmd(17, ProtoWriter().uint(5, 1))))
        assertNull(Incoming.parse(2, 17, ProtoWriter().uint(1, 2).uint(2, 17).toByteArray()))
        assertEquals(Incoming.BandFound, Incoming.parse(2, 18, systemCmd(18, ProtoWriter().uint(5, 1))))
        assertEquals(Incoming.Ack(2, 18, 0), Incoming.parse(2, 18, systemCmd(18, ProtoWriter().uint(5, 0))), "the band echoes our start")
        assertEquals(Incoming.SilentModeQuery, Incoming.parse(2, 43, systemCmd(43, ProtoWriter().message(36, ProtoWriter().uint(1, 1)))))
        assertEquals(
            Incoming.SilentModeSet(true),
            Incoming.parse(2, 45, systemCmd(45, ProtoWriter().message(37, ProtoWriter().message(1, ProtoWriter().bool(1, true))))),
        )
    }

    @Test
    fun `status-only replies are acks`() {
        // As the Band 10 answered our weather setup.
        val ok = ProtoWriter().uint(1, 10).uint(2, 7).uint(100, 0).toByteArray()
        assertEquals(Incoming.Ack(10, 7, 0), Incoming.parse(10, 7, ok))
        val refused = ProtoWriter().uint(1, 8).uint(2, 11).uint(100, 1).toByteArray()
        assertEquals(Incoming.Ack(8, 11, 1), Incoming.parse(8, 11, refused))
    }

    @Test
    fun `unknown and malformed commands stay raw`() {
        assertNull(Incoming.parse(8, 3, ProtoWriter().uint(1, 8).uint(2, 3).toByteArray()))
        assertNull(Incoming.parse(7, 1, byteArrayOf(0x0a, 0x7f)))
    }
}
