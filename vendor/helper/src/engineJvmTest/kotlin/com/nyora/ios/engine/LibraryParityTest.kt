package com.nyora.ios.engine

import app.nyora.compat.net.JsoupUrl
import app.nyora.compat.net.OkHttpUrlCompat
import com.fleeksoft.ksoup.Ksoup
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Request
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.jsoup.Jsoup

/**
 * The libraries the iOS build swaps in, checked against the ones the JVM engine uses, on the JVM
 * where both are available: Ksoup against Jsoup over every recorded page, and the OkHttp URL, form
 * and body-decoding port against OkHttp itself.
 */
class LibraryParityTest {
    @Test
    fun ksoupParsesRecordedPagesLikeJsoup() {
        val root = File(fixtureRoot(), "fixtures")
        val pages = root.walk().filter { it.name.endsWith(".body") && it.length() in 1..3_000_000 }
            .filter { f -> f.readText().let { it.contains("<html", true) || it.contains("<body", true) } }
            .toList()
        check(pages.size >= 10) { "only ${pages.size} recorded HTML pages" }
        val failures = mutableListOf<String>()
        for (page in pages) {
            val html = page.readText()
            val base = "https://example.org/dir/page.html"
            val j = Jsoup.parse(html, base)
            val k = Ksoup.parse(html, base)
            fun check(what: String, a: Any?, b: Any?) {
                if (a == b) return
                val detail = if (a is List<*> && b is List<*> && a.size == b.size) {
                    val i = a.indices.first { a[it] != b[it] }
                    "[$i] jsoup <${a[i]}> ksoup <${b[i]}>"
                } else "jsoup: ${a.toString().take(300)}\n  ksoup: ${b.toString().take(300)}"
                failures += "${page.parentFile.name}/${page.name} $what: $detail"
            }
            check("title", j.title(), k.title())
            check("text", j.body().text(), k.body().text())
            for (q in QUERIES) {
                check("select($q) size", j.select(q).size, k.select(q).size)
                // The iOS engines resolve through JsoupUrl (see JsoupUrlCompat), not Ksoup's absUrl.
                check("select($q) hrefs", j.select(q).map { it.attr("abs:href") + "|" + it.attr("abs:src") }, k.select(q).map { ksoupAbs(it, "href") + "|" + ksoupAbs(it, "src") })
                check("select($q) text", j.select(q).map { it.text() }, k.select(q).map { it.text() })
            }
            check("scripts", j.select("script").map { it.data().length }, k.select("script").map { it.data().length })
        }
        if (failures.isNotEmpty()) fail("${failures.size} differences over ${pages.size} pages\n" + failures.take(25).joinToString("\n"))
    }

    private fun ksoupAbs(e: com.fleeksoft.ksoup.nodes.Element, key: String): String =
        if (e.hasAttr(key)) JsoupUrl.resolve(e.baseUri(), e.attr(key)) else ""

    @Test
    fun absoluteUrlsResolveLikeJsoup() {
        val bases = listOf("https://ex.com/a/b/c.html?q=1#f", "https://ex.com", "http://ex.com:8080/dir/", "https://user@ex.com/x", "not a url", "")
        val links = mutableSetOf(
            "", " https://ex.com/x ", "\tpage.html\n", "//cdn.ex.com/i.png", "//pin.com/b/?url=Ch 05%20x", "?p=2", "#top", "../../../up",
            "./a/./b/../c", "/abs/path", "javascript:;", "mailto:a@b.c", "tel:+123", "https://uypicosun@gmail.com", "http://@x",
            "HTTPS://EX.COM/Up", "https:rel", "data:image/gif;base64,R0lG", "a b c", "https://ex.com:99999/", "https://[::1]:80/v6",
            "https://ex.com/a?b?c#d#e", "url:https://ex.com/u", "ftp://f.ex.com/", "file:///etc/x", "foo:bar", "//", "///triple",
            "https://ex.com/ünï", "..", ".", "/..", "/./x", "https://host_name.ex.com/", "http://ex.com\\back",
        )
        val root = File(fixtureRoot(), "fixtures")
        root.walk().filter { it.name.endsWith(".body") }.forEach { f ->
            Regex("(?:href|src)=\"([^\"]{0,300})\"").findAll(f.readText()).forEach { links += it.groupValues[1] }
        }
        var compared = 0
        val failures = mutableListOf<String>()
        for (base in bases) for (link in links) {
            compared++
            val expected = org.jsoup.internal.StringUtil.resolve(base, link)
            val actual = JsoupUrl.resolve(base, link)
            if (expected != actual) failures += "<$base> + <$link>: jsoup <$expected> port <$actual>"
        }
        if (failures.isNotEmpty()) fail("${failures.size} of $compared differ\n" + failures.take(30).joinToString("\n"))
    }

