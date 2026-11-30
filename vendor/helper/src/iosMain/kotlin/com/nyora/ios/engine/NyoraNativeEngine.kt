package com.nyora.ios.engine

import app.nyora.data.engine.EngineRegistry
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

/**
 * The HTTP transport the iOS app supplies (URLSession, with the Cloudflare solver in front). Called
 * on the engine's worker threads, synchronously: it receives a request as JSON
 * `{"method","url","headers","bodyB64"}` and returns `{"status","headers","bodyB64","contentType","finalUrl"}`,
 * the same contract as the GraalVM build's `nyora_register_http` callback.
 */
interface NyoraHttpTransport {
    fun perform(requestJson: String): String
}

/**
 * The on-device Nyora engine, compiled by Kotlin/Native. Every call returns the JSON the cloud
 * helper's REST endpoint of the same path returns, so the app's decoders are unchanged. Calls block
 * the calling thread and are safe to make concurrently from background queues.
 */
object NyoraNativeEngine {
    private val engine: DataDrivenEngine by lazy { DataDrivenEngine() }

    /** Installs the app's transport; null falls back to Ktor's Darwin engine (URLSession, no solver). */
    fun setHttpTransport(transport: NyoraHttpTransport?) {
        NativeHttpTransport.transport = transport?.let(::SwiftTransport) ?: KtorDarwinTransport
    }

    /**
     * The helper-protocol entry point: [path] is a helper REST path (`sources/catalog`,
     * `sources/popular`, `manga/details` …) and [paramsJson] a JSON object of string parameters.
     */
    fun request(path: String, paramsJson: String): String {
        ensureTransport()
        val params: Map<String, String> = try {
            if (paramsJson.isBlank()) emptyMap()
            else EngineJson.json.decodeFromString(MapSerializer(String.serializer(), String.serializer()), paramsJson)
        } catch (_: Throwable) {
            emptyMap()
        }
        return try {
            engine.handle(path, params)
        } catch (t: Throwable) {
            EngineJson.encode(ErrorResponse.serializer(), ErrorResponse(t.message ?: t.toString()))
        }
    }

    fun catalog(): String = request("sources/catalog", "")
    fun audit(): String = request("sources/audit", "")
    fun replaceCatalogue(json: String): String = call("sources/catalogue", "json" to json)
    fun validateCatalogue(json: String): String = call("sources/catalogue/validate", "json" to json)
    fun popular(sourceId: String, page: Int): String = call("sources/popular", "id" to sourceId, "page" to page.toString())
    fun latest(sourceId: String, page: Int): String = call("sources/latest", "id" to sourceId, "page" to page.toString())
    fun search(sourceId: String, query: String, page: Int): String =
        call("sources/search", "id" to sourceId, "q" to query, "page" to page.toString())
    fun details(sourceId: String, mangaUrl: String): String = call("manga/details", "id" to sourceId, "url" to mangaUrl)
    fun pages(sourceId: String, chapterUrl: String, branch: String?): String =
        call("manga/pages", *listOfNotNull("id" to sourceId, "url" to chapterUrl, branch?.let { "branch" to it }).toTypedArray())
    fun imageHeaders(sourceId: String): String = call("sources/headers", "id" to sourceId)

    /** Engine keys this framework was built with. */
    val bundledEngines: List<String> get() = EngineRegistry.engineIds.toList()

    private fun call(path: String, vararg params: Pair<String, String>): String =
        request(path, EngineJson.encode(MapSerializer(String.serializer(), String.serializer()), params.toMap()))

    private fun ensureTransport() {
        if (NativeHttpTransport.transport == null) NativeHttpTransport.transport = KtorDarwinTransport
    }
}

/** Adapts the app's JSON transport to the engine's transport seam. */
private class SwiftTransport(private val delegate: NyoraHttpTransport) : EngineTransport {
    override suspend fun perform(request: NativeHttpRequest): NativeHttpResponse =
        NativeWire.decodeResponse(delegate.perform(NativeWire.encodeRequest(request)))
}
