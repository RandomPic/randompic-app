package com.randompic.diagnostics

/**
 * Keeps, in the app's private storage, the one report the player sent that has not reached the
 * relay yet (bug-reporting.md §7). Each app implements it; no backup may take the file.
 *
 * It holds the text the player saw, not a report to write again. Nothing here throws: a report that
 * cannot be kept is lost, never a reason to stop the app.
 */
interface PendingReportStore {
    /** The text last written, or null when none waits or it cannot be read. */
    fun read(): String?

    /** Replaces the report that waits, if there is one. */
    fun write(payload: String)

    fun delete()
}
