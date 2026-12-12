package com.randompic.transport.nearby

import com.randompic.diagnostics.DiagnosticLog
import com.randompic.transport.SessionTransport
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import platform.Foundation.NSFileManager
import platform.Foundation.NSURL
import platform.UIKit.UIImage

/** A photo being received on iOS: Nearby writes it at [path] while it arrives. */
interface LocalIncomingFile : IncomingFile {
    val path: String
}

/**
 * [ReceivedMediaFiles] in one directory of the app's sandbox, through `NSFileManager` (issue #43).
 * The app gives a directory under Caches: private to the app, and never backed up.
 */
@OptIn(ExperimentalForeignApi::class)
class FileManagerMediaFiles(private val directoryPath: String) : ReceivedMediaFiles {

    private val files = NSFileManager.defaultManager

    override fun copy(file: IncomingFile, name: String): String? {
        val source = (file as? LocalIncomingFile)?.path ?: return "payload had no readable source"
        val destination = pathOf(name)
        files.removeItemAtPath(destination, error = null)
        if (!files.copyItemAtPath(source, toPath = destination, error = null)) {
            files.removeItemAtPath(destination, error = null)
            return "copy failed"
        }
        return null
    }

    override fun isImage(name: String): Boolean = UIImage.imageWithContentsOfFile(pathOf(name)) != null

    override fun rename(from: String, to: String): Boolean {
        val source = pathOf(from)
        val destination = pathOf(to)
        if (!files.fileExistsAtPath(source)) return false
        files.removeItemAtPath(destination, error = null)
        return files.moveItemAtPath(source, toPath = destination, error = null)
    }

    override fun delete(name: String) {
        files.removeItemAtPath(pathOf(name), error = null)
    }

    override fun names(): List<String> =
        files.contentsOfDirectoryAtPath(directoryPath, error = null)?.map { it as String }.orEmpty()

    override fun uriOf(name: String): String = NSURL.fileURLWithPath(pathOf(name)).absoluteString ?: "file://${pathOf(name)}"

    /** Names come from [MediaPayloadAssembler]: plain file names, never paths. */
    private fun pathOf(name: String): String {
        require('/' !in name && name != "." && name != "..") { "not a plain file name: $name" }
        files.createDirectoryAtPath(directoryPath, withIntermediateDirectories = true, attributes = null, error = null)
        return "$directoryPath/$name"
    }
}

/**
 * The iOS app's Nearby transport: the shared logic over [newClient], the app's adapter of the
 * Nearby Connections Swift SDK. Received photos go to [receivedMediaDirectory].
 */
fun iosNearbySessionTransport(
    newClient: (NearbyListener) -> NearbyClient,
    receivedMediaDirectory: String,
    diagnostics: DiagnosticLog = DiagnosticLog.NoOp,
    log: (String) -> Unit = {}
): SessionTransport = NearbySessionTransport(
    newClient = newClient,
    assembler = MediaPayloadAssembler(FileManagerMediaFiles(receivedMediaDirectory)),
    scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    diagnostics = diagnostics,
    log = log
)
