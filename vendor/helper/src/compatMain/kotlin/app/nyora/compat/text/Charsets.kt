package app.nyora.compat.text

/** new String(bytes, charset) for the charsets source sites use; others go to the platform. */
fun decodeCharset(bytes: ByteArray, name: String): String = when (normalize(name)) {
    "UTF-8" -> bytes.decodeToString()
    "ISO-8859-1" -> CharArray(bytes.size) { (bytes[it].toInt() and 0xff).toChar() }.concatToString()
    "US-ASCII" -> CharArray(bytes.size) { bytes[it].toInt().let { b -> if (b in 0..127) b.toChar() else '\uFFFD' } }.concatToString()
    else -> platformDecode(bytes, name) ?: bytes.decodeToString()
}

/** String.getBytes(charset): unmappable characters become '?', as Java's encoder replaces them. */
fun encodeCharset(s: String, name: String): ByteArray = when (normalize(name)) {
    "UTF-8" -> app.nyora.compat.net.utf8WithReplacement(s)
    "ISO-8859-1" -> ByteArray(s.length) { s[it].code.let { c -> if (c <= 0xff) c.toByte() else '?'.code.toByte() } }
    "US-ASCII" -> ByteArray(s.length) { s[it].code.let { c -> if (c <= 0x7f) c.toByte() else '?'.code.toByte() } }
    else -> platformEncode(s, name) ?: app.nyora.compat.net.utf8WithReplacement(s)
}

/** The charset named by a Content-Type header, or null. */
fun charsetFromContentType(contentType: String?): String? {
    if (contentType == null) return null
    val m = Regex("charset\\s*=\\s*\"?([^\";\\s]+)", RegexOption.IGNORE_CASE).find(contentType) ?: return null
    return m.groupValues[1]
}

private fun normalize(name: String): String = when (name.uppercase().replace('_', '-')) {
    "UTF-8", "UTF8" -> "UTF-8"
    "ISO-8859-1", "ISO8859-1", "LATIN1", "ISO-LATIN-1", "8859-1" -> "ISO-8859-1"
    "US-ASCII", "ASCII" -> "US-ASCII"
    else -> name.uppercase()
}
