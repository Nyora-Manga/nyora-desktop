package com.nyora.ios.engine

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import app.nyora.data.engine.jsoupAttr

internal fun platformIoDispatcher(): CoroutineDispatcher = Dispatchers.IO

internal fun platformBundledResource(name: String): String? = IosBundledResources.text(name)

/** Element.attr as Jsoup answers it ("abs:" resolved by Jsoup's rules, see JsoupUrlCompat). */
internal fun org.jsoup.nodes.Element.engineAttr(name: String): String = jsoupAttr(name)
