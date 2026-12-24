package com.anigui.app.ui

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.anigui.app.data.AnimeSearchResult
import com.anigui.app.data.LatestEpisodeAlert
import com.anigui.app.data.MediaFilter
import com.anigui.app.data.MediaKind
import com.anigui.app.data.NextEpisodeCountdownFormatter
import com.anigui.app.data.NextEpisodeInfo
import com.anigui.app.data.WatchHistoryEntry
import com.anigui.app.data.nowUnix
import com.anigui.app.state.UiState
import kotlinx.coroutines.delay

@Composable
fun HomeScreen(
    ui: UiState,
    onSelectMediaFilter: (MediaFilter) -> Unit,
    onRefresh: () -> Unit,
    onClearHistory: () -> Unit,
    onBrowseAnime: () -> Unit,
    onPlayContinue: (WatchHistoryEntry) -> Unit,
    onOpenDetails: (AnimeSearchResult) -> Unit,
    onRequestRemoveCw: (WatchHistoryEntry) -> Unit,
    onConfirmRemoveCw: () -> Unit,
    onDismissRemoveCw: () -> Unit,
    onPlayLatest: (LatestEpisodeAlert) -> Unit,
    onSeeAllUpcoming: () -> Unit = {}
) {
    val s = LocalStrings.current
    val cwItems = ui.visibleContinueWatching.filter { entry ->
        val kind = when {
            entry.anilistId.startsWith("mv_") -> MediaKind.Movie
            entry.anilistId.startsWith("tv_") -> MediaKind.Series
            else -> ui.library.catalog[entry.anilistId]?.inferredMediaKind() ?: MediaKind.Anime
        }
        ui.mediaFilter.matches(kind)
    }

    val glassOn = LocalLiquidGlassEnabled.current
    val homeScrollState = rememberPreservedScrollState(key = "home:${ui.mediaFilter.name}")
    Column(
        modifier = Modifier
            .fillMaxSize()
            .screenCanvasBackground()
            .verticalScroll(homeScrollState)
            .padding(vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            for (f in MediaFilter.entries) {
                val selected = ui.mediaFilter == f
                val lbl = when (f) {
                    MediaFilter.All -> s.mediaAll
                    MediaFilter.Anime -> s.mediaAnime
                    MediaFilter.Movie -> s.mediaMovies
                    MediaFilter.Series -> s.mediaSeries
                }
                val chipShape = RoundedCornerShape(AniRadii.Pill)
                Text(
                    lbl,
                    color = if (selected) AniColors.OnAccent else AniColors.TextSecondary,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    fontSize = 12.5.sp,
                    modifier = Modifier
                        .then(
                            if (selected) {
                                Modifier
                                    .clip(chipShape)
                                    .background(AniColors.NetflixRed)
                                    .border(1.dp, AniColors.NetflixRedHover, chipShape)
                            } else {
                                Modifier.liquidGlassSurface(
                                    tier = GlassTier.Chip,
                                    shape = chipShape,
                                    solidFill = AniColors.BgSurface,
                                    solidBorder = AniColors.BorderSubtle
                                )
                            }
                        )
                        .clickable { onSelectMediaFilter(f) }
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                )
            }
        }
        // Section 1: Continue Watching
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        s.continueWatching,
                        color = AniColors.TextPrimary,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 20.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    StatusPill("${cwItems.size}", AniColors.Accent)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onRefresh) {
                        Icon(Icons.Default.Refresh, contentDescription = s.refresh, tint = AniColors.TextSecondary)
                    }
                    if (cwItems.isNotEmpty()) {
                        IconButton(onClick = onClearHistory) {
                            Icon(Icons.Default.DeleteSweep, contentDescription = s.clearHistory, tint = AniColors.TextSecondary)
                        }
                    }
                }
            }

            if (cwItems.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .liquidGlassSurface(
                            tier = GlassTier.Card,
                            shape = RoundedCornerShape(AniRadii.Card),
                            solidFill = AniColors.HeroBg,
                            solidBorder = AniColors.BorderSubtle
                        )
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(s.continueWatching, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    Text(s.emptyCwDesc, color = AniColors.TextSecondary, fontSize = 13.sp)
                    Button(
                        shape = AniButtonShape,
                        onClick = onBrowseAnime,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AniColors.Accent,
                            contentColor = AniColors.OnAccent
                        )
                    ) {
                        Icon(Icons.Default.Explore, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(s.browseAnime)
                    }
                }
            } else {
                StackedDeckCarousel(
                    items = cwItems,
                    key = { _, entry -> "${entry.anilistId}_${entry.epNo}" },
                    cardWidth = 172.dp,
                    smallRowCardWidth = 158.dp,
                    onFocusedItemClick = onPlayContinue
                ) { entry, width, deckModifier, overlayModifier, isFocused, onCardClick ->
                    val cat = remember(entry.anilistId, entry.title, ui.library.catalog) {
                        resolveContinueWatchingAnime(entry, ui)
                    }
                    ContinueWatchingCard(
                        entry = entry,
                        anime = cat,
                        cardWidth = width,
                        modifier = deckModifier,
                        overlayModifier = overlayModifier,
                        actionsEnabled = isFocused,
                        onCardClick = onCardClick,
                        onPlay = { onPlayContinue(entry) },
                        onInfo = { onOpenDetails(cat) },
                        onRemove = { onRequestRemoveCw(entry) }
                    )
                }
            }
        }

        // Section 2: Latest Episodes (from active Watching + Continue Watching)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(s.latestEpisodes, color = AniColors.TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp)
                    if (ui.checkingLatest) {
                        CircularProgressIndicator(color = AniColors.Accent, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                    } else if (ui.latestEpisodes.isNotEmpty()) {
                        StatusPill("${ui.latestEpisodes.size}", AniColors.BadgeArabic)
                    }
                }
            }

            if (ui.latestEpisodes.isEmpty() && !ui.checkingLatest) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlassSurface(
                            tier = GlassTier.Card,
                            shape = RoundedCornerShape(AniRadii.Card),
                            solidFill = AniColors.BgSurface,
                            solidBorder = AniColors.BorderSubtle
                        )
                        .padding(16.dp)
                ) {
                    Text(s.latestEpisodesEmpty, color = AniColors.TextSecondary, fontSize = 13.sp)
                }
            } else {
                // Adaptive responsive grid inside vertical scroll (2 cols phone, 3-4 cols tablet/landscape)
                val screenWidthDp = LocalConfiguration.current.screenWidthDp
                val latestCols = when {
                    screenWidthDp >= 900 -> 4
                    screenWidthDp >= 600 -> 3
                    else -> 2
                }
                val rows = ui.latestEpisodes.chunked(latestCols)
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    for (pair in rows) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            for (alert in pair) {
                                LatestEpisodeCard(
                                    alert = alert,
                                    modifier = Modifier.weight(1f),
                                    onPlay = { onPlayLatest(alert) },
                                    onInfo = { onOpenDetails(alert.anime) }
                                )
                            }
                            repeat(latestCols - pair.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(LocalFloatingNavBottomPadding.current))
    }

    // Remove from Continue Watching Confirmation Modal
    if (ui.removeCwTarget != null) {
        LiquidGlassModal(
            onDismissRequest = onDismissRemoveCw,
            maxWidth = 380.dp
        ) {
            Text(s.removeFromCwTitle, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text(ui.removeCwTarget.title, color = AniColors.AccentHover, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
            Text(s.removeFromCwBody, color = AniColors.TextSecondary, fontSize = 13.sp)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                LiquidGlassButton(
                    text = s.cancel,
                    primary = false,
                    onClick = onDismissRemoveCw,
                    modifier = Modifier.weight(1f)
                )
                LiquidGlassButton(
                    text = s.remove,
                    primary = true,
                    onClick = onConfirmRemoveCw,
                    modifier = Modifier.weight(1.2f)
                )
            }
        }
    }
}

