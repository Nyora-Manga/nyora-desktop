@file:OptIn(kotlin.experimental.ExperimentalObjCName::class)

package app.nyora.compat.json

/*
 * A Kotlin port of the parts of org.json 20240303 the data-driven engines use, written to give the
 * same answers: the same tokenizer and its error cases, the same number model (Integer, Long,
 * BigInteger, BigDecimal with its literal kept), the same opt / get coercions and the same key order,
 * which in org.json is java.util.HashMap order. On iOS `org.json.*` is bound to these classes; on the
 * JVM the engines keep the real library and the parity tests compare the two.
 */

class JSONException(message: String?, cause: Throwable? = null) : RuntimeException(message, cause)

/** java.math.BigDecimal as org.json keeps it: the literal, its canonical toString and conversions. */
class JsonDecimal internal constructor(private val unscaled: String, private val scale: Int) : Number() {
    // unscaled: optional '-' followed by digits without leading zeros (or "0").

    override fun toString(): String {
        val negative = unscaled.startsWith('-')
        val digits = if (negative) unscaled.substring(1) else unscaled
        val adjusted = -scale.toLong() + (digits.length - 1)
        val body = if (scale >= 0 && adjusted >= -6) {
            when {
                scale == 0 -> digits
                digits.length > scale -> digits.substring(0, digits.length - scale) + "." + digits.substring(digits.length - scale)
                else -> "0." + "0".repeat(scale - digits.length) + digits
            }
        } else {
            val mantissa = if (digits.length > 1) digits[0] + "." + digits.substring(1) else digits
            val exp = if (adjusted >= 0) "+$adjusted" else adjusted.toString()
            mantissa + "E" + exp
        }
        return if (negative) "-$body" else body
    }

    fun isZero(): Boolean = unscaled == "0" || unscaled == "-0"

    /** BigDecimal.toBigInteger(): truncation toward zero, as a digit string with sign. */
    internal fun integerDigits(): String {
        val negative = unscaled.startsWith('-')
        val digits = if (negative) unscaled.substring(1) else unscaled
        val integral = when {
            scale <= 0 -> digits + "0".repeat(-scale)
            digits.length > scale -> digits.substring(0, digits.length - scale)
            else -> "0"
        }.trimStart('0').ifEmpty { "0" }
        return if (negative && integral != "0") "-$integral" else integral
    }

    override fun toLong(): Long = lowBits(integerDigits())
    override fun toInt(): Int = toLong().toInt()
    override fun toShort(): Short = toLong().toInt().toShort()
    override fun toByte(): Byte = toLong().toInt().toByte()
    override fun toDouble(): Double = toString().toDouble()
    override fun toFloat(): Float = toString().toFloat()
    @Deprecated("Number.toChar()", level = DeprecationLevel.WARNING)
    override fun toChar(): Char = toInt().toChar()

    override fun equals(other: Any?): Boolean = other is JsonDecimal && other.unscaled == unscaled && other.scale == scale
    override fun hashCode(): Int = 31 * unscaled.hashCode() + scale

    companion object {
        /** new BigDecimal(String); null when Java would throw NumberFormatException. */
        fun parse(text: String): JsonDecimal? {
            var i = 0
            var negative = false
            if (i < text.length && (text[i] == '-' || text[i] == '+')) { negative = text[i] == '-'; i++ }
            val digits = StringBuilder()
            var fraction = 0
            var sawDot = false
            var sawDigit = false
            while (i < text.length) {
                val c = text[i]
                when {
                    c in '0'..'9' -> { digits.append(c); sawDigit = true; if (sawDot) fraction++ }
                    c == '.' && !sawDot -> sawDot = true
                    else -> break
                }
                i++
            }
            if (!sawDigit) return null
            var exponent = 0L
            if (i < text.length && (text[i] == 'e' || text[i] == 'E')) {
                i++
                var expNegative = false
                if (i < text.length && (text[i] == '-' || text[i] == '+')) { expNegative = text[i] == '-'; i++ }
                val start = i
                while (i < text.length && text[i] in '0'..'9') {
                    exponent = exponent * 10 + (text[i] - '0')
                    if (exponent > Int.MAX_VALUE) return null
                    i++
                }
                if (i == start) return null
                if (expNegative) exponent = -exponent
            }
            if (i != text.length) return null
            val scale = fraction.toLong() - exponent
            if (scale > Int.MAX_VALUE || scale < Int.MIN_VALUE) return null
            val trimmed = digits.toString().trimStart('0').ifEmpty { "0" }
            val unscaled = if (negative && trimmed != "0") "-$trimmed" else trimmed
            return JsonDecimal(unscaled, scale.toInt())
        }
    }
}

