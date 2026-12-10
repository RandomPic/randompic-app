package com.randompic.android.transport

import android.graphics.BitmapFactory
import java.io.File

/**
 * True when [file] decodes as an image the platform can show (issue #22). Only the header is
 * read (`inJustDecodeBounds`), so a large photo costs no bitmap memory.
 */
internal fun isDecodableImage(file: File): Boolean {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, options)
    return options.outWidth > 0 && options.outHeight > 0
}
