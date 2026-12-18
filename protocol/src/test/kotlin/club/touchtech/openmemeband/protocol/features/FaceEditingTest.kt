package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Face editing (4/11): the request, the reply, FaceInfo's edit fields, the face-file map and the checks. */
class FaceEditingTest {
    // --- wire ---

    @Test
    fun `a style edit sends id, setCurrent and the style only`() {
        val m = ProtoMessage.parse(Watchfaces.editRequest("918407707", FaceEdit.Style("Ember"), setCurrent = true))
        assertEquals(4, m.int(1))
        assertEquals(11, m.int(2))
        val edit = m.message(6)!!.message(12)!!
        assertEquals("918407707", edit.string(1))
        assertEquals(true, edit.bool(2))
        assertEquals("Ember", edit.string(6))
        for (f in listOf(3, 4, 5, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18)) assertTrue(!edit.has(f), "field $f")
    }

    @Test
    fun `setCurrent false is still on the wire`() {
        val edit = ProtoMessage.parse(Watchfaces.editRequest("1", FaceEdit.StyleColour(0), setCurrent = false)).message(6)!!.message(12)!!
        assertTrue(edit.has(2))
        assertEquals(false, edit.bool(2))
        assertTrue(edit.has(14))
        assertEquals(0, edit.int(14))
    }

    @Test
    fun `a slot edit sends every slot with its position`() {
        val items = listOf(FaceSlotItem("134217728", "150994947", 0), FaceSlotItem("134217729", "150994951"))
        val edit = ProtoMessage.parse(Watchfaces.editRequest("1", FaceEdit.Slots(items), setCurrent = true)).message(6)!!.message(12)!!
        val slots = edit.messages(12)
        assertEquals(2, slots.size)
        assertEquals("134217728", slots[0].string(1))
        assertEquals("150994947", slots[0].string(2))
        assertEquals(0, slots[0].int(3))
        assertTrue(slots[0].has(3))
        assertTrue(!slots[1].has(3))
        assertTrue(!edit.has(6) && !edit.has(14))
    }

    private fun reply(body: ProtoWriter?, status: Int? = null): ByteArray = ProtoWriter().uint(1, 4).uint(2, 11).apply {
        body?.let { message(6, it) }
        status?.let { uint(100, it) }
    }.toByteArray()

    @Test
    fun `edit replies are read`() {
        assertEquals(Incoming.FaceEdited("1", 0), Incoming.parse(4, 11, reply(ProtoWriter().message(13, ProtoWriter().string(1, "1").uint(2, 0)))))
        assertEquals(Incoming.FaceEdited("1", 3), Incoming.parse(4, 11, reply(ProtoWriter().message(13, ProtoWriter().string(1, "1").uint(2, 3)))))
        // No code: unclear, not success.
        assertEquals(Incoming.FaceEdited("1", null), Incoming.parse(4, 11, reply(ProtoWriter().message(13, ProtoWriter().string(1, "1")))))
        // No field 13: the command status, if any.
        assertEquals(Incoming.FaceEdited(null, 1), Incoming.parse(4, 11, reply(null, status = 1)))
        assertEquals(Incoming.FaceEdited(null, null), Incoming.parse(4, 11, reply(ProtoWriter())))
    }

    @Test
    fun `face info edit fields are read`() {
        val info = ProtoWriter().string(1, "918407707").string(2, "Glacier").bool(3, true).bool(4, true).bool(6, true).string(9, "Ember")
            .message(13, ProtoWriter().string(1, "134217728").string(2, "150994946").uint(3, 0))
            .message(13, ProtoWriter().string(1, "134217729").string(2, "150994951"))
            .uint(15, 0)
        val face = Watchfaces.parseFace(ProtoMessage.parse(info.toByteArray()))!!
        assertEquals(true, face.canEdit)
        assertEquals("Ember", face.style)
        assertEquals(0, face.styleColorIndex)
        assertEquals(listOf(FaceSlotItem("134217728", "150994946", 0), FaceSlotItem("134217729", "150994951", null)), face.slots)

        val bare = Watchfaces.parseFace(ProtoMessage.parse(ProtoWriter().string(1, "1").toByteArray()))!!
        assertEquals(WatchFace("1", "", false, false), bare)
        assertNull(bare.styleColorIndex)
    }

