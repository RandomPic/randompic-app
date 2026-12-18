package com.randompic.licenses

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * What the app owes to the open source code it ships, for the licenses screen of both apps
 * (issue #142): each library with its licenses, and the notices that some libraries carry for the
 * code they embed. Both lists are written at build time from what the app ships; the screen only
 * reads them.
 */
data class OpenSourceNotices(
    /** Every library, by name. */
    val libraries: List<ShippedLibrary>,
    /** The notices that libraries carry for the code they embed, by name. */
    val embedded: List<EmbeddedNotice>,
) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /**
         * Reads the list of libraries written by the AboutLibraries plugin (`aboutlibraries.json`) and
         * the embedded notices (`notices.json`, written by the app's build). A library whose license is
         * missing from the list keeps its identifier as the license name. Throws on data it cannot
         * read; Swift sees it as an error to catch, instead of a crash.
         */
        @Throws(Exception::class)
        fun parse(libraries: String, notices: String): OpenSourceNotices {
            val list = json.decodeFromString<LibraryList>(libraries)
            val embedded = json.decodeFromString<NoticeList>(notices)
            return OpenSourceNotices(
                libraries = list.libraries.map { library ->
                    ShippedLibrary(
                        id = library.uniqueId,
                        name = library.name?.takeIf { it.isNotBlank() } ?: library.uniqueId,
                        version = library.artifactVersion,
                        author = library.organization?.name,
                        website = library.website,
                        licenses = library.licenses.map { id ->
                            list.licenses[id]?.let { License(id, it.name ?: id, it.url) } ?: License(id, id, null)
                        },
                    )
                }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }),
                embedded = embedded.notices.map { notice ->
                    EmbeddedNotice(notice.name, notice.libraries, embedded.texts[notice.text])
                }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }),
            )
        }
    }
}

/** A library the app ships, as its Maven POM describes it, or as the app's build declares it. */
data class ShippedLibrary(
    /** `group:artifact`. */
    val id: String,
    val name: String,
    val version: String?,
    val author: String?,
    val website: String?,
    val licenses: List<License>,
)

/** A license, by its SPDX identifier when it has one (`Apache-2.0`), and where to read it. */
data class License(val id: String, val name: String, val url: String?)

/** A notice that libraries carry for code they embed, such as the Play services for Guava. */
data class EmbeddedNotice(
    val name: String,
    /** `group:artifact` of each library that carries it. */
    val libraries: List<String>,
    val text: String,
)

@Serializable
private class LibraryList(
    val libraries: List<LibraryEntry> = emptyList(),
    val licenses: Map<String, LicenseEntry> = emptyMap(),
)

@Serializable
private class LibraryEntry(
    val uniqueId: String,
    val name: String? = null,
    val artifactVersion: String? = null,
    val website: String? = null,
    val organization: Organization? = null,
    val licenses: List<String> = emptyList(),
)

@Serializable
private class Organization(val name: String? = null)

@Serializable
private class LicenseEntry(val name: String? = null, val url: String? = null)

@Serializable
private class NoticeList(
    val notices: List<NoticeEntry> = emptyList(),
    val texts: List<String> = emptyList(),
)

@Serializable
private class NoticeEntry(val name: String, val libraries: List<String> = emptyList(), val text: Int)
