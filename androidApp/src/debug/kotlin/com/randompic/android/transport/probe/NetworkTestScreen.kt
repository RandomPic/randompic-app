package com.randompic.android.transport.probe

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.randompic.transport.probe.NetworkProbe

/** The two transports of decision D2 that the test compares. */
enum class ProbeTransport(val label: String) { NEARBY("Nearby"), LAN("Local Wi-Fi") }

/**
 * Debug builds only (issue #156): the network test of checkpoint 2. Pick a transport, host or
 * join, compare the codes, then time the test photo in each direction. English only, like the
 * other debug screens.
 */
@Composable
fun NetworkTestScreen(
    transport: ProbeTransport,
    name: String,
    state: NetworkProbe.State,
    photoBytes: Long?,
    onTransportChange: (ProbeTransport) -> Unit,
    onNameChange: (String) -> Unit,
    onHost: () -> Unit,
    onJoin: () -> Unit,
    onConnect: (endpointId: String) -> Unit,
    onSendPhoto: () -> Unit,
    onStop: () -> Unit
) {
    val idle = state.role == null
    Surface(Modifier.fillMaxSize()) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.safeDrawingPadding().padding(16.dp).verticalScroll(rememberScrollState())
        ) {
            Text("Network test (debug build)", style = MaterialTheme.typography.titleLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ProbeTransport.entries.forEach { option ->
                    FilterChip(
                        selected = option == transport,
                        onClick = { onTransportChange(option) },
                        enabled = idle,
                        label = { Text(option.label) },
                        modifier = Modifier.testTag("probe_transport_${option.name}")
                    )
                }
            }
            OutlinedTextField(
                value = name,
                onValueChange = onNameChange,
                enabled = idle,
                singleLine = true,
                label = { Text("Name") },
                modifier = Modifier.fillMaxWidth()
            )
            if (idle) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onHost, enabled = name.isNotBlank(), modifier = Modifier.testTag("probe_host")) { Text("Host") }
                    Button(onClick = onJoin, enabled = name.isNotBlank(), modifier = Modifier.testTag("probe_join")) { Text("Join") }
                }
            } else {
                Text(statusLine(state))
                OutlinedButton(onClick = onStop, modifier = Modifier.testTag("probe_stop")) { Text("Stop") }
            }

            if (state.role == NetworkProbe.Role.GUEST && state.peer == null) {
                Text("Phones found (tap to connect)", fontWeight = FontWeight.Bold)
                if (state.found.isEmpty()) Text("None yet")
                state.found.forEach { endpoint ->
                    Text(
                        endpoint.endpointName,
                        modifier = Modifier.fillMaxWidth().clickable { onConnect(endpoint.endpointId) }.padding(vertical = 8.dp)
                    )
                }
            }

            state.peer?.let { peer ->
                Text("Peer: ${peer.name}", fontWeight = FontWeight.Bold)
                Text("Code: ${peer.code}", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.testTag("probe_code"))
                Text(peer.connectedAfterMs?.let { "Connected in $it ms" } ?: "Connecting…")
                if (peer.connectedAfterMs != null) {
                    Button(onClick = onSendPhoto, enabled = photoBytes != null, modifier = Modifier.testTag("probe_send")) {
                        Text(photoBytes?.let { "Send the test photo (${it / 1000} kB)" } ?: "Preparing the test photo…")
                    }
                }
            }

            if (state.sent.isNotEmpty() || state.receivedPhotos > 0) {
                Text("Results", fontWeight = FontWeight.Bold)
                state.sent.forEach { transfer ->
                    Text(
                        transfer.elapsedMs?.let { "${transfer.mediaId}: $it ms, ${transfer.bytesPerSecond!! / 1000} kB/s" }
                            ?: "${transfer.mediaId}: sending…"
                    )
                }
                Text("Photos received: ${state.receivedPhotos}")
            }

            if (state.log.isNotEmpty()) {
                Text("Log", fontWeight = FontWeight.Bold)
                state.log.takeLast(12).forEach {
                    Text(it, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

/** What the phone is doing: hosting or joining, and whether a peer is connected yet. */
internal fun statusLine(state: NetworkProbe.State): String {
    val role = if (state.role == NetworkProbe.Role.HOST) "Hosting" else "Joining"
    return when {
        state.peer != null -> "$role: connected"
        state.role == NetworkProbe.Role.HOST -> "$role: waiting for a guest"
        else -> "$role: looking for hosts"
    }
}
