package com.randompic.android.screenshots

/**
 * The fixed device every screenshot test renders on (issue #75), so that two runs, here or on the
 * CI, draw the same pixels: a 360 x 720 dp phone at mdpi (small PNGs), in English, in the app's
 * single dark look, with the system in light mode so that nothing follows the host's setting.
 *
 * Use it as `@Config(sdk = [SCREENSHOT_SDK], qualifiers = SCREENSHOT_QUALIFIERS)` together with
 * `@GraphicsMode(GraphicsMode.Mode.NATIVE)`, which makes Robolectric draw with the real Android
 * graphics stack instead of skipping the drawing.
 */
const val SCREENSHOT_QUALIFIERS = "en-rUS-w360dp-h720dp-notnight-mdpi"

/** The same device with the phone in French (issue #52). */
const val SCREENSHOT_QUALIFIERS_FR = "fr-rFR-w360dp-h720dp-notnight-mdpi"

/** The largest font size the screens are checked at (issue #52): 200 %, Android's own maximum. */
const val LARGE_FONT_SCALE = 2f

/** The Android version the screenshots are drawn with: the app's targetSdk. */
const val SCREENSHOT_SDK = 36

/** Where the tests read and write the reference of the screenshot [name]. */
fun referencePath(name: String) = "src/test/screenshots/$name.png"

/**
 * Runs the capture [block] of the screenshot [name]. When it fails, the failure message carries
 * Roborazzi's compare image (reference | difference | new capture) as base64 PNG between
 * `BEGIN-SCREENSHOT` and `END-SCREENSHOT`, then the new capture alone between
 * `BEGIN-SCREENSHOT-ACTUAL` and `END-SCREENSHOT-ACTUAL`: agent sessions cannot download the CI's
 * test reports, but they can read its log, decode the images from it, and, after an intended
 * change, take the new capture as the reference.
 */
fun reportingScreenshotFailure(name: String, block: () -> Unit) = reportingScreenshotFailure(name, name, block)

/**
 * [reportingScreenshotFailure] for a reference whose file is not named [name]: Roborazzi names its
 * compare image after the reference file, [fileName] without its extension.
 */
fun reportingScreenshotFailure(name: String, fileName: String, block: () -> Unit) {
    try {
        block()
    } catch (failure: AssertionError) {
        val compare = java.io.File("build/outputs/roborazzi/${fileName}_compare.png")
        if (!compare.isFile) throw failure
        val actual = java.io.File("build/outputs/roborazzi/${fileName}_actual.png")
        val actualBlock = if (actual.isFile) {
            "\nBEGIN-SCREENSHOT-ACTUAL $name\n${base64(actual)}\nEND-SCREENSHOT-ACTUAL $name"
        } else {
            ""
        }
        throw AssertionError(
            "${failure.message}\nBEGIN-SCREENSHOT $name\n${base64(compare)}\nEND-SCREENSHOT $name$actualBlock",
            failure
        )
    }
}

private fun base64(file: java.io.File): String =
    java.util.Base64.getMimeEncoder(76, "\n".toByteArray()).encodeToString(file.readBytes())
