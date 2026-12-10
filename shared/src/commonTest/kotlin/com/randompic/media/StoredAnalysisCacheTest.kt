package com.randompic.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Issue #37: the analysis survives a relaunch, and only for the photo's current version. */
class StoredAnalysisCacheTest {

    /** The text a real store would keep in a file, and how often it was written. */
    class MemoryStore(var text: String? = null) : AnalysisStore {
        var writes = 0

        override fun read(): String? = text

        override fun write(text: String) {
            this.text = text
            writes++
        }

        override fun delete() {
            text = null
        }
    }

    private fun photo(id: String, modifiedAtMs: Long = 1_000L) =
        PhotoInfo(id = id, uri = "content://media/$id", takenAtMs = null, modifiedAtMs = modifiedAtMs)

    private val document = PhotoAnalysis(setOf(PhotoCategory.DOCUMENT))
    private val screenAndDocument = PhotoAnalysis(setOf(PhotoCategory.SCREEN, PhotoCategory.DOCUMENT))
    private val nothing = PhotoAnalysis(emptySet())

    @Test
    fun aRelaunchReadsWhatTheLastLaunchSaved() {
        val store = MemoryStore()
        StoredAnalysisCache(store, "v1").apply {
            put(photo("1"), document)
            put(photo("2"), screenAndDocument)
            put(photo("3"), nothing)
            save()
        }

        val relaunched = StoredAnalysisCache(store, "v1")

        assertEquals(3, relaunched.size)
        assertEquals(document, relaunched.get(photo("1")))
        assertEquals(screenAndDocument, relaunched.get(photo("2")))
        assertEquals(nothing, relaunched.get(photo("3")))
    }

    @Test
    fun aModifiedPhotoHasNoAnalysisUntilAnalyzedAgain() {
        val cache = StoredAnalysisCache(MemoryStore(), "v1")
        cache.put(photo("1", modifiedAtMs = 1_000L), document)

        assertNull(cache.get(photo("1", modifiedAtMs = 2_000L)))
    }

    @Test
    fun anotherClassifierVersionStartsFromAnEmptyCache() {
        val store = MemoryStore()
        StoredAnalysisCache(store, "model-a").apply {
            put(photo("1"), document)
            save()
        }

        assertEquals(0, StoredAnalysisCache(store, "model-b").size)
        assertEquals(1, StoredAnalysisCache(store, "model-a").size)
    }

    @Test
    fun unreadableTextCountsAsEmptyAndBrokenLinesAreSkipped() {
        assertEquals(0, StoredAnalysisCache(MemoryStore("not a cache\n1\t2\t"), "v1").size)

        val store = MemoryStore()
        StoredAnalysisCache(store, "v1").apply {
            put(photo("1"), document)
            save()
        }
        store.text += "broken line\n2\tnot-a-date\tdocument\n"

        val cache = StoredAnalysisCache(store, "v1")
        assertEquals(1, cache.size)
        assertEquals(document, cache.get(photo("1")))
    }

    @Test
    fun clearingTheCacheDeletesTheStoredText() {
        val store = MemoryStore()
        val cache = StoredAnalysisCache(store, "v1")
        cache.put(photo("1"), document)
        cache.save()

        cache.clear()

        assertNull(store.text)
        assertNull(cache.get(photo("1")))
        assertEquals(0, StoredAnalysisCache(store, "v1").size)
    }

    @Test
    fun anUnreliableAnalysisIsNeverRemembered() {
        val cache = StoredAnalysisCache(MemoryStore(), "v1")

        cache.put(photo("1"), PhotoAnalysis(emptySet(), reliable = false))

        assertNull(cache.get(photo("1")))
    }

    @Test
    fun saveWritesOnlyWhenSomethingChanged() {
        val store = MemoryStore()
        val cache = StoredAnalysisCache(store, "v1")
        cache.save()
        assertEquals(0, store.writes)

        cache.put(photo("1"), document)
        cache.save()
        cache.save()
        assertEquals(1, store.writes)
    }

    @Test
    fun photosNoLongerInTheGalleryAreForgotten() {
        val store = MemoryStore()
        val cache = StoredAnalysisCache(store, "v1")
        cache.put(photo("1"), document)
        cache.put(photo("2"), document)
        cache.save()

        cache.retainOnly(setOf("2"))
        cache.save()

        val relaunched = StoredAnalysisCache(store, "v1")
        assertNull(relaunched.get(photo("1")))
        assertEquals(document, relaunched.get(photo("2")))
    }

    @Test
    fun anIdThatWouldBreakTheFormatIsNotStored() {
        val store = MemoryStore()
        val cache = StoredAnalysisCache(store, "v1")
        cache.put(photo("bad\tid"), document)
        cache.put(photo("good"), document)
        cache.save()

        val relaunched = StoredAnalysisCache(store, "v1")
        assertEquals(1, relaunched.size)
        assertTrue(store.text!!.lines().none { it.startsWith("bad") })
    }
}
