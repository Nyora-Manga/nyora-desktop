package com.nyora.ios.engine

import java.io.File

fun fixtureRoot(): File = File(System.getenv("NYORA_FIXTURES") ?: error("NYORA_FIXTURES is not set"))

fun fixtureBytes(path: String): ByteArray? = File(fixtureRoot(), path).takeIf(File::isFile)?.readBytes()
