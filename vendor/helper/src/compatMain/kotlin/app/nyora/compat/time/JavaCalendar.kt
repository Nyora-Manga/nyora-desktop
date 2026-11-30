package app.nyora.compat.time

import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.offsetAt

/*
 * java.util.GregorianCalendar arithmetic for the engines' date handling, without the Julian
 * cutover (every engine date is after 1582): lenient field resolution by set order (stamps), the
 * HashMap-free civil-date math, wall-time to UTC conversion with Java's choice in DST overlaps, and
 * Calendar.add with its day-pinning and offset-change adjustment.
 */

/** Calendar field ids, numbered as java.util.Calendar numbers them. */
object CalendarField {
    const val ERA = 0
    const val YEAR = 1
    const val MONTH = 2
    const val WEEK_OF_YEAR = 3
    const val WEEK_OF_MONTH = 4
    const val DAY_OF_MONTH = 5
    const val DAY_OF_YEAR = 6
    const val DAY_OF_WEEK = 7
    const val DAY_OF_WEEK_IN_MONTH = 8
    const val AM_PM = 9
    const val HOUR = 10
    const val HOUR_OF_DAY = 11
    const val MINUTE = 12
    const val SECOND = 13
    const val MILLISECOND = 14
    const val ZONE_OFFSET = 15
    const val DST_OFFSET = 16
    const val FIELD_COUNT = 17
}

/** Locale data the format and calendar need: CLDR names and week rules. */
class DateSymbols(
    /** 12 full month names (format form), January first. */
    val months: List<String>,
    val shortMonths: List<String>,
    /** 7 names, Sunday first. */
    val weekdays: List<String>,
    val shortWeekdays: List<String>,
    val amPm: List<String>,
    /** java.util.Calendar numbering: 1 = Sunday, 2 = Monday. */
    val firstDayOfWeek: Int,
    val minimalDaysInFirstWeek: Int,
) {
    companion object {
        val ENGLISH = DateSymbols(
            months = listOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"),
            shortMonths = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"),
            weekdays = listOf("Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday"),
            shortWeekdays = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"),
            amPm = listOf("AM", "PM"),
            firstDayOfWeek = 2,
            minimalDaysInFirstWeek = 1,
        )
    }
}

/**
 * Where locale symbols come from: Foundation on iOS, java.text in the JVM tests. Each platform's
 * compilation supplies `platformDateSymbols` and `platformLocked` (src/iosMain, src/engineJvm).
 */
object DateSymbolsProvider {
    private val cache = HashMap<String, DateSymbols>()

    fun forTag(tag: String): DateSymbols = platformLocked {
        cache.getOrPut(tag) { platformDateSymbols(tag) ?: DateSymbols.ENGLISH }
    }
}

internal object Civil {
    const val ONE_DAY = 86_400_000L

    fun floorDiv(a: Long, b: Long): Long = Math2.floorDiv(a, b)
    fun floorMod(a: Long, b: Long): Long = Math2.floorMod(a, b)

    /** Days from 1970-01-01 to y-m-d (proleptic Gregorian, month 1-12). */
    fun daysFromCivil(y0: Long, m: Int, d: Int): Long {
        val y = if (m <= 2) y0 - 1 else y0
        val era = floorDiv(y, 400)
        val yoe = y - era * 400
        val mp = (m + 9) % 12
        val doy = (153 * mp + 2) / 5 + d - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146097 + doe - 719468
    }

    /** (year, month 1-12, day) for days since the epoch. */
    fun civilFromDays(z0: Long): Triple<Long, Int, Int> {
        val z = z0 + 719468
        val era = floorDiv(z, 146097)
        val doe = z - era * 146097
        val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
        val y = yoe + era * 400
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val d = (doy - (153 * mp + 2) / 5 + 1).toInt()
        val m = (if (mp < 10) mp + 3 else mp - 9).toInt()
        return Triple(if (m <= 2) y + 1 else y, m, d)
    }

    fun isLeap(y: Long): Boolean = (y % 4 == 0L && y % 100 != 0L) || y % 400 == 0L

