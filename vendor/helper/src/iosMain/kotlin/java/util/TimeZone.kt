package java.util

import app.nyora.compat.time.JavaTimeZoneCompat

class TimeZone private constructor(internal val compat: JavaTimeZoneCompat) {
    val id: String get() = compat.id
    val iD: String get() = compat.id
    val rawOffset: Int get() = compat.offsetAt(app.nyora.compat.time.currentTimeMillisCompat())

    fun getOffset(date: Long): Int = compat.offsetAt(date)

    override fun equals(other: Any?): Boolean = other is TimeZone && other.compat == compat
    override fun hashCode(): Int = compat.hashCode()
    override fun toString(): String = compat.id

    companion object {
        fun getTimeZone(id: String): TimeZone = TimeZone(JavaTimeZoneCompat.of(id))
        fun getDefault(): TimeZone = TimeZone(JavaTimeZoneCompat.systemDefault())
        internal fun wrap(compat: JavaTimeZoneCompat): TimeZone = TimeZone(compat)
    }
}
