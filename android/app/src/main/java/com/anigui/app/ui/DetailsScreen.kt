package com.anigui.app.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.anigui.app.data.AnimeSearchResult
import com.anigui.app.data.CinemaClient
import com.anigui.app.data.DownloadJob
import com.anigui.app.data.DownloadStatus
import com.anigui.app.data.EpisodeFillerKind
import com.anigui.app.data.FranchiseEntry
import com.anigui.app.data.FranchiseGraph
import com.anigui.app.data.GenreCatalog
import com.anigui.app.data.MediaKind
import com.anigui.app.data.NextEpisodeCountdownFormatter
import com.anigui.app.data.SavedDownload
import com.anigui.app.data.WatchOrderBuilder
import com.anigui.app.data.WatchOrderMode
import com.anigui.app.data.WatchOrderNode
import com.anigui.app.data.computeNextUpEpisode
import com.anigui.app.data.normalizeWatchedMediaId
import com.anigui.app.data.nowUnix
import com.anigui.app.data.precedingEpisodesInSeason
import com.anigui.app.data.watchedEpisodeKey
import com.anigui.app.state.UiState
import kotlinx.coroutines.delay

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun DetailsScreen(
    ui: UiState,
    activeJobs: List<DownloadJob>,
    savedDownloads: List<SavedDownload>,
    onBack: () -> Unit,
    onSelectFranchise: (FranchiseEntry) -> Unit,
    onSelectSeriesSeason: (Int) -> Unit,
    onPlayEpisode: (AnimeSearchResult, String) -> Unit,
    onDownloadEpisodes: (AnimeSearchResult, List<String>) -> Unit,
    onSetStatusList: (AnimeSearchResult, String?) -> Unit,
    onToggleCollection: (AnimeSearchResult, String) -> Unit,
    onResolveRange: (String, List<String>) -> List<String>,
    onShareMedia: (AnimeSearchResult) -> Unit = {},
    onStartWatchParty: (AnimeSearchResult, String) -> Unit = { _, _ -> },
    onClickGenre: (MediaKind, String) -> Unit = { _, _ -> },
    onToggleHideFiller: (String) -> Unit = {},
    onSetEpisodesWatched: (AnimeSearchResult, List<String>, Boolean) -> Unit = { _, _, _ -> },
    onMarkAllPreviousWatched: (AnimeSearchResult, String, List<String>) -> Unit = { _, _, _ -> }
) {
    val s = LocalStrings.current
    val anime = ui.detailsAnime
    if (anime == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .screenCanvasBackground(),
            contentAlignment = Alignment.Center
        ) {
            Text(s.noResults, color = AniColors.TextSecondary)
        }
        return
    }

    val historyEntry = ui.history.firstOrNull { it.anilistId == anime.anilistId }
    val episodes = ui.detailsEpisodes
    val activeStatus = ui.library.statusListFor(anime.anilistId)
    val activeColIds = ui.library.collectionsFor(anime.anilistId).map { it.id }.toSet()
    val cleanMediaId = remember(anime.anilistId) { normalizeWatchedMediaId(anime.anilistId) }
    val watchedSet = remember(ui.watchedEpisodes, cleanMediaId) {
        val prefix = "$cleanMediaId::"
        ui.watchedEpisodes.entries
            .filter { (k, v) -> v.watched && k.startsWith(prefix) }
            .map { it.key.removePrefix(prefix) }
            .toSet()
    }
    val resumeMap = remember(ui.episodeResumes, cleanMediaId, historyEntry) {
        val out = ui.episodeResumes[cleanMediaId].orEmpty().toMutableMap()
        val hr = historyEntry?.resume
        if (historyEntry != null && hr != null && !out.containsKey(historyEntry.epNo)) {
            out[historyEntry.epNo] = hr
        }
        out
    }
    val inProgressSet = remember(resumeMap, watchedSet) {
        resumeMap.filter { (ep, r) ->
            ep !in watchedSet && r.posSecs > 0.0 && r.fraction() < 0.90f
        }.keys
    }
    val heroNextUp = remember(episodes, watchedSet, inProgressSet) {
        computeNextUpEpisode(episodes, watchedSet, inProgressSet)
    }

    val isMovieView = anime.isMovieDisplay(episodes.size.takeIf { it > 0 })
    // Determine primary CTA episode (Resume / Next Up / Play Next / Play Ep 1 / Play Movie)
    val (primaryEp, primaryLabel) = remember(historyEntry, episodes, anime.anilistId, isMovieView, heroNextUp, s) {
        val cleanPos = historyEntry?.resume?.cleanPosStr()
        if (isMovieView) {
            val lbl = if (historyEntry?.resume != null) {
                val suffix = if (cleanPos != null) " ($cleanPos)" else ""
                "${s.resumeMovie}$suffix"
            } else s.playMovie
            "1" to lbl
        } else {
            when {
                historyEntry?.resume != null -> {
                    val suffix = if (cleanPos != null) " ($cleanPos)" else ""
                    val tag = if (anime.isSeries()) historyEntry.epNo else "${s.resumeEp} ${historyEntry.epNo}"
                    val lbl = if (anime.isSeries()) "${s.play} $tag$suffix" else "$tag$suffix"
                    historyEntry.epNo to lbl
                }
                heroNextUp != null -> {
                    val tag = if (anime.isSeries()) heroNextUp else "${s.episodeShort} $heroNextUp"
                    heroNextUp to "${s.playNext} ($tag)"
                }
                historyEntry != null && episodes.isNotEmpty() -> {
                    val idx = episodes.indexOf(historyEntry.epNo)
                    val next = if (idx >= 0 && idx < episodes.lastIndex) episodes[idx + 1] else historyEntry.epNo
                    val tag = if (anime.isSeries()) next else "${s.episodeShort} $next"
                    next to "${s.playNext} ($tag)"
                }
                episodes.isNotEmpty() -> {
                    val first = episodes.first()
                    val lbl = if (anime.isSeries()) "${s.play} $first" else "${s.playEp} $first"
                    first to lbl
                }
                else -> "1" to "${s.playEp} 1"
            }
        }
    }

    var showPosterViewer by remember(anime.animeId) { mutableStateOf(false) }
    if (showPosterViewer && !anime.coverUrl.isNullOrBlank()) {
        FullScreenPosterDialog(
            imageUrl = anime.coverUrl!!,
            title = anime.title,
            onDismiss = { showPosterViewer = false }
        )
    }
    val latestEp = if (isMovieView) null else episodes.lastOrNull()

    var showFranchiseMenu by remember(anime.anilistId) { mutableStateOf(false) }
    var expandSynopsis by remember(anime.anilistId) { mutableStateOf(false) }
    var showBatchDrawer by remember(anime.anilistId) { mutableStateOf(false) }
    var batchSpec by remember(anime.anilistId) { mutableStateOf("") }
    var selectMode by remember(anime.anilistId) { mutableStateOf(false) }
    var selectedEps by remember(anime.anilistId) { mutableStateOf<Set<String>>(emptySet()) }
    var epFilter by remember(anime.anilistId) { mutableStateOf("") }
    var pageIndex by remember(anime.anilistId, episodes.size) {
        val lastIdx = historyEntry?.let { episodes.indexOf(it.epNo) }?.takeIf { it >= 0 } ?: 0
        mutableIntStateOf(lastIdx / 100)
    }

    val scrollState = rememberPreservedScrollState(key = "details:${ui.detailsScrollSessionId}")
    Column(
        modifier = Modifier
            .fillMaxSize()
            .screenCanvasBackground()
            .verticalScroll(scrollState)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Top Back & Format Bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onBack)
                    .padding(end = 8.dp, top = 4.dp, bottom = 4.dp)
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = AniColors.TextPrimary)
                Spacer(Modifier.width(6.dp))
                Text(s.back, color = AniColors.TextPrimary, fontWeight = FontWeight.SemiBold)
            }
            if (anime.format.isNotBlank()) {
                StatusPill(anime.format, AniColors.Accent)
            }
        }

        // Cinematic Hero Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlassSurface(
                    tier = GlassTier.Card,
                    shape = RoundedCornerShape(AniRadii.Card),
                    solidFill = AniColors.HeroBg,
                    solidBorder = AniColors.BorderSubtle
                )
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                PosterCard(
                    coverUrl = anime.coverUrl,
                    title = anime.title,
                    bottomProgress = historyEntry?.resume?.fraction(),
                    modifier = Modifier
                        .width(114.dp)
                        .clickable(enabled = !anime.coverUrl.isNullOrBlank()) { showPosterViewer = true }
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(anime.title, color = AniColors.TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp)
                    val subtitle = anime.romajiTitle.trim()
                    if (subtitle.isNotBlank() && !subtitle.equals("null", ignoreCase = true) && !subtitle.equals(anime.title.trim(), ignoreCase = true)) {
                        Text(subtitle, color = AniColors.TextSecondary, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        anime.averageScore?.let {
                            Text("$it${s.matchScore}", color = AniColors.NetflixGreen, fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
                        }
                        anime.seasonYear?.let { Text("$it", color = AniColors.TextSecondary, fontSize = 12.5.sp) }
                        if (anime.format.isNotBlank()) Text(anime.format, color = AniColors.TextSecondary, fontSize = 12.5.sp)
                        if (!isMovieView) {
                            val count = episodes.size.takeIf { it > 0 } ?: anime.episodesCount
                            count?.let { Text("$it ${s.episodes}", color = AniColors.TextSecondary, fontSize = 12.5.sp) }
                        }
                    }
                    if (anime.genres.isNotEmpty()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            anime.genres.take(5).forEach { g ->
                                val label = GenreCatalog.displayLabel(g, s.isArabic)
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(AniRadii.Pill))
                                        .background(AniColors.AccentSubtle.copy(alpha = 0.55f))
                                        .border(1.dp, AniColors.Accent.copy(alpha = 0.45f), RoundedCornerShape(AniRadii.Pill))
                                        .clickable { onClickGenre(anime.inferredMediaKind(), g) }
                                        .padding(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        text = label,
                                        color = AniColors.TextPrimary,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 11.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Upgraded Watch Order & Franchise Tree
            val watchOrder = remember(ui.detailsFranchise, ui.detailsFranchiseEdges, anime.anilistId) {
                WatchOrderBuilder.build(
                    FranchiseGraph(ui.detailsFranchise, ui.detailsFranchiseEdges),
                    anime.anilistId
                )
            }
            val completedIds = remember(ui.library.statusLists) {
                ui.library.statusLists.firstOrNull { it.id == "completed" }?.items?.toSet().orEmpty()
            }
            if (ui.detailsLoadingFranchise && ui.detailsFranchise.isEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(color = AniColors.Accent, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                    Text(s.seasonsMovies, color = AniColors.TextSecondary, fontSize = 12.sp)
                }
            } else if (ui.detailsFranchise.size > 1) {
                var orderMode by remember(anime.anilistId) { mutableStateOf(WatchOrderMode.WATCH_ORDER) }
                var sideExpanded by remember(anime.anilistId) { mutableStateOf(false) }
                var ovaFilterMode by remember(anime.anilistId) { mutableStateOf(0) } // 0=All, 1=Main, 2=OVAs & Specials
                val isOvaOrSpecial: (FranchiseEntry) -> Boolean = { entry ->
                    val nf = com.anigui.app.data.normalizeAnimeFormat(entry.format)
                    nf in setOf("OVA", "ONA", "SPECIAL", "RECAP", "MUSIC") || WatchOrderBuilder.isHeuristicSide(entry)
                }
                val hasOvaOrSide = remember(watchOrder) {
                    watchOrder.sideStories.isNotEmpty() || watchOrder.releaseOrder.any(isOvaOrSpecial)
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlassSurface(
                            tier = GlassTier.Elevated,
                            shape = RoundedCornerShape(AniRadii.Card),
                            solidFill = AniColors.BgElevated,
                            solidBorder = AniColors.BorderStrong
                        )
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Header + Pill Switcher ("ترتيب المشاهدة" vs "ترتيب الإصدار")
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = s.seasonsMovies,
                                color = AniColors.AccentHover,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 13.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            StatusPill("${ui.detailsFranchise.size}", AniColors.Accent)
                        }
                        IconButton(
                            onClick = { showFranchiseMenu = !showFranchiseMenu },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                if (showFranchiseMenu) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp,
                                contentDescription = null,
                                tint = AniColors.TextSecondary
                            )
                        }
                    }

                    // Default expanded view unless manually collapsed via caret
                    if (!showFranchiseMenu) {
                        LiquidGlassSegmentedControl(
                            options = listOf(
                                WatchOrderMode.WATCH_ORDER to s.watchOrderTab,
                                WatchOrderMode.RELEASE_ORDER to s.releaseOrderTab
                            ),
                            selected = orderMode,
                            onSelect = { orderMode = it },
                            modifier = Modifier.fillMaxWidth()
                        )

                        if (hasOvaOrSide) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf(
                                    0 to s.ovaFilterAll,
                                    1 to s.ovaFilterMain,
                                    2 to s.ovaFilterOvas
                                ).forEach { (modeVal, lbl) ->
                                    val selected = ovaFilterMode == modeVal
                                    Text(
                                        text = lbl,
                                        color = if (selected) AniColors.OnAccent else AniColors.TextSecondary,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        fontSize = 11.5.sp,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(AniRadii.Pill))
                                            .background(if (selected) AniColors.Accent else AniColors.BgSurface)
                                            .border(
                                                1.dp,
                                                if (selected) AniColors.AccentHover else AniColors.BorderSubtle,
                                                RoundedCornerShape(AniRadii.Pill)
                                            )
                                            .clickable { ovaFilterMode = modeVal }
                                            .padding(horizontal = 10.dp, vertical = 5.dp)
                                    )
                                }
                            }
                        }

                        if (ovaFilterMode == 2) {
                            val ovaNodes = remember(watchOrder) {
                                val fromSide = watchOrder.sideStories
                                val seen = fromSide.map { it.entry.anilistId }.toHashSet()
                                val extra = watchOrder.releaseOrder
                                    .filter { it.anilistId !in seen && isOvaOrSpecial(it) }
                                    .map { WatchOrderNode(it, 0, it.relationType.ifBlank { it.format }) }
                                fromSide + extra
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                for (node in ovaNodes) {
                                    val isCur = node.entry.anilistId == anime.anilistId
                                    val isWatched = !isCur && node.entry.anilistId in completedIds
                                    WatchOrderFlatCard(
                                        entry = node.entry,
                                        orderLabel = null,
                                        relationBadge = s.localizeRelationTag(node.relationTag),
                                        isCurrent = isCur,
                                        isWatched = isWatched,
                                        onClick = { if (!isCur) onSelectFranchise(node.entry) }
                                    )
                                }
                            }
                        } else if (orderMode == WatchOrderMode.WATCH_ORDER) {
                            if (watchOrder.mainStory.isNotEmpty()) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(AniColors.Accent)
                                    )
                                    Text(
                                        text = s.mainStoryTier,
                                        color = AniColors.TextPrimary,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.5.sp
                                    )
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
                                    watchOrder.mainStory.forEachIndexed { idx, node ->
                                        val isCur = node.entry.anilistId == anime.anilistId
                                        val isWatched = !isCur && node.entry.anilistId in completedIds
                                        val hasNext = idx < watchOrder.mainStory.lastIndex
                                        WatchOrderTimelineRow(
                                            node = node,
                                            stepLabel = "${node.orderNumber}",
                                            isCurrent = isCur,
                                            isWatched = isWatched,
                                            showConnectorTop = idx > 0,
                                            showConnectorBottom = hasNext,
                                            relationBadge = null,
                                            onClick = { if (!isCur) onSelectFranchise(node.entry) }
                                        )
                                    }
                                }
                            }

                            if (ovaFilterMode == 0 && watchOrder.sideStories.isNotEmpty()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(AniColors.BgSurface)
                                        .border(1.dp, AniColors.BorderSubtle, RoundedCornerShape(8.dp))
                                        .clickable { sideExpanded = !sideExpanded }
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "${s.sideStoriesTier} (${watchOrder.sideStories.size})",
                                        color = AniColors.TextSecondary,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp
                                    )
                                    Icon(
                                        if (sideExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                        contentDescription = null,
                                        tint = AniColors.TextSecondary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                if (sideExpanded) {
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        for (node in watchOrder.sideStories) {
                                            val isCur = node.entry.anilistId == anime.anilistId
                                            val isWatched = !isCur && node.entry.anilistId in completedIds
                                            WatchOrderFlatCard(
                                                entry = node.entry,
                                                orderLabel = null,
                                                relationBadge = s.localizeRelationTag(node.relationTag),
                                                isCurrent = isCur,
                                                isWatched = isWatched,
                                                onClick = { if (!isCur) onSelectFranchise(node.entry) }
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            val filteredRelease = if (ovaFilterMode == 1) {
                                watchOrder.releaseOrder.filterNot(isOvaOrSpecial)
                            } else {
                                watchOrder.releaseOrder
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                filteredRelease.forEachIndexed { idx, entry ->
                                    val isCur = entry.anilistId == anime.anilistId
                                    val isWatched = !isCur && entry.anilistId in completedIds
                                    WatchOrderFlatCard(
                                        entry = entry,
                                        orderLabel = "${idx + 1}",
                                        relationBadge = if (entry.relationType.isNotBlank() && entry.relationType != "ROOT" && entry.relationType != "CURRENT") {
                                            s.localizeRelationTag(entry.relationType).takeIf { it != s.relRelated }
                                        } else null,
                                        isCurrent = isCur,
                                        isWatched = isWatched,
                                        onClick = { if (!isCur) onSelectFranchise(entry) }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Primary CTA Bar
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    shape = AniButtonShape,
                    onClick = { onPlayEpisode(anime, primaryEp) },
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(primaryLabel, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(
                    shape = AniButtonShape,
                    onClick = { onDownloadEpisodes(anime, listOf(primaryEp)) }
                ) {
                    Icon(Icons.Default.Download, null, tint = AniColors.TextPrimary, modifier = Modifier.size(18.dp))
                }
                if (ui.syncServerUrl.isNotBlank()) {
                    OutlinedButton(
                        shape = AniButtonShape,
                        onClick = { onShareMedia(anime) }
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.Send, s.shareWithFriends, tint = AniColors.AccentHover, modifier = Modifier.size(18.dp))
                    }
                }
            }
            if (isMovieView) {
                OutlinedButton(
                    shape = AniButtonShape,
                    onClick = { onStartWatchParty(anime, "1") },
                    border = androidx.compose.foundation.BorderStroke(1.dp, AniColors.Accent.copy(alpha = 0.7f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.Group, null, tint = AniColors.AccentHover, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(s.watchParty, color = AniColors.AccentHover, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            } else {
                val wpTargetTag = if (anime.isSeries()) primaryEp else "${s.episodeShort} $primaryEp"
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        shape = AniButtonShape,
                        onClick = { onStartWatchParty(anime, primaryEp) },
                        border = androidx.compose.foundation.BorderStroke(1.dp, AniColors.Accent.copy(alpha = 0.7f)),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Group, null, tint = AniColors.AccentHover, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(
                            "${s.watchParty} ($wpTargetTag)",
                            color = AniColors.AccentHover,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (latestEp != null && latestEp != primaryEp) {
                        OutlinedButton(
                            shape = AniButtonShape,
                            onClick = { onPlayEpisode(anime, latestEp) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            val latestTag = if (anime.isSeries()) latestEp else "${s.episodeShort} $latestEp"
                            Text(
                                "${s.latest} ($latestTag)",
                                color = AniColors.TextPrimary,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // Expandable Synopsis
            if (anime.description.isNotBlank()) {
                val long = anime.description.length > 260
                val shown = if (!long || expandSynopsis) anime.description else anime.description.take(260) + "..."
                Text(shown, color = AniColors.TextSecondary, fontSize = 13.sp, lineHeight = 19.sp)
                if (long) {
                    Text(
                        if (expandSynopsis) s.showLess else s.readMore,
                        color = AniColors.AccentHover,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.5.sp,
                        modifier = Modifier.clickable { expandSynopsis = !expandSynopsis }
                    )
                }
            }

            // Status Lists Shelf (mutually exclusive)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(s.statusList, color = AniColors.TextSecondary, fontWeight = FontWeight.Bold, fontSize = 11.5.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (sl in ui.library.statusLists) {
                        val active = activeStatus?.id == sl.id
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(AniRadii.Pill))
                                .background(if (active) AniColors.NetflixRed else AniColors.BgElevated)
                                .border(1.dp, if (active) AniColors.NetflixRedHover else AniColors.BorderStrong, RoundedCornerShape(AniRadii.Pill))
                                .clickable { onSetStatusList(anime, if (active) null else sl.id) }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(s.localizeListName(sl.id, sl.name), color = if (active) AniColors.OnAccent else AniColors.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                        }
                    }
                }
            }

            // Collections Shelf (multi-select)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(s.collections, color = AniColors.TextSecondary, fontWeight = FontWeight.Bold, fontSize = 11.5.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (col in ui.library.collections) {
                        val active = col.id in activeColIds
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(AniRadii.Pill))
                                .background(if (active) AniColors.BadgeArabic.copy(alpha = 0.25f) else AniColors.BgElevated)
                                .border(1.dp, if (active) AniColors.BadgeArabic else AniColors.BorderStrong, RoundedCornerShape(AniRadii.Pill))
                                .clickable { onToggleCollection(anime, col.id) }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                s.localizeCollectionName(col.id, col.name),
                                color = if (active) AniColors.BadgeArabic else AniColors.TextPrimary,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }
        }

        if (!isMovieView) {
            val seasons = remember(episodes) {
                episodes.mapNotNull { CinemaClient.parseSeasonEpisodeToken(it)?.first }.distinct().sorted()
            }
            val activeSeasonEps = remember(episodes, seasons, ui.selectedSeriesSeason, anime.anilistId) {
                if (anime.isSeries() && seasons.isNotEmpty()) {
                    val targetS = if (ui.selectedSeriesSeason in seasons) ui.selectedSeriesSeason else seasons.first()
                    episodes.filter { CinemaClient.parseSeasonEpisodeToken(it)?.first == targetS }
                } else episodes
            }
            val epTitleMap = remember(ui.detailsSeriesEpisodes) {
                ui.detailsSeriesEpisodes.associate { it.token to it.title }
            }
            val fillerMap = ui.detailsFillerMap?.takeIf {
                !anime.isCinema() && it.hasFillerOrRecap && ui.detailsAnime?.anilistId == anime.anilistId
            }
            val hideFillerActive = fillerMap != null &&
                anime.anilistId.removePrefix("al:").trim() in ui.hideFillerAnimeIds
            val displaySeasonEps = remember(activeSeasonEps, fillerMap, hideFillerActive) {
                if (hideFillerActive && fillerMap != null) {
                    activeSeasonEps.filterNot { fillerMap.isSkipCandidate(it) }
                } else {
                    activeSeasonEps
                }
            }
            val seasonWatchedCount = remember(displaySeasonEps, watchedSet) {
                displaySeasonEps.count { it in watchedSet }
            }
            val seasonNextUp = remember(displaySeasonEps, watchedSet, inProgressSet) {
                computeNextUpEpisode(displaySeasonEps, watchedSet, inProgressSet)
            }
            val haptics = LocalHapticFeedback.current
            var longPressedEp by remember(anime.anilistId) { mutableStateOf<String?>(null) }

            longPressedEp?.let { targetEp ->
                val isTargetWatched = targetEp in watchedSet
                val prevEpsForTarget = remember(displaySeasonEps, targetEp) {
                    precedingEpisodesInSeason(displaySeasonEps, targetEp)
                }
                val epLabel = if (anime.isSeries()) targetEp else "${s.episodeShort} $targetEp"
                AlertDialog(
                    onDismissRequest = { longPressedEp = null },
                    containerColor = AniColors.BgElevated,
                    title = {
                        Text(
                            text = epLabel,
                            color = AniColors.TextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        )
                    },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(AniRadii.Tile))
                                    .background(if (isTargetWatched) AniColors.BgSurface else AniColors.EpWatchedBg)
                                    .border(
                                        1.dp,
                                        if (isTargetWatched) AniColors.BorderStrong else AniColors.EpWatchedBorder,
                                        RoundedCornerShape(AniRadii.Tile)
                                    )
                                    .clickable {
                                        onSetEpisodesWatched(anime, listOf(targetEp), !isTargetWatched)
                                        longPressedEp = null
                                    }
                                    .padding(horizontal = 12.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = if (isTargetWatched) Icons.Default.Close else Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = if (isTargetWatched) AniColors.TextSecondary else AniColors.EpWatchedAccent,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = if (isTargetWatched) s.markAsUnwatched else s.markAsWatched,
                                    color = if (isTargetWatched) AniColors.TextPrimary else AniColors.EpWatchedAccent,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.5.sp
                                )
                            }
                            if (prevEpsForTarget.isNotEmpty()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(AniRadii.Tile))
                                        .background(AniColors.BgSurface)
                                        .border(1.dp, AniColors.BorderStrong, RoundedCornerShape(AniRadii.Tile))
                                        .clickable {
                                            onMarkAllPreviousWatched(anime, targetEp, displaySeasonEps)
                                            longPressedEp = null
                                        }
                                        .padding(horizontal = 12.dp, vertical = 11.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = null,
                                        tint = AniColors.EpWatchedAccent,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = s.markAllPreviousAsWatched,
                                        color = AniColors.TextPrimary,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.5.sp
                                    )
                                }
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { longPressedEp = null }) {
                            Text(s.cancel, color = AniColors.TextSecondary)
                        }
                    }
                )
            }

            // Live Next Episode Countdown Banner (ongoing Anime & TV Series only)
            val nextEp = ui.detailsNextEpisode
            if (nextEp != null && !isMovieView && nextEp.anilistId == anime.anilistId.removePrefix("al:").trim()) {
                var countdownNowSec by remember(nextEp.anilistId, nextEp.airingAtUnix, nextEp.dateOnly) {
                    mutableLongStateOf(nowUnix())
                }
                LaunchedEffect(nextEp.anilistId, nextEp.airingAtUnix, nextEp.dateOnly) {
                    while (true) {
                        val diff = nextEp.airingAtUnix - countdownNowSec
                        val delayMs = if (!nextEp.dateOnly && diff in 1L..3600L) 1_000L else 30_000L
                        delay(delayMs)
                        countdownNowSec = nowUnix()
                    }
                }
                val countdown = NextEpisodeCountdownFormatter.formatDetailsCountdown(nextEp, countdownNowSec, s.isArabic)
                if (countdown != null) {
                    val iconVec = when {
                        countdown.justAired -> Icons.Rounded.CheckCircle
                        countdown.isSeries -> Icons.Rounded.Event
                        else -> Icons.Rounded.Schedule
                    }
                    val iconTint = if (countdown.justAired) Color(0xFF10B981) else AniColors.AccentHover
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .liquidGlassSurface(
                                tier = GlassTier.Card,
                                shape = RoundedCornerShape(AniRadii.Card),
                                solidFill = AniColors.BgSurface,
                                solidBorder = Color.White.copy(alpha = 0.10f)
                            )
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = iconVec,
                            contentDescription = null,
                            tint = iconTint,
                            modifier = Modifier.size(18.dp)
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = countdown.primary,
                                color = AniColors.TextPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.5.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (!countdown.subtext.isNullOrBlank()) {
                                Text(
                                    text = countdown.subtext,
                                    color = AniColors.TextSecondary,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            // Episodes Section
            Column(
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlassSurface(
                    tier = GlassTier.Card,
                    shape = RoundedCornerShape(AniRadii.Card),
                    solidFill = AniColors.SectionBg,
                    solidBorder = AniColors.BorderSubtle
                )
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(s.episodes, color = AniColors.TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
                    StatusPill("${displaySeasonEps.size}", AniColors.Accent)
                    if (displaySeasonEps.isNotEmpty()) {
                        val progressFrac = (seasonWatchedCount.toFloat() / displaySeasonEps.size.toFloat()).coerceIn(0f, 1f)
                        val counterText = if (s.isArabic) "\u2066$seasonWatchedCount / ${displaySeasonEps.size}\u2069" else "$seasonWatchedCount / ${displaySeasonEps.size}"
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(AniRadii.Badge))
                                .background(AniColors.EpWatchedBg)
                                .border(1.dp, AniColors.EpWatchedBorder, RoundedCornerShape(AniRadii.Badge))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = AniColors.EpWatchedAccent,
                                    modifier = Modifier.size(11.dp)
                                )
                                Text(
                                    text = counterText,
                                    color = AniColors.EpWatchedAccent,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1
                                )
                            }
                            if (progressFrac > 0f) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomStart)
                                        .matchParentSize()
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.BottomStart)
                                            .fillMaxWidth(progressFrac)
                                            .height(2.dp)
                                            .background(AniColors.EpWatchedAccent)
                                    )
                                }
                            }
                        }
                    }
                }
                if (ui.detailsLoadingEpisodes) {
                    CircularProgressIndicator(color = AniColors.Accent, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                }
            }

            if (anime.isSeries() && seasons.size > 1) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    for (seasonNum in seasons) {
                        val active = ui.selectedSeriesSeason == seasonNum
                        Text(
                            "${s.seasonLabel} $seasonNum",
                            color = if (active) AniColors.OnAccent else AniColors.TextSecondary,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            fontSize = 12.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(AniRadii.Pill))
                                .background(if (active) AniColors.NetflixRed else AniColors.BgElevated)
                                .border(1.dp, if (active) AniColors.NetflixRedHover else AniColors.BorderStrong, RoundedCornerShape(AniRadii.Pill))
                                .clickable { onSelectSeriesSeason(seasonNum) }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            // Action toolbar: Batch/Range, Download Season, Select Multiple, Hide Filler
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(onClick = { showBatchDrawer = !showBatchDrawer }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp), shape = AniButtonShape) {
                    Text(s.batchRange, color = AniColors.TextPrimary, fontSize = 12.sp)
                }
                if (activeSeasonEps.isNotEmpty()) {
                    OutlinedButton(onClick = { onDownloadEpisodes(anime, displaySeasonEps) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp), shape = AniButtonShape) {
                        Text(s.downloadSeason, color = AniColors.TextPrimary, fontSize = 12.sp)
                    }
                    OutlinedButton(
                        shape = AniButtonShape,
                        onClick = {
                            selectMode = !selectMode
                            if (!selectMode) selectedEps = emptySet()
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(s.selectMultiple, color = if (selectMode) AniColors.AccentHover else AniColors.TextPrimary, fontSize = 12.sp)
                    }
                }
                if (fillerMap != null) {
                    val chipShape = RoundedCornerShape(AniRadii.Pill)
                    Box(
                        modifier = Modifier
                            .then(
                                if (hideFillerActive) {
                                    Modifier
                                        .clip(chipShape)
                                        .background(Color(0x38F59E0B))
                                        .border(1.dp, Color(0xFFF59E0B), chipShape)
                                } else {
                                    Modifier.liquidGlassSurface(
                                        tier = GlassTier.Chip,
                                        shape = chipShape,
                                        solidFill = AniColors.BgElevated,
                                        solidBorder = AniColors.BorderStrong
                                    )
                                }
                            )
                            .clickable { onToggleHideFiller(anime.anilistId) }
                            .padding(horizontal = 12.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = "${s.hideFillerLabel} (${fillerMap.fillerOrRecapCount})",
                            color = if (hideFillerActive) Color(0xFFFCD34D) else AniColors.TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp
                        )
                    }
                }
            }

            // Collapsible Batch / Range Drawer
            if (showBatchDrawer) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(AniColors.BgSurface, RoundedCornerShape(8.dp))
                        .border(1.dp, AniColors.BorderStrong, RoundedCornerShape(8.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = batchSpec,
                        onValueChange = { batchSpec = it },
                        placeholder = { Text(s.rangeHint, color = AniColors.TextMuted) },
                        singleLine = true,
                        colors = aniTextFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            shape = AniButtonShape,
                            onClick = {
                                val resolved = onResolveRange(batchSpec, episodes)
                                if (resolved.isNotEmpty()) onPlayEpisode(anime, resolved.first())
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AniColors.Accent,
                                contentColor = AniColors.OnAccent
                            ),
                            modifier = Modifier.weight(1f)
                        ) { Text(s.playRange, fontSize = 12.sp) }
                        OutlinedButton(
                            shape = AniButtonShape,
                            onClick = {
                                val resolved = onResolveRange(batchSpec, episodes)
                                if (resolved.isNotEmpty()) onDownloadEpisodes(anime, resolved)
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text(s.downloadRange, color = AniColors.TextPrimary, fontSize = 12.sp) }
                    }
                }
            }

            // Multi-select Download & Watched Bar
            if (selectMode) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(AniColors.AccentSubtle, RoundedCornerShape(8.dp))
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                s.selectAll,
                                color = AniColors.TextPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                modifier = Modifier.clickable {
                                    val scopeEps = activeSeasonEps.ifEmpty { episodes }
                                    selectedEps = scopeEps.toSet()
                                }
                            )
                            Text(
                                s.clear,
                                color = AniColors.TextSecondary,
                                fontSize = 12.sp,
                                modifier = Modifier.clickable { selectedEps = emptySet() }
                            )
                        }
                        Button(
                            shape = AniButtonShape,
                            onClick = {
                                val scopeEps = activeSeasonEps.ifEmpty { episodes }
                                val list = scopeEps.filter { it in selectedEps }
                                if (list.isNotEmpty()) {
                                    onDownloadEpisodes(anime, list)
                                    selectMode = false
                                    selectedEps = emptySet()
                                }
                            },
                            enabled = selectedEps.isNotEmpty(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AniColors.Accent,
                                contentColor = AniColors.OnAccent
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(34.dp)
                        ) {
                            Text("${s.downloadSelected} (${selectedEps.size})", fontSize = 12.sp)
                        }
                    }
                    if (selectedEps.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val scopeEps = displaySeasonEps.ifEmpty { episodes }
                            val orderedSel = scopeEps.filter { it in selectedEps }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(AniRadii.Tile))
                                    .background(AniColors.EpWatchedBg)
                                    .border(1.dp, AniColors.EpWatchedBorder, RoundedCornerShape(AniRadii.Tile))
                                    .clickable {
                                        onSetEpisodesWatched(anime, orderedSel, true)
                                        selectMode = false
                                        selectedEps = emptySet()
                                    }
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                            ) {
                                Text(
                                    text = s.markAsWatched,
                                    color = AniColors.EpWatchedAccent,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.5.sp
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(AniRadii.Tile))
                                    .background(AniColors.BgSurface)
                                    .border(1.dp, AniColors.BorderStrong, RoundedCornerShape(AniRadii.Tile))
                                    .clickable {
                                        onSetEpisodesWatched(anime, orderedSel, false)
                                        selectMode = false
                                        selectedEps = emptySet()
                                    }
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                            ) {
                                Text(
                                    text = s.markAsUnwatched,
                                    color = AniColors.TextPrimary,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 11.5.sp
                                )
                            }
                            if (orderedSel.size == 1 && precedingEpisodesInSeason(scopeEps, orderedSel.first()).isNotEmpty()) {
                                val target = orderedSel.first()
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(AniRadii.Tile))
                                        .background(AniColors.BgSurface)
                                        .border(1.dp, AniColors.EpWatchedBorder, RoundedCornerShape(AniRadii.Tile))
                                        .clickable {
                                            onMarkAllPreviousWatched(anime, target, scopeEps)
                                            selectMode = false
                                            selectedEps = emptySet()
                                        }
                                        .padding(horizontal = 10.dp, vertical = 5.dp)
                                ) {
                                    Text(
                                        text = s.markAllPreviousAsWatched,
                                        color = AniColors.EpWatchedAccent,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 11.5.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Filter Ep #
            if (episodes.size > 12) {
                OutlinedTextField(
                    value = epFilter,
                    onValueChange = { epFilter = it },
                    placeholder = { Text(s.filterEpHint, color = AniColors.TextMuted, fontSize = 12.sp) },
                    singleLine = true,
                    colors = aniTextFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // Pagination tabs for >100 episodes
            val filteredEps = if (epFilter.isBlank()) displaySeasonEps else displaySeasonEps.filter { tok ->
                tok.contains(epFilter.trim(), ignoreCase = true) ||
                    (epTitleMap[tok]?.contains(epFilter.trim(), ignoreCase = true) == true)
            }
            val pageCount = ((filteredEps.size - 1) / 100) + 1
            val safePage = pageIndex.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
            if (pageCount > 1) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    for (p in 0 until pageCount) {
                        val start = p * 100 + 1
                        val end = minOf((p + 1) * 100, filteredEps.size)
                        val active = p == safePage
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (active) AniColors.NetflixRed else AniColors.BgElevated)
                                .clickable { pageIndex = p }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text("$start–$end", color = if (active) AniColors.OnAccent else Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    }
                }
            }

            val pageSlice = filteredEps.drop(safePage * 100).take(100)
            val epRows = pageSlice.chunked(3)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (row in epRows) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (ep in row) {
                            val isSaved = savedDownloads.any { it.anilistId == anime.anilistId && it.episode == ep }
                            val isDownloading = activeJobs.any {
                                it.anilistId == anime.anilistId && it.episode == ep &&
                                    (it.status == DownloadStatus.Downloading ||
                                        it.status == DownloadStatus.Queued ||
                                        it.status == DownloadStatus.Muxing)
                            }
                            val isWatched = ep in watchedSet
                            val epResume = if (isWatched) null else resumeMap[ep]?.takeIf { it.posSecs > 0.0 && it.fraction() < 0.90f }
                            val isResumed = epResume != null
                            val isNextUp = seasonNextUp == ep && !isWatched && !isResumed
                            val isSelected = ep in selectedEps
                            val tileShape = RoundedCornerShape(AniRadii.Tile)

                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(64.dp)
                                    .graphicsLayer { alpha = if (isWatched && !isSelected) 0.80f else 1f }
                                    .liquidGlassSurface(
                                        tier = GlassTier.Elevated,
                                        shape = tileShape,
                                        accentBorder = when {
                                            isSelected -> AniColors.Accent
                                            isNextUp -> AniColors.EpNextBorder
                                            isWatched -> AniColors.EpWatchedBorder
                                            isSaved -> AniColors.BadgeArabic.copy(alpha = 0.65f)
                                            else -> null
                                        },
                                        solidFill = when {
                                            isSelected -> AniColors.AccentSubtle
                                            isWatched -> AniColors.TileBg
                                            else -> AniColors.TileBg
                                        },
                                        solidBorder = when {
                                            isSelected -> AniColors.Accent
                                            isNextUp -> AniColors.EpNextBorder
                                            isWatched -> AniColors.EpWatchedBorder
                                            isSaved -> AniColors.BadgeArabic.copy(alpha = 0.55f)
                                            else -> AniColors.BorderSubtle
                                        }
                                    )
                                    .then(
                                        if (isWatched && !isSelected) {
                                            Modifier.background(AniColors.EpWatchedBg, tileShape)
                                        } else {
                                            Modifier
                                        }
                                    )
                                    .then(
                                        if (isNextUp && !isSelected) {
                                            Modifier.border(1.4.dp, AniColors.EpNextBorder, tileShape)
                                        } else {
                                            Modifier
                                        }
                                    )
                                    .combinedClickable(
                                        onClick = {
                                            if (selectMode) {
                                                selectedEps = if (isSelected) selectedEps - ep else selectedEps + ep
                                            } else {
                                                onPlayEpisode(anime, ep)
                                            }
                                        },
                                        onLongClick = {
                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                            longPressedEp = ep
                                        }
                                    )
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        val epTitleText = if (anime.isSeries()) ep else "${s.episodeShort} $ep"
                                        Text(
                                            epTitleText,
                                            color = AniColors.TextPrimary,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 12.5.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (!selectMode) {
                                            Box(
                                                modifier = Modifier
                                                    .size(26.dp)
                                                    .clip(CircleShape)
                                                    .clickable { if (!isSaved) onDownloadEpisodes(anime, listOf(ep)) },
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    if (isSaved) Icons.Default.CheckCircle else Icons.Default.Download,
                                                    contentDescription = null,
                                                    tint = if (isSaved) AniColors.BadgeArabic else AniColors.TextMuted,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        }
                                    }
                                    if (isSelected) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                                        ) {
                                            Icon(
                                                Icons.Rounded.Check,
                                                contentDescription = null,
                                                tint = AniColors.AccentHover,
                                                modifier = Modifier.size(13.dp)
                                            )
                                            Text(
                                                s.selected,
                                                color = AniColors.AccentHover,
                                                fontSize = 10.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    } else {
                                        val sub = when {
                                            isDownloading -> s.downloading
                                            isResumed -> s.epResumeLabel
                                            isWatched -> s.epWatchedBadge
                                            isSaved -> s.offlineReady
                                            isNextUp -> s.nextUp
                                            else -> epTitleMap[ep]?.takeIf { it.isNotBlank() } ?: s.play
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Text(
                                                sub,
                                                color = when {
                                                    isDownloading -> AniColors.AccentHover
                                                    isResumed -> AniColors.EpProgressBar
                                                    isWatched -> AniColors.EpWatchedAccent
                                                    isSaved -> AniColors.BadgeArabic
                                                    isNextUp -> Color.White
                                                    else -> AniColors.TextSecondary
                                                },
                                                fontWeight = if (isWatched || isResumed || isNextUp) FontWeight.SemiBold else FontWeight.Normal,
                                                fontSize = 10.5.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            val epFillerKind = fillerMap?.kindForEpisodeToken(ep)
                                            if (epFillerKind != null) {
                                                val (fLabel, fColor) = when (epFillerKind) {
                                                    EpisodeFillerKind.Filler -> s.fillerBadge to Color(0xFFF59E0B)
                                                    EpisodeFillerKind.Recap -> s.recapBadge to Color(0xFFA855F7)
                                                    EpisodeFillerKind.Canon -> s.canonBadge to Color(0xFF10B981)
                                                }
                                                Text(
                                                    text = fLabel,
                                                    color = fColor,
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 9.sp,
                                                    maxLines = 1,
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(4.dp))
                                                        .background(fColor.copy(alpha = 0.16f))
                                                        .border(0.7.dp, fColor.copy(alpha = 0.55f), RoundedCornerShape(4.dp))
                                                        .padding(horizontal = 4.dp, vertical = 1.dp)
                                                )
                                            }
                                            if (!selectMode) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(22.dp)
                                                        .clip(CircleShape)
                                                        .background(AniColors.AccentSubtle)
                                                        .clickable { onStartWatchParty(anime, ep) },
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Icon(
                                                        Icons.Rounded.Group,
                                                        contentDescription = s.watchParty,
                                                        tint = AniColors.AccentHover,
                                                        modifier = Modifier.size(13.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                                if (isResumed && epResume != null) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.BottomCenter)
                                            .fillMaxWidth()
                                            .height(3.dp)
                                            .background(Color.White.copy(alpha = 0.14f))
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth(epResume.fraction().coerceIn(0.03f, 1f))
                                                .height(3.dp)
                                                .background(AniColors.EpProgressBar)
                                        )
                                    }
                                }
                            }
                        }
                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        }
        Spacer(Modifier.height(LocalFloatingNavBottomPadding.current))
    }
}

