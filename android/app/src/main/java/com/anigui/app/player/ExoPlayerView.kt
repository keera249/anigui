package com.anigui.app.player

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.net.Uri
import android.util.Log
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
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.anigui.app.data.AppSettings
import com.anigui.app.data.ArabicSubOption
import com.anigui.app.data.HttpClient
import com.anigui.app.data.PlaybackSession
import com.anigui.app.data.PlaybackSyncReason
import com.anigui.app.data.RawSubtitleRef
import com.anigui.app.data.ResolvedSubtitle
import com.anigui.app.data.formatTimeMmSs
import com.anigui.app.ui.AniColors
import com.anigui.app.ui.AniRadii
import com.anigui.app.ui.FrostedChromeBackdrop
import com.anigui.app.ui.GlassTier
import com.anigui.app.ui.LocalFloatingNavBottomPadding
import com.anigui.app.ui.LocalLiquidGlassEnabled
import com.anigui.app.ui.LocalStrings
import com.anigui.app.ui.StatusPill
import com.anigui.app.ui.SubtitleOverlayText
import com.anigui.app.ui.SubtitleSettingsBody
import com.anigui.app.ui.liquidGlassSurface
import com.anigui.app.ui.screenCanvasBackground
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs

private enum class PlayerSheet {
    Subtitles,
    Speed,
    Sources
}

private enum class DragGestureMode {
    None,
    Brightness,
    Volume,
    Seek
}

private sealed interface PlayerFeedbackBadge {
    data class Seek(val deltaSecs: Int) : PlayerFeedbackBadge
    data class AspectRatio(val label: String) : PlayerFeedbackBadge
}

