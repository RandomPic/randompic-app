package com.randompic.android.transport.probe

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.randompic.android.screenshots.SCREENSHOT_QUALIFIERS
import com.randompic.android.screenshots.SCREENSHOT_SDK
import com.randompic.android.screenshots.referencePath
import com.randompic.android.screenshots.reportingScreenshotFailure
import com.randompic.android.ui.theme.RandomPicTheme
import com.randompic.transport.DiscoveredEndpoint
import com.randompic.transport.probe.NetworkProbe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The network test screen of the debug builds (issue #156), against its reference images. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [SCREENSHOT_SDK], qualifiers = SCREENSHOT_QUALIFIERS)
class NetworkTestScreenScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    private fun capture(name: String, state: NetworkProbe.State, photoBytes: Long? = 2_999_872) {
        val content: @Composable () -> Unit = {
            NetworkTestScreen(ProbeTransport.LAN, "Pixel 9", state, photoBytes, {}, {}, {}, {}, {}, {}, {})
        }
        compose.setContent { RandomPicTheme(content) }
        compose.waitForIdle()
        reportingScreenshotFailure(name) { compose.onRoot().captureRoboImage(referencePath(name)) }
    }

    @Test
    fun idle() = capture("network_test_idle", NetworkProbe.State())

    @Test
    fun joining() = capture(
        "network_test_joining",
        NetworkProbe.State(
            role = NetworkProbe.Role.GUEST,
            found = listOf(DiscoveredEndpoint("nsd:iPhone", "iPhone d'Antoine")),
            log = listOf("looking for hosts")
        )
    )

    @Test
    fun connectedWithResults() = capture(
        "network_test_results",
        NetworkProbe.State(
            role = NetworkProbe.Role.HOST,
            peer = NetworkProbe.Peer("tcp-1", "iPhone", "4821", connectedAfterMs = 412),
            sent = listOf(
                NetworkProbe.Transfer("probe-1", 2_999_872, startedAt = 0, elapsedMs = 1_530),
                NetworkProbe.Transfer("probe-2", 2_999_872, startedAt = 2_000)
            ),
            receivedPhotos = 1,
            log = listOf("hosting as Pixel 9", "code 4821 with iPhone", "connected after 412 ms", "sending probe-1 (2999 kB)")
        )
    )
}
