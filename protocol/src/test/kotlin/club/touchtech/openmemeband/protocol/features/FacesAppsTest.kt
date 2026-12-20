package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FacesAppsTest {
    private fun put(buf: ByteArray, at: Int, text: String) = text.toByteArray().copyInto(buf, at)

    @Test
    fun `face file id and name come from the 5AA5 header`() {
        val data = ByteArray(0x200)
        data[0] = 0x5A
        data[1] = 0xA5.toByte()
        put(data, 0x28, "365001234")
        put(data, 0x68, "Sunrise")
        assertEquals(FaceFile("5AA5", "365001234", "Sunrise"), BandFilesFormat.face(data))
    }

    @Test
    fun `face file with a non-digit id has none`() {
        val data = ByteArray(0x200)
        data[0] = 0x5A
        data[1] = 0xA5.toByte()
        put(data, 0x28, "abc")
        assertNull(BandFilesFormat.face(data)!!.id)
    }

    @Test
    fun `placeholder ids are replaced in place`() {
        val data = ByteArray(0x200)
        data[0] = 0x5A
        data[1] = 0xA5.toByte()
        put(data, 0x28, "000000000000")
        put(data, 0x68, "Pill")
        assertEquals(true, BandFilesFormat.isPlaceholderId(BandFilesFormat.face(data)!!.id!!))
        val id = BandFilesFormat.randomId(12, java.util.Random(1))
        assertEquals(12, id.length)
        val copy = BandFilesFormat.withId(data, id)
        assertEquals(FaceFile("5AA5", id, "Pill"), BandFilesFormat.face(copy))
        assertEquals(data.size, copy.size)
    }

    @Test
    fun `v3 face file has a name but no id`() {
        val data = ByteArray(120)
        byteArrayOf(0, 0, 6, 7, 0, 2, 0, 1).copyInto(data)
        data[20] = 4
        put(data, 21, "Moon")
        assertEquals(FaceFile("v3", null, "Moon"), BandFilesFormat.face(data))
        assertNull(BandFilesFormat.face(ByteArray(200)))
    }

    @Test
    fun `rpk manifest is read from the zip`() {
        val zip = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use {
                it.putNextEntry(ZipEntry("manifest.json"))
                it.write("""{"package":"com.example.timer","name":"Timer","versionName":"1.2","versionCode":12}""".toByteArray())
                it.closeEntry()
            }
        }.toByteArray()
        assertEquals(AppFile("com.example.timer", "Timer", "1.2", 12), BandFilesFormat.app(zip))
        assertNull(BandFilesFormat.app(ByteArray(10)))
    }

    @Test
    fun `face messages are built and read`() {
        val prep = ProtoMessage.parse(Watchfaces.prepare("365001234", 4096)).message(6)!!.message(6)!!
        assertEquals("365001234", prep.string(1))
        assertEquals(4096, prep.int(2))

        val list = ProtoWriter().uint(1, 4).uint(2, 0).message(
            6,
            ProtoWriter().message(
                1,
                ProtoWriter()
                    .message(1, ProtoWriter().string(1, "1").string(2, "Classic").bool(3, true).bool(4, false))
                    .message(1, ProtoWriter().string(1, "365001234").string(2, "Sunrise").bool(3, false).bool(4, true)),
            ),
        ).toByteArray()
        assertEquals(
            Incoming.FaceList(listOf(WatchFace("1", "Classic", true, false), WatchFace("365001234", "Sunrise", false, true))),
            Incoming.parse(4, 0, list),
        )

        val oldForm = ProtoWriter().uint(1, 4).uint(2, 4).message(6, ProtoWriter().uint(5, 0)).toByteArray()
        assertEquals(Incoming.FacePrepared(0, false), Incoming.parse(4, 4, oldForm))
        val newForm = ProtoWriter().uint(1, 4).uint(2, 4).message(6, ProtoWriter().message(9, ProtoWriter().uint(2, 3).bool(5, true))).toByteArray()
        assertEquals(Incoming.FacePrepared(3, true), Incoming.parse(4, 4, newForm))
        // PrepareReply.4: the part size the band wants, kept for the upload.
        val withPart = ProtoWriter().uint(1, 4).uint(2, 4).message(6, ProtoWriter().message(9, ProtoWriter().string(1, "1").uint(2, 0).uint(4, 2048))).toByteArray()
        assertEquals(Incoming.FacePrepared(0, false, 2048, id = "1"), Incoming.parse(4, 4, withPart))
        // PrepareReply.1 names the face it answers; the older status-only form names none.
        assertEquals(null, (Incoming.parse(4, 4, oldForm) as Incoming.FacePrepared).id)

        val result = ProtoWriter().uint(1, 4).uint(2, 5).message(6, ProtoWriter().message(7, ProtoWriter().string(1, "365001234").uint(2, 2))).toByteArray()
        assertEquals(Incoming.FaceInstalled("365001234", 2), Incoming.parse(4, 5, result))
        // A failure code stays as it is (it is not a 4/4 status), and a missing id is empty.
        val failed = ProtoWriter().uint(1, 4).uint(2, 5).message(6, ProtoWriter().message(7, ProtoWriter().uint(2, 1))).toByteArray()
        assertEquals(Incoming.FaceInstalled("", 1), Incoming.parse(4, 5, failed))
    }

    private fun listPage(next: Int?, vararg ids: String): ByteArray {
        val list = ProtoWriter()
        ids.forEach { list.message(1, ProtoWriter().string(1, it).string(2, "Face $it").bool(3, it == "1").bool(4, it != "1")) }
        next?.let { list.uint(2, it) }
        return ProtoWriter().uint(1, 4).uint(2, 0).message(6, ProtoWriter().message(1, list)).toByteArray()
    }

    @Test
    fun `face list request is empty from the start and carries the start index after`() {
        val empty = ProtoWriter().uint(1, 4).uint(2, 0).message(6, ProtoWriter()).toByteArray()
        assertEquals(empty.toList(), Watchfaces.listRequest().toList())
        val second = ProtoMessage.parse(Watchfaces.listRequest(5))
        assertEquals(0, second.int(2))
        assertEquals(5, second.message(6)!!.message(16)!!.int(1))
    }

    @Test
    fun `face list reply reads the next index`() {
        assertEquals(0, (Incoming.parse(4, 0, listPage(null, "1")) as Incoming.FaceList).nextIndex)
        assertEquals(0, (Incoming.parse(4, 0, listPage(0, "1")) as Incoming.FaceList).nextIndex)
        assertEquals(2, (Incoming.parse(4, 0, listPage(2, "1", "2")) as Incoming.FaceList).nextIndex)
    }

    @Test
    fun `an unpaged face list passes straight through`() {
        val pages = FaceListPages()
        assertEquals(FaceListPages.Begin.STARTED, pages.begin(0, 8_000))
        val page = Incoming.parse(4, 0, listPage(null, "1", "2")) as Incoming.FaceList
        assertEquals(FaceListPages.Step.Done(page.faces), pages.onPage(page))
        assertFalse(pages.inProgress)
        // And again, with nothing left over from the first list (even unasked: a whole list still counts).
        assertEquals(FaceListPages.Step.Done(page.faces), pages.onPage(page))
    }

    @Test
    fun `paged face lists are joined`() {
        val pages = FaceListPages()
        pages.begin(0, 8_000)
        val first = Incoming.parse(4, 0, listPage(2, "1", "2")) as Incoming.FaceList
        assertEquals(FaceListPages.Step.More(2), pages.onPage(first))
        assertTrue(pages.inProgress)
        val second = Incoming.parse(4, 0, listPage(4, "3", "4")) as Incoming.FaceList
        assertEquals(FaceListPages.Step.More(4), pages.onPage(second))
        val last = Incoming.parse(4, 0, listPage(0, "5")) as Incoming.FaceList
        val done = pages.onPage(last) as FaceListPages.Step.Done
        assertEquals(listOf("1", "2", "3", "4", "5"), done.faces.map { it.id })
        assertFalse(done.cut)
        assertFalse(pages.inProgress)
    }

    @Test
    fun `a face list that keeps paging is cut off`() {
        val pages = FaceListPages(maxPages = 3)
        pages.begin(0, 8_000)
        assertEquals(FaceListPages.Step.More(1), pages.onPage(Incoming.FaceList(listOf(WatchFace("a", "", false, true)), 1)))
        assertEquals(FaceListPages.Step.More(2), pages.onPage(Incoming.FaceList(listOf(WatchFace("b", "", false, true)), 2)))
        val done = pages.onPage(Incoming.FaceList(listOf(WatchFace("c", "", false, true)), 3)) as FaceListPages.Step.Done
        assertEquals(listOf("a", "b", "c"), done.faces.map { it.id })
        assertTrue(done.cut)

        // A next index that doesn't move forward ends the list too, without repeats.
        val stuck = FaceListPages()
        stuck.begin(0, 8_000)
        assertEquals(FaceListPages.Step.More(2), stuck.onPage(Incoming.FaceList(listOf(WatchFace("a", "", false, true)), 2)))
        val again = stuck.onPage(Incoming.FaceList(listOf(WatchFace("a", "", false, true)), 2)) as FaceListPages.Step.Done
        assertEquals(listOf("a"), again.faces.map { it.id })
        assertTrue(again.cut)
    }

    @Test
    fun `a reset drops a part-read face list`() {
        val pages = FaceListPages()
        pages.begin(0, 8_000)
        pages.onPage(Incoming.FaceList(listOf(WatchFace("a", "", false, true)), 1))
        pages.reset()
        assertFalse(pages.inProgress)
        val done = pages.onPage(Incoming.FaceList(listOf(WatchFace("b", "", false, true)))) as FaceListPages.Step.Done
        assertEquals(listOf("b"), done.faces.map { it.id })
    }

    @Test
    fun `a second list request while one is under way waits for it`() {
        val pages = FaceListPages()
        assertEquals(FaceListPages.Begin.STARTED, pages.begin(now = 0, staleMs = 8_000))
        // Asked again before any page: nothing more is sent, so the band answers only once.
        assertEquals(FaceListPages.Begin.JOINED, pages.begin(now = 100, staleMs = 8_000))
        assertEquals(FaceListPages.Step.More(2), pages.onPage(Incoming.FaceList(listOf(face("1"), face("2")), 2), now = 200))
        assertEquals(FaceListPages.Begin.JOINED, pages.begin(now = 300, staleMs = 8_000), "still moving")
        val done = pages.onPage(Incoming.FaceList(listOf(face("3")), 0), now = 400) as FaceListPages.Step.Done
        assertEquals(listOf("1", "2", "3"), done.faces.map { it.id })
        assertFalse(done.stale)
        assertEquals(FaceListPages.Begin.STARTED, pages.begin(now = 500, staleMs = 8_000), "the read is over")
    }

    @Test
    fun `a read whose next page never comes is started over`() {
        val pages = FaceListPages()
        pages.begin(now = 0, staleMs = 8_000)
        assertEquals(FaceListPages.Step.More(2), pages.onPage(Incoming.FaceList(listOf(face("1"), face("2")), 2), now = 100))
        assertEquals(FaceListPages.Begin.RESTARTED, pages.begin(now = 8_100, staleMs = 8_000))
        // The new read starts empty: the first page's faces aren't counted twice.
        assertEquals(FaceListPages.Step.More(2), pages.onPage(Incoming.FaceList(listOf(face("1"), face("2")), 2), now = 8_200))
        val done = pages.onPage(Incoming.FaceList(listOf(face("3")), 0), now = 8_300) as FaceListPages.Step.Done
        assertEquals(listOf("1", "2", "3"), done.faces.map { it.id })
    }

    @Test
    fun `the late last page of a read that was started over doesn't end the new read`() {
        val pages = FaceListPages()
        pages.begin(now = 0, staleMs = 8_000)
        assertEquals(FaceListPages.Step.More(2), pages.onPage(Incoming.FaceList(listOf(face("1"), face("2")), 2), now = 100))
        assertEquals(FaceListPages.Begin.RESTARTED, pages.begin(now = 8_100, staleMs = 8_000))
        // The old read's second page turns up after all. It could be the tail or a fresh one-page
        // list, so it isn't taken as the list: the list is asked for once more.
        assertEquals(FaceListPages.Step.Verify, pages.onPage(Incoming.FaceList(listOf(face("3")), 0), now = 8_150))
        assertTrue(pages.inProgress, "the new read is still waiting for its first page")
        // The new read's pages then make the whole list.
        assertEquals(FaceListPages.Step.More(2), pages.onPage(Incoming.FaceList(listOf(face("1"), face("2")), 2), now = 8_200))
        // The answer to the check comes next: a second first page, skipped, not a repeat that cuts the list.
        assertEquals(FaceListPages.Step.Ignored, pages.onPage(Incoming.FaceList(listOf(face("1"), face("2")), 2), now = 8_250))
        val done = pages.onPage(Incoming.FaceList(listOf(face("3")), 0), now = 8_300) as FaceListPages.Step.Done
        assertEquals(listOf("1", "2", "3"), done.faces.map { it.id })
        assertFalse(done.cut)
    }

    @Test
    fun `a lost tail, then a list that changed, then a restart keeps the fresh list`() {
        val pages = FaceListPages()
        pages.begin(now = 0, staleMs = 8_000)
        assertEquals(FaceListPages.Step.More(2), pages.onPage(Incoming.FaceList(listOf(face("1"), face("2")), 2), now = 100))
        // The tail never comes; the read ends on its own timer, without waiting for the next caller.
        assertEquals(null, pages.expire(now = 5_000, staleMs = 8_000), "still within its time")
        assertEquals(FaceListPages.Expired(stale = false), pages.expire(now = 8_100, staleMs = 8_000))
        assertFalse(pages.inProgress)
        // The last face past 2 is deleted on the band, so the list is one page now. Read again.
        assertEquals(FaceListPages.Begin.STARTED, pages.begin(now = 9_000, staleMs = 8_000))
        val fresh = Incoming.FaceList(listOf(face("1"), face("2")), 0)
        // Can't be told from the lost tail: checked with one more request, not dropped.
        assertEquals(FaceListPages.Step.Verify, pages.onPage(fresh, now = 9_100))
        val done = pages.onPage(fresh, now = 9_200) as FaceListPages.Step.Done
        assertEquals(listOf("1", "2"), done.faces.map { it.id })
        assertFalse(done.cut)
        assertEquals(FaceListPages.Begin.STARTED, pages.begin(now = 10_000, staleMs = 8_000), "the read is over, nothing to join")
    }

    @Test
    fun `a read the band stops answering ends on its own and gives back the changes it held`() {
        val pages = FaceListPages()
        pages.begin(now = 0, staleMs = 8_000)
        assertTrue(pages.changed(), "a change during the read waits for it")
        // No answer at all: the read ends on its timer, and the change is handed back to be read again.
        assertEquals(FaceListPages.Expired(stale = true), pages.expire(now = 8_000, staleMs = 8_000))
        assertFalse(pages.inProgress)
        assertFalse(pages.changed(), "no read under way: a change is handled at once")
        assertEquals(null, pages.expire(now = 20_000, staleMs = 8_000), "nothing left to expire")

        // A read that moves isn't expired by a timer set at its start.
        pages.begin(now = 30_000, staleMs = 8_000)
        assertEquals(FaceListPages.Step.More(2), pages.onPage(Incoming.FaceList(listOf(face("1"), face("2")), 2), now = 37_000))
        assertEquals(null, pages.expire(now = 38_000, staleMs = 8_000))
        assertTrue(pages.inProgress)
    }

    @Test
    fun `a late middle page of a read that was started over is dropped too`() {
        val pages = FaceListPages()
        pages.begin(now = 0, staleMs = 8_000)
        pages.onPage(Incoming.FaceList(listOf(face("1"), face("2")), 2), now = 100)
        pages.begin(now = 8_100, staleMs = 8_000)
        // The answer to the old "from 2" request points past 2: not taken as the new read's first page.
        assertEquals(FaceListPages.Step.Verify, pages.onPage(Incoming.FaceList(listOf(face("3"), face("4")), 4), now = 8_150))
        assertEquals(FaceListPages.Step.More(2), pages.onPage(Incoming.FaceList(listOf(face("1"), face("2")), 2), now = 8_200))
    }

    @Test
    fun `the late last page of a read cut short by a repeat is ignored`() {
        val pages = FaceListPages()
        pages.begin(0, 8_000)
        assertEquals(FaceListPages.Step.More(2), pages.onPage(Incoming.FaceList(listOf(face("1"), face("2")), 2), now = 1))
        // A repeat of the first page cuts the read while the page from 2 is still on its way.
        assertTrue((pages.onPage(Incoming.FaceList(listOf(face("1"), face("2")), 2), now = 2) as FaceListPages.Step.Done).cut)
        assertEquals(FaceListPages.Step.Ignored, pages.onPage(Incoming.FaceList(listOf(face("3")), 0), now = 3))
        // Owed only once: a whole list after that counts again.
        assertEquals(listOf("1", "2", "3"), (pages.onPage(Incoming.FaceList(listOf(face("1"), face("2"), face("3")), 0), now = 4) as FaceListPages.Step.Done).faces.map { it.id })
    }

    @Test
    fun `nothing is owed after a disconnect or on a band that sends the whole list at once`() {
        val pages = FaceListPages()
        pages.begin(0, 8_000)
        pages.onPage(Incoming.FaceList(listOf(face("1")), 1), now = 1)
        pages.onPage(Incoming.FaceList(listOf(face("1")), 1), now = 2)
        pages.reset()
        assertTrue(pages.onPage(Incoming.FaceList(listOf(face("1"), face("2")), 0), now = 3) is FaceListPages.Step.Done)

        // Whole lists, read after read, started over or not: each one is the list.
        val whole = FaceListPages()
        repeat(3) { i ->
            whole.begin(now = i * 10_000L, staleMs = 8_000)
            assertEquals(FaceListPages.Step.Done(listOf(face("1"), face("2"))), whole.onPage(Incoming.FaceList(listOf(face("1"), face("2")), 0), now = i * 10_000L + 1))
        }
        whole.begin(now = 40_000, staleMs = 8_000)
        assertEquals(FaceListPages.Begin.RESTARTED, whole.begin(now = 50_000, staleMs = 8_000), "the first request went unanswered")
        assertTrue(whole.onPage(Incoming.FaceList(listOf(face("1")), 0), now = 50_001) is FaceListPages.Step.Done)
    }

    @Test
    fun `a page no read asked for is ignored unless it is a whole list`() {
        val pages = FaceListPages()
        // A late second page after its read ended would replace the list with just its tail.
        assertEquals(FaceListPages.Step.Ignored, pages.onPage(Incoming.FaceList(listOf(face("3")), 4)))
        assertFalse(pages.inProgress)
        // A repeat of the first page after the list was cut short is ignored the same way.
        pages.begin(0, 8_000)
        pages.onPage(Incoming.FaceList(listOf(face("1")), 2), now = 1)
        assertTrue(pages.onPage(Incoming.FaceList(listOf(face("1")), 2), now = 2) is FaceListPages.Step.Done)
        assertEquals(FaceListPages.Step.Ignored, pages.onPage(Incoming.FaceList(listOf(face("2")), 3), now = 3))
    }

    @Test
    fun `a face change during a read marks its list stale`() {
        val pages = FaceListPages()
        assertFalse(pages.changed(), "no read under way: nothing to wait for")
        pages.begin(0, 8_000)
        pages.onPage(Incoming.FaceList(listOf(face("1"), face("2")), 2), now = 1)
        // Face 1 is removed on the band after the first page came in.
        assertTrue(pages.changed())
        val done = pages.onPage(Incoming.FaceList(listOf(face("3")), 0), now = 2) as FaceListPages.Step.Done
        assertTrue(done.stale)
        // The next read starts clean.
        pages.begin(3, 8_000)
        assertFalse((pages.onPage(Incoming.FaceList(listOf(face("2"), face("3"))), now = 4) as FaceListPages.Step.Done).stale)
        // A reset (a disconnect) drops the read and the change with it.
        pages.begin(5, 8_000)
        pages.changed()
        pages.reset()
        assertFalse(pages.inProgress)
        assertEquals(FaceListPages.Begin.STARTED, pages.begin(6, 8_000))
    }

    private fun face(id: String) = WatchFace(id, "", false, true)

    @Test
    fun `a list reply with an error status is an error, not an empty list`() {
        // Just type, subtype and Command.100 = 2.
        val faces = ProtoWriter().uint(1, 4).uint(2, 0).uint(100, 2).toByteArray()
        val faceList = Incoming.parse(4, 0, faces) as Incoming.FaceList
        assertTrue(faceList.failed)
        val apps = ProtoWriter().uint(1, 20).uint(2, 0).uint(100, 2).toByteArray()
        assertTrue((Incoming.parse(20, 0, apps) as Incoming.AppList).failed)
        // Status 0, or none, is a list (an empty one is still a list).
        assertFalse((Incoming.parse(4, 0, ProtoWriter().uint(1, 4).uint(2, 0).message(6, ProtoWriter()).uint(100, 0).toByteArray()) as Incoming.FaceList).failed)
        assertFalse((Incoming.parse(20, 0, ProtoWriter().uint(1, 20).uint(2, 0).message(22, ProtoWriter()).toByteArray()) as Incoming.AppList).failed)

        // The pager ends the read with the error, never with an empty list, and hands back a held change.
        val pages = FaceListPages()
        pages.begin(0, 8_000)
        pages.changed()
        assertEquals(FaceListPages.Step.Failed(2, stale = true), pages.onPage(faceList, now = 1))
        assertFalse(pages.inProgress)
        // With no read under way, an error answers nothing.
        assertEquals(FaceListPages.Step.Ignored, pages.onPage(faceList, now = 2))
        // An error halfway through a paged list drops the part read.
        pages.begin(3, 8_000)
        assertEquals(FaceListPages.Step.More(2), pages.onPage(Incoming.FaceList(listOf(face("1"), face("2")), 2), now = 4))
        assertEquals(FaceListPages.Step.Failed(2), pages.onPage(faceList, now = 5))
        assertFalse(pages.inProgress)
    }

    @Test
    fun `app install result code is read`() {
        fun result(body: ProtoWriter?) = ProtoWriter().uint(1, 20).uint(2, 2)
            .message(22, ProtoWriter().apply { body?.let { message(4, it) } }).toByteArray()
        assertEquals(
            Incoming.AppChanged(2, QuickApps.INSTALL_SIGNATURE_FAILED, "com.example.timer"),
            Incoming.parse(20, 2, result(ProtoWriter().uint(1, 2).string(2, "com.example.timer"))),
        )
        assertEquals(Incoming.AppChanged(2, QuickApps.INSTALL_OK, null), Incoming.parse(20, 2, result(ProtoWriter().uint(1, 0))))
        // A successful install names the app inside the installed app's entry (field 3).
        val item = ProtoWriter().string(1, "com.example.timer").bytes(2, byteArrayOf(1)).uint(3, 2).bool(4, true)
        assertEquals(
            Incoming.AppChanged(2, QuickApps.INSTALL_OK, "com.example.timer"),
            Incoming.parse(20, 2, result(ProtoWriter().uint(1, 0).message(3, item))),
        )
        assertEquals(Incoming.AppChanged(2, null, null), Incoming.parse(20, 2, result(null)))
        assertEquals(Incoming.AppChanged(3), Incoming.parse(20, 3, ProtoWriter().uint(1, 20).uint(2, 3).toByteArray()))
    }

    @Test
    fun `app list, prepare and uninstall`() {
        val fp = byteArrayOf(1, 2, 3)
        val list = ProtoWriter().uint(1, 20).uint(2, 0).message(
            22,
            ProtoWriter().message(1, ProtoWriter().message(1, ProtoWriter().string(1, "com.example.timer").bytes(2, fp).uint(3, 12).bool(4, true).string(5, "Timer"))),
        ).toByteArray()
        val app = (Incoming.parse(20, 0, list) as Incoming.AppList).apps.single()
        assertEquals(BandApp("com.example.timer", "Timer", 12, true, fp), app)

        val un = ProtoMessage.parse(QuickApps.uninstall(app)).message(22)!!.message(5)!!
        assertEquals("com.example.timer", un.string(1))
        assertEquals(fp.toList(), un.bytes(2)!!.toList())

        val ok = ProtoWriter().uint(1, 20).uint(2, 1).message(22, ProtoWriter().message(3, ProtoWriter().uint(1, 0))).toByteArray()
        assertEquals(Incoming.AppPrepared(0), Incoming.parse(20, 1, ok))
        // Response.2: the part size the band wants, kept for the upload.
        val withPart = ProtoWriter().uint(1, 20).uint(2, 1).message(22, ProtoWriter().message(3, ProtoWriter().uint(1, 0).uint(2, 2048))).toByteArray()
        assertEquals(Incoming.AppPrepared(0, 2048), Incoming.parse(20, 1, withPart))
    }

    @Test
    fun `band app launch, messages and phone status`() {
        val fp = byteArrayOf(9, 8, 7)
        val app = BandApp("club.touchtech.omb.probe", "OMB Probe", 1, true, fp)

        val launch = ProtoMessage.parse(QuickApps.launch(app))
        assertEquals(4, launch.int(2))
        val l = launch.message(22)!!.message(6)!!
        assertEquals("club.touchtech.omb.probe", l.message(1)!!.string(1))
        assertEquals(fp.toList(), l.message(1)!!.bytes(2)!!.toList())
        assertEquals("club.touchtech.omb.probe", l.string(2))

        val out = ProtoMessage.parse(QuickApps.message(app, "hi".toByteArray()))
        assertEquals(8, out.int(2))
        assertEquals("hi", out.message(22)!!.message(9)!!.bytes(2)!!.decodeToString())

        val status = ProtoMessage.parse(QuickApps.phoneAppStatus(app.packageName, fp, QuickApps.STATUS_CONNECTED))
        assertEquals(7, status.int(2))
        val st = status.message(22)!!.message(8)!!
        assertEquals(1, st.int(2))
        assertEquals(fp.toList(), st.message(1)!!.bytes(2)!!.toList())

        val ref = ProtoWriter().string(1, "club.touchtech.omb.probe").bytes(2, fp)
        val ask = ProtoWriter().uint(1, 20).uint(2, 6).message(22, ProtoWriter().message(5, ref)).toByteArray()
        assertEquals(Incoming.AppStatusRequest("club.touchtech.omb.probe", fp), Incoming.parse(20, 6, ask))

        val ref2 = ProtoWriter().string(1, "club.touchtech.omb.probe").bytes(2, fp)
        val incoming = ProtoWriter().uint(1, 20).uint(2, 9).message(22, ProtoWriter().message(9, ProtoWriter().message(1, ref2).bytes(2, "{}".toByteArray()))).toByteArray()
        assertEquals(Incoming.AppMessage("club.touchtech.omb.probe", "{}".toByteArray()), Incoming.parse(20, 9, incoming))
    }

    @Test
    fun `band cancel on the upload channel is recognised`() {
        val cancel = ProtoWriter().uint(1, 22).uint(2, 1).message(24, ProtoWriter().message(3, ProtoWriter().uint(1, 3))).toByteArray()
        assertEquals(Incoming.UploadCancelled, Incoming.parse(22, 1, cancel))
    }
}
