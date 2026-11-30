package app.nyora.data.engine

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup

/*
 * The JVM APIs the engines call, written the way the engines write them. The file lives in the
 * engines' package and compiles twice: on the JVM against the real java.*, org.json, Jsoup and
 * OkHttp; on iOS against the shims in src/iosMain. Each case renders its results as text, and the
 * golden file holds what the JVM printed, so the iOS run proves the shims answer the same.
 */
object JavaApiCases {
    private fun guard(block: () -> Any?): String = try {
        block().toString()
    } catch (e: Exception) {
        "!" + e::class.simpleName
    }

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

    private val utc: TimeZone = TimeZone.getTimeZone("UTC")

    private fun parse(pattern: String, locale: Locale, text: String): String = guard {
        SimpleDateFormat(pattern, locale).apply { timeZone = utc }.parse(text)?.time
    }

    val cases: Map<String, () -> String> = linkedMapOf(
        // SimpleDateFormat: patterns and locales from the catalogue, in UTC.
        "date.iso" to { parse("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.ROOT, "2025-03-04T05:06:07.890+02:00") },
        "date.iso.z" to { parse("yyyy-MM-dd'T'HH:mm:ss", Locale.US, "2024-12-31T23:59:59Z") },
        "date.slash" to { parse("dd/MM/yyyy", Locale.ROOT, "07/08/2023") },
        "date.slash.short" to { parse("dd/MM/yy", Locale.ROOT, "07/08/23") },
        "date.mmm.en" to { parse("MMM d, yyyy", Locale.ENGLISH, "Sep 5, 2024") },
        "date.mmmm.en" to { parse("MMMM d, yyyy", Locale.US, "February 29, 2024") },
        "date.mmmm.en.case" to { parse("MMMM dd, yyyy", Locale.US, "JANUARY 02, 2020") },
        "date.mmmm.es" to { parse("d 'de' MMMM 'de' yyyy", Locale.forLanguageTag("es"), "3 de marzo de 2022") },
        "date.mmm.es" to { parse("MMM d, yyyy", Locale.forLanguageTag("es"), "ene 9, 2021") },
        "date.mmmm.pt" to { parse("dd 'de' MMMMM 'de' yyyy", Locale.forLanguageTag("pt-BR"), "15 de junho de 2023") },
        "date.mmmm.fr" to { parse("d MMMM yyyy", Locale.FRENCH, "1 juillet 2021") },
        "date.mmmm.tr" to { parse("MMMM d, yyyy", Locale.forLanguageTag("tr"), "Ocak 12, 2024") },
        "date.mmmm.id" to { parse("MMMM d, yyyy", Locale.forLanguageTag("id"), "Agustus 17, 2024") },
        "date.ja" to { parse("yyyy年M月d日", Locale.JAPANESE, "2023年11月5日") },
        "date.time" to { parse("dd.MM.yyyy HH:mm", Locale.ROOT, "24.12.2022 18:30") },
        "date.ampm" to { parse("MM/dd/yyyy hh:mm a", Locale.US, "01/15/2024 03:45 PM") },
        "date.lenient.day" to { parse("dd/MM/yyyy", Locale.ROOT, "32/01/2024") },
        "date.trailing" to { parse("yyyy-MM-dd", Locale.ROOT, "2024-05-06 extra") },
        "date.bad" to { parse("yyyy-MM-dd", Locale.ROOT, "yesterday") },
        "date.week.year" to { parse("YYYY-MM-dd", Locale.US, "2024-02-10") },
        "date.mm.minutes" to { parse("dd/mm/yyyy", Locale.ROOT, "05/07/2021") },
        "date.format" to {
            guard { SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss", Locale.US).apply { timeZone = utc }.format(java.util.Date(1700000000123L)) }
        },
        // Calendar arithmetic as the relative-date parsers use it.
        "calendar.add" to {
            guard {
                val c = Calendar.getInstance(utc)
                c.timeInMillis = 1709164800000L // 2024-02-29
                c.add(Calendar.YEAR, 1)
                val a = c.timeInMillis
                c.add(Calendar.MONTH, -13)
                c.add(Calendar.DAY_OF_MONTH, 3)
                c.add(Calendar.HOUR, -5)
                "$a ${c.timeInMillis} ${c.get(Calendar.DAY_OF_WEEK)}"
            }
        },
        "calendar.set" to {
            guard {
                val c = Calendar.getInstance(utc)
                c.timeInMillis = 1700000000000L
                c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
                c.set(2021, 0, 31)
                c.add(Calendar.MONTH, 1)
                c.timeInMillis
            }
        },
        // URLEncoder / URLDecoder.
        "url.encode" to { guard { URLEncoder.encode("a b+c&d=é/ü?*~.-_", "UTF-8") } },
        "url.encode.cjk" to { guard { URLEncoder.encode("ワンピース 1", "UTF-8") } },
        "url.decode" to { guard { URLDecoder.decode("a+b%20c%2B%E3%83%AF", "UTF-8") } },
        "url.decode.bad" to { guard { URLDecoder.decode("100%", "UTF-8") } },
        // java.net.URI.
        "uri.resolve" to { guard { URI("https://ex.com/a/b/c?x=1#f").resolve("../d/./e?y=2").toString() } },
        "uri.resolve.abs" to { guard { URI("https://ex.com/a/b").resolve("//cdn.ex.com/i.png").toString() } },
        "uri.resolve.query" to { guard { URI("https://ex.com/a/b").resolve("?p=2").toString() } },
        "uri.parts" to { guard { URI("https://user@sub.ex.com:8443/p%20q/r?k=v%26w#frag").let { "${it.scheme}|${it.host}|${it.port}|${it.path}|${it.rawPath}|${it.query}|${it.rawQuery}|${it.fragment}" } } },
        "uri.underscore.host" to { guard { URI("https://my_site.ex.com/x").host } },
        "uri.bad" to { guard { URI("https://ex.com/a b") } },
        // org.json.
        "json.roundtrip" to {
            guard {
                val o = JSONObject("""{"b":1,"a":[1,2.50,"x",null,true],"c":{"z":"q\/r","y":1e3},"d":"0012","e":12345678901234}""")
                "${o} ${o.keys().asSequence().toList()} ${o.optString("e")} ${o.optInt("d")} ${o.optString("missing", "def")} ${o.optString("missing", null)}"
            }
        },
        "json.coerce" to {
            guard {
                val o = JSONObject("""{"n":"12","f":"1.5","b":"true","s":3.0,"big":9007199254740993}""")
                "${o.getInt("n")} ${o.getDouble("f")} ${o.getBoolean("b")} ${o.getString("s")} ${o.getLong("big")} ${o.optJSONArray("n")}"
            }
        },
        "json.array" to { guard { JSONArray("""[{"k":1},"s",3,[]]""").let { "${it.length()} ${it.optJSONObject(0)} ${it.optString(1)} ${it.optInt(2)} ${it}" } } },
        "json.error" to { guard { JSONObject("{bad") } },
        "json.put" to { guard { JSONObject().put("x", 1).put("y", "é\n\"").put("z", JSONArray().put(1.25)).toString() } },
        // Jsoup.
        "jsoup.select" to {
            guard {
                val doc = Jsoup.parse(
                    """<html><body><div class="list"><a href="/m/1" title="One &amp; Two">One</a><a href="m/2">Two <b>bold</b></a></div><img data-src=" //cdn.ex.com/c.jpg "><script>var x = 1;</script></body></html>""",
                    "https://ex.com/base/",
                )
                val links = doc.select("div.list > a").map { "${it.attr("abs:href")}|${it.text()}|${it.attr("title")}" }
                "$links ${doc.selectFirst("img")?.attr("abs:data-src")} ${doc.select("script").first()?.data()} ${doc.select("a:contains(Two)").size}"
            }
        },
        "jsoup.text" to { guard { Jsoup.parse("<p>a&nbsp;b <br> c\n\n d</p><p>e</p>").body().text() } },
        "jsoup.fragment" to { guard { Jsoup.parseBodyFragment("<li>1</li><li>2</li>").select("li").eachText() } },
        // Base64.
        "base64" to {
            guard {
                val raw = "héllo?>".toByteArray(Charsets.UTF_8)
                "${Base64.getEncoder().encodeToString(raw)} ${Base64.getUrlEncoder().withoutPadding().encodeToString(raw)} ${String(Base64.getDecoder().decode("aOlsbG8/Pg=="), Charsets.UTF_8)}"
            }
        },
        // Digests, HMAC and AES/CBC.
        "digest" to {
            guard {
                val input = "nyora".toByteArray(Charsets.UTF_8)
                "${hex(MessageDigest.getInstance("MD5").digest(input))} ${hex(MessageDigest.getInstance("SHA-256").digest(input))}"
            }
        },
        "hmac" to {
            guard {
                val mac = Mac.getInstance("HmacSHA256")
                mac.init(SecretKeySpec("key".toByteArray(Charsets.UTF_8), "HmacSHA256"))
                hex(mac.doFinal("The quick brown fox".toByteArray(Charsets.UTF_8)))
            }
        },
        "aes" to {
            guard {
                val key = SecretKeySpec("0123456789abcdef".toByteArray(Charsets.UTF_8), "AES")
                val iv = IvParameterSpec("fedcba9876543210".toByteArray(Charsets.UTF_8))
                val enc = Cipher.getInstance("AES/CBC/PKCS5Padding").apply { init(Cipher.ENCRYPT_MODE, key, iv) }
                    .doFinal("secret page list".toByteArray(Charsets.UTF_8))
                val dec = Cipher.getInstance("AES/CBC/PKCS5Padding").apply { init(Cipher.DECRYPT_MODE, key, iv) }.doFinal(enc)
                "${Base64.getEncoder().encodeToString(enc)} ${String(dec, Charsets.UTF_8)}"
            }
        },
        // Charsets, String.format, ByteBuffer.
        "charset.latin1" to { guard { String(byteArrayOf(0x63, 0x61, 0x66, 0xE9.toByte()), Charsets.ISO_8859_1) } },
        "charset.utf8.bad" to { guard { String(byteArrayOf(0x61, 0xC3.toByte(), 0x28), Charsets.UTF_8) } },
        "format" to { guard { "%s|%5d|%-4s|%05.2f|%x|%X|%%|%,d".format("a", 42, "b", 3.14159, 255, 3054, 1234567) } },
        "lowercase.locale" to { guard { "TITLE İ".lowercase(Locale.ROOT) + "|" + "straße".uppercase(Locale.ROOT) } },
        "bytebuffer" to {
            guard {
                val b = ByteBuffer.wrap(byteArrayOf(0, 0, 1, 2, -1, -1, -1, -2, 9, 8, 7))
                val i = b.int
                val j = b.int
                val dst = ByteArray(2)
                b.get(dst)
                "$i $j ${dst.toList()} ${b.remaining()}"
            }
        },
        // OkHttp's HttpUrl.
        "httpurl" to {
            guard {
                val base = "https://ex.com/".toHttpUrlOrNull()!!
                val r = base.resolve("/reader/abc-123.html?x=a b#f")
                "${r} ${r?.host} ${r?.port} ${base.resolve("http://other:8080/x")} ${"ftp://x".toHttpUrlOrNull()}"
            }
        },
    )
}
