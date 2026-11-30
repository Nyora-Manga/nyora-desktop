package java.security

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.usePinned
import platform.CoreCrypto.CC_MD5
import platform.CoreCrypto.CC_MD5_DIGEST_LENGTH
import platform.CoreCrypto.CC_SHA1
import platform.CoreCrypto.CC_SHA1_DIGEST_LENGTH
import platform.CoreCrypto.CC_SHA256
import platform.CoreCrypto.CC_SHA256_DIGEST_LENGTH

class NoSuchAlgorithmException(message: String) : Exception(message)

/** java.security.MessageDigest for MD5, SHA-1 and SHA-256 over CommonCrypto (one-shot over the buffered input). */
@OptIn(ExperimentalForeignApi::class)
class MessageDigest private constructor(val algorithm: String) {
    private var buffer = ByteArray(0)

    fun update(input: ByteArray) { buffer += input }
    fun update(input: Byte) { buffer += input }
    fun update(input: ByteArray, offset: Int, len: Int) { buffer += input.copyOfRange(offset, offset + len) }
    fun reset() { buffer = ByteArray(0) }

    fun digest(input: ByteArray): ByteArray {
        update(input)
        return digest()
    }

    fun digest(): ByteArray {
        val data = buffer
        buffer = ByteArray(0)
        return memScoped {
            val length = when (algorithm) {
                "MD5" -> CC_MD5_DIGEST_LENGTH
                "SHA-1" -> CC_SHA1_DIGEST_LENGTH
                else -> CC_SHA256_DIGEST_LENGTH
            }
            val out = allocArray<UByteVar>(length)
            val src = if (data.isEmpty()) ByteArray(1) else data
            src.usePinned { pinned ->
                when (algorithm) {
                    "MD5" -> CC_MD5(pinned.addressOf(0), data.size.convert(), out)
                    "SHA-1" -> CC_SHA1(pinned.addressOf(0), data.size.convert(), out)
                    else -> CC_SHA256(pinned.addressOf(0), data.size.convert(), out)
                }
            }
            ByteArray(length) { out[it].toByte() }
        }
    }

    companion object {
        fun getInstance(algorithm: String): MessageDigest = when (algorithm.uppercase()) {
            "MD5" -> MessageDigest("MD5")
            "SHA-1", "SHA1", "SHA" -> MessageDigest("SHA-1")
            "SHA-256", "SHA256" -> MessageDigest("SHA-256")
            else -> throw NoSuchAlgorithmException("$algorithm MessageDigest not available")
        }
    }
}
