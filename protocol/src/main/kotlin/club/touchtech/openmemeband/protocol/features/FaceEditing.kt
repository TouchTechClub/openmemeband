package club.touchtech.openmemeband.protocol.features

/**
 * One editable slot on a face as the band reports it (`FaceInfo.13`, spec §1.3): which widget sits
 * in [slotId]. [posIndex] is the slot's position, null when the band left it out.
 */
public data class FaceSlotItem(val slotId: String, val widgetId: String, val posIndex: Int? = null)

/** One change to a face on the band (4/11, spec §1.10). Only one at a time is ever sent. */
public sealed interface FaceEdit {
    /** Switch to the style called [name]. */
    public data class Style(val name: String) : FaceEdit

    /** Switch the style colour to [index]. */
    public data class StyleColour(val index: Int) : FaceEdit

    /** Every slot the band reported, in its order, with one widget changed. */
    public data class Slots(val items: List<FaceSlotItem>) : FaceEdit
}

/** The codes in a 4/11 reply (`EditResponse.2`, spec §1.10). */
public object FaceEditResult {
    public const val SUCCESS: Int = 0
    public const val SUCCESS_LOW_STORAGE: Int = 1
    public const val FAILED_LOW_STORAGE: Int = 2
    public const val INVALID_PARAM: Int = 3
    public const val FAILED: Int = 4

    /** A short English name for the log. */
    public fun name(code: Int?): String = when (code) {
        null -> "none"
        SUCCESS -> "0 success"
        SUCCESS_LOW_STORAGE -> "1 success, storage low"
        FAILED_LOW_STORAGE -> "2 failed, storage low"
        INVALID_PARAM -> "3 failed, invalid parameter"
        FAILED -> "4 failed"
        else -> "$code (unknown)"
    }
}

/**
 * What a face file says can be edited: its styles (with each style's colour list and editable
 * slots) and its colour table. Read from the face's `5A A5` file (spec-face-rpk-formats.md §1),
 * never from the band. Slot and widget IDs are the definition references as unsigned decimal text
 * (slot = `0x08000000 | index`, widget option = `0x09000000 | index`); whether the band uses the
 * same IDs is checked against its own report before anything is sent ([FaceEditChoices]).
 */
public data class FaceFileMap(val faceId: String, val styles: List<Style>, val colourTable: List<Int>) {
    /** A style (normal record). [previewAt] is its preview block's offset in the file, 0 for none. */
    public data class Style(val name: String, val previewAt: Int, val colours: List<Int>, val slots: List<Slot>)

    public data class Slot(val slotId: String, val options: List<Option>)

    /** A widget the slot can show; [label] is the option's name in the file (first language), if any. */
    public data class Option(val widgetId: String, val label: String?)

    public companion object {
        /**
         * Reads the edit map of [data], a whole face file. Null when it isn't a `5A A5` face with an
         * ID, when any record doesn't look like the layouts we know, or when it has nothing to edit.
         */
        public fun parse(data: ByteArray): FaceFileMap? = runCatching { Reader(data).read() }.getOrNull()
    }

    private class Reader(private val d: ByteArray) {
        private class Bad : Exception()

        fun read(): FaceFileMap? {
            if (d.size < MAIN_HEADER || le32(0) != MAGIC) return null
            val id = BandFilesFormat.face(d)?.id ?: return null
            val colourCount = le32(0x18)
            val records = le16(0x1C)
            if (colourCount !in 0..MAX_COLOURS || records !in 1..MAX_RECORDS) return null
            val colourTable = List(colourCount) { le32(MAIN_HEADER + 4 * it) and 0xFFFFFF }
            var rec = MAIN_HEADER + 4 * colourCount
            val multi = le32(rec) == MULTI_FLAG
            val styles = mutableListOf<Style>()
            repeat(records) {
                need(rec + FACE_HEADER)
                if (le32(rec) != 0 && le32(rec) != MULTI_FLAG) throw Bad()
                var size = FACE_HEADER
                var name = ""
                var aod = false
                var colours = emptyList<Int>()
                if (multi) {
                    val block = rec + FACE_HEADER
                    need(block + NAME_BLOCK)
                    name = cString(block, NAME_BYTES) ?: throw Bad()
                    val word = le32(block + NAME_BYTES)
                    aod = word and 1 != 0
                    val listBytes = word and 1.inv()
                    if (listBytes !in 0..4 * MAX_COLOURS || listBytes % 4 != 0) throw Bad()
                    need(block + NAME_BLOCK + listBytes)
                    colours = List(listBytes / 4) { le32(block + NAME_BLOCK + 4 * it) }
                    if (colours.any { it !in 0 until colourCount }) throw Bad()
                    size += NAME_BLOCK + listBytes
                }
                val slots = slots(rec)
                if (!aod && styles.none { it.name == name }) styles += Style(name, le32(rec + 4).takeIf { it in 1 until d.size } ?: 0, colours, slots)
                rec += size
            }
            if (styles.size < 2 && styles.all { it.slots.isEmpty() }) return null
            return FaceFileMap(id, styles, colourTable)
        }

