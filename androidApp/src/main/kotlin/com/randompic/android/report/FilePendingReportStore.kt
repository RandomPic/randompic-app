package com.randompic.android.report

import android.content.Context
import com.randompic.diagnostics.PendingReportStore
import java.io.File
import java.io.IOException

/** The report that waits for a network, in [file]: private to the app and left out of backups. */
class FilePendingReportStore(private val file: File) : PendingReportStore {

    override fun read(): String? = try {
        if (file.isFile) file.readText() else null
    } catch (_: IOException) {
        null
    }

    override fun write(payload: String) {
        try {
            file.parentFile?.mkdirs()
            file.writeText(payload)
        } catch (_: IOException) {
            // Not kept: the controller reads it back and says so.
        }
    }

    override fun delete() {
        file.delete()
    }

    companion object {
        fun of(context: Context) = FilePendingReportStore(File(context.noBackupFilesDir, "pending-bug-report.json"))
    }
}
