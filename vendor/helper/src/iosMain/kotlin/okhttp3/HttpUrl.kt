package okhttp3

import app.nyora.compat.net.OkHttpUrlCompat

/** The read side of okhttp3.HttpUrl, over the OkHttp 5 parser port. */
class HttpUrl private constructor(private val parsed: OkHttpUrlCompat.Parsed) {
    val scheme: String get() = parsed.scheme
    val username: String get() = OkHttpUrlCompat.percentDecodeComponent(parsed.username)
    val password: String get() = OkHttpUrlCompat.percentDecodeComponent(parsed.password)
    val encodedUsername: String get() = parsed.username
    val encodedPassword: String get() = parsed.password
    val host: String get() = parsed.host
    val port: Int get() = parsed.port
    val encodedPathSegments: List<String> get() = parsed.pathSegments
    val encodedPath: String get() = parsed.pathSegments.joinToString("") { "/$it" }
    val encodedQuery: String? get() = parsed.query
    val encodedFragment: String? get() = parsed.fragment
    val isHttps: Boolean get() = parsed.scheme == "https"

    fun resolve(link: String): HttpUrl? = parsed.resolve(link)?.let(::HttpUrl)

    override fun toString(): String = parsed.toString()
    override fun equals(other: Any?): Boolean = other is HttpUrl && other.toString() == toString()
    override fun hashCode(): Int = toString().hashCode()

    companion object {
        fun String.toHttpUrlOrNull(): HttpUrl? = OkHttpUrlCompat.parseOrNull(this)?.let(::HttpUrl)
        fun String.toHttpUrl(): HttpUrl = HttpUrl(OkHttpUrlCompat.parse(null, this))
    }
}
