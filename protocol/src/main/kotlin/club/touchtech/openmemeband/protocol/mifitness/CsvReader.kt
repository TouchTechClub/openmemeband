package club.touchtech.openmemeband.protocol.mifitness

import java.io.BufferedReader
import java.io.Reader

/**
 * A streaming RFC 4180 CSV reader for the Mi Fitness export (docs/protocol/spec-mi-fitness-export.md §2.3):
 * comma separated, `"` quoting with doubled inner quotes, a UTF-8 BOM, CR LF or LF. Values never span
 * lines in this export, so it reads line by line. Some exports wrap each whole line in one more pair
 * of quotes; such a line parses as one field holding commas, and is then parsed again from inside.
 */
public class CsvReader(reader: Reader) : AutoCloseable {
    private val input = if (reader is BufferedReader) reader else BufferedReader(reader, 1 shl 16)
    private var first = true

    /** The next row, or null at the end. */
    public fun next(): List<String>? {
        while (true) {
            var line = input.readLine() ?: return null
            if (first) {
                line = line.removePrefix("﻿")
                first = false
            }
            if (line.isEmpty()) continue
            return parse(line)
        }
    }

    override fun close(): Unit = input.close()

    public companion object {
        public fun parse(line: String): List<String> {
            val fields = split(line)
            if (fields != null) {
                // A wrapped line comes back as one field that is itself a CSV line.
                if (fields.size == 1 && fields[0].contains(',')) return split(fields[0]) ?: fields
                return fields
            }
            // Wrapped without escaping the inner quotes: drop the outer pair and try again.
            if (line.length >= 2 && line.startsWith('"') && line.endsWith('"')) split(line.substring(1, line.length - 1))?.let { return it }
            return listOf(line)
        }

        /** Splits one line; null if its quoting is broken. */
        private fun split(line: String): List<String>? {
            val out = ArrayList<String>()
            val cell = StringBuilder()
            var i = 0
            var quoted = false
            var atStart = true
            while (i < line.length) {
                val c = line[i]
                when {
                    quoted && c == '"' && i + 1 < line.length && line[i + 1] == '"' -> { cell.append('"'); i++ }
                    quoted && c == '"' -> {
                        quoted = false
                        if (i + 1 < line.length && line[i + 1] != ',') return null
                    }
                    quoted -> cell.append(c)
                    c == '"' && atStart -> quoted = true
                    c == ',' -> { out += cell.toString(); cell.setLength(0); atStart = true; i++; continue }
                    else -> cell.append(c)
                }
                atStart = false
                i++
            }
            if (quoted) return null
            out += cell.toString()
            return out
        }
    }
}
