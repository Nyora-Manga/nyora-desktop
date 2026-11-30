package com.nyora.ios.engine

import app.nyora.data.engine.JavaApiCases
import app.nyora.data.engine.JavaApiParityTest
import java.io.File
import kotlin.test.Test
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** Writes the JVM's answers to [JavaApiCases] when NYORA_RECORD_FIXTURES includes "compat". */
class JavaApiGoldenRecorder {
    @Test
    fun record() {
        if (System.getenv("NYORA_RECORD_FIXTURES")?.split(',')?.contains("compat") != true) return
        val answers = JavaApiCases.cases.mapValues { (_, case) -> case() }
        val file = File(fixtureRoot(), JavaApiParityTest.GOLDEN)
        file.parentFile.mkdirs()
        val json = Json { prettyPrint = true }
        file.writeText(json.encodeToString(MapSerializer(String.serializer(), String.serializer()), answers) + "\n")
    }
}
