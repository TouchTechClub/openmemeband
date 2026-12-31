package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.ManualSamplesParser

private const val DAY_S = 86_400L

/**
 * The time (Unix s) a raw manual samples file speaks for: from its first to its last reading, or null
 * when it has none. Readings more than a day from the file's own time don't count, so one damaged
 * time can't stretch it over years.
 */
internal fun manualCover(raw: ByteArray): LongRange? = runCatching {
    val file = ActivityFile.parse(raw)
    val near = (file.id.timestamp - DAY_S)..(file.id.timestamp + DAY_S)
    val times = ManualSamplesParser.parse(file)?.value.orEmpty().map { it.time }.filter { it in near }
    if (times.isEmpty()) null else times.min()..times.max()
}.getOrNull()