@Composable
private fun WatchOrderTimelineRow(
    node: WatchOrderNode,
    stepLabel: String,
    isCurrent: Boolean,
    isWatched: Boolean,
    showConnectorTop: Boolean,
    showConnectorBottom: Boolean,
    relationBadge: String?,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Timeline spine: top line + numbered node circle + bottom line
        Column(
            modifier = Modifier
                .width(30.dp)
                .padding(vertical = 0.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .width(2.dp)
                    .height(14.dp)
                    .background(if (showConnectorTop) AniColors.Accent.copy(alpha = 0.45f) else Color.Transparent)
            )
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            isCurrent -> AniColors.Accent
                            isWatched -> AniColors.BadgeArabic.copy(alpha = 0.25f)
                            else -> AniColors.BgSurface
                        }
                    )
                    .border(
                        1.2.dp,
                        when {
                            isCurrent -> AniColors.AccentHover
                            isWatched -> AniColors.BadgeArabic
                            else -> AniColors.BorderStrong
                        },
                        CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stepLabel,
                    color = if (isCurrent) AniColors.OnAccent else AniColors.TextPrimary,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 11.sp
                )
            }
            Box(
                modifier = Modifier
                    .width(2.dp)
                    .height(14.dp)
                    .background(if (showConnectorBottom) AniColors.Accent.copy(alpha = 0.45f) else Color.Transparent)
            )
        }
        Spacer(Modifier.width(6.dp))
        Box(
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 3.dp)
        ) {
            WatchOrderFlatCard(
                entry = node.entry,
                orderLabel = null,
                relationBadge = relationBadge,
                isCurrent = isCurrent,
                isWatched = isWatched,
                onClick = onClick
            )
        }
    }
}

