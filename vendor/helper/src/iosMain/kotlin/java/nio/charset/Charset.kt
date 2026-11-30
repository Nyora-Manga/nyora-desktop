package java.nio.charset

class Charset internal constructor(private val name: String) {
    fun name(): String = name
    fun displayName(): String = name
    override fun toString(): String = name
    override fun equals(other: Any?): Boolean = other is Charset && other.name.equals(name, ignoreCase = true)
    override fun hashCode(): Int = name.uppercase().hashCode()

    companion object {
        fun forName(name: String): Charset = Charset(name.uppercase())
    }
}

object StandardCharsets {
    val UTF_8 = Charset("UTF-8")
    val ISO_8859_1 = Charset("ISO-8859-1")
    val US_ASCII = Charset("US-ASCII")
    val UTF_16 = Charset("UTF-16")
}