/** java.math.BigInteger for values beyond Long, as org.json keeps them. */
class JsonBigInteger internal constructor(private val digits: String) : Number() {
    override fun toString(): String = digits
    override fun toLong(): Long = lowBits(digits)
    override fun toInt(): Int = toLong().toInt()
    override fun toShort(): Short = toLong().toInt().toShort()
    override fun toByte(): Byte = toLong().toInt().toByte()
    override fun toDouble(): Double = digits.toDouble()
    override fun toFloat(): Float = digits.toFloat()
    @Deprecated("Number.toChar()", level = DeprecationLevel.WARNING)
    override fun toChar(): Char = toInt().toChar()
    override fun equals(other: Any?): Boolean = other is JsonBigInteger && other.digits == digits
    override fun hashCode(): Int = digits.hashCode()
}

/** The low 64 bits of a decimal integer string, like BigInteger.longValue(). */
internal fun lowBits(decimal: String): Long {
    val negative = decimal.startsWith('-')
    var acc = 0UL
    for (c in if (negative) decimal.substring(1) else decimal) acc = acc * 10UL + (c - '0').toULong()
    val value = acc.toLong()
    return if (negative) -value else value
}

/** java.lang.String.hashCode, which java.util.HashMap order depends on. */
internal fun javaStringHash(s: String): Int {
    var h = 0
    for (c in s) h = 31 * h + c.code
    return h
}

/**
 * A map that iterates in java.util.HashMap order: bucket index for the current table size, then
 * insertion order within a bucket (resizes keep each bucket's relative order). The table grows like
 * HashMap's: doubling past 0.75 load, or when one bucket chain reaches nine entries while the table
 * is smaller than 64. Tree bins (nine collisions in a table of 64 or more) keep insertion order here.
 */
internal class JavaHashOrderMap(initialCapacity: Int = -1) {
    private class Slot(val key: String, var value: Any, var seq: Long, val hash: Int)

    private val slots = LinkedHashMap<String, Slot>()
    private var seq = 0L
    private var capacity = 0
    private var threshold = if (initialCapacity >= 0) tableSizeFor(initialCapacity) else 0
    private val chainLengths = HashMap<Int, Int>()

    val size: Int get() = slots.size

    fun get(key: String): Any? = slots[key]?.value

    fun containsKey(key: String): Boolean = slots.containsKey(key)

    fun put(key: String, value: Any): Any? {
        val existing = slots[key]
        if (existing != null) {
            val old = existing.value
            existing.value = value
            return old
        }
        if (capacity == 0) resize()
        val hash = spread(javaStringHash(key))
        val bucket = hash and (capacity - 1)
        val chain = (chainLengths[bucket] ?: 0) + 1
        chainLengths[bucket] = chain
        slots[key] = Slot(key, value, seq++, hash)
        if (chain >= TREEIFY_THRESHOLD + 1 && capacity < MIN_TREEIFY_CAPACITY) resize()
        if (slots.size > threshold) resize()
        return null
    }

    fun remove(key: String): Any? {
        val slot = slots.remove(key) ?: return null
        val bucket = slot.hash and (capacity - 1)
        chainLengths[bucket] = (chainLengths[bucket] ?: 1) - 1
        return slot.value
    }

    fun keys(): List<String> = ordered().map { it.key }

    fun entries(): List<Pair<String, Any>> = ordered().map { it.key to it.value }

    private fun ordered(): List<Slot> {
        if (capacity == 0) return emptyList()
        val mask = capacity - 1
        return slots.values.sortedWith(compareBy<Slot>({ it.hash and mask }, { it.seq }))
    }

    private fun resize() {
        if (capacity == 0) {
            capacity = if (threshold > 0) threshold else DEFAULT_CAPACITY
            threshold = (capacity * LOAD_FACTOR).toInt()
        } else {
            val old = capacity
            capacity = old * 2
            threshold = if (old >= DEFAULT_CAPACITY) threshold * 2 else (capacity * LOAD_FACTOR).toInt()
        }
        chainLengths.clear()
        val mask = capacity - 1
        for (slot in slots.values) {
            val bucket = slot.hash and mask
            chainLengths[bucket] = (chainLengths[bucket] ?: 0) + 1
        }
    }

