package com.nyora.hasan72341.shared.scrobbling

import com.nyora.hasan72341.shared.scrobbling.NyoraTrackerContract.Mal
import com.nyora.hasan72341.shared.sync.NyoraTrackingStatus
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.security.SecureRandom
import java.util.Base64

/**
 * MyAnimeList tracker (REST v2, PKCE OAuth). JVM port of Android's
 * `scrobbling/mal/data/MALRepository.kt`. Every URL, path and fields value comes from the generated
 * [NyoraTrackerContract].
 */
class MalScrobbler(
	tokens: ScrobblerTokenStore,
	http: OkHttpClient = OkHttpClient(),
) : Scrobbler(ScrobblerService.MAL, tokens, http) {

	private companion object {
		const val REDIRECT_URI = "nyora://mal-auth"
	}

	init {
		for (status in ScrobblingStatus.entries) statuses[status] = NyoraTrackingStatus.valueOf(status.name).mal
	}

	// MAL has no re-reading status: it is "reading" plus is_rereading. Reading the plain status back
	// through the shared map would pick READING or RE_READING by hash order.
	private fun malStatus(listStatus: JsonObject): ScrobblingStatus? {
		val rereading = listStatus[Mal.IS_REREADING]?.jsonPrimitive?.booleanOrNull == true
		return NyoraTrackingStatus.fromMal(listStatus.str("status"), rereading)?.let { ScrobblingStatus.valueOf(it.name) }
	}

	// MAL PKCE "plain" challenge == verifier.
	val codeVerifier: String by lazy {
		val bytes = ByteArray(50)
		SecureRandom().nextBytes(bytes)
		Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
	}

	override val defaultRedirectUri: String = REDIRECT_URI

	override val oauthUrl: String
		get() = "${Mal.OAUTH_AUTHORIZE_URL}?response_type=code" +
			"&client_id=${service.clientId}" +
			"&redirect_uri=${enc(redirectUri)}" +
			"&code_challenge=$codeVerifier&code_challenge_method=plain"

	override suspend fun authorize(code: String?): ScrobblerUser {
		val body = if (code != null) {
			formBody(
				"client_id" to service.clientId,
				"grant_type" to "authorization_code",
				"code" to code,
				"redirect_uri" to redirectUri,
				"code_verifier" to codeVerifier,
			)
		} else {
			formBody(
				"client_id" to service.clientId,
				"grant_type" to "refresh_token",
				"refresh_token" to tokens.refreshToken,
			)
		}
		val resp = callJson(
			Request.Builder().url(Mal.OAUTH_TOKEN_URL).post(body).build(),
		)
		tokens.accessToken = resp.str("access_token")
		tokens.refreshToken = resp.str("refresh_token")
		return loadUser()
	}

	override suspend fun loadUser(): ScrobblerUser {
		val resp = callJson(authedBuilder().url(Mal.API_URL + Mal.ME_PATH).get().build())
		return ScrobblerUser(
			id = resp.long("id") ?: 0L,
			nickname = resp.str("name").orEmpty(),
			avatar = resp.str("picture"),
			service = service,
		)
	}

	override suspend fun search(query: String, offset: Int): List<ScrobblerManga> {
		val url = (Mal.API_URL + Mal.SEARCH_PATH).toHttpUrl().newBuilder()
			.addQueryParameter("offset", offset.toString())
			.addQueryParameter("nsfw", "true")
			.addQueryParameter("q", Mal.searchQuery(query))
			.build()
		val resp = callJson(authedBuilder().url(url).get().build())
		return resp.arr("data").orEmpty().mapNotNull { el ->
			val node = (el as? JsonObject)?.obj("node") ?: return@mapNotNull null
			val id = node.long("id") ?: return@mapNotNull null
			ScrobblerManga(
				id = id,
				name = node.str("title").orEmpty(),
				altName = null,
				cover = node.obj("main_picture")?.str("large"),
				url = Mal.webMangaUrl(id),
				isBestMatch = node.str("title").equals(query, true),
			)
		}
	}

	override suspend fun getMangaInfo(remoteId: Long): ScrobblerMangaInfo {
		val resp = callJson(mangaRequest(remoteId))
		return ScrobblerMangaInfo(
			id = resp.long("id") ?: remoteId,
			name = resp.str("title").orEmpty(),
			cover = resp.obj("main_picture")?.str("large").orEmpty(),
			url = Mal.webMangaUrl(remoteId),
			descriptionHtml = resp.str("synopsis").orEmpty(),
		)
	}

	override suspend fun getState(remoteId: Long): ScrobblingInfo? {
		val resp = callJson(mangaRequest(remoteId))
		val listStatus = resp.obj("my_list_status") ?: return null
		return resp.toInfo(remoteId, listStatus)
	}

	override suspend fun updateProgress(
		remoteId: Long,
		chapter: Int?,
		status: ScrobblingStatus?,
		rating: Float?,
		comment: String?,
	): ScrobblingInfo {
		val body = okhttp3.FormBody.Builder().apply {
			if (chapter != null) add("num_chapters_read", chapter.toString())
			remoteStatus(status)?.let { add("status", it) }
			if (status != null) add(Mal.IS_REREADING, NyoraTrackingStatus.valueOf(status.name).malRereading.toString())
			if (rating != null) add("score", (rating * 10f).toInt().coerceIn(0, 10).toString())
			if (comment != null) add("comments", comment)
		}.build()
		val listStatus = callJson(
			authedBuilder().url(Mal.API_URL + Mal.listStatusPath(remoteId)).method(Mal.UPDATE_LIST_STATUS_METHOD, body).build(),
		)
		val info = getMangaInfo(remoteId)
		return ScrobblingInfo(
			service = service,
			rateId = remoteId,
			remoteId = remoteId,
			status = malStatus(listStatus),
			chapter = listStatus.int("num_chapters_read") ?: 0,
			rating = ((listStatus.float("score") ?: 0f) / 10f).coerceIn(0f, 1f),
			comment = listStatus.str("comments"),
			title = info.name,
			coverUrl = info.cover,
			description = info.descriptionHtml,
			url = info.url,
		)
	}

	private fun JsonObject.toInfo(remoteId: Long, listStatus: JsonObject) = ScrobblingInfo(
		service = service,
		rateId = remoteId,
		remoteId = remoteId,
		status = malStatus(listStatus),
		chapter = listStatus.int("num_chapters_read") ?: 0,
		rating = ((listStatus.float("score") ?: 0f) / 10f).coerceIn(0f, 1f),
		comment = listStatus.str("comments"),
		title = str("title").orEmpty(),
		coverUrl = obj("main_picture")?.str("large"),
		description = str("synopsis"),
		url = Mal.webMangaUrl(remoteId),
	)

	private fun mangaRequest(remoteId: Long): Request = authedBuilder().url(
		(Mal.API_URL + Mal.mangaPath(remoteId)).toHttpUrl().newBuilder()
			.addQueryParameter("fields", Mal.MANGA_FIELDS).build(),
	).get().build()
}
