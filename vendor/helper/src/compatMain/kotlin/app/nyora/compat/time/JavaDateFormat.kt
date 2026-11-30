package app.nyora.compat.time

/**
 * java.text.SimpleDateFormat, lenient Gregorian, ported from the JDK 17 parse and format paths the
 * engines go through: Java's pattern compiler, the "obey the count when the next item is a field"
 * rule, whitespace skipping before fields only, case-insensitive longest month/weekday name matching
 * against the locale's format names, the integer DecimalFormat behaviour, two-digit years placed in
 * the 80/20 century window, 'X'/'Z'/'z' offsets, week years, then GregorianCalendar resolution.
 *
 * [parse] returns null where SimpleDateFormat.parse(String) throws ParseException.
 */
class JavaDateFormatCompat(pattern: String, val localeTag: String) {
    private sealed interface Item
    private class Field(val letter: Char, val count: Int) : Item
    private class Literal(val text: String) : Item

    private val items: List<Item> = compile(pattern)
    private val symbols: DateSymbols = DateSymbolsProvider.forTag(localeTag)

    var timeZone: JavaTimeZoneCompat = JavaTimeZoneCompat.systemDefault()
    var isLenient: Boolean = true

    private var centuryStartMillis: Long
    private var centuryStartYear: Int

    init {
        val now = JavaCalendarCompat(timeZone, symbols, currentTimeMillisCompat())
        now.add(CalendarField.YEAR, -80)
        centuryStartMillis = now.timeInMillis
        centuryStartYear = now.get(CalendarField.YEAR)
    }

    fun set2DigitYearStart(millis: Long) {
        centuryStartMillis = millis
        centuryStartYear = JavaCalendarCompat(timeZone, symbols, millis).get(CalendarField.YEAR)
    }

    /** Parses from the start of [text]; trailing text is ignored, as DateFormat.parse(String) does. */
    fun parse(text: String): Long? = parse(text, IntArray(1))

    /** Parses from pos[0]; on success pos[0] is the index after the parsed text. */
    fun parse(text: String, pos: IntArray): Long? {
        val oldStart = pos[0]
        var start = oldStart
        val builder = Builder()
        var ambiguousYear = false
        for ((i, item) in items.withIndex()) {
            when (item) {
                is Literal -> {
                    for (ch in item.text) {
                        if (start >= text.length || text[start] != ch) return null
                        start++
                    }
                }
                is Field -> {
                    val obeyCount = i + 1 < items.size && items[i + 1] is Field
                    val result = subParse(text, start, item.letter, item.count, obeyCount, builder)
                    if (result.first < 0) return null
                    start = result.first
                    if (result.second) ambiguousYear = true
                }
            }
        }
        if (start == oldStart) return null
        var millis = builder.establish()
        if (ambiguousYear && millis < centuryStartMillis) {
            builder.addYear(100)
            millis = builder.establish()
        }
        pos[0] = start
        return millis
    }

    private inner class Builder {
        val sets = ArrayList<Pair<Int, Int>>()
        var weekYear: Int? = null
        var weekYearOrder = -1
        var yearOrder = -1

        fun set(field: Int, value: Int) {
            if (field == WEEK_YEAR) {
                weekYear = value
                weekYearOrder = sets.size
                sets.add(WEEK_YEAR to value)
                return
            }
            if (field == CalendarField.YEAR) yearOrder = sets.size
            sets.add(field to value)
        }

        fun addYear(n: Int) {
            for (i in sets.indices) {
                val (f, v) = sets[i]
                if (f == CalendarField.YEAR || f == WEEK_YEAR) sets[i] = f to (v + n)
            }
            weekYear = weekYear?.plus(n)
        }

        fun establish(): Long {
            val fields = CalendarFields(timeZone, symbols)
            fields.clear()
            val weekDate = weekYear != null && weekYearOrder > yearOrder
            // Each field keeps the stamp of its last set, as CalendarBuilder does.
            val last = LinkedHashMap<Int, Int>()
            val order = LinkedHashMap<Int, Int>()
            sets.forEachIndexed { index, (f, v) -> last[f] = v; order[f] = index }
            order.entries.sortedBy { it.value }.forEach { (f, _) ->
                if (f != WEEK_YEAR) fields.set(f, last.getValue(f))
            }
            if (weekDate) {
                val woy = if (fields.isSet(CalendarField.WEEK_OF_YEAR)) fields.get(CalendarField.WEEK_OF_YEAR) else 1
                var dow = if (fields.isSet(CalendarField.DAY_OF_WEEK)) fields.get(CalendarField.DAY_OF_WEEK) else symbols.firstDayOfWeek
                if (dow !in 1..7) dow = Civil.floorMod((dow - 1).toLong(), 7).toInt() + 1
                fields.applyWeekDate(weekYear!!, woy, dow)
            }
            return fields.computeMillis()
        }
    }