@kotlin.OptIn(UnstableApi::class, ExperimentalLayoutApi::class)
@Composable
fun NowPlayingScreen(
    session: PlaybackSession,
    settings: AppSettings,
    isFullscreen: Boolean,
    onUpdateSettings: (AppSettings) -> Unit,
    onToggleFullscreen: () -> Unit,
    onBack: () -> Unit,
    onPrevEpisode: () -> Unit,
    onNextEpisode: () -> Unit,
    onSelectCandidate: (Int) -> Unit,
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
    onForceAutoTranslate: () -> Unit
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
            playWhenReady = true
        }
    }

    var isPlaying by remember { mutableStateOf(true) }
    var isBuffering by remember { mutableStateOf(true) }
    var positionMs by remember { mutableLongStateOf(session.initialSeekMs) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var showControls by remember { mutableStateOf(true) }
    var isLocked by remember { mutableStateOf(false) }
    var showUnlockButton by remember { mutableStateOf(false) }
    var showRemainingTime by remember { mutableStateOf(false) }
    var resizeModeIdx by remember { mutableIntStateOf(0) } // 0=FIT, 1=ZOOM, 2=FILL
    var isHolding2x by remember { mutableStateOf(false) }
    var isDraggingGesture by remember { mutableStateOf(false) }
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
    var showSourceDrawer by remember { mutableStateOf(false) }
    var showDebug by remember { mutableStateOf(false) }
    var playerError by remember { mutableStateOf<String?>(null) }
    var embeddedCueText by remember(exoPlayer) { mutableStateOf("") }

    // MX Player gesture HUD states
    var brightnessHud by remember { mutableStateOf<Float?>(null) }
    var volumeHud by remember { mutableStateOf<Float?>(null) }
    var seekDragTargetMs by remember { mutableStateOf<Long?>(null) }
    var seekDragDeltaMs by remember { mutableLongStateOf(0L) }

    val currentPlayer by rememberUpdatedState(exoPlayer)
    val currentIsLocked by rememberUpdatedState(isLocked)
    val currentActiveSheet by rememberUpdatedState(activeSheet)
    val currentDurationMs by rememberUpdatedState(durationMs)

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
        isHolding2x = false
        isDraggingGesture = false
        brightnessHud = null
        volumeHud = null
        seekDragTargetMs = null
        seekDragDeltaMs = 0L
        feedbackBadge = null
        feedbackLastSeekAtMs = 0L
        playerError = null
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
            activeSheet != null -> activeSheet = null
            isLocked -> {
                isLocked = false
                showUnlockButton = false
                showControls = true
            }
        }
    }

    // Configure media source when candidate changes
    LaunchedEffect(exoPlayer, candidate?.videoUrl, candidate?.audioUrl) {
        playerError = null
        if (candidate == null) return@LaunchedEffect
        val reqHeaders = buildMap {
            if (candidate.referer.isNotBlank()) put("Referer", candidate.referer)
            if (candidate.origin.isNotBlank()) put("Origin", candidate.origin)
        }
        val okFactory = OkHttpDataSource.Factory(HttpClient.client)
            .setUserAgent(HttpClient.CHROME_UA)
            .setDefaultRequestProperties(reqHeaders)
        val dataSourceFactory = DefaultDataSource.Factory(context, okFactory)

        fun buildSource(urlOrPath: String, forceHls: Boolean): androidx.media3.exoplayer.source.MediaSource {
            val uri = if (
                urlOrPath.startsWith("http://") ||
                urlOrPath.startsWith("https://") ||
                urlOrPath.startsWith("content://") ||
                urlOrPath.startsWith("file://")
            ) {
                Uri.parse(urlOrPath)
            } else {
                Uri.fromFile(File(urlOrPath))
            }
            val item = MediaItem.fromUri(uri)
            return if (forceHls || urlOrPath.contains(".m3u8", ignoreCase = true)) {
                HlsMediaSource.Factory(dataSourceFactory).setAllowChunklessPreparation(true).createMediaSource(item)
            } else {
                ProgressiveMediaSource.Factory(dataSourceFactory).createMediaSource(item)
            }
        }

        val vSource = buildSource(candidate.videoUrl, candidate.isHls && !session.isOffline)
        val finalSource = if (candidate.audioUrl.isNotBlank()) {
            val aSource = buildSource(candidate.audioUrl, candidate.isHls && !session.isOffline)
            MergingMediaSource(vSource, aSource)
        } else vSource

        exoPlayer.setMediaSource(finalSource)
        if (session.initialSeekMs > 5000L) {
            exoPlayer.seekTo(session.initialSeekMs)
        }
        exoPlayer.prepare()
    }

    // Apply speed (normal or hold-2x)
    LaunchedEffect(exoPlayer, session.playbackSpeed, isHolding2x) {
        val targetSpeed = if (isHolding2x) 2.0f else session.playbackSpeed
        exoPlayer.playbackParameters = PlaybackParameters(targetSpeed)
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
    var initialSeekHandled by remember(exoPlayer) { mutableStateOf(session.initialSeekMs <= 5000L) }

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
                    }
                }
            }

            override fun onPlaybackStateChanged(state: Int) {
                isBuffering = state == Player.STATE_BUFFERING
                when (state) {
                    Player.STATE_READY -> {
                        durationMs = exoPlayer.duration.coerceAtLeast(0L)
                        positionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                        onPlaybackStateActive(true)
                    }
                    Player.STATE_ENDED -> {
                        onPlaybackStateActive(false)
                        if (!completionSynced && exoPlayer.duration > 0L) {
                            completionSynced = true
                            onSaveResume(exoPlayer.duration / 1000.0, exoPlayer.duration / 1000.0, true, PlaybackSyncReason.COMPLETED)
                        }
                    }
                    Player.STATE_IDLE -> onPlaybackStateActive(false)
                }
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
                playerError = "${error.localizedMessage ?: "Stream playback error"} (${error.errorCodeName})"
                onPlaybackStateActive(false)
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
    LaunchedEffect(showControls, isPlaying, activeSheet, isDraggingGesture) {
        if (showControls && isPlaying && activeSheet == null && !isDraggingGesture) {
            delay(3500L)
            showControls = false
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
    val hasPrev = !isMoviePlayer && epIndex > 0
    val hasNext = !isMoviePlayer && epIndex >= 0 && epIndex < session.allEpisodes.lastIndex
    val nextEpLabel = if (hasNext) session.allEpisodes[epIndex + 1] else null
    val triggerNextWithAnim: () -> Unit = {
        if (nextEpLabel != null) {
            switchingToEp = nextEpLabel
            startedEpisodeBanner = null
            edgeFlashTarget = 0.55f
            onNextEpisode()
        }
    }

    val posSecs = positionMs / 1000.0
    val durSecs = durationMs / 1000.0
    val activeSkip = session.skipSegments.firstOrNull { posSecs >= it.startSecs && posSecs < it.endSecs - 0.5 }
    val nearEnd = hasNext && durSecs > 120.0 && (durSecs - posSecs) in 0.1..20.0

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

    // MX Player-Inspired Video Viewport
    @Composable
    fun MxVideoViewport(modifier: Modifier) {
        Box(
            modifier = modifier
                .background(Color.Black)
                .pointerInput(exoPlayer, session.anime.anilistId, session.episode, isLocked, activeSheet) {
                    detectTapGestures(
                        onTap = {
                            if (currentActiveSheet != null) {
                                activeSheet = null
                            } else if (currentIsLocked) {
                                showUnlockButton = !showUnlockButton
                            } else {
                                showControls = !showControls
                            }
                        },
                        onDoubleTap = { offset ->
                            if (currentIsLocked || currentActiveSheet != null) return@detectTapGestures
                            val isRight = offset.x > size.width / 2f
                            seekByDelta(if (isRight) 10_000L else -10_000L)
                        },
                        onPress = {
                            if (currentIsLocked || currentActiveSheet != null) return@detectTapGestures
                            var activated = false
                            val holdWatcher = uiScope.launch {
                                delay(320L)
                                if (!isDraggingGesture) {
                                    activated = true
                                    isHolding2x = true
                                    if (!currentPlayer.isPlaying) currentPlayer.play()
                                }
                            }
                            try {
                                tryAwaitRelease()
                            } finally {
                                holdWatcher.cancel()
                                if (activated) isHolding2x = false
                            }
                        }
                    )
                }
                .pointerInput(exoPlayer, session.anime.anilistId, session.episode, isLocked, activeSheet) {
                    var mode = DragGestureMode.None
                    var startX = 0f
                    var accumX = 0f
                    var accumY = 0f
                    var initialBrightness = 0.5f
                    var initialVolumeFrac = 0.5f
                    var initialSeekMs = 0L

                    detectDragGestures(
                        onDragStart = { offset ->
                            if (currentIsLocked || currentActiveSheet != null) return@detectDragGestures
                            isDraggingGesture = true
                            isHolding2x = false
                            mode = DragGestureMode.None
                            startX = offset.x
                            accumX = 0f
                            accumY = 0f
                            initialBrightness = activity?.window?.attributes?.screenBrightness?.let {
                                if (it < 0f) 0.5f else it.coerceIn(0.05f, 1f)
                            } ?: 0.5f
                            val maxVol = audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)?.coerceAtLeast(1) ?: 15
                            val curVol = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: (maxVol / 2)
                            initialVolumeFrac = curVol.toFloat() / maxVol.toFloat()
                            initialSeekMs = currentPlayer.currentPosition.coerceAtLeast(0L)
                        },
                        onDragEnd = {
                            if (mode == DragGestureMode.Seek && seekDragTargetMs != null) {
                                currentPlayer.seekTo(seekDragTargetMs!!)
                                positionMs = seekDragTargetMs!!
                            }
                            mode = DragGestureMode.None
                            isDraggingGesture = false
                            brightnessHud = null
                            volumeHud = null
                            seekDragTargetMs = null
                            seekDragDeltaMs = 0L
                        },
                        onDragCancel = {
                            mode = DragGestureMode.None
                            isDraggingGesture = false
                            brightnessHud = null
                            volumeHud = null
                            seekDragTargetMs = null
                            seekDragDeltaMs = 0L
                        },
                        onDrag = { change, dragAmount ->
                            if (currentIsLocked || currentActiveSheet != null) return@detectDragGestures
                            accumX += dragAmount.x
                            accumY += dragAmount.y

                            if (mode == DragGestureMode.None) {
                                if (abs(accumX) < 16f && abs(accumY) < 16f) return@detectDragGestures
                                mode = if (abs(accumX) > abs(accumY) * 1.15f) {
                                    DragGestureMode.Seek
                                } else if (startX < size.width / 2f) {
                                    DragGestureMode.Brightness
                                } else {
                                    DragGestureMode.Volume
                                }
                            }

                            change.consume()
                            val h = size.height.coerceAtLeast(240).toFloat()
                            val w = size.width.coerceAtLeast(320).toFloat()

                            when (mode) {
                                DragGestureMode.Brightness -> {
                                    val next = (initialBrightness - (accumY / (h * 0.72f))).coerceIn(0.02f, 1f)
                                    brightnessHud = next
                                    activity?.window?.let { win ->
                                        val lp = win.attributes
                                        lp.screenBrightness = next
                                        win.attributes = lp
                                    }
                                }
                                DragGestureMode.Volume -> {
                                    val next = (initialVolumeFrac - (accumY / (h * 0.72f))).coerceIn(0f, 1f)
                                    volumeHud = next
                                    audioManager?.let { am ->
                                        val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                        val targetVol = (next * maxVol).toInt().coerceIn(0, maxVol)
                                        am.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0)
                                    }
                                }
                                DragGestureMode.Seek -> {
                                    val dur = currentPlayer.duration.takeIf { it > 0L } ?: currentDurationMs.coerceAtLeast(0L)
                                    if (dur > 0L) {
                                        // Full width drag ~= 90s fine scrub (MX Player feel)
                                        val deltaMs = ((accumX / w) * 90_000f).toLong()
                                        val target = (initialSeekMs + deltaMs).coerceIn(0L, dur)
                                        seekDragDeltaMs = target - initialSeekMs
                                        seekDragTargetMs = target
                                    }
                                }
                                DragGestureMode.None -> Unit
                            }
                        }
                    )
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
                    }
                },
                update = { pv ->
                    if (pv.player !== exoPlayer) pv.player = exoPlayer
                    if (pv.resizeMode != currentResizeMode) pv.resizeMode = currentResizeMode
                },
                onRelease = { pv ->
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

            // MX Player Brightness Vertical HUD (appears on right side during left-side vertical drag)
            brightnessHud?.let { level ->
                MxVerticalMeterHud(
                    icon = Icons.Default.Brightness6,
                    fraction = level,
                    label = "${(level * 100).toInt()}%",
                    accent = Color(0xFFFBBF24),
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = 24.dp)
                )
            }

            // MX Player Volume Vertical HUD (appears on left side during right-side vertical drag)
            volumeHud?.let { level ->
                MxVerticalMeterHud(
                    icon = Icons.AutoMirrored.Filled.VolumeUp,
                    fraction = level,
                    label = "${(level * 100).toInt()}%",
                    accent = AniColors.AccentHover,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = 24.dp)
                )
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
                        .background(Color(0xCC090B10), RoundedCornerShape(14.dp))
                        .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(14.dp))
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

            // Hold-2x Speed indicator
            if (edgeFlashAlpha > 0.01f) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .border(3.dp, AniColors.AccentHover.copy(alpha = edgeFlashAlpha * 0.85f))
                        .background(AniColors.Accent.copy(alpha = edgeFlashAlpha * 0.14f))
                )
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
                        .clip(RoundedCornerShape(24.dp))
                        .background(Color(0xEC090D16))
                        .border(1.5.dp, accentBorder, RoundedCornerShape(24.dp))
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

            if (isHolding2x) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 14.dp)
                        .background(AniColors.Accent.copy(alpha = 0.92f), RoundedCornerShape(20.dp))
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
                                shape = RoundedCornerShape(24.dp),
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

            // Buffering spinner
            if (isBuffering) {
                CircularProgressIndicator(
                    color = AniColors.AccentHover,
                    strokeWidth = 3.dp,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(44.dp)
                )
            }

            // Error overlay
            if (playerError != null) {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .background(AniColors.BgSurface.copy(alpha = 0.94f), RoundedCornerShape(12.dp))
                        .border(1.dp, AniColors.Accent, RoundedCornerShape(12.dp))
                        .padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(playerError!!, color = AniColors.ErrorText, fontSize = 13.sp, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        s.switchServer,
                        color = AniColors.OnAccent,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(AniColors.Accent)
                            .clickable { activeSheet = PlayerSheet.Sources }
                            .padding(horizontal = 14.dp, vertical = 7.dp)
                    )
                }
            }

            // Floating Skip Intro / Recap / Outro / Next Episode Pill
            if (!isLocked && (activeSkip != null || nearEnd)) {
                val isNextAction = (activeSkip?.kind == "ed" && hasNext) || (activeSkip == null)
                val (pillLabel, pillAction) = when {
                    activeSkip?.kind == "op" -> s.skipIntro to { exoPlayer.seekTo((activeSkip.endSecs * 1000).toLong()) }
                    activeSkip?.kind == "recap" -> s.skipRecap to { exoPlayer.seekTo((activeSkip.endSecs * 1000).toLong()) }
                    activeSkip?.kind == "ed" && hasNext -> "${s.nextEp} $nextEpLabel" to triggerNextWithAnim
                    activeSkip?.kind == "ed" -> s.skipOutro to { exoPlayer.seekTo((activeSkip.endSecs * 1000).toLong()) }
                    else -> "${s.nextEp} $nextEpLabel" to triggerNextWithAnim
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 16.dp, bottom = if (showControls) 84.dp else 22.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(AniColors.Accent.copy(alpha = 0.90f))
                        .border(1.dp, Color.White.copy(alpha = 0.35f), RoundedCornerShape(20.dp))
                        .clickable { pillAction() }
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Text(pillLabel, color = AniColors.OnAccent, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    if (isNextAction) {
                        Icon(
                            Icons.Rounded.SkipNext,
                            contentDescription = null,
                            tint = AniColors.OnAccent,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }
            }

            // MX Player Screen-Lock Floating Unlock Button
            AnimatedVisibility(
                visible = isLocked && showUnlockButton,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(16.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(24.dp))
                        .background(Color(0xCC090B10))
                        .border(1.dp, AniColors.AccentHover, RoundedCornerShape(24.dp))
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

            // MX Player-Inspired Controls Overlay
            AnimatedVisibility(
                visible = showControls && !isLocked && activeSheet == null,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.fillMaxSize()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0.0f to Color(0xC8000000),
                                0.25f to Color.Transparent,
                                0.72f to Color.Transparent,
                                1.0f to Color(0xD9000000)
                            )
                        )
                ) {
                    // MX Top Bar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.TopCenter)
                            .padding(horizontal = 8.dp, vertical = 6.dp),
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
                                        if (isFullscreen) PlaybackSyncReason.LOCAL_ONLY else PlaybackSyncReason.LEAVE_OR_BG
                                    )
                                }
                                if (isFullscreen) onToggleFullscreen() else onBack()
                            }
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, tint = Color.White)
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                session.anime.title,
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = if (isFullscreen) 15.sp else 13.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val headerEpTag = when {
                                isMoviePlayer -> s.fullMovie
                                session.anime.isSeries() -> session.episode
                                else -> "${s.episodeShort} ${session.episode}"
                            }
                            Text(
                                "$headerEpTag · ${candidate?.quality ?: ""} ${if (session.isOffline) "· ${s.offlineReady}" else ""}",
                                color = Color(0xFFCBD5E1),
                                fontSize = 11.sp,
                                maxLines = 1
                            )
                        }
                        // MX Quick Top-Right Pills: Speed, HD Sources, CC Subtitle Settings, Download
                        MxTopPill(label = "${session.playbackSpeed}×") {
                            activeSheet = PlayerSheet.Speed
                        }
                        Spacer(Modifier.width(4.dp))
                        if (!session.isOffline && session.candidates.isNotEmpty()) {
                            IconButton(onClick = { activeSheet = PlayerSheet.Sources }, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Default.Hd, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
                            }
                        }
                        IconButton(onClick = { activeSheet = PlayerSheet.Subtitles }, modifier = Modifier.size(36.dp)) {
                            Icon(
                                if (session.captionsVisible) Icons.Default.ClosedCaption else Icons.Default.ClosedCaptionDisabled,
                                contentDescription = null,
                                tint = if (session.captionsVisible) AniColors.AccentHover else Color(0xFF94A3B8),
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        if (!session.isOffline) {
                            IconButton(onClick = onDownloadCurrent, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Default.Download, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                            }
                        }
                    }

                    // MX Center Transport Row (Prev, -10s, Big Play/Pause, +10s, Next)
                    Row(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalArrangement = Arrangement.spacedBy(if (isFullscreen) 26.dp else 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (hasPrev) {
                            IconButton(onClick = onPrevEpisode, modifier = Modifier.size(40.dp)) {
                                Icon(Icons.Default.SkipPrevious, null, tint = Color.White, modifier = Modifier.size(30.dp))
                            }
                        }
                        IconButton(
                            onClick = { seekByDelta(-10_000L) },
                            modifier = Modifier.size(44.dp)
                        ) {
                            Icon(Icons.Default.FastRewind, null, tint = Color.White, modifier = Modifier.size(32.dp))
                        }
                        Box(
                            modifier = Modifier
                                .size(if (isFullscreen) 64.dp else 56.dp)
                                .clip(CircleShape)
                                .background(AniColors.Accent.copy(alpha = 0.85f))
                                .border(2.dp, Color.White.copy(alpha = 0.85f), CircleShape)
                                .clickable {
                                    if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = null,
                                tint = AniColors.OnAccent,
                                modifier = Modifier.size(if (isFullscreen) 38.dp else 34.dp)
                            )
                        }
                        IconButton(
                            onClick = { seekByDelta(10_000L) },
                            modifier = Modifier.size(44.dp)
                        ) {
                            Icon(Icons.Default.FastForward, null, tint = Color.White, modifier = Modifier.size(32.dp))
                        }
                        if (hasNext) {
                            IconButton(onClick = triggerNextWithAnim, modifier = Modifier.size(40.dp)) {
                                Icon(Icons.Default.SkipNext, null, tint = Color.White, modifier = Modifier.size(30.dp))
                            }
                        }
                    }

                    // MX Bottom Bar: Time + Seekbar + Bottom Utility Row (Lock, Subtitles, Aspect Ratio, Rotate/Fullscreen)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                    ) {
                        var dragging by remember(exoPlayer, session.episode) { mutableStateOf(false) }
                        var dragFrac by remember(exoPlayer, session.episode) { mutableFloatStateOf(0f) }
                        val frac = if (dragging) dragFrac else if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                formatTimeMmSs(if (dragging) dragFrac * durSecs else posSecs),
                                color = Color.White,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Slider(
                                value = frac,
                                onValueChange = {
                                    dragging = true
                                    dragFrac = it
                                },
                                onValueChangeFinished = {
                                    dragging = false
                                    if (durationMs > 0L) exoPlayer.seekTo((dragFrac * durationMs).toLong())
                                },
                                colors = SliderDefaults.colors(
                                    thumbColor = AniColors.AccentHover,
                                    activeTrackColor = AniColors.Accent,
                                    inactiveTrackColor = Color.White.copy(alpha = 0.28f)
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
                                modifier = Modifier.clickable { showRemainingTime = !showRemainingTime }
                            )
                        }

                        // MX Bottom Tool Strip
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                // Lock screen button (signature MX Player bottom-left button)
                                IconButton(
                                    onClick = {
                                        isLocked = true
                                        showControls = false
                                        showUnlockButton = true
                                    },
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(Icons.Default.Lock, contentDescription = null, tint = Color.White, modifier = Modifier.size(19.dp))
                                }
                                // Quick Subtitle Settings pill
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(Color.White.copy(alpha = 0.14f))
                                        .clickable { activeSheet = PlayerSheet.Subtitles }
                                        .padding(horizontal = 9.dp, vertical = 4.dp)
                                ) {
                                    Icon(Icons.Default.Subtitles, null, tint = AniColors.AccentHover, modifier = Modifier.size(15.dp))
                                    Text(s.subtitleSettings, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }

                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                // Aspect Ratio / Zoom toggle (MX Player bottom-right)
                                IconButton(
                                    onClick = {
                                        resizeModeIdx = (resizeModeIdx + 1) % resizeModes.size
                                        feedbackBadge = PlayerFeedbackBadge.AspectRatio(resizeModes[resizeModeIdx].second)
                                        feedbackBadgeSeq++
                                    },
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(Icons.Default.AspectRatio, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                                }
                                // Rotate / Fullscreen toggle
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
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(
                                        if (isFullscreen) Icons.Default.FullscreenExit else Icons.Default.ScreenRotation,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(20.dp)
                                    )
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

    val glassOn = LocalLiquidGlassEnabled.current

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

                // Transport / Quick Actions Row
                if (!isMoviePlayer) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ActionChip(s.prevEp, Icons.Default.SkipPrevious, enabled = hasPrev, modifier = Modifier.weight(1f), onClick = onPrevEpisode)
                        ActionChip(s.replay, Icons.Default.Replay, modifier = Modifier.weight(1f)) {
                            exoPlayer.seekTo(0L); exoPlayer.play()
                        }
                        ActionChip(s.nextEp, Icons.Default.SkipNext, enabled = hasNext, modifier = Modifier.weight(1f), onClick = triggerNextWithAnim)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (isMoviePlayer) {
                        ActionChip(s.replay, Icons.Default.Replay, modifier = Modifier.weight(1f)) {
                            exoPlayer.seekTo(0L); exoPlayer.play()
                        }
                    }
                    ActionChip(s.subtitleSettings, Icons.Default.Subtitles, modifier = Modifier.weight(1f)) {
                        activeSheet = PlayerSheet.Subtitles
                    }
                    ActionChip(s.download, Icons.Default.Download, modifier = Modifier.weight(1f), onClick = onDownloadCurrent)
                    ActionChip(if (isMoviePlayer) s.details else s.episodes, Icons.Default.Tune, modifier = Modifier.weight(1f), onClick = onOpenDetails)
                }
            }

            // Live Caption Sync Card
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
                    Text(s.liveCaptionSync, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text(
                        "%+.2fs".format(java.util.Locale.US, session.subDelayMs / 1000.0),
                        color = if (session.subDelayMs == 0L) AniColors.BadgeArabic else AniColors.BadgeWarn,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SmallSyncBtn("-1.0s", Modifier.weight(1f)) { onAdjustSubDelay(-1000L) }
                        SmallSyncBtn("-0.25s", Modifier.weight(1f)) { onAdjustSubDelay(-250L) }
                        SmallSyncBtn("-0.1s", Modifier.weight(1f)) { onAdjustSubDelay(-100L) }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SmallSyncBtn("+0.1s", Modifier.weight(1f)) { onAdjustSubDelay(100L) }
                        SmallSyncBtn("+0.25s", Modifier.weight(1f)) { onAdjustSubDelay(250L) }
                        SmallSyncBtn("+1.0s", Modifier.weight(1f)) { onAdjustSubDelay(1000L) }
                        SmallSyncBtn("0s", Modifier.weight(0.9f), highlight = true) { onResetSubDelay() }
                    }
                }
                val hasEnTrack = !session.isOffline && session.candidates.any { it.subtitle is RawSubtitleRef.AutoTranslateEnglish }
                if (hasEnTrack) {
                    ActionChip(s.useAutoEnAr, Icons.Default.Subtitles, modifier = Modifier.fillMaxWidth()) {
                        onForceAutoTranslate()
                    }
                }
            }

            // Source / Quality Switcher Drawer
            if (!session.isOffline && session.candidates.isNotEmpty()) {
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
                            .clickable { showSourceDrawer = !showSourceDrawer },
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "${s.changeSourceQuality} (${session.candidates.size})",
                            color = AniColors.TextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                        Icon(
                            if (showSourceDrawer) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = null,
                            tint = AniColors.TextSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    if (showSourceDrawer) {
                        session.candidates.forEachIndexed { idx, cand ->
                            val isActive = idx == session.selectedIndex
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .liquidGlassSurface(
                                        tier = GlassTier.Elevated,
                                        shape = RoundedCornerShape(AniRadii.Tile),
                                        accentBorder = if (isActive) AniColors.Accent else null,
                                        solidFill = if (isActive) AniColors.AccentSubtle else AniColors.BgElevated,
                                        solidBorder = if (isActive) AniColors.Accent else AniColors.BorderSubtle
                                    )
                                    .clickable { onSelectCandidate(idx) }
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("${cand.quality} · ${cand.server}", color = AniColors.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 3.dp)) {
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
                }
            }

            // Stream Debug Inspector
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
            Spacer(Modifier.height(LocalFloatingNavBottomPadding.current))
        }
        }
    }

    // Hoisted In-Player Modal Overlays (spacious in BOTH Fullscreen & Portrait)
    activeSheet?.let { sheet ->
        val sheetShape = RoundedCornerShape(AniRadii.Modal)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0x99000000))
                .clickable { activeSheet = null },
            contentAlignment = if (isFullscreen) Alignment.CenterEnd else Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .padding(14.dp)
                    .widthIn(max = if (isFullscreen) 400.dp else 420.dp)
                    .fillMaxWidth(if (isFullscreen) 0.56f else 0.94f)
                    .heightIn(max = if (isFullscreen) 620.dp else 560.dp)
            ) {
                if (glassOn) {
                    FrostedChromeBackdrop(
                        shape = sheetShape,
                        modifier = Modifier.matchParentSize()
                    )
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlassSurface(
                            tier = GlassTier.Modal,
                            shape = sheetShape,
                            solidFill = Color(0xF0111622),
                            solidBorder = Color.White.copy(alpha = 0.16f)
                        )
                        .clickable(enabled = false) {}
                        .verticalScroll(rememberScrollState())
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val title = when (sheet) {
                            PlayerSheet.Subtitles -> s.subtitleSettings
                            PlayerSheet.Speed -> s.playbackSpeed
                            PlayerSheet.Sources -> s.changeSourceQuality
                        }
                        Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        IconButton(onClick = { activeSheet = null }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Default.Close, null, tint = Color(0xFFCBD5E1), modifier = Modifier.size(18.dp))
                        }
                    }

                    when (sheet) {
                        PlayerSheet.Subtitles -> {
                            SubtitleSettingsBody(
                                settings = settings,
                                onUpdateSettings = onUpdateSettings,
                                showCaptionToggle = true,
                                captionsVisible = session.captionsVisible,
                                onToggleCaptions = onToggleCaptions,
                                showLiveSync = true,
                                subDelayMs = session.subDelayMs,
                                onAdjustSubDelay = onAdjustSubDelay,
                                onResetSubDelay = onResetSubDelay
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
                                        fontSize = 14.sp
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        ActionChip(s.refreshSubtitle, Icons.Default.Replay) {
                                            onRefetchSub()
                                            onLoadSubOptions(true)
                                        }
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
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                speeds.chunked(4).forEach { rowSpeeds ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        rowSpeeds.forEach { spd ->
                                            val selected = abs(session.playbackSpeed - spd) < 0.01f
                                            Box(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .background(if (selected) AniColors.Accent else AniColors.BgElevated)
                                                    .border(1.dp, if (selected) AniColors.AccentHover else AniColors.BorderSubtle, RoundedCornerShape(8.dp))
                                                    .clickable {
                                                        onSetSpeed(spd)
                                                        activeSheet = null
                                                    }
                                                    .padding(vertical = 10.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text("${spd}×", color = if (selected) AniColors.OnAccent else Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                            }
                                        }
                                        repeat(4 - rowSpeeds.size) {
                                            Spacer(Modifier.weight(1f))
                                        }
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
                                            onSelectCandidate(idx)
                                            activeSheet = null
                                        }
                                        .padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("${cand.quality} · ${cand.server}", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 3.dp)) {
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
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun MxTopPill(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.16f))
            .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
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
            .clip(RoundedCornerShape(22.dp))
            .background(Color(0xCC090B10))
            .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(22.dp))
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
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (enabled) AniColors.BgElevated else AniColors.BgCanvas)
            .border(1.dp, AniColors.BorderSubtle, RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = if (enabled) AniColors.TextPrimary else AniColors.TextMuted, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(4.dp))
        Text(
            label,
            color = if (enabled) AniColors.TextPrimary else AniColors.TextMuted,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SmallSyncBtn(label: String, modifier: Modifier = Modifier, highlight: Boolean = false, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (highlight) AniColors.AccentSoftTint else AniColors.BgElevated)
            .border(1.dp, if (highlight) AniColors.AccentHover else AniColors.BorderSubtle, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (highlight) AniColors.AccentHover else AniColors.TextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false
        )
    }
}
