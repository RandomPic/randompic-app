package com.randompic.licenses

import kotlin.test.Test
import kotlin.test.assertEquals

class OpenSourceNoticesTest {
    private val libraries = """
        {
          "libraries": [
            {"uniqueId": "com.google.android.gms:play-services-nearby", "artifactVersion": "19.5.1",
             "name": "play-services-nearby", "licenses": ["ASDKL"]},
            {"uniqueId": "androidx.activity:activity", "artifactVersion": "1.13.0", "name": "Activity",
             "website": "https://developer.android.com", "organization": {"name": "The Android Open Source Project"},
             "licenses": ["Apache-2.0"], "funding": []},
            {"uniqueId": "org.example:unnamed", "name": "", "licenses": ["Unknown-1.0"]}
          ],
          "licenses": {
            "Apache-2.0": {"name": "The Apache License, Version 2.0", "url": "http://www.apache.org/licenses/LICENSE-2.0.txt", "spdxId": "Apache-2.0"},
            "ASDKL": {"name": "Android Software Development Kit License", "url": "https://developer.android.com/studio/terms.html"}
          }
        }
    """.trimIndent()

    private val notices = """
        {
          "notices": [
            {"name": "kotlin", "libraries": ["com.google.android.gms:play-services-nearby"], "text": 1},
            {"name": "Dagger", "libraries": ["com.google.android.gms:play-services-nearby"], "text": 0},
            {"name": "Guava JDK7", "libraries": ["com.google.android.gms:play-services-base", "com.google.android.gms:play-services-nearby"], "text": 0}
          ],
          "texts": ["Apache License text", "BSD text"]
        }
    """.trimIndent()

    @Test
    fun everyLibraryComesWithItsLicensesSortedByName() {
        val read = OpenSourceNotices.parse(libraries, notices)

        assertEquals(listOf("Activity", "org.example:unnamed", "play-services-nearby"), read.libraries.map { it.name })
        val activity = read.libraries.first()
        assertEquals(
            ShippedLibrary(
                id = "androidx.activity:activity",
                name = "Activity",
                version = "1.13.0",
                author = "The Android Open Source Project",
                website = "https://developer.android.com",
                licenses = listOf(License("Apache-2.0", "The Apache License, Version 2.0", "http://www.apache.org/licenses/LICENSE-2.0.txt")),
            ),
            activity,
        )
        assertEquals(
            listOf(License("ASDKL", "Android Software Development Kit License", "https://developer.android.com/studio/terms.html")),
            read.libraries.last().licenses,
        )
    }

    @Test
    fun aLicenseMissingFromTheListKeepsItsIdentifier() {
        val unnamed = OpenSourceNotices.parse(libraries, notices).libraries.single { it.id == "org.example:unnamed" }

        assertEquals(listOf(License("Unknown-1.0", "Unknown-1.0", null)), unnamed.licenses)
        assertEquals(null, unnamed.version)
    }

    @Test
    fun eachEmbeddedNoticeGetsItsTextSortedByName() {
        val embedded = OpenSourceNotices.parse(libraries, notices).embedded

        assertEquals(listOf("Dagger", "Guava JDK7", "kotlin"), embedded.map { it.name })
        assertEquals(listOf("Apache License text", "Apache License text", "BSD text"), embedded.map { it.text })
        assertEquals(
            listOf("com.google.android.gms:play-services-base", "com.google.android.gms:play-services-nearby"),
            embedded[1].libraries,
        )
    }
}
