package com.anigui.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.anigui.app.data.AnimeFormatFilter
import com.anigui.app.data.AnimeSearchResult
import com.anigui.app.data.DiscoveryCategory
import com.anigui.app.data.DiscoveryFeed
import com.anigui.app.data.GenreCatalog
import com.anigui.app.data.MediaFilter
import com.anigui.app.data.MediaKind
import com.anigui.app.data.MediaStatusFilter
import com.anigui.app.data.MinRatingFilter
import com.anigui.app.data.SearchFilters
import com.anigui.app.data.SearchSort
import com.anigui.app.data.YearFilter
import com.anigui.app.state.UiState
import kotlin.math.sin

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SearchDiscoverScreen(
    ui: UiState,
    onSelectMediaFilter: (MediaFilter) -> Unit,
    onUpdateFilters: ((SearchFilters) -> SearchFilters) -> Unit,
    onClearFiltersSearchTitleOnly: () -> Unit,
    onResetAllFilters: () -> Unit,
    onLoadMoreFiltered: () -> Unit,
    onBackFromGenre: () -> Unit,
    onRefreshDiscover: () -> Unit,
    onOpenCategory: (DiscoveryCategory) -> Unit,
    onCloseCategory: () -> Unit,
    onLoadMoreCategory: () -> Unit,
    onOpenDetails: (AnimeSearchResult) -> Unit
) {
    val s = LocalStrings.current
    val motionEnabled = LocalLiquidGlassMotionEnabled.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val density = LocalDensity.current
    val exitSlidePx = with(density) { 24.dp.roundToPx() }
    val enterSlidePx = with(density) { 28.dp.roundToPx() }
    var showFilterSheet by remember { mutableStateOf(false) }

    AnimatedContent(
        targetState = ui.expandedDiscovery,
        transitionSpec = {
            liquidGlassDirectionalScreenTransition(
                motionEnabled = motionEnabled,
                direction = if (targetState != null) 1 else -1,
                isRtl = isRtl,
                exitSlidePx = exitSlidePx,
                enterSlidePx = enterSlidePx
            )
        },
        label = "discover_subscreen_transition"
    ) { expandedCategory ->
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds()
            .background(if (transition.isRunning) AniColors.BgCanvas else Color.Transparent)
    ) {
    if (expandedCategory != null) {
        val catTitle = when (expandedCategory) {
            DiscoveryCategory.Latest -> s.latestReleases
            DiscoveryCategory.Trending -> s.trendingWorldwide
            DiscoveryCategory.TopRated -> s.topRated
        }
        val expandedItems = remember(ui.expandedDiscoveryItems) {
            ui.expandedDiscoveryItems.distinctBy { it.anilistId.ifBlank { it.animeId } }
        }
        val expandedGridState = rememberPreservedLazyGridState(
            key = "expanded:${ui.expandedDiscoverySessionId}"
        )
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
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onCloseCategory) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = AniColors.TextPrimary)
                    }
                    Text(catTitle, color = AniColors.TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 19.sp)
                }
                IconButton(onClick = { onOpenCategory(expandedCategory) }) {
                    Icon(Icons.Default.Refresh, null, tint = AniColors.TextSecondary)
                }
            }
            if (ui.expandedDiscoveryLoading && expandedItems.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(bottom = LocalFloatingNavBottomPadding.current),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = AniColors.Accent, strokeWidth = 3.dp)
                }
            } else if (expandedItems.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(bottom = LocalFloatingNavBottomPadding.current),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text("تعذر تحميل القائمة", color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Spacer(Modifier.height(12.dp))
                    Button(
                        shape = AniButtonShape,
                        onClick = { onOpenCategory(expandedCategory) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AniColors.Accent,
                            contentColor = AniColors.OnAccent
                        )
                    ) { Text("إعادة المحاولة") }
                }
            } else {
                LazyVerticalGrid(
                    state = expandedGridState,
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
                    items(expandedItems, key = { it.anilistId.ifBlank { it.animeId } }) { anime ->
                        AnimePosterTile(
                            anime = anime,
                            statusName = ui.library.statusListFor(anime.anilistId)?.let { s.localizeListName(it.id, it.name) },
                            onClick = { onOpenDetails(anime) }
                        )
                    }
                    if (ui.expandedDiscoveryHasMore || ui.expandedDiscoveryLoadingMore) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                if (ui.expandedDiscoveryLoadingMore) {
                                    CircularProgressIndicator(
                                        color = AniColors.Accent,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(28.dp)
                                    )
                                } else {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    if (ui.expandedDiscoveryLoadMoreError) {
                                        Text(
                                            "تعذر تحميل المزيد، حاول مرة أخرى",
                                            color = AniColors.TextSecondary,
                                            fontSize = 12.sp
                                        )
                                    }
                                    Button(
                                        shape = AniButtonShape,
                                        onClick = onLoadMoreCategory,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = AniColors.Accent,
                                            contentColor = AniColors.OnAccent
                                        ),
                                        modifier = Modifier.fillMaxWidth()
                                    ) { Text(s.loadMore) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    } else {
        val trimmedQuery = ui.searchQuery.trim()
        val useFilteredGrid = trimmedQuery.isNotEmpty() || ui.searchFilters.hasActiveDiscoverMode()

    if (useFilteredGrid) {
        val filteredResults = ui.searchResults
        val searchInProgress = ui.isSearching ||
            (trimmedQuery.isNotEmpty() && ui.completedSearchQuery != trimmedQuery && ui.rawSearchResults.isEmpty())

        Column(
            modifier = Modifier
                .fillMaxSize()
                .screenCanvasBackground()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    if (ui.searchOpenedFromDetails) {
                        IconButton(onClick = onBackFromGenre, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, s.back, tint = AniColors.TextPrimary)
                        }
                        Spacer(Modifier.width(4.dp))
                    }
                    val titlePrefix = if (trimmedQuery.isEmpty()) s.discoverResults else s.searchResults
                    Text(
                        text = if (searchInProgress) s.searching else "$titlePrefix (${filteredResults.size})",
                        color = AniColors.TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            SearchFilterToolbar(
                filters = ui.searchFilters,
                hasQuery = trimmedQuery.isNotEmpty(),
                strings = s,
                onSelectMediaFilter = onSelectMediaFilter,
                onSelectSort = { sort -> onUpdateFilters { it.copy(sort = sort) } },
                onOpenFilterSheet = { showFilterSheet = true },
                onRemoveGenre = { g -> onUpdateFilters { it.removeGenre(g) } },
                onClearYear = { onUpdateFilters { it.copy(year = YearFilter.Any) } },
                onClearStatus = { onUpdateFilters { it.copy(status = MediaStatusFilter.Any) } },
                onClearRating = { onUpdateFilters { it.copy(minRating = MinRatingFilter.Any) } },
                onClearFormat = { onUpdateFilters { it.copy(animeFormat = AnimeFormatFilter.Any) } },
                onResetAll = onResetAllFilters
            )

            if (searchInProgress) {
                SearchingAnimatedState(
                    title = s.searching,
                    subtitle = s.searchingHint,
                    modifier = Modifier.weight(1f)
                )
            } else if (filteredResults.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = LocalFloatingNavBottomPadding.current),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        s.noResultsFound,
                        color = AniColors.TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(s.noResults, color = AniColors.TextSecondary, fontSize = 13.5.sp)
                    Spacer(Modifier.height(14.dp))
                    if (trimmedQuery.isNotEmpty() && ui.searchFilters.hasNarrowingFilters()) {
                        Button(
                            shape = AniButtonShape,
                            onClick = onClearFiltersSearchTitleOnly,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AniColors.Accent,
                                contentColor = AniColors.OnAccent
                            )
                        ) {
                            Text(s.clearFiltersSearchTitleOnly, fontWeight = FontWeight.Bold)
                        }
                    } else if (ui.searchFilters.hasActiveDiscoverMode()) {
                        OutlinedButton(
                            shape = AniButtonShape,
                            onClick = onResetAllFilters
                        ) {
                            Text(s.resetFilters, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            } else {
                val searchGridState = rememberPreservedLazyGridState(
                    key = "search:${ui.searchScrollSessionId}"
                )
                val uniqueFilteredResults = remember(filteredResults) {
                    filteredResults.distinctBy { "${it.anilistId}_${it.animeId}" }
                }
                LazyVerticalGrid(
                    state = searchGridState,
                    columns = GridCells.Adaptive(minSize = 152.dp),
                    contentPadding = PaddingValues(
                        start = 14.dp,
                        top = 12.dp,
                        end = 14.dp,
                        bottom = LocalFloatingNavBottomPadding.current
                    ),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    items(uniqueFilteredResults, key = { "${it.anilistId}_${it.animeId}" }) { anime ->
                        AnimePosterTile(
                            anime = anime,
                            statusName = ui.library.statusListFor(anime.anilistId)?.let { s.localizeListName(it.id, it.name) },
                            collectionCount = ui.library.collectionsFor(anime.anilistId).size,
                            showOpenCta = true,
                            onClick = { onOpenDetails(anime) }
                        )
                    }
                    if (trimmedQuery.isEmpty() && (ui.searchDiscoverHasMore || ui.searchDiscoverLoadingMore)) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                if (ui.searchDiscoverLoadingMore) {
                                    CircularProgressIndicator(
                                        color = AniColors.Accent,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(28.dp)
                                    )
                                } else {
                                    Button(
                                        shape = AniButtonShape,
                                        onClick = onLoadMoreFiltered,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = AniColors.Accent,
                                            contentColor = AniColors.OnAccent
                                        ),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(s.loadMore, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    } else {
        // Discover Carousels Mode
        val activeFeed = remember(ui.searchFilters.mediaType, ui.discoveryFeeds, ui.discoveryFeed) {
            if (ui.searchFilters.mediaType == MediaFilter.All) {
                interleaveDiscoveryFeeds(ui.discoveryFeeds)
            } else {
                val targetKind = when (ui.searchFilters.mediaType) {
                    MediaFilter.Anime -> MediaKind.Anime
                    MediaFilter.Movie -> MediaKind.Movie
                    MediaFilter.Series -> MediaKind.Series
                    MediaFilter.All -> ui.discoverKind
                }
                ui.discoveryFeeds[targetKind] ?: ui.discoveryFeed
            }
        }

        val discoverScrollState = rememberPreservedScrollState(
            key = "discover_root:${ui.searchFilters.mediaType.name}"
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .screenCanvasBackground()
                .verticalScroll(discoverScrollState)
                .padding(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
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

            SearchFilterToolbar(
                filters = ui.searchFilters,
                hasQuery = false,
                strings = s,
                onSelectMediaFilter = onSelectMediaFilter,
                onSelectSort = { sort -> onUpdateFilters { it.copy(sort = sort) } },
                onOpenFilterSheet = { showFilterSheet = true },
                onRemoveGenre = { g -> onUpdateFilters { it.removeGenre(g) } },
                onClearYear = { onUpdateFilters { it.copy(year = YearFilter.Any) } },
                onClearStatus = { onUpdateFilters { it.copy(status = MediaStatusFilter.Any) } },
                onClearRating = { onUpdateFilters { it.copy(minRating = MinRatingFilter.Any) } },
                onClearFormat = { onUpdateFilters { it.copy(animeFormat = AnimeFormatFilter.Any) } },
                onResetAll = onResetAllFilters
            )

            DiscoveryCarouselSection(
                kicker = s.airingNow,
                title = s.latestReleases,
                items = activeFeed.latest,
                ui = ui,
                onShowAll = { onOpenCategory(DiscoveryCategory.Latest) },
                onOpenDetails = onOpenDetails
            )
            DiscoveryCarouselSection(
                kicker = s.globalCharts,
                title = s.trendingWorldwide,
                items = activeFeed.trending,
                ui = ui,
                onShowAll = { onOpenCategory(DiscoveryCategory.Trending) },
                onOpenDetails = onOpenDetails
            )
            DiscoveryCarouselSection(
                kicker = s.allTimeClassics,
                title = s.topRated,
                items = activeFeed.topRated,
                ui = ui,
                onShowAll = { onOpenCategory(DiscoveryCategory.TopRated) },
                onOpenDetails = onOpenDetails
            )
            Spacer(Modifier.height(LocalFloatingNavBottomPadding.current))
        }
    }
    }
    }
    }

    if (showFilterSheet) {
        SearchFilterBottomSheet(
            filters = ui.searchFilters,
            strings = s,
            onDismiss = { showFilterSheet = false },
            onUpdateFilters = onUpdateFilters,
            onResetAll = {
                onResetAllFilters()
                showFilterSheet = false
            }
        )
    }
}

private fun interleaveDiscoveryFeeds(feedsMap: Map<MediaKind, DiscoveryFeed>): DiscoveryFeed {
    val feeds = listOfNotNull(
        feedsMap[MediaKind.Anime],
        feedsMap[MediaKind.Movie],
        feedsMap[MediaKind.Series]
    )
    if (feeds.isEmpty()) return DiscoveryFeed()
    fun merge(pick: (DiscoveryFeed) -> List<AnimeSearchResult>): List<AnimeSearchResult> {
        val lists = feeds.map(pick)
        val out = mutableListOf<AnimeSearchResult>()
        val seen = mutableSetOf<String>()
        val maxLen = lists.maxOfOrNull { it.size } ?: 0
        for (i in 0 until maxLen) {
            for (l in lists) {
                l.getOrNull(i)?.let { if (seen.add(it.anilistId)) out.add(it) }
            }
        }
        return out
    }
    return DiscoveryFeed(
        latest = merge { it.latest },
        trending = merge { it.trending },
        topRated = merge { it.topRated }
    )
}

private fun sortLabel(sort: SearchSort, s: AppStrings): String = when (sort) {
    SearchSort.MostPopular -> s.sortPopular
    SearchSort.TopRated -> s.sortTopRated
    SearchSort.Newest -> s.sortNewest
    SearchSort.Relevance -> s.sortRelevance
}

private fun animeFormatLabel(fmt: AnimeFormatFilter, s: AppStrings): String = when (fmt) {
    AnimeFormatFilter.Any -> s.yearAny
    AnimeFormatFilter.Tv -> s.fmtTv
    AnimeFormatFilter.Ova -> s.fmtOva
    AnimeFormatFilter.Ona -> s.fmtOna
    AnimeFormatFilter.Special -> s.fmtSpecial
    AnimeFormatFilter.ExcludeOva -> s.fmtExcludeOva
}

@Composable
private fun SearchFilterToolbar(
    filters: SearchFilters,
    hasQuery: Boolean,
    strings: AppStrings,
    onSelectMediaFilter: (MediaFilter) -> Unit,
    onSelectSort: (SearchSort) -> Unit,
    onOpenFilterSheet: () -> Unit,
    onRemoveGenre: (String) -> Unit,
    onClearYear: () -> Unit,
    onClearStatus: () -> Unit,
    onClearRating: () -> Unit,
    onClearFormat: () -> Unit,
    onResetAll: () -> Unit
) {
    var sortMenuOpen by remember { mutableStateOf(false) }
    val activeCount = filters.activeFilterCount()
    val effectiveSort = filters.effectiveSort(hasQuery)
    val sortOptions = if (hasQuery) {
        listOf(SearchSort.Relevance, SearchSort.MostPopular, SearchSort.TopRated, SearchSort.Newest)
    } else {
        listOf(SearchSort.MostPopular, SearchSort.TopRated, SearchSort.Newest)
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            for (f in MediaFilter.entries) {
                val selected = filters.mediaType == f
                val lbl = when (f) {
                    MediaFilter.All -> strings.mediaAll
                    MediaFilter.Anime -> strings.mediaAnime
                    MediaFilter.Movie -> strings.mediaMovies
                    MediaFilter.Series -> strings.mediaSeries
                }
                Text(
                    lbl,
                    color = if (selected) AniColors.OnAccent else AniColors.TextSecondary,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    fontSize = 12.5.sp,
                    modifier = Modifier
                        .then(
                            if (selected) {
                                Modifier
                                    .clip(RoundedCornerShape(AniRadii.Pill))
                                    .background(AniColors.Accent)
                                    .border(1.dp, AniColors.AccentHover, RoundedCornerShape(AniRadii.Pill))
                            } else {
                                Modifier.liquidGlassSurface(
                                    tier = GlassTier.Chip,
                                    shape = RoundedCornerShape(AniRadii.Pill),
                                    solidFill = AniColors.BgSurface,
                                    solidBorder = AniColors.BorderSubtle
                                )
                            }
                        )
                        .clickable { onSelectMediaFilter(f) }
                        .padding(horizontal = 13.dp, vertical = 6.dp)
                )
            }

            // Sort dropdown pill
            Box {
                Row(
                    modifier = Modifier
                        .liquidGlassSurface(
                            tier = GlassTier.Chip,
                            shape = RoundedCornerShape(AniRadii.Pill),
                            solidFill = AniColors.BgSurface,
                            solidBorder = AniColors.BorderStrong
                        )
                        .clickable { sortMenuOpen = true }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        sortLabel(effectiveSort, strings),
                        color = AniColors.TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.sp
                    )
                    Icon(
                        Icons.Default.KeyboardArrowDown,
                        contentDescription = null,
                        tint = AniColors.TextSecondary,
                        modifier = Modifier.size(15.dp)
                    )
                }
                DropdownMenu(
                    expanded = sortMenuOpen,
                    onDismissRequest = { sortMenuOpen = false },
                    modifier = Modifier.background(AniColors.BgElevated)
                ) {
                    for (opt in sortOptions) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    sortLabel(opt, strings),
                                    color = if (effectiveSort == opt) AniColors.AccentHover else AniColors.TextPrimary,
                                    fontWeight = if (effectiveSort == opt) FontWeight.Bold else FontWeight.Normal
                                )
                            },
                            onClick = {
                                sortMenuOpen = false
                                onSelectSort(opt)
                            }
                        )
                    }
                }
            }

            // Filter button with active badge
            Row(
                modifier = Modifier
                    .then(
                        if (activeCount > 0) {
                            Modifier
                                .clip(RoundedCornerShape(AniRadii.Pill))
                                .background(AniColors.Accent)
                                .border(1.dp, AniColors.AccentHover, RoundedCornerShape(AniRadii.Pill))
                        } else {
                            Modifier.liquidGlassSurface(
                                tier = GlassTier.Chip,
                                shape = RoundedCornerShape(AniRadii.Pill),
                                solidFill = AniColors.BgElevated,
                                solidBorder = AniColors.BorderStrong
                            )
                        }
                    )
                    .clickable(onClick = onOpenFilterSheet)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    Icons.Rounded.Tune,
                    contentDescription = null,
                    tint = if (activeCount > 0) AniColors.OnAccent else AniColors.TextPrimary,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    if (activeCount > 0) "${strings.filterBtn} ($activeCount)" else strings.filterBtn,
                    color = if (activeCount > 0) AniColors.OnAccent else AniColors.TextPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                )
            }
        }

        // Removable active filter chips + Reset All
        if (filters.hasNarrowingFilters()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                for (gKey in filters.genres) {
                    RemovableFilterChip(
                        label = GenreCatalog.displayLabel(gKey, strings.isArabic),
                        accent = true,
                        onRemove = { onRemoveGenre(gKey) }
                    )
                }
                filters.year.displayToken(strings.isArabic)?.let { yrTok ->
                    RemovableFilterChip(
                        label = "${strings.releaseYearLabel}: $yrTok",
                        accent = false,
                        onRemove = onClearYear
                    )
                }
                if (filters.supportsStatus() && filters.status != MediaStatusFilter.Any) {
                    val stLbl = if (filters.status == MediaStatusFilter.Ongoing) {
                        strings.statusOngoing
                    } else strings.statusCompleted
                    RemovableFilterChip(
                        label = stLbl,
                        accent = false,
                        onRemove = onClearStatus
                    )
                }
                if (filters.minRating != MinRatingFilter.Any) {
                    RemovableFilterChip(
                        label = "${strings.minRatingLabel} ${filters.minRating.chipLabel}",
                        accent = false,
                        onRemove = onClearRating
                    )
                }
                if (filters.supportsAnimeFormat() && filters.animeFormat != AnimeFormatFilter.Any) {
                    RemovableFilterChip(
                        label = animeFormatLabel(filters.animeFormat, strings),
                        accent = true,
                        onRemove = onClearFormat
                    )
                }
                Text(
                    strings.resetFilters,
                    color = AniColors.AccentHover,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.5.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(AniRadii.Pill))
                        .border(1.dp, AniColors.Accent.copy(alpha = 0.5f), RoundedCornerShape(AniRadii.Pill))
                        .clickable(onClick = onResetAll)
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
        }
    }
}

