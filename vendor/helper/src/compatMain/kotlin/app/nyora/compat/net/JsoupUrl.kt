package app.nyora.compat.net

/**
 * Jsoup 1.21's absolute-URL resolution (StringUtil.resolve, behind Node.absUrl and `attr("abs:…")`),
 * ported with the java.net.URL parsing it relies on (JDK 17 URL(URL, String), URLStreamHandler.parseURL
 * and the host checks). Ksoup resolves with a simpler routine that, among other things, keeps
 * surrounding whitespace on absolute URLs and keeps scheme-relative links that contain a colon
 * unresolved; the iOS engines route absUrl through this instead so they see the URLs Jsoup gives.
 */
object JsoupUrl {
    private class MalformedUrl(message: String) : Exception(message)

    private class Url(
        val protocol: String,
        val host: String?,
        val port: Int,
        val authority: String?,
        val userInfo: String?,
        val path: String?,
        val query: String?,
        val ref: String?,
    ) {
        val file: String get() = (path ?: "") + (if (query != null) "?$query" else "")

        fun toExternalForm(): String = buildString {
            append(protocol).append(':')
            if (!authority.isNullOrEmpty()) append("//").append(authority)
            if (path != null) append(path)
            if (query != null) append('?').append(query)
            if (ref != null) append('#').append(ref)
        }
    }

    /** StringUtil.resolve(baseUrl, relUrl). */
    fun resolve(baseUrl: String, relUrl: String): String {
        val base0 = stripControlChars(baseUrl)
        val rel = stripControlChars(relUrl)
        return try {
            val base = try {
                parse(null, base0)
            } catch (_: MalformedUrl) {
                return parse(null, rel).toExternalForm()
            }
            resolve(base, rel).toExternalForm()
        } catch (_: MalformedUrl) {
            if (VALID_URI_SCHEME.containsMatchIn(rel)) rel else ""
        }
    }

    private fun resolve(base: Url, relUrl0: String): Url {
        var relUrl = stripControlChars(relUrl0)
        if (relUrl.startsWith("?")) relUrl = (base.path ?: "") + relUrl
        val url = parse(base, relUrl)
        var fixedFile = EXTRA_DOT_SEGMENTS.replaceFirst(url.file, "/")
        if (url.ref != null) fixedFile = fixedFile + "#" + url.ref
        return fromParts(url.protocol, url.host, url.port, fixedFile)
    }

    private val VALID_URI_SCHEME = Regex("^[a-zA-Z][a-zA-Z0-9+-.]*:")
    private val CONTROL_CHARS = Regex("[\\x00-\\x1f]*")
    private val EXTRA_DOT_SEGMENTS = Regex("^/(?:\\.\\.?/)+")

    private fun stripControlChars(input: String): String = input.replace(CONTROL_CHARS, "")

    /** The protocols the JDK has stream handlers for; others are "unknown protocol". */
    private val HIERARCHICAL = setOf("http", "https", "ftp", "file")
    private val OPAQUE = setOf("mailto")

    private fun isValidProtocol(p: String): Boolean {
        if (p.isEmpty() || !p[0].isAsciiLetter()) return false
        return p.all { it.isAsciiLetter() || it in '0'..'9' || it == '.' || it == '+' || it == '-' }
    }

    private fun Char.isAsciiLetter() = this in 'a'..'z' || this in 'A'..'Z'

    /** new URL(protocol, host, port, file). */
    private fun fromParts(protocol0: String, host0: String?, port: Int, file0: String): Url {
        val protocol = protocol0.lowercase()
        var host = host0
        var authority: String? = null
        if (host != null) {
            if (host.indexOf(':') >= 0 && !host.startsWith("[")) host = "[$host]"
            if (port < -1) throw MalformedUrl("Invalid port number :$port")
            authority = if (port == -1) host else "$host:$port"
        }
        val index = file0.indexOf('#')
        val ref = if (index < 0) null else file0.substring(index + 1)
        val file = if (index < 0) file0 else file0.substring(0, index)
        val q = file.lastIndexOf('?')
        val query = if (q != -1) file.substring(q + 1) else null
        val path = if (q != -1) file.substring(0, q) else file
        if (protocol !in HIERARCHICAL && protocol !in OPAQUE) throw MalformedUrl("unknown protocol: $protocol")
        if (host != null) checkHostString(host)
        return Url(protocol, host, port, authority, null, path, query, ref)
    }

