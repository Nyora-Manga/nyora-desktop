package java.util

/** java.util.Locale: language, country and variant, normalized the way Java normalizes them. */
class Locale(language: String, country: String = "", variant: String = "") {
    val language: String = language.lowercase()
    val country: String = country.uppercase()
    val variant: String = variant

    fun toLanguageTag(): String {
        if (!isWellFormedLanguage(language)) return "und"
        val sb = StringBuilder(if (language.isEmpty()) "und" else language)
        if (country.isNotEmpty() && (country.length == 2 && country.all { it in 'A'..'Z' } || country.length == 3 && country.all { it in '0'..'9' })) {
            sb.append('-').append(country)
        }
        return sb.toString()
    }

    /** The language's name in [inLocale] (Foundation's CLDR names), "" for the root locale. */
    fun getDisplayLanguage(inLocale: Locale): String =
        if (language.isEmpty()) "" else displayNames(inLocale).displayNameForKey(platform.Foundation.NSLocaleLanguageCode, language) ?: language

    fun getDisplayLanguage(): String = getDisplayLanguage(getDefault())

    /** "language (country)" in [inLocale], as Java formats it. */
    fun getDisplayName(inLocale: Locale): String {
        val names = displayNames(inLocale)
        val lang = if (language.isEmpty()) "" else names.displayNameForKey(platform.Foundation.NSLocaleLanguageCode, language) ?: language
        val ctry = if (country.isEmpty()) "" else names.displayNameForKey(platform.Foundation.NSLocaleCountryCode, country) ?: country
        return when {
            lang.isEmpty() -> ctry
            ctry.isEmpty() -> lang
            else -> "$lang ($ctry)"
        }
    }

    fun getDisplayName(): String = getDisplayName(getDefault())

    private fun displayNames(inLocale: Locale): platform.Foundation.NSLocale =
        platform.Foundation.NSLocale(localeIdentifier = inLocale.toLanguageTag().takeIf { it != "und" } ?: "en")

    /** The tag the date symbols are looked up by; a malformed language falls back to the root locale as in Java. */
    internal fun symbolsTag(): String = when {
        language.isEmpty() || !isWellFormedLanguage(language) -> ""
        country.isNotEmpty() -> "$language-$country"
        else -> language
    }

    override fun toString(): String = buildString {
        append(language)
        if (country.isNotEmpty() || variant.isNotEmpty()) append('_').append(country)
        if (variant.isNotEmpty()) append('_').append(variant)
    }

    override fun equals(other: Any?): Boolean =
        other is Locale && other.language == language && other.country == country && other.variant == variant

    override fun hashCode(): Int = (language.hashCode() * 31 + country.hashCode()) * 31 + variant.hashCode()

    companion object {
        val ROOT = Locale("")
        val ENGLISH = Locale("en")
        val US = Locale("en", "US")
        val UK = Locale("en", "GB")
        val CANADA = Locale("en", "CA")
        val FRENCH = Locale("fr")
        val FRANCE = Locale("fr", "FR")
        val GERMAN = Locale("de")
        val GERMANY = Locale("de", "DE")
        val ITALIAN = Locale("it")
        val ITALY = Locale("it", "IT")
        val JAPANESE = Locale("ja")
        val JAPAN = Locale("ja", "JP")
        val KOREAN = Locale("ko")
        val KOREA = Locale("ko", "KR")
        val CHINESE = Locale("zh")
        val CHINA = Locale("zh", "CN")
        val SIMPLIFIED_CHINESE = Locale("zh", "CN")
        val TRADITIONAL_CHINESE = Locale("zh", "TW")

        fun getDefault(): Locale = US

        fun forLanguageTag(languageTag: String): Locale {
            val parts = languageTag.replace('_', '-').split('-')
            val lang = parts.getOrNull(0).orEmpty()
            if (lang.isEmpty() || lang.equals("und", true) || !isWellFormedLanguage(lang.lowercase())) return ROOT
            var country = ""
            for (p in parts.drop(1)) {
                if (p.length == 4 && p.all { it.isLetter() }) continue // script
                if ((p.length == 2 && p.all { it.isLetter() }) || (p.length == 3 && p.all { it.isDigit() })) country = p
                break
            }
            return Locale(lang, country)
        }

        private fun isWellFormedLanguage(l: String): Boolean = l.isEmpty() || (l.length in 2..8 && l.all { it in 'a'..'z' })
    }
}