    private companion object {
        const val DEFAULT_CAPACITY = 16
        const val LOAD_FACTOR = 0.75f
        const val TREEIFY_THRESHOLD = 8
        const val MIN_TREEIFY_CAPACITY = 64

        fun spread(h: Int): Int = h xor (h ushr 16)

        fun tableSizeFor(cap: Int): Int {
            val n = -1 ushr (cap - 1).countLeadingZeroBits()
            return if (n < 0) 1 else if (n >= 1 shl 30) 1 shl 30 else n + 1
        }
    }
}

class JsonTokenerCompat(private val source: String) {
    private var index = 0
    private var eof = false
    private var usePrevious = false
    private var previous = 0.toChar()
    private var character = 1L
    private var line = 1L

    fun back() {
        if (usePrevious || index <= 0) throw JSONException("Stepping back two steps is not supported")
        index--
        usePrevious = true
        eof = false
    }

    fun end(): Boolean = eof && !usePrevious

    fun more(): Boolean {
        if (usePrevious) return true
        return index < source.length
    }

    fun next(): Char {
        val c: Char
        if (usePrevious) {
            usePrevious = false
            c = previous
        } else {
            if (index >= source.length) {
                eof = true
                return 0.toChar()
            }
            c = source[index]
        }
        index++
        previous = c
        return c
    }

    fun next(n: Int): String {
        if (n == 0) return ""
        val chars = CharArray(n)
        var pos = 0
        while (pos < n) {
            chars[pos] = next()
            if (end()) throw syntaxError("Substring bounds error")
            pos++
        }
        return chars.concatToString()
    }

    fun nextClean(): Char {
        while (true) {
            val c = next()
            if (c.code == 0 || c > ' ') return c
        }
    }

    fun nextString(quote: Char): String {
        val sb = StringBuilder()
        while (true) {
            var c = next()
            when (c) {
                0.toChar(), '\n', '\r' -> throw syntaxError("Unterminated string. Character with int code ${c.code} is not allowed within a quoted string.")
                '\\' -> {
                    c = next()
                    when (c) {
                        'b' -> sb.append('\b')
                        't' -> sb.append('\t')
                        'n' -> sb.append('\n')
                        'f' -> sb.append('\u000c')
                        'r' -> sb.append('\r')
                        'u' -> {
                            val hex = next(4)
                            val code = hex.toIntOrNull(16) ?: throw syntaxError("Illegal escape. \\u must be followed by a 4 digit hexadecimal number. \\$hex is not valid.")
                            if (hex.any { it == '+' || it == '-' }) throw syntaxError("Illegal escape.")
                            sb.append(code.toChar())
                        }
                        '"', '\'', '\\', '/' -> sb.append(c)
                        else -> throw syntaxError("Illegal escape. Escape sequence  \\$c is not valid.")
                    }
                }
                else -> {
                    if (c == quote) return sb.toString()
                    sb.append(c)
                }
            }
        }
    }

    fun nextValue(): Any {
        val c = nextClean()
        when (c) {
            '{' -> { back(); return JsonObjectCompat(this) }
            '[' -> { back(); return JsonArrayCompat(this) }
        }
        return nextSimpleValue(c)
    }

    internal fun nextSimpleValue(first: Char): Any {
        if (first == '"' || first == '\'') return nextString(first)
        val sb = StringBuilder()
        var c = first
        while (c >= ' ' && ",:]}/\\\"[{;=#".indexOf(c) < 0) {
            sb.append(c)
            c = next()
        }
        if (!eof) back()
        val string = sb.toString().trim()
        if (string.isEmpty()) throw syntaxError("Missing value")
        return JsonObjectCompat.stringToValue(string)
    }

    fun syntaxError(message: String): JSONException = JSONException("$message at $index [character ${index + 1} line 1]")

    override fun toString(): String = " at $index [character ${index + 1} line 1]"
}

class JsonObjectCompat private constructor(private val map: JavaHashOrderMap) {

    constructor() : this(JavaHashOrderMap())

    constructor(source: String) : this(JsonTokenerCompat(source))

    constructor(x: JsonTokenerCompat) : this() {
        if (x.nextClean() != '{') throw x.syntaxError("A JSONObject text must begin with '{'")
        while (true) {
            val key: String = when (val c = x.nextClean()) {
                0.toChar() -> throw x.syntaxError("A JSONObject text must end with '}'")
                '}' -> return
                else -> x.nextSimpleValue(c).toString()
            }
            if (x.nextClean() != ':') throw x.syntaxError("Expected a ':' after a key")
            if (opt(key) != null) throw x.syntaxError("Duplicate key \"$key\"")
            val value = x.nextValue()
            put(key, value)
            when (x.nextClean()) {
                ';', ',' -> {
                    if (x.nextClean() == '}') return
                    if (x.end()) throw x.syntaxError("A JSONObject text must end with '}'")
                    x.back()
                }
                '}' -> return
                else -> throw x.syntaxError("Expected a ',' or '}'")
            }
        }
    }

