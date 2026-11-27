package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoException
import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoPatch
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import java.io.ByteArrayOutputStream

/*
 * Always-on display, app layout, the band's app list and its workout list.
 * See docs/protocol/spec-display-layout.md. Every write starts from the bytes the band sent and
 * changes only what the user changed; fields and items we don't model are kept as they were.
 */

/**
 * System.11 (2/65 read, 2/66 write): always-on display. [mode] is [OFF], [SMART] (off while
 * asleep or not worn) or [SCHEDULED] between [start] and [end]. Any other value was set some
 * other way; the screen shows it as unknown and leaves it alone until the user picks a mode.
 */
public data class AodSettings(val mode: Int, val start: DayTime, val end: DayTime) {
    /** Patches only the fields that differ from what [raw] holds. */
    public fun applyTo(raw: ByteArray): ByteArray {
        val now = read(raw)
        val patch = ProtoPatch(raw)
        if (mode != now.mode) patch.uint(1, mode)
        if (start != now.start) patch.message(2) { uint(1, start.hour).uint(2, start.minute) }
        if (end != now.end) patch.message(3) { uint(1, end.hour).uint(2, end.minute) }
        return patch.toByteArray()
    }

    /** A new start; the end moves on if the window would be shorter than an hour. */
    public fun withStart(t: DayTime): AodSettings =
        if (gap(t, end) >= MIN_WINDOW_MINUTES) copy(start = t) else copy(start = t, end = DayTime((t.hour + 1) % 24, t.minute))

    /** A new end; the start moves back if the window would be shorter than an hour. */
    public fun withEnd(t: DayTime): AodSettings =
        if (gap(start, t) >= MIN_WINDOW_MINUTES) copy(end = t) else copy(end = t, start = DayTime((t.hour + 23) % 24, t.minute))

    public companion object {
        public const val SCHEDULED: Int = 1
        public const val OFF: Int = 2
        public const val SMART: Int = 3
        public const val MIN_WINDOW_MINUTES: Int = 60

        public fun read(raw: ByteArray): AodSettings {
            val m = ProtoMessage.parse(raw)
            return AodSettings(
                mode = m.int(1) ?: 0,
                start = DayTime.of(m.message(2), DayTime(8, 0)),
                end = DayTime.of(m.message(3), DayTime(22, 0)),
            )
        }

        /** Minutes from [from] to [to], wrapping past midnight. */
        private fun gap(from: DayTime, to: DayTime): Int =
            ((to.hour * 60 + to.minute) - (from.hour * 60 + from.minute)).mod(24 * 60)
    }
}

/**
 * System.18 (2/31 read, 2/41 write): how the band's app list looks. [style] is [LIST], [ICONS]
 * or [ICONS_AND_TEXT]; the last one is offered only when the band says so (field 2 non-zero).
 */
public data class AppLayoutSettings(val style: Int, val iconsAndTextOffered: Boolean) {
    public fun withStyle(style: Int): AppLayoutSettings = copy(style = style)

    public fun applyTo(raw: ByteArray): ByteArray =
        if (style == read(raw).style) raw else ProtoPatch(raw).uint(1, style).toByteArray()

    public companion object {
        public const val LIST: Int = 1
        public const val ICONS: Int = 2
        public const val ICONS_AND_TEXT: Int = 4

        public fun read(raw: ByteArray): AppLayoutSettings {
            val m = ProtoMessage.parse(raw)
            val style = m.int(1) ?: 0
            return AppLayoutSettings(style, (m.int(2) ?: 0) != 0 || style == ICONS_AND_TEXT)
        }
    }
}

/**
 * System.10 (2/29 read, 2/30 write): the band's own app list, in the band's order. Each entry is
 * one of the band's items; [Item.index] is its position in what the band sent.
 */
public class BandMenu private constructor(public val items: List<Item>, private val itemBytes: List<ByteArray>) {
    /** Where an app sits: the main list, the band's "rarely used" folder, or hidden. */
    public enum class Place { MAIN, RARELY_USED, HIDDEN }