    /** Returns (next index or negative on failure, whether the year was ambiguous). */
    private fun subParse(text: String, start: Int, letter: Char, count: Int, obeyCount: Boolean, b: Builder): Pair<Int, Boolean> {
        var index = start
        while (true) {
            if (index >= text.length) return -1 to false
            val c = text[index]
            if (c != ' ' && c != '\t') break
            index++
        }
        val actualStart = index
        var value = 0
        val numericFirst = letter == 'k' || letter == 'h' || ((letter == 'M' || letter == 'L') && count <= 2) || letter == 'y' || letter == 'Y'
        if (numericFirst) {
            val limit = if (obeyCount) {
                if (start + count > text.length) return -1 to false
                start + count
            } else text.length
            val parsed = parseInteger(text, index, limit) ?: return -1 to false
            value = parsed.first.toInt()
            index = parsed.second
        }
        when (letter) {
            'y', 'Y' -> {
                var ambiguous = false
                if (count <= 2 && index - actualStart == 2 && text[actualStart].isDigit() && text[actualStart + 1].isDigit()) {
                    val ambiguousTwoDigit = centuryStartYear % 100
                    ambiguous = value == ambiguousTwoDigit
                    value += (centuryStartYear / 100) * 100 + if (value < ambiguousTwoDigit) 100 else 0
                }
                b.set(if (letter == 'y') CalendarField.YEAR else WEEK_YEAR, value)
                return index to ambiguous
            }
            'M', 'L' -> {
                if (count <= 2) {
                    b.set(CalendarField.MONTH, value - 1)
                    return index to false
                }
                matchString(text, start, symbols.months)?.let { (i, end) -> b.set(CalendarField.MONTH, i); return end to false }
                matchString(text, start, symbols.shortMonths)?.let { (i, end) -> b.set(CalendarField.MONTH, i); return end to false }
                return -1 to false
            }
            'k' -> {
                if (!isLenient && (value < 1 || value > 24)) return -1 to false
                if (value == 24) value = 0
                b.set(CalendarField.HOUR_OF_DAY, value)
                return index to false
            }
            'h' -> {
                if (!isLenient && (value < 1 || value > 12)) return -1 to false
                if (value == 12) value = 0
                b.set(CalendarField.HOUR, value)
                return index to false
            }
            'E' -> {
                matchString(text, start, symbols.weekdays)?.let { (i, end) -> b.set(CalendarField.DAY_OF_WEEK, i + 1); return end to false }
                matchString(text, start, symbols.shortWeekdays)?.let { (i, end) -> b.set(CalendarField.DAY_OF_WEEK, i + 1); return end to false }
                return -1 to false
            }
            'a' -> {
                matchString(text, start, symbols.amPm)?.let { (i, end) -> b.set(CalendarField.AM_PM, i); return end to false }
                return -1 to false
            }
            'G' -> {
                matchString(text, start, listOf("BC", "AD"))?.let { (i, end) -> b.set(CalendarField.ERA, i); return end to false }
                return -1 to false
            }
            'z', 'Z' -> {
                if (index >= text.length) return -1 to false
                val c = text[index]
                val sign = when (c) { '+' -> 1; '-' -> -1; else -> 0 }
                if (sign == 0) {
                    if ((c == 'G' || c == 'g') && text.length - start >= 3 && text.regionMatches(start, "GMT", 0, 3, ignoreCase = true)) {
                        index = start + 3
                        val s2 = if (index < text.length) when (text[index]) { '+' -> 1; '-' -> -1; else -> 0 } else 0
                        if (s2 == 0) {
                            b.set(CalendarField.ZONE_OFFSET, 0); b.set(CalendarField.DST_OFFSET, 0)
                            return index to false
                        }
                        val r = numericZone(text, index + 1, s2, 0, true, b)
                        return (if (r > 0) r else -1) to false
                    }
                    val r = zoneName(text, index, b)
                    return (if (r > 0) r else -1) to false
                }
                val r = numericZone(text, index + 1, sign, 0, false, b)
                return (if (r > 0) r else -1) to false
            }
            'X' -> {
                if (index >= text.length) return -1 to false
                val c = text[index]
                if (c == 'Z') {
                    b.set(CalendarField.ZONE_OFFSET, 0); b.set(CalendarField.DST_OFFSET, 0)
                    return index + 1 to false
                }
                val sign = when (c) { '+' -> 1; '-' -> -1; else -> return -1 to false }
                val r = numericZone(text, index + 1, sign, count, count == 3, b)
                return (if (r > 0) r else -1) to false
            }
            else -> {
                val limit = if (obeyCount) {
                    if (start + count > text.length) return -1 to false
                    start + count
                } else text.length
                val parsed = parseInteger(text, index, limit) ?: return -1 to false
                value = parsed.first.toInt()
                val field = when (letter) {
                    'd' -> CalendarField.DAY_OF_MONTH
                    'H' -> CalendarField.HOUR_OF_DAY
                    'm' -> CalendarField.MINUTE
                    's' -> CalendarField.SECOND
                    'S' -> CalendarField.MILLISECOND
                    'D' -> CalendarField.DAY_OF_YEAR
                    'F' -> CalendarField.DAY_OF_WEEK_IN_MONTH
                    'w' -> CalendarField.WEEK_OF_YEAR
                    'W' -> CalendarField.WEEK_OF_MONTH
                    'K' -> CalendarField.HOUR
                    'u' -> { value = if (value == 7) 1 else value + 1; CalendarField.DAY_OF_WEEK }
                    else -> return -1 to false
                }
                b.set(field, value)
                return parsed.second to false
            }
        }
    }

