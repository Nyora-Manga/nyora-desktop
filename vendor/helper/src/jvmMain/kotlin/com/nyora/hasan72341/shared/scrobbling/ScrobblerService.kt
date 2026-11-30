package com.nyora.hasan72341.shared.scrobbling

/**
 * The multi-service tracker registry for the desktop (mac / linux / windows)
 * variants. Mirrors Android's
 * `scrobbling/common/domain/model/ScrobblerService.kt` (same integer [id]s so
 * the sync `tracker_id` slug <-> int mapping stays stable across platforms).
 *
 * OAuth [clientId]s are the same registered applications the Android app uses
 * (TS-008), so the desktop OAuth flows (TS-011) authenticate against them.
 * Client secrets are not in source: a service that needs one names its
 * [secretKey] and reads it from configuration through [ScrobblerSecrets].
 */
enum class ScrobblerService(
	val id: Int,
	/** Canonical `tracker_id` used in the `nyora_tracking` sync table. */
	val slug: String,
	val title: String,
	val clientId: String,
	/** Where this service's OAuth client secret is configured; null for public (PKCE) clients. */
	val secretKey: ScrobblerSecretKey?,
) {

	ANILIST(
		id = 2,
		slug = "anilist",
		title = "AniList",
		// Nyora's AniList OAuth app (matches nyora-mac / Android). Confidential
		// authorization-code client: it issues a secret and rejects the implicit
		// grant, so the token exchange sends the secret (see AniListScrobbler).
		// The secret is supplied by configuration, never committed.
		clientId = "46413",
		secretKey = ScrobblerSecretKey(env = "NYORA_ANILIST_CLIENT_SECRET", property = "nyora.anilist.clientSecret"),
	),

	MAL(
		id = 3,
		slug = "myanimelist",
		// Nyora's MyAnimeList OAuth app (matches nyora-mac). PKCE public client.
		clientId = "f3fec032a062ca0ba0c37330ca63730a",
		title = "MyAnimeList",
		secretKey = null, // MAL uses PKCE (public client, no secret)
	),

	MANGABAKA(
		id = 6,
		slug = "mangabaka",
		title = "MangaBaka",
		// Nyora's MangaBaka OAuth app (matches nyora-mac / Android). S256 PKCE public client.
		clientId = "WFVyyltyYIteXTlesNaCnZwLnkjwGWRp",
		secretKey = null,
	);

	/** The configured OAuth client secret, or null when none is needed or none is configured. */
	val clientSecret: String?
		get() = secretKey?.let(ScrobblerSecrets::resolve)

	/** False when this service needs a client secret for OAuth sign-in and none is configured. */
	val isOAuthConfigured: Boolean
		get() = secretKey == null || clientSecret != null

	companion object {
		fun fromId(id: Int): ScrobblerService? = entries.firstOrNull { it.id == id }
		fun fromSlug(slug: String?): ScrobblerService? =
			entries.firstOrNull { it.slug.equals(slug, ignoreCase = true) }
	}
}