        /** The editable slots (type 8, mode 0) of the record at [rec]; slots that aren't plain pickers are left out. */
        private fun slots(rec: Int): List<Slot> {
            val slotDefs = defs(rec, 0x48, 8)
            if (slotDefs.isEmpty()) return emptyList()
            val options = defs(rec, 0x50, 9)
            val strings = defs(rec, 0x38, 6)
            return slotDefs.mapNotNull { (index, at) ->
                need(at + 4)
                val count = d[at].toInt() and 0xFF
                val mode = d[at + 2].toInt() and 0xFF
                if (mode != 0 || count == 0) return@mapNotNull null
                need(at + 4 + 4 * count)
                val opts = (0 until count).map { i ->
                    val ref = le32(at + 4 + 4 * i)
                    val optionAt = options[ref and 0xFFFFFF]
                    if (ref ushr 24 != 9 || optionAt == null) return@mapNotNull null
                    need(optionAt + 44)
                    // Only editable options (kind flag 4) belong in a picker.
                    if (le16(optionAt + 42) and 4 == 0) return@mapNotNull null
                    Option(unsigned(ref), label(optionAt, strings))
                }
                if (opts.map { it.widgetId }.toSet().size != opts.size) return@mapNotNull null
                Slot(unsigned(SLOT_TYPE shl 24 or index), opts)
            }
        }

        /** An option's name: 36 bytes of UTF-8, or `FF FF FF FF` + a reference to a type-6 string. */
        private fun label(at: Int, strings: Map<Int, Int>): String? {
            if (le32(at) != -1) return cString(at, 36)?.takeIf { it.isNotBlank() }
            val ref = le32(at + 4)
            if (ref ushr 24 != 6) return null
            val s = strings[ref and 0xFFFFFF] ?: return null
            val count = Integer.bitCount(le32(s))
            if (count == 0) return null
            need(s + 8 + 4 * count)
            val len = le32(s + 8)
            val start = s + 8 + 4 * count
            if (len !in 1..256) return null
            need(start + len)
            return String(d, start, len, Charsets.UTF_8).takeIf { it.isNotBlank() }
        }

        /** Index → absolute offset of the definitions of [type] listed at [rec] + [field]. */
        private fun defs(rec: Int, field: Int, type: Int): Map<Int, Int> {
            val count = le32(rec + field)
            val table = le32(rec + field + 4)
            if (count == 0) return emptyMap()
            if (count !in 1..MAX_DEFS || table < 0) throw Bad()
            need(table + 16 * count)
            return (0 until count).associate { i ->
                val e = table + 16 * i
                if ((d[e + 3].toInt() and 0xFF) != type) throw Bad()
                val at = le32(e + 8)
                if (at !in 0 until d.size) throw Bad()
                le16(e) to at
            }
        }

        private fun need(end: Int) {
            if (end < 0 || end > d.size) throw Bad()
        }

        private fun cString(at: Int, max: Int): String? {
            need(at + max)
            var end = at
            while (end < at + max && d[end] != 0.toByte()) end++
            if (end == at) return null
            return String(d, at, end - at, Charsets.UTF_8).takeIf { '\uFFFD' !in it && it.none { c -> c < ' ' } }
        }

        private fun le16(at: Int): Int {
            need(at + 2)
            return (d[at].toInt() and 0xFF) or ((d[at + 1].toInt() and 0xFF) shl 8)
        }

