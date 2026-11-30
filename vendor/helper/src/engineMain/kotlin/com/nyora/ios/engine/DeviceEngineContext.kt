package com.nyora.ios.engine

import app.nyora.compat.net.OkHttpUrlCompat
import app.nyora.compat.text.charsetFromContentType
import app.nyora.compat.text.decodeCharset
import app.nyora.compat.text.encodeCharset
import app.nyora.data.engine.AntiBotKind
import app.nyora.data.engine.DomNode
import app.nyora.data.engine.EngineContext
import app.nyora.data.engine.HtmlDocument
import app.nyora.data.engine.HttpRequest
import app.nyora.data.engine.HttpResponse
import app.nyora.data.engine.SourcePrefs
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.jsoup.nodes.Element

/**
 * The engine context of the on-device engine. It reproduces what the GraalVM build's OkHttp client
 * did before its terminal interceptor handed the call to Swift: the default headers, OkHttp's
 * canonical URL and form encoding, then on the way back lower-cased, comma-joined headers and the
 * body decoded with OkHttp's BOM and charset rules. The transport is [NativeHttpTransport].
 */
class DeviceEngineContext(
    private val userAgent: String = USER_AGENT,
    private val transport: () -> EngineTransport? = { NativeHttpTransport.transport },
) : EngineContext {

    override val prefs: SourcePrefs = MemoryPrefs()

    override suspend fun http(request: HttpRequest): HttpResponse = withContext(platformIoDispatcher()) {
        val headers = linkedMapOf(
            "User-Agent" to userAgent,
            "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
            "Accept-Language" to "en-US,en;q=0.9",
        ).apply { putAll(request.headers) }
        headers.forEach { (name, value) -> checkHeader(name, value) }
        val url = OkHttpUrlCompat.canonicalUrl(request.url)
        val method = request.method.uppercase()
        val body: ByteArray? = when (method) {
            "POST" -> when {
                request.form != null -> OkHttpUrlCompat.formBody(request.form!!).encodeToByteArray()
                request.body != null -> {
                    val contentType = headers.entries.firstOrNull { it.key.equals("Content-Type", true) }?.value
                        ?: "application/x-www-form-urlencoded"
                    encodeCharset(request.body!!, charsetFromContentType(contentType) ?: "UTF-8")
                }
                else -> ByteArray(0)
            }
            "GET" -> null
            else -> {
                require(method !in METHODS_REQUIRING_BODY) { "method $method must have a request body." }
                null
            }
        }
        val active = transport() ?: throw java.io.IOException("No HTTP transport is registered with the Nyora engine")
        val native = active.perform(NativeHttpRequest(method, url, headers, body))
        val finalUrl = native.finalUrl?.takeIf(String::isNotBlank)
            ?.let { runCatching { OkHttpUrlCompat.canonicalUrl(it) }.getOrNull() } ?: url
        val responseHeaders = LinkedHashMap<String, String>()
        native.headers.forEach { (name, value) ->
            val key = name.lowercase()
            responseHeaders[key] = responseHeaders[key]?.let { "$it, $value" } ?: value
        }
        val contentType = native.contentType
        HttpResponse(
            url = finalUrl,
            code = native.status,
            body = okHttpBodyString(native.body, contentType),
            headers = responseHeaders,
            bodyBytes = if (request.binaryResponse) native.body else null,
        )
    }

    override fun parseHtml(html: String, baseUrl: String): HtmlDocument = DeviceDomNode(Jsoup.parse(html, baseUrl))

    override suspend fun solveAntiBot(kind: AntiBotKind, url: String): Map<String, String> = emptyMap()

    private class MemoryPrefs : SourcePrefs {
        private val values = HashMap<String, String>()
        override fun getString(key: String): String? = engineLocked { values[key] }
        override fun putString(key: String, value: String?) {
            engineLocked { if (value == null) values.remove(key) else values[key] = value }
        }
    }

    private class DeviceDomNode(private val element: Element) : HtmlDocument, DomNode {
        override fun select(cssQuery: String) = element.select(cssQuery).map(::DeviceDomNode)
        override fun selectFirst(cssQuery: String) = element.selectFirst(cssQuery)?.let(::DeviceDomNode)
        override fun attr(name: String) = element.engineAttr(name)
        override fun text() = element.text()
        override fun data() = element.data()
        override fun baseUri() = element.baseUri()
        override fun tagName() = element.tagName()
        override fun parent() = element.parent()?.let(::DeviceDomNode)
        override fun lastElementSibling() = element.parent()?.children()?.lastOrNull()?.let(::DeviceDomNode)
        override fun lastElementChild() = element.children().lastOrNull()?.let(::DeviceDomNode)
    }

    companion object {
        const val USER_AGENT = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 Mobile/15E148"
        private val METHODS_REQUIRING_BODY = setOf("POST", "PUT", "PATCH", "PROPPATCH", "REPORT")

        /** OkHttp's Headers name/value checks (Headers.Builder.add). */
        internal fun checkHeader(name: String, value: String) {
            require(name.isNotEmpty()) { "name is empty" }
            for ((i, c) in name.withIndex()) {
                require(c in '!'..'~') { "Unexpected char 0x${c.code.toString(16).padStart(2, '0')} at $i in header name: $name" }
            }
            for ((i, c) in value.withIndex()) {
                require(c == '\t' || c in ' '..'~') {
                    "Unexpected char 0x${c.code.toString(16).padStart(2, '0')} at $i in $name value"
                }
            }
        }

        /** ResponseBody.string(): a byte-order mark wins, then the Content-Type charset, then UTF-8. */
        fun okHttpBodyString(bytes: ByteArray, contentType: String?): String {
            fun startsWith(vararg prefix: Int) = bytes.size >= prefix.size && prefix.indices.all { (bytes[it].toInt() and 0xff) == prefix[it] }
            return when {
                startsWith(0xEF, 0xBB, 0xBF) -> bytes.copyOfRange(3, bytes.size).decodeToString()
                startsWith(0x00, 0x00, 0xFE, 0xFF) -> decodeCharset(bytes.copyOfRange(4, bytes.size), "UTF-32BE")
                startsWith(0xFF, 0xFE, 0x00, 0x00) -> decodeCharset(bytes.copyOfRange(4, bytes.size), "UTF-32LE")
                startsWith(0xFE, 0xFF) -> decodeCharset(bytes.copyOfRange(2, bytes.size), "UTF-16BE")
                startsWith(0xFF, 0xFE) -> decodeCharset(bytes.copyOfRange(2, bytes.size), "UTF-16LE")
                else -> decodeCharset(bytes, charsetFromContentType(contentType) ?: "UTF-8")
            }
        }
    }
}
