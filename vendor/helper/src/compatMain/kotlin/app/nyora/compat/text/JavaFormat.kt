package app.nyora.compat.text

/**
 * java.util.Formatter for the conversions engine code uses with String.format: %s %d %x %X %o %c
 * %f %e %b %% %n, with flags (-, 0, +, space, ',') width and precision. Bytes, shorts and ints are
 * formatted as two's-complement unsigned for %x/%o, as Java does. Locale-free (ROOT digits).
 */
fun javaFormat(format: String, args: Array<out Any?>): String {
    val out = StringBuilder()
    var argIndex = 0
    var i = 0
    while (i < format.length) {
        val c = format[i]
        if (c != '%') {
            out.append(c)
            i++
            continue
        }
        val m = SPEC.matchAt(format, i) ?: throw IllegalArgumentException("Unknown format conversion at $i in '$format'")
        i += m.value.length
        val explicitIndex = m.groupValues[1].takeIf { it.isNotEmpty() }?.dropLast(1)?.toInt()
        val flags = m.groupValues[2]
        val width = m.groupValues[3].toIntOrNull() ?: -1
        val precision = m.groupValues[4].takeIf { it.isNotEmpty() }?.drop(1)?.toInt() ?: -1
        val conversion = m.groupValues[5]
        if (conversion == "%") { out.append(pad("%", width, flags)); continue }
        if (conversion == "n") { out.append('\n'); continue }
        val arg = if (explicitIndex != null) args.getOrNull(explicitIndex - 1) else args.getOrNull(argIndex++)
        val text = when (conversion.lowercase()) {
            "s" -> arg.toString().let { if (precision >= 0) it.take(precision) else it }
            "b" -> (arg != null && arg != false).toString()
            "c" -> when (arg) { is Char -> arg.toString(); is Number -> Char(arg.toInt()).toString(); else -> arg.toString() }
            "d" -> integer(arg, flags)
            "x" -> unsignedRadix(arg, 16)
            "o" -> unsignedRadix(arg, 8)
            "f" -> fixed((arg as Number).toDouble(), if (precision < 0) 6 else precision, flags)
            "e" -> scientific((arg as Number).toDouble(), if (precision < 0) 6 else precision)
            else -> throw IllegalArgumentException("Unsupported conversion %$conversion")
        }.let { if (conversion.first().isUpperCase()) it.uppercase() else it }
        out.append(pad(text, width, flags))
    }
    return out.toString()
}

private val SPEC = Regex("%(\\d+\\$)?([-#+ 0,(]*)(\\d+)?(\\.\\d+)?([a-zA-Z%])")

private fun pad(text: String, width: Int, flags: String): String {
    if (width <= text.length) return text
    val fill = width - text.length
    return when {
        '-' in flags -> text + " ".repeat(fill)
        '0' in flags -> {
            val signLength = if (text.startsWith('-') || text.startsWith('+')) 1 else 0
            text.substring(0, signLength) + "0".repeat(fill) + text.substring(signLength)
        }
        else -> " ".repeat(fill) + text
    }
}

private fun integer(arg: Any?, flags: String): String {
    val v = (arg as Number).toLong()
    var s = kotlin.math.abs(v).toString()
    if (v == Long.MIN_VALUE) s = "9223372036854775808"
    if (',' in flags) s = s.reversed().chunked(3).joinToString(",").reversed()
    return when {
        v < 0 -> "-$s"
        '+' in flags -> "+$s"
        ' ' in flags -> " $s"
        else -> s
    }
}

private fun unsignedRadix(arg: Any?, radix: Int): String = when (arg) {
    is Byte -> (arg.toInt() and 0xff).toString(radix)
    is Short -> (arg.toInt() and 0xffff).toString(radix)
    is Int -> (arg.toLong() and 0xffffffffL).toString(radix)
    is Long -> arg.toULong().toString(radix)
    else -> throw IllegalArgumentException("%x needs an integer")
}

private fun fixed(v: Double, precision: Int, flags: String): String {
    if (v.isNaN()) return "NaN"
    if (v.isInfinite()) return if (v > 0) "Infinity" else "-Infinity"
    val negative = v < 0 || (v == 0.0 && 1.0 / v < 0)
    var factor = 1.0
    repeat(precision) { factor *= 10 }
    val scaled = kotlin.math.abs(v) * factor
    // HALF_UP on the decimal value, as java.util.Formatter rounds.
    val rounded = kotlin.math.floor(scaled + 0.5)
    val digits = rounded.toLong().toString().padStart(precision + 1, '0')
    val intPart = digits.substring(0, digits.length - precision)
    val frac = digits.substring(digits.length - precision)
    var body = if (precision > 0) "$intPart.$frac" else intPart
    if (',' in flags) {
        val grouped = intPart.reversed().chunked(3).joinToString(",").reversed()
        body = if (precision > 0) "$grouped.$frac" else grouped
    }
    return when {
        negative && rounded != 0.0 -> "-$body"
        negative -> "-$body"
        '+' in flags -> "+$body"
        else -> body
    }
}

private fun scientific(v: Double, precision: Int): String {
    if (v == 0.0) return "0." + "0".repeat(precision) + "e+00"
    var exp = kotlin.math.floor(kotlin.math.log10(kotlin.math.abs(v))).toInt()
    var mant = v / 10.0.pow(exp)
    val f = fixed(mant, precision, "")
    if (f.trimStart('-').startsWith("10")) { exp++; mant /= 10 }
    val e = if (exp < 0) "-" + (-exp).toString().padStart(2, '0') else "+" + exp.toString().padStart(2, '0')
    return fixed(mant, precision, "") + "e" + e
}

private fun Double.pow(n: Int): Double {
    var r = 1.0
    repeat(kotlin.math.abs(n)) { r *= this }
    return if (n < 0) 1 / r else r
}
