package java.util

import app.nyora.compat.time.CalendarField
import app.nyora.compat.time.DateSymbolsProvider
import app.nyora.compat.time.JavaCalendarCompat
import app.nyora.compat.time.currentTimeMillisCompat

/** java.util.Calendar (always a lenient Gregorian calendar, as Calendar.getInstance() returns). */
open class Calendar internal constructor(private val compat: JavaCalendarCompat) {

    var timeInMillis: Long
        get() = compat.timeInMillis
        set(value) { compat.timeInMillis = value }

    var time: Date
        get() = Date(compat.timeInMillis)
        set(value) { compat.timeInMillis = value.time }

    var timeZone: TimeZone
        get() = TimeZone.wrap(compat.timeZone)
        set(value) { compat.timeZone = value.compat }

    val firstDayOfWeek: Int get() = compat.firstDayOfWeek

    fun get(field: Int): Int = compat.get(field)
    fun set(field: Int, value: Int) = compat.set(field, value)
    fun set(year: Int, month: Int, date: Int) = compat.set(year, month, date)
    fun set(year: Int, month: Int, date: Int, hourOfDay: Int, minute: Int) = compat.set(year, month, date, hourOfDay, minute)
    fun set(year: Int, month: Int, date: Int, hourOfDay: Int, minute: Int, second: Int) =
        compat.set(year, month, date, hourOfDay, minute, second)
    fun add(field: Int, amount: Int) = compat.add(field, amount)
    fun clear() = compat.clear()

    companion object {
        const val ERA = CalendarField.ERA
        const val YEAR = CalendarField.YEAR
        const val MONTH = CalendarField.MONTH
        const val WEEK_OF_YEAR = CalendarField.WEEK_OF_YEAR
        const val WEEK_OF_MONTH = CalendarField.WEEK_OF_MONTH
        const val DATE = CalendarField.DAY_OF_MONTH
        const val DAY_OF_MONTH = CalendarField.DAY_OF_MONTH
        const val DAY_OF_YEAR = CalendarField.DAY_OF_YEAR
        const val DAY_OF_WEEK = CalendarField.DAY_OF_WEEK
        const val DAY_OF_WEEK_IN_MONTH = CalendarField.DAY_OF_WEEK_IN_MONTH
        const val AM_PM = CalendarField.AM_PM
        const val HOUR = CalendarField.HOUR
        const val HOUR_OF_DAY = CalendarField.HOUR_OF_DAY
        const val MINUTE = CalendarField.MINUTE
        const val SECOND = CalendarField.SECOND
        const val MILLISECOND = CalendarField.MILLISECOND
        const val ZONE_OFFSET = CalendarField.ZONE_OFFSET
        const val DST_OFFSET = CalendarField.DST_OFFSET

        const val JANUARY = 0; const val FEBRUARY = 1; const val MARCH = 2; const val APRIL = 3
        const val MAY = 4; const val JUNE = 5; const val JULY = 6; const val AUGUST = 7
        const val SEPTEMBER = 8; const val OCTOBER = 9; const val NOVEMBER = 10; const val DECEMBER = 11
        const val SUNDAY = 1; const val MONDAY = 2; const val TUESDAY = 3; const val WEDNESDAY = 4
        const val THURSDAY = 5; const val FRIDAY = 6; const val SATURDAY = 7
        const val AM = 0; const val PM = 1

        fun getInstance(): Calendar = getInstance(TimeZone.getDefault(), Locale.getDefault())
        fun getInstance(zone: TimeZone): Calendar = getInstance(zone, Locale.getDefault())
        fun getInstance(locale: Locale): Calendar = getInstance(TimeZone.getDefault(), locale)
        fun getInstance(zone: TimeZone, locale: Locale): Calendar =
            Calendar(JavaCalendarCompat(zone.compat, DateSymbolsProvider.forTag(locale.symbolsTag()), currentTimeMillisCompat()))
    }
}
