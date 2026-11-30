package java.nio

class BufferUnderflowException : RuntimeException()

/** A big-endian read-only java.nio.ByteBuffer over a byte array: the relative getters only. */
class ByteBuffer private constructor(private val bytes: ByteArray) {
    private var position = 0

    fun position(): Int = position
    fun remaining(): Int = bytes.size - position
    fun hasRemaining(): Boolean = position < bytes.size

    private fun take(n: Int): Int {
        if (bytes.size - position < n) throw BufferUnderflowException()
        val p = position
        position += n
        return p
    }

    val int: Int get() = getInt()
    val long: Long get() = getLong()
    val short: Short get() = getShort()
    fun get(): Byte = bytes[take(1)]

    fun get(dst: ByteArray): ByteBuffer {
        val p = take(dst.size)
        bytes.copyInto(dst, 0, p, p + dst.size)
        return this
    }

    fun getInt(): Int {
        val p = take(4)
        return ((bytes[p].toInt() and 0xff) shl 24) or ((bytes[p + 1].toInt() and 0xff) shl 16) or
            ((bytes[p + 2].toInt() and 0xff) shl 8) or (bytes[p + 3].toInt() and 0xff)
    }

    fun getShort(): Short {
        val p = take(2)
        return (((bytes[p].toInt() and 0xff) shl 8) or (bytes[p + 1].toInt() and 0xff)).toShort()
    }

    fun getLong(): Long {
        val p = take(8)
        var v = 0L
        for (i in 0 until 8) v = (v shl 8) or (bytes[p + i].toLong() and 0xff)
        return v
    }

    companion object {
        fun wrap(array: ByteArray): ByteBuffer = ByteBuffer(array)
    }
}
