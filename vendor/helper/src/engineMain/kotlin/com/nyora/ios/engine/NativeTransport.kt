package com.nyora.ios.engine

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.serialization.Serializable

/** One outbound request as the engine hands it to the platform's HTTP stack. */
class NativeHttpRequest(
    val method: String,
    val url: String,
    val headers: Map<String, String>,
    val body: ByteArray?,
)

/** The platform's answer: status 0 means the request never got a response. */
class NativeHttpResponse(
    val status: Int,
    val headers: Map<String, String>,
    val body: ByteArray,
    val contentType: String? = null,
    val finalUrl: String? = null,
)

/** The transport seam: URLSession through Swift, Ktor's Darwin engine, or a test double. */
fun interface EngineTransport {
    suspend fun perform(request: NativeHttpRequest): NativeHttpResponse
}

/** The process-wide transport the engine contexts use. */
object NativeHttpTransport {
    private var current: EngineTransport? = null

    var transport: EngineTransport?
        get() = engineLocked { current }
        set(value) = engineLocked { current = value }
}

/*
 * The JSON wire format between the engine and a host transport. It is the format the GraalVM build's
 * nyora_register_http callback used, so the Swift URLSession transport is unchanged.
 */

@Serializable
internal data class NativeReqDto(
    val method: String,
    val url: String,
    val headers: Map<String, String>,
    val bodyB64: String? = null,
)

@Serializable
internal data class NativeRespDto(
    val status: Int,
    val headers: Map<String, String> = emptyMap(),
    val bodyB64: String = "",
    val contentType: String? = null,
    val finalUrl: String? = null,
)

@OptIn(ExperimentalEncodingApi::class)
object NativeWire {
    fun encodeRequest(req: NativeHttpRequest): String = EngineJson.encode(
        NativeReqDto.serializer(),
        NativeReqDto(req.method, req.url, req.headers, req.body?.let { Base64.Default.encode(it) }),
    )

    fun decodeRequest(json: String): NativeHttpRequest {
        val dto = EngineJson.json.decodeFromString(NativeReqDto.serializer(), json)
        return NativeHttpRequest(dto.method, dto.url, dto.headers, dto.bodyB64?.let { Base64.Default.decode(it) })
    }

    fun encodeResponse(resp: NativeHttpResponse): String = EngineJson.encode(
        NativeRespDto.serializer(),
        NativeRespDto(resp.status, resp.headers, Base64.Default.encode(resp.body), resp.contentType, resp.finalUrl),
    )

    fun decodeResponse(json: String): NativeHttpResponse {
        val dto = EngineJson.json.decodeFromString(NativeRespDto.serializer(), json)
        val body = if (dto.bodyB64.isEmpty()) ByteArray(0) else Base64.Default.decode(dto.bodyB64)
        return NativeHttpResponse(dto.status, dto.headers, body, dto.contentType, dto.finalUrl)
    }
}