    /** SimpleDateFormat.subParseNumericZone. Returns the next index or a negative value. */
    private fun numericZone(text: String, startIndex: Int, sign: Int, count: Int, colon: Boolean, b: Builder): Int {
        var index = startIndex
        parse@ do {
            if (index >= text.length) break@parse
            var c = text[index++]
            if (!c.isAsciiDigit()) break@parse
            var hours = c - '0'
            if (index >= text.length) break@parse
            c = text[index++]
            if (c.isAsciiDigit()) {
                hours = hours * 10 + (c - '0')
            } else {
                if (count > 0 || !colon) break@parse
                index--
            }
            if (hours > 23) break@parse
            var minutes = 0
            if (count != 1) {
                if (index >= text.length) {
                    if (!colon) break@parse
                } else {
                    c = text[index++]
                    if (colon) {
                        if (c != ':') break@parse
                        if (index >= text.length) break@parse
                        c = text[index++]
                    }
                    if (!c.isAsciiDigit()) break@parse
                    minutes = c - '0'
                    if (index >= text.length) break@parse
                    c = text[index++]
                    if (!c.isAsciiDigit()) break@parse
                    minutes = minutes * 10 + (c - '0')
                    if (minutes > 59) break@parse
                }
            }
            val total = (minutes + hours * 60) * 60_000 * sign
            b.set(CalendarField.ZONE_OFFSET, total)
            b.set(CalendarField.DST_OFFSET, 0)
            return index
        } while (false)
        return 1 - index
    }

    /** A few zone names the engines see in dates; Java knows many more. */
    private fun zoneName(text: String, start: Int, b: Builder): Int {
        val names = listOf("UTC" to 0, "GMT" to 0, "Coordinated Universal Time" to 0, "Greenwich Mean Time" to 0)
        var best: Pair<String, Int>? = null
        for (n in names) {
            if (text.regionMatches(start, n.first, 0, n.first.length, ignoreCase = true) && (best == null || n.first.length > best.first.length)) best = n
        }
        val match = best ?: return -start
        b.set(CalendarField.ZONE_OFFSET, match.second)
        b.set(CalendarField.DST_OFFSET, 0)
        return start + match.first.length
    }