    /**
     * [locked] apps can't be hidden (Settings, for one). [canBeRarelyUsed] apps may go in the
     * rarely-used folder; the folder exists only when some app can.
     */
    public data class Item(
        val index: Int,
        val code: String,
        val name: String,
        val hidden: Boolean,
        val locked: Boolean,
        val canBeRarelyUsed: Boolean,
        val rarelyUsed: Boolean,
    )

    /** The band has a rarely-used folder. */
    public val hasRarelyUsed: Boolean = items.any { it.canBeRarelyUsed }

    public fun placeOf(item: Item): Place = when {
        item.hidden -> Place.HIDDEN
        item.rarelyUsed && hasRarelyUsed -> Place.RARELY_USED
        else -> Place.MAIN
    }

    /** Whether [item] may go to [place]. */
    public fun allows(item: Item, place: Place): Boolean = when (place) {
        Place.MAIN -> true
        Place.HIDDEN -> !item.locked || placeOf(item) == Place.HIDDEN
        Place.RARELY_USED -> hasRarelyUsed && (item.canBeRarelyUsed || placeOf(item) == Place.RARELY_USED)
    }

    /**
     * Writes [arrangement] (every item index exactly once, each with its place, in the new order)
     * over [raw], the bytes this menu was read from. Items go out grouped main, rarely used,
     * hidden. An item whose place didn't change keeps its bytes; a moved one gets only fields 3
     * (hidden) and 6 (rarely used) changed.
     */
    public fun applyTo(raw: ByteArray, arrangement: List<Pair<Int, Place>>): ByteArray {
        require(arrangement.map { it.first }.sorted() == items.indices.toList()) { "Every item must appear exactly once" }
        arrangement.forEach { (i, place) -> require(allows(items[i], place)) { "Item $i can't go to $place" } }
        val ordered = arrangement.sortedBy { it.second.ordinal }.map { (i, place) ->
            val item = items[i]
            if (place == placeOf(item)) return@map itemBytes[i]
            val hidden = place == Place.HIDDEN
            val rare = place == Place.RARELY_USED
            val patch = ProtoPatch(itemBytes[i])
            if (item.hidden != hidden) patch.bool(F_HIDDEN, hidden)
            // Without the folder the band never reads field 6, so leave it as it was.
            if (hasRarelyUsed && item.rarelyUsed != rare) patch.bool(F_RARE, rare)
            patch.toByteArray()
        }
        return RawFields.replaceRepeated(raw, F_ITEM, ordered)
    }

    public companion object {
        private const val F_ITEM = 1
        private const val F_HIDDEN = 3
        private const val F_RARE = 6

        public fun read(raw: ByteArray): BandMenu {
            val bytes = RawFields.repeated(raw, F_ITEM)
            val items = bytes.mapIndexed { i, b ->
                val m = ProtoMessage.parse(b)
                Item(
                    index = i,
                    code = m.string(1).orEmpty(),
                    name = m.string(2).orEmpty(),
                    hidden = m.bool(F_HIDDEN) ?: false,
                    locked = m.bool(4) ?: false,
                    canBeRarelyUsed = m.bool(5) ?: false,
                    rarelyUsed = m.bool(F_RARE) ?: false,
                )
            }
            return BandMenu(items, bytes)
        }
    }
}

/**
 * System.14 (2/39 read, 2/40 write): the sports in the band's Workout app. [Item.code] is the
 * band's sport code (the same codes as workout summaries); [Item.shown] puts it in the list.
 */
public class WorkoutList private constructor(public val items: List<Item>, private val itemBytes: List<ByteArray>) {
    public data class Item(val index: Int, val code: Int, val shown: Boolean)

    public val shownCount: Int get() = items.count { it.shown }

    /** Whether [item] may be taken off the list (code 0 never is). */
    public fun canHide(item: Item): Boolean = item.code != 0 || !item.shown

