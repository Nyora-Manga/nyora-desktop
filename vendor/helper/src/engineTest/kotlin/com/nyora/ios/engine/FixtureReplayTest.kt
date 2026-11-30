package com.nyora.ios.engine

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlinx.datetime.Clock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Replays recorded real pages through the on-device engine and checks every helper-protocol answer
 * against the one the JVM engine gave for the same bytes. On the JVM this runs the engines on Jsoup,
 * org.json and java.*; on iOS on Ksoup and the compat ports, so the iOS run is the parity check.
 */
class FixtureReplayTest {
    @Test
    fun recordedSourcesReplayIdentically() {
        val index = fixtureJson.decodeFromString(FixtureIndex.serializer(), fixtureText("fixtures/index.json"))
        assertTrue(index.sources.isNotEmpty(), "no recorded fixtures")
        val failures = mutableListOf<String>()
        for (source in index.sources) {
            val fixture = fixtureJson.decodeFromString(SourceFixture.serializer(), fixtureText("fixtures/${fixtureDir(source)}/fixture.json"))
            val engine = DataDrivenEngine()
            NativeHttpTransport.transport = ReplayTransport(source, fixture)
            try {
                val elapsed = Clock.System.now().toEpochMilliseconds() - fixture.recordedAtMillis
                for (call in fixture.calls) {
                    val actual = engine.handle(call.path, call.params)
                    val diff = jsonDiff(
                        fixtureJson.parseToJsonElement(call.output),
                        fixtureJson.parseToJsonElement(actual),
                        elapsed,
                        "$source ${call.path}",
                    )
                    if (diff != null) failures += "$diff\n  expected: ${call.output.take(600)}\n  actual:   ${actual.take(600)}"
                }
            } finally {
                NativeHttpTransport.transport = null
            }
        }
        if (failures.isNotEmpty()) fail(failures.joinToString("\n"))
    }

    @Test
    fun catalogueListsBundledSources() {
        val catalog = fixtureJson.parseToJsonElement(DataDrivenEngine().handle("sources/catalog", emptyMap())) as JsonObject
        val sources = catalog["entries"] as JsonArray
        assertTrue(sources.size > 100, "catalog has ${sources.size} sources")
    }

    @OptIn(ExperimentalEncodingApi::class)
    private class ReplayTransport(private val source: String, fixture: SourceFixture) : EngineTransport {
        private val exchanges = fixture.exchanges

        override suspend fun perform(request: NativeHttpRequest): NativeHttpResponse {
            val body = request.body?.let { Base64.Default.encode(it) }?.takeIf { it.isNotEmpty() }
            val hit = exchanges.firstOrNull {
                it.method == request.method && it.url == request.url && (it.requestBodyB64?.takeIf(String::isNotEmpty)) == body
            } ?: return NativeHttpResponse(599, emptyMap(), "unrecorded ${request.method} ${request.url}".encodeToByteArray())
            return NativeHttpResponse(
                hit.status,
                hit.headers,
                fixtureBytes("fixtures/${fixtureDir(source)}/${hit.bodyFile}") ?: error("missing ${hit.bodyFile}"),
                hit.contentType,
                hit.finalUrl,
            )
        }
    }

    companion object {
        /** null when equal; relative dates ("2 hours ago") may shift by the time since recording. */
        fun jsonDiff(expected: JsonElement, actual: JsonElement, elapsedMillis: Long, at: String): String? {
            when {
                expected is JsonObject && actual is JsonObject -> {
                    if (expected.keys != actual.keys) return "$at: keys ${expected.keys} != ${actual.keys}"
                    for (key in expected.keys) {
                        if (key == "uploadDate") {
                            val e = (expected[key] as? JsonPrimitive)?.longOrNull
                            val a = (actual[key] as? JsonPrimitive)?.longOrNull
                            if (e != null && a != null && e != a && abs(a - e - elapsedMillis) > 120_000) {
                                return "$at.$key: $e != $a (elapsed $elapsedMillis)"
                            }
                            if ((e == null) != (a == null)) return "$at.$key: $e != $a"
                            continue
                        }
                        jsonDiff(expected[key]!!, actual[key]!!, elapsedMillis, "$at.$key")?.let { return it }
                    }
                    return null
                }
                expected is JsonArray && actual is JsonArray -> {
                    if (expected.size != actual.size) return "$at: size ${expected.size} != ${actual.size}"
                    expected.indices.forEach { i -> jsonDiff(expected[i], actual[i], elapsedMillis, "$at[$i]")?.let { return it } }
                    return null
                }
                else -> return if (expected == actual) null else "$at: $expected != $actual"
            }
        }

        fun fixtureText(path: String): String = (fixtureBytes(path) ?: error("missing fixture $path")).decodeToString()
    }
}
