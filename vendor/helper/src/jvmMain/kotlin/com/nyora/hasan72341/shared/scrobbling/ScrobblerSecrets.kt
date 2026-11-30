package com.nyora.hasan72341.shared.scrobbling

import java.util.Properties

/**
 * Where a tracker's OAuth client secret comes from. Secrets are never kept in the
 * source tree: a build or host supplies them, and a service whose secret is missing
 * reports itself as unconfigured ([ScrobblerService.isOAuthConfigured]) instead of
 * sending an empty secret.
 *
 * Resolution order: the JVM system property [property], then the environment
 * variable [env], then the `/nyora-oauth.properties` resource (key [env]) a packaged
 * app may carry, written by CI from an Actions secret — the same file
 * [com.nyora.hasan72341.shared.sync.NyoraSyncConfig] reads.
 */
class ScrobblerSecretKey(val env: String, val property: String)

object ScrobblerSecrets {

	const val RESOURCE = "/nyora-oauth.properties"

	private val resourceProps: Map<String, String> by lazy {
		val out = HashMap<String, String>()
		runCatching {
			ScrobblerSecrets::class.java.getResourceAsStream(RESOURCE)?.use { stream ->
				Properties().also { it.load(stream) }.forEach { (k, v) -> out[k.toString()] = v.toString() }
			}
		}
		out
	}

	fun resolve(
		key: ScrobblerSecretKey,
		property: (String) -> String? = System::getProperty,
		env: (String) -> String? = System::getenv,
		resource: (String) -> String? = { resourceProps[it] },
	): String? =
		property(key.property)?.trim()?.takeIf { it.isNotEmpty() }
			?: env(key.env)?.trim()?.takeIf { it.isNotEmpty() }
			?: resource(key.env)?.trim()?.takeIf { it.isNotEmpty() }
}

/** Thrown when a tracker's OAuth sign-in is used but its client secret is not configured. */
class ScrobblerUnconfiguredException(val service: ScrobblerService) :
	IllegalStateException("${service.title} sign-in is not configured in this build")