    fun monthLength(y: Long, month0: Int): Int = when (month0) {
        1 -> if (isLeap(y)) 29 else 28
        3, 5, 8, 10 -> 30
        else -> 31
    }

    /** 1 = Sunday … 7 = Saturday. */
    fun dayOfWeek(epochDay: Long): Int = (floorMod(epochDay + 4, 7) + 1).toInt()
}

internal object Math2 {
    fun floorDiv(a: Long, b: Long): Long {
        val q = a / b
        return if ((a % b != 0L) && ((a xor b) < 0)) q - 1 else q
    }

    fun floorMod(a: Long, b: Long): Long = a - floorDiv(a, b) * b
}

/** java.util.TimeZone: an id and its rules; unknown ids become GMT, as in Java. */
class JavaTimeZoneCompat private constructor(val id: String, internal val zone: TimeZone) {
    /** Offset from UTC in milliseconds at [utcMillis]. */
    fun offsetAt(utcMillis: Long): Int = zone.offsetAt(Instant.fromEpochMilliseconds(utcMillis)).totalSeconds * 1000

    /**
     * Java's ZoneInfo.getOffsetsByWall: the offset of the latest transition whose wall time (its
     * instant plus the offset after it) is at or before [wallMillis]. A wall time in a DST gap keeps
     * the earlier offset (the result moves forward); one in an overlap takes the later instant.
     * Assumes at most one transition within a day of the wall time, as every real zone has.
     */
    fun offsetForWall(wallMillis: Long): Int {
        val before = offsetAt(wallMillis - 26 * 3_600_000L)
        val after = offsetAt(wallMillis + 26 * 3_600_000L)
        if (before == after) return offsetAt(wallMillis - before)
        return if (offsetAt(wallMillis - after) == after) after else before
    }

    override fun toString(): String = id
    override fun equals(other: Any?): Boolean = other is JavaTimeZoneCompat && other.id == id
    override fun hashCode(): Int = id.hashCode()

    companion object {
        val UTC = JavaTimeZoneCompat("UTC", TimeZone.UTC)

        fun of(id: String): JavaTimeZoneCompat {
            if (id == "UTC") return UTC
            if (id == "GMT") return JavaTimeZoneCompat("GMT", TimeZone.UTC)
            customOffset(id)?.let { return it }
            return try {
                JavaTimeZoneCompat(id, TimeZone.of(id))
            } catch (_: Exception) {
                JavaTimeZoneCompat("GMT", TimeZone.UTC)
            }
        }

        fun systemDefault(): JavaTimeZoneCompat {
            val zone = TimeZone.currentSystemDefault()
            return JavaTimeZoneCompat(zone.id, zone)
        }

        fun fixed(offsetMillis: Int): JavaTimeZoneCompat {
            val sign = if (offsetMillis < 0) '-' else '+'
            val abs = kotlin.math.abs(offsetMillis) / 60_000
            val id = "GMT$sign${(abs / 60).toString().padStart(2, '0')}:${(abs % 60).toString().padStart(2, '0')}"
            return JavaTimeZoneCompat(id, TimeZone.of("UTC$sign${(abs / 60).toString().padStart(2, '0')}:${(abs % 60).toString().padStart(2, '0')}"))
        }

        /** "GMT+5", "GMT+05:30", "GMT-0800" — Java's custom ids. */
        private fun customOffset(id: String): JavaTimeZoneCompat? {
            if (!id.startsWith("GMT") || id.length <= 3) return null
            val m = Regex("^GMT([+-])(\\d{1,2})(?::?(\\d{2}))?$").find(id) ?: return null
            val hours = m.groupValues[2].toInt()
            val minutes = m.groupValues[3].ifEmpty { "0" }.toInt()
            if (hours > 23 || minutes > 59) return null
            val total = (hours * 60 + minutes) * 60_000 * if (m.groupValues[1] == "-") -1 else 1
            return fixed(total)
        }
    }
}

/**
 * The field state of a lenient GregorianCalendar: values plus the order they were set in, resolved
 * the way GregorianCalendar.computeTime resolves them.
 */
