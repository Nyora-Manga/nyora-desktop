package app.nyora.data.engine

import com.nyora.ios.engine.fixtureBytes
import kotlin.test.Test
import kotlin.test.fail
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** Every [JavaApiCases] case answers exactly what the JVM answered when the golden was recorded. */
class JavaApiParityTest {
    @Test
    fun casesMatchTheJvmGolden() {
        val golden = Json.decodeFromString(
            MapSerializer(String.serializer(), String.serializer()),
            (fixtureBytes(GOLDEN) ?: error("missing $GOLDEN")).decodeToString(),
        )
        val diffs = JavaApiCases.cases.mapNotNull { (name, case) ->
            val expected = golden[name] ?: return@mapNotNull "$name: not in the golden (re-record on the JVM)"
            val actual = case()
            if (actual == expected) null else "$name:\n  jvm: $expected\n  got: $actual"
        }
        if (diffs.isNotEmpty()) fail(diffs.joinToString("\n"))
    }

    companion object {
        const val GOLDEN = "compat/java-api-golden.json"
    }
}
