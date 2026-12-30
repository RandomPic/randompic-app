package com.randompic.android.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import com.randompic.android.R
import com.randompic.android.game.GameViewModel
import com.randompic.android.licenses.ShippedNotices
import com.randompic.android.media.GalleryPermissions
import com.randompic.app.BugReportController
import com.randompic.game.roundResultFor
import com.randompic.game.voteOptions
import com.randompic.licenses.OpenSourceNotices
import com.randompic.model.NoScoring
import com.randompic.model.SessionState
import com.randompic.model.totalRounds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Routes the [viewModel]'s state to the screen it calls for, and each tap back to it. [reports] is
 * null in an app that cannot send a bug report (decision D4).
 */
@Composable
fun GameApp(viewModel: GameViewModel, reports: BugReportController? = null) {
    val state by viewModel.uiState.collectAsState()
    val resources = LocalResources.current
    val snackbar = remember { SnackbarHostState() }

    var permissionsDenied by remember { mutableStateOf(false) }
    val withNearbyPermissions = rememberNearbyPermissionGate(onDenied = { permissionsDenied = true })

    // The system picker: the fallback of decision D1 when the gallery is not shared. What the
    // player picks joins the review, or answers the renewal offer with a review of its own.
    val pickPhotos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        if (uris.isNotEmpty()) viewModel.reviewPickedPhotos(uris.map { it.toString() })
    }
    val pickRenewal = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        viewModel.acceptRenewalFromPicker(uris.map { it.toString() })
    }
    val onlyImages = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
    val pickMore = { pickPhotos.launch(onlyImages) }
    // Both draw from the gallery when the player shares it (decision D1), for a review (issue #206).
    val choosePhotos = rememberGalleryImport(onGallery = viewModel::reviewGalleryPhotos, onPicker = pickMore)
    val acceptRenewal = rememberGalleryImport(onGallery = viewModel::acceptRenewal, onPicker = { pickRenewal.launch(onlyImages) })
    // The filters sort the gallery's photos: a build without gallery access has nothing to filter.
    val context = LocalContext.current
    val galleryDeclared = remember(context) { GalleryPermissions.declared(context) }
    var showFilters by remember { mutableStateOf(false) }
    // The open source licenses (issue #142), over the first screen; read once, off the main thread.
    var showLicenses by remember { mutableStateOf(false) }
    val notices by produceState<OpenSourceNotices?>(null, showLicenses) {
        if (showLicenses && value == null) value = withContext(Dispatchers.IO) { ShippedNotices.read(context) }
    }

    // The bug report (issue #53), over the first screen too.
    var showReport by rememberSaveable { mutableStateOf(false) }
    val report = reports?.uiState?.collectAsState()?.value

    LaunchedEffect(report?.keptReportRefused) {
        if (report?.keptReportRefused == true) {
            snackbar.showSnackbar(resources.getString(R.string.report_kept_refused))
            reports.dismissKeptReportRefused()
        }
    }
    LaunchedEffect(state.error) {
        state.error?.let {
            snackbar.showSnackbar(errorText(it) { id, args -> resources.getString(id, *args) })
            viewModel.dismissError()
        }
    }
    // The gallery is analyzed while the player waits in the lobby (decision D1, issue #37), when
    // they already shared it: the lobby never asks for the permission by itself. A category the
    // player starts leaving out in the filters starts it too.
    val inLobby = state.session?.state == SessionState.LOBBY
    LaunchedEffect(inLobby, state.importFilters.excludedCategories) {
        if (inLobby) gallerySource(context)?.let(viewModel::startGalleryAnalysis)
    }
    // The player asked to leave (issue #235), or the host to end the game (issue #234), and is asked
    // to confirm. The game goes on behind the question: the host's closes by itself when the last
    // round ends meanwhile, and everyone's with the session.
    val inGame = state.session?.state == SessionState.IN_ROUND || state.session?.state == SessionState.REVEAL
    val endsGame = state.isHost && inGame
    var leaving by remember(state.session?.id, endsGame) { mutableStateOf(false) }
    LaunchedEffect(permissionsDenied) {
        if (permissionsDenied) {
            snackbar.showSnackbar(resources.getString(R.string.permissions_denied))
            permissionsDenied = false
        }
    }

    // System back leaves the search or, once confirmed, the session, instead of closing the app.
    BackHandler(enabled = state.discovering || state.connecting || state.session != null) {
        when {
            state.session != null -> leaving = true
            state.discovering -> viewModel.cancelDiscovery()
            else -> viewModel.leaveSession()
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        // Screens draw edge to edge and keep clear of the system bars themselves.
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { padding ->
        // The filters open over the lobby or over the review, whose photos they sort.
        val openFilters: (() -> Unit)? = if (galleryDeclared) {
            {
                gallerySource(context)?.let(viewModel::loadGalleryAlbums)
                showFilters = true
            }
        } else {
            null
        }
        if (showFilters) {
            ImportFiltersDialog(
                filters = state.importFilters,
                albums = state.galleryAlbums,
                onFiltersChanged = viewModel::changeImportFilters,
                onDismiss = { showFilters = false },
                availableCategories = state.availableCategories,
                analysis = state.galleryAnalysis,
                onAnalyzeAgain = { gallerySource(context)?.let(viewModel::analyzeGalleryAgain) },
                onClearAnalysis = viewModel::clearGalleryAnalysis
            )
        }
        state.pendingConnection?.let { pending ->
            ConnectionConfirmDialog(pending, viewModel::acceptConnection, viewModel::rejectConnection)
        }

        if (leaving) {
            if (endsGame) {
                EndGameDialog(
                    onConfirm = {
                        leaving = false
                        viewModel.endGame()
                    },
                    onLeave = viewModel::leaveSession,
                    onDismiss = { leaving = false }
                )
            } else if (state.session != null) {
                LeaveDialog(isHost = state.isHost, onConfirm = viewModel::leaveSession, onDismiss = { leaving = false })
            }
        }
        val askToLeave = { leaving = true }

        val modifier = Modifier.padding(padding)
        val session = state.session
        when (session?.state) {
            null -> if (showReport && report != null) {
                BugReportScreen(report, reports, onBack = { showReport = false }, modifier = modifier)
            } else if (showLicenses) {
                notices?.let { read ->
                    LicensesScreen(
                        notices = read,
                        licenseText = { ShippedNotices.licenseText(context, it) },
                        onBack = { showLicenses = false },
                        modifier = modifier
                    )
                }
            } else StartScreen(
                displayName = state.displayName,
                discovering = state.discovering,
                connecting = state.connecting,
                endpoints = state.discoveredEndpoints,
                onNameChanged = viewModel::setDisplayName,
                onHostClicked = { withNearbyPermissions(viewModel::hostGame) },
                onJoinClicked = { withNearbyPermissions(viewModel::findGames) },
                onCancelJoinClicked = { if (state.connecting) viewModel.leaveSession() else viewModel.cancelDiscovery() },
                onEndpointSelected = viewModel::joinGame,
                modifier = modifier,
                // Debug builds only; empty in release. Needs no radio, so no permission.
                extraActions = {
                    SimulatedGameEntry(enabled = state.displayName.isNotEmpty(), onStart = viewModel::hostSimulatedGame)
                },
                onLicensesClicked = { showLicenses = true },
                onReportClicked = reports?.let {
                    {
                        it.open()
                        showReport = true
                    }
                }
            )

            SessionState.LOBBY -> {
                val review = state.photoReview
                if (review != null) {
                    PhotoReviewScreen(
                        review = review,
                        onPhotoTurnedDown = viewModel::turnDownPhoto,
                        onUndo = viewModel::undoTurnDown,
                        onConfirm = viewModel::confirmPhotos,
                        onBack = viewModel::cancelPhotoReview,
                        modifier = modifier,
                        onPickMore = pickMore,
                        onFiltersClicked = openFilters
                    )
                } else {
                    LobbyScreen(
                        players = session.players,
                        manifestSizes = session.manifestSizes,
                        isHost = state.isHost,
                        currentMode = session.mode,
                        modes = viewModel.availableModes,
                        canStart = state.canStart,
                        onChoosePhotosClicked = choosePhotos,
                        onStartGameClicked = viewModel::startGame,
                        onModeChanged = viewModel::changeMode,
                        onBackClicked = askToLeave,
                        modifier = modifier,
                        onMinimumPhotosChanged = viewModel::changeMinimumPhotos,
                        onRoundsChanged = viewModel::changeRounds,
                        onFiltersClicked = openFilters,
                        canChoosePhotos = state.canChoosePhotos,
                        photoPreparation = state.photoPreparation,
                        renewalOffer = state.renewalOffer,
                        onRenewalAccepted = acceptRenewal,
                        onRenewalDeclined = viewModel::declineRenewal,
                        canOfferRenewal = state.canOfferRenewal,
                        renewalOfferedToEveryone = state.renewalOfferedToEveryone,
                        onRenewalOfferedToEveryone = viewModel::offerRenewalToEveryone
                    )
                }
            }

            SessionState.IN_ROUND -> RoundScreen(
                mediaUri = state.currentRoundUri,
                mediaId = session.currentRound?.mediaItemId.orEmpty(),
                players = session.voteOptions(),
                hasVoted = state.hasVoted,
                secondsRemaining = rememberSecondsRemaining(state.roundEndsAtMs),
                onVoteSubmitted = viewModel::submitVote,
                modifier = modifier,
                isOpen = state.roundIsOpen,
                roundNumber = session.roundNumber,
                totalRounds = session.mode.totalRounds,
                isHost = state.isHost,
                onLeaveClicked = askToLeave
            )

            SessionState.REVEAL -> {
                val ownerId = session.currentRound?.revealedOwnerId
                RevealScreen(
                    mediaUri = state.currentRoundUri,
                    ownerName = session.players.firstOrNull { it.id == ownerId }?.displayName
                        ?: stringResource(R.string.unknown_player),
                    isHost = state.isHost,
                    onNextRoundClicked = viewModel::nextRound,
                    modifier = modifier,
                    roundNumber = session.roundNumber,
                    totalRounds = session.mode.totalRounds,
                    onLeaveClicked = askToLeave,
                    result = session.roundResultFor(state.localPlayerId),
                    localPlayerId = state.localPlayerId
                )
            }

            SessionState.ENDED -> ScoreScreen(
                scores = session.scores,
                players = session.players,
                isHost = state.isHost,
                showScores = session.mode.scoringStrategy !is NoScoring,
                onReturnToLobbyClicked = viewModel::returnToLobby,
                modifier = modifier,
                onLeaveClicked = askToLeave
            )
        }
    }
}

/** Ticks once a second so the countdown follows the round's end. */
@Composable
private fun rememberSecondsRemaining(deadlineAtMs: Long?): Int? {
    if (deadlineAtMs == null) return null
    var seconds by remember(deadlineAtMs) { mutableIntStateOf(secondsUntil(deadlineAtMs, System.currentTimeMillis())) }
    LaunchedEffect(deadlineAtMs) {
        while (seconds > 0) {
            delay(1_000)
            seconds = secondsUntil(deadlineAtMs, System.currentTimeMillis())
        }
    }
    return seconds
}

/** Whole seconds left until [deadlineAtMs], never negative. */
internal fun secondsUntil(deadlineAtMs: Long, nowMs: Long): Int =
    ((deadlineAtMs - nowMs) / 1_000).coerceAtLeast(0).toInt()
