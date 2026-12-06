package com.randompic.protocol

import java.io.File

actual fun readProtocolVectorFiles(directory: String): Map<String, String> {
    // Gradle runs tests from the module directory; walk up to the repository root.
    val start = File("").absoluteFile
    val dir = generateSequence(start) { it.parentFile }
        .map { File(it, directory) }
        .firstOrNull { it.isDirectory }
        ?: return emptyMap()
    return dir.listFiles { file -> file.isFile && file.name.endsWith(".json") }.orEmpty()
        .sortedBy { it.name }
        .associate { it.name.removeSuffix(".json") to it.readText(Charsets.UTF_8) }
}
