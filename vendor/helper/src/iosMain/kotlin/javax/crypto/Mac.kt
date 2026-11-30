package javax.crypto

import javax.crypto.spec.SecretKeySpec
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.CoreCrypto.CCHmac
import platform.CoreCrypto.kCCHmacAlgMD5
import platform.CoreCrypto.kCCHmacAlgSHA1
import platform.CoreCrypto.kCCHmacAlgSHA256
import platform.CoreCrypto.kCCHmacAlgSHA384
import platform.CoreCrypto.kCCHmacAlgSHA512

/** javax.crypto.Mac for the HMAC family over CommonCrypto's CCHmac. */
@OptIn(ExperimentalForeignApi::class)
class Mac private constructor(private val algorithm: UInt, private val length: Int) {
    private var key: ByteArray? = null
    private var buffer = ByteArray(0)

    fun init(key: SecretKeySpec) {
        this.key = key.encoded
        buffer = ByteArray(0)
    }

    fun update(input: ByteArray) {
        buffer += input
    }

    fun doFinal(input: ByteArray): ByteArray {
        update(input)
        return doFinal()
    }

    fun doFinal(): ByteArray {
        val k = checkNotNull(key) { "MAC not initialized" }
        val out = ByteArray(length)
        val data = buffer
        buffer = ByteArray(0)
        k.usePinned { kp ->
            data.usePinned { dp ->
                out.usePinned { op ->
                    CCHmac(
                        algorithm,
                        if (k.isEmpty()) null else kp.addressOf(0), k.size.convert(),
                        if (data.isEmpty()) null else dp.addressOf(0), data.size.convert(),
                        op.addressOf(0),
                    )
                }
            }
        }
        return out
    }

    companion object {
        fun getInstance(algorithm: String): Mac = when (algorithm.uppercase()) {
            "HMACMD5" -> Mac(kCCHmacAlgMD5, 16)
            "HMACSHA1" -> Mac(kCCHmacAlgSHA1, 20)
            "HMACSHA256" -> Mac(kCCHmacAlgSHA256, 32)
            "HMACSHA384" -> Mac(kCCHmacAlgSHA384, 48)
            "HMACSHA512" -> Mac(kCCHmacAlgSHA512, 64)
            else -> throw java.security.NoSuchAlgorithmException("Algorithm $algorithm not available")
        }
    }
}
