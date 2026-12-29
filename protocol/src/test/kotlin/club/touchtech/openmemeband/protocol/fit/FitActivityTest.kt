package club.touchtech.openmemeband.protocol.fit

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FitActivityTest {
    /** A minimal FIT reader: returns (global message number, field number -> raw value) for each data message. */
    private fun decode(file: ByteArray): List<Pair<Int, Map<Int, Long>>> {
        val headerSize = file[0].toInt()
        val dataSize = (0 until 4).sumOf { (file[4 + it].toLong() and 0xFF) shl (8 * it) }.toInt()
        val defs = HashMap<Int, Pair<Int, List<Pair<Int, Int>>>>()
        val out = ArrayList<Pair<Int, Map<Int, Long>>>()
        var at = headerSize
        fun u(n: Int): Long {
            var v = 0L
            repeat(n) { v = v or ((file[at + it].toLong() and 0xFF) shl (8 * it)) }
            at += n
            return v
        }
        while (at < headerSize + dataSize) {
            val h = u(1).toInt()
            val local = h and 0x0F
            if (h and 0x40 != 0) {
                u(2)
                val global = u(2).toInt()
                val n = u(1).toInt()
                defs[local] = global to List(n) { val num = u(1).toInt(); val size = u(1).toInt(); u(1); num to size }
            } else {
                val (global, fields) = defs.getValue(local)
                out += global to fields.associate { (num, size) -> num to u(size) }
            }
        }
        assertEquals(headerSize + dataSize, at, "messages end exactly where the header says")
        return out
    }

    @Test
    fun `activity file has a valid header, CRCs and the expected messages`() {
        val start = 1_795_300_000L
        val points = listOf(
            FitActivity.Point(start, 28.6139, 77.2090, 216.0, 120, 0.0),
            FitActivity.Point(start + 1, 28.6140, 77.2091, 216.4, 122, 14.2),
            FitActivity.Point(start + 2, heartRate = 125),
        )
        val summary = FitActivity.Summary(start, start + 600, 19_800, sport = 1, timerSeconds = 590, distanceM = 1500.0, kcal = 90, avgHr = 130, maxHr = 150)
        val file = FitActivity.encode(summary, points)

        assertEquals(".FIT", String(file, 8, 4, Charsets.US_ASCII))
        val headerCrc = (file[12].toInt() and 0xFF) or ((file[13].toInt() and 0xFF) shl 8)
        assertEquals(FitWriter.crc(file, 0, 12), headerCrc)
        // A CRC-16 run over data followed by its own little-endian CRC comes out as zero.
        assertEquals(0, FitWriter.crc(file, 0, file.size))

        val messages = decode(file)
        assertEquals(listOf(0, 21, 20, 20, 20, 21, 19, 18, 34), messages.map { it.first })
        val fileId = messages[0].second
        assertEquals(4L, fileId[0])
        assertEquals(start - FitWriter.EPOCH_OFFSET, fileId[4])

        val first = messages[2].second
        assertEquals(start - FitWriter.EPOCH_OFFSET, first[253])
        val lat = first.getValue(0).toInt() * (180.0 / 2_147_483_648.0)
        assertTrue(kotlin.math.abs(lat - 28.6139) < 1e-6)
        assertEquals(Math.round((216.0 + 500) * 5), first[2])
        assertEquals(120L, first[3])

        val noFix = messages[4].second
        assertEquals(0x7FFF_FFFFL, noFix[0], "no position is written as invalid")
        assertEquals(125L, noFix[3])

        val session = messages[7].second
        assertEquals(600_000L, session[7])
        assertEquals(590_000L, session[8])
        assertEquals(150_000L, session[9])
        assertEquals(130L, session[16])
        assertEquals(150L, session[17])
        assertEquals(1L, session[5])
        val lap = messages[6].second
        assertEquals(130L, lap[15])
        assertEquals(1L, lap[25])
    }

    @Test
    fun `cadence is strides per minute on foot and unchanged on a bike`() {
        fun cadence(sport: Int): Long {
            val file = FitActivity.encode(FitActivity.Summary(0, 60, 0, sport), listOf(FitActivity.Point(0, cadence = 170)))
            return decode(file).first { it.first == 20 }.second.getValue(4)
        }
        for (onFoot in listOf(1, 11, 17)) assertEquals(85L, cadence(onFoot), "sport $onFoot")
        assertEquals(170L, cadence(2))
        assertEquals(170L, cadence(0))
    }
}
