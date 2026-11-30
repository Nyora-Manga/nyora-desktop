package com.nyora.hasan72341.shared.scrobbling

import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Tracker OAuth client secrets come from configuration, and a missing one disables sign-in cleanly. */
class ScrobblerSecretsTest {

    private val key = ScrobblerService.ANILIST.secretKey!!

    @Test
    fun aniListNamesItsConfigurationKeys() {
        assertEquals("NYORA_ANILIST_CLIENT_SECRET", key.env)
        assertEquals("nyora.anilist.clientSecret", key.property)
        assertNull(ScrobblerService.MAL.secretKey)
        assertNull(ScrobblerService.MANGABAKA.secretKey)
    }

    @Test
    fun resolvesPropertyThenEnvironmentThenResource() {
        val none: (String) -> String? = { null }
        fun only(name: String, value: String): (String) -> String? = { if (it == name) value else null }
        assertEquals("p", ScrobblerSecrets.resolve(key, only(key.property, "p"), only(key.env, "e"), only(key.env, "r")))
        assertEquals("e", ScrobblerSecrets.resolve(key, none, only(key.env, "e"), only(key.env, "r")))
        assertEquals("r", ScrobblerSecrets.resolve(key, none, none, only(key.env, "r")))
        assertEquals("e", ScrobblerSecrets.resolve(key, only(key.property, "  "), only(key.env, " e "), none))
        assertNull(ScrobblerSecrets.resolve(key, none, only(key.env, ""), none))
        assertNull(ScrobblerSecrets.resolve(key, none, none, none))
    }

    @Test
    fun configuredSecretEnablesAniListOAuth() = withProperty("fixture-secret") {
        assertEquals("fixture-secret", ScrobblerService.ANILIST.clientSecret)
        assertTrue(ScrobblerService.ANILIST.isOAuthConfigured)
        assertTrue(AniListScrobbler(InMemoryScrobblerTokenStore()).isOAuthAvailable)
    }

    @Test
    fun missingSecretDisablesAniListOAuthWithoutANetworkCall() = withProperty(null) {
        // The test JVM carries no env var or packaged resource for the secret.
        if (System.getenv(key.env).isNullOrBlank()) {
            assertNull(ScrobblerService.ANILIST.clientSecret)
            assertFalse(ScrobblerService.ANILIST.isOAuthConfigured)
            var calls = 0
            val http = OkHttpClient.Builder().addInterceptor(Interceptor { calls++; error("no network expected") }).build()
            val scrobbler = AniListScrobbler(InMemoryScrobblerTokenStore(), http)
            assertFalse(scrobbler.isOAuthAvailable)
            val thrown = assertFailsWith<ScrobblerUnconfiguredException> { runBlocking { scrobbler.authorize("code") } }
            assertEquals(ScrobblerService.ANILIST, thrown.service)
            assertFailsWith<ScrobblerUnconfiguredException> {
                runBlocking { ScrobblerOAuth.login(scrobbler, timeoutMillis = 1) { error("browser must not open") } }
            }
            assertEquals(0, calls)
        }
        // Public PKCE clients need no secret and stay available.
        assertTrue(ScrobblerService.MAL.isOAuthConfigured)
        assertTrue(ScrobblerService.MANGABAKA.isOAuthConfigured)
    }

    private fun withProperty(value: String?, block: () -> Unit) {
        val previous = System.getProperty(key.property)
        if (value == null) System.clearProperty(key.property) else System.setProperty(key.property, value)
        try { block() } finally {
            if (previous == null) System.clearProperty(key.property) else System.setProperty(key.property, previous)
        }
    }
}
