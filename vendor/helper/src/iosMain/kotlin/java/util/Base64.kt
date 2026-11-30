package java.util

import kotlin.io.encoding.Base64 as KBase64
import kotlin.io.encoding.ExperimentalEncodingApi

/** java.util.Base64 basic, URL and MIME codecs over kotlin.io.encoding.Base64. */
@OptIn(ExperimentalEncodingApi::class)
object Base64 {
    class Decoder internal constructor(private val codec: KBase64, private val mime: Boolean) {
        fun decode(src: String): ByteArray = decode(src.encodeToByteArray())

        fun decode(src: ByteArray): ByteArray {
            val input = if (mime) src.filter { isAlphabet(it.toInt().toChar()) || it.toInt().toChar() == '=' }.toByteArray() else src
            return try {
                codec.decode(input)
            } catch (e: IllegalArgumentException) {
                throw IllegalArgumentException(e.message, e)
            }
        }

        private fun isAlphabet(c: Char) = c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == '+' || c == '/'
    }

    class Encoder internal constructor(private val codec: KBase64, private val padded: Boolean) {
        fun encode(src: ByteArray): ByteArray = encodeToString(src).encodeToByteArray()

        fun encodeToString(src: ByteArray): String {
            val s = codec.encode(src)
            return if (padded) s else s.trimEnd('=')
        }

        fun withoutPadding(): Encoder = Encoder(codec, false)
    }

    private val basic = KBase64.Default.withPadding(KBase64.PaddingOption.PRESENT_OPTIONAL)
    private val url = KBase64.UrlSafe.withPadding(KBase64.PaddingOption.PRESENT_OPTIONAL)

    fun getDecoder(): Decoder = Decoder(basic, false)
    fun getUrlDecoder(): Decoder = Decoder(url, false)
    fun getMimeDecoder(): Decoder = Decoder(basic, true)
    fun getEncoder(): Encoder = Encoder(KBase64.Default, true)
    fun getUrlEncoder(): Encoder = Encoder(KBase64.UrlSafe, true)
}