class CalendarFields(
    var zone: JavaTimeZoneCompat,
    private val symbols: DateSymbols,
) {
    private val values = IntArray(CalendarField.FIELD_COUNT)
    private val stamps = IntArray(CalendarField.FIELD_COUNT)
    private var nextStamp = MINIMUM_USER_STAMP

    fun clear() {
        values.fill(0)
        stamps.fill(UNSET)
        nextStamp = MINIMUM_USER_STAMP
    }

    fun set(field: Int, value: Int) {
        values[field] = value
        stamps[field] = nextStamp++
    }

    fun isSet(field: Int): Boolean = stamps[field] != UNSET

    fun get(field: Int): Int = values[field]

    /** All fields computed from an instant (stamp COMPUTED), like Calendar.complete(). */
    fun setFromMillis(millis: Long) {
        val offset = zone.offsetAt(millis)
        val local = millis + offset
        val day = Civil.floorDiv(local, Civil.ONE_DAY)
        val timeOfDay = (local - day * Civil.ONE_DAY).toInt()
        val (y, m, d) = Civil.civilFromDays(day)
        val jan1 = Civil.daysFromCivil(y, 1, 1)
        values[CalendarField.ERA] = 1
        values[CalendarField.YEAR] = y.toInt()
        values[CalendarField.MONTH] = m - 1
        values[CalendarField.DAY_OF_MONTH] = d
        values[CalendarField.DAY_OF_YEAR] = (day - jan1 + 1).toInt()
        values[CalendarField.DAY_OF_WEEK] = Civil.dayOfWeek(day)
        values[CalendarField.DAY_OF_WEEK_IN_MONTH] = (d - 1) / 7 + 1
        values[CalendarField.WEEK_OF_YEAR] = weekOfYear(y, day)
        values[CalendarField.WEEK_OF_MONTH] = weekNumber(Civil.daysFromCivil(y, m, 1), day)
        values[CalendarField.HOUR_OF_DAY] = timeOfDay / 3_600_000
        values[CalendarField.AM_PM] = if (values[CalendarField.HOUR_OF_DAY] >= 12) 1 else 0
        values[CalendarField.HOUR] = values[CalendarField.HOUR_OF_DAY] % 12
        values[CalendarField.MINUTE] = timeOfDay / 60_000 % 60
        values[CalendarField.SECOND] = timeOfDay / 1000 % 60
        values[CalendarField.MILLISECOND] = timeOfDay % 1000
        val raw = zone.offsetAt(millis)
        values[CalendarField.ZONE_OFFSET] = raw
        values[CalendarField.DST_OFFSET] = 0
        stamps.fill(COMPUTED)
        nextStamp = MINIMUM_USER_STAMP
    }

    /** GregorianCalendar.computeTime for a lenient calendar. */
    fun computeMillis(): Long {
        var year = if (isSet(CalendarField.YEAR)) values[CalendarField.YEAR].toLong() else EPOCH_YEAR
        val dowStamp = stamps[CalendarField.DAY_OF_WEEK]
        val monthStamp = stamps[CalendarField.MONTH]
        var domStamp = stamps[CalendarField.DAY_OF_MONTH]
        var womStamp = aggregate(stamps[CalendarField.WEEK_OF_MONTH], dowStamp)
        var dowimStamp = aggregate(stamps[CalendarField.DAY_OF_WEEK_IN_MONTH], dowStamp)
        val doyStamp = stamps[CalendarField.DAY_OF_YEAR]
        var woyStamp = aggregate(stamps[CalendarField.WEEK_OF_YEAR], dowStamp)
        var best = maxOf(domStamp, womStamp, dowimStamp, doyStamp, woyStamp)
        if (best == UNSET) {
            womStamp = stamps[CalendarField.WEEK_OF_MONTH]
            dowimStamp = maxOf(stamps[CalendarField.DAY_OF_WEEK_IN_MONTH], dowStamp)
            woyStamp = stamps[CalendarField.WEEK_OF_YEAR]
            best = maxOf(womStamp, dowimStamp, woyStamp)
            if (best == UNSET) {
                domStamp = monthStamp
                best = domStamp
            }
        }

        // Time of day.
        val hodStamp = stamps[CalendarField.HOUR_OF_DAY]
        val hourStamp = aggregate(stamps[CalendarField.HOUR], stamps[CalendarField.AM_PM])
        var hourBest = maxOf(hourStamp, hodStamp)
        if (hourBest == UNSET) hourBest = maxOf(stamps[CalendarField.HOUR], stamps[CalendarField.AM_PM])
        var timeOfDay = 0L
        if (hourBest != UNSET) {
            if (hourBest == hodStamp) {
                timeOfDay += values[CalendarField.HOUR_OF_DAY]
            } else {
                timeOfDay += values[CalendarField.HOUR]
                if (stamps[CalendarField.AM_PM] != UNSET) timeOfDay += 12L * values[CalendarField.AM_PM]
            }
        }
        timeOfDay = timeOfDay * 60 + values[CalendarField.MINUTE]
        timeOfDay = timeOfDay * 60 + values[CalendarField.SECOND]
        timeOfDay = timeOfDay * 1000 + values[CalendarField.MILLISECOND]
        var fixed = timeOfDay / Civil.ONE_DAY
        timeOfDay %= Civil.ONE_DAY
        while (timeOfDay < 0) {
            timeOfDay += Civil.ONE_DAY
            fixed--
        }

        val useMonth = best == domStamp ||
            (best == womStamp && stamps[CalendarField.WEEK_OF_MONTH] >= stamps[CalendarField.WEEK_OF_YEAR]) ||
            (best == dowimStamp && stamps[CalendarField.DAY_OF_WEEK_IN_MONTH] >= stamps[CalendarField.WEEK_OF_YEAR])
        if (useMonth) {
            var month = values[CalendarField.MONTH].toLong()
            if (month > 11 || month < 0) {
                year += Civil.floorDiv(month, 12)
                month = Civil.floorMod(month, 12)
            }
            val firstOfMonth = Civil.daysFromCivil(year, month.toInt() + 1, 1)
            fixed += if (best == domStamp) {
                firstOfMonth + (if (isSet(CalendarField.DAY_OF_MONTH)) values[CalendarField.DAY_OF_MONTH] - 1 else 0)
            } else if (best == womStamp && stamps[CalendarField.WEEK_OF_MONTH] >= stamps[CalendarField.DAY_OF_WEEK_IN_MONTH]) {
                val dow = if (dowStamp != UNSET) values[CalendarField.DAY_OF_WEEK] else symbols.firstDayOfWeek
                weekStart(firstOfMonth) + 7L * (values[CalendarField.WEEK_OF_MONTH] - 1) + dayOffset(dow)
            } else {
                val dow = if (dowStamp != UNSET) values[CalendarField.DAY_OF_WEEK] else symbols.firstDayOfWeek
                val dowim = if (stamps[CalendarField.DAY_OF_WEEK_IN_MONTH] != UNSET) values[CalendarField.DAY_OF_WEEK_IN_MONTH] else 1
                if (dowim > 0) {
                    val firstDow = firstOfMonth + Civil.floorMod((dow - Civil.dayOfWeek(firstOfMonth)).toLong(), 7)
                    firstDow + 7L * (dowim - 1)
                } else {
                    val lastDay = firstOfMonth + Civil.monthLength(year, month.toInt()) - 1
                    val lastDow = lastDay - Civil.floorMod((Civil.dayOfWeek(lastDay) - dow).toLong(), 7)
                    lastDow + 7L * (dowim + 1)
                }
            }
        } else {
            val jan1 = Civil.daysFromCivil(year, 1, 1)
            fixed += if (best == doyStamp) {
                jan1 + values[CalendarField.DAY_OF_YEAR] - 1
            } else {
                val dow = if (dowStamp != UNSET) values[CalendarField.DAY_OF_WEEK] else symbols.firstDayOfWeek
                week1Start(year) + 7L * (values[CalendarField.WEEK_OF_YEAR] - 1) + dayOffset(dow)
            }
        }

        val wall = fixed * Civil.ONE_DAY + timeOfDay
        val zoneSet = stamps[CalendarField.ZONE_OFFSET] >= MINIMUM_USER_STAMP
        val dstSet = stamps[CalendarField.DST_OFFSET] >= MINIMUM_USER_STAMP
        var offset = if (zoneSet && dstSet) 0 else zone.offsetForWall(wall)
        if (zoneSet || dstSet) {
            offset = (if (zoneSet) values[CalendarField.ZONE_OFFSET] else offset) +
                (if (dstSet) values[CalendarField.DST_OFFSET] else 0)
        }
        return wall - offset
    }

    /** The first day of week 1 of [year] under this locale's week rules. */
    fun week1Start(year: Long): Long {
        val jan1 = Civil.daysFromCivil(year, 1, 1)
        val start = weekStart(jan1)
        val daysInYear = 7 - (jan1 - start)
        return if (daysInYear >= symbols.minimalDaysInFirstWeek) start else start + 7
    }

    private fun weekStart(day: Long): Long = day - Civil.floorMod((Civil.dayOfWeek(day) - symbols.firstDayOfWeek).toLong(), 7)

    private fun dayOffset(dow: Int): Long = Civil.floorMod((dow - symbols.firstDayOfWeek).toLong(), 7)

    private fun weekOfYear(year: Long, day: Long): Int {
        val start = week1Start(year)
        if (day < start) {
            val prev = week1Start(year - 1)
            return ((day - prev) / 7 + 1).toInt()
        }
        val next = week1Start(year + 1)
        if (day >= next) return 1
        return ((day - start) / 7 + 1).toInt()
    }

    private fun weekNumber(firstOfMonth: Long, day: Long): Int {
        val start = weekStart(firstOfMonth)
        val daysInFirst = 7 - (firstOfMonth - start)
        val week1 = if (daysInFirst >= symbols.minimalDaysInFirstWeek) start else start + 7
        return Civil.floorDiv(day - week1, 7).toInt() + 1
    }

    /** Calendar.setWeekDate as SimpleDateFormat applies a parsed week year ('Y'). */
    fun applyWeekDate(weekYear: Int, weekOfYear: Int, dayOfWeek: Int) {
        val day = week1Start(weekYear.toLong()) + 7L * (weekOfYear - 1) + dayOffset(dayOfWeek)
        val (y, m, d) = Civil.civilFromDays(day)
        set(CalendarField.YEAR, y.toInt())
        set(CalendarField.MONTH, m - 1)
        set(CalendarField.DAY_OF_MONTH, d)
    }

    fun copyFrom(other: CalendarFields) {
        other.values.copyInto(values)
        other.stamps.copyInto(stamps)
        nextStamp = other.nextStamp
    }

    companion object {
        const val UNSET = 0
        const val COMPUTED = 1
        const val MINIMUM_USER_STAMP = 2
        const val EPOCH_YEAR = 1970L

        private fun aggregate(a: Int, b: Int): Int = if (a == UNSET || b == UNSET) UNSET else maxOf(a, b)
    }
}