    @Test
    fun urlCanonicalizationMatchesOkHttp() {
        for (url in URLS) {
            val expected = runCatching { Request.Builder().url(url).build().url.toString() }
            val actual = runCatching { OkHttpUrlCompat.canonicalUrl(url) }
            assertEquals(expected.getOrNull(), actual.getOrNull(), url)
            assertEquals(expected.isFailure, actual.isFailure, url)
        }
    }

    @Test
    fun relativeResolutionMatchesOkHttp() {
        val base = "https://ex.com/a/b/c?q=1#f"
        for (link in listOf("d", "../d", "/x/y", "//cdn.ex.com/i.png", "?p=2", "#g", "", "http://other.com", ".", "..", "a b", "./%2e/x")) {
            assertEquals(base.toHttpUrl().resolve(link)?.toString(), OkHttpUrlCompat.parseOrNull(base)!!.resolve(link)?.toString(), link)
        }
    }

    @Test
    fun formBodyMatchesOkHttp() {
        val fields = linkedMapOf("action" to "manga_get_chapters", "q" to "a b+c&d=é/~*", "empty" to "", "ü ber" to "!'()")
        val body = FormBody.Builder().apply { fields.forEach { (k, v) -> add(k, v) } }.build()
        val buffer = Buffer().also(body::writeTo)
        assertEquals(buffer.readUtf8(), OkHttpUrlCompat.formBody(fields))
    }

    @Test
    fun bodyDecodingMatchesOkHttp() {
        val cases = listOf(
            "héllo".toByteArray(Charsets.UTF_8) to "text/html; charset=utf-8",
            "héllo".toByteArray(Charsets.ISO_8859_1) to "text/html; charset=ISO-8859-1",
            "héllo".toByteArray(charset("windows-1252")) to "text/html; charset=windows-1252",
            "日本".toByteArray(charset("Shift_JIS")) to "text/html; charset=Shift_JIS",
            (byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "bom".toByteArray()) to "text/html; charset=ISO-8859-1",
            "plain".toByteArray() to "",
            "x".toByteArray() to "text/html; charset=nonsense",
        )
        for ((bytes, type) in cases) {
            val expected = bytes.toResponseBody(type.toMediaTypeOrNull()).string()
            assertEquals(expected, DeviceEngineContext.okHttpBodyString(bytes, type.ifEmpty { null }), type)
        }
    }

    companion object {
        private val QUERIES = listOf("a[href]", "img", "div > a", "li:has(a)", "h1, h2, h3", "[class*=chapter] a", "meta[property]")
        private val URLS = listOf(
            "https://Ex.COM/a b/c?q=x y&r=é#frag ment",
            "http://ex.com:80/x/../y/./z",
            "https://ex.com:443",
            "https://ex.com/%7Euser/%zz?a=%41",
            "https://ex.com/path?x=1+2&y=[]|{}\"'",
            "HTTPS://user:p@ss@ex.com/",
            "https://ex.com/\\back\\slash",
            "  https://ex.com/trim  ",
            "https://ex.com/ワンピース?q=日本",
            "https://my_site.ex.com/",
            "ftp://ex.com/",
            "ex.com/no-scheme",
            "https://ex.com:99999/",
            "https://[::1]:8080/v6",
            "wss://ex.com/socket",
            "https://ex.com/a\tb\nc",
            "https://ex.com/#%23 x",
        )
    }
}
