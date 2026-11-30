package com.nyora.hasan72341.shared.scrobbling

import com.nyora.hasan72341.shared.scrobbling.NyoraTrackerContract.AniList
import com.nyora.hasan72341.shared.scrobbling.NyoraTrackerContract.Mal
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The helper's AniList and MAL clients against the generated tracker contract
 * (NyoraTrackerContract.kt, from nyora-engine/sync/nyora-tracker.schema.json): each operation sends
 * exactly the contract's document or endpoint and parses a recorded response. No network.
 */
class TrackerContractClientTest {

    private class Recorded(val method: String, val url: String, val body: String, val authorization: String?)

    /** Answers every call with the next canned body and records what was sent. */
    private class FakeHttp(vararg bodies: String) : Interceptor {
        val calls = mutableListOf<Recorded>()
        private val queue = ArrayDeque(bodies.toList())
        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            val body = request.body?.let { b -> Buffer().also { b.writeTo(it) }.readUtf8() }.orEmpty()
            calls += Recorded(request.method, request.url.toString(), body, request.header("Authorization"))
            return Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(queue.removeFirst().toResponseBody("application/json".toMediaType())).build()
        }
        fun client(): OkHttpClient = OkHttpClient.Builder().addInterceptor(this).build()
    }

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private fun Recorded.graphql(): JsonObject = json(body)
    private fun Recorded.query(): String = graphql()["query"]!!.jsonPrimitive.content
    private fun Recorded.variables(): JsonObject = graphql()["variables"]!!.jsonObject
    private fun tokens() = InMemoryScrobblerTokenStore(accessToken = "fixture-token")

    // ── AniList ─────────────────────────────────────────────────────────────

    @Test
    fun aniListViewerSendsTheContractDocument() = runBlocking {
        val http = FakeHttp("""{"data":{"Viewer":{"id":42,"name":"Fixture","avatar":{"medium":"https://s4.anilist.co/a.png"},"mediaListOptions":{"scoreFormat":"POINT_10"}}}}""")
        val user = AniListScrobbler(tokens(), http.client()).loadUser()
        val call = http.calls.single()
        assertEquals(AniList.GRAPHQL_URL, call.url.trimEnd('/'))
        assertEquals("POST", call.method)
        assertEquals(AniList.VIEWER.document, call.query())
        assertEquals(JsonObject(emptyMap()), call.variables())
        assertEquals("Bearer fixture-token", call.authorization)
        assertEquals(ScrobblerUser(42, "Fixture", "https://s4.anilist.co/a.png", ScrobblerService.ANILIST), user)
    }

    @Test
    fun aniListSearchSendsVariablesUnauthenticated() = runBlocking {
        val http = FakeHttp("""{"data":{"Page":{"media":[{"id":30013,"title":{"userPreferred":"One Piece","native":"ワンピース"},"description":"d","status":"RELEASING","format":"MANGA","coverImage":{"medium":"https://s4.anilist.co/c.jpg"},"siteUrl":"https://anilist.co/manga/30013","mediaListEntry":null}]}}}""")
        val results = AniListScrobbler(tokens(), http.client()).search("one piece", offset = 10)
        val call = http.calls.single()
        assertEquals(AniList.SEARCH.document, call.query())
        assertEquals(json("""{"search":"one piece","page":2,"perPage":10,"sort":["SEARCH_MATCH"]}"""), call.variables())
        assertNull(call.authorization, "AniList rejects a public read carrying a stale token")
        assertEquals(listOf(ScrobblerManga(30013, "One Piece", "ワンピース", "https://s4.anilist.co/c.jpg", "https://anilist.co/manga/30013", true)), results)
    }

    @Test
    fun aniListStateReadsTheMediaListEntry() = runBlocking {
        val http = FakeHttp("""{"data":{"Media":{"id":30013,"title":{"userPreferred":"One Piece","native":null},"description":"<b>d</b>","status":"RELEASING","format":"MANGA","chapters":null,"volumes":null,"coverImage":{"medium":"m.jpg","large":"l.jpg"},"siteUrl":"https://anilist.co/manga/30013","mediaListEntry":{"id":777,"mediaId":30013,"status":"REPEATING","score":85,"userScore":8.5,"progress":12,"progressVolumes":null,"notes":"n","startedAt":{"year":null,"month":null,"day":null},"completedAt":{"year":null,"month":null,"day":null}}}}}""")
        val state = AniListScrobbler(tokens(), http.client()).getState(30013)!!
        val call = http.calls.single()
        assertEquals(AniList.MEDIA.document, call.query())
        assertEquals(json("""{"id":30013}"""), call.variables())
        assertEquals("Bearer fixture-token", call.authorization)
        assertEquals(777, state.rateId)
        assertEquals(ScrobblingStatus.RE_READING, state.status)
        assertEquals(12, state.chapter)
        assertEquals(0.85f, state.rating)
        assertEquals("n", state.comment)
        assertEquals("l.jpg", state.coverUrl)
        assertEquals("One Piece", state.title)
    }

    @Test
    fun aniListSaveSendsOnlyTheChangedFields() = runBlocking {
        val http = FakeHttp(
            """{"data":{"SaveMediaListEntry":{"id":777,"mediaId":30013,"status":"CURRENT","score":70,"userScore":7,"progress":13,"progressVolumes":null,"notes":null,"startedAt":{"year":2026,"month":1,"day":2},"completedAt":{"year":null,"month":null,"day":null}}}}""",
            """{"data":{"Media":{"id":30013,"title":{"userPreferred":"One Piece"},"description":"d","coverImage":{"large":"l.jpg"},"siteUrl":"https://anilist.co/manga/30013","mediaListEntry":null}}}""",
        )
        val state = AniListScrobbler(tokens(), http.client()).updateProgress(30013, chapter = 13, status = ScrobblingStatus.READING, rating = 0.7f)
        val save = http.calls[0]
        assertEquals(AniList.SAVE_ENTRY.document, save.query())
        assertEquals(json("""{"mediaId":30013,"progress":13,"status":"CURRENT","scoreRaw":70}"""), save.variables())
        assertEquals(AniList.MEDIA.document, http.calls[1].query())
        assertNull(http.calls[1].authorization)
        assertEquals(ScrobblingStatus.READING, state.status)
        assertEquals(13, state.chapter)
        assertEquals(0.7f, state.rating)
        assertEquals("One Piece", state.title)
    }

    @Test
    fun aniListOAuthUsesTheContractUrls() = runBlocking {
        val http = FakeHttp(
            """{"access_token":"a","refresh_token":"r","token_type":"Bearer","expires_in":1}""",
            """{"data":{"Viewer":{"id":1,"name":"F","avatar":{"medium":null},"mediaListOptions":{"scoreFormat":"POINT_100"}}}}""",
        )
        val scrobbler = AniListScrobbler(InMemoryScrobblerTokenStore(), http.client())
        assertTrue(scrobbler.oauthUrl.startsWith(AniList.OAUTH_AUTHORIZE_URL + "?client_id="))
        withAniListSecret("fixture-secret") { scrobbler.authorize("code") }
        assertEquals(AniList.OAUTH_TOKEN_URL, http.calls[0].url)
        assertTrue("grant_type=authorization_code" in http.calls[0].body)
        assertTrue("client_secret=fixture-secret" in http.calls[0].body)
        assertEquals(AniList.VIEWER.document, http.calls[1].query())
    }

    private suspend fun <T> withAniListSecret(value: String?, block: suspend () -> T): T {
        val key = ScrobblerService.ANILIST.secretKey!!.property
        val previous = System.getProperty(key)
        if (value == null) System.clearProperty(key) else System.setProperty(key, value)
        return try { block() } finally {
            if (previous == null) System.clearProperty(key) else System.setProperty(key, previous)
        }
    }

    // ── MyAnimeList ─────────────────────────────────────────────────────────

    @Test
    fun malMeAndSearchUseTheContractEndpoints() = runBlocking {
        val http = FakeHttp(
            """{"id":9,"name":"fixture","picture":"https://cdn.myanimelist.net/p.jpg"}""",
            """{"data":[{"node":{"id":13,"title":"One Piece","main_picture":{"medium":"m.jpg","large":"l.jpg"}}}],"paging":{}}""",
        )
        val mal = MalScrobbler(tokens(), http.client())
        assertEquals(ScrobblerUser(9, "fixture", "https://cdn.myanimelist.net/p.jpg", ScrobblerService.MAL), mal.loadUser())
        assertEquals(Mal.API_URL + Mal.ME_PATH, http.calls[0].url)
        val long = "x".repeat(80)
        val results = mal.search(long, offset = 20)
        val url = okhttp3.HttpUrl.Builder().scheme("https").host("api.myanimelist.net").addPathSegments("v2/manga")
            .addQueryParameter("offset", "20").addQueryParameter("nsfw", "true").addQueryParameter("q", long.take(Mal.SEARCH_QUERY_MAX_LENGTH)).build()
        assertEquals(url.toString(), http.calls[1].url)
        assertEquals(listOf(ScrobblerManga(13, "One Piece", null, "l.jpg", "https://myanimelist.net/manga/13", false)), results)
    }

    @Test
    fun malStateReadsReReadingFromIsRereading() = runBlocking {
        val http = FakeHttp("""{"id":13,"title":"One Piece","main_picture":{"medium":"m.jpg","large":"l.jpg"},"synopsis":"s","status":"currently_publishing","media_type":"manga","start_date":"1997-07-22","num_volumes":0,"num_chapters":0,"my_list_status":{"status":"reading","is_rereading":true,"num_volumes_read":0,"num_chapters_read":40,"score":8,"updated_at":"2026-01-01T00:00:00+00:00","comments":"c"}}""")
        val state = MalScrobbler(tokens(), http.client()).getState(13)!!
        val call = http.calls.single()
        assertEquals("GET", call.method)
        assertEquals("${Mal.API_URL}${Mal.mangaPath(13)}?fields=${Mal.MANGA_FIELDS.replace(",", "%2C")}", call.url)
        assertEquals(ScrobblingStatus.RE_READING, state.status)
        assertEquals(40, state.chapter)
        assertEquals(0.8f, state.rating)
        assertEquals("c", state.comment)
        assertEquals("One Piece", state.title)
        assertEquals("l.jpg", state.coverUrl)
    }

    @Test
    fun malUpdatePatchesTheListStatusWithIsRereading() = runBlocking {
        val http = FakeHttp(
            """{"status":"reading","is_rereading":true,"num_volumes_read":0,"num_chapters_read":41,"score":9,"updated_at":"2026-01-01T00:00:00+00:00","priority":0,"num_times_reread":0,"reread_value":0,"tags":[],"comments":""}""",
            """{"id":13,"title":"One Piece","main_picture":{"large":"l.jpg"},"synopsis":"s"}""",
        )
        val state = MalScrobbler(tokens(), http.client()).updateProgress(13, chapter = 41, status = ScrobblingStatus.RE_READING, rating = 0.9f)
        val update = http.calls[0]
        assertEquals(Mal.UPDATE_LIST_STATUS_METHOD, update.method)
        assertEquals("PATCH", update.method)
        assertEquals(Mal.API_URL + Mal.listStatusPath(13), update.url)
        assertEquals("num_chapters_read=41&status=reading&is_rereading=true&score=9", update.body)
        assertTrue(update.body.split('&').all { it.substringBefore('=') in Mal.UPDATE_LIST_STATUS_FORM })
        assertEquals(ScrobblingStatus.RE_READING, state.status)
        assertEquals(41, state.chapter)
        assertEquals(0.9f, state.rating)
    }

    @Test
    fun malOAuthUsesTheContractUrls() = runBlocking {
        val http = FakeHttp(
            """{"access_token":"a","refresh_token":"r","token_type":"Bearer","expires_in":1}""",
            """{"id":9,"name":"fixture"}""",
        )
        val mal = MalScrobbler(InMemoryScrobblerTokenStore(), http.client())
        assertTrue(mal.oauthUrl.startsWith(Mal.OAUTH_AUTHORIZE_URL + "?response_type=code"))
        mal.authorize("code")
        assertEquals(Mal.OAUTH_TOKEN_URL, http.calls[0].url)
        assertEquals(Mal.API_URL + Mal.ME_PATH, http.calls[1].url)
    }

}
