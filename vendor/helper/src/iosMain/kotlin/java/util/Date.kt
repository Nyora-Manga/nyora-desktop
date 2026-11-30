package java.util

/** java.util.Date: an instant in epoch milliseconds. */
class Date(var time: Long) : Comparable<Date> {
    constructor() : this(app.nyora.compat.time.currentTimeMillisCompat())

    fun before(other: Date): Boolean = time < other.time
    fun after(other: Date): Boolean = time > other.time
    override fun compareTo(other: Date): Int = time.compareTo(other.time)
    override fun equals(other: Any?): Boolean = other is Date && other.time == time
    override fun hashCode(): Int = (time xor (time ushr 32)).toInt()
    override fun toString(): String = "Date($time)"
}
