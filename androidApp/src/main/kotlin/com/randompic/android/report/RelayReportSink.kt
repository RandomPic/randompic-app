package com.randompic.android.report

import com.randompic.diagnostics.APP_KEY_HEADER
import com.randompic.diagnostics.ReportSink
import com.randompic.diagnostics.SendResult
import com.randompic.diagnostics.sendResultOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Sends a bug report to the relay (decision D4): the only data of the app that goes on internet,
 * and only the text the player read and agreed to send. The request adds the app's [key] and
 * nothing about the phone.
 */
class RelayReportSink(private val url: String, private val key: String) : ReportSink {

    override suspend fun send(payload: String): SendResult = withContext(Dispatchers.IO) {
        try {
            sendResultOf(post(payload.encodeToByteArray()))
        } catch (_: IOException) {
            SendResult.Retryable
        }
    }

    private fun post(body: ByteArray): Int {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            // The report goes to the relay or nowhere: never where a Wi-Fi sign-in page points.
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.doOutput = true
            // Android's own User-Agent names the phone's model and build.
            connection.setRequestProperty("User-Agent", "RandomPic")
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty(APP_KEY_HEADER, key)
            connection.outputStream.use { it.write(body) }
            return connection.responseCode
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 10_000
        const val READ_TIMEOUT_MS = 15_000
    }
}