    // --- face file map ---

    @Test
    fun `a multi-style file gives its styles, slots and labels`() {
        val map = assertNotNull(FaceFileMap.parse(sampleFile()))
        assertEquals("918407707", map.faceId)
        assertEquals(listOf("Blue", "Ember"), map.styles.map { it.name })
        val blue = map.styles[0]
        assertEquals(2, blue.slots.size)
        assertEquals("134217728", blue.slots[0].slotId) // 0x08000000
        assertEquals(listOf("150994944", "150994945", "150994946"), blue.slots[0].options.map { it.widgetId }) // 0x09000000…
        assertEquals(listOf("Steps", "Calories", "Battery"), blue.slots[0].options.map { it.label })
        assertEquals("134217729", blue.slots[1].slotId)
        assertEquals(listOf("Weather", "Stress"), blue.slots[1].options.map { it.label })
        // The second style has its own slots.
        assertEquals(listOf("134217730", "134217731"), map.styles[1].slots.map { it.slotId })
        assertTrue(blue.previewAt > 0)
    }

    @Test
    fun `colour lists and the colour table are read`() {
        val map = assertNotNull(FaceFileMap.parse(sampleFile(colours = listOf(0xFFFFFF, 0x837141, 0x00E5FF))))
        assertEquals(listOf(0xFFFFFF, 0x837141, 0x00E5FF), map.colourTable)
        assertEquals(listOf(0, 1, 2), map.styles[0].colours)
    }

    @Test
    fun `files that aren't plain multi-style faces give no map`() {
        assertNull(FaceFileMap.parse(ByteArray(0x200)))
        val good = sampleFile()
        // A record flag we don't know.
        assertNull(FaceFileMap.parse(good.copyOf().also { it[0xA8] = 1 }))
        // Cut short.
        assertNull(FaceFileMap.parse(good.copyOf(0x180)))
        // One style and no slots: nothing to edit.
        assertNull(FaceFileMap.parse(sampleFile(styles = listOf("Only"), slots = false)))
    }

    // --- choices ---

    private val bandFace = WatchFace(
        "918407707", "Glacier", current = true, canRemove = true, canEdit = true, style = "Blue", styleColorIndex = 0,
        slots = listOf(FaceSlotItem("134217728", "150994944", 0), FaceSlotItem("134217729", "150994947", 1)),
    )

    @Test
    fun `choices offer only what the band and the file agree on`() {
        val c = FaceEditChoices.of(bandFace, FaceFileMap.parse(sampleFile(colours = listOf(0xFFFFFF, 0x837141))))
        assertEquals(listOf("Blue", "Ember"), c.styles)
        assertEquals(listOf(0xFFFFFF, 0x837141), c.colours)
        assertEquals(listOf("134217728", "134217729"), c.slots.map { it.slotId })
        assertEquals("Steps", c.slots[0].currentOption()?.label)
        assertTrue(c.notes.isEmpty(), c.notes.toString())
    }

    @Test
    fun `requests are checked before they are built`() {
        val c = FaceEditChoices.of(bandFace, FaceFileMap.parse(sampleFile()))
        val style = ProtoMessage.parse(c.request(FaceEdit.Style("Ember"))).message(6)!!.message(12)!!
        assertEquals("Ember", style.string(6))
        assertEquals(true, style.bool(2))
        assertFailsWith<IllegalArgumentException> { c.request(FaceEdit.Style("Blue")) } // already on
        assertFailsWith<IllegalArgumentException> { c.request(FaceEdit.Style("Gold")) } // not in the file
        assertFailsWith<IllegalArgumentException> { c.request(FaceEdit.StyleColour(1)) } // no colours in this file

        val slot = c.slotEdit("134217728", "150994946")
        assertEquals(listOf(FaceSlotItem("134217728", "150994946", 0), FaceSlotItem("134217729", "150994947", 1)), slot.items)
        val sent = ProtoMessage.parse(c.request(slot)).message(6)!!.message(12)!!.messages(12)
        assertEquals(listOf("150994946", "150994947"), sent.map { it.string(2) })
        // A widget from another slot, two changes at once, a missing slot, no change.
        assertFailsWith<IllegalArgumentException> { c.request(c.slotEdit("134217728", "150994947")) }
        assertFailsWith<IllegalArgumentException> {
            c.request(FaceEdit.Slots(listOf(FaceSlotItem("134217728", "150994946", 0), FaceSlotItem("134217729", "150994948", 1))))
        }
        assertFailsWith<IllegalArgumentException> { c.request(FaceEdit.Slots(listOf(FaceSlotItem("134217728", "150994946", 0)))) }
        assertFailsWith<IllegalArgumentException> { c.request(c.slotEdit("134217728", "150994944")) }
        assertEquals("face 918407707, setCurrent true, style \"Blue\" → \"Ember\"", c.describe(FaceEdit.Style("Ember")))
    }

