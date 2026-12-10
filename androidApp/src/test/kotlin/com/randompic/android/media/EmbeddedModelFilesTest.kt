package com.randompic.android.media

import com.randompic.media.ImageNetCategories
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The embedded model's files (issue #36), as the app ships them: the ones NOTICE.md describes. */
class EmbeddedModelFilesTest {

    private val assets = File("src/main/assets")
    private val labels = File(assets, LABELS_ASSET).readLines().map { it.trim() }

    @Test
    fun theLabelsMatchTheModelsOutputs() {
        assertEquals(1_001, labels.size, "1,000 ImageNet classes and background")
        assertEquals("background", labels.first())
    }

    @Test
    fun everyLabelMappedToACategoryIsOneOfTheModels() {
        val missing = ImageNetCategories.byLabel.keys - labels.toSet()
        assertTrue(missing.isEmpty(), "labels the model does not have: $missing")
    }

    @Test
    fun theFilesAreTheOnesTheNoticeNames() {
        val notice = File(assets, "models/NOTICE.md").readText()
        for (asset in listOf(MODEL_ASSET, LABELS_ASSET)) {
            val digest = MessageDigest.getInstance("SHA-256").digest(File(assets, asset).readBytes()).joinToString("") { "%02x".format(it) }
            assertTrue(digest in notice, "$asset has SHA-256 $digest, not the one in NOTICE.md")
        }
    }
}
