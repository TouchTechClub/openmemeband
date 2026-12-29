package club.touchtech.openmemeband.protocol.features

/** The first [max] characters, without half an emoji at the end. */
internal fun String.cut(max: Int): String = take(max).let { if (it.lastOrNull()?.isHighSurrogate() == true) it.dropLast(1) else it }