private fun resolveContinueWatchingAnime(
    entry: WatchHistoryEntry,
    ui: UiState
): AnimeSearchResult = ui.library.catalog[entry.anilistId] ?: run {
    val k = when {
        entry.anilistId.startsWith("mv_") -> MediaKind.Movie
        entry.anilistId.startsWith("tv_") -> MediaKind.Series
        else -> MediaKind.Anime
    }
    val imdb = entry.anilistId.removePrefix("mv_").removePrefix("tv_")
        .takeIf { it != entry.anilistId && it.startsWith("tt") }
    AnimeSearchResult(
        animeId = if (k.isCinema()) entry.anilistId else "${entry.anilistId}::",
        anilistId = entry.anilistId,
        title = entry.title,
        format = when (k) {
            MediaKind.Movie -> "MOVIE"
            MediaKind.Series -> "SERIES"
            else -> ""
        },
        mediaKind = k,
        imdbId = imdb
    )
}

@Composable
fun UpcomingWatchlistStrip(
    items: List<NextEpisodeInfo>,
    catalog: Map<String, AnimeSearchResult>,
    onOpenDetails: (AnimeSearchResult) -> Unit,
    modifier: Modifier = Modifier,
    onSeeAll: (() -> Unit)? = null
) {
    val s = LocalStrings.current
    var nowSec by remember(items) { mutableLongStateOf(nowUnix()) }
    LaunchedEffect(items) {
        if (items.isEmpty()) return@LaunchedEffect
        while (true) {
            delay(60_000L)
            nowSec = nowUnix()
        }
    }
    val visibleEntries = remember(items, nowSec, s.isArabic) {
        items.mapNotNull { info ->
            val badge = NextEpisodeCountdownFormatter.formatCompactBadge(info, nowSec, s.isArabic)
                ?: return@mapNotNull null
            info to badge
        }
    }
    if (visibleEntries.isEmpty()) return

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f, fill = false)
            ) {
                Icon(
                    Icons.Rounded.Schedule,
                    contentDescription = null,
                    tint = AniColors.AccentHover,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = s.upcomingInYourList,
                    color = AniColors.TextPrimary,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 18.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                StatusPill("${visibleEntries.size}", AniColors.Accent)
            }
            if (onSeeAll != null) {
                Text(
                    text = s.seeAll,
                    color = AniColors.AccentHover,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.5.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(AniRadii.Pill))
                        .background(AniColors.AccentSubtle)
                        .border(1.dp, AniColors.Accent.copy(alpha = 0.55f), RoundedCornerShape(AniRadii.Pill))
                        .clickable { onSeeAll() }
                        .padding(horizontal = 11.dp, vertical = 5.dp)
                )
            }
        }

        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(visibleEntries, key = { (info, _) -> info.anilistId }) { (info, badge) ->
                val catItem = remember(info.anilistId, catalog) {
                    resolveUpcomingAnimeItem(info, catalog)
                }
                val epLabel = NextEpisodeCountdownFormatter.episodePrefix(info, s.isArabic)
                val upInteraction = remember { MutableInteractionSource() }
                Column(
                    modifier = Modifier
                        .width(126.dp)
                        .liquidGlassSurface(
                            tier = GlassTier.Card,
                            shape = RoundedCornerShape(AniRadii.Card),
                            solidFill = AniColors.BgSurface,
                            solidBorder = AniColors.BorderSubtle
                        )
                        .tactileCardPress(upInteraction)
                        .clickable(
                            interactionSource = upInteraction,
                            indication = LocalIndication.current
                        ) { onOpenDetails(catItem) }
                        .padding(7.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PosterCard(
                        coverUrl = catItem.thumbnailUrl() ?: info.coverUrl,
                        title = info.title,
                        topBadge = badge,
                        topBadgeColor = AniColors.Accent,
                        topBadgeTextColor = AniColors.OnAccent,
                        onClick = { onOpenDetails(catItem) }
                    )
                    Text(
                        text = info.title,
                        color = AniColors.TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = epLabel,
                        color = AniColors.AccentHover,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 10.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

private fun resolveUpcomingAnimeItem(
    info: NextEpisodeInfo,
    catalog: Map<String, AnimeSearchResult>
): AnimeSearchResult {
    val cleanId = info.anilistId.removePrefix("al:").trim()
    return catalog[cleanId] ?: catalog["al:$cleanId"] ?: AnimeSearchResult(
        animeId = if (info.mediaKind.isCinema()) cleanId else "$cleanId::",
        anilistId = cleanId,
        title = info.title,
        coverUrl = info.coverUrl,
        mediumCoverUrl = info.coverUrl,
        mediaKind = info.mediaKind,
        imdbId = cleanId.removePrefix("mv_").removePrefix("tv_")
            .takeIf { it != cleanId && it.startsWith("tt") },
        mediaStatus = info.mediaStatus
    )
}

@Composable
fun UpcomingFullScreen(
    ui: UiState,
    onBack: () -> Unit,
    onOpenDetails: (AnimeSearchResult) -> Unit
) {
    val s = LocalStrings.current
    var nowSec by remember(ui.nextEpisodeMap) { mutableLongStateOf(nowUnix()) }
    LaunchedEffect(ui.nextEpisodeMap) {
        while (true) {
            delay(60_000L)
            nowSec = nowUnix()
        }
    }
    val upcomingEntries = remember(ui.nextEpisodeMap, ui.mediaFilter, ui.library.statusLists, ui.visibleContinueWatching, nowSec, s.isArabic) {
        val activeIds = buildSet {
            ui.library.statusLists.firstOrNull { it.id == "watching" }?.items?.forEach { add(it.removePrefix("al:").trim()) }
            ui.library.statusLists.firstOrNull { it.id == "plan_to_watch" }?.items?.forEach { add(it.removePrefix("al:").trim()) }
            ui.visibleContinueWatching.forEach { add(it.anilistId.removePrefix("al:").trim()) }
        }
        ui.nextEpisodeMap.values
            .filter { info ->
                val cid = info.anilistId.removePrefix("al:").trim()
                (activeIds.isEmpty() || cid in activeIds) && ui.mediaFilter.matches(info.mediaKind)
            }
            .sortedBy { it.airingAtUnix }
            .mapNotNull { info ->
                val badge = NextEpisodeCountdownFormatter.formatCompactBadge(info, nowSec, s.isArabic)
                    ?: return@mapNotNull null
                info to badge
            }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .screenCanvasBackground()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, tint = AniColors.TextPrimary)
            }
            Icon(Icons.Rounded.Schedule, contentDescription = null, tint = AniColors.AccentHover, modifier = Modifier.size(20.dp))
            Text(
                text = s.upcomingInYourList,
                color = AniColors.TextPrimary,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 18.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            StatusPill("${upcomingEntries.size}", AniColors.Accent)
        }

        if (upcomingEntries.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(s.latestEpisodesEmpty, color = AniColors.TextSecondary, fontSize = 14.sp)
            }
        } else {
            val gridState = rememberPreservedLazyGridState(key = "upcoming_full")
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Adaptive(minSize = 148.dp),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f)
            ) {
                items(upcomingEntries, key = { (info, _) -> info.anilistId }) { (info, badge) ->
                    val catItem = remember(info.anilistId, ui.library.catalog) {
                        resolveUpcomingAnimeItem(info, ui.library.catalog)
                    }
                    val epLabel = NextEpisodeCountdownFormatter.episodePrefix(info, s.isArabic)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .liquidGlassSurface(
                                tier = GlassTier.Card,
                                shape = RoundedCornerShape(AniRadii.Card),
                                solidFill = AniColors.BgSurface,
                                solidBorder = AniColors.BorderSubtle
                            )
                            .clickable { onOpenDetails(catItem) }
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        PosterCard(
                            coverUrl = catItem.thumbnailUrl() ?: info.coverUrl,
                            title = info.title,
                            topBadge = badge,
                            topBadgeColor = AniColors.Accent,
                            topBadgeTextColor = AniColors.OnAccent,
                            onClick = { onOpenDetails(catItem) }
                        )
                        Text(
                            text = info.title,
                            color = AniColors.TextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = epLabel,
                            color = AniColors.AccentHover,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Spacer(Modifier.height(LocalFloatingNavBottomPadding.current))
                }
            }
        }
    }
}

