package com.randompic.diagnostics

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialKind
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The guarantee that a bug report cannot carry a filename, an album name or a player name rests
 * on DiagnosticEvent having no free-form field. This test makes that a build failure rather than
 * a convention.
 *
 * It walks the serial descriptor rather than using reflection: it works on every target, and it
 * checks precisely what gets transmitted.
 */
@OptIn(ExperimentalSerializationApi::class)
class DiagnosticEventAllowListTest {

    private val allowedKinds = setOf(
        PrimitiveKind.INT,
        PrimitiveKind.LONG,
        PrimitiveKind.BOOLEAN,
        SerialKind.ENUM
    )

    @Test
    fun noDiagnosticEventCarriesAFreeFormField() {
        // A sealed serializer's descriptor is [ "type": String, "value": <subclasses> ].
        val subclasses = DiagnosticEvent.serializer().descriptor.getElementDescriptor(1)
        assertTrue(subclasses.elementsCount > 0, "expected at least one DiagnosticEvent subclass")

        for (i in 0 until subclasses.elementsCount) {
            val event = subclasses.getElementDescriptor(i)
            for (f in 0 until event.elementsCount) {
                val fieldName = event.getElementName(f)
                val kind = event.getElementDescriptor(f).kind
                assertTrue(
                    kind in allowedKinds,
                    "${event.serialName}.$fieldName is $kind. DiagnosticEvent fields must be " +
                        "Int, Long, Boolean or an enum so that no free text can ever be recorded."
                )
            }
        }
    }

    @Test
    fun everyPrototypeEventTypeIsPorted() {
        val subclasses = DiagnosticEvent.serializer().descriptor.getElementDescriptor(1)
        val names = (0 until subclasses.elementsCount).map { subclasses.getElementDescriptor(it).serialName }.toSet()
        val expected = setOf(
            "session_started", "session_ended", "peer_connected", "peer_disconnected",
            "manifest_received", "media_transfer_started", "media_transfer_completed",
            "media_transfer_failed", "media_filter_run", "round_advanced",
            "vote_submitted", "permission_result",
            // The prototype's mlkit_unavailable: the model is now embedded (issue #36).
            "classifier_unavailable",
            // Added in the port: a round given up before its vote (spec §8, issue #30).
            "round_skipped"
        )
        assertTrue(names == expected, "event types: $names")
    }
}