@Composable
private fun RemovableFilterChip(
    label: String,
    accent: Boolean,
    onRemove: () -> Unit
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(AniRadii.Pill))
            .background(if (accent) AniColors.AccentSubtle else AniColors.BgElevated)
            .border(1.dp, if (accent) AniColors.Accent else AniColors.BorderStrong, RoundedCornerShape(AniRadii.Pill))
            .clickable(onClick = onRemove)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(label, color = AniColors.TextPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
        Icon(Icons.Default.Close, contentDescription = null, tint = AniColors.TextSecondary, modifier = Modifier.size(13.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun SearchFilterBottomSheet(
    filters: SearchFilters,
    strings: AppStrings,
    onDismiss: () -> Unit,
    onUpdateFilters: ((SearchFilters) -> SearchFilters) -> Unit,
    onResetAll: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var customYearText by remember(filters.year) {
        mutableStateOf((filters.year as? YearFilter.Exact)?.year?.toString().orEmpty())
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = AniColors.BgSurface,
        contentColor = AniColors.TextPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .padding(horizontal = 16.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(strings.filtersTitle, color = AniColors.TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
                IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.Close, strings.close, tint = AniColors.TextSecondary)
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // 1. Genres
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(strings.genresLabel, color = AniColors.TextSecondary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        for (g in GenreCatalog.genresFor(filters.mediaType)) {
                            val selected = g.key in filters.genres
                            val label = if (strings.isArabic) g.labelAr else g.labelEn
                            FilterOptionPill(
                                label = label,
                                selected = selected,
                                onClick = { onUpdateFilters { it.toggleGenre(g.key) } }
                            )
                        }
                    }
                }

                // 2. Release Year
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(strings.releaseYearLabel, color = AniColors.TextSecondary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    val presets = listOf(
                        YearFilter.Any to strings.yearAny,
                        YearFilter.Exact(2026) to "2026",
                        YearFilter.Exact(2025) to "2025",
                        YearFilter.Range(2020, 2024) to "2020–2024",
                        YearFilter.Before(2010) to strings.yearBefore2010
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        for ((yrVal, lbl) in presets) {
                            FilterOptionPill(
                                label = lbl,
                                selected = filters.year == yrVal,
                                onClick = {
                                    customYearText = (yrVal as? YearFilter.Exact)?.year?.toString().orEmpty()
                                    onUpdateFilters { it.copy(year = yrVal) }
                                }
                            )
                        }
                    }
                    OutlinedTextField(
                        value = customYearText,
                        onValueChange = { raw ->
                            val digits = raw.filter { it.isDigit() }.take(4)
                            customYearText = digits
                            if (digits.isEmpty()) {
                                onUpdateFilters { it.copy(year = YearFilter.Any) }
                            } else if (digits.length == 4) {
                                digits.toIntOrNull()?.takeIf { it in 1950..2030 }?.let { y ->
                                    onUpdateFilters { it.copy(year = YearFilter.Exact(y)) }
                                }
                            }
                        },
                        placeholder = { Text(strings.customYearHint, color = AniColors.TextMuted, fontSize = 12.5.sp) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        colors = aniTextFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                // 3. Status (ONLY for Anime & Series)
                if (filters.supportsStatus()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(strings.statusLabel, color = AniColors.TextSecondary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val opts = listOf(
                                MediaStatusFilter.Any to strings.yearAny,
                                MediaStatusFilter.Ongoing to strings.statusOngoing,
                                MediaStatusFilter.Completed to strings.statusCompleted
                            )
                            for ((st, lbl) in opts) {
                                FilterOptionPill(
                                    label = lbl,
                                    selected = filters.status == st,
                                    onClick = { onUpdateFilters { it.copy(status = st) } }
                                )
                            }
                        }
                    }
                }

                // 4. Minimum Rating
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(strings.minRatingLabel, color = AniColors.TextSecondary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        for (r in MinRatingFilter.entries) {
                            val lbl = if (r == MinRatingFilter.Any) strings.yearAny else r.chipLabel
                            FilterOptionPill(
                                label = lbl,
                                selected = filters.minRating == r,
                                onClick = { onUpdateFilters { it.copy(minRating = r) } }
                            )
                        }
                    }
                }

                // 5. Anime Format / OVA Filter
                if (filters.supportsAnimeFormat()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(strings.formatFilterLabel, color = AniColors.TextSecondary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            for (fmt in AnimeFormatFilter.entries) {
                                FilterOptionPill(
                                    label = animeFormatLabel(fmt, strings),
                                    selected = filters.animeFormat == fmt,
                                    onClick = { onUpdateFilters { it.copy(animeFormat = fmt) } }
                                )
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = AniColors.BorderSubtle)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    shape = AniButtonShape,
                    onClick = onResetAll,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(strings.resetFilters, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold)
                }
                Button(
                    shape = AniButtonShape,
                    onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AniColors.Accent,
                        contentColor = AniColors.OnAccent
                    ),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(strings.applyFilters, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun FilterOptionPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Text(
        text = label,
        color = if (selected) AniColors.OnAccent else AniColors.TextPrimary,
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        fontSize = 12.5.sp,
        modifier = Modifier
            .clip(RoundedCornerShape(AniRadii.Pill))
            .background(if (selected) AniColors.Accent else AniColors.BgElevated)
            .border(1.dp, if (selected) AniColors.AccentHover else AniColors.BorderSubtle, RoundedCornerShape(AniRadii.Pill))
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 7.dp)
    )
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
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(kicker, color = AniColors.Accent, fontWeight = FontWeight.ExtraBold, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(title, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            OutlinedButton(
                shape = AniButtonShape,
                onClick = onShowAll,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier.height(32.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(s.showAll, color = AniColors.TextPrimary, fontSize = 12.sp, maxLines = 1)
                    Icon(
                        Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = null,
                        tint = AniColors.TextPrimary,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
        }
        StackedDeckCarousel(
            items = items,
            key = { _, a -> "${title}_${a.anilistId}" },
            cardWidth = 156.dp,
            smallRowCardWidth = 142.dp,
            onFocusedItemClick = onOpenDetails
        ) { anime, width, deckModifier, overlayModifier, _, onCardClick ->
            AnimePosterTile(
                anime = anime,
                statusName = ui.library.statusListFor(anime.anilistId)?.let { s.localizeListName(it.id, it.name) },
                modifier = deckModifier.width(width),
                overlayModifier = overlayModifier,
                onClick = onCardClick
            )
        }
    }
}

@Composable
private fun SearchingAnimatedState(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier
) {
    val theme = LocalAppTheme.current
    val glassOn = LocalLiquidGlassEnabled.current
    val inf = rememberInfiniteTransition(label = "searchLoading")
    val shimmer by inf.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1150, easing = LinearEasing), RepeatMode.Restart),
        label = "shimmer"
    )
    val dotPhase by inf.animateFloat(
        initialValue = 0f,
        targetValue = (Math.PI * 2.0).toFloat(),
        animationSpec = infiniteRepeatable(tween(1200, easing = LinearEasing), RepeatMode.Restart),
        label = "dots"
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlassSurface(
                    tier = GlassTier.Card,
                    shape = RoundedCornerShape(AniRadii.Card),
                    accentBorder = theme.primaryAccent.copy(alpha = 0.45f),
                    solidFill = AniColors.BgSurface,
                    solidBorder = AniColors.BorderSubtle
                )
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val iconScale = 0.94f + 0.08f * ((sin(dotPhase) + 1f) * 0.5f)
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .graphicsLayer {
                        scaleX = iconScale
                        scaleY = iconScale
                    }
                    .clip(CircleShape)
                    .background(theme.primaryAccent.copy(alpha = 0.16f))
                    .border(1.dp, theme.accentHover.copy(alpha = 0.45f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Rounded.Search,
                    contentDescription = null,
                    tint = theme.accentHover,
                    modifier = Modifier.size(20.dp)
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(title, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.5.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (i in 0..2) {
                            val pulse = ((sin(dotPhase - i * 0.9f) + 1f) * 0.5f)
                            Box(
                                modifier = Modifier
                                    .size((5f + 2f * pulse).dp)
                                    .clip(CircleShape)
                                    .background(theme.accentHover.copy(alpha = 0.35f + 0.65f * pulse))
                            )
                        }
                    }
                }
                Text(subtitle, color = AniColors.TextSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }

        val shimmerBrush = Brush.linearGradient(
            colors = listOf(
                if (glassOn) Color(0xFF141926) else AniColors.BgSurface,
                theme.primaryAccent.copy(alpha = 0.18f),
                if (glassOn) Color(0xFF1A2234) else AniColors.BgElevated,
                if (glassOn) Color(0xFF141926) else AniColors.BgSurface
            ),
            start = Offset((shimmer * 900f) - 450f, 0f),
            end = Offset((shimmer * 900f) + 150f, 450f)
        )

        repeat(3) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                repeat(2) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .liquidGlassSurface(
                                tier = GlassTier.Card,
                                shape = RoundedCornerShape(AniRadii.Card),
                                solidFill = AniColors.BgSurface,
                                solidBorder = AniColors.BorderSubtle
                            )
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(2f / 3f)
                                .clip(RoundedCornerShape(AniRadii.Poster))
                                .background(shimmerBrush)
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.84f)
                                .height(13.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(shimmerBrush)
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.54f)
                                .height(10.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(shimmerBrush)
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(LocalFloatingNavBottomPadding.current))
    }
}

@Composable
fun AnimePosterTile(
    anime: AnimeSearchResult,
    statusName: String? = null,
    collectionCount: Int = 0,
    showOpenCta: Boolean = false,
    modifier: Modifier = Modifier,
    overlayModifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val s = LocalStrings.current
    val tileInteraction = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .liquidGlassSurface(
                tier = GlassTier.Card,
                shape = RoundedCornerShape(AniRadii.Card),
                solidFill = AniColors.BgSurface,
                solidBorder = AniColors.BorderSubtle
            )
            .then(overlayModifier)
            .tactileCardPress(tileInteraction)
            .clickable(
                interactionSource = tileInteraction,
                indication = LocalIndication.current,
                onClick = onClick
            )
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        PosterCard(
            coverUrl = anime.thumbnailUrl(),
            title = anime.title,
            topBadge = anime.averageScore?.let { "$it%" },
            topBadgeIcon = if (anime.averageScore != null) Icons.Rounded.Star else null,
            onClick = onClick
        )
        Text(
            anime.title,
            color = AniColors.TextPrimary,
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
            minLines = 2,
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
            StatusPill("$collectionCount", AniColors.BadgeWarn, icon = Icons.Rounded.Star)
        }
        if (showOpenCta) {
            Button(
                shape = AniButtonShape,
                onClick = onClick,
                colors = ButtonDefaults.buttonColors(
                    containerColor = AniColors.Accent,
                    contentColor = AniColors.OnAccent
                ),
                contentPadding = PaddingValues(vertical = 4.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(32.dp)
            ) { Text(s.openDetails, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}
