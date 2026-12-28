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
    return cleaned.toString().cutTo(MAX_DISPLAY_NAME_LENGTH).takeIf { it.isNotEmpty() }
}

/**
 * [name], already cleaned by [sanitizeDisplayName], told apart from the names in [taken] (issue
 * #239): followed by the first number that makes it unique, as in "Léa 2", and cut first when the
 * number would not fit in [MAX_DISPLAY_NAME_LENGTH]. Two names that only differ by their case or
 * their spaces are the same: players would read or hear one name.
 */
fun distinctDisplayName(name: String, taken: Collection<String>): String {
    val used = taken.mapTo(mutableSetOf()) { it.comparable() }
    if (name.comparable() !in used) return name
    return generateSequence(2) { it + 1 }
        .map { number -> " $number".let { name.cutTo(MAX_DISPLAY_NAME_LENGTH - it.length) + it } }
        .first { it.comparable() !in used }
}

private fun String.comparable(): String = filterNot { it.isWhitespace() }.lowercase()

/** The first [length] characters at most, without half an emoji nor a space at the end. */
private fun String.cutTo(length: Int): String {
    val cut = take(length)
    return (if (cut.lastOrNull()?.isHighSurrogate() == true) cut.dropLast(1) else cut).trimEnd()
}

/** Characters with nothing to show: controls, invisible formatting, private use, lone surrogates. */
private fun Char.isHiddenInName(): Boolean =
    isISOControl() ||
        category == CharCategory.FORMAT ||
        category == CharCategory.PRIVATE_USE ||
        category == CharCategory.SURROGATE
