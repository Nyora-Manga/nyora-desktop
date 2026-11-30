package javax.crypto

import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ULongVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.CoreCrypto.CCCrypt
import platform.CoreCrypto.kCCAlgorithmAES
import platform.CoreCrypto.kCCDecrypt
import platform.CoreCrypto.kCCEncrypt
import platform.CoreCrypto.kCCOptionPKCS7Padding
import platform.CoreCrypto.kCCSuccess

class BadPaddingException(message: String) : Exception(message)

/** javax.crypto.Cipher for AES/CBC with PKCS5Padding or NoPadding over CommonCrypto. */
@OptIn(ExperimentalForeignApi::class)
class Cipher private constructor(private val padding: Boolean) {
    private var mode = 0
    private var key = ByteArray(0)
    private var iv = ByteArray(16)

    fun init(opmode: Int, key: SecretKeySpec, params: IvParameterSpec) {
        mode = opmode
        this.key = key.encoded
        this.iv = params.iv
    }

    fun doFinal(input: ByteArray): ByteArray {
        if (!padding && input.size % 16 != 0) throw IllegalArgumentException("Input length not multiple of 16 bytes")
        val out = ByteArray(input.size + 16)
        val moved = memScoped {
            val outMoved = alloc<ULongVar>()
            val status = key.usePinned { k ->
                iv.usePinned { v ->
                    (if (input.isEmpty()) ByteArray(1) else input).usePinned { inp ->
                        out.usePinned { o ->
                            CCCrypt(
                                (if (mode == DECRYPT_MODE) kCCDecrypt else kCCEncrypt).convert(),
                                kCCAlgorithmAES.convert(),
                                (if (padding) kCCOptionPKCS7Padding else 0u).convert(),
                                k.addressOf(0), key.size.convert(),
                                v.addressOf(0),
                                inp.addressOf(0), input.size.convert(),
                                o.addressOf(0), out.size.convert(),
                                outMoved.ptr,
                            )
                        }
                    }
                }
            }
            if (status != kCCSuccess) throw BadPaddingException("CommonCrypto status $status")
            outMoved.value.toInt()
        }
        return out.copyOf(moved)
    }

    companion object {
        const val ENCRYPT_MODE = 1
        const val DECRYPT_MODE = 2

        fun getInstance(transformation: String): Cipher = when (transformation.uppercase()) {
            "AES/CBC/PKCS5PADDING", "AES/CBC/PKCS7PADDING" -> Cipher(true)
            "AES/CBC/NOPADDING" -> Cipher(false)
            else -> throw IllegalArgumentException("Cipher $transformation is not available on iOS")
        }
    }
}
