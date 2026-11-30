package com.nyora.ios.engine

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

// The JVM side of the on-device host, compiled only into the JVM tests.

internal fun platformIoDispatcher(): CoroutineDispatcher = Dispatchers.IO

internal fun platformBundledResource(name: String): String? =
    DeviceEngineContext::class.java.classLoader.getResourceAsStream(name)?.bufferedReader()?.use { it.readText() }

internal fun org.jsoup.nodes.Element.engineAttr(name: String): String = attr(name)