    constructor(m: Map<*, *>?) : this(JavaHashOrderMap(m?.size ?: 0)) {
        m?.forEach { (k, v) ->
            if (k == null) throw NullPointerException("Null key.")
            if (v != null) map.put(k.toString(), wrap(v) ?: NULL)
        }
    }

    fun length(): Int = map.size
    fun isEmpty(): Boolean = map.size == 0
    fun has(key: String): Boolean = map.containsKey(key)
    fun opt(key: String?): Any? = if (key == null) null else map.get(key)
    fun isNull(key: String): Boolean = NULL == opt(key)

    fun keys(): MutableIterator<String> = keySet().iterator()
    fun keySet(): MutableSet<String> = KeyView(map.keys().toMutableList())
    fun names(): JsonArrayCompat? = if (map.size == 0) null else JsonArrayCompat(map.keys())
    fun toMap(): MutableMap<String, Any?> {
        val out = LinkedHashMap<String, Any?>()
        for ((k, v) in map.entries()) out[k] = unwrap(v)
        return out
    }

    operator fun get(key: String): Any =
        opt(key) ?: throw JSONException("JSONObject[${quote(key)}] not found.")

    fun getString(key: String): String {
        val o = get(key)
        if (o is String) return o
        throw wrongType(key, "string", o)
    }

    fun getBoolean(key: String): Boolean {
        val o = get(key)
        if (o == false || (o is String && o.equals("false", ignoreCase = true))) return false
        if (o == true || (o is String && o.equals("true", ignoreCase = true))) return true
        throw wrongType(key, "Boolean", o)
    }

    fun getInt(key: String): Int {
        val o = get(key)
        if (o is Number) return o.toInt()
        return o.toString().toIntOrNull() ?: throw wrongType(key, "int", o)
    }

    fun getLong(key: String): Long {
        val o = get(key)
        if (o is Number) return o.toLong()
        return o.toString().toLongOrNull() ?: throw wrongType(key, "long", o)
    }

    fun getDouble(key: String): Double {
        val o = get(key)
        if (o is Number) return o.toDouble()
        return javaParseDouble(o.toString()) ?: throw wrongType(key, "double", o)
    }

    fun getJSONObject(key: String): JsonObjectCompat {
        val o = get(key)
        if (o is JsonObjectCompat) return o
        throw wrongType(key, "JSONObject", o)
    }

    fun getJSONArray(key: String): JsonArrayCompat {
        val o = get(key)
        if (o is JsonArrayCompat) return o
        throw wrongType(key, "JSONArray", o)
    }

    // org.json's optString(key, default) returns a platform type in Kotlin: non-null for a non-null
    // default, nullable for a null one. The two overloads keep both call shapes compiling.
    fun optString(key: String): String = optString(key, "")
    fun optString(key: String, defaultValue: String): String = optStringOrDefault(key, defaultValue)!!
    @kotlin.jvm.JvmName("optStringOrNull")
    fun optString(key: String, @Suppress("UNUSED_PARAMETER") defaultValue: Nothing?): String? = optStringOrDefault(key, null)
    private fun optStringOrDefault(key: String, defaultValue: String?): String? {
        val o = opt(key)
        return if (NULL == o) defaultValue else valueString(o!!)
    }

    fun optBoolean(key: String): Boolean = optBoolean(key, false)
    fun optBoolean(key: String, defaultValue: Boolean): Boolean {
        val o = opt(key)
        if (NULL == o) return defaultValue
        if (o is Boolean) return o
        return try { getBoolean(key) } catch (_: Exception) { defaultValue }
    }

    fun optNumber(key: String): Number? = optNumber(key, null)
    fun optNumber(key: String, defaultValue: Number?): Number? {
        val o = opt(key)
        if (NULL == o) return defaultValue
        if (o is Number) return o
        return stringToNumberOrNull(o.toString()) ?: defaultValue
    }

