package com.nyora.ios.engine

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/*
 * Recorded source traffic. A fixture is one source: every HTTP exchange the engine made (the bodies
 * are the real pages, stored beside the index as NNN.body) and the helper-protocol calls with the
 * output the JVM engine (real Jsoup, org.json and java.*) produced from them.
 */

@Serializable
data class FixtureExchange(
    val method: String,
    val url: String,
    val requestBodyB64: String? = null,
    val status: Int,
    val headers: Map<String, String>,
    val contentType: String? = null,
    val finalUrl: String? = null,
    val bodyFile: String,
)

@Serializable
data class FixtureCall(
    val path: String,
    val params: Map<String, String>,
    val output: String,
)

@Serializable
data class SourceFixture(
    val sourceId: String,
    val recordedAtMillis: Long,
    val timeZone: String,
    val exchanges: List<FixtureExchange>,
    val calls: List<FixtureCall>,
)

@Serializable
data class FixtureIndex(val sources: List<String>)

/** The directory a source's fixture lives in (no colon, so the tree checks out on every OS). */
fun fixtureDir(sourceId: String): String = sourceId.removePrefix("data:")

val fixtureJson = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = false }
