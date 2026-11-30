package java.net

import app.nyora.compat.net.FormUrlEncoding
import app.nyora.compat.net.JavaUri
import app.nyora.compat.net.UriSyntaxCompatException

object URLEncoder {
    fun encode(s: String, enc: String): String {
        requireUtf8(enc)
        return FormUrlEncoding.encode(s)
    }

    fun encode(s: String): String = FormUrlEncoding.encode(s)
}

object URLDecoder {
    fun decode(s: String, enc: String): String {
        requireUtf8(enc)
        return FormUrlEncoding.decode(s)
    }

    fun decode(s: String): String = FormUrlEncoding.decode(s)
}

private fun requireUtf8(enc: String) {
    if (!enc.equals("UTF-8", ignoreCase = true) && !enc.equals("UTF8", ignoreCase = true)) {
        throw java.io.UnsupportedEncodingException(enc)
    }
}

class URISyntaxException(input: String, reason: String, index: Int = -1) :
    Exception("$reason at index $index: $input")

/** java.net.URI over app.nyora.compat.net.JavaUri. */
class URI private constructor(private val uri: JavaUri) {
    constructor(str: String) : this(parse(str))

    val scheme: String? get() = uri.scheme
    val host: String? get() = uri.host
    val port: Int get() = uri.port
    // Null only for an opaque URI, where the JVM's platform type would fail at the same dereference.
    val path: String get() = uri.path ?: throw NullPointerException("URI has no path: $uri")
    val rawPath: String get() = uri.rawPath ?: throw NullPointerException("URI has no path: $uri")
    val query: String? get() = uri.query
    val rawQuery: String? get() = uri.rawQuery
    val fragment: String? get() = uri.fragment
    val rawFragment: String? get() = uri.rawFragment
    val authority: String? get() = uri.authority
    val rawAuthority: String? get() = uri.rawAuthority
    val userInfo: String? get() = uri.userInfo
    val isAbsolute: Boolean get() = uri.isAbsolute
    val isOpaque: Boolean get() = uri.isOpaque

    fun resolve(str: String): URI = URI(uri.resolve(parse(str)))
    fun resolve(other: URI): URI = URI(uri.resolve(other.uri))

    override fun toString(): String = uri.toString()
    override fun equals(other: Any?): Boolean = other is URI && other.uri == uri
    override fun hashCode(): Int = uri.hashCode()

    companion object {
        fun create(str: String): URI = try {
            URI(str)
        } catch (e: URISyntaxException) {
            throw IllegalArgumentException(e.message, e)
        }

        private fun parse(str: String): JavaUri = try {
            JavaUri.parse(str)
        } catch (e: UriSyntaxCompatException) {
            throw URISyntaxException(e.input, e.reason, e.index)
        }
    }
}
