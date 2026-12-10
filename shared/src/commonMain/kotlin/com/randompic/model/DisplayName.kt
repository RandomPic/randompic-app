package com.randompic.model

/** The longest player name, in characters, shown on the other phones' screens. */
const val MAX_DISPLAY_NAME_LENGTH: Int = 24

/** The name the host gives a player whose name is empty once cleaned. */
const val FALLBACK_DISPLAY_NAME: String = "Player"

/**
 * Cleans a player name for display, or returns null when nothing is left (audit S9).
 *
 * Names come from other phones, over the radio, so they are not trusted: control characters and
 * invisible formatting characters (zero-width spaces, text direction overrides) are removed, runs
 * of whitespace become one space, and the result is trimmed and cut to [MAX_DISPLAY_NAME_LENGTH]
 * characters without splitting an emoji or other surrogate pair.
 */
fun sanitizeDisplayName(raw: String): String? {
    val cleaned = StringBuilder(raw.length)
    var pendingSpace = false
    var i = 0
    while (i < raw.length) {
        val char = raw[i]
        val pair = char.isHighSurrogate() && i + 1 < raw.length && raw[i + 1].isLowSurrogate()
        val width = if (pair) 2 else 1
        when {
            char.isWhitespace() -> pendingSpace = cleaned.isNotEmpty()
            !pair && char.isHiddenInName() -> Unit
            else -> {
                if (pendingSpace) cleaned.append(' ')
                pendingSpace = false
                cleaned.append(raw, i, i + width)
            }
        }
        i += width
    }
    var name = cleaned.take(MAX_DISPLAY_NAME_LENGTH).toString()
    if (name.lastOrNull()?.isHighSurrogate() == true) name = name.dropLast(1)
    return name.trimEnd().takeIf { it.isNotEmpty() }
}

/** Characters with nothing to show: controls, invisible formatting, private use, lone surrogates. */
private fun Char.isHiddenInName(): Boolean =
    isISOControl() ||
        category == CharCategory.FORMAT ||
        category == CharCategory.PRIVATE_USE ||
        category == CharCategory.SURROGATE