        private fun le32(at: Int): Int {
            need(at + 4)
            return (d[at].toInt() and 0xFF) or ((d[at + 1].toInt() and 0xFF) shl 8) or ((d[at + 2].toInt() and 0xFF) shl 16) or ((d[at + 3].toInt() and 0xFF) shl 24)
        }

        private fun unsigned(v: Int): String = (v.toLong() and 0xFFFF_FFFFL).toString()

        private companion object {
            const val MAGIC = 0x1234A55A
            const val MAIN_HEADER = 0xA8
            const val FACE_HEADER = 0x58
            const val NAME_BYTES = 0x44
            const val NAME_BLOCK = 0x48
            const val MULTI_FLAG = Int.MIN_VALUE // 0x80000000
            const val SLOT_TYPE = 8
            const val MAX_COLOURS = 256
            const val MAX_RECORDS = 128
            const val MAX_DEFS = 4096
        }
    }
}

/**
 * What may be changed on one face, worked out from what the band reported for it ([face]) and what
 * its file says ([FaceFileMap]). Only values both agree on are offered, and [request] refuses
 * anything else, so the band only ever gets a style, colour or widget it already uses for this face
 * or listed in the same file it is running. [notes] say (in English, for the log) why a part is off.
 */
public class FaceEditChoices private constructor(
    public val face: WatchFace,
    /** Style names to pick from, in file order; empty when styles can't be changed here. */
    public val styles: List<String>,
    /** The file's style index for each name in [styles] (for its preview). */
    public val styleIndex: Map<String, Int>,
    /** RGB of each style colour, by index; empty when colours can't be changed here. */
    public val colours: List<Int>,
    /** The current style's slots, in the band's order; empty when slots can't be changed here. */
    public val slots: List<Slot>,
    public val notes: List<String>,
) {
    /** A slot the band reported, with the widgets the file lists for it. */
    public data class Slot(val slotId: String, val current: String, val posIndex: Int?, val options: List<FaceFileMap.Option>) {
        public fun currentOption(): FaceFileMap.Option? = options.firstOrNull { it.widgetId == current }
    }

    public val currentStyle: String? get() = face.style
    public val currentColour: Int? get() = face.styleColorIndex

    /** True when at least one thing can be changed. */
    public val any: Boolean get() = styles.isNotEmpty() || colours.isNotEmpty() || slots.isNotEmpty()

    /** [FaceEdit.Slots] for putting [widgetId] in [slotId], with every other slot as the band has it. */
    public fun slotEdit(slotId: String, widgetId: String): FaceEdit.Slots =
        FaceEdit.Slots(slots.map { FaceSlotItem(it.slotId, if (it.slotId == slotId) widgetId else it.current, it.posIndex) })

    /** Why [edit] can't be sent (English, for the log), or null when it can. */
    public fun problem(edit: FaceEdit): String? = when (edit) {
        is FaceEdit.Style -> when {
            styles.isEmpty() -> "styles can't be changed on this face"
            edit.name !in styles -> "the style isn't one the face file lists"
            edit.name == currentStyle -> "that style is already on"
            else -> null
        }
        is FaceEdit.StyleColour -> when {
            colours.isEmpty() -> "colours can't be changed on this face"
            edit.index !in colours.indices -> "the colour isn't one the face file lists"
            edit.index == currentColour -> "that colour is already on"
            else -> null
        }
        is FaceEdit.Slots -> {
            val changed = edit.items.zip(slots).count { (item, slot) -> item.widgetId != slot.current }
            when {
                slots.isEmpty() -> "slots can't be changed on this face"
                edit.items.size != slots.size -> "the slot list doesn't match the band's"
                edit.items.zip(slots).any { (item, slot) -> item.slotId != slot.slotId || item.posIndex != slot.posIndex } -> "the slot list doesn't match the band's"
                edit.items.zip(slots).any { (item, slot) -> slot.options.none { it.widgetId == item.widgetId } } -> "a widget isn't one the face file lists for its slot"
                changed == 0 -> "nothing changed"
                changed > 1 -> "more than one slot changed"
                else -> null
            }
        }
    }

    /**
     * The 4/11 request for [edit]. setCurrent is true, as Mi Fitness sends it (and a
     * no-op for the current face). Throws [IllegalArgumentException] when [problem] isn't null.
     */
    public fun request(edit: FaceEdit): ByteArray {
        problem(edit)?.let { throw IllegalArgumentException(it) }
        return Watchfaces.editRequest(face.id, edit, setCurrent = SET_CURRENT)
    }

    /** One line for the log: what changes, from what to what. Style names and IDs only. */
    public fun describe(edit: FaceEdit): String = "face ${face.id}, setCurrent $SET_CURRENT, " + when (edit) {
        is FaceEdit.Style -> "style \"${currentStyle.orEmpty()}\" → \"${edit.name}\""
        is FaceEdit.StyleColour -> "styleColorIndex ${currentColour ?: "none"} → ${edit.index}"
        is FaceEdit.Slots -> "slotItemList [" + edit.items.joinToString(", ") { item ->
            val before = slots.firstOrNull { it.slotId == item.slotId }?.current
            "${item.slotId}: " + (if (before != null && before != item.widgetId) "$before → " else "") + item.widgetId + (item.posIndex?.let { " @$it" } ?: "")
        } + "]"
    }

    public companion object {
        /** Sent in every edit, as Mi Fitness does. */
        public const val SET_CURRENT: Boolean = true

        public fun of(face: WatchFace, map: FaceFileMap?): FaceEditChoices {
            val notes = mutableListOf<String>()
            fun none(why: String) = FaceEditChoices(face, emptyList(), emptyMap(), emptyList(), emptyList(), listOf(why))
            if (!face.canEdit) return none("the band says this face can't be edited")
            if (map == null) return none("no face file has been read for this face")
            if (map.faceId != face.id) return none("the face file is for another face")

            val named = map.styles.filter { it.name.isNotEmpty() }
            val current = when {
                face.style != null -> map.styles.firstOrNull { it.name == face.style }
                map.styles.size == 1 -> map.styles[0]
                else -> null
            }
            val styles = when {
                named.size < 2 -> emptyList<String>().also { notes += "the face file has only one style" }
                face.style == null -> emptyList<String>().also { notes += "the band didn't say which style is on" }
                current == null -> emptyList<String>().also { notes += "the band's style \"${face.style}\" isn't one of the file's (${named.joinToString { it.name }})" }
                else -> named.map { it.name }
            }

            val colourList = current?.colours.orEmpty()
            val colours = when {
                current == null || colourList.isEmpty() -> emptyList()
                // Only when the style's list is 0, 1, 2…: then a position and a table index are the same number.
                colourList != colourList.indices.toList() -> emptyList<Int>().also { notes += "the style's colour list isn't in table order" }
                face.styleColorIndex == null -> emptyList<Int>().also { notes += "the band didn't report a style colour" }
                face.styleColorIndex !in colourList.indices -> emptyList<Int>().also { notes += "the band's style colour ${face.styleColorIndex} is outside the file's ${colourList.size}" }
                else -> colourList.map { map.colourTable[it] }
            }

            val fileSlots = current?.slots.orEmpty()
            val slots = when {
                current == null || (fileSlots.isEmpty() && face.slots.isEmpty()) -> emptyList()
                face.slots.isEmpty() -> emptyList<Slot>().also { notes += "the band reported no slot widgets" }
                face.slots.map { it.slotId }.toSet().size != face.slots.size -> emptyList<Slot>().also { notes += "the band reported a slot twice" }
                else -> {
                    val matched = face.slots.map { item ->
                        val file = fileSlots.firstOrNull { it.slotId == item.slotId }
                        if (file == null || file.options.none { it.widgetId == item.widgetId }) null else Slot(item.slotId, item.widgetId, item.posIndex, file.options)
                    }
                    if (matched.any { it == null }) {
                        notes += "the band's slots (${face.slots.joinToString { "${it.slotId}=${it.widgetId}" }}) don't match the face file's (" +
                            fileSlots.joinToString { s -> "${s.slotId}: ${s.options.joinToString("/") { it.widgetId }}" } + ")"
                        emptyList()
                    } else {
                        matched.filterNotNull()
                    }
                }
            }
            val index = named.filter { it.name in styles }.associate { it.name to map.styles.indexOf(it) }
            return FaceEditChoices(face, styles, index, colours, slots, notes)
        }
    }
}