/** java.util.GregorianCalendar (lenient) over [CalendarFields]. */
class JavaCalendarCompat(zone: JavaTimeZoneCompat, private val symbols: DateSymbols, millis: Long) {
    private val fields = CalendarFields(zone, symbols)
    private var time: Long = millis
    private var dirty = false

    init {
        fields.setFromMillis(millis)
    }

    var timeZone: JavaTimeZoneCompat
        get() = fields.zone
        set(value) {
            complete()
            fields.zone = value
            fields.setFromMillis(time)
        }

    val firstDayOfWeek: Int get() = symbols.firstDayOfWeek

    var timeInMillis: Long
        get() {
            complete()
            return time
        }
        set(value) {
            time = value
            fields.setFromMillis(value)
            dirty = false
        }

    fun get(field: Int): Int {
        complete()
        return fields.get(field)
    }

    fun set(field: Int, value: Int) {
        fields.set(field, value)
        dirty = true
    }

    fun set(year: Int, month: Int, date: Int) {
        set(CalendarField.YEAR, year)
        set(CalendarField.MONTH, month)
        set(CalendarField.DAY_OF_MONTH, date)
    }

    fun set(year: Int, month: Int, date: Int, hourOfDay: Int, minute: Int) {
        set(year, month, date)
        set(CalendarField.HOUR_OF_DAY, hourOfDay)
        set(CalendarField.MINUTE, minute)
    }