    fun optInt(key: String): Int = optInt(key, 0)
    fun optInt(key: String, defaultValue: Int): Int = optNumber(key, null)?.toInt() ?: defaultValue
    fun optLong(key: String): Long = optLong(key, 0L)
    fun optLong(key: String, defaultValue: Long): Long = optNumber(key, null)?.toLong() ?: defaultValue
    fun optDouble(key: String): Double = optDouble(key, Double.NaN)
    fun optDouble(key: String, defaultValue: Double): Double = optNumber(key)?.toDouble() ?: defaultValue

    fun optJSONObject(key: String): JsonObjectCompat? = opt(key) as? JsonObjectCompat
    fun optJSONObject(key: String, defaultValue: JsonObjectCompat?): JsonObjectCompat? = opt(key) as? JsonObjectCompat ?: defaultValue
    fun optJSONArray(key: String): JsonArrayCompat? = opt(key) as? JsonArrayCompat
    fun optJSONArray(key: String, defaultValue: JsonArrayCompat?): JsonArrayCompat? = opt(key) as? JsonArrayCompat ?: defaultValue

    fun put(key: String, value: Boolean): JsonObjectCompat = put(key, value as Any?)
    fun put(key: String, value: Int): JsonObjectCompat = put(key, value as Any?)
    fun put(key: String, value: Long): JsonObjectCompat = put(key, value as Any?)
    fun put(key: String, value: Double): JsonObjectCompat = put(key, value as Any?)
    fun put(key: String, value: Float): JsonObjectCompat = put(key, value as Any?)
    fun put(key: String, value: Collection<*>?): JsonObjectCompat = put(key, JsonArrayCompat(value) as Any?)
    fun put(key: String, value: Map<*, *>?): JsonObjectCompat = put(key, JsonObjectCompat(value) as Any?)
    fun put(key: String, value: Any?): JsonObjectCompat {
        if (value != null) {
            testValidity(value)
            map.put(key, value)
        } else {
            remove(key)
        }
        return this
    }

    fun putOpt(key: String?, value: Any?): JsonObjectCompat {
        if (key != null && value != null) put(key, value)
        return this
    }

    fun remove(key: String): Any? = map.remove(key)

    override fun toString(): String = try { StringBuilder().also { write(it) }.toString() } catch (_: Exception) { "null" }

    internal fun write(out: StringBuilder) {
        out.append('{')
        var first = true
        for ((k, v) in map.entries()) {
            if (!first) out.append(',')
            first = false
            out.append(quote(k)).append(':')
            writeValue(out, v)
        }
        out.append('}')
    }

    override fun equals(other: Any?): Boolean = this === other
    override fun hashCode(): Int = super.hashCode()

    private class KeyView(private val keys: MutableList<String>) : AbstractMutableSet<String>() {
        override val size: Int get() = keys.size
        override fun add(element: String): Boolean = throw UnsupportedOperationException()
        override fun iterator(): MutableIterator<String> = keys.iterator()
    }

    companion object {
        /** org.json's JSONObject.NULL: equal to null and to itself, prints as "null". */
        // NULL is a C macro, so the Objective-C header of the iOS framework names it jsonNull.
        @kotlin.native.ObjCName("jsonNull")
        val NULL: Any = JsonNull

        fun stringToValue(string: String): Any {
            if (string.isEmpty()) return string
            if (string.equals("true", ignoreCase = true)) return true
            if (string.equals("false", ignoreCase = true)) return false
            if (string.equals("null", ignoreCase = true)) return NULL
            val initial = string[0]
            if (initial in '0'..'9' || initial == '-') {
                stringToNumberOrNull(string)?.let { return it }
            }
            return string
        }

        fun quote(string: String?): String {
            if (string.isNullOrEmpty()) return "\"\""
            val sb = StringBuilder(string.length + 4)
            var b: Char
            var c = 0.toChar()
            sb.append('"')
            for (i in string.indices) {
                b = c
                c = string[i]
                when (c) {
                    '\\', '"' -> { sb.append('\\'); sb.append(c) }
                    '/' -> { if (b == '<') sb.append('\\'); sb.append(c) }
                    '\b' -> sb.append("\\b")
                    '\t' -> sb.append("\\t")
                    '\n' -> sb.append("\\n")
                    '\u000c' -> sb.append("\\f")
                    '\r' -> sb.append("\\r")
                    else -> if (c < ' ' || (c >= '\u0080' && c < ' ') || (c >= ' ' && c < '℀')) {
                        val hex = c.code.toString(16)
                        sb.append("\\u").append("0000".substring(0, 4 - hex.length)).append(hex)
                    } else {
                        sb.append(c)
                    }
                }
            }
            sb.append('"')
            return sb.toString()
        }

        fun numberToString(number: Number): String {
            testValidity(number)
            var string = javaNumberString(number)
            if (string.indexOf('.') > 0 && string.indexOf('e') < 0 && string.indexOf('E') < 0) {
                while (string.endsWith("0")) string = string.substring(0, string.length - 1)
                if (string.endsWith(".")) string = string.substring(0, string.length - 1)
            }
            return string
        }

        fun wrap(o: Any?): Any? = when (o) {
            null -> NULL
            is JsonObjectCompat, is JsonArrayCompat, JsonNull, is String, is Number, is Boolean, is Char -> o
            is Collection<*> -> JsonArrayCompat(o)
            is Map<*, *> -> JsonObjectCompat(o)
            is Array<*> -> JsonArrayCompat(o.toList())
            else -> o.toString()
        }

        internal fun testValidity(o: Any?) {
            if (o is Double && (o.isInfinite() || o.isNaN())) throw JSONException("JSON does not allow non-finite numbers.")
            if (o is Float && (o.isInfinite() || o.isNaN())) throw JSONException("JSON does not allow non-finite numbers.")
        }

        private fun wrongType(key: String, type: String, value: Any?): JSONException =
            JSONException("JSONObject[${quote(key)}] is not a $type (${describe(value)}).")
    }
}