@Composable
private fun WatchOrderFlatCard(
    entry: FranchiseEntry,
    orderLabel: String?,
    relationBadge: String?,
    isCurrent: Boolean,
    isWatched: Boolean,
    onClick: () -> Unit
) {
    val s = LocalStrings.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(if (isCurrent) AniColors.AccentSubtle else AniColors.BgSurface)
            .border(
                1.dp,
                if (isCurrent) AniColors.Accent else AniColors.BorderSubtle,
                RoundedCornerShape(9.dp)
            )
            .clickable(onClick = onClick)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (orderLabel != null) {
            Text(
                "$orderLabel.",
                color = if (isCurrent) AniColors.AccentHover else AniColors.TextMuted,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp
            )
        }
        PosterCard(
            coverUrl = entry.coverUrl,
            title = entry.title,
            compact = true,
            modifier = Modifier
                .width(38.dp)
                .height(54.dp)
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = entry.title,
                color = AniColors.TextPrimary,
                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.SemiBold,
                fontSize = 13.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            val metaParts = listOfNotNull(
                s.localizeFormatTag(entry.format).takeIf { it.isNotBlank() },
                entry.seasonYear?.toString(),
                if (!entry.isMovieDisplay()) entry.episodesCount?.let { "$it ${s.episodeShort}" } else null
            ).joinToString(" · ")
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (relationBadge != null) {
                    Text(
                        text = relationBadge,
                        color = Color(0xFFC084FC),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color(0x2EA855F7))
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    )
                }
                if (metaParts.isNotBlank()) {
                    Text(
                        text = metaParts,
                        color = AniColors.TextSecondary,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (isCurrent) {
                StatusPill(s.watchingNowBadge, AniColors.Accent)
            }
            if (isWatched) {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = s.watched,
                    tint = AniColors.BadgeArabic,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun FullScreenPosterDialog(
    imageUrl: String,
    title: String,
    onDismiss: () -> Unit
) {
    var scale by remember { mutableStateOf(1f) }
    var offset by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    val transformState = androidx.compose.foundation.gestures.rememberTransformableState { zoomChange, panChange, _ ->
        val nextScale = (scale * zoomChange).coerceIn(1f, 4f)
        scale = nextScale
        offset = if (nextScale > 1f) offset + panChange else androidx.compose.ui.geometry.Offset.Zero
    }

    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.92f))
                .clickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                ),
            contentAlignment = Alignment.Center
        ) {
            coil.compose.AsyncImage(
                model = imageUrl,
                contentDescription = title,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp)
                    .clickable(
                        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
                    .graphicsLayer(
                        scaleX = scale,
                        scaleY = scale,
                        translationX = offset.x,
                        translationY = offset.y
                    )
                    .transformable(state = transformState)
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(16.dp)
                    .background(Color.Black.copy(alpha = 0.6f), CircleShape)
            ) {
                Icon(Icons.Default.Close, contentDescription = "Close", tint = Color.White)
            }
        }
    }
}
