package app.nyora.compat.net

class UriSyntaxCompatException(val input: String, val reason: String, val index: Int = -1) :
    Exception("$reason at index $index: $input")

/**
 * java.net.URI for the operations the engines use: parse (with Java's character checks and its
 * server-or-registry authority rule, so `host` is null for names Java rejects, e.g. with '_'),
 * the raw and decoded components, and RFC 2396 resolution as java.net.URI.resolve does it.
 */
class JavaUri private constructor(
    val scheme: String?,
    val rawAuthority: String?,
    val rawUserInfo: String?,
    val host: String?,
    val port: Int,
    val rawPath: String?,
    val rawQuery: String?,
    val rawFragment: String?,
    private val rawSchemeSpecificPart: String?,
    private val string: String?,
) {
    val isOpaque: Boolean get() = rawPath == null
    val isAbsolute: Boolean get() = scheme != null
    val authority: String? get() = rawAuthority?.let(::percentDecode)
    val userInfo: String? get() = rawUserInfo?.let(::percentDecode)
    val path: String? get() = rawPath?.let(::percentDecode)
    val query: String? get() = rawQuery?.let(::percentDecode)
    val fragment: String? get() = rawFragment?.let(::percentDecode)

    fun resolve(str: String): JavaUri = resolve(parse(str))

    fun resolve(child: JavaUri): JavaUri {
        val base = this
        if (child.isOpaque || base.isOpaque) return child
        if (child.scheme == null && child.rawAuthority == null && child.rawPath!!.isEmpty() &&
            child.rawFragment != null && child.rawQuery == null
        ) {
            if (base.rawFragment != null && child.rawFragment == base.rawFragment) return base
            return JavaUri(base.scheme, base.rawAuthority, base.rawUserInfo, base.host, base.port, base.rawPath, base.rawQuery, child.rawFragment, null, null)
        }
        if (child.scheme != null) return child
        return if (child.rawAuthority == null) {
            val cp = child.rawPath!!
            val path = if (cp.isNotEmpty() && cp[0] == '/') cp else resolvePath(base.rawPath!!, cp, base.isAbsolute)
            JavaUri(base.scheme, base.rawAuthority, base.rawUserInfo, base.host, base.port, path, child.rawQuery, child.rawFragment, null, null)
        } else {
            JavaUri(base.scheme, child.rawAuthority, child.rawUserInfo, child.host, child.port, child.rawPath, child.rawQuery, child.rawFragment, null, null)
        }
    }

    override fun toString(): String = string ?: buildString {
        if (scheme != null) append(scheme).append(':')
        if (isOpaque) {
            append(rawSchemeSpecificPart)
        } else {
            if (host != null) {
                append("//")
                if (rawUserInfo != null) append(rawUserInfo).append('@')
                val brackets = host.indexOf(':') >= 0 && !host.startsWith("[") && !host.endsWith("]")
                if (brackets) append('[')
                append(host)
                if (brackets) append(']')
                if (port != -1) append(':').append(port)
            } else if (rawAuthority != null) {
                append("//").append(rawAuthority)
            }
            if (rawPath != null) append(rawPath)
            if (rawQuery != null) append('?').append(rawQuery)
        }
        if (rawFragment != null) append('#').append(rawFragment)
    }

    override fun equals(other: Any?): Boolean = other is JavaUri && other.toString() == toString()
    override fun hashCode(): Int = toString().hashCode()

    companion object {
        fun parse(input: String): JavaUri {
            var p = 0
            val n = input.length
            val fragIndex = input.indexOf('#')
            val end = if (fragIndex >= 0) fragIndex else n
            var scheme: String? = null
            val colon = scanUntil(input, 0, end, "/?#:")
            if (colon < end && input[colon] == ':') {
                if (colon == 0) throw UriSyntaxCompatException(input, "Expected scheme name", 0)
                checkScheme(input, colon)
                scheme = input.substring(0, colon)
                p = colon + 1
                if (p == end && fragIndex < 0) throw UriSyntaxCompatException(input, "Expected scheme-specific part", p)
            }
            val fragment = if (fragIndex >= 0) input.substring(fragIndex + 1).also { checkChars(input, fragIndex + 1, n, QUERY_EXTRA) } else null
            if (scheme != null && (p >= end || input[p] != '/')) {
                // opaque: mailto:x, urn:..., javascript:...
                checkChars(input, p, end, QUERY_EXTRA)
                return JavaUri(scheme, null, null, null, -1, null, null, fragment, input.substring(p, end), input)
            }
            var authority: String? = null
            var userInfo: String? = null
            var host: String? = null
            var port = -1
            if (input.startsWith("//", p) ) {
                val authStart = p + 2
                val authEnd = scanUntil(input, authStart, end, "/?#")
                if (authEnd > authStart) {
                    authority = input.substring(authStart, authEnd)
                    val server = parseServer(authority)
                    if (server != null) {
                        userInfo = server.first; host = server.second; port = server.third
                    } else {
                        checkChars(input, authStart, authEnd, REG_NAME_EXTRA)
                    }
                } else if (authEnd >= end) {
                    throw UriSyntaxCompatException(input, "Expected authority", authEnd)
                }
                p = authEnd
            }
            val queryIndex = input.indexOf('?', p).let { if (it in 0 until end) it else -1 }
            val pathEnd = if (queryIndex >= 0) queryIndex else end
            checkChars(input, p, pathEnd, PATH_EXTRA)
            val path = input.substring(p, pathEnd)
            val query = if (queryIndex >= 0) input.substring(queryIndex + 1, end).also { checkChars(input, queryIndex + 1, end, QUERY_EXTRA) } else null
            return JavaUri(scheme, authority, userInfo, host, port, path, query, fragment, null, input)
        }

        private const val UNRESERVED_MARK = "-_.!~*'()"
        private const val PATH_EXTRA = "$UNRESERVED_MARK;/:@&=+$,"
        private const val QUERY_EXTRA = "$UNRESERVED_MARK;/?:@&=+$,[]"
        private const val REG_NAME_EXTRA = "$UNRESERVED_MARK$,;:@&=+"

        private fun scanUntil(s: String, start: Int, end: Int, stops: String): Int {
            var i = start
            while (i < end && stops.indexOf(s[i]) < 0) i++
            return i
        }

        private fun checkScheme(s: String, end: Int) {
            if (!s[0].isAsciiLetter()) throw UriSyntaxCompatException(s, "Illegal character in scheme name", 0)
            for (i in 1 until end) {
                val c = s[i]
                if (!(c.isAsciiLetter() || c in '0'..'9' || c == '+' || c == '-' || c == '.')) {
                    throw UriSyntaxCompatException(s, "Illegal character in scheme name", i)
                }
            }
        }

        private fun checkChars(s: String, start: Int, end: Int, extra: String) {
            var i = start
            while (i < end) {
                val c = s[i]
                when {
                    c.isAsciiLetter() || c in '0'..'9' || extra.indexOf(c) >= 0 -> i++
                    c == '%' -> {
                        if (i + 2 < end && isHex(s[i + 1]) && isHex(s[i + 2])) i += 3
                        else throw UriSyntaxCompatException(s, "Malformed escape pair", i)
                    }
                    c.code > 0x7f && !c.isWhitespace() && !c.isISOControl() && c.category != CharCategory.SPACE_SEPARATOR -> i++
                    else -> throw UriSyntaxCompatException(s, "Illegal character", i)
                }
            }
        }

        /** userinfo@host:port when Java accepts it as a server authority, else null (registry). */
        private fun parseServer(auth: String): Triple<String?, String?, Int>? {
            var rest = auth
            var userInfo: String? = null
            val at = rest.lastIndexOf('@')
            if (at >= 0) {
                userInfo = rest.substring(0, at)
                if (!userInfo.all { it.isAsciiLetter() || it in '0'..'9' || "$UNRESERVED_MARK;:&=+$,%".indexOf(it) >= 0 }) return null
                rest = rest.substring(at + 1)
            }
            val host: String
            var port = -1
            if (rest.startsWith("[")) {
                val close = rest.indexOf(']')
                if (close < 0) return null
                host = rest.substring(0, close + 1)
                val after = rest.substring(close + 1)
                if (after.isNotEmpty()) {
                    if (!after.startsWith(":")) return null
                    val digits = after.substring(1)
                    if (digits.isNotEmpty()) port = digits.toIntOrNull()?.takeIf { digits.all { it in '0'..'9' } } ?: return null
                }
                return Triple(userInfo, host, port)
            }
            val colon = rest.lastIndexOf(':')
            if (colon >= 0) {
                val digits = rest.substring(colon + 1)
                if (digits.isNotEmpty()) {
                    if (!digits.all { it in '0'..'9' }) return null
                    port = digits.toIntOrNull() ?: return null
                }
                host = rest.substring(0, colon)
            } else {
                host = rest
            }
            if (host.isEmpty()) return null
            if (!isIpv4(host) && !isHostname(host)) return null
            return Triple(userInfo, host, port)
        }

        private fun isIpv4(h: String): Boolean {
            val parts = h.split('.')
            return parts.size == 4 && parts.all { part -> part.isNotEmpty() && part.length <= 3 && part.all { it in '0'..'9' } && part.toInt() <= 255 }
        }

        private fun isHostname(h: String): Boolean {
            val labels = h.removeSuffix(".").split('.')
            if (labels.isEmpty()) return false
            for (label in labels) {
                if (label.isEmpty()) return false
                if (!label.all { it.isAsciiLetter() || it in '0'..'9' || it == '-' }) return false
                if (label.first() == '-' || label.last() == '-') return false
            }
            return labels.last().first().isAsciiLetter()
        }

        private fun isHex(c: Char) = c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'

        private fun Char.isAsciiLetter() = this in 'a'..'z' || this in 'A'..'Z'

        private fun resolvePath(base: String, child: String, absolute: Boolean): String {
            val i = base.lastIndexOf('/')
            val path = if (child.isEmpty()) {
                if (i >= 0) base.substring(0, i + 1) else ""
            } else if (i >= 0 || !absolute) {
                base.substring(0, i + 1) + child
            } else {
                "/$child"
            }
            return normalize(path)
        }

        /** java.net.URI.normalize(String) for a hierarchical path. */
        internal fun normalize(path: String): String {
            if (path.isEmpty()) return path
            val absolute = path.startsWith('/')
            val trailingSlash = path.endsWith('/') && path.length > 1
            if (!needsNormalization(path)) return path
            val segments = path.split('/').filter { it.isNotEmpty() }
            val out = ArrayList<String>()
            var lastWasDot = false
            for ((index, seg) in segments.withIndex()) {
                val last = index == segments.lastIndex
                when (seg) {
                    "." -> { lastWasDot = last }
                    ".." -> {
                        if (out.isNotEmpty() && out.last() != "..") out.removeAt(out.lastIndex) else out.add("..")
                        lastWasDot = last
                    }
                    else -> { out.add(seg); lastWasDot = false }
                }
            }
            // An absolute path keeps leading ".." segments (Java leaves "/../a" as is).
            val sb = StringBuilder()
            if (absolute) sb.append('/')
            sb.append(out.joinToString("/"))
            if ((trailingSlash || lastWasDot) && out.isNotEmpty()) sb.append('/')
            var result = sb.toString()
            if (!absolute && out.isNotEmpty() && out.first().contains(':')) result = "./$result"
            return result
        }

        private fun needsNormalization(path: String): Boolean {
            if (path.startsWith("//")) return true
            if (path.contains("//")) return true
            val segs = path.split('/')
            return segs.any { it == "." || it == ".." }
        }

        fun percentDecode(s: String): String {
            if (s.indexOf('%') < 0) return s
            val bytes = ArrayList<Byte>()
            val sb = StringBuilder()
            var i = 0
            fun flush() { if (bytes.isNotEmpty()) { sb.append(bytes.toByteArray().decodeToString()); bytes.clear() } }
            while (i < s.length) {
                val c = s[i]
                if (c == '%' && i + 3 <= s.length) {
                    val v = s.substring(i + 1, i + 3).toIntOrNull(16)
                    if (v != null) { bytes.add(v.toByte()); i += 3; continue }
                }
                flush()
                sb.append(c)
                i++
            }
            flush()
            return sb.toString()
        }
    }
}