    /** new URL(context, spec). */
    private fun parse(context: Url?, spec: String): Url {
        var limit = spec.length
        var start = 0
        while (limit > 0 && spec[limit - 1] <= ' ') limit--
        while (start < limit && spec[start] <= ' ') start++
        if (spec.regionMatches(start, "url:", 0, 4, ignoreCase = true)) start += 4
        val aRef = start < spec.length && spec[start] == '#'
        var newProtocol: String? = null
        if (!aRef) {
            var i = start
            while (i < limit && spec[i] != '/') {
                if (spec[i] == ':') {
                    val s = spec.substring(start, i).lowercase()
                    if (isValidProtocol(s)) {
                        newProtocol = s
                        start = i + 1
                    }
                    break
                }
                i++
            }
        }
        var protocol = newProtocol
        var authority: String? = null
        var userInfo: String? = null
        var host: String? = null
        var port = -1
        var path: String? = null
        var query: String? = null
        var ref: String? = null
        var isRelative = false
        if (context != null && (newProtocol == null || newProtocol.equals(context.protocol, ignoreCase = true))) {
            if (context.path != null && context.path.startsWith("/")) newProtocol = null
            if (newProtocol == null) {
                protocol = context.protocol
                authority = context.authority
                userInfo = context.userInfo
                host = context.host
                port = context.port
                path = context.path
                isRelative = true
            }
        }
        if (protocol == null) throw MalformedUrl("no protocol: $spec")
        if (protocol !in HIERARCHICAL && protocol !in OPAQUE) throw MalformedUrl("unknown protocol: $protocol")

        val hash = spec.indexOf('#', start)
        if (hash >= 0) {
            ref = spec.substring(hash + 1, limit.coerceAtLeast(hash + 1))
            limit = hash
        }
        if (isRelative && start == limit) {
            query = context!!.query
            if (ref == null) ref = context.ref
        }
        if (protocol in OPAQUE) {
            // sun.net.www.protocol.mailto.Handler: the whole remainder is the file, no host.
            val file = if (start < limit) spec.substring(start, limit) else ""
            val q = file.lastIndexOf('?')
            return Url(protocol, "", port, "", null, if (q >= 0) file.substring(0, q) else file, if (q >= 0) file.substring(q + 1) else null, ref)
        }
        return try {
            parseUrl(protocol, authority, userInfo, host, port, path, query, ref, spec, start, limit)
        } catch (e: MalformedUrl) {
            throw e
        } catch (e: Exception) {
            throw MalformedUrl(e.message ?: e.toString())
        }
    }

