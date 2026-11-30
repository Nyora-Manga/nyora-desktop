package org.jsoup

import com.fleeksoft.ksoup.Ksoup
import org.jsoup.nodes.Document

/** On iOS the engines' Jsoup calls run on Ksoup, the Kotlin Multiplatform port of Jsoup. */
object Jsoup {
    fun parse(html: String): Document = Ksoup.parse(html)
    fun parse(html: String, baseUri: String): Document = Ksoup.parse(html, baseUri)
    fun parse(html: String, baseUri: String, parser: org.jsoup.parser.Parser): Document = Ksoup.parse(html, parser, baseUri)
    fun parseBodyFragment(bodyHtml: String): Document = Ksoup.parseBodyFragment(bodyHtml)
    fun parseBodyFragment(bodyHtml: String, baseUri: String): Document = Ksoup.parseBodyFragment(bodyHtml, baseUri)
}
