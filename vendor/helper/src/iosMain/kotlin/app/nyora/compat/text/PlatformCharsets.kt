package app.nyora.compat.text

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.CoreFoundation.CFStringConvertEncodingToNSStringEncoding
import platform.CoreFoundation.CFStringConvertIANACharSetNameToEncoding
import platform.CoreFoundation.CFStringRef
import platform.CoreFoundation.kCFStringEncodingInvalidId
import platform.Foundation.CFBridgingRelease
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSData
import platform.Foundation.NSString
import platform.Foundation.create
import platform.Foundation.dataUsingEncoding
import platform.posix.memcpy

@OptIn(ExperimentalForeignApi::class)
private fun nsEncoding(name: String): ULong? {
    @Suppress("CAST_NEVER_SUCCEEDS")
    val cf = CFBridgingRetain(name as NSString)
    try {
        @Suppress("UNCHECKED_CAST")
        val enc = CFStringConvertIANACharSetNameToEncoding(cf as CFStringRef?)
        if (enc == kCFStringEncodingInvalidId) return null
        return CFStringConvertEncodingToNSStringEncoding(enc)
    } finally {
        CFBridgingRelease(cf)
    }
}

/** Decodes with Foundation's converters (GBK, Big5, Shift_JIS, EUC-KR, windows-125x …). */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
internal fun platformDecode(bytes: ByteArray, name: String): String? {
    val encoding = nsEncoding(name) ?: return null
    val data = if (bytes.isEmpty()) NSData() else bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()) }
    return NSString.create(data = data, encoding = encoding)?.toString()
}

@OptIn(ExperimentalForeignApi::class)
internal fun platformEncode(s: String, name: String): ByteArray? {
    val encoding = nsEncoding(name) ?: return null
    @Suppress("CAST_NEVER_SUCCEEDS")
    val data = (s as NSString).dataUsingEncoding(encoding, allowLossyConversion = true) ?: return null
    val out = ByteArray(data.length.toInt())
    if (out.isNotEmpty()) out.usePinned { memcpy(it.addressOf(0), data.bytes, data.length) }
    return out
}
