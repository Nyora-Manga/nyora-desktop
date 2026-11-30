package com.nyora.ios.engine

/** The one lock the on-device host takes around its small shared maps. */
internal inline fun <T> engineLocked(noinline block: () -> T): T = app.nyora.compat.time.platformLocked(block)

/** The bundled catalogue files: classpath resources on the JVM, generated constants on iOS. */
internal fun bundledResourceText(name: String): String? = platformBundledResource(name)