    /** Case-insensitive longest match of [data] at [start] (not after skipped spaces, as in the JDK). */
    private fun matchString(text: String, start: Int, data: List<String>): Pair<Int, Int>? {
        var bestLength = 0
        var best = -1
        for ((i, s) in data.withIndex()) {
            if (s.length > bestLength && regionMatchesIgnoreCase(text, start, s)) {
                best = i
                bestLength = s.length
            }
        }
        return if (best >= 0) best to start + bestLength else null
    }

    private fun regionMatchesIgnoreCase(text: String, start: Int, other: String): Boolean {
        if (start < 0 || start + other.length > text.length) return false
        for (k in other.indices) {
            val a = text[start + k]
            val b = other[k]
            if (a == b) continue
            val ua = a.uppercaseChar()
            val ub = b.uppercaseChar()
            if (ua == ub) continue
            if (ua.lowercaseChar() == ub.lowercaseChar()) continue
            return false
        }
        return true
    }

    /**
     * DecimalFormat.parse for an integer-only, ungrouped format reading text[index until limit]:
     * an optional '-', then any Unicode decimal digits, then an optional exponent. Null when no digit.
     */
    private fun parseInteger(text: String, index0: Int, limit: Int): Pair<Long, Int>? {
        var index = index0
        var negative = false
        if (index < limit && text[index] == '-') {
            negative = true
            index++
        }
        val digitsStart = index
        var value = 0L
        var overflow = false
        while (index < limit) {
            val d = decimalDigit(text[index])
            if (d < 0) break
            if (value > (Long.MAX_VALUE - d) / 10) overflow = true else value = value * 10 + d
            index++
        }
        if (index == digitsStart) return null
        if (index < limit && text[index] == 'E') {
            var e = index + 1
            var expNegative = false
            if (e < limit && text[e] == '-') { expNegative = true; e++ }
            val expStart = e
            var exp = 0
            while (e < limit) {
                val d = decimalDigit(text[e])
                if (d < 0) break
                exp = minOf(exp * 10 + d, 100)
                e++
            }
            if (e > expStart) {
                index = e
                if (expNegative) {
                    repeat(exp) { value /= 10 }
                } else {
                    repeat(exp) { if (value > Long.MAX_VALUE / 10) overflow = true else value *= 10 }
                }
            }
        }
        if (overflow) value = Long.MAX_VALUE
        return (if (negative) -value else value) to index
    }

    private fun decimalDigit(c: Char): Int {
        if (c in '0'..'9') return c - '0'
        if (c.code < 128) return -1
        return if (c.isDigit()) c.digitToIntOrNull() ?: -1 else -1
    }

    /** SimpleDateFormat.format for the letters the engines use. */
    fun format(millis: Long): String {
        val cal = JavaCalendarCompat(timeZone, symbols, millis)
        val sb = StringBuilder()
        for (item in items) {
            when (item) {
                is Literal -> sb.append(item.text)
                is Field -> formatField(sb, item.letter, item.count, cal, millis)
            }
        }
        return sb.toString()
    }

