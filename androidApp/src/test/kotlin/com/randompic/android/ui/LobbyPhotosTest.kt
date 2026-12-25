package com.randompic.android.ui

import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertRangeInfoEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.randompic.android.ui.theme.RandomPicTheme
import com.randompic.app.PhotoPreparation
import com.randompic.app.RenewalOffer
import com.randompic.game.GameModePresets
import com.randompic.model.Player
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/**
 * The photos in the lobby (issue #206): where each player is with theirs, the button that opens
 * the review, the renewal offer once a third of the player's photos came up, and the host's
 * invitation to everyone (issue #208). On a phone tall enough for the offer and the buttons under the lobby's header.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w360dp-h720dp")
class LobbyPhotosTest {

    @get:Rule
    val compose = createComposeRule()

    private val players = listOf(
        Player("alice", "Alice", "local", isHost = true),
        Player("bob", "Bob", "e1", isHost = false),
        Player("chloe", "Chloé", "e2", isHost = false)
    )
    private val taps = mutableListOf<String>()

    private fun lobby(
        canChoosePhotos: Boolean = true,
        renewalOffer: RenewalOffer? = null,
        photoPreparation: PhotoPreparation? = null,
        isHost: Boolean = false,
        canOfferRenewal: Boolean = false,
        renewalOfferedToEveryone: Boolean = false
    ) = compose.setContent {
        RandomPicTheme {
            LobbyScreen(
                players = players,
                manifestSizes = mapOf("alice" to 0, "bob" to 50, "chloe" to 12),
                isHost = isHost,
                currentMode = GameModePresets.Competitive,
                modes = GameModePresets.beta,
                canStart = false,
                onChoosePhotosClicked = { taps += "choose" },
                onStartGameClicked = {},
                onModeChanged = {},
                onBackClicked = {},
                canChoosePhotos = canChoosePhotos,
                photoPreparation = photoPreparation,
                renewalOffer = renewalOffer,
                onRenewalAccepted = { taps += "renew" },
                onRenewalDeclined = { taps += "not now" },
                canOfferRenewal = canOfferRenewal,
                renewalOfferedToEveryone = renewalOfferedToEveryone,
                onRenewalOfferedToEveryone = { taps += "everyone" }
            )
        }
    }

    @Test
    fun eachPlayerShowsAsChoosingThenReadyWithTheirCount() {
        lobby()

        compose.onNodeWithText("choosing their photos…").assertExists()
        compose.onNodeWithText("ready (50)").assertExists()
        compose.onNodeWithText("12 photos").assertExists()
    }

    @Test
    fun thePlayerOpensTheReviewToChooseTheirPhotos() {
        lobby()

        compose.onNodeWithText("CHOOSE MY PHOTOS").performClick()

        assertEquals(listOf("choose"), taps)
    }

    @Test
    fun onceThePoolIsConfirmedThereIsNothingMoreToChoose() {
        lobby(canChoosePhotos = false)

        compose.onNodeWithText("MY PHOTOS ARE READY").assertIsNotEnabled()
    }

    @Test
    fun theLobbyCountsTheConfirmedPhotosBeingPrepared() {
        lobby(canChoosePhotos = false, photoPreparation = PhotoPreparation(done = 12, total = 50))

        compose.onNodeWithText("Getting your photos ready… 12 of 50")
            .assertRangeInfoEquals(ProgressBarRangeInfo(0.24f, 0f..1f))
        compose.onNodeWithText("CHOOSE MY PHOTOS").assertIsNotEnabled()
        compose.onNodeWithText("MY PHOTOS ARE READY").assertDoesNotExist()
    }

    @Test
    fun theRenewalSaysHowManyPhotosCameUpAndIsUpToThePlayer() {
        lobby(canChoosePhotos = false, renewalOffer = RenewalOffer(shownPhotos = 17, newPhotos = 17))

        compose.onNodeWithTag(TestTags.RENEWAL_OFFER).assertExists()
        compose.onNodeWithText("17 of your photos have already come up. Add new ones to keep the surprise?").assertExists()
        compose.onNodeWithText("Not now").performClick()
        compose.onNodeWithText("ADD 17 PHOTOS").performClick()

        assertEquals(listOf("not now", "renew"), taps)
    }

    @Test
    fun theHostInvitesEveryoneToAddPhotosOnce() {
        lobby(isHost = true, canOfferRenewal = true)

        compose.onNodeWithText("Invite everyone to add photos").performClick()

        assertEquals(listOf("everyone"), taps)
    }

    @Test
    fun onceEveryoneIsInvitedTheHostSeesItWasSent() {
        lobby(isHost = true, renewalOfferedToEveryone = true)

        compose.onNodeWithText("Everyone is invited to add photos").assertIsNotEnabled()
        compose.onNodeWithText("Invite everyone to add photos").assertDoesNotExist()
    }

    @Test
    fun theHostAnswersTheirOwnRenewalBeforeInvitingEveryone() {
        lobby(isHost = true, canOfferRenewal = true, renewalOffer = RenewalOffer(shownPhotos = 17, newPhotos = 17))

        compose.onNodeWithTag(TestTags.RENEWAL_OFFER).assertExists()
        compose.onNodeWithTag(TestTags.INVITE_EVERYONE).assertDoesNotExist()
    }

    @Test
    fun beforeTheFirstGameThereIsNobodyToInvite() {
        lobby(isHost = true)

        compose.onNodeWithTag(TestTags.INVITE_EVERYONE).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "fr-w360dp-h720dp")
    fun inFrenchThePlayersChooseThenAreReady() {
        lobby(renewalOffer = RenewalOffer(shownPhotos = 1, newPhotos = 1))

        compose.onNodeWithText("choisit ses photos…").assertExists()
        compose.onNodeWithText("prêt (50)").assertExists()
        compose.onNodeWithText("1 de tes photos est déjà passée. En ajouter de nouvelles pour garder la surprise ?").assertExists()
        compose.onNodeWithText("AJOUTER 1 PHOTO").assertExists()
        compose.onNodeWithText("CHOISIR MES PHOTOS").assertExists()
    }
}
