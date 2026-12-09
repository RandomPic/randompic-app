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

/** The Android version the screenshots are drawn with: the app's targetSdk. */
const val SCREENSHOT_SDK = 36
