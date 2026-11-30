package app.nyora.data.engine

import app.nyora.compat.net.JsoupUrl
import com.fleeksoft.ksoup.nodes.Node

/*
 * Jsoup's Node.absUrl and the "abs:" form of Node.attr, resolving with Jsoup's own rules
 * (app.nyora.compat.net.JsoupUrl). The iOS build rewrites the engines' absUrl(...) and
 * attr("abs:...") calls to these; Ksoup's built-in resolution differs from Jsoup's.
 */

internal fun Node.jsoupAbsUrl(attributeKey: String): String {
    if (!(hasAttributes() && attributes().hasKeyIgnoreCase(attributeKey))) return ""
    return JsoupUrl.resolve(baseUri(), attributes().getIgnoreCase(attributeKey))
}

internal fun Node.jsoupAttr(attributeKey: String): String {
    if (!hasAttributes()) return ""
    val value = attributes().getIgnoreCase(attributeKey)
    return when {
        value.isNotEmpty() -> value
        attributeKey.startsWith("abs:") -> jsoupAbsUrl(attributeKey.substring("abs:".length))
        else -> ""
    }
}
