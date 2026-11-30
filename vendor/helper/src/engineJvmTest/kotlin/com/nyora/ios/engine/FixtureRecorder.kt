package com.nyora.ios.engine

import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest as JHttpRequest
import java.net.http.HttpResponse as JHttpResponse
import java.time.Duration
import java.util.Base64
import java.util.TimeZone
import kotlin.test.Test
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Records the replay fixtures from the live sites: run with NYORA_RECORD_FIXTURES=SRC1,SRC2 (catalogue
 * ids). For each source it calls popular, search, details and pages through the JVM engine and stores
 * the real responses and outputs under src/engineTest/resources/fixtures. A no-op otherwise.
 */
class FixtureRecorder {
    @Test
    fun record() {
        val ids = System.getenv("NYORA_RECORD_FIXTURES")?.split(',')?.map(String::trim)?.filter(String::isNotEmpty)
            ?: return
        val root = File(fixtureRoot(), "fixtures")
        val recorded = mutableListOf<String>()
        for (id in ids) {
            val ok = runCatching { recordSource(id, File(root, fixtureDir(id))) }
                .onFailure { println("FIXTURE $id failed: $it") }
                .getOrDefault(false)
            if (ok) recorded += id else File(root, fixtureDir(id)).deleteRecursively()
        }
        val indexFile = File(root, "index.json")
        val existing = if (indexFile.isFile) {
            fixtureJson.decodeFromString(FixtureIndex.serializer(), indexFile.readText()).sources
        } else emptyList()
        val all = (existing + recorded).distinct().filter { File(root, "${fixtureDir(it)}/fixture.json").isFile }.sorted()
        indexFile.writeText(fixtureJson.encodeToString(FixtureIndex.serializer(), FixtureIndex(all)) + "\n")
        println("FIXTURES recorded=$recorded index=$all")
    }

    private fun recordSource(id: String, dir: File): Boolean {
        dir.deleteRecursively()
        dir.mkdirs()
        val recorder = RecordingTransport(dir)
        NativeHttpTransport.transport = recorder
        val engine = DataDrivenEngine()
        val calls = mutableListOf<FixtureCall>()
        fun call(path: String, params: Map<String, String>): JsonObject {
            val out = engine.handle(path, params)
            calls += FixtureCall(path, params, out)
            val json = fixtureJson.parseToJsonElement(out) as JsonObject
            require("error" !in json) { "$path: $out".take(300) }
            return json
        }
        try {
            val popular = call("sources/popular", mapOf("id" to id, "page" to "1"))
            val first = (popular["entries"] as JsonArray).firstOrNull() as? JsonObject ?: error("no popular entries")
            val title = first["title"]!!.jsonPrimitive.content
            val mangaUrl = first["url"]!!.jsonPrimitive.content
            val word = title.split(' ').firstOrNull { it.length >= 4 } ?: title.take(8)
            runCatching { call("sources/search", mapOf("id" to id, "q" to word, "page" to "1")) }
            val details = call("manga/details", mapOf("id" to id, "url" to mangaUrl))
            val chapter = (details["chapters"] as JsonArray).firstOrNull() as? JsonObject ?: error("no chapters")
            val pages = call("manga/pages", mapOf("id" to id, "url" to chapter["url"]!!.jsonPrimitive.content))
            require((pages["pages"] as JsonArray).isNotEmpty()) { "no pages" }
            call("sources/headers", mapOf("id" to id))
        } finally {
            NativeHttpTransport.transport = null
        }
        require(recorder.exchanges.size <= 40) { "too many requests (${recorder.exchanges.size})" }
        require(dir.listFiles().orEmpty().sumOf { it.length() } < 3_000_000) { "fixture over 3 MB" }
        val fixture = SourceFixture(
            sourceId = id,
            recordedAtMillis = System.currentTimeMillis(),
            timeZone = TimeZone.getDefault().id,
            exchanges = recorder.exchanges,
            calls = calls,
        )
        File(dir, "fixture.json").writeText(fixtureJson.encodeToString(SourceFixture.serializer(), fixture) + "\n")
        return true
    }

    private class RecordingTransport(private val dir: File) : EngineTransport {
        val exchanges = mutableListOf<FixtureExchange>()
        private val client = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(20))
            .build()

        override suspend fun perform(request: NativeHttpRequest): NativeHttpResponse {
            val builder = JHttpRequest.newBuilder(URI.create(request.url)).timeout(Duration.ofSeconds(40))
            request.headers.forEach { (k, v) ->
                if (k.lowercase() !in RESTRICTED) builder.header(k, v)
            }
            if (request.method == "POST" && request.headers.keys.none { it.equals("Content-Type", true) }) {
                builder.header("Content-Type", "application/x-www-form-urlencoded")
            }
            builder.method(
                request.method,
                request.body?.let { JHttpRequest.BodyPublishers.ofByteArray(it) } ?: JHttpRequest.BodyPublishers.noBody(),
            )
            val response = runCatching { client.send(builder.build(), JHttpResponse.BodyHandlers.ofByteArray()) }.getOrNull()
            val status = response?.statusCode() ?: 0
            val body = response?.body() ?: ByteArray(0)
            val headers = LinkedHashMap<String, String>()
            response?.headers()?.map()?.forEach { (k, v) -> if (!k.startsWith(":")) headers[k] = v.joinToString(", ") }
            val contentType = response?.headers()?.firstValue("content-type")?.orElse(null)
            val finalUrl = response?.uri()?.toString()
            synchronized(exchanges) {
                val name = "%03d.body".format(exchanges.size)
                File(dir, name).writeBytes(body)
                exchanges += FixtureExchange(
                    request.method, request.url, request.body?.let { Base64.getEncoder().encodeToString(it) },
                    status, headers, contentType, finalUrl, name,
                )
            }
            return NativeHttpResponse(status, headers, body, contentType, finalUrl)
        }

        companion object {
            private val RESTRICTED = setOf("connection", "content-length", "expect", "host", "upgrade")
        }
    }
}
