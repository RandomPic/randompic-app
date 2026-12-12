package com.randompic.android.transport

import com.randompic.transport.nearby.IncomingFile
import com.randompic.transport.nearby.ReceivedMediaFiles
import java.io.File

/**
 * [ReceivedMediaFiles] in one directory of the app's private storage.
 *
 * @param isImage whether a stored file decodes as an image (`isDecodableImage` on Android).
 * @param uriOf the URI the app can read a stored file at (`Uri.fromFile` on Android).
 */
class DirectoryMediaFiles(
    private val directory: File,
    private val isImage: (File) -> Boolean = { true },
    private val uriOf: (File) -> String
) : ReceivedMediaFiles {

    override fun copy(file: IncomingFile, name: String): String? {
        val destination = fileOf(name)
        val copied = runCatching {
            val stream = (file as? StreamIncomingFile)?.openStream() ?: return "payload had no readable source"
            stream.use { input -> destination.outputStream().use { output -> input.copyTo(output) } }
        }
        if (copied.isFailure) {
            destination.delete()
            return copied.exceptionOrNull()?.message ?: "copy failed"
        }
        return null
    }

    override fun isImage(name: String): Boolean = isImage(fileOf(name))

    override fun rename(from: String, to: String): Boolean = fileOf(from).renameTo(fileOf(to))

    override fun delete(name: String) {
        fileOf(name).delete()
    }

    override fun names(): List<String> = directory.listFiles()?.map { it.name }.orEmpty()

    override fun uriOf(name: String): String = uriOf(fileOf(name))

    /** Names come from [com.randompic.transport.nearby.MediaPayloadAssembler]: plain file names, never paths. */
    private fun fileOf(name: String): File {
        require('/' in name == false && name != "." && name != "..") { "not a plain file name: $name" }
        return File(directory.apply { mkdirs() }, name)
    }
}
