package com.randompic.android.transport

import com.randompic.transport.nearby.IncomingFile
import java.io.InputStream

/** An [IncomingFile] whose bytes Android reads as a stream, once its transfer has succeeded. */
interface StreamIncomingFile : IncomingFile {
    /** Opens the received bytes, or returns null when no platform accessor works. */
    fun openStream(): InputStream?
}
