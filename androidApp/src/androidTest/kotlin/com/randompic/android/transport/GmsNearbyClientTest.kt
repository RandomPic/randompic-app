package com.randompic.android.transport

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.randompic.transport.TransportEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import kotlin.test.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileInputStream

/**
 * What can be checked on one device, ported from the prototype's `NearbySessionTransportTest`:
 * reading a photo to send it, the manifest's permissions, and Nearby accepting our advertising and
 * discovery parameters. A real connection needs two phones (issue #80 tries two emulators).
 *
 * Nearby calls are skipped without Google Play services. Radio errors are tolerated, since an
 * emulator has no real Bluetooth; a MISSING_PERMISSION is always our bug.
 */
@RunWith(AndroidJUnit4::class)
class GmsNearbyClientTest {

    @get:Rule
    val permissions: GrantPermissionRule =
        GrantPermissionRule.grant(*NearbyPermissions.runtimePermissions().toTypedArray())

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app: Context get() = instrumentation.targetContext

    /** The test APK, which declares the FileProvider. */
    private val testApk: Context get() = instrumentation.context

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val transport by lazy { nearbySessionTransport(app, scope) }

    private val playServicesAvailable: Boolean
        get() = GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(app) == ConnectionResult.SUCCESS

    @After
    fun tearDown() {
        runCatching { transport.disconnect() }
        scope.cancel()
    }

    private fun clientFor(context: Context) = GmsNearbyClient(context, NoOpListener)

    private fun ParcelFileDescriptor.readAll(): ByteArray = use { FileInputStream(it.fileDescriptor).use { s -> s.readBytes() } }

    @Test
    fun theRuntimePermissionsAreDeclaredAndGranted() {
        assertTrue(NearbyPermissions.allGranted(app))
    }

    @Test
    fun aFileUriIsReadable() {
        val photo = File(app.cacheDir, "outgoing.jpg").apply { writeBytes(ByteArray(4096) { (it % 97).toByte() }) }
        try {
            val descriptor = clientFor(app).openForRead(Uri.fromFile(photo).toString())
            assertArrayEquals(photo.readBytes(), assertNotNull(descriptor).readAll())
        } finally {
            photo.delete()
        }
    }

    @Test
    fun aBarePathIsReadable() {
        // Uri.parse gives a bare path no scheme; such paths must work for relayed photos.
        val photo = File(app.cacheDir, "bare-path.jpg").apply { writeBytes(ByteArray(512) { 7 }) }
        try {
            assertNotNull(clientFor(app).openForRead(photo.absolutePath)).close()
        } finally {
            photo.delete()
        }
    }

    @Test
    fun aContentUriIsReadable() {
        // The photo picker hands out content:// URIs: the normal way a photo is sent.
        val photo = File(testApk.cacheDir, "shared/content.jpg").apply {
            parentFile?.mkdirs()
            writeBytes(ByteArray(2048) { (it % 13).toByte() })
        }
        try {
            val uri = FileProvider.getUriForFile(testApk, "${testApk.packageName}.fileprovider", photo)
            val descriptor = clientFor(testApk).openForRead(uri.toString())
            assertArrayEquals(photo.readBytes(), assertNotNull(descriptor).readAll())
        } finally {
            photo.delete()
        }
    }

    @Test
    fun aMissingPhotoGivesNullInsteadOfThrowing() {
        assertNull(clientFor(app).openForRead(Uri.fromFile(File(app.cacheDir, "gone.jpg")).toString()))
    }

    @Test
    fun anUnreadablePhotoIsAFailureNotACrash() = runBlocking {
        val seen = collectEvents(windowMs = 1_000) {
            transport.sendMedia(listOf("nobody"), "m1", "file:///definitely/not/here.jpg")
        }
        assertTrue("got $seen", seen.single() is TransportEvent.Failure)
    }

    @Test
    fun nearbyAcceptsOurAdvertisingAndDiscovery() = runBlocking {
        assumeTrue("Requires Google Play services", playServicesAvailable)

        // Both at once, as a guest's discovery must find a host on the same service id.
        val failures = collectEvents(windowMs = 8_000) {
            transport.startAdvertising("InstrumentationHost")
            transport.startDiscovery()
        }.filterIsInstance<TransportEvent.Failure>()

        val missingPermissions = failures.filter { "MISSING_PERMISSION" in it.detail }
        assertEquals("Nearby reported missing permissions: $missingPermissions", emptyList<TransportEvent.Failure>(), missingPermissions)
    }

    private suspend fun collectEvents(windowMs: Long, action: () -> Unit): List<TransportEvent> {
        val seen = mutableListOf<TransportEvent>()
        val job = scope.launch { transport.events.collect { synchronized(seen) { seen += it } } }
        action()
        delay(windowMs)
        job.cancel()
        return synchronized(seen) { seen.toList() }
    }

    private object NoOpListener : NearbyListener {
        override fun onEndpointFound(endpointId: String, endpointName: String) = Unit
        override fun onEndpointLost(endpointId: String) = Unit
        override fun onConnectionInitiated(endpointId: String, endpointName: String, authenticationDigits: String) = Unit
        override fun onConnectionResult(endpointId: String, outcome: ConnectionOutcome) = Unit
        override fun onDisconnected(endpointId: String) = Unit
        override fun onBytesReceived(endpointId: String, bytes: ByteArray) = Unit
        override fun onFileReceived(endpointId: String, payloadId: Long, file: IncomingFile) = Unit
        override fun onTransferUpdate(endpointId: String, payloadId: Long, status: TransferStatus, totalBytes: Long) = Unit
    }
}
