package app.nyora.compat.time

import platform.Foundation.NSCalendar
import platform.Foundation.NSCalendarIdentifierGregorian
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSLocale
import platform.Foundation.NSRecursiveLock

private val compatLock = NSRecursiveLock()

internal fun <T> platformLocked(block: () -> T): T {
    compatLock.lock()
    try {
        return block()
    } finally {
        compatLock.unlock()
    }
}

/** Java's root-locale symbols (CLDR root as the JDK ships it: abbreviated English names). */
private val ROOT_SYMBOLS = DateSymbols(
    months = DateSymbols.ENGLISH.shortMonths,
    shortMonths = DateSymbols.ENGLISH.shortMonths,
    weekdays = DateSymbols.ENGLISH.shortWeekdays,
    shortWeekdays = DateSymbols.ENGLISH.shortWeekdays,
    amPm = listOf("AM", "PM"),
    firstDayOfWeek = 1,
    minimalDaysInFirstWeek = 1,
)

/**
 * The locale's CLDR names from Foundation (ICU), the same data source the JDK reads. Java takes week
 * rules from the region and uses Sunday/1 for a language-only locale, so only a tag with a region
 * asks Foundation for them.
 */
internal fun platformDateSymbols(tag: String): DateSymbols? {
    if (tag.isEmpty()) return ROOT_SYMBOLS
    val identifier = tag.replace('-', '_')
    val locale = NSLocale(localeIdentifier = identifier)
    val formatter = NSDateFormatter().apply { this.locale = locale }
    @Suppress("UNCHECKED_CAST")
    fun strings(value: List<*>?): List<String>? = (value as? List<String>)?.takeIf { it.isNotEmpty() }
    val months = strings(formatter.monthSymbols) ?: return null
    val shortMonths = strings(formatter.shortMonthSymbols) ?: return null
    val weekdays = strings(formatter.weekdaySymbols) ?: return null
    val shortWeekdays = strings(formatter.shortWeekdaySymbols) ?: return null
    val hasRegion = tag.contains('-')
    var firstDay = 1
    var minDays = 1
    if (hasRegion) {
        val calendar = NSCalendar(calendarIdentifier = NSCalendarIdentifierGregorian)
        calendar.locale = locale
        firstDay = calendar.firstWeekday.toInt()
        minDays = calendar.minimumDaysInFirstWeek.toInt()
    }
    return DateSymbols(
        months = months,
        shortMonths = shortMonths,
        weekdays = weekdays,
        shortWeekdays = shortWeekdays,
        amPm = listOf(formatter.AMSymbol, formatter.PMSymbol),
        firstDayOfWeek = firstDay,
        minimalDaysInFirstWeek = minDays,
    )
}