internal object JsonNull {
    override fun equals(other: Any?): Boolean = other == null || other === this
    override fun hashCode(): Int = 0
    override fun toString(): String = "null"
}

class JsonArrayCompat() : Iterable<Any?> {
    private val list = ArrayList<Any?>()

    constructor(source: String) : this(JsonTokenerCompat(source))

    constructor(x: JsonTokenerCompat) : this() {
        if (x.nextClean() != '[') throw x.syntaxError("A JSONArray text must start with '['")
        var nextChar = x.nextClean()
        if (nextChar.code == 0) throw x.syntaxError("Expected a ',' or ']'")
        if (nextChar != ']') {
            x.back()
            while (true) {
                if (x.nextClean() == ',') {
                    x.back()
                    list.add(JsonObjectCompat.NULL)
                } else {
                    x.back()
                    list.add(x.nextValue())
                }
                when (x.nextClean()) {
                    0.toChar() -> throw x.syntaxError("Expected a ',' or ']'")
                    ',' -> {
                        nextChar = x.nextClean()
                        if (nextChar.code == 0) throw x.syntaxError("Expected a ',' or ']'")
                        if (nextChar == ']') return
                        x.back()
                    }
                    ']' -> return
                    else -> throw x.syntaxError("Expected a ',' or ']'")
                }
            }
        }
    }

    constructor(collection: Collection<*>?) : this() {
        collection?.forEach { list.add(JsonObjectCompat.wrap(it)) }
    }

    constructor(initialCapacity: Int) : this() {
        if (initialCapacity < 0) throw JSONException("JSONArray initial capacity cannot be negative.")
    }

    override fun iterator(): MutableIterator<Any?> = list.iterator()

    fun length(): Int = list.size
    fun isEmpty(): Boolean = list.isEmpty()
    fun opt(index: Int): Any? = if (index < 0 || index >= list.size) null else list[index]
    fun isNull(index: Int): Boolean = JsonObjectCompat.NULL == opt(index)

    operator fun get(index: Int): Any = opt(index) ?: throw JSONException("JSONArray[$index] not found.")

    fun getString(index: Int): String {
        val o = get(index)
        if (o is String) return o
        throw JSONException("JSONArray[$index] is not a String (${describe(o)}).")
    }

    fun getBoolean(index: Int): Boolean {
        val o = get(index)
        if (o == false || (o is String && o.equals("false", ignoreCase = true))) return false
        if (o == true || (o is String && o.equals("true", ignoreCase = true))) return true
        throw JSONException("JSONArray[$index] is not a boolean (${describe(o)}).")
    }

    fun getInt(index: Int): Int {
        val o = get(index)
        if (o is Number) return o.toInt()
        return o.toString().toIntOrNull() ?: throw JSONException("JSONArray[$index] is not a int (${describe(o)}).")
    }

    fun getLong(index: Int): Long {
        val o = get(index)
        if (o is Number) return o.toLong()
        return o.toString().toLongOrNull() ?: throw JSONException("JSONArray[$index] is not a long (${describe(o)}).")
    }

    fun getDouble(index: Int): Double {
        val o = get(index)
        if (o is Number) return o.toDouble()
        return javaParseDouble(o.toString()) ?: throw JSONException("JSONArray[$index] is not a double (${describe(o)}).")
    }