    fun set(year: Int, month: Int, date: Int, hourOfDay: Int, minute: Int, second: Int) {
        set(year, month, date, hourOfDay, minute)
        set(CalendarField.SECOND, second)
    }

    fun clear() {
        fields.clear()
        dirty = true
    }

    fun add(field: Int, amount: Int) {
        if (amount == 0) return
        complete()
        when (field) {
            CalendarField.YEAR -> {
                val year = fields.get(CalendarField.YEAR) + amount
                setDate(year, fields.get(CalendarField.MONTH), pinDay(year.toLong(), fields.get(CalendarField.MONTH)))
            }
            CalendarField.MONTH -> {
                val month = fields.get(CalendarField.MONTH) + amount
                val year = fields.get(CalendarField.YEAR) + Civil.floorDiv(month.toLong(), 12).toInt()
                val m = Civil.floorMod(month.toLong(), 12).toInt()
                setDate(year, m, pinDay(year.toLong(), m))
            }
            CalendarField.ERA -> Unit
            else -> {
                var delta = amount.toLong()
                var timeOfDay = 0L
                when (field) {
                    CalendarField.HOUR, CalendarField.HOUR_OF_DAY -> delta *= 3_600_000L
                    CalendarField.MINUTE -> delta *= 60_000L
                    CalendarField.SECOND -> delta *= 1000L
                    CalendarField.MILLISECOND -> Unit
                    CalendarField.WEEK_OF_YEAR, CalendarField.WEEK_OF_MONTH, CalendarField.DAY_OF_WEEK_IN_MONTH -> delta *= 7
                    CalendarField.AM_PM -> {
                        delta = (amount / 2).toLong()
                        timeOfDay = 12L * (amount % 2)
                    }
                }
                if (field >= CalendarField.HOUR) {
                    timeInMillis = time + delta
                    return
                }
                var fd = currentFixedDate()
                timeOfDay += fields.get(CalendarField.HOUR_OF_DAY)
                timeOfDay = timeOfDay * 60 + fields.get(CalendarField.MINUTE)
                timeOfDay = timeOfDay * 60 + fields.get(CalendarField.SECOND)
                timeOfDay = timeOfDay * 1000 + fields.get(CalendarField.MILLISECOND)
                if (timeOfDay >= Civil.ONE_DAY) {
                    fd++
                    timeOfDay -= Civil.ONE_DAY
                } else if (timeOfDay < 0) {
                    fd--
                    timeOfDay += Civil.ONE_DAY
                }
                fd += delta
                var zoneOffset = fields.zone.offsetAt(time)
                timeInMillis = fd * Civil.ONE_DAY + timeOfDay - zoneOffset
                zoneOffset -= fields.zone.offsetAt(time)
                if (zoneOffset != 0) {
                    timeInMillis = time + zoneOffset
                    if (currentFixedDate() != fd) timeInMillis = time - zoneOffset
                }
            }
        }
    }

    private fun currentFixedDate(): Long = Civil.floorDiv(time + fields.zone.offsetAt(time), Civil.ONE_DAY)

    private fun pinDay(year: Long, month0: Int): Int = minOf(fields.get(CalendarField.DAY_OF_MONTH), Civil.monthLength(year, month0))

    private fun setDate(year: Int, month: Int, day: Int) {
        val hod = fields.get(CalendarField.HOUR_OF_DAY)
        val min = fields.get(CalendarField.MINUTE)
        val sec = fields.get(CalendarField.SECOND)
        val ms = fields.get(CalendarField.MILLISECOND)
        fields.clear()
        fields.set(CalendarField.YEAR, year)
        fields.set(CalendarField.MONTH, month)
        fields.set(CalendarField.DAY_OF_MONTH, day)
        fields.set(CalendarField.HOUR_OF_DAY, hod)
        fields.set(CalendarField.MINUTE, min)
        fields.set(CalendarField.SECOND, sec)
        fields.set(CalendarField.MILLISECOND, ms)
        dirty = true
        complete()
    }

    private fun complete() {
        if (!dirty) return
        time = fields.computeMillis()
        fields.setFromMillis(time)
        dirty = false
    }

    internal fun fieldsForParse(): CalendarFields = fields
}
