@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.randompic.session

import com.randompic.transport.fake.FakeNetwork
import kotlinx.coroutines.test.TestScope
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The transcript of a game (issue #84): every message and every file transfer, in the order the
 * phones sent them, with the virtual time since the recording started. The messages are the
 * exact JSON that went on the wire. Two runs of the same scenario, on the JVM, Android or iOS,
 * must give the same text: that is what [GameTranscriptsTest] checks against `protocol/transcripts/`.
 */
class TranscriptRecorder(private val scope: TestScope, network: FakeNetwork) {
    private val startMs = scope.testScheduler.currentTime
    private val entries = mutableListOf<JsonObject>()

    init {
        network.wireTap = { from, to, bytes ->
            entries += entry(from, to) { put("message", Json.parseToJsonElement(bytes.decodeToString())) }
        }
        network.mediaTap = { from, to, mediaId, size ->
            entries += entry(from, to) {
                put("media", mediaId)
                put("bytes", size)
            }
        }
    }

    /**
     * The transcript as the text of its file, final newline included: valid JSON, with one entry
     * per line so that a change shows as the lines of the messages it changed.
     */
    fun render(scenario: String, description: String): String = buildString {
        append("{\n")
        append("  \"scenario\": ").append(Json.encodeToString(String.serializer(), scenario)).append(",\n")
        append("  \"description\": ").append(Json.encodeToString(String.serializer(), description)).append(",\n")
        append("  \"entries\": [\n")
        entries.forEachIndexed { index, entry ->
            append("    ").append(Json.encodeToString(JsonObject.serializer(), entry))
            append(if (index < entries.lastIndex) ",\n" else "\n")
        }
        append("  ]\n}\n")
    }

    private fun entry(from: String, to: String, content: JsonObjectBuilder.() -> Unit) =
        buildJsonObject {
            put("atMs", scope.testScheduler.currentTime - startMs)
            put("from", from)
            put("to", to)
            content()
        }
}
