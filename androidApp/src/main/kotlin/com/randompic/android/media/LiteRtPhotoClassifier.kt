package com.randompic.android.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.randompic.media.ImageNetCategories
import com.randompic.media.PhotoAnalysis
import com.randompic.media.PhotoCategory
import com.randompic.media.PhotoClassifier
import com.randompic.media.PhotoInfo
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/** The open ImageNet model in the app's assets (MobileNet V2, quantized, Apache 2.0; see its NOTICE). */
internal const val MODEL_ASSET = "models/mobilenet_v2_1.0_224_quant.tflite"
internal const val LABELS_ASSET = "models/imagenet_labels.txt"

/** The model's square input side, in pixels. */
private const val INPUT_SIDE = 224

/**
 * Finds documents and screens among the player's photos with an open model run by LiteRT on the
 * phone (decision D1, issue #36). Nothing leaves the phone: LiteRT runs the model from the APK,
 * and the photo is read as a 224-pixel thumbnail, one at a time. ML Kit is not used, since its SDK
 * sends usage statistics to Google (PRIVACY.md allows nothing but the bug report).
 *
 * The model loads on the first photo; a failure there, or on a photo, throws: wrap it in a
 * [com.randompic.media.FailOpenClassifier] so that the photo is kept.
 */
class LiteRtPhotoClassifier(
    context: Context,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default
) : PhotoClassifier {

    private val appContext = context.applicationContext
    private val mutex = Mutex()
    private var model: LoadedModel? = null

    override val categories: Set<PhotoCategory> = ImageNetCategories.categories

    /** The model file and the score it takes: changing either analyzes the gallery again (issue #37). */
    override val version: String = "$MODEL_ASSET@${ImageNetCategories.DEFAULT_MIN_SCORE}"

    override suspend fun classify(photo: PhotoInfo): PhotoAnalysis =
        PhotoAnalysis(ImageNetCategories.categoriesOf(scores(photo)))

    /** The model's score of each ImageNet label for [photo]; the corpus report reads them (issue #79). */
    internal suspend fun scores(photo: PhotoInfo): Map<String, Float> = withContext(dispatcher) {
        mutex.withLock {
            val loaded = model ?: LoadedModel.from(appContext).also { model = it }
            val thumbnail = decodeThumbnail(Uri.parse(photo.uri)) ?: error("cannot decode a photo")
            try {
                loaded.run(thumbnail)
            } finally {
                thumbnail.recycle()
            }
        }
    }

    /** The photo at about the model's size: subsampled while decoding, then scaled to the input. */
    private fun decodeThumbnail(uri: Uri): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        appContext.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight, INPUT_SIDE, INPUT_SIDE)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = appContext.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) } ?: return null
        if (decoded.width == INPUT_SIDE && decoded.height == INPUT_SIDE) return decoded
        return Bitmap.createScaledBitmap(decoded, INPUT_SIDE, INPUT_SIDE, true).also { if (it !== decoded) decoded.recycle() }
    }

    private class LoadedModel(private val interpreter: Interpreter, private val labels: List<String>) {
        private val input = ByteBuffer.allocateDirect(INPUT_SIDE * INPUT_SIDE * 3).order(ByteOrder.nativeOrder())
        private val output = Array(1) { ByteArray(labels.size) }
        private val pixels = IntArray(INPUT_SIDE * INPUT_SIDE)

        fun run(thumbnail: Bitmap): Map<String, Float> {
            thumbnail.getPixels(pixels, 0, INPUT_SIDE, 0, 0, INPUT_SIDE, INPUT_SIDE)
            input.rewind()
            for (pixel in pixels) {
                input.put((pixel shr 16 and 0xFF).toByte())
                input.put((pixel shr 8 and 0xFF).toByte())
                input.put((pixel and 0xFF).toByte())
            }
            input.rewind()
            interpreter.run(input, output)
            val quantization = interpreter.getOutputTensor(0).quantizationParams()
            return ImageNetCategories.scoresFromQuantizedLogits(output[0], quantization.scale, quantization.zeroPoint, labels)
        }

        companion object {
            fun from(context: Context): LoadedModel {
                val labels = context.assets.open(LABELS_ASSET).bufferedReader().use { it.readLines() }.map { it.trim() }
                val buffer = context.assets.openFd(MODEL_ASSET).use { fd ->
                    FileInputStream(fd.fileDescriptor).channel.use { channel ->
                        channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
                    }
                }
                val interpreter = Interpreter(buffer, Interpreter.Options().setNumThreads(1))
                val outputs = interpreter.getOutputTensor(0).shape().last()
                check(outputs == labels.size) { "the model has $outputs outputs for ${labels.size} labels" }
                return LoadedModel(interpreter, labels)
            }
        }
    }
}
