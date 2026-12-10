package com.randompic.android.media

import android.content.Context
import com.randompic.media.AnalysisStore
import java.io.File

/**
 * Keeps the photo analyses in one private file (issue #37). The app's no-backup folder keeps it
 * out of Android's backups, on top of `allowBackup="false"`: it never leaves the phone.
 *
 * A write goes to a temporary file first, then replaces the old one, so that a stop in the middle
 * never leaves half a cache. An unreadable file reads as none.
 */
class FileAnalysisStore(private val file: File) : AnalysisStore {

    override fun read(): String? = try {
        if (file.isFile) file.readText() else null
    } catch (_: java.io.IOException) {
        null
    }

    override fun write(text: String) {
        try {
            file.parentFile?.mkdirs()
            val temporary = File(file.path + ".tmp")
            temporary.writeText(text)
            if (!temporary.renameTo(file)) {
                file.delete()
                temporary.renameTo(file)
            }
        } catch (_: java.io.IOException) {
            // A cache that cannot be written is analyzed again next time: nothing is lost.
        }
    }

    override fun delete() {
        file.delete()
        File(file.path + ".tmp").delete()
    }

    companion object {
        fun of(context: Context) = FileAnalysisStore(File(context.noBackupFilesDir, "photo-analysis.txt"))
    }
}