    @Test
    fun `nothing is offered when the band and the file disagree`() {
        val map = FaceFileMap.parse(sampleFile())
        assertTrue(!FaceEditChoices.of(bandFace.copy(canEdit = false), map).any)
        assertTrue(!FaceEditChoices.of(bandFace, null).any)
        assertTrue(!FaceEditChoices.of(bandFace.copy(id = "1"), map).any)

        // A style name the file doesn't have: no styles, and no slots (we can't tell which style's slots apply).
        val unknown = FaceEditChoices.of(bandFace.copy(style = "1"), map)
        assertTrue(!unknown.any)
        assertTrue(unknown.notes.any { "isn't one of the file's" in it })

        // Slot IDs written another way: styles still, slots not.
        val hex = FaceEditChoices.of(bandFace.copy(slots = listOf(FaceSlotItem("8000000", "9000000"))), map)
        assertEquals(listOf("Blue", "Ember"), hex.styles)
        assertTrue(hex.slots.isEmpty())
        // A current widget the file doesn't list for the slot.
        assertTrue(FaceEditChoices.of(bandFace.copy(slots = listOf(FaceSlotItem("134217728", "150994947"))), map).slots.isEmpty())
        // No style colour from the band: no colours.
        assertTrue(FaceEditChoices.of(bandFace.copy(styleColorIndex = null), FaceFileMap.parse(sampleFile(colours = listOf(1, 2)))).colours.isEmpty())
        // No style from the band: no styles.
        assertTrue(FaceEditChoices.of(bandFace.copy(style = null), map).styles.isEmpty())
    }

    /** Optional check against real face files: set OMB_SAMPLE_FACES to a folder of them. */
    @Test
    fun `sample faces parse`() {
        val dir = File(System.getenv("OMB_SAMPLE_FACES") ?: return)
        val expect = mapOf(
            "store/mechanical-customization-120917347679/face.bin" to (1 to 2),
            "official/mirror-data/resource.bin" to (3 to 2),
            "sanbery-stack-bold/stack-bold-six-colors.bin" to (6 to 2),
            "elfimov-pill-dial/pill-dial-v01-mb10-en.bin" to (4 to 2),
        )
        for ((path, counts) in expect) {
            val f = File(dir, path)
            if (!f.isFile) continue
            val map = assertNotNull(FaceFileMap.parse(f.readBytes()), path)
            assertEquals(counts.first, map.styles.size, path)
            assertEquals(counts.second, map.styles[0].slots.size, path)
        }
    }

    // --- a tiny multi-style face file: main header, colour table, records with name blocks, then the definitions ---

