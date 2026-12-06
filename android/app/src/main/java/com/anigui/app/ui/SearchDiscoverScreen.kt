package com.anigui.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.anigui.app.data.AnimeSearchResult
import com.anigui.app.data.DiscoveryCategory
import com.anigui.app.data.MediaFilter
import com.anigui.app.data.MediaKind
import com.anigui.app.state.UiState

@Composable
fun SearchDiscoverScreen(
    ui: UiState,
    searchGridState: LazyGridState = rememberLazyGridState(),
    onSelectDiscoverKind: (MediaKind) -> Unit,
    onSelectMediaFilter: (MediaFilter) -> Unit,
    onRefreshDiscover: () -> Unit,
    onOpenCategory: (DiscoveryCategory) -> Unit,
    onCloseCategory: () -> Unit,
    onLoadMoreCategory: () -> Unit,
    onOpenDetails: (AnimeSearchResult) -> Unit
) {
    val s = LocalStrings.current

    // Expanded Discovery Category Paginated Grid
    if (ui.expandedDiscovery != null) {
        val catTitle = when (ui.expandedDiscovery) {
            DiscoveryCategory.Latest -> s.latestReleases
            DiscoveryCategory.Trending -> s.trendingWorldwide
            DiscoveryCategory.TopRated -> s.topRated
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(AniColors.BgCanvas)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onCloseCategory) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = AniColors.TextPrimary)
                    }
                    Text(catTitle, color = AniColors.TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 19.sp)
                }
                IconButton(onClick = { onOpenCategory(ui.expandedDiscovery) }) {
                    Icon(Icons.Default.Refresh, null, tint = AniColors.TextSecondary)
                }
            }
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 148.dp),
                contentPadding = PaddingValues(
                    start = 14.dp,
                    top = 14.dp,
                    end = 14.dp,
                    bottom = LocalFloatingNavBottomPadding.current
                ),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f)
            ) {
                items(ui.expandedDiscoveryItems, key = { it.anilistId }) { anime ->
                    AnimePosterTile(
                        anime = anime,
                        statusName = ui.library.statusListFor(anime.anilistId)?.name,
                        onClick = { onOpenDetails(anime) }
                    )
                }
                if (ui.expandedDiscoveryHasMore) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Button(
                            onClick = onLoadMoreCategory,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AniColors.Accent,
                                contentColor = AniColors.OnAccent
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp)
                        ) { Text(s.loadMore) }
                    }
                }
            }
        }
        return
    }

    // Search Results Mode
    if (ui.searchResults.isNotEmpty() || ui.searchQuery.isNotBlank()) {
        val filteredResults = ui.searchResults.filter { ui.mediaFilter.matches(it.inferredMediaKind()) }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(AniColors.BgCanvas)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("${s.searchResults} (${filteredResults.size})", color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp),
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
                    Text(
                        lbl,
                        color = if (selected) AniColors.OnAccent else AniColors.TextSecondary,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        fontSize = 12.5.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (selected) AniColors.Accent else AniColors.BgSurface)
                            .border(1.dp, if (selected) AniColors.AccentHover else AniColors.BorderSubtle, RoundedCornerShape(16.dp))
                            .clickable { onSelectMediaFilter(f) }
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                    )
                }
            }
            if (filteredResults.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(s.noResults, color = AniColors.TextSecondary, fontSize = 14.sp)
                }
            } else {
                LazyVerticalGrid(
                    state = searchGridState,
                    columns = GridCells.Adaptive(minSize = 152.dp),
                    contentPadding = PaddingValues(
                        start = 14.dp,
                        top = 14.dp,
                        end = 14.dp,
                        bottom = LocalFloatingNavBottomPadding.current
                    ),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    items(filteredResults, key = { it.animeId }) { anime ->
                        AnimePosterTile(
                            anime = anime,
                            statusName = ui.library.statusListFor(anime.anilistId)?.name,
                            collectionCount = ui.library.collectionsFor(anime.anilistId).size,
                            showOpenCta = true,
                            onClick = { onOpenDetails(anime) }
                        )
                    }
                }
            }
        }
        return
    }

    // Discover Carousels Mode
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AniColors.BgCanvas)
            .verticalScroll(rememberScrollState())
            .padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(s.search, color = AniColors.TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 21.sp)
            IconButton(onClick = onRefreshDiscover) {
                Icon(Icons.Default.Refresh, null, tint = AniColors.TextSecondary)
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            for (k in MediaKind.entries) {
                val selected = ui.discoverKind == k
                val lbl = when (k) {
                    MediaKind.Anime -> s.mediaAnime
                    MediaKind.Movie -> s.mediaMovies
                    MediaKind.Series -> s.mediaSeries
                }
                Text(
                    lbl,
                    color = if (selected) AniColors.OnAccent else AniColors.TextSecondary,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    fontSize = 13.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (selected) AniColors.Accent else AniColors.BgSurface)
                        .border(1.dp, if (selected) AniColors.AccentHover else AniColors.BorderSubtle, RoundedCornerShape(16.dp))
                        .clickable { onSelectDiscoverKind(k) }
                        .padding(horizontal = 16.dp, vertical = 7.dp)
                )
            }
        }

        DiscoveryCarouselSection(
            kicker = s.airingNow,
            title = s.latestReleases,
            items = ui.discoveryFeed.latest,
            ui = ui,
            onShowAll = { onOpenCategory(DiscoveryCategory.Latest) },
            onOpenDetails = onOpenDetails
        )
        DiscoveryCarouselSection(
            kicker = s.globalCharts,
            title = s.trendingWorldwide,
            items = ui.discoveryFeed.trending,
            ui = ui,
            onShowAll = { onOpenCategory(DiscoveryCategory.Trending) },
            onOpenDetails = onOpenDetails
        )
        DiscoveryCarouselSection(
            kicker = s.allTimeClassics,
            title = s.topRated,
            items = ui.discoveryFeed.topRated,
            ui = ui,
            onShowAll = { onOpenCategory(DiscoveryCategory.TopRated) },
            onOpenDetails = onOpenDetails
        )
        Spacer(Modifier.height(LocalFloatingNavBottomPadding.current))
    }
}

