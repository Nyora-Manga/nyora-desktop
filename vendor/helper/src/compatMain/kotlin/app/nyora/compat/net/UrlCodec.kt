package app.nyora.compat.net

/** java.net.URLEncoder.encode(s, "UTF-8"): HTML form encoding, '+' for space, upper-case hex. */
object FormUrlEncoding {
    private const val HEX = "0123456789ABCDEF"

    fun encode(s: String): String {
        var needs = false
        for (c in s) if (!isSafe(c)) { needs = true; break }
        if (!needs) return s
        val out = StringBuilder(s.length + 16)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                isSafe(c) -> { out.append(c); i++ }
                c == ' ' -> { out.append('+'); i++ }
                else -> {
                    // A run of unsafe characters is converted to bytes in one go, as Java does; a lone
                    // surrogate becomes '?' (the UTF-8 encoder's replacement), which is then escaped.
                    val start = i
                    while (i < s.length && !isSafe(s[i]) && s[i] != ' ') i++
                    for (b in utf8WithReplacement(s.substring(start, i))) {
                        val v = b.toInt() and 0xff
                        out.append('%').append(HEX[v shr 4]).append(HEX[v and 0xf])
                    }
                }
            }
        }
        return out.toString()
    }

    /** java.net.URLDecoder.decode(s, "UTF-8"). Throws IllegalArgumentException on a broken escape. */
    fun decode(s: String): String {
        var needToChange = false
        val out = StringBuilder(s.length)
        var i = 0
        val numChars = s.length
        while (i < numChars) {
            val c = s[i]
            when (c) {
                '+' -> { out.append(' '); i++; needToChange = true }
                '%' -> {
                    val bytes = ArrayList<Byte>()
                    var cur = c
                    while (i + 2 < numChars && cur == '%') {
                        val v = s.substring(i + 1, i + 3).toIntOrNull(16)
                            ?: throw IllegalArgumentException("URLDecoder: Illegal hex characters in escape (%) pattern - Error at index 0 in: \"${s.substring(i + 1, i + 3)}\"")
                        if (v < 0) throw IllegalArgumentException("URLDecoder: Illegal hex characters in escape (%) pattern - negative value")
                        bytes.add(v.toByte())
                        i += 3
                        if (i < numChars) cur = s[i]
                    }
                    if (i < numChars && cur == '%') throw IllegalArgumentException("URLDecoder: Incomplete trailing escape (%) pattern")
                    out.append(bytes.toByteArray().decodeToString())
                    needToChange = true
                }
                else -> { out.append(c); i++ }
            }
        }
        return if (needToChange) out.toString() else s
    }

    private fun isSafe(c: Char): Boolean =
        c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '.' || c == '-' || c == '*' || c == '_'
}

/** String.getBytes(UTF_8): unpaired surrogates become '?'. */
fun utf8WithReplacement(s: String): ByteArray {
    val sb = StringBuilder(s.length)
    var i = 0
    while (i < s.length) {
        val c = s[i]
        if (c.isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate()) {
            sb.append(c).append(s[i + 1]); i += 2
        } else if (c.isSurrogate()) {
            sb.append('?'); i++
        } else {
            sb.append(c); i++
        }
    }
    return sb.toString().encodeToByteArray()
}
