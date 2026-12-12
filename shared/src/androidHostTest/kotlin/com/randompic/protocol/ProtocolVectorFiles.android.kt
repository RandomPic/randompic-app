package com.randompic.protocol

import java.io.File

// Same as the JVM version: Android host tests run on the JVM, but in their own source set.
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

actual fun saveActualTranscript(name: String, text: String): String? {
    // Gradle runs tests from the module directory: the file lands in shared/build/.
    val file = File("build/transcripts/actual/$name.json").absoluteFile
    file.parentFile.mkdirs()
    file.writeText(text, Charsets.UTF_8)
    return file.path
}