    /** URLStreamHandler.parseURL. */
    private fun parseUrl(
        protocol: String,
        authority0: String?,
        userInfo0: String?,
        host0: String?,
        port0: Int,
        path0: String?,
        query0: String?,
        ref: String?,
        spec0: String,
        start0: Int,
        limit0: Int,
    ): Url {
        var authority = authority0
        var userInfo = userInfo0
        var host = host0
        var port = port0
        var path = path0
        var query = query0
        var spec = spec0
        var start = start0
        var limit = limit0
        var isRelPath = false
        var queryOnly = false

        if (start < limit) {
            val queryStart = spec.indexOf('?')
            queryOnly = queryStart == start
            if (queryStart != -1 && queryStart < limit) {
                query = spec.substring(queryStart + 1, limit)
                if (limit > queryStart) limit = queryStart
                spec = spec.substring(0, queryStart)
            }
        }

        var i = 0
        val isUNCName = start <= limit - 4 && spec[start] == '/' && spec[start + 1] == '/' && spec[start + 2] == '/' && spec[start + 3] == '/'
        if (!isUNCName && start <= limit - 2 && spec[start] == '/' && spec[start + 1] == '/') {
            start += 2
            i = spec.indexOf('/', start)
            if (i < 0 || i > limit) {
                i = spec.indexOf('?', start)
                if (i < 0 || i > limit) i = limit
            }
            authority = spec.substring(start, i)
            host = authority
            var ind = authority.indexOf('@')
            if (ind != -1) {
                if (ind != authority.lastIndexOf('@')) {
                    userInfo = null
                    host = null
                } else {
                    userInfo = authority.substring(0, ind)
                    host = authority.substring(ind + 1)
                }
            } else {
                userInfo = null
            }
            if (host != null) {
                if (host.isNotEmpty() && host[0] == '[') {
                    ind = host.indexOf(']')
                    if (ind > 2) {
                        val nhost = host
                        host = nhost.substring(0, ind + 1)
                        if (!isIpv6Literal(host.substring(1, ind))) throw IllegalArgumentException("Invalid host: $host")
                        port = -1
                        if (nhost.length > ind + 1) {
                            if (nhost[ind + 1] == ':') {
                                ++ind
                                if (nhost.length > ind + 1) port = parseJavaInt(nhost.substring(ind + 1))
                            } else {
                                throw IllegalArgumentException("Invalid authority field: $authority")
                            }
                        }
                    } else {
                        throw IllegalArgumentException("Invalid authority field: $authority")
                    }
                } else {
                    ind = host.indexOf(':')
                    port = -1
                    if (ind >= 0) {
                        if (host.length > ind + 1) port = parseJavaInt(host.substring(ind + 1))
                        host = host.substring(0, ind)
                    }
                }
            } else {
                host = ""
            }
            if (port < -1) throw IllegalArgumentException("Invalid port number :$port")
            start = i
            if (authority.isNotEmpty()) path = ""
        }
        if (host == null) host = ""

        if (start < limit) {
            if (spec[start] == '/') {
                path = spec.substring(start, limit)
            } else if (!path.isNullOrEmpty()) {
                isRelPath = true
                val ind = path.lastIndexOf('/')
                val separator = if (ind == -1 && authority != null) "/" else ""
                path = path.substring(0, ind + 1) + separator + spec.substring(start, limit)
            } else {
                path = spec.substring(start, limit)
                path = if (authority != null) "/$path" else path
            }
        } else if (queryOnly && path != null) {
            var ind = path.lastIndexOf('/')
            if (ind < 0) ind = 0
            path = path.substring(0, ind) + "/"
        }
        if (path == null) path = ""

        if (isRelPath) {
            while (true) {
                i = path!!.indexOf("/./")
                if (i < 0) break
                path = path.substring(0, i) + path.substring(i + 2)
            }
            i = 0
            while (true) {
                i = path!!.indexOf("/../", i)
                if (i < 0) break
                if (i > 0) {
                    limit = path.lastIndexOf('/', i - 1)
                    if (limit >= 0 && path.indexOf("/../", limit) != 0) {
                        path = path.substring(0, limit) + path.substring(i + 3)
                        i = 0
                        continue
                    }
                }
                i += 3
            }
            while (path!!.endsWith("/..")) {
                i = path.indexOf("/..")
                limit = path.lastIndexOf('/', i - 1)
                if (limit >= 0) path = path.substring(0, limit + 1) else break
            }
            if (path.startsWith("./") && path.length > 2) path = path.substring(2)
            if (path.endsWith("/.")) path = path.substring(0, path.length - 1)
        }

        checkHostString(host)
        return Url(protocol, host, port, authority, userInfo, path, query, ref)
    }

    /** Integer.parseInt(s, 10): optional sign, ASCII or Unicode digits, int range. */
    private fun parseJavaInt(s: String): Int {
        if (s.isEmpty()) throw NumberFormatException("For input string: \"$s\"")
        var i = 0
        var negative = false
        if (s[0] == '-' || s[0] == '+') {
            negative = s[0] == '-'
            i = 1
            if (s.length == 1) throw NumberFormatException("For input string: \"$s\"")
        }
        var result = 0L
        while (i < s.length) {
            val d = s[i].digitToIntOrNull() ?: throw NumberFormatException("For input string: \"$s\"")
            result = result * 10 + d
            if (result > Int.MAX_VALUE.toLong() + 1) throw NumberFormatException("For input string: \"$s\"")
            i++
        }
        val v = if (negative) -result else result
        if (v !in Int.MIN_VALUE..Int.MAX_VALUE) throw NumberFormatException("For input string: \"$s\"")
        return v.toInt()
    }

    private val HOST_OTHERS = charArrayOf(
        8263.toChar(), 8264.toChar(), 8265.toChar(), 8448.toChar(), 8449.toChar(), 8453.toChar(), 8454.toChar(), 10868.toChar(),
        65109.toChar(), 65110.toChar(), 65119.toChar(), 65131.toChar(), 65283.toChar(), 65295.toChar(), 65306.toChar(), 65311.toChar(), 65312.toChar(),
    )

    /** IPAddressUtil.checkHostString: no controls, DEL, '/' or the listed look-alikes in a host. */
    private fun checkHostString(host: String) {
        for (c in host) {
            if (c.code < 32 || c.code == 127 || c == '/' || c in HOST_OTHERS) {
                throw IllegalArgumentException("Illegal character found in host")
            }
        }
    }

    private fun isIpv6Literal(s: String): Boolean {
        val addr = s.substringBefore('%')
        if (addr.length < 2 || !addr.contains(':')) return false
        return addr.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' }
    }
}
