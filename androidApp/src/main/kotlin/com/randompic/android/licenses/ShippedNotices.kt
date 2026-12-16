package com.randompic.android.licenses

import android.content.Context
import com.randompic.android.R
import com.randompic.licenses.OpenSourceNotices
import java.io.FileNotFoundException

/**
 * The open source notices that the build wrote for this app (issue #142): the libraries in
 * res/raw/aboutlibraries.json, the license texts and the embedded notices under assets/licenses/.
 */
object ShippedNotices {

    /** Reads both lists: a few megabytes, to read away from the main thread. */
    fun read(context: Context): OpenSourceNotices = OpenSourceNotices.parse(
        libraries = context.resources.openRawResource(R.raw.aboutlibraries).bufferedReader().use { it.readText() },
        notices = context.assets.open("licenses/notices.json").bufferedReader().use { it.readText() },
    )

    /** The text of a license the app carries (LICENSES/ of the repository), or null. */
    fun licenseText(context: Context, id: String): String? = try {
        context.assets.open("licenses/$id.txt").bufferedReader().use { it.readText() }
    } catch (_: FileNotFoundException) {
        null
    }
}
