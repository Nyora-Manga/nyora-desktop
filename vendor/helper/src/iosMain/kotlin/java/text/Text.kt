package java.text

import app.nyora.compat.time.JavaDateFormatCompat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class ParseException(message: String?, val errorOffset: Int) : Exception(message)

abstract class DateFormat {
    abstract fun parse(source: String): Date
    abstract fun format(date: Date): String
    abstract var timeZone: TimeZone
    abstract var isLenient: Boolean
}

/** java.text.SimpleDateFormat over app.nyora.compat.time.JavaDateFormatCompat. */
class SimpleDateFormat(pattern: String, locale: Locale) : DateFormat() {
    constructor(pattern: String) : this(pattern, Locale.getDefault())

    private val compat = JavaDateFormatCompat(pattern, locale.symbolsTag())

    override fun parse(source: String): Date {
        val millis = compat.parse(source) ?: throw ParseException("Unparseable date: \"$source\"", 0)
        return Date(millis)
    }

    override fun format(date: Date): String = compat.format(date.time)

    override var timeZone: TimeZone
        get() = TimeZone.wrap(compat.timeZone)
        set(value) { compat.timeZone = value.compat }

    override var isLenient: Boolean
        get() = compat.isLenient
        set(value) { compat.isLenient = value }

    fun set2DigitYearStart(startDate: Date) = compat.set2DigitYearStart(startDate.time)
}
