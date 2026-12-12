@file:OptIn(ExperimentalForeignApi::class)

package com.randompic.protocol

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import platform.posix.closedir
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fread
import platform.posix.getcwd
import platform.posix.getenv
import platform.posix.opendir
import platform.posix.readdir

/**
 * Native tests (iOS) read the vectors with POSIX calls. The iOS simulator runs the test binary
 * from the Mac's file system, so the repository is reachable; Gradle passes its path in
 * `RANDOMPIC_REPO_ROOT` (see shared/build.gradle.kts). Without it, walk up from the working
 * directory as the JVM tests do.
 */
actual fun readProtocolVectorFiles(directory: String): Map<String, String> {
    val dir = candidateRoots().map { "$it/$directory" }.firstOrNull(::isDirectory)
        ?: return emptyMap()
    return jsonFileNames(dir).sorted()
        .associate { it.removeSuffix(".json") to readText("$dir/$it") }
}

private fun candidateRoots(): Sequence<String> = sequence {
    getenv(REPO_ROOT_VARIABLE)?.toKString()?.takeIf { it.isNotEmpty() }?.let { yield(it) }
    var current = workingDirectory() ?: return@sequence
    while (current.isNotEmpty()) {
        yield(current)
        current = parentOf(current)
    }
}

/** `/a/b` gives `/a`, and `/a` gives an empty string: the walk stops below the root. */
private fun parentOf(path: String): String = path.substringBeforeLast('/', missingDelimiterValue = "")

private fun workingDirectory(): String? = memScoped {
    val buffer = allocArray<ByteVar>(PATH_BUFFER_SIZE)
    getcwd(buffer, PATH_BUFFER_SIZE.convert())?.toKString()
}

private fun isDirectory(path: String): Boolean {
    val handle = opendir(path) ?: return false
    closedir(handle)
    return true
}

private fun jsonFileNames(dir: String): List<String> {
    val handle = opendir(dir) ?: return emptyList()
    try {
        return generateSequence { readdir(handle) }
            .map { it.pointed.d_name.toKString() }
            .filter { it.endsWith(".json") }
            .toList()
    } finally {
        closedir(handle)
    }
}

private fun readText(path: String): String {
    val file = fopen(path, "rb") ?: error("Cannot open $path")
    try {
        val bytes = mutableListOf<ByteArray>()
        val chunk = ByteArray(CHUNK_SIZE)
        while (true) {
            val read = chunk.usePinned { fread(it.addressOf(0), 1.convert(), CHUNK_SIZE.convert(), file) }
            if (read.toInt() == 0) break
            bytes += chunk.copyOf(read.toInt())
        }
        return bytes.fold(ByteArray(0)) { all, part -> all + part }.decodeToString()
    } finally {
        fclose(file)
    }
}

private const val REPO_ROOT_VARIABLE = "RANDOMPIC_REPO_ROOT"
private const val PATH_BUFFER_SIZE = 4096
private const val CHUNK_SIZE = 8192

/** iOS tests do not write files: the JVM tests write the same transcript. */
actual fun saveActualTranscript(name: String, text: String): String? = null