    fun getJSONObject(index: Int): JsonObjectCompat {
        val o = get(index)
        if (o is JsonObjectCompat) return o
        throw JSONException("JSONArray[$index] is not a JSONObject (${describe(o)}).")
    }

    fun getJSONArray(index: Int): JsonArrayCompat {
        val o = get(index)
        if (o is JsonArrayCompat) return o
        throw JSONException("JSONArray[$index] is not a JSONArray (${describe(o)}).")
    }

    fun optString(index: Int): String = optString(index, "")
    fun optString(index: Int, defaultValue: String): String = optStringOrDefault(index, defaultValue)!!
    @kotlin.jvm.JvmName("optStringOrNull")
    fun optString(index: Int, @Suppress("UNUSED_PARAMETER") defaultValue: Nothing?): String? = optStringOrDefault(index, null)
    private fun optStringOrDefault(index: Int, defaultValue: String?): String? {
        val o = opt(index)
        return if (JsonObjectCompat.NULL == o) defaultValue else valueString(o!!)
    }

    fun optBoolean(index: Int): Boolean = optBoolean(index, false)
    fun optBoolean(index: Int, defaultValue: Boolean): Boolean {
        val o = opt(index)
        if (JsonObjectCompat.NULL == o) return defaultValue
        if (o is Boolean) return o
        if (o is String) {
            if (o.equals("false", ignoreCase = true)) return false
            if (o.equals("true", ignoreCase = true)) return true
        }
        return defaultValue
    }

    fun optNumber(index: Int, defaultValue: Number? = null): Number? {
        val o = opt(index)
        if (JsonObjectCompat.NULL == o) return defaultValue
        if (o is Number) return o
        if (o is String) return stringToNumberOrNull(o) ?: defaultValue
        return defaultValue
    }

    fun optInt(index: Int): Int = optInt(index, 0)
    fun optInt(index: Int, defaultValue: Int): Int = optNumber(index, null)?.toInt() ?: defaultValue
    fun optLong(index: Int): Long = optLong(index, 0L)
    fun optLong(index: Int, defaultValue: Long): Long = optNumber(index, null)?.toLong() ?: defaultValue
    fun optDouble(index: Int): Double = optDouble(index, Double.NaN)
    fun optDouble(index: Int, defaultValue: Double): Double = optNumber(index, null)?.toDouble() ?: defaultValue

    fun optJSONObject(index: Int): JsonObjectCompat? = opt(index) as? JsonObjectCompat
    fun optJSONArray(index: Int): JsonArrayCompat? = opt(index) as? JsonArrayCompat

    fun put(value: Boolean): JsonArrayCompat = put(value as Any?)
    fun put(value: Int): JsonArrayCompat = put(value as Any?)
    fun put(value: Long): JsonArrayCompat = put(value as Any?)
    fun put(value: Double): JsonArrayCompat = put(value as Any?)
    fun put(value: Collection<*>?): JsonArrayCompat = put(JsonArrayCompat(value) as Any?)
    fun put(value: Map<*, *>?): JsonArrayCompat = put(JsonObjectCompat(value) as Any?)
    fun put(value: Any?): JsonArrayCompat {
        JsonObjectCompat.testValidity(value)
        list.add(value)
        return this
    }

    fun put(index: Int, value: Any?): JsonArrayCompat {
        if (index < 0) throw JSONException("JSONArray[$index] not found.")
        if (index < list.size) {
            JsonObjectCompat.testValidity(value)
            list[index] = value
            return this
        }
        while (index != list.size) list.add(JsonObjectCompat.NULL)
        return put(value)
    }

    fun remove(index: Int): Any? = if (index >= 0 && index < list.size) list.removeAt(index) else null

    fun toList(): MutableList<Any?> = list.mapTo(ArrayList()) { unwrap(it) }

    fun join(separator: String): String = list.joinToString(separator) { valueToString(it) }

    override fun toString(): String = try { StringBuilder().also { write(it) }.toString() } catch (_: Exception) { "null" }

    internal fun write(out: StringBuilder) {
        out.append('[')
        list.forEachIndexed { i, v ->
            if (i > 0) out.append(',')
            writeValue(out, v)
        }
        out.append(']')
    }

    override fun equals(other: Any?): Boolean = this === other
    override fun hashCode(): Int = super.hashCode()
}