    /**
     * Shows the items in [shown] (indices, in that order) and hides the rest, over [raw], the
     * bytes this list was read from. Hidden sports follow the shown ones, by code. Only
     * field 2 of an item whose state changed is touched.
     */
    public fun applyTo(raw: ByteArray, shown: List<Int>): ByteArray {
        require(shown.isNotEmpty()) { "Keep at least one workout" }
        require(shown.distinct().size == shown.size && shown.all { it in items.indices }) { "Bad item index" }
        val showSet = shown.toSet()
        items.filter { it.index !in showSet }.forEach { require(canHide(it)) { "Item ${it.index} can't be hidden" } }
        val hidden = items.filter { it.index !in showSet }.sortedBy { it.code }.map { it.index }
        val ordered = (shown + hidden).map { i ->
            val on = i in showSet
            if (items[i].shown == on) itemBytes[i] else ProtoPatch(itemBytes[i]).bool(F_SHOWN, on).toByteArray()
        }
        return RawFields.replaceRepeated(raw, F_ITEM, ordered)
    }

    public companion object {
        private const val F_ITEM = 1
        private const val F_SHOWN = 2

        /** Our limit; the Band 10's own limit is not known. */
        public const val MAX_SHOWN: Int = 30

        public fun read(raw: ByteArray): WorkoutList {
            val bytes = RawFields.repeated(raw, F_ITEM)
            val items = bytes.mapIndexed { i, b ->
                val m = ProtoMessage.parse(b)
                Item(i, m.int(1) ?: 0, m.bool(F_SHOWN) ?: false)
            }
            return WorkoutList(items, bytes)
        }
    }
}

/** Top-level fields of an encoded message, kept as the exact bytes they arrived in. */
internal object RawFields {
    private class Entry(val field: Int, val encoded: ByteArray, val payload: ByteArray?)

    /** The payloads of every length-delimited [field], in order. */
    fun repeated(raw: ByteArray, field: Int): List<ByteArray> =
        split(raw).filter { it.field == field }.map { it.payload ?: throw ProtoException("Field $field is not a message") }

    /**
     * [raw] with the occurrences of [field] replaced, slot by slot, by [values]. Everything else
     * stays where it was. [values] must have as many entries as there are slots.
     */
    fun replaceRepeated(raw: ByteArray, field: Int, values: List<ByteArray>): ByteArray {
        val entries = split(raw)
        require(entries.count { it.field == field } == values.size) { "Item count changed" }
        val out = ByteArrayOutputStream()
        var next = 0
        for (e in entries) {
            if (e.field == field) out.write(ProtoWriter().bytes(field, values[next++]).toByteArray()) else out.write(e.encoded)
        }
        return out.toByteArray()
    }

    private fun split(raw: ByteArray): List<Entry> {
        val out = mutableListOf<Entry>()
        var pos = 0
        fun varint(): Long {
            var result = 0L
            var shift = 0
            while (true) {
                if (pos >= raw.size) throw ProtoException("Truncated varint")
                val b = raw[pos++].toInt() and 0xFF
                result = result or ((b and 0x7F).toLong() shl shift)
                if (b and 0x80 == 0) return result
                shift += 7
                if (shift >= 64) throw ProtoException("Varint too long")
            }
        }
        fun skip(n: Long) {
            if (n < 0 || pos + n > raw.size) throw ProtoException("Field runs past the end")
            pos += n.toInt()
        }
        while (pos < raw.size) {
            val start = pos
            val tag = varint()
            var payload: ByteArray? = null
            when ((tag and 7).toInt()) {
                0 -> varint()
                1 -> skip(8)
                2 -> {
                    val len = varint()
                    val at = pos
                    skip(len)
                    payload = raw.copyOfRange(at, pos)
                }
                5 -> skip(4)
                else -> throw ProtoException("Unsupported wire type ${tag and 7}")
            }
            out += Entry((tag ushr 3).toInt(), raw.copyOfRange(start, pos), payload)
        }
        return out
    }
}
