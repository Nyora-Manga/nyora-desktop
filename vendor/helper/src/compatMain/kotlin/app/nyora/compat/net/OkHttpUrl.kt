package app.nyora.compat.net

/**
 * The URL and form encoding OkHttp 5 applies before a request leaves the engine, ported from
 * okhttp3.HttpUrl.Builder.parse and okhttp3.internal.url: the GraalVM iOS build passed every request
 * through OkHttp's Request.Builder, so the Swift transport always received OkHttp's canonical URL.
 * Hosts are lower-cased ASCII; IDN (non-ASCII) host names are passed through rather than punycoded.
 */
object OkHttpUrlCompat {
    private const val USERNAME_ENCODE_SET = " \"':;<=>@[]^`{}|/\\?#"
    private const val PASSWORD_ENCODE_SET = " \"':;<=>@[]^`{}|/\\?#"
    private const val PATH_SEGMENT_ENCODE_SET = " \"<>^`{}|/\\?#"
    private const val QUERY_ENCODE_SET = " \"'<>#"
    const val FORM_ENCODE_SET = " !\"#$&'()+,/:;<=>?@[\\]^`{|}~"
    private const val FRAGMENT_ENCODE_SET = ""
    private const val HEX = "0123456789ABCDEF"

    /** One parsed URL, in OkHttp's canonical (encoded) form. */
    class Parsed internal constructor(
        val scheme: String,
        val username: String,
        val password: String,
        val host: String,
        val port: Int,
        val pathSegments: List<String>,
        val query: String?,
        val fragment: String?,
    ) {
        /** HttpUrl.resolve(link): null when the link is not a valid http(s) URL. */
        fun resolve(link: String): Parsed? = try { parse(this, link) } catch (_: IllegalArgumentException) { null }

        override fun toString(): String = buildString {
            append(scheme).append("://")
            if (username.isNotEmpty() || password.isNotEmpty()) {
                append(username)
                if (password.isNotEmpty()) append(':').append(password)
                append('@')
            }
            if (host.indexOf(':') != -1) append('[').append(host).append(']') else append(host)
            if (port != defaultPort(scheme)) append(':').append(port)
            for (segment in pathSegments) append('/').append(segment)
            if (query != null) append('?').append(query)
            if (fragment != null) append('#').append(fragment)
        }
    }

    /** Request.Builder().url(input).build().url.toString(); throws IllegalArgumentException like OkHttp. */
    fun canonicalUrl(raw: String): String {
        val input = when {
            raw.startsWith("ws:", ignoreCase = true) -> "http:" + raw.substring(3)
            raw.startsWith("wss:", ignoreCase = true) -> "https:" + raw.substring(4)
            else -> raw
        }
        return parse(null, input).toString()
    }

    /** String.toHttpUrlOrNull(). */
    fun parseOrNull(input: String): Parsed? = try { parse(null, input) } catch (_: IllegalArgumentException) { null }

    /** HttpUrl.Builder.parse(base, input).build(). */
    fun parse(base: Parsed?, input: String): Parsed {
        var pos = firstNonWhitespace(input)
        val limit = lastNonWhitespace(input, pos)
        val schemeEnd = schemeDelimiterOffset(input, pos, limit)
        val scheme: String
        if (schemeEnd != -1) {
            when {
                input.startsWith("https:", pos, ignoreCase = true) -> { scheme = "https"; pos += 6 }
                input.startsWith("http:", pos, ignoreCase = true) -> { scheme = "http"; pos += 5 }
                else -> throw IllegalArgumentException("Expected URL scheme 'http' or 'https' but was '${input.substring(0, schemeEnd)}'")
            }
        } else if (base != null) {
            scheme = base.scheme
        } else {
            val truncated = if (input.length > 6) input.take(6) + "..." else input
            throw IllegalArgumentException("Expected URL scheme 'http' or 'https' but no scheme was found for $truncated")
        }

        var username = ""
        var password = ""
        var host: String
        var port: Int
        val segments = mutableListOf("")
        var query: String? = null
        val slashes = slashCount(input, pos, limit)
        if (slashes >= 2 || base == null || base.scheme != scheme) {
            var hasUsername = false
            var hasPassword = false
            pos += slashes
            while (true) {
                val delimiter = delimiterOffset(input, "@/\\?#", pos, limit)
                val c = if (delimiter != limit) input[delimiter] else null
                if (c == '@') {
                    if (!hasPassword) {
                        val colon = delimiterOffset(input, ":", pos, delimiter)
                        val canonicalUsername = canonicalize(input, pos, colon, USERNAME_ENCODE_SET, alreadyEncoded = true)
                        username = if (hasUsername) "$username%40$canonicalUsername" else canonicalUsername
                        if (colon != delimiter) {
                            hasPassword = true
                            password = canonicalize(input, colon + 1, delimiter, PASSWORD_ENCODE_SET, alreadyEncoded = true)
                        }
                        hasUsername = true
                    } else {
                        password = password + "%40" + canonicalize(input, pos, delimiter, PASSWORD_ENCODE_SET, alreadyEncoded = true)
                    }
                    pos = delimiter + 1
                    continue
                }
                val portColon = portColonOffset(input, pos, delimiter)
                host = canonicalHost(percentDecode(input, pos, portColon))
                    ?: throw IllegalArgumentException("Invalid URL host: \"${input.substring(pos, portColon)}\"")
                if (portColon + 1 < delimiter) {
                    port = parsePort(input, portColon + 1, delimiter)
                    require(port != -1) { "Invalid URL port: \"${input.substring(portColon + 1, delimiter)}\"" }
                } else {
                    port = defaultPort(scheme)
                }
                pos = delimiter
                break
            }
        } else {
            username = base.username
            password = base.password
            host = base.host
            port = base.port
            segments.clear()
            segments.addAll(base.pathSegments)
            if (pos == limit || input[pos] == '#') query = base.query
        }

        val pathEnd = delimiterOffset(input, "?#", pos, limit)
        resolvePath(input, pos, pathEnd, segments)
        pos = pathEnd

        if (pos < limit && input[pos] == '?') {
            val queryEnd = delimiterOffset(input, "#", pos, limit)
            query = canonicalize(input, pos + 1, queryEnd, QUERY_ENCODE_SET, alreadyEncoded = true, plusIsSpace = true)
            pos = queryEnd
        }
        var fragment: String? = null
        if (pos < limit && input[pos] == '#') {
            fragment = canonicalize(input, pos + 1, limit, FRAGMENT_ENCODE_SET, alreadyEncoded = true, unicodeAllowed = true)
        }
        return Parsed(scheme, username, password, host, port, segments.toList(), query, fragment)
    }