private fun unwrap(v: Any?): Any? = when (v) {
    is JsonObjectCompat -> v.toMap()
    is JsonArrayCompat -> v.toList()
    JsonNull -> null
    else -> v
}

/** java.lang.Object.toString of a stored value, as optString returns it. */
internal fun valueString(o: Any): String = when (o) {
    is Number -> javaNumberString(o)
    else -> o.toString()
}

internal fun javaNumberString(n: Number): String = when (n) {
    is Double -> javaDoubleString(n)
    is Float -> javaDoubleString(n.toDouble())
    else -> n.toString()
}

/** Double.toString as Java prints it for the values org.json produces (it only keeps -0.0 and hex floats). */
internal fun javaDoubleString(d: Double): String {
    if (d.isNaN()) return "NaN"
    if (d == Double.POSITIVE_INFINITY) return "Infinity"
    if (d == Double.NEGATIVE_INFINITY) return "-Infinity"
    if (d == 0.0) return if (1.0 / d < 0) "-0.0" else "0.0"
    val s = d.toString()
    return if (s.contains('.') || s.contains('E') || s.contains('e')) s.replace("e", "E") else "$s.0"
}

internal fun valueToString(value: Any?): String = when (value) {
    null, JsonNull -> "null"
    is JsonObjectCompat -> value.toString()
    is JsonArrayCompat -> value.toString()
    is Number -> {
        val s = JsonObjectCompat.numberToString(value)
        if (NUMBER_PATTERN.matches(s)) s else JsonObjectCompat.quote(s)
    }
    is Boolean -> value.toString()
    is Map<*, *> -> JsonObjectCompat(value).toString()
    is Collection<*> -> JsonArrayCompat(value).toString()
    else -> JsonObjectCompat.quote(value.toString())
}

private val NUMBER_PATTERN = Regex("-?(?:0|[1-9]\\d*)(?:\\.\\d+)?(?:[eE][+-]?\\d+)?")

private fun writeValue(out: StringBuilder, value: Any?) {
    when (value) {
        is JsonObjectCompat -> value.write(out)
        is JsonArrayCompat -> value.write(out)
        else -> out.append(valueToString(value))
    }
}

private fun describe(value: Any?): String = when (value) {
    null -> "null"
    is String -> "class java.lang.String : $value"
    is Int -> "class java.lang.Integer : $value"
    is Long -> "class java.lang.Long : $value"
    is Boolean -> "class java.lang.Boolean : $value"
    is JsonDecimal -> "class java.math.BigDecimal : $value"
    is JsonObjectCompat -> "class org.json.JSONObject"
    is JsonArrayCompat -> "class org.json.JSONArray"
    else -> value.toString()
}

/** Double.parseDouble: trims ASCII whitespace, accepts a trailing d/D/f/F, rejects hex floats here. */
internal fun javaParseDouble(s: String): Double? {
    val t = s.trim { it <= ' ' }
    val core = if (t.isNotEmpty() && t.last() in "dDfF" && !t.endsWith("Infinity")) t.dropLast(1) else t
    return core.toDoubleOrNull()
}

/** JSONObject.stringToNumber, or null where it throws NumberFormatException. */
internal fun stringToNumberOrNull(input: String): Number? {
    if (input.isEmpty()) return null
    var v = input
    if (v.startsWith(".")) v = "0$v"
    if (v.startsWith("-.")) v = "-0." + v.substring(2)
    val initial = v[0]
    if (!(initial in '0'..'9' || initial == '-')) return null
    if (v.indexOf('.') > -1 || v.indexOf('e') > -1 || v.indexOf('E') > -1 || v == "-0") {
        val bd = JsonDecimal.parse(v)
        if (bd != null) {
            if (initial == '-' && bd.isZero()) return -0.0
            return bd
        }
        val d = javaParseDouble(v) ?: return null
        if (d.isNaN() || d.isInfinite()) return null
        return d
    }
    if (initial == '0' && v.length > 1) {
        if (v[1] in '0'..'9') return null
    } else if (initial == '-' && v.length > 2) {
        if (v[1] == '0' && v[2] in '0'..'9') return null
    }
    val negative = v.startsWith('-')
    val digits = if (negative) v.substring(1) else v
    if (digits.isEmpty() || !digits.all { it in '0'..'9' }) return null
    val trimmed = digits.trimStart('0').ifEmpty { "0" }
    val signed = if (negative && trimmed != "0") "-$trimmed" else trimmed
    signed.toIntOrNull()?.let { return it }
    signed.toLongOrNull()?.let { return it }
    return JsonBigInteger(signed)
}
