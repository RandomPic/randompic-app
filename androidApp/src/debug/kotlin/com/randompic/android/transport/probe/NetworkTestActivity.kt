package com.randompic.android.transport.probe

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.randompic.android.transport.lanSessionTransport
import com.randompic.android.transport.nearbySessionTransport
import com.randompic.android.ui.rememberNearbyPermissionGate
import com.randompic.android.ui.theme.RandomPicTheme
import com.randompic.transport.SessionTransport
import com.randompic.transport.probe.NetworkProbe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.random.Random

/** Debug builds only (issue #156): hosts [NetworkTestScreen]. Opened from the start screen. */
class NetworkTestActivity : ComponentActivity() {

    private val viewModel by lazy { ViewModelProvider(this)[NetworkTestViewModel::class.java] }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            // Nearby needs its permissions; the local Wi-Fi transport does not.
            val nearbyGate = rememberNearbyPermissionGate(onDenied = {
                Toast.makeText(this, "Nearby needs these permissions", Toast.LENGTH_LONG).show()
            })
            val transport by viewModel.transport.collectAsState()
            val name by viewModel.name.collectAsState()
            val photoBytes by viewModel.photoBytes.collectAsState()
            val probe by viewModel.probe.collectAsState()
            val state by probe.state.collectAsState()
            RandomPicTheme {
                NetworkTestScreen(
                    transport = transport,
                    name = name,
                    state = state,
                    photoBytes = photoBytes,
                    onTransportChange = viewModel::selectTransport,
                    onNameChange = { viewModel.name.value = it },
                    onHost = { withPermissions(transport, nearbyGate) { probe.host(name) } },
                    onJoin = { withPermissions(transport, nearbyGate) { probe.join(name) } },
                    onConnect = probe::connect,
                    onSendPhoto = viewModel::sendPhoto,
                    onStop = probe::stop
                )
            }
        }
    }
}

private fun withPermissions(transport: ProbeTransport, nearbyGate: (() -> Unit) -> Unit, action: () -> Unit) =
    if (transport == ProbeTransport.NEARBY) nearbyGate(action) else action()

/** Keeps the transport and the probe across rotations; releases them when the screen is closed. */
class NetworkTestViewModel(application: Application) : AndroidViewModel(application) {

    val transport = MutableStateFlow(ProbeTransport.LAN)
    val name = MutableStateFlow(Build.MODEL.orEmpty())
    val photoBytes = MutableStateFlow<Long?>(null)

    /** Received photos are copied to disk: the transport works off the main thread. */
    private var transportScope = newTransportScope()
    private var current: SessionTransport = newTransport(transport.value)
    val probe = MutableStateFlow(newProbe())

    private val photo = File(application.cacheDir, "probe/test-photo.png")

    init {
        viewModelScope.launch {
            photoBytes.value = withContext(Dispatchers.Default) { writeTestPhoto(photo) }
        }
    }

    fun selectTransport(choice: ProbeTransport) {
        if (choice == transport.value) return
        release()
        transport.value = choice
        transportScope = newTransportScope()
        current = newTransport(choice)
        probe.value = newProbe()
    }

    fun sendPhoto() {
        val bytes = photoBytes.value ?: return
        probe.value.sendTestPhoto(Uri.fromFile(photo).toString(), bytes)
    }

    override fun onCleared() = release()

    private fun release() {
        probe.value.stop()
        transportScope.cancel()
    }

    private fun newTransportScope() = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun newTransport(choice: ProbeTransport): SessionTransport = when (choice) {
        ProbeTransport.NEARBY -> nearbySessionTransport(getApplication(), transportScope)
        ProbeTransport.LAN -> lanSessionTransport(getApplication(), transportScope)
    }

    private fun newProbe() = NetworkProbe(current, viewModelScope, System::currentTimeMillis)
}

/**
 * Writes a PNG of noise, which does not compress, about [NetworkProbe.TEST_PHOTO_BYTES] long,
 * and returns its size. Generated here: no photo of the tester ever leaves the phone.
 */
internal fun writeTestPhoto(file: File): Long {
    // 3 bytes of noise per pixel, after PNG drops the opaque alpha channel.
    val side = kotlin.math.sqrt(NetworkProbe.TEST_PHOTO_BYTES / 3.0).toInt()
    val noise = Random(156)
    val pixels = IntArray(side * side) { 0xFF000000.toInt() or noise.nextInt(0x1000000) }
    val bitmap = Bitmap.createBitmap(pixels, side, side, Bitmap.Config.ARGB_8888)
    file.parentFile?.mkdirs()
    file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    bitmap.recycle()
    return file.length()
}
