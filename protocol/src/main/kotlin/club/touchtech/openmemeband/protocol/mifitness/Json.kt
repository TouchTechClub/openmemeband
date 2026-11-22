package club.touchtech.openmemeband.protocol.mifitness

/**
 * A minimal JSON reader for the export's single-line `Value` objects. Objects become maps, arrays
 * lists, numbers Double, plus String, Boolean and null. Throws [IllegalArgumentException] on bad input.
 */
public object Json {
    public fun parse(text: String): Any? {
        val p = Parser(text)
        val v = p.value()
        p.space()
        require(p.i == text.length) { "trailing characters" }
        return v
    }

    /** Parses an object, or returns null if [text] is not a JSON object. */
    @Suppress("UNCHECKED_CAST")
    public fun obj(text: String): Map<String, Any?>? = runCatching { parse(text) }.getOrNull() as? Map<String, Any?>

    private class Parser(val s: String) {
        var i = 0

        fun space() {
            while (i < s.length && s[i].isWhitespace()) i++
        }

        fun value(): Any? {
            space()
            require(i < s.length) { "unexpected end" }
            return when (val c = s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> word("true", true)
                'f' -> word("false", false)
                'n' -> word("null", null)
                else -> if (c == '-' || c.isDigit()) num() else throw IllegalArgumentException("unexpected '$c'")
            }
        }

        fun word(w: String, v: Any?): Any? {
            require(s.startsWith(w, i)) { "bad literal" }
            i += w.length
            return v
        }

        fun num(): Double {
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++
            return s.substring(start, i).toDouble()
        }

        fun str(): String {
            i++ // opening quote
            val b = StringBuilder()
            while (true) {
                require(i < s.length) { "unterminated string" }
                val c = s[i++]
                when (c) {
                    '"' -> return b.toString()
                    '\\' -> {
                        require(i < s.length) { "bad escape" }
                        when (val e = s[i++]) {
                            'n' -> b.append('\n')
                            't' -> b.append('\t')
                            'r' -> b.append('\r')
                            'b' -> b.append('\b')
                            'f' -> b.append('\u000C')
                            'u' -> {
                                require(i + 4 <= s.length) { "bad escape" }
                                b.append(s.substring(i, i + 4).toInt(16).toChar())
                                i += 4
                            }
                            else -> b.append(e)
                        }
                    }
                    else -> b.append(c)
                }
            }
        }

        fun obj(): Map<String, Any?> {
            i++
            val m = LinkedHashMap<String, Any?>()
            space()
            if (i < s.length && s[i] == '}') { i++; return m }
            while (true) {
                space()
                require(i < s.length && s[i] == '"') { "expected a key" }
                val k = str()
                space()
                require(i < s.length && s[i] == ':') { "expected ':'" }
                i++
                m[k] = value()
                space()
                require(i < s.length) { "unterminated object" }
                when (s[i++]) {
                    ',' -> continue
                    '}' -> return m
                    else -> throw IllegalArgumentException("expected ',' or '}'")
                }
            }
        }

        fun arr(): List<Any?> {
            i++
            val l = ArrayList<Any?>()
            space()
            if (i < s.length && s[i] == ']') { i++; return l }
            while (true) {
                l += value()
                space()
                require(i < s.length) { "unterminated array" }
                when (s[i++]) {
                    ',' -> continue
                    ']' -> return l
                    else -> throw IllegalArgumentException("expected ',' or ']'")
                }
            }
        }
    }
}
