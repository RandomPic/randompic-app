package com.randompic.session

import com.randompic.protocol.readProtocolVectorFiles
import com.randompic.protocol.saveActualTranscript
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail
import kotlinx.coroutines.test.runTest

/**
 * Replays the games of [GameTranscriptScenarios] and compares their transcripts with
 * `protocol/transcripts/` (issue #84). The same files are checked on the JVM, the Android host
 * tests and the iOS simulator: if the engine or the controllers behave differently once compiled
 * for a platform, the transcripts differ.
 *
 * A change to how a game unfolds changes the transcripts on purpose: the failure message says
 * where the new one was written; copy it into `protocol/transcripts/` in the same pull request.
 */
class GameTranscriptsTest {
    private val files = readProtocolVectorFiles(TRANSCRIPTS_DIR)

    @Test
    fun casualThreePlayers() = replay("casual-3-players")

    @Test
    fun competitiveThreePlayers() = replay("competitive-3-players")

    @Test
    fun championThreePlayers() = replay("champion-3-players")

    @Test
    fun guestLeaves() = replay("guest-leaves")

    @Test
    fun ownerCutWhileSending() = replay("owner-cut-while-sending")

    @Test
    fun photoNeverArrives() = replay("photo-never-arrives")

    @Test
    fun everyScenarioHasItsTestAndItsFile() {
        assertEquals(TESTED, GameTranscriptScenarios.all.map { it.name }.toSet(), "a test per scenario")
        assertEquals(TESTED, files.keys, "a file in $TRANSCRIPTS_DIR per scenario, and no other")
    }

    @Test
    fun theSameScenarioGivesTheSameTranscriptTwice() {
        val scenario = GameTranscriptScenarios.all.first { it.name == "guest-leaves" }
        assertEquals(transcriptOf(scenario), transcriptOf(scenario))
    }

    private fun replay(name: String) {
        val scenario = GameTranscriptScenarios.all.first { it.name == name }
        val actual = transcriptOf(scenario)
        val expected = files[name]
        if (expected == actual) return
        val saved = saveActualTranscript(name, actual)
        val where = saved?.let { "The new transcript is in $it: copy it to $TRANSCRIPTS_DIR/$name.json if the change is intended." }
            ?: "Run ./gradlew :shared:jvmTest to write the new transcript."
        if (expected == null) fail("$TRANSCRIPTS_DIR/$name.json is missing. $where")
        fail("The game $name no longer gives its transcript (first difference at line ${firstDifference(expected, actual)}). $where")
    }

    private fun transcriptOf(scenario: TranscriptScenario): String {
        var text = ""
        runTest { text = scenario.play(this, scenario) }
        return text
    }

    private fun firstDifference(expected: String, actual: String): Int {
        val a = expected.lines()
        val b = actual.lines()
        return (a.indices.firstOrNull { it >= b.size || a[it] != b[it] } ?: a.size) + 1
    }

    private companion object {
        const val TRANSCRIPTS_DIR = "protocol/transcripts"
        val TESTED = setOf(
            "casual-3-players",
            "competitive-3-players",
            "champion-3-players",
            "guest-leaves",
            "owner-cut-while-sending",
            "photo-never-arrives"
        )
    }
}
