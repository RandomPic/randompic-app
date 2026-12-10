package com.randompic.android.media

import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.randompic.media.PhotoInfo
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Runs the phone's model on every photo of the test corpus (issue #79), the way the import does,
 * and writes a report: labels and scores per photo, precision and recall per category over a
 * range of thresholds, time per photo, failures. The report goes to logcat, tagged [TAG], which
 * the test run keeps; the Gradle task `printClassifierReport` writes it to
 * build/reports/classifier/ and prints it in the build log.
 *
 * A native crash of the model (audit B1) kills the test process: the run then fails, which is
 * the answer to "does it crash on this device?". The figures are a report, not a verdict: the
 * test only fails when a photo the phone can decode cannot be classified.
 */
@RunWith(AndroidJUnit4::class)
class ClassifierCorpusReportTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext
    private val corpus = instrumentation.context.assets

    @Test
    fun theCorpusIsClassifiedAndReported() = runBlocking {
        val classifier = LiteRtPhotoClassifier(app)
        val photos = JSONObject(corpus.open("photos/expected.json").bufferedReader().use { it.readText() }).getJSONArray("photos")
        val folder = File(app.cacheDir, "corpus").apply { mkdirs() }

        val results = (0 until photos.length()).map { index ->
            val entry = photos.getJSONObject(index)
            val name = entry.getString("file")
            val file = File(folder, name)
            corpus.open("photos/$name").use { input -> file.outputStream().use { input.copyTo(it) } }
            val photo = PhotoInfo(name, Uri.fromFile(file).toString(), takenAtMs = null, modifiedAtMs = 0)
            val started = SystemClock.elapsedRealtime()
            try {
                val scores = classifier.scores(photo)
                CorpusResult(name, entry.getString("category"), scores, SystemClock.elapsedRealtime() - started)
            } catch (failure: Exception) {
                CorpusResult(name, entry.getString("category"), emptyMap(), durationMs = null, failure = failure.javaClass.simpleName)
            } finally {
                file.delete()
            }
        }

        val device = "${Build.MANUFACTURER} ${Build.MODEL}, API ${Build.VERSION.SDK_INT}, ${Build.SUPPORTED_ABIS.firstOrNull()}"
        // One logcat line holds about 4 KB: the Markdown goes line by line, the JSON in pieces.
        ClassifierReport.markdown(results, device).lines().forEach { Log.i(TAG, "md $it") }
        // Cut after commas, so that no piece ends with a space that logcat could drop.
        ClassifierReport.json(results, device).split(Regex("(?<=,)"))
            .fold(mutableListOf("")) { pieces, part -> pieces.apply { if (last().length + part.length > 3_000) add(part) else set(lastIndex, last() + part) } }
            .forEach { Log.i(TAG, "json $it") }

        assertEquals(photos.length(), results.size)
        // HEIC decodes from Android 9 (API 28) on; an older phone keeps those photos unsorted.
        val unexpected = results.filter { it.failure != null && !(it.file.endsWith(".heic") && Build.VERSION.SDK_INT < 28) }
        assertTrue("not classified: ${unexpected.map { "${it.file} (${it.failure})" }}", unexpected.isEmpty())
    }

    private companion object {
        const val TAG = "ClassifierReport"
    }
}