    private fun sampleFile(
        styles: List<String> = listOf("Blue", "Ember"),
        colours: List<Int> = emptyList(),
        slots: Boolean = true,
    ): ByteArray {
        val slotOptions = listOf(listOf("Steps", "Calories", "Battery"), listOf("Weather", "Stress"))
        // Records: each style, then one AOD for the first.
        val records = styles.map { it to false } + (styles[0] to true)
        val colourList = colours.indices.toList()
        val recordBytes = 0x58 + 0x48 + 4 * colourList.size
        val recordsAt = 0xA8 + 4 * colours.size
        val dataAt = recordsAt + records.size * recordBytes
        val data = ByteArrayOutputStream()
        fun here() = dataAt + data.size()
        fun le32(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte())
        fun def(index: Int, type: Int, at: Int, len: Int) = byteArrayOf(index.toByte(), (index shr 8).toByte(), 0, type.toByte()) + le32(0) + le32(at) + le32(len)

        val preview = here()
        data.write(byteArrayOf(0x10, 0, 0, 0, 1, 0, 1, 0) + le32(0))
        var slotIndex = 0
        var optionIndex = 0
        var stringIndex = 0
        // Per record: (type-8 table, count), (type-9 table, count), (type-6 table, count).
        val tables = records.map { (_, aod) ->
            if (aod || !slots) return@map null
            val strings = mutableListOf<ByteArray>()
            val options = mutableListOf<ByteArray>()
            val slotRecs = mutableListOf<ByteArray>()
            for (labels in slotOptions) {
                val refs = labels.map { label ->
                    // String: mask 1 (one language), 0, length, text.
                    val text = label.toByteArray()
                    val sAt = here()
                    data.write(le32(1) + le32(0) + le32(text.size) + text)
                    strings += def(stringIndex, 6, sAt, 12 + text.size)
                    // Option: FFFFFFFF + ref 6:n, zeros to 36, icon 0, 0 children, kind 0x0004, trailer.
                    val oAt = here()
                    val opt = ByteArray(48)
                    le32(-1).copyInto(opt, 0)
                    le32(6 shl 24 or stringIndex).copyInto(opt, 4)
                    opt[42] = 4
                    data.write(opt)
                    options += def(optionIndex, 9, oAt, opt.size)
                    stringIndex++
                    9 shl 24 or optionIndex++
                }
                val sAt = here()
                val body = byteArrayOf(refs.size.toByte(), 0, 0, 0) + refs.fold(ByteArray(0)) { a, r -> a + le32(r) }
                data.write(body)
                slotRecs += def(slotIndex++, 8, sAt, body.size)
            }
            fun table(defs: List<ByteArray>): Pair<Int, Int> {
                val at = here()
                defs.forEach(data::write)
                return at to defs.size
            }
            Triple(table(slotRecs), table(options), table(strings))
        }

        val out = ByteArray(dataAt + data.size())
        byteArrayOf(0x5A, 0xA5.toByte(), 0x34, 0x12).copyInto(out, 0)
        le32(0x800).copyInto(out, 0x10)
        le32(colours.size).copyInto(out, 0x18)
        out[0x1C] = records.size.toByte()
        out[0x1E] = 14
        le32(preview).copyInto(out, 0x20)
        "918407707".toByteArray().copyInto(out, 0x28)
        "Glacier".toByteArray().copyInto(out, 0x68)
        colours.forEachIndexed { i, c -> le32(c).copyInto(out, 0xA8 + 4 * i) }
        records.forEachIndexed { r, (name, aod) ->
            val at = recordsAt + r * recordBytes
            le32(Int.MIN_VALUE).copyInto(out, at)
            if (!aod) le32(preview).copyInto(out, at + 4)
            tables[r]?.let { (s, o, t) ->
                le32(t.second).copyInto(out, at + 0x38)
                le32(t.first).copyInto(out, at + 0x3C)
                le32(s.second).copyInto(out, at + 0x48)
                le32(s.first).copyInto(out, at + 0x4C)
                le32(o.second).copyInto(out, at + 0x50)
                le32(o.first).copyInto(out, at + 0x54)
            }
            name.toByteArray().copyInto(out, at + 0x58)
            le32(4 * colourList.size or (if (aod) 1 else 0)).copyInto(out, at + 0x58 + 0x44)
            colourList.forEachIndexed { i, c -> le32(c).copyInto(out, at + 0xA0 + 4 * i) }
        }
        data.toByteArray().copyInto(out, dataAt)
        return out
    }

    @Test
    fun `the sample builder writes a face the header reader accepts`() {
        val file = assertNotNull(BandFilesFormat.face(sampleFile()))
        assertEquals("918407707", file.id)
        assertContentEquals("Glacier".toByteArray(), file.name!!.toByteArray())
    }
}
