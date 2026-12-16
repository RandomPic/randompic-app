package com.randompic.android.licenses

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.randompic.android.R
import com.randompic.licenses.OpenSourceNotices
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertTrue

/**
 * The open source notices as the app ships them (issue #142): written by the build from the
 * libraries of this variant, so a library added later is checked here too. Each library has a
 * license that the licenses screen can show, as a text in the app or, for the Play services under
 * Google's terms, as a link.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class ShippedLicensesTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val notices = OpenSourceNotices.parse(
        context.resources.openRawResource(R.raw.aboutlibraries).bufferedReader().use { it.readText() },
        context.assets.open("licenses/notices.json").bufferedReader().use { it.readText() },
    )

    @Test
    fun everyLibraryHasALicenseTheScreenCanShow() {
        val texts = context.assets.list("licenses")!!.filter { it.endsWith(".txt") }.map { it.removeSuffix(".txt") }.toSet()
        assertTrue(notices.libraries.size > 50, "the libraries of the app: ${notices.libraries.size}")
        for (library in notices.libraries) {
            assertTrue(library.licenses.isNotEmpty(), "${library.id} has no license")
            for (license in library.licenses) {
                val shown = license.id in texts || (license.id in LINKED && license.url != null)
                assertTrue(shown, "${library.id}: no text in LICENSES/ for ${license.id}")
            }
        }
    }

    @Test
    fun theModelAndTheLibrariesOfTheGameAreListed() {
        val ids = notices.libraries.map { it.id }
        for (id in listOf(
            "org.tensorflow:mobilenet_v2_1.0_224_quant",
            "com.google.android.gms:play-services-nearby",
            "com.google.ai.edge.litert:litert",
            "org.jetbrains.kotlin:kotlin-stdlib",
            "org.jetbrains.kotlinx:kotlinx-serialization-json",
        )) {
            assertTrue(id in ids, "$id is not listed")
        }
    }

    @Test
    fun theCodeThatLibrariesEmbedHasItsNotices() {
        val from = notices.embedded.flatMap { it.libraries }.toSet()
        assertTrue("com.google.android.gms:play-services-nearby" in from, "the notices inside the Play services")
        assertTrue("com.google.ai.edge.litert:litert" in from, "the notice of LiteRT's native code")
        assertTrue(notices.embedded.all { it.text.isNotBlank() })
    }

    private companion object {
        /** Licenses the screen links to rather than shows: Google's terms for the Play services. */
        val LINKED = setOf("ASDKL")
    }
}
