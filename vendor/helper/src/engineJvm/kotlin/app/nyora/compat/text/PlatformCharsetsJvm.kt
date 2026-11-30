package app.nyora.compat.text

import java.nio.charset.Charset

internal fun platformDecode(bytes: ByteArray, name: String): String? =
    runCatching { String(bytes, Charset.forName(name)) }.getOrNull()

internal fun platformEncode(s: String, name: String): ByteArray? =
    runCatching { s.toByteArray(Charset.forName(name)) }.getOrNull()
