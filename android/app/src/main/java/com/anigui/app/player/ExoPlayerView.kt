package com.anigui.app.player

import android.app.Activity
import android.content.pm.ActivityInfo
import android.graphics.Typeface
import android.net.Uri
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.ClosedCaptionDisabled
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Checkbox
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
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
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.anigui.app.data.HttpClient
import com.anigui.app.data.PlaybackSession
import com.anigui.app.data.RawSubtitleRef
import com.anigui.app.data.ResolvedSubtitle
import com.anigui.app.data.formatTimeMmSs
import com.anigui.app.ui.AniColors
import com.anigui.app.ui.LocalStrings
import com.anigui.app.ui.StatusPill
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

@OptIn(UnstableApi::class)
@Composable
fun NowPlayingScreen(
    session: PlaybackSession,
    subFontSizeSp: Float,
    isFullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    onBack: () -> Unit,
    onPrevEpisode: () -> Unit,
    onNextEpisode: () -> Unit,
    onSelectCandidate: (Int) -> Unit,
    onAdjustSubDelay: (Long) -> Unit,
    onResetSubDelay: () -> Unit,
    onToggleCaptions: () -> Unit,
    onSetSpeed: (Float) -> Unit,
    onSaveResume: (posSecs: Double, durSecs: Double, ended: Boolean) -> Unit,
    onOpenDetails: () -> Unit,
    onDownloadCurrent: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val s = LocalStrings.current
    val clipboard = LocalClipboardManager.current
    val uiScope = rememberCoroutineScope()

    val candidate = session.activeCandidate
    val arabicSubTypeface = remember(context) {
        runCatching {
            Typeface.createFromAsset(context.assets, "fonts/NotoNaskhArabic-Bold.ttf")
        }.getOrDefault(Typeface.DEFAULT_BOLD)
    }

    // Build ExoPlayer instance keyed by active stream URL + episode
    val exoPlayer = remember(candidate?.videoUrl, candidate?.audioUrl, session.episode) {
        ExoPlayer.Builder(context).build().apply {
            playWhenReady = true
        }
    }

    var isPlaying by remember { mutableStateOf(true) }
    var isBuffering by remember { mutableStateOf(true) }
    var positionMs by remember { mutableLongStateOf(session.initialSeekMs) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var showControls by remember { mutableStateOf(true) }
    var isHolding2x by remember { mutableStateOf(false) }
    var seekFeedback by remember { mutableStateOf<String?>(null) }
    var showSourceDrawer by remember { mutableStateOf(false) }
    var showDebug by remember { mutableStateOf(false) }
    var playerError by remember { mutableStateOf<String?>(null) }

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
            val uri = if (urlOrPath.startsWith("http://") || urlOrPath.startsWith("https://")) {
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

    // Listener + periodic resume save + 50ms cue sync ticker
    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                if (!playing && exoPlayer.duration > 0L) {
                    onSaveResume(exoPlayer.currentPosition / 1000.0, exoPlayer.duration / 1000.0, false)
                }
            }

            override fun onPlaybackStateChanged(state: Int) {
                isBuffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_ENDED && exoPlayer.duration > 0L) {
                    onSaveResume(exoPlayer.duration / 1000.0, exoPlayer.duration / 1000.0, true)
                }
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                playerError = error.localizedMessage ?: "Stream playback error"
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            val pos = exoPlayer.currentPosition / 1000.0
            val dur = exoPlayer.duration.coerceAtLeast(0L) / 1000.0
            if (dur > 0.0) onSaveResume(pos, dur, false)
            exoPlayer.removeListener(listener)
            exoPlayer.release()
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

    // High-frequency ticker (50ms for crisp subtitle overlay + 10s auto-save)
    LaunchedEffect(exoPlayer) {
        var lastSavedAt = System.currentTimeMillis()
        while (true) {
            positionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
            durationMs = exoPlayer.duration.coerceAtLeast(0L)
            val now = System.currentTimeMillis()
            if (exoPlayer.isPlaying && durationMs > 0L && now - lastSavedAt >= 10_000L) {
                lastSavedAt = now
                onSaveResume(positionMs / 1000.0, durationMs / 1000.0, false)
            }
            delay(50L)
        }
    }

    // Auto-hide player controls after 4s while playing
    LaunchedEffect(showControls, isPlaying) {
        if (showControls && isPlaying) {
            delay(4000L)
            showControls = false
        }
    }

    LaunchedEffect(seekFeedback) {
        if (seekFeedback != null) {
            delay(800L)
            seekFeedback = null
        }
    }

    val epIndex = session.allEpisodes.indexOf(session.episode)
    val hasPrev = epIndex > 0
    val hasNext = epIndex >= 0 && epIndex < session.allEpisodes.lastIndex
    val nextEpLabel = if (hasNext) session.allEpisodes[epIndex + 1] else null

    val posSecs = positionMs / 1000.0
    val durSecs = durationMs / 1000.0
    val activeSkip = session.skipSegments.firstOrNull { posSecs >= it.startSecs && posSecs < it.endSecs - 0.5 }
    val nearEnd = hasNext && durSecs > 120.0 && (durSecs - posSecs) in 0.1..20.0

    // Active Arabic subtitle cue with live delay applied instantly
    val effectiveSubTimeMs = positionMs - session.subDelayMs
    val activeCueText = remember(effectiveSubTimeMs, session.subtitleCues, session.captionsVisible) {
        if (!session.captionsVisible || session.subtitleCues.isEmpty()) ""
        else session.subtitleCues
            .filter { effectiveSubTimeMs in it.startMs..it.endMs }
            .joinToString("\n") { it.text }
    }

    // Video Viewport Composable
    @Composable
    fun VideoViewport(modifier: Modifier) {
        Box(
            modifier = modifier
                .background(Color.Black)
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { showControls = !showControls },
                        onDoubleTap = { offset ->
                            val isRight = offset.x > size.width / 2f
                            val delta = if (isRight) 10_000L else -10_000L
                            val target = (exoPlayer.currentPosition + delta).coerceIn(0L, exoPlayer.duration.coerceAtLeast(0L))
                            exoPlayer.seekTo(target)
                            seekFeedback = if (isRight) "+10s" else "-10s"
                        },
                        onPress = {
                            var activated = false
                            val holdWatcher = uiScope.launch {
                                delay(280L)
                                activated = true
                                isHolding2x = true
                                if (!exoPlayer.isPlaying) exoPlayer.play()
                            }
                            tryAwaitRelease()
                            holdWatcher.cancel()
                            if (activated) isHolding2x = false
                        }
                    )
                }
        ) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        useController = false
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        layoutParams = FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        player = exoPlayer
                    }
                },
                update = { pv -> if (pv.player !== exoPlayer) pv.player = exoPlayer },
                modifier = Modifier.fillMaxSize()
            )

            // Custom Arabic Subtitle Overlay (instant live delay, NotoNaskhArabic Bold, crisp outline/shadow)
            if (activeCueText.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(
                            horizontal = 20.dp,
                            vertical = if (showControls) 64.dp else 18.dp
                        )
                        .background(Color(0x99000000), RoundedCornerShape(6.dp))
                        .padding(horizontal = 12.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = activeCueText,
                        color = Color.White,
                        fontSize = subFontSizeSp.sp,
                        fontFamily = FontFamily(arabicSubTypeface),
                        textAlign = TextAlign.Center,
                        lineHeight = (subFontSizeSp * 1.35f).sp,
                        style = TextStyle(
                            shadow = Shadow(
                                color = Color.Black,
                                offset = Offset(2f, 2f),
                                blurRadius = 4f
                            )
                        )
                    )
                }
            }

            // Hold-2x Speed indicator
            if (isHolding2x) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 14.dp)
                        .background(AniColors.Accent.copy(alpha = 0.92f), RoundedCornerShape(20.dp))
                        .padding(horizontal = 14.dp, vertical = 5.dp)
                ) {
                    Text("2.0× ⏩", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }

            // Double-tap seek feedback
            if (seekFeedback != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .background(Color(0xAA0B0D12), RoundedCornerShape(24.dp))
                        .padding(horizontal = 18.dp, vertical = 8.dp)
                ) {
                    Text(seekFeedback!!, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
            }

            // Buffering spinner
            if (isBuffering) {
                CircularProgressIndicator(
                    color = AniColors.Accent,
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
                        .background(AniColors.BgSurface.copy(alpha = 0.92f), RoundedCornerShape(10.dp))
                        .border(1.dp, AniColors.Accent, RoundedCornerShape(10.dp))
                        .padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(playerError!!, color = AniColors.ErrorText, fontSize = 13.sp, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        s.switchServer,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(AniColors.Accent)
                            .clickable { showSourceDrawer = true }
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                    )
                }
            }

            // Floating Skip Intro / Recap / Outro / Next Episode Pill
            if (activeSkip != null || nearEnd) {
                val (pillLabel, pillAction) = when {
                    activeSkip?.kind == "op" -> s.skipIntro to { exoPlayer.seekTo((activeSkip.endSecs * 1000).toLong()) }
                    activeSkip?.kind == "recap" -> s.skipRecap to { exoPlayer.seekTo((activeSkip.endSecs * 1000).toLong()) }
                    activeSkip?.kind == "ed" && hasNext -> "${s.nextEp} $nextEpLabel ▶▶" to onNextEpisode
                    activeSkip?.kind == "ed" -> s.skipOutro to { exoPlayer.seekTo((activeSkip.endSecs * 1000).toLong()) }
                    else -> "${s.nextEp} $nextEpLabel ▶▶" to onNextEpisode
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 16.dp, bottom = if (showControls) 68.dp else 20.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(AniColors.Accent)
                        .border(1.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(8.dp))
                        .clickable { pillAction() }
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text(pillLabel, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }

            // Controls Overlay
            AnimatedVisibility(
                visible = showControls,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.fillMaxSize()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color(0xB8000000), Color.Transparent, Color(0xCC000000))
                            )
                        )
                ) {
                    // Top bar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.TopCenter)
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { if (isFullscreen) onToggleFullscreen() else onBack() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, tint = Color.White)
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                session.anime.title,
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                "${s.episodeShort} ${session.episode} · ${candidate?.quality ?: ""} ${if (session.isOffline) "· ${s.offlineReady}" else ""}",
                                color = AniColors.TextSecondary,
                                fontSize = 11.sp,
                                maxLines = 1
                            )
                        }
                        // Speed pill
                        Text(
                            "${session.playbackSpeed}×",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(AniColors.BgElevated.copy(alpha = 0.85f))
                                .clickable {
                                    val speeds = listOf(1.0f, 1.25f, 1.5f, 2.0f)
                                    val next = speeds[(speeds.indexOf(session.playbackSpeed) + 1) % speeds.size]
                                    onSetSpeed(next)
                                }
                                .padding(horizontal = 9.dp, vertical = 4.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        IconButton(onClick = onToggleCaptions) {
                            Icon(
                                if (session.captionsVisible) Icons.Default.ClosedCaption else Icons.Default.ClosedCaptionDisabled,
                                contentDescription = null,
                                tint = if (session.captionsVisible) AniColors.BadgeArabic else AniColors.TextSecondary
                            )
                        }
                        IconButton(onClick = onToggleFullscreen) {
                            Icon(
                                if (isFullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                                contentDescription = null,
                                tint = Color.White
                            )
                        }
                    }

                    // Center transport controls
                    Row(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalArrangement = Arrangement.spacedBy(20.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = {
                                exoPlayer.seekTo((exoPlayer.currentPosition - 10_000L).coerceAtLeast(0L))
                            }
                        ) {
                            Icon(Icons.Default.FastRewind, null, tint = Color.White, modifier = Modifier.size(32.dp))
                        }
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .clip(CircleShape)
                                .background(AniColors.Accent)
                                .clickable {
                                    if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(34.dp)
                            )
                        }
                        IconButton(
                            onClick = {
                                exoPlayer.seekTo((exoPlayer.currentPosition + 10_000L).coerceAtMost(exoPlayer.duration.coerceAtLeast(0L)))
                            }
                        ) {
                            Icon(Icons.Default.FastForward, null, tint = Color.White, modifier = Modifier.size(32.dp))
                        }
                    }

                    // Bottom seek bar
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                    ) {
                        var dragging by remember { mutableStateOf(false) }
                        var dragFrac by remember { mutableFloatStateOf(0f) }
                        val frac = if (dragging) dragFrac else if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f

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
                                thumbColor = AniColors.NetflixRed,
                                activeTrackColor = AniColors.NetflixRed,
                                inactiveTrackColor = AniColors.TrackBg
                            ),
                            modifier = Modifier.height(26.dp)
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "${formatTimeMmSs(posSecs)} / ${formatTimeMmSs(durSecs)}",
                                color = Color.White,
                                fontSize = 11.sp
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (hasPrev) {
                                    Text(
                                        "◀ ${s.prevEp}",
                                        color = Color.White,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.clickable { onPrevEpisode() }
                                    )
                                }
                                if (hasNext) {
                                    Text(
                                        "${s.nextEp} ▶",
                                        color = AniColors.AccentHover,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.clickable { onNextEpisode() }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (isFullscreen) {
        VideoViewport(modifier = Modifier.fillMaxSize())
        return
    }

    // Portrait / Standard Now Playing Screen (Player + Full Ani-GUI Controls, Live Caption Sync, Source Switcher & Debug)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AniColors.BgCanvas)
            .verticalScroll(rememberScrollState())
    ) {
        VideoViewport(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
        )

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
                    .background(AniColors.BgSurface, RoundedCornerShape(10.dp))
                    .border(1.dp, AniColors.BorderSubtle, RoundedCornerShape(10.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(session.anime.title, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    StatusPill("${s.episodeShort} ${session.episode}", AniColors.Accent)
                    StatusPill(session.mode.wire.uppercase(), AniColors.BgElevated, AniColors.TextPrimary)
                    if (candidate != null) StatusPill(candidate.quality, AniColors.BgElevated, AniColors.TextPrimary)
                    val (subLabel, subColor) = when (val rs = session.resolvedSubtitle) {
                        is ResolvedSubtitle.RemoteNativeArabic -> s.subNativeAr to AniColors.BadgeArabic
                        is ResolvedSubtitle.LocalExternalArabic -> "${rs.provider}${if (rs.syncNote.isNotBlank()) " · ${rs.syncNote}" else ""}" to AniColors.BadgeArabic
                        is ResolvedSubtitle.LocalAutoTranslatedArabic -> s.subAutoAr to AniColors.BadgeWarn
                        ResolvedSubtitle.None -> (if (session.subtitleLoading) s.loadingSubs else s.noArabicSub) to AniColors.TextMuted
                    }
                    StatusPill(subLabel, subColor)
                }

                // Transport / Quick Actions Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ActionChip(s.prevEp, Icons.Default.SkipPrevious, enabled = hasPrev, modifier = Modifier.weight(1f), onClick = onPrevEpisode)
                    ActionChip(s.replay, Icons.Default.Replay, modifier = Modifier.weight(1f)) {
                        exoPlayer.seekTo(0L); exoPlayer.play()
                    }
                    ActionChip(s.nextEp, Icons.Default.SkipNext, enabled = hasNext, modifier = Modifier.weight(1f), onClick = onNextEpisode)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ActionChip(s.download, Icons.Default.Download, modifier = Modifier.weight(1f), onClick = onDownloadCurrent)
                    ActionChip(s.episodes, Icons.Default.Tune, modifier = Modifier.weight(1f), onClick = onOpenDetails)
                }
            }

            // Live Caption Sync Card
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(AniColors.BgSurface, RoundedCornerShape(10.dp))
                    .border(1.dp, AniColors.BorderSubtle, RoundedCornerShape(10.dp))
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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SmallSyncBtn("-1.0s", Modifier.weight(1f)) { onAdjustSubDelay(-1000L) }
                    SmallSyncBtn("-0.25s", Modifier.weight(1f)) { onAdjustSubDelay(-250L) }
                    SmallSyncBtn("+0.25s", Modifier.weight(1f)) { onAdjustSubDelay(250L) }
                    SmallSyncBtn("+1.0s", Modifier.weight(1f)) { onAdjustSubDelay(1000L) }
                    SmallSyncBtn("0s", Modifier.weight(1f), highlight = true) { onResetSubDelay() }
                }
            }

            // Source / Quality Switcher Drawer
            if (!session.isOffline && session.candidates.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(AniColors.BgSurface, RoundedCornerShape(10.dp))
                        .border(1.dp, AniColors.BorderSubtle, RoundedCornerShape(10.dp))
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
                        Text(
                            if (showSourceDrawer) "▲" else "▼",
                            color = AniColors.TextSecondary,
                            fontSize = 12.sp
                        )
                    }
                    if (showSourceDrawer) {
                        session.candidates.forEachIndexed { idx, cand ->
                            val isActive = idx == session.selectedIndex
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (isActive) AniColors.AccentSubtle else AniColors.BgElevated)
                                    .border(1.dp, if (isActive) AniColors.Accent else AniColors.BorderSubtle, RoundedCornerShape(8.dp))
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
                                        if (cand.isHls) StatusPill("HLS", AniColors.BgCanvas, AniColors.TextSecondary)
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
                    .background(AniColors.BgSurface, RoundedCornerShape(10.dp))
                    .border(1.dp, AniColors.BorderSubtle, RoundedCornerShape(10.dp))
                    .padding(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clickable { showDebug = !showDebug }
                ) {
                    Checkbox(checked = showDebug, onCheckedChange = { showDebug = it })
                    Icon(Icons.Default.BugReport, null, tint = AniColors.TextSecondary, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(s.streamDebugInspector, color = AniColors.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                }
                if (showDebug) {
                    val report = buildString {
                        appendLine("Anime: ${session.anime.title} (AL:${session.anime.anilistId} MAL:${session.anime.malId})")
                        appendLine("Episode: ${session.episode} | Mode: ${session.mode.wire} | Offline: ${session.isOffline}")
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
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = if (enabled) AniColors.TextPrimary else AniColors.TextMuted, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(5.dp))
        Text(
            label,
            color = if (enabled) AniColors.TextPrimary else AniColors.TextMuted,
            fontSize = 12.sp,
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
            .clip(RoundedCornerShape(6.dp))
            .background(if (highlight) AniColors.AccentSubtle else AniColors.BgElevated)
            .border(1.dp, if (highlight) AniColors.Accent else AniColors.BorderSubtle, RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (highlight) AniColors.AccentHover else AniColors.TextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold
        )
    }
}
