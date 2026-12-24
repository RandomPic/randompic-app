package com.randompic.android.report

import com.randompic.diagnostics.SendResult
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import java.net.InetAddress
import java.net.InetSocketAddress
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/** What leaves the phone for internet (issue #53), against an HTTP server on this machine. */
class RelayReportSinkTest {

    private class Received(val method: String, val path: String, val headers: Map<String, List<String>>, val body: ByteArray)

    private val received = mutableListOf<Received>()
    private var answer = 201
    private var redirectTo: String? = null
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        createContext("/") { exchange ->
            received += Received(exchange.requestMethod, exchange.requestURI.path, exchange.requestHeaders.toMap(), exchange.requestBody.readBytes())
            redirectTo?.let { exchange.responseHeaders.add("Location", it) }
            exchange.sendResponseHeaders(answer, -1)
            exchange.close()
        }
        start()
    }
    private val url = "http://127.0.0.1:${server.address.port}/report"
    private val payload = "{\n  \"userDescription\": \"la photo de l’été n’est jamais arrivée\"\n}"

    @After
    fun tearDown() = server.stop(0)

    private fun send() = runBlocking { RelayReportSink(url, key = "k3y").send(payload) }

    @Test
    fun theTextGoesAsItIsWithTheAppsKey() {
        assertEquals(SendResult.Sent, send())

        val request = received.single()
        assertEquals("POST", request.method)
        assertEquals("/report", request.path)
        assertContentEquals(payload.encodeToByteArray(), request.body)
        assertEquals("k3y", request.header("X-RandomPic-Key"))
        assertEquals("application/json; charset=utf-8", request.header("Content-Type"))
    }

    @Test
    fun theRequestSaysNothingMoreOfThePhone() {
        send()
        // Android's own User-Agent names the model and the build of the phone.
        assertEquals("RandomPic", received.single().header("User-Agent"))
    }

    @Test
    fun aBusyRelayIsTriedAgainAndARefusalIsNot() {
        answer = 429
        assertEquals(SendResult.Retryable, send())
        answer = 503
        assertEquals(SendResult.Retryable, send())
        answer = 400
        assertEquals(SendResult.Rejected(400), send())
        // A wrong key: the relay does not say how to authenticate, which some HTTP clients trip on.
        answer = 401
        assertEquals(SendResult.Rejected(401), send())
    }

    @Test
    fun aRedirectIsNotFollowedWithTheReport() {
        answer = 307
        redirectTo = "http://127.0.0.1:${server.address.port}/elsewhere"

        assertEquals(SendResult.Retryable, send())
        assertEquals(listOf("/report"), received.map { it.path })
    }

    @Test
    fun withoutANetworkTheReportIsTriedAgain() {
        server.stop(0)
        assertEquals(SendResult.Retryable, send())
    }

    private fun Received.header(name: String): String? = headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.single()
}