@Composable
private fun ContinueWatchingCard(
    entry: WatchHistoryEntry,
    anime: AnimeSearchResult,
    cardWidth: Dp = 158.dp,
    modifier: Modifier = Modifier,
    overlayModifier: Modifier = Modifier,
    actionsEnabled: Boolean = true,
    onCardClick: (() -> Unit)? = null,
    onPlay: () -> Unit,
    onInfo: () -> Unit,
    onRemove: () -> Unit
) {
    val s = LocalStrings.current
    val cardInteraction = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .width(cardWidth)
            .liquidGlassSurface(
                tier = GlassTier.Card,
                shape = RoundedCornerShape(AniRadii.Card),
                solidFill = AniColors.NetflixCardBg,
                solidBorder = AniColors.BorderSubtle
            )
            .then(overlayModifier)
            .tactileCardPress(cardInteraction)
            .clickable(
                interactionSource = cardInteraction,
                indication = LocalIndication.current,
                onClick = onCardClick ?: onPlay
            )
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .background(AniColors.BgElevated)
        ) {
            val thumbUrl = anime.thumbnailUrl()
            val ctx = LocalContext.current
            if (!thumbUrl.isNullOrBlank()) {
                val imgReq = remember(thumbUrl) {
                    ImageRequest.Builder(ctx)
                        .data(thumbUrl)
                        .size(360, 540)
                        .memoryCachePolicy(CachePolicy.ENABLED)
                        .diskCachePolicy(CachePolicy.ENABLED)
                        .crossfade(120)
                        .build()
                }
                AsyncImage(
                    model = imgReq,
                    contentDescription = entry.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Brush.verticalGradient(listOf(Color(0x44000000), Color.Transparent, AniColors.BgCanvas.copy(alpha = 0.85f))))
            )

            // Top-right quick Info & Remove buttons
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(AniColors.BgCanvas.copy(alpha = 0.78f))
                        .then(if (actionsEnabled) Modifier.clickable(onClick = onInfo) else Modifier),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Info, null, tint = Color.White, modifier = Modifier.size(16.dp))
                }
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(AniColors.BgCanvas.copy(alpha = 0.78f))
                        .then(if (actionsEnabled) Modifier.clickable(onClick = onRemove) else Modifier),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Close, null, tint = Color.White, modifier = Modifier.size(16.dp))
                }
            }

            // Center circular play button
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(AniColors.NetflixRed.copy(alpha = 0.9f))
                    .border(1.5.dp, Color.White.copy(alpha = 0.7f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.PlayArrow, null, tint = AniColors.OnAccent, modifier = Modifier.size(28.dp))
            }

            // Bottom Netflix Red progress bar
            val frac = entry.resume?.fraction() ?: 1.0f
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(4.dp)
                    .background(AniColors.TrackBg)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(frac.coerceIn(0.05f, 1f))
                        .height(4.dp)
                        .background(if (entry.resume != null) AniColors.NetflixRed else AniColors.BadgeArabic)
                )
            }
        }

        Column(modifier = Modifier.padding(9.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                anime.title.ifBlank { entry.title },
                color = AniColors.TextPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val isMovie = anime.isMovieDisplay() || entry.anilistId.startsWith("mv_")
            val isSeries = anime.isSeries() || entry.anilistId.startsWith("tv_")
            val epTag = when {
                isMovie -> s.fullMovie
                isSeries -> entry.epNo
                else -> "${s.episodeShort} ${entry.epNo}"
            }
            val sub = if (entry.resume != null) {
                val posLabel = entry.resume.cleanPosStr()
                val remMins = entry.resume.remainingMinutes()
                val remLabel = if (remMins > 0) "$remMins${s.leftMin}" else null
                listOfNotNull(epTag, posLabel, remLabel).joinToString(" · ")
            } else {
                "$epTag · ${if (isMovie) s.playMovie else s.playNext}"
            }
            Text(sub, color = AniColors.TextSecondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun LatestEpisodeCard(
    alert: LatestEpisodeAlert,
    modifier: Modifier = Modifier,
    onPlay: () -> Unit,
    onInfo: () -> Unit
) {
    val s = LocalStrings.current
    val ageHours = ((nowUnix() - alert.airedAtUnix).coerceAtLeast(0L) / 3600L)
    val ageStr = if (ageHours < 24L) "${ageHours.coerceAtLeast(1)}h" else "${ageHours / 24}d"
    val badge = if (alert.hasNew) "NEW · ${s.episodeShort} ${alert.latestEp} · $ageStr" else "${s.episodeShort} ${alert.latestEp} · $ageStr"

    Column(
        modifier = modifier
            .liquidGlassSurface(
                tier = GlassTier.Card,
                shape = RoundedCornerShape(AniRadii.Card),
                accentBorder = if (alert.hasNew) AniColors.Accent.copy(alpha = 0.55f) else null,
                solidFill = AniColors.BgSurface,
                solidBorder = if (alert.hasNew) AniColors.Accent.copy(alpha = 0.5f) else AniColors.BorderSubtle
            )
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        PosterCard(
            coverUrl = alert.anime.thumbnailUrl(),
            title = alert.anime.title,
            topBadge = badge,
            topBadgeColor = if (alert.hasNew) AniColors.Accent else AniColors.BgCanvas.copy(alpha = 0.88f),
            topBadgeTextColor = if (alert.hasNew) AniColors.OnAccent else Color.White,
            onClick = onInfo
        )
        Text(
            alert.anime.title,
            color = AniColors.TextPrimary,
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
            minLines = 2,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        val statusText = when {
            alert.watchedEp != null && alert.hasNew -> "${s.watched} ${s.episodeShort} ${alert.watchedEp} · ${s.latest} ${alert.latestEp}"
            alert.watchedEp != null -> s.caughtUp
            else -> "${s.latest}: ${s.episodeShort} ${alert.latestEp} (${alert.totalEpisodes})"
        }
        Text(
            statusText,
            color = if (alert.hasNew) AniColors.BadgeArabic else AniColors.TextSecondary,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(
                shape = AniButtonShape,
                onClick = onPlay,
                colors = ButtonDefaults.buttonColors(
                    containerColor = AniColors.Accent,
                    contentColor = AniColors.OnAccent
                ),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(34.dp)
            ) {
                Text("${s.playEp} ${alert.latestEp}", fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            OutlinedButton(
                shape = AniButtonShape,
                onClick = onInfo,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                modifier = Modifier.height(34.dp)
            ) {
                Text(s.info, color = AniColors.TextPrimary, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
