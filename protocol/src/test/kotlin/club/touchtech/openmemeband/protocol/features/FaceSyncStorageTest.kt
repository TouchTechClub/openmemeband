package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Get current face (4/7), get one face (4/14), face events (4/15) and storage left (2/62). */
class FaceSyncStorageTest {
    private fun face(id: String, name: String, current: Boolean, canRemove: Boolean) =
        ProtoWriter().string(1, id).string(2, name).bool(3, current).bool(4, canRemove)

    private fun faceCommand(subtype: Int, body: ProtoWriter?, status: Int? = null): ByteArray =
        ProtoWriter().uint(1, 4).uint(2, subtype).apply {
            body?.let { message(6, it) }
            status?.let { uint(100, it) }
        }.toByteArray()

    @Test
    fun `get current face is type and subtype only`() {
        assertEquals(ProtoWriter().uint(1, 4).uint(2, 7).toByteArray().toList(), Watchfaces.currentRequest().toList())
    }

    @Test
    fun `get one face carries the id in field 2`() {
        val m = ProtoMessage.parse(Watchfaces.faceRequest("365001234"))
        assertEquals(4, m.int(1))
        assertEquals(14, m.int(2))
        assertEquals("365001234", m.message(6)!!.string(2))
    }

    @Test
    fun `current and one-face replies read Watchface 10`() {
        val current = faceCommand(7, ProtoWriter().message(10, face("365001234", "Sunrise", current = true, canRemove = true)))
        assertEquals(Incoming.FaceInfo(7, WatchFace("365001234", "Sunrise", true, true)), Incoming.parse(4, 7, current))

        // proto2 may leave out false bools.
        val one = faceCommand(14, ProtoWriter().message(10, ProtoWriter().string(1, "1").string(2, "Classic")))
        assertEquals(Incoming.FaceInfo(14, WatchFace("1", "Classic", false, false)), Incoming.parse(4, 14, one))
    }

    @Test
    fun `a face reply without a face keeps the status`() {
        assertEquals(Incoming.FaceInfo(7, null, 1), Incoming.parse(4, 7, faceCommand(7, null, status = 1)))
        assertEquals(Incoming.FaceInfo(14, null, null), Incoming.parse(4, 14, faceCommand(14, ProtoWriter())))
        // A face with no ID is no face.
        assertEquals(Incoming.FaceInfo(7, null, null), Incoming.parse(4, 7, faceCommand(7, ProtoWriter().message(10, ProtoWriter().string(2, "x")))))
    }

    @Test
    fun `face events are read`() {
        val switched = faceCommand(15, ProtoWriter().message(17, ProtoWriter().uint(1, 0).string(2, "365001234")))
        assertEquals(Incoming.FaceChanged(FaceEvent(FaceEvent.SWITCHED, "365001234")), Incoming.parse(4, 15, switched))

        val removed = faceCommand(15, ProtoWriter().message(17, ProtoWriter().uint(1, 1).string(2, "365001234").string(3, "1")))
        assertEquals(Incoming.FaceChanged(FaceEvent(FaceEvent.REMOVED, "365001234", "1")), Incoming.parse(4, 15, removed))

        // A type left out is 0, switched; an empty next id is no next id.
        val bare = faceCommand(15, ProtoWriter().message(17, ProtoWriter().string(2, "7").string(3, "")))
        assertEquals(Incoming.FaceChanged(FaceEvent(FaceEvent.SWITCHED, "7")), Incoming.parse(4, 15, bare))

        // An unknown type is kept as it is.
        val other = faceCommand(15, ProtoWriter().message(17, ProtoWriter().uint(1, 9).string(2, "7")))
        assertEquals(Incoming.FaceChanged(FaceEvent(9, "7")), Incoming.parse(4, 15, other))

        val changed = faceCommand(15, ProtoWriter().message(17, ProtoWriter().uint(1, 2).string(2, "7")))
        assertEquals(FaceEvent.CHANGED, (Incoming.parse(4, 15, changed) as Incoming.FaceChanged).event.type)
    }

    @Test
    fun `a face event without its message stays raw`() {
        assertNull(Incoming.parse(4, 15, faceCommand(15, ProtoWriter())))
    }

    @Test
    fun `the face events bit is in the second word`() {
        assertEquals(true, BandCapabilities(0, v2 = 0x400000).faceEvents)
        assertEquals(true, BandCapabilities(0, v2 = 0x4001ff).faceEvents)
        assertEquals(false, BandCapabilities(0x400000, v2 = 0).faceEvents)
        assertNull(BandCapabilities(0xf7efff3fL).faceEvents)
        // The second word counts even when the band left the first one out.
        assertEquals(true, BandCapabilities(null, v2 = 0x400000).faceEvents)
    }

    @Test
    fun `storage request is type 2 subtype 62 only`() {
        assertEquals(ProtoWriter().uint(1, 2).uint(2, 62).toByteArray().toList(), BandStorage.request().toList())
    }

    private fun storageReply(body: ProtoWriter?, status: Int? = null): ByteArray = ProtoWriter().uint(1, 2).uint(2, 62).apply {
        body?.let { message(4, ProtoWriter().message(44, it)) }
        status?.let { uint(100, it) }
    }.toByteArray()

    @Test
    fun `storage reply reads used and total`() {
        val used = 3L * 1024 * 1024
        val total = 6_000_000_000L // beyond 32 bits
        val got = Incoming.parse(2, 62, storageReply(ProtoWriter().uint(1, used).uint(2, total))) as Incoming.Storage
        assertEquals(StorageSpace(used, total), got.space)
        assertEquals(total - used, got.space!!.free)
        assertNull(got.status)
    }

    @Test
    fun `storage reply with nothing in use`() {
        val got = Incoming.parse(2, 62, storageReply(ProtoWriter().uint(1, 0).uint(2, 1000))) as Incoming.Storage
        assertEquals(StorageSpace(0, 1000), got.space)
        assertEquals(1000, got.space!!.free)
    }

    @Test
    fun `a storage reply without the used figure has no space`() {
        // Both figures are required: a missing one is unknown, so it can't say everything is free.
        assertEquals(Incoming.Storage(null, null), Incoming.parse(2, 62, storageReply(ProtoWriter().uint(2, 1000))))
    }

    @Test
    fun `a storage reply that makes no sense has no space`() {
        assertEquals(Incoming.Storage(null, null), Incoming.parse(2, 62, storageReply(ProtoWriter().uint(1, 10))))
        assertEquals(Incoming.Storage(null, null), Incoming.parse(2, 62, storageReply(ProtoWriter().uint(1, 10).uint(2, 5))))
        assertEquals(Incoming.Storage(null, 1), Incoming.parse(2, 62, storageReply(null, status = 1)))
    }
}
