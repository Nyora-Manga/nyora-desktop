package com.nyora.ios.engine

import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.HttpMethod
import io.ktor.http.content.ByteArrayContent
import io.ktor.http.ContentType

/**
 * The engine's own transport when the app registers none: Ktor over URLSession (Darwin engine),
 * shared cookie storage, redirects followed, 30 s timeouts like the app's session. It has no
 * Cloudflare solver; a challenge comes back as the 403/503 page.
 */
internal object KtorDarwinTransport : EngineTransport {
    private val client by lazy {
        HttpClient(Darwin) {
            expectSuccess = false
            followRedirects = true
            install(HttpTimeout) {
                requestTimeoutMillis = 60_000
                connectTimeoutMillis = 30_000
                socketTimeoutMillis = 30_000
            }
            engine {
                configureSession {
                    setHTTPShouldSetCookies(true)
                }
            }
        }
    }

    override suspend fun perform(request: NativeHttpRequest): NativeHttpResponse {
        val response = try {
            client.request(request.url) {
                method = HttpMethod.parse(request.method)
                request.headers.forEach { (k, v) -> if (!k.equals("Content-Type", true)) headers.append(k, v) }
                request.body?.let { bytes ->
                    val type = request.headers.entries.firstOrNull { it.key.equals("Content-Type", true) }?.value
                        ?.let { runCatching { ContentType.parse(it) }.getOrNull() }
                        ?: ContentType.Application.FormUrlEncoded
                    setBody(ByteArrayContent(bytes, type))
                }
            }
        } catch (e: Throwable) {
            if (e is kotlin.coroutines.cancellation.CancellationException) throw e
            return NativeHttpResponse(status = 0, headers = emptyMap(), body = ByteArray(0))
        }
        val headers = LinkedHashMap<String, String>()
        response.headers.names().forEach { name -> headers[name] = response.headers.getAll(name).orEmpty().joinToString(", ") }
        return NativeHttpResponse(
            status = response.status.value,
            headers = headers,
            body = response.bodyAsBytes(),
            contentType = response.headers["Content-Type"],
            finalUrl = response.call.request.url.toString(),
        )
    }
}
