package com.anigui.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.anigui.app.data.AnimeSearchResult
import com.anigui.app.data.MediaFilter
import com.anigui.app.data.resolveMediaKindForFilter
import com.anigui.app.state.UiState

@Composable
fun ListsScreen(
    ui: UiState,
    onSelectList: (String) -> Unit = {},
    onCreateList: (String) -> Unit,
    onRenameList: (String, String) -> Unit,
    onDeleteList: (String) -> Unit,
    onMoveAnime: (AnimeSearchResult, String?) -> Unit,
    onOpenDetails: (AnimeSearchResult) -> Unit,
    onOpenUpcoming: () -> Unit = {}
) {
    val s = LocalStrings.current
    val lists = ui.library.statusLists
    val activeList = lists.firstOrNull { it.id == ui.selectedStatusListId } ?: lists.firstOrNull()
    var newListName by remember { mutableStateOf("") }
    var showCreate by remember { mutableStateOf(false) }
    var renameInput by remember(activeList?.id) { mutableStateOf(activeList?.name.orEmpty()) }
    var confirmDelete by remember(activeList?.id) { mutableStateOf(false) }
    var mediaFilter by rememberSaveable { mutableStateOf(MediaFilter.All) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .screenCanvasBackground()
            .padding(start = 14.dp, top = 14.dp, end = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(s.lists, color = AniColors.TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp)
            OutlinedButton(onClick = { showCreate = !showCreate }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp), shape = AniButtonShape) {
                Icon(Icons.Default.Add, null, tint = AniColors.AccentHover, modifier = Modifier.size(16.dp))
                Text(s.createCustomList, color = AniColors.TextPrimary, fontSize = 12.sp)
            }
        }

        if (showCreate) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = newListName,
                    onValueChange = { newListName = it },
                    placeholder = { Text(s.newNameHint, color = AniColors.TextMuted) },
                    singleLine = true,
                    colors = aniTextFieldColors(),
                    modifier = Modifier.weight(1f)
                )
                Button(
                    shape = AniButtonShape,
                    onClick = {
                        onCreateList(newListName)
                        newListName = ""
                        showCreate = false
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AniColors.Accent,
                        contentColor = AniColors.OnAccent
                    )
                ) { Text(s.create) }
            }
        }

        // List tabs strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            for (sl in lists) {
                val active = sl.id == activeList?.id
                Box(
                    modifier = Modifier
                        .then(
                            if (active) {
                                Modifier
                                    .clip(RoundedCornerShape(AniRadii.Pill))
                                    .background(AniColors.Accent)
                                    .border(1.dp, AniColors.AccentHover, RoundedCornerShape(AniRadii.Pill))
                            } else {
                                Modifier.liquidGlassSurface(
                                    tier = GlassTier.Chip,
                                    shape = RoundedCornerShape(AniRadii.Pill),
                                    solidFill = AniColors.BgElevated,
                                    solidBorder = AniColors.BorderSubtle
                                )
                            }
                        )
                        .clickable { onSelectList(sl.id) }
                        .padding(horizontal = 12.dp, vertical = 7.dp)
                ) {
                    Text("${s.localizeListName(sl.id, sl.name)} (${sl.items.size})", color = if (active) AniColors.OnAccent else Color.White, fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
                }
            }
        }

        // Rename / Delete bar for custom lists
        if (activeList != null && !activeList.isDefault) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlassSurface(
                        tier = GlassTier.Card,
                        shape = RoundedCornerShape(AniRadii.Card),
                        solidFill = AniColors.BgSurface,
                        solidBorder = AniColors.BorderSubtle
                    )
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedTextField(
                    value = renameInput,
                    onValueChange = { renameInput = it },
                    singleLine = true,
                    colors = aniTextFieldColors(),
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(onClick = { onRenameList(activeList.id, renameInput) }, contentPadding = PaddingValues(horizontal = 10.dp), shape = AniButtonShape) {
                    Text(s.rename, color = AniColors.TextPrimary, fontSize = 12.sp)
                }
                if (confirmDelete) {
                    Button(
                        shape = AniButtonShape,
                        onClick = {
                            onDeleteList(activeList.id)
                            confirmDelete = false
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AniColors.DestructiveFill,
                            contentColor = Color.White
                        )
                    ) { Text(s.confirmDelete, fontSize = 11.sp) }
                } else {
                    IconButton(onClick = { confirmDelete = true }) {
                        Icon(Icons.Default.Delete, null, tint = AniColors.ErrorText)
                    }
                }
            }
        }

        val itemsList = remember(activeList?.id, activeList?.items) {
            activeList?.items.orEmpty().asSequence().map { it.trim() }.filter { it.isNotBlank() }.distinct().toList()
        }
        val filterCounts = remember(itemsList, ui.library.catalog) {
            computeMediaFilterCounts(itemsList) { alId ->
                val clean = alId.removePrefix("al:").trim()
                val cat = ui.library.catalog[alId] ?: ui.library.catalog[clean]
                resolveMediaKindForFilter(alId, cat)
            }
        }
        MediaFilterPillsBar(
            selected = mediaFilter,
            onSelect = { mediaFilter = it },
            counts = filterCounts
        )
        val filteredItems = remember(itemsList, mediaFilter, ui.library.catalog) {
            if (mediaFilter == MediaFilter.All) {
                itemsList
            } else {
                itemsList.filter { alId ->
                    val clean = alId.removePrefix("al:").trim()
                    val cat = ui.library.catalog[alId] ?: ui.library.catalog[clean]
                    mediaFilter.matches(resolveMediaKindForFilter(alId, cat))
                }
            }
        }
        val showUpcoming = activeList?.id == "watching" || activeList?.id == "plan_to_watch"
        if (showUpcoming && ui.nextEpisodeMap.isNotEmpty()) {
            val listSet = remember(itemsList) { itemsList.map { it.removePrefix("al:").trim() }.toSet() }
            val upcomingForList = remember(ui.nextEpisodeMap, listSet) {
                ui.nextEpisodeMap.values
                    .filter { it.anilistId.removePrefix("al:").trim() in listSet }
                    .sortedBy { it.airingAtUnix }
            }
            if (upcomingForList.isNotEmpty()) {
                UpcomingWatchlistStrip(
                    items = upcomingForList,
                    catalog = ui.library.catalog,
                    onOpenDetails = onOpenDetails,
                    onSeeAll = onOpenUpcoming
                )
            }
        }
        if (itemsList.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = LocalFloatingNavBottomPadding.current),
                contentAlignment = Alignment.Center
            ) {
                Text(s.emptyList, color = AniColors.TextSecondary, fontSize = 14.sp)
            }
        } else if (filteredItems.isEmpty()) {
            val emptyFilterMsg = when (mediaFilter) {
                MediaFilter.Anime -> s.emptyFilterAnimeList
                MediaFilter.Movie -> s.emptyFilterMoviesList
                MediaFilter.Series -> s.emptyFilterSeriesList
                MediaFilter.All -> s.emptyList
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = LocalFloatingNavBottomPadding.current),
                contentAlignment = Alignment.Center
            ) {
                Text(emptyFilterMsg, color = AniColors.TextSecondary, fontSize = 14.sp)
            }
        } else {
            val gridState = rememberPreservedLazyGridState(key = "lists:${activeList?.id.orEmpty()}:${mediaFilter.name}")
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Adaptive(minSize = 148.dp),
                contentPadding = PaddingValues(top = 2.dp, bottom = LocalFloatingNavBottomPadding.current),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f)
            ) {
                items(filteredItems, key = { it }) { alId ->
                    val anime = ui.library.catalog[alId] ?: AnimeSearchResult("$alId::", alId, title = "Anime #$alId")
                    var moveMenu by remember(alId) { mutableStateOf(false) }
                    Column(
                        modifier = Modifier
                            .liquidGlassSurface(
                                tier = GlassTier.Card,
                                shape = RoundedCornerShape(AniRadii.Card),
                                solidFill = AniColors.BgSurface,
                                solidBorder = AniColors.BorderSubtle
                            )
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        PosterCard(
                            coverUrl = anime.thumbnailUrl(),
                            title = anime.title,
                            topBadge = anime.averageScore?.let { "$it%" },
                            topBadgeIcon = if (anime.averageScore != null) Icons.Rounded.Star else null,
                            onClick = { onOpenDetails(anime) }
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
                        Box {
                            OutlinedButton(
                                shape = AniButtonShape,
                                onClick = { moveMenu = true },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(32.dp)
                            ) {
                                Icon(Icons.Default.SwapHoriz, null, tint = AniColors.TextSecondary, modifier = Modifier.size(14.dp))
                                Text(" ${s.moveTo}", color = AniColors.TextPrimary, fontSize = 11.5.sp)
                            }
                            DropdownMenu(
                                expanded = moveMenu,
                                onDismissRequest = { moveMenu = false },
                                modifier = Modifier.background(AniColors.BgElevated)
                            ) {
                                lists.forEach { target ->
                                    DropdownMenuItem(
                                        text = { Text(s.localizeListName(target.id, target.name), color = AniColors.TextPrimary) },
                                        onClick = {
                                            moveMenu = false
                                            onMoveAnime(anime, target.id)
                                        }
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text(s.removeFromLists, color = AniColors.ErrorText) },
                                    onClick = {
                                        moveMenu = false
                                        onMoveAnime(anime, null)
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun CollectionsScreen(
    ui: UiState,
    onSelectCollection: (String) -> Unit = {},
    onCreateCollection: (String) -> Unit,
    onRenameCollection: (String, String) -> Unit,
    onDeleteCollection: (String) -> Unit,
    onRemoveFromCollection: (AnimeSearchResult, String) -> Unit,
    onOpenDetails: (AnimeSearchResult) -> Unit
) {
    val s = LocalStrings.current
    val cols = ui.library.collections
    val activeCol = cols.firstOrNull { it.id == ui.selectedCollectionId } ?: cols.firstOrNull()
    var newColName by remember { mutableStateOf("") }
    var showCreate by remember { mutableStateOf(false) }
    var renameInput by remember(activeCol?.id, s.isArabic) {
        mutableStateOf(activeCol?.let { s.localizeCollectionName(it.id, it.name) }.orEmpty())
    }
    var confirmDelete by remember(activeCol?.id) { mutableStateOf(false) }
    var mediaFilter by rememberSaveable { mutableStateOf(MediaFilter.All) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .screenCanvasBackground()
            .padding(start = 14.dp, top = 14.dp, end = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(s.collections, color = AniColors.TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp)
            OutlinedButton(onClick = { showCreate = !showCreate }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp), shape = AniButtonShape) {
                Icon(Icons.Default.Add, null, tint = AniColors.BadgeArabic, modifier = Modifier.size(16.dp))
                Text(s.createCollection, color = AniColors.TextPrimary, fontSize = 12.sp)
            }
        }

        if (showCreate) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = newColName,
                    onValueChange = { newColName = it },
                    placeholder = { Text(s.newNameHint, color = AniColors.TextMuted) },
                    singleLine = true,
                    colors = aniTextFieldColors(),
                    modifier = Modifier.weight(1f)
                )
                Button(
                    shape = AniButtonShape,
                    onClick = {
                        onCreateCollection(newColName)
                        newColName = ""
                        showCreate = false
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AniColors.Accent,
                        contentColor = AniColors.OnAccent
                    )
                ) { Text(s.create) }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            for (col in cols) {
                val active = col.id == activeCol?.id
                Box(
                    modifier = Modifier
                        .then(
                            if (active) {
                                Modifier
                                    .clip(RoundedCornerShape(AniRadii.Pill))
                                    .background(AniColors.BadgeArabic.copy(alpha = 0.25f))
                                    .border(1.dp, AniColors.BadgeArabic, RoundedCornerShape(AniRadii.Pill))
                            } else {
                                Modifier.liquidGlassSurface(
                                    tier = GlassTier.Chip,
                                    shape = RoundedCornerShape(AniRadii.Pill),
                                    solidFill = AniColors.BgElevated,
                                    solidBorder = AniColors.BorderSubtle
                                )
                            }
                        )
                        .clickable { onSelectCollection(col.id) }
                        .padding(horizontal = 12.dp, vertical = 7.dp)
                ) {
                    Text(
                        "${s.localizeCollectionName(col.id, col.name)} (${col.items.size})",
                        color = if (active) AniColors.BadgeArabic else AniColors.TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.5.sp
                    )
                }
            }
        }

        if (activeCol != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlassSurface(
                        tier = GlassTier.Card,
                        shape = RoundedCornerShape(AniRadii.Card),
                        solidFill = AniColors.BgSurface,
                        solidBorder = AniColors.BorderSubtle
                    )
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedTextField(
                    value = renameInput,
                    onValueChange = { renameInput = it },
                    singleLine = true,
                    colors = aniTextFieldColors(),
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(onClick = { onRenameCollection(activeCol.id, renameInput) }, contentPadding = PaddingValues(horizontal = 10.dp), shape = AniButtonShape) {
                    Text(s.rename, color = AniColors.TextPrimary, fontSize = 12.sp)
                }
                if (confirmDelete) {
                    Button(
                        shape = AniButtonShape,
                        onClick = {
                            onDeleteCollection(activeCol.id)
                            confirmDelete = false
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AniColors.DestructiveFill,
                            contentColor = Color.White
                        )
                    ) { Text(s.confirmDelete, fontSize = 11.sp) }
                } else {
                    IconButton(onClick = { confirmDelete = true }) {
                        Icon(Icons.Default.Delete, null, tint = AniColors.ErrorText)
                    }
                }
            }
        }

        val itemsList = remember(activeCol?.id, activeCol?.items) {
            activeCol?.items.orEmpty().asSequence().map { it.trim() }.filter { it.isNotBlank() }.distinct().toList()
        }
        val filterCounts = remember(itemsList, ui.library.catalog) {
            computeMediaFilterCounts(itemsList) { alId ->
                val clean = alId.removePrefix("al:").trim()
                val cat = ui.library.catalog[alId] ?: ui.library.catalog[clean]
                resolveMediaKindForFilter(alId, cat)
            }
        }
        MediaFilterPillsBar(
            selected = mediaFilter,
            onSelect = { mediaFilter = it },
            counts = filterCounts
        )
        val filteredItems = remember(itemsList, mediaFilter, ui.library.catalog) {
            if (mediaFilter == MediaFilter.All) {
                itemsList
            } else {
                itemsList.filter { alId ->
                    val clean = alId.removePrefix("al:").trim()
                    val cat = ui.library.catalog[alId] ?: ui.library.catalog[clean]
                    mediaFilter.matches(resolveMediaKindForFilter(alId, cat))
                }
            }
        }
        if (itemsList.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = LocalFloatingNavBottomPadding.current),
                contentAlignment = Alignment.Center
            ) {
                Text(s.emptyList, color = AniColors.TextSecondary, fontSize = 14.sp)
            }
        } else if (filteredItems.isEmpty()) {
            val emptyFilterMsg = when (mediaFilter) {
                MediaFilter.Anime -> s.emptyFilterAnimeCollection
                MediaFilter.Movie -> s.emptyFilterMoviesCollection
                MediaFilter.Series -> s.emptyFilterSeriesCollection
                MediaFilter.All -> s.emptyList
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = LocalFloatingNavBottomPadding.current),
                contentAlignment = Alignment.Center
            ) {
                Text(emptyFilterMsg, color = AniColors.TextSecondary, fontSize = 14.sp)
            }
        } else {
            val gridState = rememberPreservedLazyGridState(key = "collections:${activeCol?.id.orEmpty()}:${mediaFilter.name}")
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Adaptive(minSize = 148.dp),
                contentPadding = PaddingValues(top = 2.dp, bottom = LocalFloatingNavBottomPadding.current),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f)
            ) {
                items(filteredItems, key = { it }) { alId ->
                    val anime = ui.library.catalog[alId] ?: AnimeSearchResult("$alId::", alId, title = "Anime #$alId")
                    val statusBadge = ui.library.statusListFor(alId)?.let { s.localizeListName(it.id, it.name) }
                    Column(
                        modifier = Modifier
                            .liquidGlassSurface(
                                tier = GlassTier.Card,
                                shape = RoundedCornerShape(AniRadii.Card),
                                solidFill = AniColors.BgSurface,
                                solidBorder = AniColors.BorderSubtle
                            )
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        PosterCard(
                            coverUrl = anime.thumbnailUrl(),
                            title = anime.title,
                            topBadge = statusBadge,
                            onClick = { onOpenDetails(anime) }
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
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Button(
                                shape = AniButtonShape,
                                onClick = { onOpenDetails(anime) },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = AniColors.Accent,
                                    contentColor = AniColors.OnAccent
                                ),
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(32.dp)
                            ) { Text(s.details, fontSize = 11.5.sp) }
                            IconButton(
                                onClick = { activeCol?.let { onRemoveFromCollection(anime, it.id) } },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Default.Delete, null, tint = AniColors.ErrorText, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}
