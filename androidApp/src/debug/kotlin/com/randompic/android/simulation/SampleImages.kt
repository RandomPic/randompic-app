package com.randompic.android.simulation

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.core.graphics.createBitmap
import java.io.ByteArrayOutputStream

/** The photos a simulated player offers. */
fun interface SampleImages {
    fun image(playerName: String, playerIndex: Int, photoIndex: Int): ByteArray
}

/** Drawn JPEGs: a colour per player and the player's name, so a tester sees whose photo it is. */
object DrawnSampleImages : SampleImages {
    private const val WIDTH = 960
    private const val HEIGHT = 720

    override fun image(playerName: String, playerIndex: Int, photoIndex: Int): ByteArray {
        val bitmap = createBitmap(WIDTH, HEIGHT)
        val canvas = Canvas(bitmap)
        val hue = (playerIndex * 67f + photoIndex * 17f) % 360f
        canvas.drawColor(Color.HSVToColor(floatArrayOf(hue, 0.55f, 0.85f)))
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 96f
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(playerName, WIDTH / 2f, HEIGHT / 2f, text)
        canvas.drawText("#${photoIndex + 1}", WIDTH / 2f, HEIGHT / 2f + 120f, text)
        return ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
            bitmap.recycle()
            out.toByteArray()
        }
    }
}
