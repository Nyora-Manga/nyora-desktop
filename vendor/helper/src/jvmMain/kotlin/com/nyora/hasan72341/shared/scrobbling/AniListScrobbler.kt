package com.nyora.hasan72341.shared.scrobbling

import com.nyora.hasan72341.shared.scrobbling.NyoraTrackerContract.AniList
import com.nyora.hasan72341.shared.sync.NyoraTrackingStatus
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlin.math.roundToInt

/**
 * AniList tracker (GraphQL). JVM port of Android's
 * `scrobbling/anilist/data/AniListRepository.kt`. Every document and URL comes from the generated
 * [NyoraTrackerContract].
 */
class AniListScrobbler(
	tokens: ScrobblerTokenStore,
	http: OkHttpClient = OkHttpClient(),
) : Scrobbler(ScrobblerService.ANILIST, tokens, http) {

	private companion object {
		const val REDIRECT_URI = "nyora://anilist-auth"
		const val PAGE_SIZE = 10
	}

	init {
		for (status in ScrobblingStatus.entries) statuses[status] = NyoraTrackingStatus.valueOf(status.name).anilist
	}

	override val defaultRedirectUri: String = REDIRECT_URI

	override val oauthUrl: String
		get() = "${AniList.OAUTH_AUTHORIZE_URL}?client_id=${service.clientId}" +
			"&redirect_uri=${enc(redirectUri)}&response_type=code"

	override val isOAuthAvailable: Boolean
		get() = service.isOAuthConfigured

	override suspend fun authorize(code: String?): ScrobblerUser {
		// AniList's registered client (46413) is confidential — it issues a secret
		// and rejects the implicit grant with "unsupported_grant_type" — so this is
		// the authorization-code grant: exchange the `code` delivered by the
		// nyora:// deep link (or refresh) for tokens using the client id + secret.
		// The secret comes from configuration; without it there is no sign-in.
		val secret = service.clientSecret ?: throw ScrobblerUnconfiguredException(service)
		val body = if (code != null) {
			formBody(
				"client_id" to service.clientId,
				"client_secret" to secret,
				"grant_type" to "authorization_code",
				"redirect_uri" to redirectUri,
				"code" to code,
			)
		} else {
			formBody(
				"client_id" to service.clientId,
				"client_secret" to secret,
				"grant_type" to "refresh_token",
				"refresh_token" to tokens.refreshToken,
			)
		}
		val resp = callJson(
			Request.Builder().url(AniList.OAUTH_TOKEN_URL).post(body).build(),
		)
		tokens.accessToken = resp.str("access_token")
		tokens.refreshToken = resp.str("refresh_token")
		return loadUser()
	}

	override suspend fun loadUser(): ScrobblerUser {
		val data = graphql(AniList.VIEWER).obj("data")?.obj(AniList.VIEWER.root) ?: error("AniList: no user")
		return ScrobblerUser(
			id = data.long("id") ?: 0L,
			nickname = data.str("name").orEmpty(),
			avatar = data.obj("avatar")?.str("medium"),
			service = service,
		)
	}

	override suspend fun search(query: String, offset: Int): List<ScrobblerManga> {
		val page = offset / PAGE_SIZE + 1
		val data = graphql(
			AniList.SEARCH,
			AniList.SEARCH.variables("search" to query, "page" to page, "perPage" to PAGE_SIZE, "sort" to listOf("SEARCH_MATCH")),
			authed = false,
		).obj("data")?.obj(AniList.SEARCH.root)?.arr("media").orEmpty()
		return data.mapNotNull { el ->
			val jo = el as? JsonObject ?: return@mapNotNull null
			val title = jo.obj("title")
			ScrobblerManga(
				id = jo.long("id") ?: return@mapNotNull null,
				name = title?.str("userPreferred").orEmpty(),
				altName = title?.str("native"),
				cover = jo.obj("coverImage")?.str("medium"),
				url = jo.str("siteUrl").orEmpty(),
				isBestMatch = title?.str("userPreferred").equals(query, true) ||
					title?.str("native").equals(query, true),
			)
		}
	}

	override suspend fun getMangaInfo(remoteId: Long): ScrobblerMangaInfo {
		val media = graphql(AniList.MEDIA, AniList.MEDIA.variables("id" to remoteId), authed = false)
			.obj("data")?.obj(AniList.MEDIA.root) ?: error("AniList: media $remoteId not found")
		return ScrobblerMangaInfo(
			id = media.long("id") ?: remoteId,
			name = media.obj("title")?.str("userPreferred").orEmpty(),
			cover = media.obj("coverImage")?.str("large").orEmpty(),
			url = media.str("siteUrl").orEmpty(),
			descriptionHtml = media.str("description").orEmpty(),
		)
	}

	override suspend fun getState(remoteId: Long): ScrobblingInfo? {
		val media = graphql(AniList.MEDIA, AniList.MEDIA.variables("id" to remoteId))
			.obj("data")?.obj(AniList.MEDIA.root) ?: return null
		val entry = media.obj("mediaListEntry") ?: return null
		return media.toInfo(entry)
	}

	override suspend fun updateProgress(
		remoteId: Long,
		chapter: Int?,
		status: ScrobblingStatus?,
		rating: Float?,
		comment: String?,
	): ScrobblingInfo {
		val variables = AniList.SAVE_ENTRY.variables(
			"mediaId" to remoteId,
			"progress" to chapter,
			"status" to remoteStatus(status),
			"scoreRaw" to rating?.let { (it * 100f).roundToInt() },
			"notes" to comment,
		)
		val entry = graphql(AniList.SAVE_ENTRY, variables)
			.obj("data")?.obj(AniList.SAVE_ENTRY.root) ?: error("AniList: save failed")
		// Fetch media metadata for a complete state object.
		val info = getMangaInfo(remoteId)
		return ScrobblingInfo(
			service = service,
			rateId = entry.long("id") ?: 0L,
			remoteId = remoteId,
			status = statusFromRemote(entry.str("status")),
			chapter = entry.int("progress") ?: 0,
			rating = ((entry.float("score") ?: 0f) / 100f).coerceIn(0f, 1f),
			comment = entry.str("notes"),
			title = info.name,
			coverUrl = info.cover,
			description = info.descriptionHtml,
			url = info.url,
		)
	}

	private fun JsonObject.toInfo(entry: JsonObject): ScrobblingInfo = ScrobblingInfo(
		service = service,
		rateId = entry.long("id") ?: 0L,
		remoteId = long("id") ?: 0L,
		status = statusFromRemote(entry.str("status")),
		chapter = entry.int("progress") ?: 0,
		rating = ((entry.float("score") ?: 0f) / 100f).coerceIn(0f, 1f),
		comment = entry.str("notes"),
		title = obj("title")?.str("userPreferred").orEmpty(),
		coverUrl = obj("coverImage")?.str("large"),
		description = str("description"),
		url = str("siteUrl").orEmpty(),
	)

	// ── GraphQL plumbing ──────────────────────────────────────────────────────

	private suspend fun graphql(
		operation: AniList.Operation,
		variables: Map<String, Any> = emptyMap(),
		authed: Boolean = true,
	): JsonObject {
		val body = buildJsonObject {
			put("query", JsonPrimitive(operation.document))
			put("variables", JsonObject(variables.mapValues { (_, v) -> v.toJson() }))
		}
		// AniList rejects the ENTIRE query with "Invalid token" if the Authorization
		// header carries an invalid/expired token — even for public reads like
		// search. So public queries must be sent unauthenticated; only mutations and
		// the viewer's own list actually need the token.
		val builder = if (authed) authedBuilder() else Request.Builder().header("Accept", "application/json")
		return callJson(builder.url(AniList.GRAPHQL_URL).post(jsonBody(body)).build())
	}

	private fun Any.toJson(): JsonElement = when (this) {
		is Number -> JsonPrimitive(this)
		is String -> JsonPrimitive(this)
		is Boolean -> JsonPrimitive(this)
		is List<*> -> JsonArray(mapNotNull { it?.toJson() })
		else -> error("AniList: unsupported variable ${this::class}")
	}
}