    /** FormBody.Builder().add(name, value) for each pair, joined as OkHttp writes the body. */
    fun formBody(fields: Map<String, String>): String = fields.entries.joinToString("&") { (k, v) ->
        canonicalize(k, 0, k.length, FORM_ENCODE_SET) + "=" + canonicalize(v, 0, v.length, FORM_ENCODE_SET)
    }

    fun canonicalize(
        input: String,
        pos: Int,
        limit: Int,
        encodeSet: String,
        alreadyEncoded: Boolean = false,
        strict: Boolean = false,
        plusIsSpace: Boolean = false,
        unicodeAllowed: Boolean = false,
    ): String {
        val out = StringBuilder()
        var i = pos
        while (i < limit) {
            val codePoint = codePointAt(input, i, limit)
            val charCount = if (codePoint >= 0x10000) 2 else 1
            when {
                alreadyEncoded && (codePoint == '\t'.code || codePoint == '\n'.code || codePoint == 0x0c || codePoint == '\r'.code) -> Unit
                codePoint == ' '.code && encodeSet == FORM_ENCODE_SET -> out.append('+')
                codePoint == '+'.code && plusIsSpace -> out.append(if (alreadyEncoded) "+" else "%2B")
                codePoint < 0x20 || codePoint == 0x7f || (codePoint >= 0x80 && !unicodeAllowed) ||
                    (codePoint < 0x10000 && encodeSet.indexOf(codePoint.toChar()) >= 0) ||
                    (codePoint == '%'.code && (!alreadyEncoded || strict && !isPercentEncoded(input, i, limit))) -> {
                    for (b in utf8WithReplacement(input.substring(i, i + charCount))) {
                        val v = b.toInt() and 0xff
                        out.append('%').append(HEX[v shr 4]).append(HEX[v and 0xf])
                    }
                }
                else -> out.append(input, i, i + charCount)
            }
            i += charCount
        }
        return out.toString()
    }

    private fun codePointAt(s: String, i: Int, limit: Int): Int {
        val c = s[i]
        if (c.isHighSurrogate() && i + 1 < limit && s[i + 1].isLowSurrogate()) {
            return 0x10000 + ((c.code - 0xD800) shl 10) + (s[i + 1].code - 0xDC00)
        }
        return c.code
    }

    private fun isPercentEncoded(s: String, pos: Int, limit: Int): Boolean =
        pos + 2 < limit && s[pos] == '%' && hexDigit(s[pos + 1]) != -1 && hexDigit(s[pos + 2]) != -1

    private fun hexDigit(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }

    private fun resolvePath(input: String, startPos: Int, limit: Int, segments: MutableList<String>) {
        var pos = startPos
        if (pos == limit) return
        val c = input[pos]
        if (c == '/' || c == '\\') {
            segments.clear()
            segments.add("")
            pos++
        } else {
            segments[segments.size - 1] = ""
        }
        var i = pos
        while (i < limit) {
            val segmentEnd = delimiterOffset(input, "/\\", i, limit)
            val trailingSlash = segmentEnd < limit
            push(input, i, segmentEnd, trailingSlash, segments)
            i = segmentEnd
            if (trailingSlash) i++
        }
    }

