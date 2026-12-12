package com.randompic.android.simulation

import android.content.Context
import androidx.core.net.toUri
import com.randompic.app.simulation.MediaFiles
import com.randompic.app.simulation.safeFileName
import java.io.File

/**
 * Received photos go to a folder of the app's cache, emptied when the session ends. Debug builds
 * only: the work is small (sample photos) and runs on the main thread with the fake network.
 */
class CacheMediaFiles(private val context: Context) : MediaFiles {

    private val folder get() = File(context.cacheDir, "simulated-game")

    override fun read(uri: String): ByteArray? = runCatching {
        context.contentResolver.openInputStream(uri.toUri())?.use { it.readBytes() }
    }.getOrNull()

    override fun save(mediaId: String, bytes: ByteArray): String {
        val file = File(folder.apply { mkdirs() }, safeFileName(mediaId))
        file.writeBytes(bytes)
        return file.toUri().toString()
    }

    override fun clear() {
        folder.deleteRecursively()
    }
}