    private fun formatField(sb: StringBuilder, letter: Char, count: Int, cal: JavaCalendarCompat, millis: Long) {
        fun pad(v: Int, n: Int) {
            val s = kotlin.math.abs(v).toString()
            if (v < 0) sb.append('-')
            repeat(maxOf(0, n - s.length)) { sb.append('0') }
            sb.append(s)
        }
        when (letter) {
            'G' -> sb.append(if (cal.get(CalendarField.ERA) == 0) "BC" else "AD")
            'y', 'Y' -> {
                val y = cal.get(CalendarField.YEAR)
                if (count == 2) pad(y % 100, 2) else pad(y, count)
            }
            'M', 'L' -> {
                val m = cal.get(CalendarField.MONTH)
                when {
                    count >= 4 -> sb.append(symbols.months[m])
                    count == 3 -> sb.append(symbols.shortMonths[m])
                    else -> pad(m + 1, count)
                }
            }
            'd' -> pad(cal.get(CalendarField.DAY_OF_MONTH), count)
            'H' -> pad(cal.get(CalendarField.HOUR_OF_DAY), count)
            'k' -> pad(cal.get(CalendarField.HOUR_OF_DAY).let { if (it == 0) 24 else it }, count)
            'h' -> pad(cal.get(CalendarField.HOUR).let { if (it == 0) 12 else it }, count)
            'K' -> pad(cal.get(CalendarField.HOUR), count)
            'm' -> pad(cal.get(CalendarField.MINUTE), count)
            's' -> pad(cal.get(CalendarField.SECOND), count)
            'S' -> pad(cal.get(CalendarField.MILLISECOND), count)
            'D' -> pad(cal.get(CalendarField.DAY_OF_YEAR), count)
            'F' -> pad(cal.get(CalendarField.DAY_OF_WEEK_IN_MONTH), count)
            'w' -> pad(cal.get(CalendarField.WEEK_OF_YEAR), count)
            'W' -> pad(cal.get(CalendarField.WEEK_OF_MONTH), count)
            'u' -> pad(cal.get(CalendarField.DAY_OF_WEEK).let { if (it == 1) 7 else it - 1 }, count)
            'E' -> {
                val d = cal.get(CalendarField.DAY_OF_WEEK) - 1
                sb.append(if (count >= 4) symbols.weekdays[d] else symbols.shortWeekdays[d])
            }
            'a' -> sb.append(symbols.amPm[cal.get(CalendarField.AM_PM)])
            'Z' -> {
                val off = timeZone.offsetAt(millis) / 60_000
                sb.append(if (off < 0) '-' else '+')
                pad(kotlin.math.abs(off) / 60 * 100 + kotlin.math.abs(off) % 60, 4)
            }
            'X' -> {
                val off = timeZone.offsetAt(millis) / 60_000
                if (off == 0) {
                    sb.append('Z')
                } else {
                    sb.append(if (off < 0) '-' else '+')
                    pad(kotlin.math.abs(off) / 60, 2)
                    if (count == 3) sb.append(':')
                    if (count >= 2) pad(kotlin.math.abs(off) % 60, 2)
                }
            }
            'z' -> {
                val off = timeZone.offsetAt(millis)
                if (timeZone.id == "UTC" || timeZone.id == "GMT") {
                    sb.append(if (count >= 4) (if (timeZone.id == "UTC") "Coordinated Universal Time" else "Greenwich Mean Time") else timeZone.id)
                } else {
                    val m = kotlin.math.abs(off) / 60_000
                    sb.append("GMT").append(if (off < 0) '-' else '+')
                    pad(m / 60, 2); sb.append(':'); pad(m % 60, 2)
                }
            }
        }
    }

    companion object {
        private const val WEEK_YEAR = 17
        private const val PATTERN_LETTERS = "GyMdkHmsSEDFwWahKzZYuXL"

        private fun compile(pattern: String): List<Item> {
            val out = ArrayList<Item>()
            val literal = StringBuilder()
            var inQuote = false
            var i = 0
            fun flush() {
                if (literal.isNotEmpty()) {
                    out.add(Literal(literal.toString()))
                    literal.clear()
                }
            }
            while (i < pattern.length) {
                val c = pattern[i]
                if (c == '\'') {
                    if (i + 1 < pattern.length && pattern[i + 1] == '\'') {
                        literal.append('\'')
                        i += 2
                        continue
                    }
                    inQuote = !inQuote
                    i++
                    continue
                }
                if (inQuote) {
                    literal.append(c)
                    i++
                    continue
                }
                if (c in 'a'..'z' || c in 'A'..'Z') {
                    if (PATTERN_LETTERS.indexOf(c) < 0) throw IllegalArgumentException("Illegal pattern character '$c'")
                    var n = 1
                    while (i + n < pattern.length && pattern[i + n] == c) n++
                    flush()
                    out.add(Field(c, n))
                    i += n
                    continue
                }
                literal.append(c)
                i++
            }
            if (inQuote) throw IllegalArgumentException("Unterminated quote")
            flush()
            return out
        }

        private fun Char.isAsciiDigit() = this in '0'..'9'
    }
}

/** System.currentTimeMillis for compat code; platforms provide the clock. */
fun currentTimeMillisCompat(): Long = kotlinx.datetime.Clock.System.now().toEpochMilliseconds()
