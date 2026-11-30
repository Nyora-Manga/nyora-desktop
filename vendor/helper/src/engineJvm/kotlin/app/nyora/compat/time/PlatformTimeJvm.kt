package app.nyora.compat.time

import java.text.DateFormatSymbols
import java.util.Calendar
import java.util.Locale

private val jvmCompatLock = Any()

internal fun <T> platformLocked(block: () -> T): T = synchronized(jvmCompatLock) { block() }

/** On the JVM the compat formatter reads the JDK's own symbols, so parity tests isolate the parse logic. */
internal fun platformDateSymbols(tag: String): DateSymbols? {
    val locale = Locale.forLanguageTag(tag)
    val symbols = DateFormatSymbols.getInstance(locale)
    val calendar = Calendar.getInstance(locale)
    return DateSymbols(
        months = symbols.months.take(12),
        shortMonths = symbols.shortMonths.take(12),
        weekdays = symbols.weekdays.drop(1),
        shortWeekdays = symbols.shortWeekdays.drop(1),
        amPm = symbols.amPmStrings.toList(),
        firstDayOfWeek = calendar.firstDayOfWeek,
        minimalDaysInFirstWeek = calendar.minimalDaysInFirstWeek,
    )
}
