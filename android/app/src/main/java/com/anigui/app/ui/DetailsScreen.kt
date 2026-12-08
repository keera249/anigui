package com.anigui.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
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
import com.anigui.app.data.FranchiseEntry
import com.anigui.app.data.GenreCatalog
import com.anigui.app.data.MediaKind
import com.anigui.app.data.SavedDownload
import com.anigui.app.state.UiState

@OptIn(ExperimentalLayoutApi::class)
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
    onClickGenre: (MediaKind, String) -> Unit = { _, _ -> }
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

    val isMovieView = anime.isMovieDisplay(episodes.size.takeIf { it > 0 })
    // Determine primary CTA episode (Resume / Play Next / Play Ep 1 / Play Movie)
    val (primaryEp, primaryLabel) = remember(historyEntry, episodes, anime.anilistId, isMovieView, s) {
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .screenCanvasBackground()
            .verticalScroll(rememberScrollState())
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

            // Chronological Franchise Season / Movie Selector (Main Story first, Side Content last)
            val sortedFranchise = remember(ui.detailsFranchise) { sortFranchiseEntries(ui.detailsFranchise) }
            val firstSideIdx = remember(sortedFranchise) { sortedFranchise.indexOfFirst { it.isSideContent() } }
            if (sortedFranchise.size > 1) {
                val curIdx = sortedFranchise.indexOfFirst { it.anilistId == anime.anilistId }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlassSurface(
                            tier = GlassTier.Elevated,
                            shape = RoundedCornerShape(AniRadii.Tile),
                            solidFill = AniColors.BgElevated,
                            solidBorder = AniColors.BorderStrong
                        )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showFranchiseMenu = !showFranchiseMenu }
                            .padding(11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "${s.seasonsMovies} (${if (curIdx >= 0) "${curIdx + 1}/${sortedFranchise.size}" else sortedFranchise.size})",
                                color = AniColors.AccentHover,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp
                            )
                            Text(
                                "${s.currentlyViewing}: ${anime.title}",
                                color = AniColors.TextPrimary,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(
                            if (showFranchiseMenu) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                            null,
                            tint = AniColors.TextPrimary
                        )
                    }
                    if (showFranchiseMenu) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            sortedFranchise.forEachIndexed { idx, entry ->
                                if (idx == firstSideIdx && firstSideIdx > 0) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 4.dp, vertical = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(1.dp)
                                                .background(AniColors.BorderSubtle)
                                        )
                                        Text(
                                            "OVA / ONA / SPECIAL / RECAP",
                                            color = AniColors.TextMuted,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 10.sp
                                        )
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(1.dp)
                                                .background(AniColors.BorderSubtle)
                                        )
                                    }
                                }
                                val isCur = entry.anilistId == anime.anilistId
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (isCur) AniColors.AccentSubtle else AniColors.BgSurface)
                                        .border(1.dp, if (isCur) AniColors.Accent else AniColors.BorderSubtle, RoundedCornerShape(8.dp))
                                        .clickable {
                                            showFranchiseMenu = false
                                            if (!isCur) onSelectFranchise(entry)
                                        }
                                        .padding(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Text("${idx + 1}.", color = AniColors.TextMuted, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(entry.title, color = AniColors.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        val m = listOfNotNull(
                                            entry.format.takeIf { it.isNotBlank() },
                                            entry.seasonYear?.toString(),
                                            if (!entry.isMovieDisplay()) entry.episodesCount?.let { "$it ${s.episodeShort}" } else null
                                        ).joinToString(" · ")
                                        Text(m, color = AniColors.TextSecondary, fontSize = 11.sp)
                                    }
                                    if (isCur) StatusPill(s.viewing, AniColors.Accent)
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

        if (isMovieView) {
            Spacer(Modifier.height(LocalFloatingNavBottomPadding.current))
            return
        }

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
                    StatusPill("${activeSeasonEps.size}", AniColors.Accent)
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

            // Action toolbar: Batch/Range, Download Season, Select Multiple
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
                    OutlinedButton(onClick = { onDownloadEpisodes(anime, activeSeasonEps) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp), shape = AniButtonShape) {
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

            // Multi-select Download Bar
            if (selectMode) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(AniColors.AccentSubtle, RoundedCornerShape(8.dp))
                        .padding(8.dp),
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
            val filteredEps = if (epFilter.isBlank()) activeSeasonEps else activeSeasonEps.filter { tok ->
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
                            val isResumed = historyEntry?.epNo == ep && historyEntry.resume != null
                            val isSelected = ep in selectedEps

                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(64.dp)
                                    .liquidGlassSurface(
                                        tier = GlassTier.Elevated,
                                        shape = RoundedCornerShape(AniRadii.Tile),
                                        accentBorder = when {
                                            isSelected -> AniColors.Accent
                                            isSaved -> AniColors.BadgeArabic.copy(alpha = 0.65f)
                                            else -> null
                                        },
                                        solidFill = if (isSelected) AniColors.AccentSubtle else AniColors.TileBg,
                                        solidBorder = when {
                                            isSelected -> AniColors.Accent
                                            isSaved -> AniColors.BadgeArabic.copy(alpha = 0.55f)
                                            else -> AniColors.BorderSubtle
                                        }
                                    )
                                    .clickable {
                                        if (selectMode) {
                                            selectedEps = if (isSelected) selectedEps - ep else selectedEps + ep
                                        } else {
                                            onPlayEpisode(anime, ep)
                                        }
                                    }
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
                                            isSaved -> s.offlineReady
                                            isResumed -> historyEntry!!.resume!!.cleanPosStr() ?: s.resumeEp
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
                                                    isSaved -> AniColors.BadgeArabic
                                                    isDownloading -> AniColors.AccentHover
                                                    isResumed -> AniColors.BadgeWarn
                                                    else -> AniColors.TextSecondary
                                                },
                                                fontSize = 10.5.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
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
                                if (isResumed) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.BottomCenter)
                                            .fillMaxWidth()
                                            .height(3.dp)
                                            .background(AniColors.TrackBg)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth(historyEntry!!.resume!!.fraction().coerceIn(0.05f, 1f))
                                                .height(3.dp)
                                                .background(AniColors.NetflixRed)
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
        Spacer(Modifier.height(LocalFloatingNavBottomPadding.current))
    }
}

private val RECAP_TITLE_REGEX = Regex(
    """\b(recaps?|summar(y|ies)|digest|compilation|soushuuhen|soshuhen|omnibus)\b""",
    RegexOption.IGNORE_CASE
)

private fun FranchiseEntry.isSideContent(): Boolean {
    val fmt = format.trim().uppercase()
    if (fmt in setOf("OVA", "ONA", "SPECIAL", "TV_SPECIAL", "MUSIC", "RECAP")) return true

    val rel = relationType.trim().uppercase()
    if (rel in setOf("SUMMARY", "SIDE_STORY", "SPIN_OFF", "OTHER", "COMPILATION")) return true

    val combinedTitles = "$title $englishTitle $romajiTitle"
    return RECAP_TITLE_REGEX.containsMatchIn(combinedTitles)
}

private fun sortFranchiseEntries(entries: List<FranchiseEntry>): List<FranchiseEntry> =
    entries.sortedWith(
        compareBy<FranchiseEntry>(
            { if (it.isSideContent()) 1 else 0 },
            { it.seasonYear ?: Int.MAX_VALUE },
            { it.startMonth.takeIf { m -> m in 1..12 } ?: 13 },
            { it.startDay.takeIf { d -> d in 1..31 } ?: 32 },
            { it.anilistId }
        )
    )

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
