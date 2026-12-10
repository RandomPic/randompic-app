package com.randompic.android

import android.os.Bundle
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.randompic.android.game.GameError
import com.randompic.android.game.ProcessViewModels
import com.randompic.android.game.Role
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

/**
 * Audit B3: the session outlives its activity. Android may destroy the activity while the player
 * picks photos or looks at another app, then build a new one from its saved state; it may also
 * kill the whole process. A debug simulated game stands in for a real one: it needs no radio.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class SessionSurvivesRecreationTest {

    private val activities = mutableListOf<ActivityController<MainActivity>>()

    @After
    fun tearDown() {
        activities.filterNot { it.get().isDestroyed }.forEach { it.pause().stop().destroy() }
        ProcessViewModels.clear()
    }

    @Test
    fun aDestroyedActivityGivesItsSessionToTheNextOne() {
        val first = launch()
        // A fresh install has no name, and no game starts without one.
        first.get().viewModel.setDisplayName("Alice")
        first.get().viewModel.hostSimulatedGame(simulatedPlayers = 2)
        idle()
        val session = assertNotNull(first.get().viewModel.uiState.value.session)

        // As with "Don't keep activities": destroyed without finishing, then rebuilt from its state.
        val saved = destroyKeepingState(first)
        val second = launch(saved)

        assertSame(first.get().viewModel, second.get().viewModel)
        val ui = second.get().viewModel.uiState.value
        assertEquals(Role.HOST, ui.role)
        assertEquals(session.id, ui.session?.id)
        assertNull(ui.error)
    }

    @Test
    fun aConfigurationChangeKeepsTheSession() {
        val activity = launch()
        // A fresh install has no name, and no game starts without one.
        activity.get().viewModel.setDisplayName("Alice")
        activity.get().viewModel.hostSimulatedGame(simulatedPlayers = 2)
        idle()
        val viewModel = activity.get().viewModel

        activity.recreate()
        idle()

        assertSame(viewModel, activity.get().viewModel)
        assertEquals(Role.HOST, activity.get().viewModel.uiState.value.role)
    }

    @Test
    fun afterTheProcessDiedTheAppOpensOnTheStartScreenSayingWhy() {
        val first = launch()
        // A fresh install has no name, and no game starts without one.
        first.get().viewModel.setDisplayName("Alice")
        first.get().viewModel.hostSimulatedGame(simulatedPlayers = 2)
        idle()
        val saved = destroyKeepingState(first)
        // A new process: nothing of the old one survives but the activity's saved state.
        ProcessViewModels.clear()

        val second = launch(saved)

        val ui = second.get().viewModel.uiState.value
        assertEquals(Role.NONE, ui.role)
        assertNull(ui.session)
        assertEquals(GameError.SessionLost, ui.error)
    }

    @Test
    fun withoutASessionAComebackSaysNothing() {
        val first = launch()
        val saved = destroyKeepingState(first)
        ProcessViewModels.clear()

        val second = launch(saved)

        assertNull(second.get().viewModel.uiState.value.error)
    }

    @Test
    fun leavingTheAppEndsTheSession() {
        val first = launch()
        val viewModel = first.get().viewModel
        // A fresh install has no name, and no game starts without one.
        viewModel.setDisplayName("Alice")
        viewModel.hostSimulatedGame(simulatedPlayers = 2)
        idle()

        first.get().finish()
        first.pause().stop().destroy()
        val next = launch()

        assertEquals(Role.NONE, viewModel.uiState.value.role, "the old session is closed")
        assertEquals(Role.NONE, next.get().viewModel.uiState.value.role)
        assertNull(next.get().viewModel.uiState.value.error, "leaving on purpose is not an error")
    }

    private fun launch(saved: Bundle? = null): ActivityController<MainActivity> {
        val controller = Robolectric.buildActivity(MainActivity::class.java)
        activities += controller
        if (saved == null) controller.setup() else controller.setup(saved)
        idle()
        return controller
    }

    private fun destroyKeepingState(controller: ActivityController<MainActivity>): Bundle {
        val saved = Bundle()
        controller.pause().stop().saveInstanceState(saved).destroy()
        return saved
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
}
