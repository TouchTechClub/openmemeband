package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FacesAppsTest {
    private fun put(buf: ByteArray, at: Int, text: String) = text.toByteArray().copyInto(buf, at)

    private fun putU32(buf: ByteArray, at: Int, value: Int) {
        for (i in 0 until 4) buf[at + i] = (value shr (8 * i)).toByte()
    }

    /** A one-face 5AA5 file; with [packedFile], its type-5 table holds one entry pointing at a file record. */
    private fun scriptFace(packedFile: Boolean, size: Int = 0x400): ByteArray {
        val data = ByteArray(size)
        byteArrayOf(0x5A, 0xA5.toByte(), 0x34, 0x12).copyInto(data)
        data[0x1C] = 1
        putU32(data, 0xA8 + 0x0C, 0x200) // first table, after the face header
        if (packedFile) {
            putU32(data, 0xA8 + 0x30, 1) // one packed file
            putU32(data, 0xA8 + 0x34, 0x200) // its table entry
            data[0x203] = 5
            putU32(data, 0x208, 0x300) // the record
            data[0x303] = 13
            put(data, 0x300 + 20, "_lua/main.lua")
        }
        return data
    }

    @Test
    fun `a face with a packed file has a script`() {
        assertEquals(true, BandFilesFormat.faceHasScript(scriptFace(packedFile = true)))
        assertEquals(false, BandFilesFormat.faceHasScript(scriptFace(packedFile = false)))
    }

    @Test
    fun `a script check that can't follow the tables can't tell`() {
        // The table entry would sit past the end of the file.
        assertNull(BandFilesFormat.faceHasScript(scriptFace(packedFile = true).copyOf(0x204)))
        assertNull(BandFilesFormat.faceHasScript(ByteArray(0x400)))
        assertNull(BandFilesFormat.faceHasScript(ByteArray(0x10)))
    }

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

        val result = ProtoWriter().uint(1, 4).uint(2, 5).message(6, ProtoWriter().message(7, ProtoWriter().string(1, "365001234").uint(2, 2))).toByteArray()
        assertEquals(Incoming.FaceInstalled("365001234", 2), Incoming.parse(4, 5, result))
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
