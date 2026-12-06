package com.randompic.protocol

/**
 * Reads every `*.json` file directly inside [directory], a path relative to the repository root
 * such as `protocol/vectors`. Keys are file names without the extension; an absent directory
 * reads as empty.
 *
 * Common code has no file API, so each test target supplies its own. iOS targets (M2) will need
 * one too.
 */
expect fun readProtocolVectorFiles(directory: String): Map<String, String>