    private fun push(input: String, pos: Int, limit: Int, addTrailingSlash: Boolean, segments: MutableList<String>) {
        val segment = canonicalize(input, pos, limit, PATH_SEGMENT_ENCODE_SET, alreadyEncoded = true)
        if (segment == "." || segment.equals("%2e", ignoreCase = true)) return
        if (segment == ".." || segment.equals("%2e.", ignoreCase = true) || segment.equals(".%2e", ignoreCase = true) ||
            segment.equals("%2e%2e", ignoreCase = true)
        ) {
            val removed = segments.removeAt(segments.size - 1)
            if (removed.isEmpty() && segments.isNotEmpty()) segments[segments.size - 1] = "" else segments.add("")
            return
        }
        if (segments[segments.size - 1].isEmpty()) segments[segments.size - 1] = segment else segments.add(segment)
        if (addTrailingSlash) segments.add("")
    }

    private fun canonicalHost(host: String): String? {
        if (host.contains(':')) {
            val inner = if (host.startsWith("[") && host.endsWith("]")) host.substring(1, host.length - 1) else host
            return inner.lowercase()
        }
        val lowered = buildString(host.length) { for (c in host) append(if (c in 'A'..'Z') c + 32 else c) }
        if (lowered.isEmpty()) return null
        if (lowered.all { it.code < 0x80 }) {
            if (lowered.any { it <= '\u001f' || it >= '\u007f' || " #%/:?@[\\]".indexOf(it) != -1 }) return null
            if (invalidLabelLengths(lowered)) return null
        }
        return lowered
    }

    private fun invalidLabelLengths(s: String): Boolean {
        if (s.length !in 1..253) return true
        var start = 0
        while (true) {
            val dot = s.indexOf('.', start)
            val length = if (dot == -1) s.length - start else dot - start
            if (length !in 1..63) return true
            if (dot == -1 || dot == s.length - 1) break
            start = dot + 1
        }
        return false
    }

    /** HttpUrl's decoded username/password: percent-decoding, '+' kept. */
    fun percentDecodeComponent(s: String): String = percentDecode(s, 0, s.length)

    private fun percentDecode(s: String, pos: Int, limit: Int): String {
        val bytes = ArrayList<Byte>()
        var i = pos
        while (i < limit) {
            val c = s[i]
            if (c == '%' && i + 2 < limit) {
                val d1 = hexDigit(s[i + 1])
                val d2 = hexDigit(s[i + 2])
                if (d1 != -1 && d2 != -1) {
                    bytes.add(((d1 shl 4) + d2).toByte())
                    i += 3
                    continue
                }
            }
            val cp = codePointAt(s, i, limit)
            val n = if (cp >= 0x10000) 2 else 1
            utf8WithReplacement(s.substring(i, i + n)).forEach { bytes.add(it) }
            i += n
        }
        return bytes.toByteArray().decodeToString()
    }

    private fun parsePort(input: String, pos: Int, limit: Int): Int {
        val s = canonicalize(input, pos, limit, "")
        val i = s.toIntOrNull() ?: return -1
        return if (i in 1..65535) i else -1
    }

    private fun defaultPort(scheme: String): Int = if (scheme == "https") 443 else 80

    private fun isWhitespace(c: Char) = c == '\t' || c == '\n' || c == '\u000c' || c == '\r' || c == ' '

    private fun firstNonWhitespace(s: String): Int {
        for (i in s.indices) if (!isWhitespace(s[i])) return i
        return s.length
    }

    private fun lastNonWhitespace(s: String, start: Int): Int {
        for (i in s.length - 1 downTo start) if (!isWhitespace(s[i])) return i + 1
        return start
    }

    private fun schemeDelimiterOffset(input: String, pos: Int, limit: Int): Int {
        if (limit - pos < 2) return -1
        val c0 = input[pos]
        if ((c0 < 'a' || c0 > 'z') && (c0 < 'A' || c0 > 'Z')) return -1
        for (i in pos + 1 until limit) {
            when (input[i]) {
                in 'a'..'z', in 'A'..'Z', in '0'..'9', '+', '-', '.' -> continue
                ':' -> return i
                else -> return -1
            }
        }
        return -1
    }

    private fun slashCount(s: String, pos: Int, limit: Int): Int {
        var n = 0
        for (i in pos until limit) {
            val c = s[i]
            if (c == '\\' || c == '/') n++ else break
        }
        return n
    }

    private fun portColonOffset(input: String, pos: Int, limit: Int): Int {
        var i = pos
        while (i < limit) {
            when (input[i]) {
                '[' -> {
                    while (++i < limit) if (input[i] == ']') break
                }
                ':' -> return i
            }
            i++
        }
        return limit
    }

    private fun delimiterOffset(s: String, delimiters: String, start: Int, end: Int): Int {
        for (i in start until end) if (delimiters.indexOf(s[i]) >= 0) return i
        return end
    }
}
