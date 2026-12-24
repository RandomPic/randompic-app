package com.randompic.diagnostics

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json

/**
 * Writes a report as the text that is both shown to the player and sent (bug-reporting.md §7): laid
 * out for them to read, one fact per line, with nothing for what this phone does not have.
 */
object ReportSerializer {

    const val TRUNCATION_MARKER = "…[truncated]"

    @OptIn(ExperimentalSerializationApi::class)
    private val json = Json {
        prettyPrint = true
        prettyPrintIndent = "  "
        explicitNulls = false
        // A pending report on disk may have been written by an older app version.
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(report: BugReport): String = json.encodeToString(BugReport.serializer(), report)

    /**
     * Returns null rather than throwing on anything unreadable.
     *
     * A pending report written by a previous app version may reference a DiagnosticEvent type
     * that has since been renamed or removed, which makes kotlinx.serialization throw. Losing one
     * pending bug report is always preferable to crashing on launch.
     */
    fun decode(json: String): BugReport? = try {
        this.json.decodeFromString(BugReport.serializer(), json)
            .takeIf { it.schemaVersion == BugReport.SCHEMA_VERSION }
    } catch (e: Exception) {
        null
    }

    /**
     * Shrinks [report] until it encodes to at most [maxBytes] bytes of UTF-8.
     *
     * Events are dropped oldest-first, because the events nearest the failure are the ones worth
     * keeping. If dropping every event is still not enough, the user description is truncated.
     */
    fun fitToLimit(report: BugReport, maxBytes: Int = BugReport.MAX_BYTES): BugReport {
        if (sizeOf(report) <= maxBytes) return report

        var current = report
        while (current.events.isNotEmpty() && sizeOf(current) > maxBytes) {
            val drop = maxOf(1, current.events.size / 10)
            current = current.copy(events = current.events.drop(drop))
        }
        if (sizeOf(current) <= maxBytes) return current

        // Shrink the description until it fits. This loops rather than computing a single offset
        // because the overshoot is measured in UTF-8 bytes while take() counts characters, and the
        // two differ for any non-ASCII text.
        var keep = current.userDescription.length
        while (keep > 0) {
            keep = (keep - ((sizeOf(current) - maxBytes).coerceAtLeast(1))).coerceAtLeast(0)
            current = current.copy(
                userDescription = report.userDescription.take(keep) + TRUNCATION_MARKER
            )
            if (sizeOf(current) <= maxBytes) return current
        }
        return current.copy(userDescription = TRUNCATION_MARKER)
    }

    /** Size in bytes of the UTF-8 encoding: what the report weighs on the wire. */
    fun sizeOf(report: BugReport): Int = encode(report).encodeToByteArray().size
}
