package app.nyora.data.engine

import app.nyora.compat.text.decodeCharset
import app.nyora.compat.text.encodeCharset
import app.nyora.compat.text.javaFormat
import java.nio.charset.Charset
import java.util.Locale

/*
 * The handful of Kotlin/JVM standard-library calls the engines make that Kotlin/Native lacks. They
 * are package-level here, in the engines' own package, so the engine sources compile unchanged.
 */

internal inline fun <R> synchronized(@Suppress("UNUSED_PARAMETER") lock: Any, noinline block: () -> R): R =
    app.nyora.compat.time.platformLocked(block)

internal object Charsets {
    val UTF_8: Charset = java.nio.charset.StandardCharsets.UTF_8
    val ISO_8859_1: Charset = java.nio.charset.StandardCharsets.ISO_8859_1
    val US_ASCII: Charset = java.nio.charset.StandardCharsets.US_ASCII
}

internal fun String.toByteArray(charset: Charset): ByteArray = encodeCharset(this, charset.name())
internal fun ByteArray.toString(charset: Charset): String = decodeCharset(this, charset.name())
internal fun String(bytes: ByteArray, charset: Charset): String = decodeCharset(bytes, charset.name())
internal fun String(bytes: ByteArray, offset: Int, length: Int, charset: Charset): String =
    decodeCharset(bytes.copyOfRange(offset, offset + length), charset.name())

internal fun String.lowercase(@Suppress("UNUSED_PARAMETER") locale: Locale): String = lowercase()
internal fun String.uppercase(@Suppress("UNUSED_PARAMETER") locale: Locale): String = uppercase()

internal fun Char.uppercase(locale: Locale): String = toString().uppercase(locale)
internal fun Char.titlecase(@Suppress("UNUSED_PARAMETER") locale: Locale): String = titlecase()

/** kotlin.jvm.Volatile: on Kotlin/Native the same annotation lives in kotlin.concurrent. */
internal typealias Volatile = kotlin.concurrent.Volatile

/** java.util.Map.putIfAbsent, a member on the JVM. */
internal fun <K, V> MutableMap<K, V>.putIfAbsent(key: K, value: V): V? {
    val existing = get(key)
    if (existing == null) put(key, value)
    return existing
}

internal fun String.format(vararg args: Any?): String = javaFormat(this, args)

internal object System {
    fun currentTimeMillis(): Long = app.nyora.compat.time.currentTimeMillisCompat()
}
