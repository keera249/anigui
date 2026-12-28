package com.anigui.app.player

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.ClosedCaptionDisabled
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Hd
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NightsStay
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.automirrored.rounded.ExitToApp
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.anigui.app.data.AnimeFillerMap
import com.anigui.app.data.AppSettings
import com.anigui.app.data.ArabicSubOption
import com.anigui.app.data.CinemaClient
import com.anigui.app.data.EpisodeFillerKind
import com.anigui.app.data.FriendUser
import com.anigui.app.data.HttpClient
import com.anigui.app.data.MAX_WATCH_PARTY_INVITE_RECEIVERS
import com.anigui.app.data.PlaybackSession
import com.anigui.app.data.PlaybackSyncReason
import com.anigui.app.data.RawSubtitleRef
import com.anigui.app.data.ResolvedSubtitle
import com.anigui.app.data.WATCH_PARTY_DRIFT_TOLERANCE_SECS
import com.anigui.app.data.WatchPartyClient
import com.anigui.app.data.WatchPartyRoomSnapshot
import com.anigui.app.data.formatTimeMmSs
import com.anigui.app.ui.AniButtonShape
import com.anigui.app.ui.AniColors
import com.anigui.app.ui.AniRadii
import com.anigui.app.ui.AvatarCircle
import com.anigui.app.ui.GlassTier
import com.anigui.app.ui.LocalAppTheme
import com.anigui.app.ui.LocalFloatingNavBottomPadding
import com.anigui.app.ui.LocalLiquidGlassEnabled
import com.anigui.app.ui.LocalLiquidGlassMotionEnabled
import com.anigui.app.ui.LocalStrings
import com.anigui.app.ui.StatusPill
import com.anigui.app.ui.SubtitleOverlayText
import com.anigui.app.ui.SubtitleSettingsBody
import com.anigui.app.ui.liquidClickable
import com.anigui.app.ui.liquidGlassSurface
import com.anigui.app.ui.screenCanvasBackground
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs

private enum class PlayerSheet {
    Subtitles,
    Speed,
    Sources,
    WatchParty,
    Episodes,
    BookmarkSave,
    DisplayAudio
}

private data class ActiveSkipPrompt(
    val label: String,
    val isNextAction: Boolean,
    val onTrigger: () -> Unit
)

private sealed interface PlayerFeedbackBadge {
    data class Seek(val deltaSecs: Int) : PlayerFeedbackBadge
    data class AspectRatio(val label: String) : PlayerFeedbackBadge
}

private class PlayerGestureRuntime {
    val stateMachine = PlayerGestureStateMachine()
    var holdTimerJob: Job? = null
    var pendingSingleTapJob: Job? = null
    var isPotentialDoubleTap: Boolean = false
    var holdSkipTriggered: Boolean = false
    var dragOrigin: Offset = Offset.Zero
    var initialBrightness: Float = 0.5f
    var initialVolumeFrac: Float = 0.5f
    var initialSeekMs: Long = 0L
    var lastTapTimeMs: Long = 0L
    var lastTapZone: PlayerTouchZone? = null
}

