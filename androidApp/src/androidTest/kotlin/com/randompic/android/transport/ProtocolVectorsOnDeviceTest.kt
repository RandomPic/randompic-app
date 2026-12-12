package com.randompic.android.transport

import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.randompic.protocol.ProtocolCodec
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Replays `protocol/vectors/` on the device (issues #12 and #82): every vector decodes and
 * re-encodes byte for byte, and every rejected vector is refused. `shared/` checks the decoded
 * messages themselves on the JVM; here the point is ART and, with `-PandroidTestBuildType=minified`,
 * the code R8 left: a renamed field or a removed serializer changes the bytes or fails to decode.
 */
@RunWith(AndroidJUnit4::class)
class ProtocolVectorsOnDeviceTest {

    private val assets = InstrumentationRegistry.getInstrumentation().context.assets

    private fun vectors(dir: String): Map<String, ByteArray> =
        assets.list(dir).orEmpty().filter { it.endsWith(".json") }.associateWith { name ->
            val json = JSONObject(assets.open("$dir/$name").bufferedReader().use { it.readText() })
            Base64.decode(json.getString("wireBase64"), Base64.DEFAULT)
        }

    @Test
    fun everyVectorDecodesAndReencodesByteForByte() {
        val vectors = vectors("vectors")
        assertTrue("no vector found", vectors.isNotEmpty())
        for ((name, wire) in vectors) {
            val message = ProtocolCodec.decode(wire)
            assertNotNull("$name does not decode", message)
            assertArrayEquals("$name does not re-encode identically", wire, ProtocolCodec.encode(message!!))
        }
    }

    @Test
    fun everyRejectedVectorIsRefused() {
        val rejected = vectors("vectors/rejected")
        assertTrue("no rejected vector found", rejected.isNotEmpty())
        for ((name, wire) in rejected) {
            assertNull("$name should be refused", ProtocolCodec.decode(wire))
        }
    }
}