@Composable
private fun DiscoveryCarouselSection(
    kicker: String,
    title: String,
    items: List<AnimeSearchResult>,
    ui: UiState,
    onShowAll: () -> Unit,
    onOpenDetails: (AnimeSearchResult) -> Unit
) {
    val s = LocalStrings.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom
        ) {
            Column {
                Text(kicker, color = AniColors.Accent, fontWeight = FontWeight.ExtraBold, fontSize = 10.5.sp)
                Text(title, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            }
            OutlinedButton(
                onClick = onShowAll,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier.height(32.dp)
            ) {
                Text("${s.showAll} ›", color = AniColors.TextPrimary, fontSize = 12.sp)
            }
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(items, key = { "${title}_${it.anilistId}" }) { anime ->
                AnimePosterTile(
                    anime = anime,
                    statusName = ui.library.statusListFor(anime.anilistId)?.name,
                    modifier = Modifier.width(142.dp),
                    onClick = { onOpenDetails(anime) }
                )
            }
        }
    }
}

@Composable
fun AnimePosterTile(
    anime: AnimeSearchResult,
    statusName: String? = null,
    collectionCount: Int = 0,
    showOpenCta: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val s = LocalStrings.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(AniColors.BgSurface)
            .border(1.dp, AniColors.BorderSubtle, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        PosterCard(
            coverUrl = anime.thumbnailUrl(),
            title = anime.title,
            topBadge = anime.averageScore?.let { "★ $it%" },
            onClick = onClick
        )
        Text(
            anime.title,
            color = AniColors.TextPrimary,
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        val meta = listOfNotNull(
            anime.format.takeIf { it.isNotBlank() },
            anime.seasonYear?.toString(),
            if (!anime.isMovieDisplay()) anime.episodesCount?.let { "$it ${s.episodeShort}" } else null
        ).joinToString(" · ")
        if (meta.isNotBlank()) {
            Text(meta, color = AniColors.TextSecondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (!statusName.isNullOrBlank()) {
            StatusPill(statusName, AniColors.BadgeArabic)
        } else if (collectionCount > 0) {
            StatusPill("$collectionCount ★", AniColors.BadgeWarn)
        }
        if (showOpenCta) {
            Button(
                onClick = onClick,
                colors = ButtonDefaults.buttonColors(
                    containerColor = AniColors.Accent,
                    contentColor = AniColors.OnAccent
                ),
                contentPadding = PaddingValues(vertical = 4.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(32.dp)
            ) { Text(s.openDetails, fontSize = 11.5.sp) }
        }
    }
}