@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalLayoutApi::class)
@Composable
fun NowPlayingScreen(
    session: PlaybackSession,
    settings: AppSettings,
    isFullscreen: Boolean,
    isInPipMode: Boolean = false,
    onEnterPip: (() -> Unit)? = null,
    onUpdateSettings: (AppSettings) -> Unit,
    onToggleFullscreen: () -> Unit,
    onBack: () -> Unit,
    onPrevEpisode: () -> Unit,
    onNextEpisode: () -> Unit,
    onSelectEpisode: (String) -> Unit = {},
    onSelectCandidate: (Int) -> Unit,
    onRetryPlayback: () -> Unit = {},
    onAdjustSubDelay: (Long) -> Unit,
    onResetSubDelay: () -> Unit,
    onToggleCaptions: () -> Unit,
    onSetSpeed: (Float) -> Unit,
    onSaveResume: (posSecs: Double, durSecs: Double, ended: Boolean, reason: PlaybackSyncReason) -> Unit,
    onPlaybackStateActive: (Boolean) -> Unit,
    onUpdatePositionMs: (Long) -> Unit,
    onOpenDetails: () -> Unit,
    onDownloadCurrent: () -> Unit,
    onLoadSubOptions: (Boolean) -> Unit,
    onApplySubOption: (ArabicSubOption) -> Unit,
    onRefetchSub: () -> Unit,
    onForceAutoTranslate: () -> Unit,
    onToggleHideFiller: (Boolean) -> Unit = {},
    watchPartyRoom: WatchPartyRoomSnapshot? = null,
    isWatchPartyHost: Boolean = false,
    canControlWatchParty: Boolean = true,
    watchPartyBusy: Boolean = false,
    watchPartySendingInvites: Boolean = false,
    watchPartyToast: String? = null,
    friends: List<FriendUser> = emptyList(),
    onSendWatchPartyInvites: (List<String>, () -> Unit) -> Unit = { _, _ -> },
    onToggleAllowGuestsControl: (Boolean) -> Unit = {},
    onSendWaitPing: () -> Unit = {},
    onLeaveWatchParty: () -> Unit = {},
    onLocalWatchPartyStateChanged: (isPlaying: Boolean, posSec: Double) -> Unit = { _, _ -> },
    onOpenFriends: () -> Unit = {},
    onRefreshFriends: () -> Unit = {},
    onSaveBookmark: (timestampSec: Long, note: String, thumbTempId: String?) -> Unit = { _, _, _ -> }
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val audioManager = remember(context) {
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }
    val s = LocalStrings.current
    val clipboard = LocalClipboardManager.current
    val uiScope = rememberCoroutineScope()

    val candidate = session.activeCandidate

    // Build ExoPlayer instance keyed by anime + episode + active stream URL
    val exoPlayer = remember(session.anime.anilistId, session.episode, candidate?.videoUrl, candidate?.audioUrl) {
        ExoPlayer.Builder(context).build().apply {
            trackSelectionParameters = trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
            playWhenReady = session.initialPlayWhenReady
        }
    }

    var isPlaying by remember { mutableStateOf(session.initialPlayWhenReady) }
    var isBuffering by remember { mutableStateOf(true) }
    var positionMs by remember { mutableLongStateOf(session.initialSeekMs) }
    var durationMs by remember { mutableLongStateOf(0L) }

    // Watch Party sync guards (prevent feedback loops & handle local buffering without pausing room)
    var wpSuppressWritesUntilMs by remember(exoPlayer) { mutableLongStateOf(0L) }
    var wpWasBuffering by remember(exoPlayer) { mutableStateOf(false) }
    val currentWpRoom by rememberUpdatedState(watchPartyRoom)
    val currentCanControlWp by rememberUpdatedState(canControlWatchParty)
    val currentOnLocalWpChange by rememberUpdatedState(onLocalWatchPartyStateChanged)
    val inWatchParty = watchPartyRoom != null
    val playbackControlsAllowed = !inWatchParty || canControlWatchParty
    val currentPlaybackControlsAllowed by rememberUpdatedState(playbackControlsAllowed)
    var showControls by remember { mutableStateOf(true) }
    var isLocked by remember { mutableStateOf(false) }
    var showUnlockButton by remember { mutableStateOf(false) }
    var showRemainingTime by remember { mutableStateOf(false) }
    var resizeModeIdx by remember { mutableIntStateOf(0) } // 0=FIT, 1=ZOOM, 2=FILL
    var isHolding2x by remember { mutableStateOf(false) }
    var holdSkipUiState by remember { mutableStateOf<HoldSkipUiState?>(null) }
    var playPauseFeedback by remember { mutableStateOf<Boolean?>(null) }
    var playPauseFeedbackSeq by remember { mutableIntStateOf(0) }
    var isDraggingGesture by remember { mutableStateOf(false) }
    var isSeekbarScrubbing by remember { mutableStateOf(false) }
    var audioSessionId by remember(exoPlayer) { mutableIntStateOf(exoPlayer.audioSessionId) }
    var captureToast by remember { mutableStateOf<CleanCaptureResult?>(null) }
    var captureErrorToast by remember { mutableStateOf<String?>(null) }
    var isCapturingFrame by remember { mutableStateOf(false) }
    var feedbackBadge by remember { mutableStateOf<PlayerFeedbackBadge?>(null) }
    var feedbackBadgeSeq by remember { mutableIntStateOf(0) }
    var feedbackLastSeekAtMs by remember { mutableLongStateOf(0L) }
    var previousEpisode by remember { mutableStateOf(session.episode) }
    var switchingToEp by remember { mutableStateOf<String?>(null) }
    var startedEpisodeBanner by remember { mutableStateOf<String?>(null) }
    var edgeFlashTarget by remember { mutableFloatStateOf(0f) }
    val edgeFlashAlpha by animateFloatAsState(
        targetValue = edgeFlashTarget,
        animationSpec = tween(durationMillis = 480),
        label = "next_ep_flash"
    )
    var activeSheet by remember { mutableStateOf<PlayerSheet?>(null) }
    var playerViewRef by remember { mutableStateOf<PlayerView?>(null) }
    var bmTimestampSec by remember { mutableLongStateOf(0L) }
    var bmNoteDraft by remember { mutableStateOf("") }
    var bmWasPlaying by remember { mutableStateOf(false) }
    var bmThumbTempId by remember { mutableStateOf<String?>(null) }
    var showPortraitMoreMenu by remember { mutableStateOf(false) }
    var showEpisodesInline by remember { mutableStateOf(true) }

    fun closeActiveSheet() {
        val resumeAfterBm = activeSheet == PlayerSheet.BookmarkSave && bmWasPlaying
        activeSheet = null
        bmWasPlaying = false
        if (resumeAfterBm) {
            exoPlayer.play()
        }
    }

    fun openBookmarkQuickSave() {
        bmWasPlaying = exoPlayer.isPlaying
        exoPlayer.pause()
        bmTimestampSec = (exoPlayer.currentPosition / 1000L).coerceAtLeast(0L)
        bmNoteDraft = ""
        bmThumbTempId = null
        val tempId = "tmp_${System.currentTimeMillis()}"
        activeSheet = PlayerSheet.BookmarkSave
        val sv = playerViewRef?.videoSurfaceView as? SurfaceView
        val outFile = File(File(context.cacheDir, "bookmark_thumbs").apply { mkdirs() }, "$tempId.jpg")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && sv != null && sv.holder.surface.isValid && sv.width > 0 && sv.height > 0) {
            runCatching {
                val tw = sv.width.coerceAtMost(320).coerceAtLeast(64)
                val th = ((tw.toFloat() / sv.width.coerceAtLeast(1)) * sv.height).toInt().coerceIn(36, 180)
                val bmp = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
                PixelCopy.request(sv, bmp, { result ->
                    if (result == PixelCopy.SUCCESS) {
                        uiScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                            val ok = runCatching {
                                outFile.outputStream().use { os ->
                                    bmp.compress(Bitmap.CompressFormat.JPEG, 80, os)
                                }
                                true
                            }.getOrDefault(false)
                            bmp.recycle()
                            if (ok) bmThumbTempId = tempId
                        }
                    } else {
                        bmp.recycle()
                    }
                }, Handler(Looper.getMainLooper()))
            }
        } else if (session.isOffline) {
            val localPath = session.activeCandidate?.videoUrl.orEmpty()
            val posUs = exoPlayer.currentPosition.coerceAtLeast(0L) * 1000L
            if (localPath.isNotBlank() && File(localPath).isFile) {
                uiScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    val mmr = MediaMetadataRetriever()
                    val ok = runCatching {
                        mmr.setDataSource(localPath)
                        val frame = mmr.getFrameAtTime(posUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        if (frame != null) {
                            val tw = 320.coerceAtMost(frame.width.coerceAtLeast(1))
                            val th = ((tw.toFloat() / frame.width.coerceAtLeast(1)) * frame.height).toInt().coerceIn(36, 180)
                            val scaled = Bitmap.createScaledBitmap(frame, tw, th, true)
                            outFile.outputStream().use { os ->
                                scaled.compress(Bitmap.CompressFormat.JPEG, 80, os)
                            }
                            if (scaled !== frame) scaled.recycle()
                            frame.recycle()
                            true
                        } else false
                    }.getOrDefault(false)
                    runCatching { mmr.release() }
                    if (ok) bmThumbTempId = tempId
                }
            }
        }
    }
    var showDebug by remember { mutableStateOf(false) }
    var playerError by remember { mutableStateOf<String?>(null) }
    var lastErrorDetail by remember(exoPlayer, candidate?.videoUrl) { mutableStateOf<String?>(null) }
    var fallbackNotice by remember { mutableStateOf<String?>(null) }
    var reachedReadyForCandidate by remember(exoPlayer, candidate?.videoUrl) { mutableStateOf(false) }
    val failedIndices = remember(session.anime.anilistId, session.episode, session.candidates.size) {
        mutableStateListOf<Int>()
    }
    var playbackEnded by remember(session.anime.anilistId, session.episode) { mutableStateOf(false) }
    var embeddedCueText by remember(exoPlayer) { mutableStateOf("") }

    val currentSession by rememberUpdatedState(session)
    val currentOnSelectCandidate by rememberUpdatedState(onSelectCandidate)
    val currentStrings by rememberUpdatedState(s)

    fun tryNextCandidateOrShowError(reason: String) {
        val sess = currentSession
        val st = currentStrings
        val curIdx = sess.selectedIndex
        val curCand = sess.activeCandidate
        lastErrorDetail = reason
        if (sess.isOffline) {
            fallbackNotice = null
            playerError = "${st.movieNoWorkingSources.takeIf { sess.anime.isMovieDisplay() } ?: st.episodeNoWorkingSources} ($reason)"
            onPlaybackStateActive(false)
            return
        }
        if (curIdx !in failedIndices) {
            failedIndices.add(curIdx)
        }
        if (curCand != null) {
            CinemaClient.recordHostFailure(curCand.videoUrl)
        }
        val order = CinemaClient.prioritizeFailoverOrder(sess.candidates, curIdx)
        val nextIdx = order.firstOrNull { it !in failedIndices && it != curIdx }
        if (nextIdx != null) {
            Log.w("ExoPlayerView", "Source $curIdx failed ($reason); failing over to source $nextIdx")
            fallbackNotice = st.tryingAltSource
            playerError = null
            currentOnSelectCandidate(nextIdx)
        } else {
            fallbackNotice = null
            playerError = if (sess.anime.isMovieDisplay()) st.movieNoWorkingSources else st.episodeNoWorkingSources
            onPlaybackStateActive(false)
        }
    }

    // MX Player gesture HUD states
    var brightnessHud by remember { mutableStateOf<Float?>(null) }
    var volumeHud by remember { mutableStateOf<Float?>(null) }
    var seekDragTargetMs by remember { mutableStateOf<Long?>(null) }
    var seekDragDeltaMs by remember { mutableLongStateOf(0L) }

    val currentPlayer by rememberUpdatedState(exoPlayer)
    val currentPlaybackSpeed by rememberUpdatedState(session.playbackSpeed)
    val currentInWatchParty by rememberUpdatedState(inWatchParty)
    val currentIsLocked by rememberUpdatedState(isLocked)
    val currentActiveSheet by rememberUpdatedState(activeSheet)
    val currentDurationMs by rememberUpdatedState(durationMs)

    val gestureRuntime = remember(exoPlayer, session.anime.anilistId, session.episode) {
        PlayerGestureRuntime()
    }

    fun expectedNormalPlaybackSpeed(): Float =
        if (currentInWatchParty && !currentPlaybackControlsAllowed) 1.0f else currentPlaybackSpeed

    fun restoreNormalPlaybackSpeedImmediate() {
        val target = expectedNormalPlaybackSpeed()
        val player = currentPlayer
        if (abs(player.playbackParameters.speed - target) > 0.001f) {
            player.playbackParameters = PlaybackParameters(target)
        }
    }

    fun forceResetAllPlayerGestures(restoreSpeed: Boolean = true, clearPendingTap: Boolean = false) {
        gestureRuntime.holdTimerJob?.cancel()
        gestureRuntime.holdTimerJob = null
        if (clearPendingTap) {
            gestureRuntime.pendingSingleTapJob?.cancel()
            gestureRuntime.pendingSingleTapJob = null
        }
        gestureRuntime.holdSkipTriggered = false
        gestureRuntime.isPotentialDoubleTap = false
        gestureRuntime.stateMachine.forceReset()
        isHolding2x = false
        holdSkipUiState = null
        isDraggingGesture = false
        brightnessHud = null
        volumeHud = null
        seekDragTargetMs = null
        seekDragDeltaMs = 0L
        if (restoreSpeed) {
            restoreNormalPlaybackSpeedImmediate()
        }
    }

    fun seekByDelta(deltaMs: Long) {
        val player = currentPlayer
        val dur = player.duration.takeIf { it > 0L } ?: currentDurationMs.takeIf { it > 0L }
        val rawTarget = (player.currentPosition.coerceAtLeast(0L) + deltaMs).coerceAtLeast(0L)
        val target = if (dur != null) rawTarget.coerceAtMost(dur) else rawTarget
        player.seekTo(target)
        positionMs = target
        val stepSecs = (deltaMs / 1000L).toInt()
        val now = System.currentTimeMillis()
        val prev = feedbackBadge as? PlayerFeedbackBadge.Seek
        val combinedSecs = if (
            prev != null &&
            (now - feedbackLastSeekAtMs) <= 850L &&
            ((prev.deltaSecs >= 0 && stepSecs >= 0) || (prev.deltaSecs < 0 && stepSecs < 0))
        ) {
            prev.deltaSecs + stepSecs
        } else {
            stepSecs
        }
        feedbackLastSeekAtMs = now
        feedbackBadge = PlayerFeedbackBadge.Seek(combinedSecs)
        feedbackBadgeSeq++
    }

    LaunchedEffect(exoPlayer, session.anime.anilistId, session.episode) {
        positionMs = session.initialSeekMs.coerceAtLeast(0L)
        durationMs = 0L
        isBuffering = true
        isPlaying = exoPlayer.isPlaying
        forceResetAllPlayerGestures(restoreSpeed = true, clearPendingTap = true)
        playPauseFeedback = null
        feedbackBadge = null
        feedbackLastSeekAtMs = 0L
        playerError = null
    }

    DisposableEffect(exoPlayer, session.anime.anilistId, session.episode) {
        onDispose {
            forceResetAllPlayerGestures(restoreSpeed = false, clearPendingTap = true)
        }
    }

    val resizeModes = listOf(
        AspectRatioFrameLayout.RESIZE_MODE_FIT to s.aspectFit,
        AspectRatioFrameLayout.RESIZE_MODE_ZOOM to s.aspectZoom,
        AspectRatioFrameLayout.RESIZE_MODE_FILL to s.aspectStretch
    )
    val currentResizeMode = resizeModes[resizeModeIdx % resizeModes.size].first

    // Handle Android Back button inside player (close active sheet / unlock first)
    BackHandler(enabled = activeSheet != null || isLocked) {
        when {
            activeSheet != null -> closeActiveSheet()
            isLocked -> {
                isLocked = false
                showUnlockButton = false
                showControls = true
            }
        }
    }

    // Configure media source when candidate changes
    LaunchedEffect(exoPlayer, candidate?.videoUrl, candidate?.audioUrl, candidate?.cookie) {
        playerError = null
        lastErrorDetail = null
        reachedReadyForCandidate = false
        if (candidate == null) return@LaunchedEffect
        val reqHeaders = buildMap {
            if (candidate.referer.isNotBlank()) put("Referer", candidate.referer)
            if (candidate.origin.isNotBlank()) put("Origin", candidate.origin)
            if (candidate.cookie.isNotBlank()) put("Cookie", candidate.cookie)
        }
        val ua = HttpClient.sanitizeUserAgent(candidate.userAgent)
        val httpFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setUserAgent(ua)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(20_000)
            .setDefaultRequestProperties(reqHeaders)
        val dataSourceFactory = DefaultDataSource.Factory(context, httpFactory)

        fun buildSource(urlOrPath: String, forceHls: Boolean): androidx.media3.exoplayer.source.MediaSource {
            val isRemote = urlOrPath.startsWith("http://", ignoreCase = true) ||
                urlOrPath.startsWith("https://", ignoreCase = true)
            val uri = if (
                isRemote ||
                urlOrPath.startsWith("content://", ignoreCase = true) ||
                urlOrPath.startsWith("file://", ignoreCase = true)
            ) {
                Uri.parse(urlOrPath)
            } else {
                Uri.fromFile(File(urlOrPath))
            }
            val useHls = isRemote && (forceHls || CinemaClient.isLikelyHlsUrl(urlOrPath))
            val itemBuilder = MediaItem.Builder().setUri(uri)
            if (useHls) {
                itemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
            } else if (isRemote) {
                val pathLower = urlOrPath.substringBefore('?').substringBefore('#').lowercase()
                val mime = when {
                    pathLower.endsWith(".mkv") -> MimeTypes.VIDEO_MATROSKA
                    pathLower.endsWith(".webm") -> MimeTypes.VIDEO_WEBM
                    else -> MimeTypes.APPLICATION_MP4
                }
                itemBuilder.setMimeType(mime)
            }
            val item = itemBuilder.build()
            return if (useHls) {
                HlsMediaSource.Factory(dataSourceFactory).setAllowChunklessPreparation(true).createMediaSource(item)
            } else {
                ProgressiveMediaSource.Factory(dataSourceFactory).createMediaSource(item)
            }
        }

        val vSource = buildSource(candidate.videoUrl, candidate.isHls && !session.isOffline)
        val finalSource = if (candidate.audioUrl.isNotBlank()) {
            val aSource = buildSource(candidate.audioUrl, candidate.isHls && !session.isOffline)
            MergingMediaSource(true, true, vSource, aSource)
        } else vSource

        exoPlayer.setMediaSource(finalSource)
        val seekThresholdMs = if (currentWpRoom != null) 1000L else 5000L
        if (session.initialSeekMs > seekThresholdMs) {
            wpSuppressWritesUntilMs = System.currentTimeMillis() + 1200L
            exoPlayer.seekTo(session.initialSeekMs)
        }
        exoPlayer.playWhenReady = session.initialPlayWhenReady
        exoPlayer.prepare()
    }

    // 16-second first-frame stall watchdog: auto-failover only if stream genuinely stalls before READY
    LaunchedEffect(exoPlayer, candidate?.videoUrl, session.isOffline) {
        if (session.isOffline || candidate == null) return@LaunchedEffect
        delay(16_000L)
        val posMs = exoPlayer.currentPosition.coerceAtLeast(0L)
        if (
            exoPlayer.playbackState != Player.STATE_READY &&
            exoPlayer.bufferedPosition <= posMs + 500L &&
            !reachedReadyForCandidate &&
            playerError == null
        ) {
            tryNextCandidateOrShowError("timeout")
        }
    }

    // Watch Party Smooth Sync Engine: apply remote state with 2.0s drift tolerance & feedback guard
    LaunchedEffect(
        exoPlayer,
        watchPartyRoom?.roomId,
        watchPartyRoom?.state?.isPlaying,
        watchPartyRoom?.state?.positionSec,
        watchPartyRoom?.state?.updatedAtMs
    ) {
        val room = watchPartyRoom ?: return@LaunchedEffect
        val targetSec = room.state.liveTargetPositionSec(WatchPartyClient.nowServerMs())
        val localSec = exoPlayer.currentPosition.coerceAtLeast(0L) / 1000.0
        val drift = abs(localSec - targetSec)
        val needPlayChange = exoPlayer.playWhenReady != room.state.isPlaying
        val needSeek = drift > WATCH_PARTY_DRIFT_TOLERANCE_SECS
        if (needPlayChange || needSeek) {
            wpSuppressWritesUntilMs = System.currentTimeMillis() + 1100L
            if (needSeek) {
                val dur = exoPlayer.duration.takeIf { it > 0L }
                val targetMs = (targetSec * 1000.0).toLong().coerceAtLeast(0L).let {
                    if (dur != null) it.coerceAtMost(dur) else it
                }
                exoPlayer.seekTo(targetMs)
                positionMs = targetMs
            }
            if (needPlayChange) {
                exoPlayer.playWhenReady = room.state.isPlaying
            }
        }
    }

    // Periodic gentle drift check (every 1.8s) so guests stay locked to host without micro-stutter
    LaunchedEffect(exoPlayer, watchPartyRoom?.roomId) {
        if (watchPartyRoom == null) return@LaunchedEffect
        while (true) {
            delay(1800L)
            val room = currentWpRoom ?: break
            if (currentCanControlWp || System.currentTimeMillis() < wpSuppressWritesUntilMs) continue
            if (isBuffering || isDraggingGesture) continue
            val st = exoPlayer.playbackState
            if (st != Player.STATE_READY) continue
            val targetSec = room.state.liveTargetPositionSec(WatchPartyClient.nowServerMs())
            val localSec = exoPlayer.currentPosition.coerceAtLeast(0L) / 1000.0
            val needPlayChange = exoPlayer.playWhenReady != room.state.isPlaying
            val needSeek = abs(localSec - targetSec) > WATCH_PARTY_DRIFT_TOLERANCE_SECS
            if (needPlayChange || needSeek) {
                wpSuppressWritesUntilMs = System.currentTimeMillis() + 1000L
                if (needSeek) {
                    val dur = exoPlayer.duration.takeIf { it > 0L }
                    val targetMs = (targetSec * 1000.0).toLong().coerceAtLeast(0L).let {
                        if (dur != null) it.coerceAtMost(dur) else it
                    }
                    exoPlayer.seekTo(targetMs)
                    positionMs = targetMs
                }
                if (needPlayChange) {
                    exoPlayer.playWhenReady = room.state.isPlaying
                }
            }
        }
    }

    val nightAudioController = remember(exoPlayer) { NightAudioEffectController() }
    LaunchedEffect(exoPlayer, audioSessionId, settings.nightAudioMode) {
        nightAudioController.apply(audioSessionId, settings.nightAudioMode)
    }
    DisposableEffect(exoPlayer) {
        onDispose {
            nightAudioController.release()
        }
    }

    val seekbarPreviewExtractor = remember(candidate?.videoUrl, candidate?.referer, candidate?.origin, candidate?.userAgent, session.isOffline) {
        val hdrs = buildMap {
            if (!candidate?.referer.isNullOrBlank()) put("Referer", candidate!!.referer)
            if (!candidate?.origin.isNullOrBlank()) put("Origin", candidate!!.origin)
            if (!candidate?.userAgent.isNullOrBlank()) put("User-Agent", HttpClient.sanitizeUserAgent(candidate!!.userAgent))
        }
        SeekbarPreviewExtractor(
            mediaUrlOrPath = candidate?.videoUrl,
            isOffline = session.isOffline,
            headers = hdrs
        )
    }
    DisposableEffect(seekbarPreviewExtractor) {
        onDispose {
            seekbarPreviewExtractor.close()
        }
    }

    // Apply speed (normal or hold-2x; locked to 1.0x for non-controlling Watch Party guests)
    LaunchedEffect(exoPlayer, session.playbackSpeed, isHolding2x, inWatchParty, playbackControlsAllowed) {
        val targetSpeed = when {
            inWatchParty && !playbackControlsAllowed -> 1.0f
            isHolding2x -> 2.0f
            else -> session.playbackSpeed
        }
        exoPlayer.playbackParameters = PlaybackParameters(targetSpeed)
    }

    LaunchedEffect(inWatchParty) {
        if (!inWatchParty && activeSheet == PlayerSheet.WatchParty) {
            activeSheet = null
        }
    }

    // Enable embedded container text tracks only as fallback when no external cues are active
    LaunchedEffect(exoPlayer, session.subtitleCues.isEmpty(), session.subtitleLoading, session.captionsVisible) {
        val enableEmbedded = session.subtitleCues.isEmpty() && !session.subtitleLoading && session.captionsVisible
        if (!enableEmbedded) embeddedCueText = ""
        val builder = exoPlayer.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !enableEmbedded)
        if (enableEmbedded) {
            builder.setPreferredTextLanguages("ar", "ara")
        }
        exoPlayer.trackSelectionParameters = builder.build()
    }

    // Listener + debounced seek + pause/exit/completion resume sync
    var completionSynced by remember(session.anime.anilistId, session.episode) { mutableStateOf(false) }
    var seekSyncJob by remember(exoPlayer) { mutableStateOf<Job?>(null) }
    var initialSeekHandled by remember(exoPlayer) { mutableStateOf(session.initialSeekMs <= (if (watchPartyRoom != null) 1000L else 5000L)) }

    fun scheduleSeekSettledSync() {
        seekSyncJob?.cancel()
        seekSyncJob = uiScope.launch {
            delay(2_000L)
            val dur = exoPlayer.duration.coerceAtLeast(0L)
            if (dur > 0L) {
                val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
                val reachedComplete = (pos.toDouble() / dur.toDouble()) >= 0.90
                if (reachedComplete && !completionSynced) {
                    completionSynced = true
                    onSaveResume(pos / 1000.0, dur / 1000.0, true, PlaybackSyncReason.COMPLETED)
                } else {
                    onSaveResume(pos / 1000.0, dur / 1000.0, reachedComplete, PlaybackSyncReason.SEEK_SETTLED)
                }
            }
        }
    }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                // Local play/pause intent ONLY (never fires on local buffering!)
                val room = currentWpRoom ?: return
                if (!currentCanControlWp) return
                if (System.currentTimeMillis() < wpSuppressWritesUntilMs) return
                val posSec = exoPlayer.currentPosition.coerceAtLeast(0L) / 1000.0
                if (playWhenReady != room.state.isPlaying) {
                    currentOnLocalWpChange(playWhenReady, posSec)
                }
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                val st = exoPlayer.playbackState
                onPlaybackStateActive(playing || st == Player.STATE_READY || st == Player.STATE_BUFFERING)
                val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
                onUpdatePositionMs(pos)
                if (!playing && !exoPlayer.playWhenReady && exoPlayer.duration > 0L) {
                    onSaveResume(pos / 1000.0, exoPlayer.duration / 1000.0, completionSynced, PlaybackSyncReason.PAUSE)
                }
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int
            ) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                    if (!initialSeekHandled) {
                        initialSeekHandled = true
                    } else {
                        scheduleSeekSettledSync()
                        if (currentWpRoom != null && currentCanControlWp && System.currentTimeMillis() >= wpSuppressWritesUntilMs) {
                            currentOnLocalWpChange(
                                exoPlayer.playWhenReady,
                                newPosition.positionMs.coerceAtLeast(0L) / 1000.0
                            )
                        }
                    }
                }
            }

            override fun onPlaybackStateChanged(state: Int) {
                isBuffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_BUFFERING && currentWpRoom != null) {
                    // Local buffering NEVER pauses the room
                    wpWasBuffering = true
                }
                when (state) {
                    Player.STATE_READY -> {
                        reachedReadyForCandidate = true
                        fallbackNotice = null
                        playerError = null
                        lastErrorDetail = null
                        currentSession.activeCandidate?.let { CinemaClient.recordHostSuccess(it.videoUrl) }
                        durationMs = exoPlayer.duration.coerceAtLeast(0L)
                        positionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                        onPlaybackStateActive(true)
                        // When local buffering finishes in a Watch Party, snap back to current live target position
                        val room = currentWpRoom
                        if (wpWasBuffering && room != null) {
                            wpWasBuffering = false
                            val targetSec = room.state.liveTargetPositionSec(WatchPartyClient.nowServerMs())
                            val localSec = exoPlayer.currentPosition.coerceAtLeast(0L) / 1000.0
                            if (abs(localSec - targetSec) > WATCH_PARTY_DRIFT_TOLERANCE_SECS) {
                                wpSuppressWritesUntilMs = System.currentTimeMillis() + 1000L
                                val dur = exoPlayer.duration.takeIf { it > 0L }
                                val targetMs = (targetSec * 1000.0).toLong().coerceAtLeast(0L).let {
                                    if (dur != null) it.coerceAtMost(dur) else it
                                }
                                exoPlayer.seekTo(targetMs)
                                positionMs = targetMs
                            }
                        }
                    }
                    Player.STATE_ENDED -> {
                        onPlaybackStateActive(false)
                        playbackEnded = true
                        if (!completionSynced && exoPlayer.duration > 0L) {
                            completionSynced = true
                            onSaveResume(exoPlayer.duration / 1000.0, exoPlayer.duration / 1000.0, true, PlaybackSyncReason.COMPLETED)
                        }
                    }
                    Player.STATE_IDLE -> onPlaybackStateActive(false)
                }
            }

            override fun onAudioSessionIdChanged(newSessionId: Int) {
                audioSessionId = newSessionId
            }

            override fun onRenderedFirstFrame() {
                reachedReadyForCandidate = true
                fallbackNotice = null
                playerError = null
                lastErrorDetail = null
                currentSession.activeCandidate?.let { CinemaClient.recordHostSuccess(it.videoUrl) }
            }

            override fun onCues(cueGroup: CueGroup) {
                val txt = cueGroup.cues
                    .mapNotNull { it.text?.toString()?.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()
                    .joinToString("\n")
                embeddedCueText = txt
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                Log.e("ExoPlayerView", "Playback error [${error.errorCodeName}]: ${error.message}", error)
                val detail = "${error.errorCodeName}: ${error.localizedMessage ?: error.message ?: "unknown"}"
                lastErrorDetail = detail
                if (!currentSession.isOffline) {
                    tryNextCandidateOrShowError(detail)
                } else {
                    playerError = "${error.localizedMessage ?: "Stream playback error"} (${error.errorCodeName})"
                    onPlaybackStateActive(false)
                }
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            seekSyncJob?.cancel()
            val posMsNow = exoPlayer.currentPosition.coerceAtLeast(0L)
            val pos = posMsNow / 1000.0
            val dur = exoPlayer.duration.coerceAtLeast(0L) / 1000.0
            onUpdatePositionMs(posMsNow)
            if (dur > 0.0) onSaveResume(pos, dur, completionSynced, PlaybackSyncReason.LEAVE_OR_BG)
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    // Immediate forced sync when app backgrounds (onPause/onStop) or screen locks
    val lifecycleOwner = context as? LifecycleOwner
    DisposableEffect(lifecycleOwner, exoPlayer) {
        val lifecycle = lifecycleOwner?.lifecycle
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                forceResetAllPlayerGestures(restoreSpeed = true, clearPendingTap = true)
                val posMsNow = exoPlayer.currentPosition.coerceAtLeast(0L)
                val durMsNow = exoPlayer.duration.coerceAtLeast(0L)
                onUpdatePositionMs(posMsNow)
                if (durMsNow > 0L) {
                    onSaveResume(posMsNow / 1000.0, durMsNow / 1000.0, completionSynced, PlaybackSyncReason.LEAVE_OR_BG)
                }
            }
        }
        lifecycle?.addObserver(observer)
        onDispose {
            lifecycle?.removeObserver(observer)
        }
    }

    // Keep screen awake at all times while inside the player
    DisposableEffect(activity) {
        val window = activity?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // Fullscreen orientation & immersive mode management
    DisposableEffect(isFullscreen) {
        if (activity != null) {
            val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
            if (isFullscreen) {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                controller.hide(WindowInsetsCompat.Type.systemBars())
                controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            } else {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose {
            if (activity != null && isFullscreen) {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                WindowCompat.getInsetsController(activity.window, activity.window.decorView)
                    .show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    // High-frequency ticker (50ms subtitle overlay + 10s local checkpoint + >=90% completion + 180s periodic cloud sync)
    LaunchedEffect(exoPlayer) {
        var lastLocalSavedAt = System.currentTimeMillis()
        var lastPeriodicSyncAt = System.currentTimeMillis()
        while (true) {
            positionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
            durationMs = exoPlayer.duration.coerceAtLeast(0L)
            val now = System.currentTimeMillis()
            if (durationMs > 0L) {
                if (!completionSynced && (positionMs.toDouble() / durationMs.toDouble()) >= 0.90) {
                    completionSynced = true
                    lastLocalSavedAt = now
                    lastPeriodicSyncAt = now
                    onSaveResume(positionMs / 1000.0, durationMs / 1000.0, true, PlaybackSyncReason.COMPLETED)
                } else if (exoPlayer.isPlaying) {
                    if (now - lastPeriodicSyncAt >= 180_000L && !completionSynced) {
                        lastPeriodicSyncAt = now
                        lastLocalSavedAt = now
                        onSaveResume(positionMs / 1000.0, durationMs / 1000.0, false, PlaybackSyncReason.PERIODIC)
                    } else if (now - lastLocalSavedAt >= 10_000L) {
                        lastLocalSavedAt = now
                        onSaveResume(positionMs / 1000.0, durationMs / 1000.0, false, PlaybackSyncReason.LOCAL_ONLY)
                    }
                }
            }
            delay(50L)
        }
    }

    // Auto-hide MX player controls after 3.5s while playing (only when no sheet is open)
    LaunchedEffect(showControls, isPlaying, activeSheet, isDraggingGesture, isSeekbarScrubbing, isHolding2x, holdSkipUiState) {
        if (showControls && isPlaying && activeSheet == null && !isDraggingGesture && !isSeekbarScrubbing && !isHolding2x && holdSkipUiState == null) {
            delay(3500L)
            showControls = false
        }
    }

    LaunchedEffect(captureToast) {
        if (captureToast != null) {
            delay(4200L)
            captureToast = null
        }
    }

    LaunchedEffect(captureErrorToast) {
        if (captureErrorToast != null) {
            delay(2600L)
            captureErrorToast = null
        }
    }

    // Auto-hide lock unlock button
    LaunchedEffect(showUnlockButton, isLocked) {
        if (showUnlockButton && isLocked) {
            delay(2800L)
            showUnlockButton = false
        }
    }

    LaunchedEffect(feedbackBadge, feedbackBadgeSeq) {
        if (feedbackBadge != null) {
            delay(900L)
            feedbackBadge = null
        }
    }

    LaunchedEffect(playPauseFeedback, playPauseFeedbackSeq) {
        if (playPauseFeedback != null) {
            delay(600L)
            playPauseFeedback = null
        }
    }

    LaunchedEffect(isLocked, activeSheet, isInPipMode) {
        if (isLocked || activeSheet != null || isInPipMode) {
            forceResetAllPlayerGestures(restoreSpeed = true, clearPendingTap = true)
        }
    }

    val isMoviePlayer = session.anime.isMovieDisplay(session.allEpisodes.size.takeIf { it > 0 })

    LaunchedEffect(session.anime.anilistId, session.episode) {
        if (!isMoviePlayer && (session.episode != previousEpisode || (switchingToEp != null && switchingToEp == session.episode))) {
            previousEpisode = session.episode
            switchingToEp = null
            startedEpisodeBanner = session.episode
            edgeFlashTarget = 0.9f
            delay(420L)
            edgeFlashTarget = 0f
            delay(1800L)
            startedEpisodeBanner = null
        }
    }

    LaunchedEffect(switchingToEp) {
        if (switchingToEp != null) {
            delay(9000L)
            switchingToEp = null
        }
    }

    val epIndex = session.allEpisodes.indexOf(session.episode)
    val skipFillerInPlayer = session.hideFiller && session.fillerKinds.values.any {
        it == EpisodeFillerKind.Filler || it == EpisodeFillerKind.Recap
    }
    fun findSteppedEpisode(step: Int): String? {
        if (epIndex < 0) return null
        var i = epIndex + step
        while (i in session.allEpisodes.indices) {
            val tok = session.allEpisodes[i]
            val kind = if (skipFillerInPlayer) AnimeFillerMap.parseEpInt(tok)?.let { session.fillerKinds[it] } else null
            if (kind == EpisodeFillerKind.Filler || kind == EpisodeFillerKind.Recap) {
                i += step
            } else {
                return tok
            }
        }
        return null
    }
    val prevEpLabel = if (!isMoviePlayer) findSteppedEpisode(-1) else null
    val nextEpLabel = if (!isMoviePlayer) findSteppedEpisode(1) else null
    val hasPrev = prevEpLabel != null
    val hasNext = nextEpLabel != null
    val triggerNextWithAnim: () -> Unit = {
        if (nextEpLabel != null) {
            switchingToEp = nextEpLabel
            startedEpisodeBanner = null
            edgeFlashTarget = 0.55f
            onNextEpisode()
        }
    }

    // Auto-Next: works identically for local and online episodes (VM resolves local-first, online fallback).
    LaunchedEffect(playbackEnded) {
        if (playbackEnded && hasNext && playbackControlsAllowed) {
            delay(600L)
            triggerNextWithAnim()
        }
    }
    // Clean pause when an offline->online fallback was blocked (no internet).
    LaunchedEffect(session.pauseNonce) {
        if (session.pauseNonce > 0) {
            switchingToEp = null
            edgeFlashTarget = 0f
            exoPlayer.pause()
        }
    }

    val posSecs = positionMs / 1000.0
    val durSecs = durationMs / 1000.0
    val activeSkip = session.skipSegments.firstOrNull { posSecs >= it.startSecs && posSecs < it.endSecs - 0.5 }
    val nearEnd = hasNext && durSecs > 120.0 && (durSecs - posSecs) in 0.1..20.0
    val activeSkipPrompt: ActiveSkipPrompt? = if (!isInPipMode && !isLocked && playbackControlsAllowed && (activeSkip != null || nearEnd)) {
        when {
            activeSkip?.kind == "op" -> ActiveSkipPrompt(s.skipIntro, false) {
                exoPlayer.seekTo((activeSkip.endSecs * 1000).toLong())
            }
            activeSkip?.kind == "recap" -> ActiveSkipPrompt(s.skipRecap, false) {
                exoPlayer.seekTo((activeSkip.endSecs * 1000).toLong())
            }
            activeSkip?.kind == "ed" && hasNext -> ActiveSkipPrompt("${s.nextEp} $nextEpLabel", true, triggerNextWithAnim)
            activeSkip?.kind == "ed" -> ActiveSkipPrompt(s.skipOutro, false) {
                exoPlayer.seekTo((activeSkip.endSecs * 1000).toLong())
            }
            else -> ActiveSkipPrompt("${s.nextEp} $nextEpLabel", true, triggerNextWithAnim)
        }
    } else null
    val currentSkipPrompt by rememberUpdatedState(activeSkipPrompt)
    val appLayoutDirection = LocalLayoutDirection.current

    // Active Arabic subtitle cue with live delay applied instantly
    val effectiveSubTimeMs = positionMs - session.subDelayMs
    val activeCueText = remember(effectiveSubTimeMs, session.subtitleCues, session.captionsVisible, embeddedCueText) {
        if (!session.captionsVisible) ""
        else if (session.subtitleCues.isNotEmpty()) {
            session.subtitleCues
                .filter { effectiveSubTimeMs >= it.startMs && effectiveSubTimeMs < it.endMs }
                .map { it.text.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .joinToString("\n")
        } else {
            embeddedCueText
        }
    }

    fun triggerCleanSnapshot() {
        if (isCapturingFrame) return
        isCapturingFrame = true
        val posNow = exoPlayer.currentPosition.coerceAtLeast(0L)
        val localPath = if (session.isOffline) candidate?.videoUrl else null
        val subText = if (session.captionsVisible) activeCueText else ""
        uiScope.launch {
            val saved = captureAndSaveCleanFrame(
                context = context,
                playerView = playerViewRef,
                localFilePath = localPath,
                currentPosMs = posNow,
                activeSubtitleText = subText,
                settings = settings,
                title = session.anime.title,
                episode = session.episode
            )
            isCapturingFrame = false
            if (saved != null) {
                captureErrorToast = null
                captureToast = saved
            } else {
                captureErrorToast = s.snapshotFailedToast
            }
        }
    }

    val cfg = LocalConfiguration.current
    val glassOn = LocalLiquidGlassEnabled.current
    val isTabletLandscape = cfg.screenWidthDp >= 600 && cfg.orientation == Configuration.ORIENTATION_LANDSCAPE
    val controlBtnSize = if (isFullscreen || isTabletLandscape) 44.dp else 38.dp

    // MX Player-Inspired Video Viewport (strict physical LTR for timeline, controls, HUD, and gesture zones)
    @Composable
    fun MxVideoViewport(modifier: Modifier) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(
            modifier = modifier
                .background(Color.Black)
                .pointerInput(exoPlayer, session.anime.anilistId, session.episode) {
                    val stateMachine = gestureRuntime.stateMachine
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val changes = event.changes
                            val pressedCount = changes.count { it.pressed }

                            // A. Self-healing failsafe on fresh single-pointer ACTION_DOWN
                            if (pressedCount == 1 && changes.size == 1 && changes[0].pressed && !changes[0].previousPressed) {
                                val isStuck = stateMachine.mode != ActiveGestureMode.IDLE ||
                                    stateMachine.isPrimaryReleased ||
                                    stateMachine.activePointerId != null ||
                                    isHolding2x ||
                                    holdSkipUiState != null ||
                                    isDraggingGesture
                                if (isStuck) {
                                    forceResetAllPlayerGestures(restoreSpeed = true)
                                } else if (abs(currentPlayer.playbackParameters.speed - expectedNormalPlaybackSpeed()) > 0.001f) {
                                    restoreNormalPlaybackSpeedImmediate()
                                }
                                continue
                            }

                            val activeId = stateMachine.activePointerId
                            val activeChange = activeId?.let { id -> changes.firstOrNull { it.id.value == id } }
                            val activePointerLifted = activeId != null && (activeChange == null || !activeChange.pressed)
                            val allPointersUp = pressedCount == 0

                            // B. Unconditional release / cancel handling (runs BEFORE all children)
                            if (activePointerLifted || allPointersUp) {
                                val endedMode = stateMachine.mode
                                val wasActiveGesture = endedMode != ActiveGestureMode.IDLE ||
                                    isHolding2x ||
                                    holdSkipUiState != null ||
                                    isDraggingGesture

                                if (endedMode == ActiveGestureMode.SEEK_DRAG && seekDragTargetMs != null) {
                                    val target = seekDragTargetMs!!
                                    currentPlayer.seekTo(target)
                                    positionMs = target
                                }

                                if (wasActiveGesture) {
                                    activeChange?.consume()
                                    if (allPointersUp) {
                                        changes.forEach { if (!it.pressed) it.consume() }
                                    }
                                }

                                gestureRuntime.holdTimerJob?.cancel()
                                gestureRuntime.holdTimerJob = null
                                isHolding2x = false
                                holdSkipUiState = null
                                isDraggingGesture = false
                                brightnessHud = null
                                volumeHud = null
                                seekDragTargetMs = null
                                seekDragDeltaMs = 0L
                                restoreNormalPlaybackSpeedImmediate()

                                if (allPointersUp) {
                                    if (wasActiveGesture || stateMachine.isPrimaryReleased) {
                                        if (stateMachine.isPrimaryReleased) {
                                            changes.forEach { if (!it.pressed) it.consume() }
                                        }
                                        gestureRuntime.holdSkipTriggered = false
                                        gestureRuntime.isPotentialDoubleTap = false
                                        stateMachine.forceReset()
                                    }
                                    // If !wasActiveGesture && !stateMachine.isPrimaryReleased, leave stateMachine intact
                                    // for Main pass (runs right after in the same event) so clean taps/child clicks work.
                                } else if (activePointerLifted) {
                                    stateMachine.onPrimaryUp()
                                    changes.forEach { ch ->
                                        if (ch.pressed) ch.consume()
                                    }
                                }
                                continue
                            }

                            // C. Strict lockout while active (prevents vertical drags & secondary fingers during 2x/Skip)
                            val modeNow = stateMachine.mode
                            if (modeNow == ActiveGestureMode.SPEED_2X ||
                                modeNow == ActiveGestureMode.HOLD_SKIP ||
                                stateMachine.isPrimaryReleased
                            ) {
                                changes.forEach { it.consume() }
                            } else if (modeNow != ActiveGestureMode.IDLE && activeId != null) {
                                changes.forEach { ch ->
                                    if (ch.id.value != activeId) ch.consume()
                                }
                            }
                        }
                    }
                }
                .pointerInput(exoPlayer, session.anime.anilistId, session.episode) {
                    coroutineScope {
                        val gestureScope = this
                        val stateMachine = gestureRuntime.stateMachine
                        val doubleTapWindowMs = viewConfiguration.doubleTapTimeoutMillis.coerceIn(220L, 300L)
                        val touchSlop = viewConfiguration.touchSlop

                        fun handleSingleTap() {
                            if (currentActiveSheet != null) {
                                activeSheet = null
                            } else if (currentIsLocked) {
                                showUnlockButton = !showUnlockButton
                            } else {
                                showControls = !showControls
                            }
                        }

                        fun handleDoubleTap(zone: PlayerTouchZone) {
                            if (currentIsLocked || currentActiveSheet != null || !currentPlaybackControlsAllowed) return
                            when (zone) {
                                PlayerTouchZone.LEFT -> seekByDelta(-10_000L)
                                PlayerTouchZone.RIGHT -> seekByDelta(10_000L)
                                PlayerTouchZone.CENTER -> {
                                    val willPlay = !currentPlayer.isPlaying
                                    if (willPlay) currentPlayer.play() else currentPlayer.pause()
                                    playPauseFeedback = willPlay
                                    playPauseFeedbackSeq++
                                }
                            }
                        }

                        fun applyDrag(
                            mode: ActiveGestureMode,
                            dxFromOrigin: Float,
                            dyFromOrigin: Float,
                            viewportW: Float,
                            viewportH: Float,
                            initBrightness: Float,
                            initVolumeFrac: Float,
                            initSeekMs: Long
                        ) {
                            val h = viewportH.coerceAtLeast(240f)
                            val w = viewportW.coerceAtLeast(320f)
                            when (mode) {
                                ActiveGestureMode.BRIGHTNESS_DRAG -> {
                                    val next = (initBrightness - (dyFromOrigin / (h * 0.72f))).coerceIn(0.02f, 1f)
                                    brightnessHud = next
                                    activity?.window?.let { win ->
                                        val lp = win.attributes
                                        lp.screenBrightness = next
                                        win.attributes = lp
                                    }
                                }
                                ActiveGestureMode.VOLUME_DRAG -> {
                                    val next = (initVolumeFrac - (dyFromOrigin / (h * 0.72f))).coerceIn(0f, 1f)
                                    volumeHud = next
                                    audioManager?.let { am ->
                                        val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                        val targetVol = (next * maxVol).toInt().coerceIn(0, maxVol)
                                        am.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0)
                                    }
                                }
                                ActiveGestureMode.SEEK_DRAG -> {
                                    val dur = currentPlayer.duration.takeIf { it > 0L } ?: currentDurationMs.coerceAtLeast(0L)
                                    if (dur > 0L) {
                                        val deltaMs = ((dxFromOrigin / w) * 90_000f).toLong()
                                        val target = (initSeekMs + deltaMs).coerceIn(0L, dur)
                                        seekDragDeltaMs = target - initSeekMs
                                        seekDragTargetMs = target
                                    }
                                }
                                else -> Unit
                            }
                        }

                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Main)
                                val changes = event.changes
                                val pressedCount = changes.count { it.pressed }
                                val activeId = stateMachine.activePointerId

                                // A. Fresh single-pointer DOWN
                                if (activeId == null) {
                                    if (pressedCount == 1 &&
                                        changes.size == 1 &&
                                        changes[0].pressed &&
                                        !changes[0].previousPressed &&
                                        !changes[0].isConsumed
                                    ) {
                                        val down = changes[0]
                                        gestureRuntime.pendingSingleTapJob?.cancel()
                                        gestureRuntime.pendingSingleTapJob = null
                                        gestureRuntime.holdTimerJob?.cancel()
                                        gestureRuntime.holdTimerJob = null
                                        gestureRuntime.holdSkipTriggered = false

                                        val nowDown = System.currentTimeMillis()
                                        val downZone = classifyHorizontalZone(down.position.x, size.width.toFloat())
                                        gestureRuntime.isPotentialDoubleTap =
                                            (nowDown - gestureRuntime.lastTapTimeMs) <= doubleTapWindowMs &&
                                                gestureRuntime.lastTapZone == downZone

                                        val gen = stateMachine.onPrimaryDown(
                                            pointerId = down.id.value,
                                            x = down.position.x,
                                            y = down.position.y,
                                            viewportWidth = size.width.toFloat(),
                                            canControlPlayback = currentPlaybackControlsAllowed,
                                            isLockedOrSheetOpen = currentIsLocked || currentActiveSheet != null,
                                            hasActiveSkipPrompt = currentSkipPrompt != null
                                        )

                                        gestureRuntime.initialBrightness = activity?.window?.attributes?.screenBrightness?.let {
                                            if (it < 0f) 0.5f else it.coerceIn(0.05f, 1f)
                                        } ?: 0.5f
                                        val maxVol = audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)?.coerceAtLeast(1) ?: 15
                                        val curVol = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: (maxVol / 2)
                                        gestureRuntime.initialVolumeFrac = curVol.toFloat() / maxVol.toFloat()
                                        gestureRuntime.initialSeekMs = currentPlayer.currentPosition.coerceAtLeast(0L)
                                        gestureRuntime.dragOrigin = Offset.Zero

                                        gestureRuntime.holdTimerJob = when (stateMachine.scheduledHoldKind()) {
                                            ScheduledHoldKind.SPEED_2X -> gestureScope.launch {
                                                delay(HOLD_2X_DELAY_MS)
                                                if (stateMachine.tryActivateHold2x(gen)) {
                                                    isHolding2x = true
                                                    currentPlayer.playbackParameters = PlaybackParameters(2.0f)
                                                    if (!currentPlayer.isPlaying) currentPlayer.play()
                                                }
                                            }
                                            ScheduledHoldKind.HOLD_SKIP -> gestureScope.launch {
                                                delay(HOLD_SKIP_ENGAGE_DELAY_MS)
                                                val startPrompt = currentSkipPrompt ?: return@launch
                                                if (!stateMachine.tryActivateHoldSkip(gen)) return@launch
                                                val fillStartMs = System.currentTimeMillis()
                                                holdSkipUiState = HoldSkipUiState(
                                                    progress = 0f,
                                                    side = downZone,
                                                    label = startPrompt.label,
                                                    isNextAction = startPrompt.isNextAction
                                                )
                                                while (stateMachine.isCurrentGeneration(gen) &&
                                                    stateMachine.mode == ActiveGestureMode.HOLD_SKIP
                                                ) {
                                                    delay(16L)
                                                    if (!stateMachine.isCurrentGeneration(gen) ||
                                                        stateMachine.mode != ActiveGestureMode.HOLD_SKIP
                                                    ) {
                                                        break
                                                    }
                                                    val activePrompt = currentSkipPrompt
                                                    if (activePrompt == null || currentIsLocked || currentActiveSheet != null) {
                                                        holdSkipUiState = null
                                                        break
                                                    }
                                                    val elapsed = (System.currentTimeMillis() - fillStartMs).coerceAtLeast(0L)
                                                    val progress = (elapsed.toFloat() / HOLD_SKIP_FILL_DURATION_MS.toFloat()).coerceIn(0f, 1f)
                                                    if (progress >= 1f) {
                                                        gestureRuntime.holdSkipTriggered = true
                                                        holdSkipUiState = null
                                                        activePrompt.onTrigger()
                                                        break
                                                    }
                                                    holdSkipUiState = HoldSkipUiState(
                                                        progress = progress,
                                                        side = downZone,
                                                        label = activePrompt.label,
                                                        isNextAction = activePrompt.isNextAction
                                                    )
                                                }
                                                if (stateMachine.isCurrentGeneration(gen)) {
                                                    holdSkipUiState = null
                                                }
                                            }
                                            ScheduledHoldKind.NONE -> null
                                        }
                                    }
                                    continue
                                }

                                // B. Ongoing events when activeId != null
                                if (pressedCount == 0) {
                                    val primaryChange = changes.firstOrNull { it.id.value == activeId }
                                    val primaryReleasedNormally = primaryChange != null && !primaryChange.isConsumed
                                    val pureTap = stateMachine.wasPureTapCandidate()
                                    val downZone = stateMachine.downZone
                                    val wasDoubleTap = gestureRuntime.isPotentialDoubleTap
                                    val skipTriggered = gestureRuntime.holdSkipTriggered

                                    forceResetAllPlayerGestures(restoreSpeed = true)

                                    if (pureTap && primaryReleasedNormally && !skipTriggered) {
                                        if (wasDoubleTap) {
                                            gestureRuntime.lastTapTimeMs = 0L
                                            gestureRuntime.lastTapZone = null
                                            handleDoubleTap(downZone)
                                        } else if (currentActiveSheet != null || currentIsLocked || !currentPlaybackControlsAllowed) {
                                            gestureRuntime.lastTapTimeMs = 0L
                                            gestureRuntime.lastTapZone = null
                                            handleSingleTap()
                                        } else {
                                            gestureRuntime.lastTapTimeMs = System.currentTimeMillis()
                                            gestureRuntime.lastTapZone = downZone
                                            gestureRuntime.pendingSingleTapJob = gestureScope.launch {
                                                delay(doubleTapWindowMs)
                                                gestureRuntime.lastTapTimeMs = 0L
                                                gestureRuntime.lastTapZone = null
                                                handleSingleTap()
                                            }
                                        }
                                    }
                                } else if (stateMachine.shouldProcessPointerMove(activeId)) {
                                    val primaryChange = changes.firstOrNull { it.id.value == activeId }
                                    if (primaryChange == null || !primaryChange.pressed) continue
                                    val pos = primaryChange.position
                                    val dx = pos.x - stateMachine.downX
                                    val dy = pos.y - stateMachine.downY
                                    when (stateMachine.mode) {
                                        ActiveGestureMode.SPEED_2X,
                                        ActiveGestureMode.HOLD_SKIP -> {
                                            // Strict lockout: swallow vertical/horizontal moves while holding 2x or Skip
                                            primaryChange.consume()
                                        }
                                        ActiveGestureMode.IDLE -> {
                                            if (!primaryChange.isConsumed && (dx * dx + dy * dy) >= (touchSlop * touchSlop)) {
                                                gestureRuntime.holdTimerJob?.cancel()
                                                gestureRuntime.holdTimerJob = null
                                                val entered = stateMachine.tryStartDrag(
                                                    pointerId = activeId,
                                                    dx = dx,
                                                    dy = dy,
                                                    touchSlop = touchSlop
                                                )
                                                if (entered != ActiveGestureMode.IDLE) {
                                                    isDraggingGesture = true
                                                    gestureRuntime.dragOrigin = pos
                                                    primaryChange.consume()
                                                    applyDrag(
                                                        mode = entered,
                                                        dxFromOrigin = 0f,
                                                        dyFromOrigin = 0f,
                                                        viewportW = size.width.toFloat(),
                                                        viewportH = size.height.toFloat(),
                                                        initBrightness = gestureRuntime.initialBrightness,
                                                        initVolumeFrac = gestureRuntime.initialVolumeFrac,
                                                        initSeekMs = gestureRuntime.initialSeekMs
                                                    )
                                                }
                                            }
                                        }
                                        ActiveGestureMode.BRIGHTNESS_DRAG,
                                        ActiveGestureMode.VOLUME_DRAG,
                                        ActiveGestureMode.SEEK_DRAG -> {
                                            primaryChange.consume()
                                            applyDrag(
                                                mode = stateMachine.mode,
                                                dxFromOrigin = pos.x - gestureRuntime.dragOrigin.x,
                                                dyFromOrigin = pos.y - gestureRuntime.dragOrigin.y,
                                                viewportW = size.width.toFloat(),
                                                viewportH = size.height.toFloat(),
                                                initBrightness = gestureRuntime.initialBrightness,
                                                initVolumeFrac = gestureRuntime.initialVolumeFrac,
                                                initSeekMs = gestureRuntime.initialSeekMs
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
        ) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        useController = false
                        isClickable = false
                        isFocusable = false
                        subtitleView?.visibility = android.view.View.GONE
                        keepScreenOn = true
                        resizeMode = currentResizeMode
                        layoutParams = FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        player = exoPlayer
                    }.also { playerViewRef = it }
                },
                update = { pv ->
                    playerViewRef = pv
                    if (pv.player !== exoPlayer) pv.player = exoPlayer
                    if (pv.resizeMode != currentResizeMode) pv.resizeMode = currentResizeMode
                },
                onRelease = { pv ->
                    if (playerViewRef === pv) playerViewRef = null
                    pv.player = null
                },
                modifier = Modifier.fillMaxSize()
            )

            // Backgroundless (by default) Arabic Subtitle Overlay with crisp black stroke/outline
            if (activeCueText.isNotBlank()) {
                val baseMargin = settings.subBottomMarginDp.coerceIn(8f, 96f)
                val bottomPad = if (showControls && !isLocked) (baseMargin + 72f).dp else baseMargin.dp
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(start = 18.dp, end = 18.dp, bottom = bottomPad)
                ) {
                    SubtitleOverlayText(
                        text = activeCueText,
                        settings = settings
                    )
                }
            }

            // MX Player Brightness Vertical HUD (appears on physical right side during physical left-side vertical drag)
            if (!isInPipMode) {
            brightnessHud?.let { level ->
                MxVerticalMeterHud(
                    icon = Icons.Default.Brightness6,
                    fraction = level,
                    label = "${(level * 100).toInt()}%",
                    accent = Color(0xFFFBBF24),
                    modifier = Modifier
                        .align(AbsoluteAlignment.CenterRight)
                        .padding(end = 24.dp)
                )
            }

            // MX Player Volume Vertical HUD (appears on physical left side during physical right-side vertical drag)
            volumeHud?.let { level ->
                MxVerticalMeterHud(
                    icon = Icons.AutoMirrored.Filled.VolumeUp,
                    fraction = level,
                    label = "${(level * 100).toInt()}%",
                    accent = AniColors.AccentHover,
                    modifier = Modifier
                        .align(AbsoluteAlignment.CenterLeft)
                        .padding(start = 24.dp)
                )
            }

            // Center Double-Tap Play / Pause Feedback Icon Animation
            var lastPlayPauseState by remember { mutableStateOf(true) }
            if (playPauseFeedback != null) {
                lastPlayPauseState = playPauseFeedback == true
            }
            AnimatedVisibility(
                visible = playPauseFeedback != null,
                enter = fadeIn(tween(110)) + scaleIn(
                    initialScale = 0.72f,
                    animationSpec = spring(dampingRatio = 0.68f, stiffness = Spring.StiffnessMediumLow)
                ),
                exit = fadeOut(tween(220)) + scaleOut(
                    targetScale = 1.18f,
                    animationSpec = tween(220)
                ),
                modifier = Modifier.align(Alignment.Center)
            ) {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(Color(0xAA090D16))
                        .border(1.5.dp, Color.White.copy(alpha = 0.28f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (lastPlayPauseState) Icons.Default.PlayArrow else Icons.Default.Pause,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(38.dp)
                    )
                }
            }

            // MX Player Horizontal Scrubbing Seek HUD
            seekDragTargetMs?.let { targetMs ->
                val deltaSec = seekDragDeltaMs / 1000
                val deltaSign = if (deltaSec >= 0) "+" else "-"
                val deltaAbs = abs(deltaSec)
                val deltaFormatted = "%s%02d:%02d".format(deltaSign, deltaAbs / 60, deltaAbs % 60)
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .background(Color(0xCC090B10), RoundedCornerShape(AniRadii.Card))
                        .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(AniRadii.Card))
                        .padding(horizontal = 22.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        formatTimeMmSs(targetMs / 1000.0),
                        color = Color.White,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 24.sp
                    )
                    Text(
                        "[$deltaFormatted]",
                        color = AniColors.AccentHover,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                }
            }
            }

            // Hold-2x Speed indicator
            if (edgeFlashAlpha > 0.01f) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .border(3.dp, AniColors.AccentHover.copy(alpha = edgeFlashAlpha * 0.85f))
                        .background(AniColors.Accent.copy(alpha = edgeFlashAlpha * 0.14f))
                )
            }

            // Watch Party Floating Toast Alert (e.g. Guest "انتظروني" ping shown to host)
            AnimatedVisibility(
                visible = captureToast != null || !captureErrorToast.isNullOrBlank(),
                enter = fadeIn(tween(180)) + slideInVertically(tween(220)) { -it / 2 },
                exit = fadeOut(tween(220)) + slideOutVertically(tween(200)) { -it / 2 },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 18.dp, start = 16.dp, end = 16.dp)
            ) {
                val saved = captureToast
                val errMsg = captureErrorToast
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(AniRadii.Card))
                        .background(Color(0xF00B111E))
                        .border(
                            1.2.dp,
                            if (saved != null) AniColors.AccentHover else AniColors.ErrorText,
                            RoundedCornerShape(AniRadii.Card)
                        )
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Icon(
                        Icons.Rounded.PhotoCamera,
                        contentDescription = null,
                        tint = if (saved != null) AniColors.AccentHover else AniColors.ErrorText,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = if (saved != null) s.snapshotSavedToast else errMsg.orEmpty(),
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (saved != null) {
                        Text(
                            text = s.shareAction,
                            color = AniColors.OnAccent,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(AniRadii.Pill))
                                .background(AniColors.Accent)
                                .clickable {
                                    shareImageUri(context, saved.uri, session.anime.title)
                                }
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = !watchPartyToast.isNullOrBlank(),
                enter = fadeIn(tween(180)) + slideInVertically(tween(220)) { -it / 2 },
                exit = fadeOut(tween(220)) + slideOutVertically(tween(200)) { -it / 2 },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 18.dp, start = 16.dp, end = 16.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(AniRadii.Card))
                        .background(Color(0xF00B111E))
                        .border(1.5.dp, AniColors.AccentHover, RoundedCornerShape(AniRadii.Card))
                        .padding(horizontal = 16.dp, vertical = 9.dp)
                ) {
                    Icon(
                        Icons.Rounded.NotificationsActive,
                        contentDescription = null,
                        tint = AniColors.AccentHover,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = watchPartyToast.orEmpty(),
                        color = Color.White,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 13.5.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Next Episode Transition Animation Overlay (Tap -> Resolving -> Episode Started)
            AnimatedVisibility(
                visible = switchingToEp != null || startedEpisodeBanner != null,
                enter = fadeIn(tween(220)) +
                    scaleIn(
                        initialScale = 0.86f,
                        animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium)
                    ) +
                    slideInVertically(tween(240)) { -it / 2 },
                exit = fadeOut(tween(280)) + slideOutVertically(tween(260)) { -it / 2 },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 18.dp)
            ) {
                val started = startedEpisodeBanner != null
                val epNum = startedEpisodeBanner ?: switchingToEp.orEmpty()
                val accentBorder = if (started) AniColors.BadgeArabic else AniColors.AccentHover
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(AniRadii.Card))
                        .background(Color(0xEC090D16))
                        .border(1.5.dp, accentBorder, RoundedCornerShape(AniRadii.Card))
                        .padding(horizontal = 16.dp, vertical = 9.dp)
                ) {
                    if (!started) {
                        CircularProgressIndicator(
                            color = AniColors.AccentHover,
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(16.dp)
                        )
                    } else {
                        Icon(
                            Icons.Default.SkipNext,
                            contentDescription = null,
                            tint = AniColors.BadgeArabic,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Text(
                        text = when {
                            isMoviePlayer -> session.anime.title
                            started && session.anime.isSeries() -> "${s.episodeStarted} · $epNum"
                            started -> "${s.episodeStarted} · ${s.episodeShort} $epNum"
                            session.anime.isSeries() -> "${s.startingEpisode} $epNum..."
                            else -> "${s.startingEpisode} $epNum..."
                        },
                        color = Color.White,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 13.5.sp
                    )
                }
            }

            if (!isInPipMode) {
                holdSkipUiState?.let { holdState ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 14.dp)
                            .clearAndSetSemantics {}
                            .clip(RoundedCornerShape(AniRadii.Card))
                            .background(Color(0xE0090D16))
                            .border(1.dp, AniColors.AccentHover.copy(alpha = 0.6f), RoundedCornerShape(AniRadii.Card))
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        CircularProgressIndicator(
                            progress = { holdState.progress },
                            color = AniColors.AccentHover,
                            trackColor = Color.White.copy(alpha = 0.22f),
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(holdState.label, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        if (holdState.isNextAction) {
                            Icon(
                                Icons.Rounded.SkipNext,
                                contentDescription = null,
                                tint = AniColors.AccentHover,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                }
            }

            if (isHolding2x) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 14.dp)
                        .clearAndSetSemantics {}
                        .background(AniColors.Accent.copy(alpha = 0.92f), RoundedCornerShape(AniRadii.Card))
                        .padding(horizontal = 14.dp, vertical = 5.dp)
                ) {
                    Text("2.0×", color = AniColors.OnAccent, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Icon(
                        Icons.Rounded.FastForward,
                        contentDescription = null,
                        tint = AniColors.OnAccent,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            // Top-area Double-tap Seek / Aspect-ratio feedback pill (unobstructive Liquid Glass pill)
            var lastRenderedFeedback by remember { mutableStateOf<PlayerFeedbackBadge?>(null) }
            if (feedbackBadge != null) {
                lastRenderedFeedback = feedbackBadge
            }
            AnimatedVisibility(
                visible = feedbackBadge != null,
                enter = fadeIn(tween(180)) +
                    slideInVertically(tween(220)) { -it / 2 } +
                    scaleIn(
                        initialScale = 0.92f,
                        animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMedium)
                    ),
                exit = fadeOut(tween(190)) + slideOutVertically(tween(190)) { -it / 2 },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = if (isHolding2x) 54.dp else 16.dp)
            ) {
                val activeBadge = feedbackBadge ?: lastRenderedFeedback
                if (activeBadge != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .liquidGlassSurface(
                                tier = GlassTier.Chrome,
                                shape = RoundedCornerShape(AniRadii.Card),
                                solidFill = Color(0xD8090D16),
                                solidBorder = Color.White.copy(alpha = 0.16f)
                            )
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        when (activeBadge) {
                            is PlayerFeedbackBadge.Seek -> {
                                val forward = activeBadge.deltaSecs >= 0
                                val label = if (forward) "+${activeBadge.deltaSecs}s" else "${activeBadge.deltaSecs}s"
                                if (!forward) {
                                    Icon(
                                        Icons.Rounded.Replay10,
                                        contentDescription = null,
                                        tint = AniColors.AccentHover,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                Text(
                                    text = label,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp
                                )
                                if (forward) {
                                    Icon(
                                        Icons.Rounded.Forward10,
                                        contentDescription = null,
                                        tint = AniColors.AccentHover,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            is PlayerFeedbackBadge.AspectRatio -> {
                                Icon(
                                    Icons.Rounded.AspectRatio,
                                    contentDescription = null,
                                    tint = AniColors.AccentHover,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = activeBadge.label,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.5.sp
                                )
                            }
                        }
                    }
                }
            }

            // Buffering spinner + subtle failover notice
            if (isBuffering && playerError == null) {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(
                        color = AniColors.AccentHover,
                        strokeWidth = 3.dp,
                        modifier = Modifier.size(44.dp)
                    )
                    if (!fallbackNotice.isNullOrBlank()) {
                        Text(
                            fallbackNotice!!,
                            color = AniColors.TextPrimary,
                            fontSize = 12.sp,
                            modifier = Modifier
                                .background(AniColors.BgSurface.copy(alpha = 0.88f), RoundedCornerShape(AniRadii.Pill))
                                .border(1.dp, AniColors.BorderSubtle, RoundedCornerShape(AniRadii.Pill))
                                .padding(horizontal = 12.dp, vertical = 5.dp)
                        )
                    }
                }
            }

            // Error overlay
            if (playerError != null) {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .widthIn(max = 360.dp)
                        .padding(horizontal = 20.dp)
                        .background(AniColors.BgSurface.copy(alpha = 0.94f), RoundedCornerShape(AniRadii.Card))
                        .border(1.dp, AniColors.Accent, RoundedCornerShape(AniRadii.Card))
                        .padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(playerError!!, color = AniColors.ErrorText, fontSize = 13.sp, textAlign = TextAlign.Center)
                    if (!lastErrorDetail.isNullOrBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            lastErrorDetail!!,
                            color = AniColors.TextSecondary,
                            fontSize = 11.sp,
                            textAlign = TextAlign.Center,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            s.retryPlayback,
                            color = AniColors.OnAccent,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(AniColors.Accent)
                                .clickable {
                                    failedIndices.clear()
                                    playerError = null
                                    lastErrorDetail = null
                                    fallbackNotice = null
                                    onRetryPlayback()
                                }
                                .padding(horizontal = 14.dp, vertical = 7.dp)
                        )
                        if (session.candidates.size > 1) {
                            Text(
                                s.switchServer,
                                color = AniColors.TextPrimary,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(AniColors.BgElevated)
                                    .border(1.dp, AniColors.BorderSubtle, RoundedCornerShape(8.dp))
                                    .clickable { activeSheet = PlayerSheet.Sources }
                                    .padding(horizontal = 14.dp, vertical = 7.dp)
                            )
                        }
                    }
                }
            }

            // Floating Skip Intro / Recap / Outro / Next Episode Pill (with real-time hold-to-skip fill)
            activeSkipPrompt?.let { prompt ->
                val holdFillProgress = holdSkipUiState?.progress?.coerceIn(0f, 1f) ?: 0f
                Box(
                    modifier = Modifier
                        .align(AbsoluteAlignment.BottomRight)
                        .padding(end = 16.dp, bottom = if (showControls) 84.dp else 22.dp)
                        .clip(RoundedCornerShape(AniRadii.Card))
                        .background(AniColors.Accent.copy(alpha = 0.90f))
                        .border(1.dp, Color.White.copy(alpha = 0.35f), RoundedCornerShape(AniRadii.Card))
                        .clickable { prompt.onTrigger() }
                ) {
                    if (holdFillProgress > 0f) {
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(holdFillProgress)
                                    .fillMaxHeight()
                                    .background(Color.White.copy(alpha = 0.26f))
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Text(prompt.label, color = AniColors.OnAccent, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        if (prompt.isNextAction) {
                            Icon(
                                Icons.Rounded.SkipNext,
                                contentDescription = null,
                                tint = AniColors.OnAccent,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                }
            }

            // MX Player Screen-Lock Floating Unlock Button
            AnimatedVisibility(
                visible = !isInPipMode && isLocked && showUnlockButton,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .then(if (isFullscreen) Modifier.windowInsetsPadding(WindowInsets.displayCutout) else Modifier)
                    .padding(16.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(AniRadii.Card))
                        .background(Color(0xCC090B10))
                        .border(1.dp, AniColors.AccentHover, RoundedCornerShape(AniRadii.Card))
                        .clickable {
                            isLocked = false
                            showUnlockButton = false
                            showControls = true
                        }
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Icon(Icons.Default.LockOpen, null, tint = AniColors.AccentHover, modifier = Modifier.size(20.dp))
                    Text(s.screenLocked, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }

            // Sleek Gradient-Based Player Controls Overlay
            AnimatedVisibility(
                visible = !isInPipMode && showControls && !isLocked && activeSheet == null,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.fillMaxSize()
            ) {
                val theme = LocalAppTheme.current
                val safeControlsMod = if (isFullscreen) {
                    Modifier.windowInsetsPadding(WindowInsets.displayCutout)
                } else {
                    Modifier
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0.0f to Color(0xBA000000),
                                0.24f to Color(0x3D000000),
                                0.34f to Color.Transparent,
                                0.66f to Color.Transparent,
                                0.78f to Color(0x52000000),
                                1.0f to Color(0xCF000000)
                            )
                        )
                ) {
                    // Clean Top Bar (Unboxed, breathes with edge vignette)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.TopCenter)
                            .then(safeControlsMod)
                            .padding(
                                horizontal = if (isFullscreen) 14.dp else 6.dp,
                                vertical = if (isFullscreen) 10.dp else 4.dp
                            ),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = {
                                val curPos = exoPlayer.currentPosition.coerceAtLeast(0L)
                                val curDur = exoPlayer.duration.coerceAtLeast(0L)
                                onUpdatePositionMs(curPos)
                                if (curDur > 0L) {
                                    onSaveResume(
                                        curPos / 1000.0,
                                        curDur / 1000.0,
                                        completionSynced,
                                        PlaybackSyncReason.LEAVE_OR_BG
                                    )
                                }
                                onBack()
                            },
                            modifier = Modifier.size(controlBtnSize)
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, tint = Color.White)
                        }
                        Spacer(Modifier.width(4.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                session.anime.title,
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = if (isFullscreen) 15.5.sp else 13.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val headerEpTag = when {
                                isMoviePlayer -> s.fullMovie
                                session.anime.isSeries() -> session.episode
                                else -> "${s.episodeShort} ${session.episode}"
                            }
                            val qTag = candidate?.quality?.takeIf { it.isNotBlank() }
                            val offTag = if (session.isOffline) s.offlineReady else null
                            val subTitleLine = listOfNotNull(headerEpTag, qTag, offTag).joinToString(" · ")
                            Text(
                                subTitleLine,
                                color = Color(0xFFD1D5DB),
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        if (isFullscreen) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                if (!isMoviePlayer && session.allEpisodes.size > 1 && playbackControlsAllowed) {
                                    IconButton(
                                        onClick = { activeSheet = PlayerSheet.Episodes },
                                        modifier = Modifier.size(controlBtnSize)
                                    ) {
                                        Icon(
                                            Icons.Default.VideoLibrary,
                                            contentDescription = s.episodesShort,
                                            tint = Color.White,
                                            modifier = Modifier.size(21.dp)
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { triggerCleanSnapshot() },
                                    enabled = !isCapturingFrame,
                                    modifier = Modifier.size(controlBtnSize)
                                ) {
                                    Icon(
                                        Icons.Rounded.PhotoCamera,
                                        contentDescription = s.cleanSnapshot,
                                        tint = if (isCapturingFrame) Color.White.copy(alpha = 0.45f) else Color.White,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { openBookmarkQuickSave() },
                                    modifier = Modifier.size(controlBtnSize)
                                ) {
                                    Icon(
                                        Icons.Rounded.BookmarkAdd,
                                        contentDescription = s.saveMoment,
                                        tint = Color.White,
                                        modifier = Modifier.size(21.dp)
                                    )
                                }
                                if (!session.isOffline) {
                                    IconButton(
                                        onClick = onDownloadCurrent,
                                        modifier = Modifier.size(controlBtnSize)
                                    ) {
                                        Icon(
                                            Icons.Default.Download,
                                            contentDescription = s.download,
                                            tint = Color.White,
                                            modifier = Modifier.size(21.dp)
                                        )
                                    }
                                }
                            }
                        } else {
                            IconButton(
                                onClick = { triggerCleanSnapshot() },
                                enabled = !isCapturingFrame,
                                modifier = Modifier.size(controlBtnSize)
                            ) {
                                Icon(
                                    Icons.Rounded.PhotoCamera,
                                    contentDescription = s.cleanSnapshot,
                                    tint = if (isCapturingFrame) Color.White.copy(alpha = 0.45f) else Color.White,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                            IconButton(
                                onClick = { activeSheet = PlayerSheet.Subtitles },
                                modifier = Modifier.size(controlBtnSize)
                            ) {
                                Icon(
                                    if (session.captionsVisible) Icons.Default.ClosedCaption else Icons.Default.ClosedCaptionDisabled,
                                    contentDescription = s.subtitlesShort,
                                    tint = if (session.captionsVisible) AniColors.AccentHover else Color(0xFFCBD5E1),
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Box {
                                IconButton(
                                    onClick = { showPortraitMoreMenu = true },
                                    modifier = Modifier.size(controlBtnSize)
                                ) {
                                    Icon(Icons.Default.MoreVert, contentDescription = s.moreOptions, tint = Color.White, modifier = Modifier.size(20.dp))
                                }
                                DropdownMenu(
                                    expanded = showPortraitMoreMenu,
                                    onDismissRequest = { showPortraitMoreMenu = false },
                                    containerColor = AniColors.BgElevated
                                ) {
                                    CompositionLocalProvider(LocalLayoutDirection provides appLayoutDirection) {
                                    if (playbackControlsAllowed) {
                                        DropdownMenuItem(
                                            text = { Text("${s.playbackSpeed} (${session.playbackSpeed}×)", color = AniColors.TextPrimary, fontSize = 13.sp) },
                                            leadingIcon = { Icon(Icons.Default.Speed, null, tint = AniColors.TextPrimary, modifier = Modifier.size(18.dp)) },
                                            onClick = { showPortraitMoreMenu = false; activeSheet = PlayerSheet.Speed }
                                        )
                                    }
                                    if (!session.isOffline && session.candidates.isNotEmpty()) {
                                        DropdownMenuItem(
                                            text = { Text("${s.sourcesShort} (${session.candidates.size})", color = AniColors.TextPrimary, fontSize = 13.sp) },
                                            leadingIcon = { Icon(Icons.Default.Hd, null, tint = AniColors.TextPrimary, modifier = Modifier.size(18.dp)) },
                                            onClick = { showPortraitMoreMenu = false; activeSheet = PlayerSheet.Sources }
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text(s.displayAndAudio, color = AniColors.TextPrimary, fontSize = 13.sp) },
                                        leadingIcon = { Icon(Icons.Default.AspectRatio, null, tint = AniColors.TextPrimary, modifier = Modifier.size(18.dp)) },
                                        onClick = { showPortraitMoreMenu = false; activeSheet = PlayerSheet.DisplayAudio }
                                    )
                                    DropdownMenuItem(
                                        text = { Text(s.saveMoment, color = AniColors.TextPrimary, fontSize = 13.sp) },
                                        leadingIcon = { Icon(Icons.Rounded.BookmarkAdd, null, tint = AniColors.TextPrimary, modifier = Modifier.size(18.dp)) },
                                        onClick = { showPortraitMoreMenu = false; openBookmarkQuickSave() }
                                    )
                                    if (!session.isOffline) {
                                        DropdownMenuItem(
                                            text = { Text(s.download, color = AniColors.TextPrimary, fontSize = 13.sp) },
                                            leadingIcon = { Icon(Icons.Default.Download, null, tint = AniColors.TextPrimary, modifier = Modifier.size(18.dp)) },
                                            onClick = { showPortraitMoreMenu = false; onDownloadCurrent() }
                                        )
                                    }
                                    }
                                }
                            }
                        }
                    }

                    // Symmetrical Center Controls: Rewind 10s | Sleek Translucent Play/Pause | Forward 10s
                    if (playbackControlsAllowed) {
                        Row(
                            modifier = Modifier.align(Alignment.Center),
                            horizontalArrangement = Arrangement.spacedBy(if (isFullscreen) 32.dp else 22.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(if (isFullscreen) 48.dp else 42.dp)
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.28f))
                                    .liquidClickable { seekByDelta(-10_000L) },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Rounded.Replay10,
                                    contentDescription = "-10s",
                                    tint = Color.White,
                                    modifier = Modifier.size(if (isFullscreen) 28.dp else 24.dp)
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .size(if (isFullscreen) 60.dp else 52.dp)
                                    .clip(CircleShape)
                                    .background(if (theme.isOledBlack) Color(0x99060608) else Color(0x6E0B101C))
                                    .background(
                                        if (theme.isOledBlack) Color(0xFFA1A1AA).copy(alpha = if (glassOn) 0.16f else 0.12f)
                                        else theme.primaryAccent.copy(alpha = if (glassOn) 0.24f else 0.30f)
                                    )
                                    .border(1.dp, Color.White.copy(alpha = if (theme.isOledBlack) 0.32f else 0.28f), CircleShape)
                                    .liquidClickable {
                                        if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(if (isFullscreen) 34.dp else 30.dp)
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .size(if (isFullscreen) 48.dp else 42.dp)
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.28f))
                                    .liquidClickable { seekByDelta(10_000L) },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Rounded.Forward10,
                                    contentDescription = "+10s",
                                    tint = Color.White,
                                    modifier = Modifier.size(if (isFullscreen) 28.dp else 24.dp)
                                )
                            }
                        }
                    } else {
                        // Guest synced-to-host center pill + quick "انتظروني" button
                        Column(
                            modifier = Modifier.align(Alignment.Center),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = s.watchPartyHostControlsOnly,
                                color = Color(0xFFE2E8F0),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(AniRadii.Card))
                                    .background(Color(0xB8090B10))
                                    .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(AniRadii.Card))
                                    .padding(horizontal = 12.dp, vertical = 5.dp)
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(AniRadii.Card))
                                    .background(AniColors.Accent)
                                    .border(1.dp, Color.White.copy(alpha = 0.35f), RoundedCornerShape(AniRadii.Card))
                                    .clickable { onSendWaitPing() }
                                    .padding(horizontal = 18.dp, vertical = 9.dp)
                            ) {
                                Icon(Icons.Rounded.NotificationsActive, null, tint = AniColors.OnAccent, modifier = Modifier.size(18.dp))
                                Text(s.watchPartyWaitForMe, color = AniColors.OnAccent, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp)
                            }
                        }
                    }

                    // Streamlined Bottom Bar (Unboxed, gradient scrim, zero duplicate subtitle controls)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .then(safeControlsMod)
                            .padding(
                                horizontal = if (isFullscreen) 16.dp else 10.dp,
                                vertical = if (isFullscreen) 10.dp else 6.dp
                            )
                    ) {
                        var dragging by remember(exoPlayer, session.episode) { mutableStateOf(false) }
                        var dragFrac by remember(exoPlayer, session.episode) { mutableFloatStateOf(0f) }
                        var seekbarRowWidthPx by remember { mutableIntStateOf(0) }
                        var previewBitmap by remember(exoPlayer, session.episode, candidate?.videoUrl) { mutableStateOf<Bitmap?>(null) }
                        val frac = if (dragging) dragFrac else if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f

                        LaunchedEffect(dragging) {
                            isSeekbarScrubbing = dragging
                            if (!dragging) previewBitmap = null
                        }
                        LaunchedEffect(dragging, dragFrac, durationMs, seekbarPreviewExtractor) {
                            if (dragging && durationMs > 0L) {
                                val targetMs = (dragFrac * durationMs).toLong().coerceIn(0L, durationMs)
                                previewBitmap = seekbarPreviewExtractor.getPreviewFrame(targetMs)
                            }
                        }

                        // Floating Seekbar Thumbnail Preview Card (or sleek timestamp-only pill when remote HLS blocks extraction)
                        if (dragging && durationMs > 0L) {
                            val density = LocalDensity.current
                            val targetSecs = (dragFrac * durSecs).coerceIn(0.0, durSecs)
                            val hoverSkipTag = session.skipSegments.firstOrNull {
                                targetSecs >= it.startSecs && targetSecs <= it.endSecs
                            }?.let { seg ->
                                when (seg.kind) {
                                    "op" -> s.skipIntro
                                    "recap" -> s.skipRecap
                                    "ed" -> s.skipOutro
                                    else -> null
                                }
                            }
                            val cardW = if (previewBitmap != null) 144.dp else 96.dp
                            val cardWPx = with(density) { cardW.roundToPx() }
                            val padPx = with(density) { 46.dp.roundToPx() }
                            val usableW = (seekbarRowWidthPx - padPx * 2).coerceAtLeast(1)
                            val desiredCenter = padPx + (usableW * dragFrac).toInt()
                            val clampedLeft = (desiredCenter - cardWPx / 2)
                                .coerceIn(0, (seekbarRowWidthPx - cardWPx).coerceAtLeast(0))

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 6.dp)
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier
                                        .offset { IntOffset(clampedLeft, 0) }
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color(0xE8090D16))
                                        .border(1.dp, AniColors.AccentHover.copy(alpha = 0.55f), RoundedCornerShape(10.dp))
                                        .padding(if (previewBitmap != null) 4.dp else 0.dp)
                                ) {
                                    previewBitmap?.takeIf { !it.isRecycled }?.let { bmp ->
                                        Image(
                                            bitmap = bmp.asImageBitmap(),
                                            contentDescription = null,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier
                                                .width(136.dp)
                                                .height(76.dp)
                                                .clip(RoundedCornerShape(7.dp))
                                        )
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        modifier = Modifier.padding(
                                            horizontal = if (previewBitmap != null) 6.dp else 12.dp,
                                            vertical = if (previewBitmap != null) 3.dp else 6.dp
                                        )
                                    ) {
                                        Text(
                                            text = formatTimeMmSs(targetSecs),
                                            color = Color.White,
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = 12.sp,
                                            style = TextStyle(fontFeatureSettings = "tnum")
                                        )
                                        if (!hoverSkipTag.isNullOrBlank()) {
                                            Text(
                                                text = hoverSkipTag,
                                                color = AniColors.AccentHover,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 10.sp,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .onSizeChanged { seekbarRowWidthPx = it.width },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                formatTimeMmSs(if (dragging) dragFrac * durSecs else posSecs),
                                color = Color.White,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                style = TextStyle(fontFeatureSettings = "tnum")
                            )
                            Slider(
                                value = frac,
                                enabled = playbackControlsAllowed,
                                onValueChange = {
                                    if (!playbackControlsAllowed) return@Slider
                                    dragging = true
                                    dragFrac = it
                                },
                                onValueChangeFinished = {
                                    dragging = false
                                    if (playbackControlsAllowed && durationMs > 0L) {
                                        exoPlayer.seekTo((dragFrac * durationMs).toLong())
                                    }
                                },
                                colors = SliderDefaults.colors(
                                    thumbColor = AniColors.AccentHover,
                                    activeTrackColor = AniColors.Accent,
                                    inactiveTrackColor = Color.White.copy(alpha = 0.26f)
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(24.dp)
                            )
                            val rightTime = if (showRemainingTime && durSecs > posSecs) {
                                "-${formatTimeMmSs(durSecs - posSecs)}"
                            } else {
                                formatTimeMmSs(durSecs)
                            }
                            Text(
                                rightTime,
                                color = Color(0xFFCBD5E1),
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                                modifier = Modifier.clickable { showRemainingTime = !showRemainingTime }
                            )
                        }

                        // Single Unified Bottom Action Row
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier
                                    .weight(1f, fill = false)
                                    .horizontalScroll(rememberScrollState())
                            ) {
                                // Lock Screen
                                IconButton(
                                    onClick = {
                                        isLocked = true
                                        showControls = false
                                        showUnlockButton = true
                                    },
                                    modifier = Modifier.size(controlBtnSize)
                                ) {
                                    Icon(Icons.Default.Lock, contentDescription = s.screenLocked, tint = Color.White, modifier = Modifier.size(19.dp))
                                }
                                if (isFullscreen) {
                                    // Speed (1.0x)
                                    if (playbackControlsAllowed) {
                                        PlayerBottomActionText(
                                            label = "${session.playbackSpeed}×",
                                            highlighted = abs(session.playbackSpeed - 1.0f) > 0.05f,
                                            onClick = { activeSheet = PlayerSheet.Speed }
                                        )
                                    }
                                    // Quality (HD / 1080p)
                                    if (!session.isOffline && session.candidates.isNotEmpty()) {
                                        val qLabel = candidate?.quality?.takeIf { it.isNotBlank() } ?: "HD"
                                        PlayerBottomActionText(
                                            label = qLabel,
                                            highlighted = false,
                                            icon = Icons.Default.Hd,
                                            onClick = { activeSheet = PlayerSheet.Sources }
                                        )
                                    }
                                    // ONE Single Subtitles (CC) button -> opens Subtitle Settings & Sync
                                    PlayerBottomActionText(
                                        label = "CC",
                                        highlighted = session.captionsVisible,
                                        icon = if (session.captionsVisible) Icons.Default.ClosedCaption else Icons.Default.ClosedCaptionDisabled,
                                        onClick = { activeSheet = PlayerSheet.Subtitles }
                                    )
                                }
                                // Active Watch Party ("مشاهدة مشتركة") session pill + quick guest "انتظروني" pill
                                val wpRoom = watchPartyRoom
                                if (wpRoom != null) {
                                    val wpLabel = "${s.watchParty} (${wpRoom.members.size.coerceAtLeast(1)})"
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(AniRadii.Card))
                                            .background(AniColors.Accent.copy(alpha = 0.85f))
                                            .liquidClickable(enabled = !watchPartyBusy) {
                                                activeSheet = PlayerSheet.WatchParty
                                            }
                                            .padding(horizontal = 9.dp, vertical = 5.dp)
                                    ) {
                                        if (watchPartyBusy) {
                                            CircularProgressIndicator(color = AniColors.OnAccent, strokeWidth = 1.6.dp, modifier = Modifier.size(13.dp))
                                        } else {
                                            Icon(
                                                Icons.Rounded.Group,
                                                null,
                                                tint = AniColors.OnAccent,
                                                modifier = Modifier.size(15.dp)
                                            )
                                        }
                                        Text(
                                            wpLabel,
                                            color = AniColors.OnAccent,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1
                                        )
                                    }
                                    if (!isWatchPartyHost && !canControlWatchParty) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(AniRadii.Card))
                                                .background(AniColors.BadgeWarn.copy(alpha = 0.92f))
                                                .clickable { onSendWaitPing() }
                                                .padding(horizontal = 9.dp, vertical = 5.dp)
                                        ) {
                                            Icon(Icons.Rounded.NotificationsActive, null, tint = Color(0xFF0F172A), modifier = Modifier.size(14.dp))
                                            Text(s.watchPartyWaitForMe, color = Color(0xFF0F172A), fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                                        }
                                    }
                                }
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                if (isFullscreen && hasNext && playbackControlsAllowed && !isMoviePlayer) {
                                    IconButton(
                                        onClick = triggerNextWithAnim,
                                        modifier = Modifier.size(controlBtnSize)
                                    ) {
                                        Icon(Icons.Default.SkipNext, contentDescription = s.nextEp, tint = Color.White, modifier = Modifier.size(22.dp))
                                    }
                                }
                                if (onEnterPip != null) {
                                    IconButton(
                                        onClick = onEnterPip,
                                        modifier = Modifier.size(controlBtnSize)
                                    ) {
                                        Icon(Icons.Rounded.PictureInPictureAlt, contentDescription = s.pictureInPicture, tint = Color.White, modifier = Modifier.size(19.dp))
                                    }
                                }
                                IconButton(
                                    onClick = { activeSheet = PlayerSheet.DisplayAudio },
                                    modifier = Modifier.size(controlBtnSize)
                                ) {
                                    Icon(Icons.Default.AspectRatio, contentDescription = s.displayAndAudio, tint = Color.White, modifier = Modifier.size(20.dp))
                                }
                                IconButton(
                                    onClick = {
                                        val curPos = exoPlayer.currentPosition.coerceAtLeast(0L)
                                        val curDur = exoPlayer.duration.coerceAtLeast(0L)
                                        onUpdatePositionMs(curPos)
                                        if (curDur > 0L) {
                                            onSaveResume(curPos / 1000.0, curDur / 1000.0, completionSynced, PlaybackSyncReason.LOCAL_ONLY)
                                        }
                                        onToggleFullscreen()
                                    },
                                    modifier = Modifier.size(controlBtnSize)
                                ) {
                                    Icon(
                                        if (isFullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(21.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        }
    }

    val portraitScrollState = rememberScrollState()
    val toggleFullscreenPreservingPos: () -> Unit = {
        val curPos = exoPlayer.currentPosition.coerceAtLeast(0L)
        val curDur = exoPlayer.duration.coerceAtLeast(0L)
        onUpdatePositionMs(curPos)
        if (curDur > 0L) {
            onSaveResume(curPos / 1000.0, curDur / 1000.0, completionSynced, PlaybackSyncReason.LOCAL_ONLY)
        }
        onToggleFullscreen()
    }

    // Keep MxVideoViewport at the same slot in both Fullscreen & Portrait so the ExoPlayer surface never recreates or loses position
    Box(modifier = Modifier.fillMaxSize()) {
    Column(
        modifier = if (isFullscreen) {
            Modifier
                .fillMaxSize()
                .background(Color.Black)
        } else {
            Modifier
                .fillMaxSize()
                .screenCanvasBackground()
                .verticalScroll(portraitScrollState)
        }
    ) {
        MxVideoViewport(
            modifier = if (isFullscreen) {
                Modifier.fillMaxSize()
            } else if (isTabletLandscape) {
                Modifier
                    .fillMaxWidth()
                    .height((cfg.screenHeightDp * 0.62f).dp.coerceAtLeast(240.dp))
            } else {
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
            }
        )

        if (!isFullscreen) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Session Info Card
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlassSurface(
                            tier = GlassTier.Card,
                            shape = RoundedCornerShape(AniRadii.Card),
                            solidFill = AniColors.BgSurface,
                            solidBorder = AniColors.BorderSubtle
                        )
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            session.anime.title,
                            color = AniColors.TextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.5.sp,
                            modifier = Modifier.weight(1f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        IconButton(onClick = toggleFullscreenPreservingPos, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Default.Fullscreen, null, tint = AniColors.AccentHover)
                        }
                    }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val cardEpTag = when {
                        isMoviePlayer -> s.fullMovie
                        session.anime.isSeries() -> session.episode
                        else -> "${s.episodeShort} ${session.episode}"
                    }
                    StatusPill(cardEpTag, AniColors.Accent, textColor = AniColors.OnAccent, solid = true)
                    StatusPill(session.mode.wire.uppercase(), AniColors.TextPrimary)
                    if (candidate != null) StatusPill(candidate.quality, AniColors.TextPrimary)
                    val (subLabel, subColor) = when (val rs = session.resolvedSubtitle) {
                        is ResolvedSubtitle.RemoteNativeArabic -> s.subNativeAr to AniColors.BadgeArabic
                        is ResolvedSubtitle.LocalExternalArabic -> "${rs.provider}${if (rs.syncNote.isNotBlank()) " · ${rs.syncNote}" else ""}" to AniColors.BadgeArabic
                        is ResolvedSubtitle.LocalAutoTranslatedArabic -> s.subAutoAr to AniColors.BadgeWarn
                        ResolvedSubtitle.None -> (if (session.subtitleLoading) s.loadingSubs else s.noArabicSub) to AniColors.TextMuted
                    }
                    StatusPill(subLabel, subColor)
                }

                // Transport / Episode Switcher Row (clean, zero truncation)
                if (!isMoviePlayer) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ActionChip(s.prevEp, Icons.Default.SkipPrevious, enabled = hasPrev && playbackControlsAllowed, modifier = Modifier.weight(1f), onClick = onPrevEpisode)
                        ActionChip(s.replay, Icons.Default.Replay, enabled = playbackControlsAllowed, modifier = Modifier.weight(1f)) {
                            exoPlayer.seekTo(0L); exoPlayer.play()
                        }
                        ActionChip(s.nextEp, Icons.Default.SkipNext, enabled = hasNext && playbackControlsAllowed, modifier = Modifier.weight(1f), onClick = triggerNextWithAnim)
                    }
                } else {
                    ActionChip(s.replay, Icons.Default.Replay, enabled = playbackControlsAllowed, modifier = Modifier.fillMaxWidth()) {
                        exoPlayer.seekTo(0L); exoPlayer.play()
                    }
                }
                val wpRoom = watchPartyRoom
                if (wpRoom != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ActionChip(
                            label = "${s.watchParty} · ${wpRoom.roomId} (${wpRoom.members.size.coerceAtLeast(1)})",
                            icon = Icons.Rounded.Group,
                            enabled = !watchPartyBusy,
                            modifier = Modifier.weight(1f)
                        ) {
                            activeSheet = PlayerSheet.WatchParty
                        }
                        if (!isWatchPartyHost && !canControlWatchParty) {
                            ActionChip(
                                label = s.watchPartyWaitForMe,
                                icon = Icons.Rounded.NotificationsActive,
                                modifier = Modifier.weight(0.75f),
                                onClick = onSendWaitPing
                            )
                        }
                    }
                }
            }

            // Single-Row Horizontally Scrollable Action Pills (ZERO truncated "..." labels!)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ActionChip(s.subtitlesShort, Icons.Default.Subtitles, softWrap = false) {
                    activeSheet = PlayerSheet.Subtitles
                }
                ActionChip(s.saveMoment, Icons.Rounded.BookmarkAdd, softWrap = false) {
                    openBookmarkQuickSave()
                }
                if (!session.isOffline) {
                    ActionChip(s.download, Icons.Default.Download, softWrap = false, onClick = onDownloadCurrent)
                }
                ActionChip(
                    label = if (isMoviePlayer) s.details else s.episodesShort,
                    icon = Icons.Default.VideoLibrary,
                    softWrap = false
                ) {
                    if (!isMoviePlayer && session.allEpisodes.size > 1 && playbackControlsAllowed) {
                        activeSheet = PlayerSheet.Episodes
                    } else {
                        onOpenDetails()
                    }
                }
                if (!session.isOffline && session.candidates.isNotEmpty()) {
                    ActionChip("${s.sourcesShort} (${session.candidates.size})", Icons.Default.Hd, softWrap = false) {
                        activeSheet = PlayerSheet.Sources
                    }
                }
                if (playbackControlsAllowed) {
                    ActionChip("${session.playbackSpeed}×", Icons.Default.Speed, softWrap = false) {
                        activeSheet = PlayerSheet.Speed
                    }
                }
            }

            // Clean Collapsible Inline Episode List (with Filler Badges & Hide Filler Toggle)
            if (!isMoviePlayer && session.allEpisodes.size > 1) {
                val hasFillerData = session.fillerKinds.values.any {
                    it == EpisodeFillerKind.Filler || it == EpisodeFillerKind.Recap
                }
                val visibleInlineEps = if (session.hideFiller && hasFillerData) {
                    session.allEpisodes.filter { ep ->
                        if (ep == session.episode) return@filter true
                        val kind = AnimeFillerMap.parseEpInt(ep)?.let { session.fillerKinds[it] }
                        kind != EpisodeFillerKind.Filler && kind != EpisodeFillerKind.Recap
                    }
                } else {
                    session.allEpisodes
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlassSurface(
                            tier = GlassTier.Card,
                            shape = RoundedCornerShape(AniRadii.Card),
                            solidFill = AniColors.BgSurface,
                            solidBorder = AniColors.BorderSubtle
                        )
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showEpisodesInline = !showEpisodesInline },
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                "${s.episodesShort} (${visibleInlineEps.size})",
                                color = AniColors.TextPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp
                            )
                            if (hasFillerData) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(AniRadii.Pill))
                                        .background(if (session.hideFiller) AniColors.AccentSubtle else AniColors.BgElevated)
                                        .border(
                                            1.dp,
                                            if (session.hideFiller) AniColors.Accent else AniColors.BorderSubtle,
                                            RoundedCornerShape(AniRadii.Pill)
                                        )
                                        .clickable { onToggleHideFiller(!session.hideFiller) }
                                        .padding(horizontal = 9.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        s.hideFillerLabel,
                                        color = if (session.hideFiller) AniColors.AccentHover else AniColors.TextSecondary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                        Icon(
                            if (showEpisodesInline) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = null,
                            tint = AniColors.TextSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    if (showEpisodesInline) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            visibleInlineEps.forEach { ep ->
                                val isCurrent = ep == session.episode
                                val isLocal = ep in session.downloadedEpisodes
                                val fillerKind = if (hasFillerData) {
                                    AnimeFillerMap.parseEpInt(ep)?.let { session.fillerKinds[it] }
                                } else null
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .liquidGlassSurface(
                                            tier = GlassTier.Elevated,
                                            shape = RoundedCornerShape(AniRadii.Tile),
                                            accentBorder = if (isCurrent) AniColors.Accent else null,
                                            solidFill = if (isCurrent) AniColors.AccentSubtle else AniColors.BgElevated,
                                            solidBorder = if (isCurrent) AniColors.Accent else AniColors.BorderSubtle
                                        )
                                        .clickable(enabled = playbackControlsAllowed && !isCurrent) {
                                            onSelectEpisode(ep)
                                        }
                                        .padding(horizontal = 11.dp, vertical = 9.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text(
                                            if (ep.toDoubleOrNull() != null) "${s.episodeShort} $ep" else ep,
                                            color = if (isCurrent) AniColors.AccentHover else AniColors.TextPrimary,
                                            fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                                            fontSize = 13.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (fillerKind != null) {
                                            val (fLbl, fCol) = when (fillerKind) {
                                                EpisodeFillerKind.Filler -> s.fillerBadge to Color(0xFFF59E0B)
                                                EpisodeFillerKind.Recap -> s.recapBadge to Color(0xFFA855F7)
                                                EpisodeFillerKind.Canon -> s.canonBadge to Color(0xFF10B981)
                                            }
                                            StatusPill(fLbl, fCol)
                                        }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                        StatusPill(
                                            if (isLocal) s.downloadedBadge else s.onlineBadge,
                                            if (isLocal) Color(0xFF10B981) else AniColors.TextSecondary
                                        )
                                        if (isCurrent) {
                                            StatusPill(s.active, AniColors.Accent, textColor = AniColors.OnAccent, solid = true)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Stream Debug Inspector: Hidden by default unless Developer / Debug Mode is enabled in Settings
            if (settings.developerDebugMode) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlassSurface(
                            tier = GlassTier.Card,
                            shape = RoundedCornerShape(AniRadii.Card),
                            solidFill = AniColors.BgSurface,
                            solidBorder = AniColors.BorderSubtle
                        )
                        .padding(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clickable { showDebug = !showDebug }
                    ) {
                        Checkbox(
                            checked = showDebug,
                            onCheckedChange = { showDebug = it },
                            colors = CheckboxDefaults.colors(
                                checkedColor = AniColors.Accent,
                                checkmarkColor = AniColors.OnAccent,
                                uncheckedColor = AniColors.BorderStrong
                            )
                        )
                        Icon(Icons.Default.BugReport, null, tint = AniColors.TextSecondary, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(s.streamDebugInspector, color = AniColors.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    }
                    if (showDebug) {
                        val report = buildString {
                            appendLine("Title: ${session.anime.title} (AL:${session.anime.anilistId} MAL:${session.anime.malId})")
                            if (!isMoviePlayer) append("Episode: ${session.episode} | ")
                            appendLine("Mode: ${session.mode.wire} | Offline: ${session.isOffline}")
                            appendLine("Server: ${candidate?.server} | Quality: ${candidate?.quality} | HLS: ${candidate?.isHls}")
                            appendLine("Video URL: ${candidate?.videoUrl}")
                            if (!candidate?.audioUrl.isNullOrBlank()) appendLine("Audio URL: ${candidate?.audioUrl}")
                            if (!candidate?.referer.isNullOrBlank()) appendLine("Referer: ${candidate?.referer}")
                            appendLine("Subtitle: ${session.resolvedSubtitle}")
                            appendLine("Cues loaded: ${session.subtitleCues.size} | Delay: ${session.subDelayMs}ms")
                            appendLine("Skip segments: ${session.skipSegments.joinToString { "${it.kind}:${it.startSecs}-${it.endSecs}" }}")
                        }
                        Text(
                            report,
                            color = AniColors.TextSecondary,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(AniColors.ExtremeBg, RoundedCornerShape(6.dp))
                                .padding(8.dp)
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ActionChip(s.copyReport, Icons.Default.ContentCopy, modifier = Modifier.weight(1f)) {
                                clipboard.setText(AnnotatedString(report))
                            }
                            ActionChip(s.copyStreamUrl, Icons.Default.ContentCopy, modifier = Modifier.weight(1f)) {
                                clipboard.setText(AnnotatedString(candidate?.videoUrl.orEmpty()))
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.navigationBarsPadding().height(20.dp))
        }
        }
    }

    // Hoisted In-Player Modal Overlays rendered in ONE shared responsive container above SurfaceView/TextureView & fullscreen chrome
    LaunchedEffect(activeSheet) {
        if (activeSheet == PlayerSheet.WatchParty) {
            onRefreshFriends()
        }
    }
    activeSheet?.let { sheet ->
        val sheetTitle = when (sheet) {
            PlayerSheet.Subtitles -> s.subtitleSettings
            PlayerSheet.Speed -> s.playbackSpeed
            PlayerSheet.Sources -> s.changeSourceQuality
            PlayerSheet.WatchParty -> s.watchParty
            PlayerSheet.Episodes -> s.episodes
            PlayerSheet.BookmarkSave -> s.saveMoment
            PlayerSheet.DisplayAudio -> s.displayAndAudio
        }
        ResponsivePlayerOverlay(
            title = sheetTitle,
            isFullscreen = isFullscreen,
            sheetKey = sheet,
            onDismiss = { closeActiveSheet() }
        ) {
            when (sheet) {
                PlayerSheet.Subtitles -> {
                    val hasEnTrack = !session.isOffline && session.candidates.any { it.subtitle is RawSubtitleRef.AutoTranslateEnglish }
                    SubtitleSettingsBody(
                        settings = settings,
                        onUpdateSettings = onUpdateSettings,
                        showCaptionToggle = true,
                        captionsVisible = session.captionsVisible,
                        onToggleCaptions = onToggleCaptions,
                        showLiveSync = true,
                        subDelayMs = session.subDelayMs,
                        onAdjustSubDelay = onAdjustSubDelay,
                        onResetSubDelay = onResetSubDelay,
                        onForceAutoTranslate = if (hasEnTrack) {
                            {
                                onForceAutoTranslate()
                                closeActiveSheet()
                            }
                        } else null,
                        autoTranslateLabel = s.useAutoEnAr
                    )
                    if (!session.isOffline) {
                        LaunchedEffect(session.episode, session.selectedIndex) {
                            onLoadSubOptions(false)
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                s.changeSubtitle,
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(end = 8.dp)
                            )
                            ActionChip(s.refreshSubtitle, Icons.Default.Replay) {
                                onRefetchSub()
                                onLoadSubOptions(true)
                            }
                        }
                        if (session.subOptionsLoading) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(vertical = 6.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = AniColors.AccentHover
                                )
                                Text(s.loadingSubOptions, color = Color(0xFFCBD5E1), fontSize = 12.sp)
                            }
                        } else if (session.subOptions.isEmpty()) {
                            Text(s.noSubOptions, color = Color(0xFF94A3B8), fontSize = 12.sp)
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                session.subOptions.forEach { opt ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .liquidGlassSurface(
                                                tier = GlassTier.Elevated,
                                                shape = RoundedCornerShape(AniRadii.Tile),
                                                solidFill = AniColors.BgElevated,
                                                solidBorder = AniColors.BorderSubtle
                                            )
                                            .clickable {
                                                onApplySubOption(opt)
                                            }
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(
                                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                                            verticalArrangement = Arrangement.spacedBy(2.dp)
                                        ) {
                                            Text(
                                                opt.provider,
                                                color = AniColors.BadgeArabic,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 11.sp
                                            )
                                            Text(
                                                opt.label,
                                                color = Color.White,
                                                fontSize = 12.sp,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Text(
                                            s.applySub,
                                            color = AniColors.AccentHover,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 12.sp
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                PlayerSheet.Speed -> {
                    val speeds = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        speeds.forEach { spd ->
                            val selected = abs(session.playbackSpeed - spd) < 0.01f
                            Box(
                                modifier = Modifier
                                    .widthIn(min = 66.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (selected) AniColors.Accent else AniColors.BgElevated)
                                    .border(1.dp, if (selected) AniColors.AccentHover else AniColors.BorderSubtle, RoundedCornerShape(8.dp))
                                    .clickable {
                                        onSetSpeed(spd)
                                        activeSheet = null
                                    }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("${spd}×", color = if (selected) AniColors.OnAccent else Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }
                        }
                    }
                }
                PlayerSheet.Sources -> {
                    session.candidates.forEachIndexed { idx, cand ->
                        val isActive = idx == session.selectedIndex
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .liquidGlassSurface(
                                    tier = GlassTier.Elevated,
                                    shape = RoundedCornerShape(AniRadii.Tile),
                                    accentBorder = if (isActive) AniColors.AccentHover else null,
                                    solidFill = if (isActive) AniColors.AccentSoftTint else AniColors.BgElevated,
                                    solidBorder = if (isActive) AniColors.AccentHover else AniColors.BorderSubtle
                                )
                                .clickable {
                                    val hadError = playerError != null
                                    failedIndices.remove(idx)
                                    playerError = null
                                    lastErrorDetail = null
                                    fallbackNotice = null
                                    onUpdatePositionMs(exoPlayer.currentPosition.coerceAtLeast(0L))
                                    if (isActive && hadError) {
                                        exoPlayer.prepare()
                                    }
                                    onSelectCandidate(idx)
                                    activeSheet = null
                                }
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    "${cand.quality} · ${cand.server}",
                                    color = Color.White,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.padding(top = 4.dp)
                                ) {
                                    val (st, sc) = when (cand.subtitle) {
                                        is RawSubtitleRef.NativeArabic -> "AR Native" to AniColors.BadgeArabic
                                        is RawSubtitleRef.AutoTranslateEnglish -> "EN → AR Auto" to AniColors.BadgeWarn
                                        RawSubtitleRef.None -> "No Stream Sub" to AniColors.TextMuted
                                    }
                                    StatusPill(st, sc)
                                    if (cand.isHls) StatusPill("HLS", AniColors.TextSecondary)
                                }
                            }
                            Text(
                                if (isActive) s.active else s.switchPlay,
                                color = if (isActive) AniColors.BadgeArabic else AniColors.AccentHover,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
                PlayerSheet.Episodes -> {
                    val hasFillerData = session.fillerKinds.values.any {
                        it == EpisodeFillerKind.Filler || it == EpisodeFillerKind.Recap
                    }
                    val visibleEps = if (session.hideFiller && hasFillerData) {
                        session.allEpisodes.filter { ep ->
                            if (ep == session.episode) return@filter true
                            val kind = AnimeFillerMap.parseEpInt(ep)?.let { session.fillerKinds[it] }
                            kind != EpisodeFillerKind.Filler && kind != EpisodeFillerKind.Recap
                        }
                    } else {
                        session.allEpisodes
                    }
                    if (hasFillerData) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "${visibleEps.size} ${s.episodesShort}",
                                color = Color(0xFFCBD5E1),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(AniRadii.Pill))
                                    .background(if (session.hideFiller) AniColors.AccentSubtle else AniColors.BgElevated)
                                    .border(
                                        1.dp,
                                        if (session.hideFiller) AniColors.Accent else AniColors.BorderSubtle,
                                        RoundedCornerShape(AniRadii.Pill)
                                    )
                                    .clickable { onToggleHideFiller(!session.hideFiller) }
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                            ) {
                                Text(
                                    s.hideFillerLabel,
                                    color = if (session.hideFiller) AniColors.AccentHover else AniColors.TextSecondary,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        visibleEps.forEach { ep ->
                            val isCurrent = ep == session.episode
                            val isLocal = ep in session.downloadedEpisodes
                            val fillerKind = if (hasFillerData) {
                                AnimeFillerMap.parseEpInt(ep)?.let { session.fillerKinds[it] }
                            } else null
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (isCurrent) AniColors.Accent.copy(alpha = 0.22f) else AniColors.BgElevated)
                                    .border(1.dp, if (isCurrent) AniColors.AccentHover else AniColors.BorderSubtle, RoundedCornerShape(8.dp))
                                    .clickable {
                                        activeSheet = null
                                        if (!isCurrent) onSelectEpisode(ep)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                                ) {
                                    Text(
                                        if (ep.toDoubleOrNull() != null) "${s.episodeShort} $ep" else ep,
                                        color = if (isCurrent) AniColors.AccentHover else Color.White,
                                        fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (fillerKind != null) {
                                        val (fLbl, fCol) = when (fillerKind) {
                                            EpisodeFillerKind.Filler -> s.fillerBadge to Color(0xFFF59E0B)
                                            EpisodeFillerKind.Recap -> s.recapBadge to Color(0xFFA855F7)
                                            EpisodeFillerKind.Canon -> s.canonBadge to Color(0xFF10B981)
                                        }
                                        StatusPill(fLbl, fCol)
                                    }
                                }
                                if (isLocal) StatusPill(s.downloadedBadge, AniColors.BadgeArabic)
                                else StatusPill(s.onlineBadge, AniColors.TextMuted)
                            }
                        }
                    }
                }
                PlayerSheet.WatchParty -> {
                    val room = watchPartyRoom
                    if (room == null) {
                        Text(s.watchPartyEnded, color = Color(0xFFCBD5E1), fontSize = 13.sp)
                    } else {
                        var selectedInviteIds by remember(room.roomId) { mutableStateOf<Set<String>>(emptySet()) }
                        var copiedCode by remember(room.roomId) { mutableStateOf(false) }
                        LaunchedEffect(copiedCode) {
                            if (copiedCode) {
                                delay(2000L)
                                copiedCode = false
                            }
                        }

                        // Copyable Short Room Code Card
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .liquidGlassSurface(
                                    tier = GlassTier.Elevated,
                                    shape = RoundedCornerShape(AniRadii.Tile),
                                    accentBorder = AniColors.Accent.copy(alpha = 0.55f),
                                    solidFill = AniColors.BgElevated,
                                    solidBorder = AniColors.Accent.copy(alpha = 0.55f)
                                )
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(s.watchPartyRoomCode, color = Color(0xFF94A3B8), fontSize = 11.sp)
                                Text(
                                    room.roomId,
                                    color = Color.White,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 20.sp,
                                    letterSpacing = 2.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(AniRadii.Tile))
                                    .background(AniColors.Accent)
                                    .clickable {
                                        clipboard.setText(AnnotatedString(room.roomId))
                                        copiedCode = true
                                    }
                                    .padding(horizontal = 11.dp, vertical = 7.dp)
                            ) {
                                Icon(Icons.Default.ContentCopy, null, tint = AniColors.OnAccent, modifier = Modifier.size(15.dp))
                                Text(
                                    if (copiedCode) s.watchPartyCodeCopied else s.watchPartyCopyCode,
                                    color = AniColors.OnAccent,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.5.sp
                                )
                            }
                        }

                        // Host-Only Toggle: "السماح للأصدقاء بالتحكم"
                        if (isWatchPartyHost) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .liquidGlassSurface(
                                        tier = GlassTier.Elevated,
                                        shape = RoundedCornerShape(AniRadii.Tile),
                                        solidFill = AniColors.BgElevated,
                                        solidBorder = AniColors.BorderSubtle
                                    )
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    s.watchPartyAllowGuestsControl,
                                    color = Color.White,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp,
                                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                                )
                                Switch(
                                    checked = room.allowGuestsControl,
                                    onCheckedChange = { onToggleAllowGuestsControl(it) },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = AniColors.OnAccent,
                                        checkedTrackColor = AniColors.Accent
                                    )
                                )
                            }
                        } else {
                            // Guest "انتظروني" ping button
                            Button(
                                shape = AniButtonShape,
                                onClick = { onSendWaitPing() },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = AniColors.BadgeWarn,
                                    contentColor = Color(0xFF0F172A)
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Rounded.NotificationsActive, null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(s.watchPartyWaitForMe, fontWeight = FontWeight.ExtraBold)
                            }
                        }

                        // Connected Members
                        Text(
                            "${s.watchPartyMembers} (${room.members.size.coerceAtLeast(1)})",
                            color = Color(0xFFCBD5E1),
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.5.sp
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            room.members.values.forEach { m ->
                                val isMemberHost = m.uid == room.hostUid
                                val label = if (isMemberHost) "${m.name} · ${s.watchPartyHostBadge}" else m.name
                                StatusPill(label, if (isMemberHost) AniColors.AccentHover else AniColors.BadgeArabic)
                            }
                        }

                        HorizontalDivider(color = Color.White.copy(alpha = 0.12f))

                        // Friend-Picker Sheet (Accepted Friends -> POST /watchparty/invite)
                        Text(
                            s.watchPartyInviteFriends,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                        if (friends.isEmpty()) {
                            Text(s.watchPartyNoFriendsHint, color = Color(0xFF94A3B8), fontSize = 12.sp)
                            OutlinedButton(
                                shape = AniButtonShape,
                                onClick = {
                                    activeSheet = null
                                    onOpenFriends()
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Rounded.Group, null, tint = AniColors.AccentHover, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(s.friendsAndInbox, color = Color.White, fontWeight = FontWeight.Bold)
                            }
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                friends.forEach { f ->
                                    val isSelected = f.id in selectedInviteIds
                                    val canAddMore = isSelected || selectedInviteIds.size < MAX_WATCH_PARTY_INVITE_RECEIVERS
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .liquidGlassSurface(
                                                tier = GlassTier.Elevated,
                                                shape = RoundedCornerShape(AniRadii.Tile),
                                                accentBorder = if (isSelected) AniColors.Accent else null,
                                                solidFill = if (isSelected) AniColors.AccentSubtle else AniColors.BgElevated,
                                                solidBorder = if (isSelected) AniColors.Accent else AniColors.BorderSubtle
                                            )
                                            .clickable(enabled = canAddMore) {
                                                selectedInviteIds = if (isSelected) selectedInviteIds - f.id else selectedInviteIds + f.id
                                            }
                                            .padding(horizontal = 10.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(9.dp)
                                    ) {
                                        AvatarCircle(avatar = f.avatar, name = f.name, isAdmin = false, size = 30.dp)
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(f.name, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("@${f.id}", color = Color(0xFF94A3B8), fontSize = 10.5.sp)
                                        }
                                        Box(
                                            modifier = Modifier
                                                .size(20.dp)
                                                .clip(CircleShape)
                                                .background(if (isSelected) AniColors.Accent else Color.Transparent)
                                                .border(1.5.dp, if (isSelected) AniColors.Accent else Color.White.copy(alpha = 0.35f), CircleShape),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (isSelected) {
                                                Icon(Icons.Rounded.Check, null, tint = AniColors.OnAccent, modifier = Modifier.size(13.dp))
                                            }
                                        }
                                    }
                                }
                            }
                            Button(
                                shape = AniButtonShape,
                                onClick = {
                                    onSendWatchPartyInvites(selectedInviteIds.toList()) {
                                        selectedInviteIds = emptySet()
                                    }
                                },
                                enabled = !watchPartySendingInvites && selectedInviteIds.isNotEmpty(),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = AniColors.Accent,
                                    contentColor = AniColors.OnAccent
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                if (watchPartySendingInvites) {
                                    CircularProgressIndicator(color = AniColors.OnAccent, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                                } else {
                                    Icon(Icons.AutoMirrored.Rounded.Send, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("${s.watchPartySendInvites} (${selectedInviteIds.size})", fontWeight = FontWeight.Bold)
                                }
                            }
                        }

                        HorizontalDivider(color = Color.White.copy(alpha = 0.12f))

                        // Leave / End Room Button
                        Button(
                            shape = AniButtonShape,
                            onClick = {
                                activeSheet = null
                                onLeaveWatchParty()
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AniColors.DestructiveFill,
                                contentColor = AniColors.ErrorText
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.ExitToApp, null, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (isWatchPartyHost) s.watchPartyEndRoom else s.watchPartyLeaveRoom, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                PlayerSheet.BookmarkSave -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(AniColors.Accent)
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = com.anigui.app.ui.formatBookmarkTimestamp(bmTimestampSec),
                                color = AniColors.OnAccent,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 13.5.sp
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = session.anime.title,
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val epCaption = when {
                                isMoviePlayer -> s.fullMovie
                                session.anime.isSeries() -> session.episode
                                else -> "${s.episodeShort} ${session.episode}"
                            }
                            Text(
                                text = epCaption,
                                color = Color(0xFF94A3B8),
                                fontSize = 11.5.sp,
                                maxLines = 1
                            )
                        }
                    }
                    OutlinedTextField(
                        value = bmNoteDraft,
                        onValueChange = { bmNoteDraft = it },
                        placeholder = { Text(s.momentNoteHint, color = Color(0xFF94A3B8), fontSize = 12.5.sp) },
                        maxLines = 3,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = AniColors.Accent,
                            unfocusedBorderColor = Color.White.copy(alpha = 0.24f),
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            cursorColor = AniColors.AccentHover
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            shape = AniButtonShape,
                            onClick = { closeActiveSheet() },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(s.cancelLabel, color = Color.White, fontWeight = FontWeight.SemiBold)
                        }
                        Button(
                            shape = AniButtonShape,
                            onClick = {
                                onSaveBookmark(bmTimestampSec, bmNoteDraft, bmThumbTempId)
                                closeActiveSheet()
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AniColors.Accent,
                                contentColor = AniColors.OnAccent
                            ),
                            modifier = Modifier.weight(1.3f)
                        ) {
                            Icon(Icons.Rounded.BookmarkAdd, null, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(s.saveLabel, fontWeight = FontWeight.ExtraBold)
                        }
                    }
                }
                PlayerSheet.DisplayAudio -> {
                    Text(
                        s.aspectRatioLabel,
                        color = Color(0xFFCBD5E1),
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.5.sp
                    )
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        resizeModes.forEachIndexed { idx, (_, label) ->
                            val selected = (resizeModeIdx % resizeModes.size) == idx
                            Box(
                                modifier = Modifier
                                    .widthIn(min = 82.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (selected) AniColors.Accent else AniColors.BgElevated)
                                    .border(
                                        1.dp,
                                        if (selected) AniColors.AccentHover else AniColors.BorderSubtle,
                                        RoundedCornerShape(8.dp)
                                    )
                                    .clickable {
                                        resizeModeIdx = idx
                                        feedbackBadge = PlayerFeedbackBadge.AspectRatio(label)
                                        feedbackBadgeSeq++
                                    }
                                    .padding(horizontal = 14.dp, vertical = 9.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    label,
                                    color = if (selected) AniColors.OnAccent else Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.5.sp,
                                    maxLines = 1
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = Color.White.copy(alpha = 0.10f))

                    // Night Audio Mode / Voice Boost toggle
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (settings.nightAudioMode) AniColors.Accent.copy(alpha = 0.18f) else AniColors.BgElevated)
                            .border(
                                1.dp,
                                if (settings.nightAudioMode) AniColors.AccentHover else AniColors.BorderSubtle,
                                RoundedCornerShape(10.dp)
                            )
                            .clickable { onUpdateSettings(settings.copy(nightAudioMode = !settings.nightAudioMode)) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                        ) {
                            Icon(
                                Icons.Rounded.NightsStay,
                                contentDescription = null,
                                tint = if (settings.nightAudioMode) AniColors.AccentHover else Color(0xFFCBD5E1),
                                modifier = Modifier.size(20.dp)
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = s.nightAudioMode,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp
                                )
                                Text(
                                    text = s.nightAudioModeDesc,
                                    color = Color(0xFF94A3B8),
                                    fontSize = 11.sp,
                                    lineHeight = 14.sp
                                )
                            }
                        }
                        Switch(
                            checked = settings.nightAudioMode,
                            onCheckedChange = { onUpdateSettings(settings.copy(nightAudioMode = it)) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = AniColors.OnAccent,
                                checkedTrackColor = AniColors.Accent
                            )
                        )
                    }

                    HorizontalDivider(color = Color.White.copy(alpha = 0.10f))

                    Text(
                        s.audioTrackLabel,
                        color = Color(0xFFCBD5E1),
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.5.sp
                    )
                    val audioGroups = remember(exoPlayer.currentTracks) {
                        exoPlayer.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
                    }
                    if (audioGroups.isEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(AniColors.Accent.copy(alpha = 0.22f))
                                .border(1.dp, AniColors.AccentHover, RoundedCornerShape(8.dp))
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(s.defaultAudioLabel, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            Text(s.active, color = AniColors.BadgeArabic, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            audioGroups.forEachIndexed { gIdx, group ->
                                for (tIdx in 0 until group.length) {
                                    val fmt = group.getTrackFormat(tIdx)
                                    val isSel = group.isTrackSelected(tIdx)
                                    val trackName = listOfNotNull(
                                        fmt.label?.takeIf { it.isNotBlank() },
                                        fmt.language?.takeIf { it.isNotBlank() && it != "und" }?.uppercase(),
                                        fmt.codecs?.takeIf { it.isNotBlank() }
                                    ).distinct().joinToString(" · ").ifBlank { "${s.audioTrackLabel} ${gIdx + 1}" }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(if (isSel) AniColors.Accent.copy(alpha = 0.22f) else AniColors.BgElevated)
                                            .border(
                                                1.dp,
                                                if (isSel) AniColors.AccentHover else AniColors.BorderSubtle,
                                                RoundedCornerShape(8.dp)
                                            )
                                            .clickable {
                                                exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                                                    .buildUpon()
                                                    .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, tIdx))
                                                    .build()
                                                activeSheet = null
                                            }
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            trackName,
                                            color = if (isSel) AniColors.AccentHover else Color.White,
                                            fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium,
                                            fontSize = 13.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                                        )
                                        if (isSel) {
                                            Text(s.active, color = AniColors.BadgeArabic, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ResponsivePlayerOverlay(
    title: String,
    isFullscreen: Boolean,
    sheetKey: Any,
    onDismiss: () -> Unit,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit
) {
    val motionEnabled = LocalLiquidGlassMotionEnabled.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        val dialogView = LocalView.current
        var entered by remember(sheetKey) { mutableStateOf(!motionEnabled) }
        LaunchedEffect(sheetKey) { entered = true }
        val sheetAlpha by animateFloatAsState(
            targetValue = if (entered) 1f else 0f,
            animationSpec = tween(if (motionEnabled) 180 else 0),
            label = "resp_player_sheet_alpha"
        )
        LaunchedEffect(isFullscreen) {
            val window = (dialogView.parent as? DialogWindowProvider)?.window
            if (window != null) {
                WindowCompat.setDecorFitsSystemWindows(window, false)
                window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                val ctrl = WindowInsetsControllerCompat(window, dialogView)
                if (isFullscreen) {
                    ctrl.hide(WindowInsetsCompat.Type.systemBars())
                    ctrl.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                } else {
                    ctrl.show(WindowInsetsCompat.Type.systemBars())
                }
            }
        }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.58f * sheetAlpha))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                )
        ) {
            val isLandscapeOrShort = maxHeight < 520.dp || (isFullscreen && maxWidth > maxHeight && maxWidth < 900.dp)
            val isPortraitPhone = !isLandscapeOrShort && maxWidth < 600.dp

            val containerAlign = when {
                isLandscapeOrShort -> Alignment.CenterEnd
                isPortraitPhone -> Alignment.BottomCenter
                isFullscreen -> Alignment.CenterEnd
                else -> Alignment.Center
            }
            val containerShape = when {
                isLandscapeOrShort -> RoundedCornerShape(topStart = 18.dp, bottomStart = 18.dp, topEnd = 10.dp, bottomEnd = 10.dp)
                isPortraitPhone -> RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
                else -> RoundedCornerShape(AniRadii.Modal)
            }
            val panelModifier = when {
                isLandscapeOrShort -> {
                    val drawerW = (maxWidth * 0.85f).coerceIn(260.dp.coerceAtMost((maxWidth - 20.dp).coerceAtLeast(200.dp)), 380.dp)
                    Modifier
                        .align(containerAlign)
                        .windowInsetsPadding(WindowInsets.displayCutout.union(WindowInsets.ime))
                        .padding(top = 8.dp, bottom = 8.dp, end = 8.dp)
                        .width(drawerW)
                        .fillMaxHeight()
                }
                isPortraitPhone -> {
                    Modifier
                        .align(containerAlign)
                        .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime).union(WindowInsets.displayCutout))
                        .fillMaxWidth()
                        .heightIn(max = maxHeight * 0.78f)
                }
                else -> {
                    Modifier
                        .align(containerAlign)
                        .windowInsetsPadding(WindowInsets.safeDrawing.union(WindowInsets.ime))
                        .padding(16.dp)
                        .widthIn(max = 440.dp)
                        .fillMaxWidth()
                        .heightIn(max = maxHeight * 0.82f)
                }
            }

            Column(
                modifier = panelModifier
                    .graphicsLayer { alpha = sheetAlpha }
                    .liquidGlassSurface(
                        tier = GlassTier.Modal,
                        shape = containerShape,
                        solidFill = Color(0xF0111622),
                        solidBorder = Color.White.copy(alpha = 0.14f)
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
            ) {
                // Sticky Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = title,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.Close, contentDescription = null, tint = Color(0xFFCBD5E1), modifier = Modifier.size(19.dp))
                    }
                }
                HorizontalDivider(color = Color.White.copy(alpha = 0.10f))
                // Internally Scrollable Body
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    content = content
                )
            }
        }
    }
}

@Composable
private fun PlayerBottomActionText(
    label: String,
    highlighted: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .liquidClickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 7.dp)
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (highlighted) AniColors.AccentHover else Color.White,
                modifier = Modifier.size(18.dp)
            )
        }
        Text(
            text = label,
            color = if (highlighted) AniColors.AccentHover else Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
    }
}

@Composable
private fun MxVerticalMeterHud(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    fraction: Float,
    label: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .width(44.dp)
            .clip(RoundedCornerShape(AniRadii.Card))
            .background(Color(0xCC090B10))
            .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(AniRadii.Card))
            .padding(vertical = 10.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
        Box(
            modifier = Modifier
                .width(6.dp)
                .height(92.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(Color.White.copy(alpha = 0.22f)),
            contentAlignment = Alignment.BottomCenter
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(fraction.coerceIn(0f, 1f))
                    .clip(RoundedCornerShape(3.dp))
                    .background(accent)
            )
        }
        Text(label, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun ActionChip(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    enabled: Boolean = true,
    softWrap: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .liquidGlassSurface(
                tier = GlassTier.Chip,
                shape = RoundedCornerShape(AniRadii.Tile),
                solidFill = if (enabled) AniColors.BgElevated else AniColors.BgCanvas,
                solidBorder = AniColors.BorderSubtle
            )
            .liquidClickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = if (softWrap) 8.dp else 13.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = if (enabled) AniColors.TextPrimary else AniColors.TextMuted, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(5.dp))
        Text(
            label,
            color = if (enabled) AniColors.TextPrimary else AniColors.TextMuted,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = softWrap,
            overflow = if (softWrap) TextOverflow.Ellipsis else TextOverflow.Clip
        )
    }
}
