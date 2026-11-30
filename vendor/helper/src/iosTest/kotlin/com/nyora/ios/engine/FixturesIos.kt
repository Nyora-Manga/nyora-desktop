package com.nyora.ios.engine

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.NSProcessInfo
import platform.Foundation.dataWithContentsOfFile
import platform.posix.memcpy

@OptIn(ExperimentalForeignApi::class)
fun fixtureBytes(path: String): ByteArray? {
    val root = NSProcessInfo.processInfo.environment["NYORA_FIXTURES"] as? String ?: error("NYORA_FIXTURES is not set")
    val data = NSData.dataWithContentsOfFile("$root/$path") ?: return null
    val out = ByteArray(data.length.toInt())
    if (out.isNotEmpty()) out.usePinned { memcpy(it.addressOf(0), data.bytes, data.length) }
    return out
}
