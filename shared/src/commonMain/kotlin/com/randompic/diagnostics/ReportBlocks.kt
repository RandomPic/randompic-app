package com.randompic.diagnostics

/**
 * The text of a report, from [ReportSerializer], cut into blocks for a list that draws only what is
 * on the screen: one per field and one per event. Joined with line breaks, they are the whole text:
 * the player is shown everything that leaves (bug-reporting.md §7).
 */
fun reportBlocks(payload: String): List<String> {
    val blocks = mutableListOf<MutableList<String>>()
    for (line in payload.split('\n')) {
        // The indentation of the serializer: two spaces for a field, four for an event's brace.
        val startsBlock = line.startsWith("  \"") || line.startsWith("    {")
        if (startsBlock || blocks.isEmpty()) blocks += mutableListOf(line) else blocks.last() += line
    }
    return blocks.map { it.joinToString("\n") }
}
