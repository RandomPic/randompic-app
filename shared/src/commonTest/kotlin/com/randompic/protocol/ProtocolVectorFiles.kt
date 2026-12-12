package com.randompic.protocol

/**
 * Reads every `*.json` file directly inside [directory], a path relative to the repository root
 * such as `protocol/vectors`. Keys are file names without the extension; an absent directory
 * reads as empty.
 *
 * Common code has no file API, so each test target supplies its own: the JVM, the Android host
 * tests and the native (iOS) tests.
 */
expect fun readProtocolVectorFiles(directory: String): Map<String, String>

/**
 * Writes a game transcript that no longer matches `protocol/transcripts/` (issue #84) where a
 * developer can review and copy it, and returns that path; null where the target cannot write
 * one (iOS: the JVM tests write the same transcript).
 */
expect fun saveActualTranscript(name: String, text: String): String?
