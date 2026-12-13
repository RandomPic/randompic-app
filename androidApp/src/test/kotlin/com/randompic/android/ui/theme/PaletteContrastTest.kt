package com.randompic.android.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Issue #52: every text of the app reaches 4.5:1 on what it is drawn on, and every outline or
 * control 3:1 (WCAG 2.2, 1.4.3 and 1.4.11). The pairs below are those the screens draw. The iOS app
 * draws with the same palette: its values are checked against these ones.
 */
class PaletteContrastTest {
    private val scheme = DarkColorScheme
    private val backgrounds = mapOf(
        "background" to scheme.background,
        "surface" to scheme.surface,
        "surfaceVariant" to scheme.surfaceVariant
    )

    @Test
    fun everyTextColourIsReadableOnEveryBackground() {
        val texts = mapOf(
            "onSurface" to scheme.onSurface,
            "onSurfaceVariant" to scheme.onSurfaceVariant,
            "primary" to scheme.primary,
            "secondary" to scheme.secondary,
            "error" to scheme.error
        )
        val failures = texts.flatMap { (text, colour) ->
            backgrounds.mapNotNull { (background, under) ->
                val ratio = contrast(colour, under)
                "$text on $background: ${"%.2f".format(ratio)}".takeIf { ratio < TEXT }
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun theFilledButtonsAndCardsAreReadable() {
        assertAtLeast(TEXT, scheme.onPrimaryContainer, scheme.primaryContainer, "white on the deep purple")
        assertAtLeast(TEXT, scheme.onSurfaceVariant, SurfaceDisabled, "a disabled button's text")
        assertAtLeast(TEXT, scheme.onPrimary, scheme.primary, "a check mark, a switch's thumb")
    }

    @Test
    fun outlinesAndControlsStandOutFromEveryBackground() {
        val controls = mapOf("outline" to scheme.outline, "primary" to scheme.primary)
        val failures = controls.flatMap { (control, colour) ->
            backgrounds.mapNotNull { (background, under) ->
                val ratio = contrast(colour, under)
                "$control on $background: ${"%.2f".format(ratio)}".takeIf { ratio < CONTROL }
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    /** Fails when Theme.swift and this app no longer draw with the same colours. */
    @Test
    fun theIosAppHasTheSamePalette() {
        val theme = File("../iosApp/iosApp/Screens/Theme.swift")
        assertTrue("${theme.absolutePath} is missing", theme.isFile)
        val line = Regex("""static let (\w+) = Color\(red: 0x(\w\w) / 255, green: 0x(\w\w) / 255, blue: 0x(\w\w) / 255\)""")
        val ios = line.findAll(theme.readText()).associate { match ->
            val (name, red, green, blue) = match.destructured
            name to "#$red$green$blue".uppercase()
        }
        val android = mapOf(
            "primary" to PrimaryPurple,
            "secondary" to PrimaryPurpleLight,
            "background" to BackgroundDark,
            "surface" to SurfaceDark,
            "surfaceVariant" to SurfaceVariantDark,
            "surfaceDisabled" to SurfaceDisabled,
            "textSecondary" to TextSecondary,
            "error" to ErrorRed
        ).mapValues { (_, colour) -> "#%06X".format(colour.toArgb() and 0xFFFFFF) }
        assertEquals(android, ios)
    }

    private fun assertAtLeast(minimum: Double, front: Color, back: Color, what: String) {
        val ratio = contrast(front, back)
        assertTrue("$what: ${"%.2f".format(ratio)}, below $minimum", ratio >= minimum)
    }

    private companion object {
        const val TEXT = 4.5
        const val CONTROL = 3.0

        /** The WCAG contrast ratio, from the relative luminance of sRGB colours. */
        fun contrast(a: Color, b: Color): Double {
            val la = luminance(a)
            val lb = luminance(b)
            return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
        }

        fun luminance(colour: Color): Double {
            fun channel(value: Float): Double {
                val c = value.toDouble()
                return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
            }
            return 0.2126 * channel(colour.red) + 0.7152 * channel(colour.green) + 0.0722 * channel(colour.blue)
        }
    }
}
