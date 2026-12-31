package com.anigui.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.ViewCarousel
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.anigui.app.data.AnimeSearchResult
import com.anigui.app.data.CinemaClient
import com.anigui.app.data.DownloadJob
import com.anigui.app.data.DownloadStatus
import com.anigui.app.data.DownloadsViewMode
import com.anigui.app.data.MiruroClient
import com.anigui.app.data.RawSubtitleRef
import com.anigui.app.data.RollingShowBuffer
import com.anigui.app.data.SavedDownload
import com.anigui.app.data.SmartRollingPlanner
import com.anigui.app.data.formatBytes
import com.anigui.app.state.DownloadQualityModalState
import java.io.File

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DownloadFolderCard(
    downloadsPath: String,
    hasStorageAccess: Boolean,
    onSaveDownloadDir: (String) -> Unit,
    onBrowseDownloadFolder: () -> Unit,
    onResetDownloadFolder: () -> Unit,
    onGrantStorageAccess: () -> Unit
) {
    val s = LocalStrings.current
    var draftPath by remember(downloadsPath) { mutableStateOf(downloadsPath) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .liquidGlassSurface(
                tier = GlassTier.Card,
                shape = RoundedCornerShape(AniRadii.Card),
                accentBorder = if (hasStorageAccess) null else AniColors.BadgeWarn,
                solidFill = AniColors.BgSurface,
                solidBorder = if (hasStorageAccess) AniColors.BorderSubtle else AniColors.BadgeWarn
            )
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(s.downloadDirectory, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        OutlinedTextField(
            value = draftPath,
            onValueChange = { draftPath = it },
            singleLine = true,
            colors = aniTextFieldColors(),
            modifier = Modifier.fillMaxWidth()
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onBrowseDownloadFolder, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp), shape = AniButtonShape) {
                Text(s.browseFolder, color = AniColors.TextPrimary, fontSize = 12.sp)
            }
            Button(
                shape = AniButtonShape,
                onClick = { onSaveDownloadDir(draftPath) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = AniColors.Accent,
                    contentColor = AniColors.OnAccent
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(s.saveFolder, fontSize = 12.sp)
            }
            OutlinedButton(onClick = onResetDownloadFolder, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp), shape = AniButtonShape) {
                Text(s.resetDefaultFolder, color = AniColors.TextSecondary, fontSize = 12.sp)
            }
        }
        if (!hasStorageAccess) {
            Text(s.storagePermissionNeeded, color = AniColors.BadgeWarn, fontSize = 12.sp)
            Button(
                shape = AniButtonShape,
                onClick = onGrantStorageAccess,
                colors = ButtonDefaults.buttonColors(containerColor = AniColors.BadgeWarn, contentColor = Color.Black),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(s.grantStorageAccess, fontWeight = FontWeight.Bold)
            }
        } else {
            Text(s.downloadFolderHint, color = AniColors.TextMuted, fontSize = 11.5.sp)
        }
    }
}

data class DownloadFolderGroup(
    val key: String,
    val folderPath: String?,
    val displayTitle: String,
    val folderLabel: String,
    val seasonBadge: String,
    val seasonSortOrder: Int,
    val isMovie: Boolean,
    val coverUrl: String?,
    val anilistId: String,
    val totalBytes: Long,
    val items: List<SavedDownload>
)

private fun stripSeasonTitleSuffix(raw: String): String {
    val patterns = listOf(
        Regex("""(?i)(?:[:\s-]+)Season\s+\d+(?:\s+Part\s+\d+)?(?:\s*[:\-].*)?$"""),
        Regex("""(?i)\s+\d+(?:st|nd|rd|th)\s+Season(?:\s+Part\s+\d+)?(?:\s*[:\-].*)?$"""),
        Regex("""(?i)\s+s\d+(?:\s+Part\s+\d+)?$"""),
        Regex("""(?i)(?:[:\s-]+)The\s+Final\s+Season(?:\s+Part\s+\d+)?(?:\s*[:\-].*)?$""")
    )
    var s = raw.trim()
    for (p in patterns) {
        val replaced = p.replace(s, "").trimEnd(':', '-', '–', '—', ' ').trim()
        if (replaced.isNotBlank() && replaced != s) {
            s = replaced
            break
        }
    }
    return s.replace(Regex("""\s+"""), " ").trim().ifBlank { raw.trim() }
}

private fun parseSeasonBadgeAndOrder(seasonName: String, isMovie: Boolean, movieLabel: String): Pair<String, Int> {
    if (isMovie) return movieLabel to 0
    val clean = seasonName.trim()
    Regex("""(?i)Season\s+(\d+)(?:\s+(Part\s+\d+))?""").find(clean)?.let { m ->
        val num = m.groupValues[1].toIntOrNull() ?: 1
        val part = m.groupValues[2].trim()
        val badge = if (part.isNotEmpty()) "s$num $part" else "s$num"
        return badge to num
    }
    Regex("""(?i)^s(\d+)(?:\s+(Part\s+\d+))?$""").find(clean)?.let { m ->
        val num = m.groupValues[1].toIntOrNull() ?: 1
        val part = m.groupValues[2].trim()
        val badge = if (part.isNotEmpty()) "s$num $part" else "s$num"
        return badge to num
    }
    if (clean.contains("Final", ignoreCase = true)) {
        return "Final" to 999
    }
    if (clean.isNotBlank()) return clean to 1
    return "s1" to 1
}

private fun naturalEpisodeSortKey(ep: String): Pair<Double, String> {
    CinemaClient.parseSeasonEpisodeToken(ep)?.let { (s, e) ->
        return (s * 100_000.0 + e.toDouble()) to ep
    }
    val n = ep.toDoubleOrNull() ?: Double.MAX_VALUE
    return n to ep
}

private fun groupSavedDownloads(
    visibleSaved: List<SavedDownload>,
    downloadsRootPath: String,
    catalog: Map<String, AnimeSearchResult>,
    movieLabel: String
): List<DownloadFolderGroup> {
    if (visibleSaved.isEmpty()) return emptyList()
    val rootCanon = downloadsRootPath.takeIf { it.isNotBlank() }?.let {
        runCatching { File(it).canonicalPath }.getOrNull()
    }

    val grouped = linkedMapOf<String, MutableList<SavedDownload>>()
    val folderPathByKey = mutableMapOf<String, String?>()

    for (item in visibleSaved) {
        val file = File(item.videoPath)
        val parent = file.parentFile
        val parentCanon = parent?.let { runCatching { it.canonicalPath }.getOrNull() }
        val inRootDir = parentCanon != null && rootCanon != null && parentCanon == rootCanon
        val key: String
        val folderPath: String?
        if (parent != null && parentCanon != null && !inRootDir) {
            key = "dir:$parentCanon"
            folderPath = parent.absolutePath
        } else {
            val baseId = item.anilistId.ifBlank { stripSeasonTitleSuffix(item.title).lowercase() }
            key = "loose:$baseId:${item.seasonName.lowercase()}"
            folderPath = null
        }
        grouped.getOrPut(key) { mutableListOf() }.add(item)
        if (!folderPathByKey.containsKey(key)) {
            folderPathByKey[key] = folderPath
        }
    }

    return grouped.entries.map { (key, list) ->
        val sortedItems = list.sortedWith(
            compareBy<SavedDownload> { naturalEpisodeSortKey(it.episode).first }
                .thenBy { naturalEpisodeSortKey(it.episode).second }
        )
        val first = sortedItems.first()
        val alId = sortedItems.firstNotNullOfOrNull { it.anilistId.ifBlank { null } }.orEmpty()
        val catEntry = catalog[alId] ?: catalog["al:$alId"]
        val isMovie = first.anilistId.startsWith("mv_") ||
            first.seasonName.equals("Movies", ignoreCase = true) ||
            File(first.videoPath).nameWithoutExtension.equals("Movie", ignoreCase = true) ||
            (catEntry?.isMovieDisplay() == true)
        val displayTitle = stripSeasonTitleSuffix(first.title.ifBlank { catEntry?.title ?: "Unknown" })
        val (seasonBadge, seasonOrder) = parseSeasonBadgeAndOrder(first.seasonName, isMovie, movieLabel)
        val folderLabel = if (isMovie) displayTitle else "$displayTitle $seasonBadge"
        val cover = sortedItems.firstNotNullOfOrNull { it.coverUrl?.ifBlank { null } } ?: catEntry?.coverUrl
        val totalBytes = sortedItems.sumOf { it.fileSizeBytes }

        DownloadFolderGroup(
            key = key,
            folderPath = folderPathByKey[key],
            displayTitle = displayTitle,
            folderLabel = folderLabel,
            seasonBadge = seasonBadge,
            seasonSortOrder = seasonOrder,
            isMovie = isMovie,
            coverUrl = cover,
            anilistId = alId,
            totalBytes = totalBytes,
            items = sortedItems
        )
    }.sortedWith(
        compareBy<DownloadFolderGroup> { it.displayTitle.lowercase() }
            .thenBy { it.seasonSortOrder }
            .thenBy { it.folderLabel.lowercase() }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DownloadsScreen(
    activeJobs: List<DownloadJob>,
    savedDownloads: List<SavedDownload>,
    downloadsRootPath: String,
    catalog: Map<String, AnimeSearchResult>,
    selectedFolderKey: String?,
    viewMode: DownloadsViewMode,
    onSelectViewMode: (DownloadsViewMode) -> Unit,
    onOpenFolder: (String) -> Unit,
    onCloseFolder: () -> Unit,
    onScanFolder: () -> Unit,
    onDismissFailed: () -> Unit,
    onPause: (Long) -> Unit,
    onResume: (DownloadJob) -> Unit,
    onCancel: (Long) -> Unit,
    onPlayOffline: (SavedDownload) -> Unit,
    onOpenDetails: (SavedDownload) -> Unit,
    onDeleteSaved: (SavedDownload) -> Unit,
    onDeleteSavedBatch: (List<SavedDownload>) -> Unit,
    onDeleteFolder: (folderPath: String?, items: List<SavedDownload>) -> Unit,
    autoCleanEnabled: Boolean = true,
    onToggleAutoClean: (Boolean) -> Unit = {},
    smartRollingEnabled: Boolean = false,
    smartRollingWifiOnly: Boolean = true,
    rollingBuffers: Map<String, RollingShowBuffer> = emptyMap(),
    onToggleSmartRolling: (Boolean) -> Unit = {},
    onToggleSmartRollingWifiOnly: (Boolean) -> Unit = {},
    onCleanCompletedNow: () -> Unit = {},
    onTogglePinned: (SavedDownload) -> Unit = {}
) {
    val s = LocalStrings.current
    var selectMode by remember(selectedFolderKey) { mutableStateOf(false) }
    var selectedPaths by remember(selectedFolderKey) { mutableStateOf(emptySet<String>()) }
    var confirmBulkDelete by remember(selectedFolderKey) { mutableStateOf(false) }
    var pendingDeleteFolder by remember { mutableStateOf<DownloadFolderGroup?>(null) }

    val activeKeys = activeJobs
        .filter {
            it.status == DownloadStatus.Queued ||
                it.status == DownloadStatus.Downloading ||
                it.status == DownloadStatus.Muxing ||
                it.status == DownloadStatus.Paused
        }
        .map { "${it.anilistId}:${it.episode}" }
        .toSet()
    val visibleSaved = savedDownloads.filterNot { "${it.anilistId}:${it.episode}" in activeKeys }
    val groups = remember(visibleSaved, downloadsRootPath, catalog, s.movieSingular) {
        groupSavedDownloads(visibleSaved, downloadsRootPath, catalog, s.movieSingular)
    }
    val hasFailed = activeJobs.any { it.status == DownloadStatus.Failed }

    val activeGroup = selectedFolderKey?.let { key -> groups.firstOrNull { it.key == key } }
    LaunchedEffect(selectedFolderKey, activeGroup) {
        if (selectedFolderKey != null && activeGroup == null) {
            onCloseFolder()
        }
    }

    if (pendingDeleteFolder != null) {
        val targetGroup = pendingDeleteFolder!!
        val countLbl = if (targetGroup.isMovie) {
            "1 ${s.movieSingular}"
        } else if (targetGroup.items.size == 1) {
            "1 ${s.episodeSingular}"
        } else {
            "${targetGroup.items.size} ${s.episodes}"
        }
        LiquidGlassModal(
            onDismissRequest = { pendingDeleteFolder = null },
            maxWidth = 390.dp
        ) {
            Text(s.deleteFolderConfirmTitle, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text(targetGroup.folderLabel, color = AniColors.AccentHover, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Text("$countLbl · ${formatBytes(targetGroup.totalBytes)}", color = AniColors.TextSecondary, fontSize = 12.sp)
            Text(s.deleteFolderConfirmBody, color = AniColors.TextSecondary, fontSize = 13.sp)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                LiquidGlassButton(
                    text = s.cancel,
                    primary = false,
                    onClick = { pendingDeleteFolder = null },
                    modifier = Modifier.weight(1f)
                )
                LiquidGlassButton(
                    text = s.confirmDelete,
                    primary = true,
                    onClick = {
                        pendingDeleteFolder = null
                        onDeleteFolder(targetGroup.folderPath, targetGroup.items)
                        if (selectedFolderKey == targetGroup.key) {
                            onCloseFolder()
                        }
                    },
                    modifier = Modifier.weight(1.2f)
                )
            }
        }
    }

    // Dedicated Folder View when a season/movie folder card is tapped
    if (selectedFolderKey != null && activeGroup != null) {
        val folderItems = activeGroup.items
        val validPaths = remember(folderItems) { folderItems.mapTo(HashSet()) { it.videoPath } }
        val activeSelection = selectedPaths.filterTo(HashSet()) { it in validPaths }
        val countLbl = if (activeGroup.isMovie) {
            "1 ${s.movieSingular}"
        } else if (folderItems.size == 1) {
            "1 ${s.episodeSingular}"
        } else {
            "${folderItems.size} ${s.episodes}"
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .screenCanvasBackground()
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    IconButton(onClick = onCloseFolder) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, s.back, tint = AniColors.TextPrimary)
                    }
                    Text(
                        activeGroup.folderLabel,
                        color = AniColors.TextPrimary,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 18.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(
                        shape = AniButtonShape,
                        onClick = { onOpenDetails(folderItems.first()) },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.height(34.dp)
                    ) {
                        Text(s.details, color = AniColors.TextPrimary, fontSize = 12.sp)
                    }
                    IconButton(
                        onClick = { pendingDeleteFolder = activeGroup },
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(Icons.Default.Delete, s.deleteFolder, tint = AniColors.ErrorText)
                    }
                }
            }

            // Summary Header Card
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlassSurface(
                        tier = GlassTier.Card,
                        shape = RoundedCornerShape(AniRadii.Card),
                        solidFill = AniColors.BgSurface,
                        solidBorder = AniColors.BorderSubtle
                    )
                    .padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PosterCard(
                    coverUrl = activeGroup.coverUrl,
                    title = activeGroup.displayTitle,
                    topBadge = activeGroup.seasonBadge,
                    topBadgeColor = AniColors.Accent,
                    topBadgeTextColor = AniColors.OnAccent,
                    modifier = Modifier.width(64.dp)
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(activeGroup.displayTitle, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        StatusPill(activeGroup.seasonBadge, AniColors.Accent, AniColors.OnAccent, solid = true)
                        StatusPill(countLbl, AniColors.BadgeArabic)
                    }
                    if (smartRollingEnabled && !activeGroup.isMovie) {
                        val bKey = SmartRollingPlanner.showKeyFor(activeGroup.anilistId, activeGroup.displayTitle)
                        rollingBuffers[bKey]?.let { buf ->
                            StatusPill(
                                String.format(s.smartRollingBadgeFormat, buf.targetBufferSize),
                                AniColors.AccentSubtle,
                                AniColors.AccentHover
                            )
                        }
                    }
                    Text(formatBytes(activeGroup.totalBytes), color = AniColors.TextSecondary, fontSize = 12.sp)
                }
            }

            // Select / Batch Delete bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (activeGroup.isMovie) s.movieSingular else s.episodes,
                    color = AniColors.TextPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
                OutlinedButton(
                    shape = AniButtonShape,
                    onClick = {
                        selectMode = !selectMode
                        confirmBulkDelete = false
                        if (!selectMode) selectedPaths = emptySet()
                    },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        if (selectMode) s.cancel else s.selectMode,
                        color = if (selectMode) AniColors.ErrorText else AniColors.TextPrimary,
                        fontSize = 12.sp
                    )
                }
            }

            if (selectMode) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        shape = AniButtonShape,
                        onClick = {
                            selectedPaths = validPaths.toSet()
                            confirmBulkDelete = false
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(s.selectAll, color = AniColors.TextPrimary, fontSize = 12.sp)
                    }
                    if (activeSelection.isNotEmpty()) {
                        OutlinedButton(
                            shape = AniButtonShape,
                            onClick = {
                                selectedPaths = emptySet()
                                confirmBulkDelete = false
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(s.clearSelection, color = AniColors.TextSecondary, fontSize = 12.sp)
                        }
                        Button(
                            shape = AniButtonShape,
                            onClick = {
                                if (!confirmBulkDelete) {
                                    confirmBulkDelete = true
                                } else {
                                    val targets = folderItems.filter { it.videoPath in activeSelection }
                                    onDeleteSavedBatch(targets)
                                    selectedPaths = emptySet()
                                    confirmBulkDelete = false
                                    selectMode = false
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (confirmBulkDelete) Color(0xFFB91C1C) else AniColors.DestructiveFill,
                                contentColor = Color.White
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                        ) {
                            Icon(Icons.Default.Delete, null, modifier = Modifier.size(16.dp))
                            Text(
                                if (confirmBulkDelete) {
                                    " ${s.confirmDelete} (${activeSelection.size})"
                                } else {
                                    " ${s.deleteSelectedCount} (${activeSelection.size})"
                                },
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }

            for (item in folderItems) {
                val isSelected = item.videoPath in activeSelection
                FolderEpisodeRow(
                    item = item,
                    selectMode = selectMode,
                    selected = isSelected,
                    onToggleSelect = {
                        confirmBulkDelete = false
                        selectedPaths = if (isSelected) {
                            activeSelection - item.videoPath
                        } else {
                            activeSelection + item.videoPath
                        }
                    },
                    onPlay = { onPlayOffline(item) },
                    onDelete = { onDeleteSaved(item) },
                    onTogglePinned = { onTogglePinned(item) }
                )
            }
            Spacer(Modifier.height(LocalFloatingNavBottomPadding.current))
        }
        return
    }

    // Main Downloads View (Active Queue + Grouped Season/Movie Folder Cards)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .screenCanvasBackground()
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(s.downloads, color = AniColors.TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp)
            LiquidGlassButton(
                text = s.scanFolder,
                primary = false,
                icon = Icons.Default.Refresh,
                onClick = onScanFolder,
                contentPadding = PaddingValues(horizontal = 11.dp, vertical = 6.dp)
            )
        }

        // Storage Summary & Smart Auto-Clean Card (Tier-A Optical Floating Header)
        val totalSavedBytes = remember(visibleSaved) { visibleSaved.sumOf { it.fileSizeBytes } }
        val cleanableCount = remember(visibleSaved) {
            visibleSaved.count { !it.pinned && it.progressPercent > 0.90f }
        }
        val perSeriesBreakdown = remember(groups) {
            groups.groupBy { it.displayTitle }
                .map { (title, list) -> title to list.sumOf { it.totalBytes } }
                .sortedByDescending { it.second }
                .take(4)
        }
        LiquidGlassSurface(
            tier = LiquidGlassTier.OpticalFloating,
            shape = RoundedCornerShape(AniRadii.Card),
            cornerRadiusDp = AniRadii.Card,
            accentGlow = AniColors.Accent.copy(alpha = 0.48f),
            scrimAlpha = 0.18f,
            solidFill = AniColors.BgSurface,
            solidBorder = AniColors.BorderSubtle
        ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = s.storageSummaryTitle,
                        color = AniColors.TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.5.sp
                    )
                    Text(
                        text = "${formatBytes(totalSavedBytes)} · ${visibleSaved.size} ${s.episodes}",
                        color = AniColors.AccentHover,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.5.sp
                    )
                }
                LiquidGlassButton(
                    text = if (cleanableCount > 0) "${s.cleanCompletedNow} ($cleanableCount)" else s.cleanCompletedNow,
                    primary = cleanableCount > 0,
                    icon = Icons.Rounded.Delete,
                    enabled = cleanableCount > 0,
                    onClick = onCleanCompletedNow,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                )
            }
            if (perSeriesBreakdown.isNotEmpty() && totalSavedBytes > 0L) {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    for ((seriesTitle, bytes) in perSeriesBreakdown) {
                        val frac = (bytes.toFloat() / totalSavedBytes.coerceAtLeast(1L).toFloat()).coerceIn(0.03f, 1f)
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = seriesTitle,
                                    color = AniColors.TextSecondary,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = formatBytes(bytes),
                                    color = AniColors.TextPrimary,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            LiquidGlassProgressBar(
                                progress = frac,
                                color = AniColors.Accent,
                                isAnimating = false,
                                height = 5.dp
                            )
                        }
                    }
                }
            }
            HorizontalDivider(color = AniColors.BorderSubtle)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = s.autoCleanTitle,
                        color = AniColors.TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp
                    )
                    Text(
                        text = s.autoCleanDesc,
                        color = AniColors.TextMuted,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                }
                Spacer(Modifier.width(10.dp))
                Switch(
                    checked = autoCleanEnabled,
                    onCheckedChange = onToggleAutoClean,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = AniColors.OnAccent,
                        checkedTrackColor = AniColors.Accent
                    )
                )
            }
            HorizontalDivider(color = AniColors.BorderSubtle)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = s.smartRollingTitle,
                        color = AniColors.TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp
                    )
                    Text(
                        text = s.smartRollingDesc,
                        color = AniColors.TextMuted,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                }
                Spacer(Modifier.width(10.dp))
                Switch(
                    checked = smartRollingEnabled,
                    onCheckedChange = onToggleSmartRolling,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = AniColors.OnAccent,
                        checkedTrackColor = AniColors.Accent
                    )
                )
            }
            if (smartRollingEnabled) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = s.smartRollingWifiOnlyTitle,
                            color = AniColors.TextPrimary,
                            fontWeight = FontWeight.Medium,
                            fontSize = 12.5.sp
                        )
                        Text(
                            text = s.smartRollingWifiOnlyDesc,
                            color = AniColors.TextMuted,
                            fontSize = 10.5.sp
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Switch(
                        checked = smartRollingWifiOnly,
                        onCheckedChange = onToggleSmartRollingWifiOnly,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = AniColors.OnAccent,
                            checkedTrackColor = AniColors.Accent
                        )
                    )
                }
            }
        }
        }

        // Active Downloads Queue
        if (activeJobs.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(s.activeDownloads, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    StatusPill("${activeJobs.size}", AniColors.Accent)
                }
                if (hasFailed) {
                    OutlinedButton(onClick = onDismissFailed, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp), shape = AniButtonShape) {
                        Text(s.dismissFailed, color = AniColors.ErrorText, fontSize = 11.5.sp)
                    }
                }
            }

            for (job in activeJobs) {
                ActiveDownloadCard(
                    job = job,
                    onPause = { onPause(job.id) },
                    onResume = { onResume(job) },
                    onCancel = { onCancel(job.id) }
                )
            }
        }

        // Saved Folders Header + View Mode Switcher
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(s.savedFolders, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                StatusPill("${groups.size}", AniColors.BadgeArabic)
            }
            DownloadsViewModeSwitcher(
                viewMode = viewMode,
                onSelect = onSelectViewMode
            )
        }

        if (groups.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlassSurface(
                        tier = GlassTier.Card,
                        shape = RoundedCornerShape(AniRadii.Card),
                        solidFill = AniColors.BgSurface,
                        solidBorder = AniColors.BorderSubtle
                    )
                    .padding(18.dp)
            ) {
                Text(s.noSavedDownloads, color = AniColors.TextSecondary, fontSize = 13.sp)
            }
        } else {
            AnimatedContent(
                targetState = viewMode,
                transitionSpec = {
                    fadeIn(tween(180, delayMillis = 90)) togetherWith fadeOut(tween(100))
                },
                label = "downloadsViewSwitch"
            ) { mode ->
                when (mode) {
                    DownloadsViewMode.Grid -> {
                        val rows = groups.chunked(2)
                        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            for (pair in rows) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    for (group in pair) {
                                        val rollCap = if (smartRollingEnabled && !group.isMovie) {
                                            rollingBuffers[SmartRollingPlanner.showKeyFor(group.anilistId, group.displayTitle)]?.targetBufferSize
                                        } else null
                                        DownloadFolderCardCell(
                                            group = group,
                                            rollingTargetCap = rollCap,
                                            modifier = Modifier.weight(1f),
                                            onOpenFolder = { onOpenFolder(group.key) },
                                            onRequestDeleteFolder = { pendingDeleteFolder = group }
                                        )
                                    }
                                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }

                    DownloadsViewMode.Deck -> {
                        StackedDeckCarousel(
                            items = groups,
                            key = { _, g -> g.key },
                            cardWidth = 176.dp,
                            smallRowCardWidth = 160.dp,
                            onFocusedItemClick = { onOpenFolder(it.key) }
                        ) { group, width, deckModifier, overlayModifier, isFocused, onCardClick ->
                            val rollCap = if (smartRollingEnabled && !group.isMovie) {
                                rollingBuffers[SmartRollingPlanner.showKeyFor(group.anilistId, group.displayTitle)]?.targetBufferSize
                            } else null
                            DownloadFolderDeckCard(
                                group = group,
                                rollingTargetCap = rollCap,
                                cardWidth = width,
                                modifier = deckModifier,
                                overlayModifier = overlayModifier,
                                actionsEnabled = isFocused,
                                onCardClick = onCardClick,
                                onRequestDeleteFolder = { pendingDeleteFolder = group }
                            )
                        }
                    }

                    DownloadsViewMode.List -> {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            for (group in groups) {
                                val rollCap = if (smartRollingEnabled && !group.isMovie) {
                                    rollingBuffers[SmartRollingPlanner.showKeyFor(group.anilistId, group.displayTitle)]?.targetBufferSize
                                } else null
                                DownloadFolderListRow(
                                    group = group,
                                    rollingTargetCap = rollCap,
                                    onOpenFolder = { onOpenFolder(group.key) },
                                    onRequestDeleteFolder = { pendingDeleteFolder = group }
                                )
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(LocalFloatingNavBottomPadding.current))
    }
}

@Composable
private fun DownloadsViewModeSwitcher(
    viewMode: DownloadsViewMode,
    onSelect: (DownloadsViewMode) -> Unit
) {
    val s = LocalStrings.current
    val glassOn = LocalLiquidGlassEnabled.current
    val motionEnabled = LocalLiquidGlassMotionEnabled.current
    val theme = LocalAppTheme.current
    val options = listOf(
        Triple(DownloadsViewMode.Grid, Icons.Rounded.GridView, s.viewGrid),
        Triple(DownloadsViewMode.Deck, Icons.Rounded.ViewCarousel, s.viewDeck),
        Triple(DownloadsViewMode.List, Icons.AutoMirrored.Rounded.ViewList, s.viewList)
    )
    val selectedIdx = options.indexOfFirst { it.first == viewMode }.coerceAtLeast(0)
    val pillShape = RoundedCornerShape(AniRadii.Tile)
    BoxWithConstraints(
        modifier = Modifier
            .width(126.dp)
            .liquidGlassSurface(
                tier = GlassTier.Card,
                shape = RoundedCornerShape(AniRadii.Pill),
                solidFill = AniColors.BgSurface,
                solidBorder = AniColors.BorderSubtle
            )
            .padding(3.dp)
    ) {
        val segW = maxWidth / options.size
        val indicatorX by animateDpAsState(
            targetValue = segW * selectedIdx,
            animationSpec = if (motionEnabled) {
                spring(dampingRatio = 0.68f, stiffness = Spring.StiffnessMediumLow)
            } else {
                tween(0)
            },
            label = "dl_view_mode_x"
        )
        Box(modifier = Modifier.fillMaxWidth().height(28.dp)) {
            Box(
                modifier = Modifier
                    .offset(x = indicatorX)
                    .width(segW)
                    .fillMaxHeight()
                    .clip(pillShape)
                    .background(
                        if (glassOn) {
                            Brush.verticalGradient(listOf(theme.accentHover, theme.primaryAccent))
                        } else {
                            Brush.verticalGradient(listOf(theme.primaryAccent, theme.primaryAccent))
                        },
                        pillShape
                    )
                    .border(
                        width = 0.9.dp,
                        color = Color.White.copy(alpha = if (glassOn) 0.48f else 0.2f),
                        shape = pillShape
                    )
            )
            Row(modifier = Modifier.fillMaxSize()) {
                for ((mode, icon, label) in options) {
                    val selected = viewMode == mode
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(pillShape)
                            .clickable(
                                interactionSource = remember(mode) { MutableInteractionSource() },
                                indication = null
                            ) { onSelect(mode) },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = label,
                            tint = if (selected) AniColors.OnAccent else AniColors.TextSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadFolderDeckCard(
    group: DownloadFolderGroup,
    rollingTargetCap: Int? = null,
    cardWidth: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
    overlayModifier: Modifier = Modifier,
    actionsEnabled: Boolean = true,
    onCardClick: () -> Unit,
    onRequestDeleteFolder: () -> Unit
) {
    val s = LocalStrings.current
    val deckInteraction = remember { MutableInteractionSource() }
    val countLabel = when {
        group.isMovie -> "1 ${s.movieSingular}"
        group.items.size == 1 -> "1 ${s.episodeSingular}"
        else -> "${group.items.size} ${s.episodes}"
    }
    Column(
        modifier = modifier
            .width(cardWidth)
            .liquidGlassSurface(
                tier = GlassTier.Card,
                shape = RoundedCornerShape(AniRadii.Card),
                solidFill = AniColors.BgSurface,
                solidBorder = AniColors.BorderSubtle
            )
            .then(overlayModifier)
            .tactileCardPress(deckInteraction)
            .clickable(
                interactionSource = deckInteraction,
                indication = LocalIndication.current,
                onClick = onCardClick
            )
            .padding(9.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            PosterCard(
                coverUrl = group.coverUrl,
                title = group.displayTitle,
                topBadge = group.seasonBadge,
                topBadgeColor = AniColors.Accent,
                topBadgeTextColor = AniColors.OnAccent,
                onClick = onCardClick
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(Color(0xCC2A0E14))
                    .border(1.dp, AniColors.ErrorText.copy(alpha = 0.55f), CircleShape)
                    .then(if (actionsEnabled) Modifier.clickable(onClick = onRequestDeleteFolder) else Modifier),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Rounded.Delete,
                    contentDescription = s.deleteFolder,
                    tint = AniColors.ErrorText,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
        Text(
            group.displayTitle,
            color = AniColors.TextPrimary,
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            StatusPill(group.seasonBadge, AniColors.AccentSubtle, AniColors.AccentHover)
            Text(
                "$countLabel · ${formatBytes(group.totalBytes)}",
                color = AniColors.TextSecondary,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (rollingTargetCap != null && rollingTargetCap > 0) {
            StatusPill(
                String.format(s.smartRollingBadgeFormat, rollingTargetCap),
                AniColors.AccentSubtle,
                AniColors.AccentHover
            )
        }
    }
}

@Composable
private fun DownloadFolderListRow(
    group: DownloadFolderGroup,
    rollingTargetCap: Int? = null,
    onOpenFolder: () -> Unit,
    onRequestDeleteFolder: () -> Unit
) {
    val s = LocalStrings.current
    val countLabel = when {
        group.isMovie -> "1 ${s.movieSingular}"
        group.items.size == 1 -> "1 ${s.episodeSingular}"
        else -> "${group.items.size} ${s.episodes}"
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .liquidGlassSurface(
                tier = GlassTier.Card,
                shape = RoundedCornerShape(AniRadii.Card),
                solidFill = AniColors.BgSurface,
                solidBorder = AniColors.BorderSubtle
            )
            .clickable(onClick = onOpenFolder)
            .padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PosterCard(
            coverUrl = group.coverUrl,
            title = group.displayTitle,
            compact = true,
            modifier = Modifier.width(52.dp),
            onClick = onOpenFolder
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                group.displayTitle,
                color = AniColors.TextPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                StatusPill(group.seasonBadge, AniColors.AccentSubtle, AniColors.AccentHover)
                Text(
                    countLabel,
                    color = AniColors.TextSecondary,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                formatBytes(group.totalBytes),
                color = AniColors.TextMuted,
                fontSize = 11.sp,
                maxLines = 1
            )
            if (rollingTargetCap != null && rollingTargetCap > 0) {
                StatusPill(
                    String.format(s.smartRollingBadgeFormat, rollingTargetCap),
                    AniColors.AccentSubtle,
                    AniColors.AccentHover
                )
            }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onRequestDeleteFolder, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Rounded.Delete, s.deleteFolder, tint = AniColors.ErrorText, modifier = Modifier.size(18.dp))
            }
            IconButton(onClick = onOpenFolder, modifier = Modifier.size(34.dp)) {
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, s.details, tint = AniColors.AccentHover, modifier = Modifier.size(22.dp))
            }
        }
    }
}

@Composable
private fun DownloadFolderCardCell(
    group: DownloadFolderGroup,
    rollingTargetCap: Int? = null,
    modifier: Modifier = Modifier,
    onOpenFolder: () -> Unit,
    onRequestDeleteFolder: () -> Unit
) {
    val s = LocalStrings.current
    val countLabel = when {
        group.isMovie -> "1 ${s.movieSingular}"
        group.items.size == 1 -> "1 ${s.episodeSingular}"
        else -> "${group.items.size} ${s.episodes}"
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // Clickable Search-style Season/Movie Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlassSurface(
                    tier = GlassTier.Card,
                    shape = RoundedCornerShape(AniRadii.Card),
                    solidFill = AniColors.BgSurface,
                    solidBorder = AniColors.BorderSubtle
                )
                .clickable(onClick = onOpenFolder)
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            PosterCard(
                coverUrl = group.coverUrl,
                title = group.displayTitle,
                topBadge = group.seasonBadge,
                topBadgeColor = AniColors.Accent,
                topBadgeTextColor = AniColors.OnAccent,
                onClick = onOpenFolder
            )
            Text(
                group.displayTitle,
                color = AniColors.TextPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                minLines = 2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                StatusPill(group.seasonBadge, AniColors.AccentSubtle, AniColors.AccentHover)
                Text(
                    countLabel,
                    color = AniColors.TextSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                formatBytes(group.totalBytes),
                color = AniColors.TextMuted,
                fontSize = 11.sp,
                maxLines = 1
            )
            if (rollingTargetCap != null && rollingTargetCap > 0) {
                StatusPill(
                    String.format(s.smartRollingBadgeFormat, rollingTargetCap),
                    AniColors.AccentSubtle,
                    AniColors.AccentHover
                )
            }
        }

        // Delete Folder Button strictly OUTSIDE the card
        OutlinedButton(
            shape = AniButtonShape,
            onClick = onRequestDeleteFolder,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
        ) {
            Icon(Icons.Default.Delete, null, tint = AniColors.ErrorText, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(5.dp))
            Text(s.deleteFolder, color = AniColors.ErrorText, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun FolderEpisodeRow(
    item: SavedDownload,
    selectMode: Boolean,
    selected: Boolean,
    onToggleSelect: () -> Unit,
    onPlay: () -> Unit,
    onDelete: () -> Unit,
    onTogglePinned: () -> Unit = {}
) {
    val s = LocalStrings.current
    var confirmDel by remember(item.videoPath) { mutableStateOf(false) }

    val epLabel = when {
        item.anilistId.startsWith("mv_") || item.seasonName.equals("Movies", ignoreCase = true) ||
            File(item.videoPath).nameWithoutExtension.equals("Movie", ignoreCase = true) -> s.fullMovie
        item.anilistId.startsWith("tv_") -> item.episode
        else -> "${s.episodeShort} ${item.episode}"
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .liquidGlassSurface(
                tier = GlassTier.Card,
                shape = RoundedCornerShape(AniRadii.Card),
                accentBorder = if (selectMode && selected) AniColors.Accent else null,
                solidFill = AniColors.BgSurface,
                solidBorder = if (selectMode && selected) AniColors.Accent else AniColors.BorderSubtle
            )
            .clickable { if (selectMode) onToggleSelect() else onPlay() }
            .padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (selectMode) {
            Checkbox(
                checked = selected,
                onCheckedChange = { onToggleSelect() },
                colors = CheckboxDefaults.colors(
                    checkedColor = AniColors.Accent,
                    checkmarkColor = AniColors.OnAccent,
                    uncheckedColor = AniColors.TextSecondary
                )
            )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(epLabel, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StatusPill(s.offlineReady, AniColors.BadgeArabic)
                if ((!item.subtitlePath.isNullOrBlank() && File(item.subtitlePath).exists()) || item.hasEmbeddedSubtitle) {
                    StatusPill("AR Sub", AniColors.BadgeBlue)
                }
                if (item.pinned) {
                    StatusPill(s.pinnedKeepLabel, AniColors.Accent)
                } else if (item.progressPercent > 0.90f) {
                    StatusPill("${(item.progressPercent * 100f).toInt()}%", AniColors.BadgeWarn)
                }
            }
            Text(
                "${formatBytes(item.fileSizeBytes)} · ${File(item.videoPath).name}",
                color = AniColors.TextMuted,
                fontSize = 10.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (!selectMode) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onTogglePinned, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.PushPin,
                        contentDescription = s.pinDownloadAction,
                        tint = if (item.pinned) AniColors.AccentHover else AniColors.TextMuted,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Button(
                    shape = AniButtonShape,
                    onClick = onPlay,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AniColors.Accent,
                        contentColor = AniColors.OnAccent
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                    modifier = Modifier.height(34.dp)
                ) { Text(s.play, fontSize = 12.sp) }
                if (confirmDel) {
                    Button(
                        shape = AniButtonShape,
                        onClick = { confirmDel = false; onDelete() },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AniColors.DestructiveFill,
                            contentColor = Color.White
                        ),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        modifier = Modifier.height(34.dp)
                    ) { Text(s.confirmDelete, fontSize = 11.sp) }
                } else {
                    IconButton(onClick = { confirmDel = true }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.Delete, s.delete, tint = AniColors.ErrorText, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun ActiveDownloadCard(
    job: DownloadJob,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit
) {
    val s = LocalStrings.current
    val (statusLabel, statusColor) = when (job.status) {
        DownloadStatus.Queued -> s.queued to AniColors.TextSecondary
        DownloadStatus.Downloading -> s.downloading to AniColors.Accent
        DownloadStatus.Muxing -> s.merging to AniColors.BadgeBlue
        DownloadStatus.Paused -> s.paused to AniColors.BadgeWarn
        DownloadStatus.Failed -> s.failed to AniColors.ErrorText
        DownloadStatus.Completed -> s.offlineReady to AniColors.BadgeArabic
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .liquidGlassSurface(
                tier = GlassTier.Card,
                shape = RoundedCornerShape(AniRadii.Card),
                accentBorder = when (job.status) {
                    DownloadStatus.Downloading -> AniColors.Accent
                    DownloadStatus.Muxing -> AniColors.BadgeBlue
                    DownloadStatus.Failed -> AniColors.BadgeWarn
                    else -> null
                },
                solidFill = AniColors.BgSurface,
                solidBorder = when (job.status) {
                    DownloadStatus.Downloading -> AniColors.Accent
                    DownloadStatus.Muxing -> AniColors.BadgeBlue
                    DownloadStatus.Failed -> AniColors.BadgeWarn
                    else -> AniColors.BorderSubtle
                }
            )
            .then(
                if (job.status == DownloadStatus.Failed) {
                    Modifier.clickable(onClick = onResume)
                } else {
                    Modifier
                }
            )
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                val jobLabel = when {
                    job.anilistId.startsWith("mv_") || job.format.equals("MOVIE", ignoreCase = true) -> "${job.title} — ${s.fullMovie}"
                    job.anilistId.startsWith("tv_") -> "${job.title} — ${job.episode}"
                    else -> "${job.title} — ${s.episodeShort} ${job.episode}"
                }
                Text(jobLabel, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
                    StatusPill(statusLabel, statusColor)
                    StatusPill(job.quality, AniColors.BgElevated, AniColors.TextPrimary)
                    if (job.totalBytes > 0L) {
                        val pct = (job.progressFraction * 100f).toInt()
                        StatusPill("$pct%", AniColors.Accent)
                    }
                }
            }
            Row {
                when (job.status) {
                    DownloadStatus.Downloading, DownloadStatus.Queued -> {
                        IconButton(onClick = onPause) { Icon(Icons.Default.Pause, s.pause, tint = AniColors.BadgeWarn) }
                    }
                    DownloadStatus.Paused -> {
                        IconButton(onClick = onResume) { Icon(Icons.Default.PlayArrow, s.resume, tint = AniColors.BadgeArabic) }
                    }
                    DownloadStatus.Failed -> {
                        IconButton(onClick = onResume) { Icon(Icons.Default.Refresh, s.retry, tint = AniColors.AccentHover) }
                    }
                    else -> {}
                }
                IconButton(onClick = onCancel) { Icon(Icons.Default.Close, s.cancel, tint = AniColors.ErrorText) }
            }
        }

        if (job.status == DownloadStatus.Muxing) {
            LinearProgressIndicator(
                color = AniColors.BadgeBlue,
                trackColor = AniColors.TrackBg,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
            )
        } else if (job.totalBytes > 0L) {
            LiquidGlassProgressBar(
                progress = job.progressFraction,
                color = if (job.status == DownloadStatus.Paused || job.status == DownloadStatus.Failed) AniColors.BadgeWarn else AniColors.Accent,
                isAnimating = job.status == DownloadStatus.Downloading,
                height = 6.dp
            )
        } else if (job.status == DownloadStatus.Downloading) {
            LinearProgressIndicator(
                color = AniColors.Accent,
                trackColor = AniColors.TrackBg,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
            )
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            val bytesText = if (job.totalBytes > 0L) {
                "${formatBytes(job.downloadedBytes)} / ${formatBytes(job.totalBytes)}"
            } else {
                formatBytes(job.downloadedBytes)
            }
            val sizeText = if (job.totalSegments > 0) {
                "$bytesText · ${job.completedSegments}/${job.totalSegments}"
            } else {
                bytesText
            }
            Text(sizeText, color = AniColors.TextSecondary, fontSize = 11.5.sp)
            if (job.speedBytesPerSec > 100.0 && job.status == DownloadStatus.Downloading) {
                Text("${"%.1f".format(job.speedBytesPerSec / (1024.0 * 1024.0))} MB/s", color = AniColors.BadgeArabic, fontWeight = FontWeight.Bold, fontSize = 11.5.sp)
            }
        }
        if (!job.error.isNullOrBlank()) {
            Text(job.error, color = AniColors.ErrorText, fontSize = 11.5.sp)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DownloadQualityModal(
    state: DownloadQualityModalState,
    onSelectCandidate: (Int) -> Unit,
    onSelectQualityPref: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    val s = LocalStrings.current
    val isBatch = state.episodes.size > 1
    val isMovieModal = state.anime.isMovieDisplay(state.episodes.size.takeIf { it > 0 })

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = if (LocalLiquidGlassEnabled.current) Color(0xF0111624) else AniColors.BgSurface,
        title = {
            Column {
                Text(s.selectQualityTitle, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                val modalSub = when {
                    isMovieModal -> "${state.anime.title} · ${s.fullMovie}"
                    isBatch -> "${state.anime.title} · ${state.episodes.size} ${s.episodes}"
                    state.anime.isSeries() -> "${state.anime.title} · ${state.episodes.first()}"
                    else -> "${state.anime.title} · ${s.episodeShort} ${state.episodes.first()}"
                }
                Text(
                    modalSub,
                    color = AniColors.TextSecondary,
                    fontSize = 12.sp
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (state.probing) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(color = AniColors.Accent, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                        Text(s.probingStreams, color = AniColors.TextSecondary, fontSize = 12.5.sp)
                    }
                } else if (!state.error.isNullOrBlank()) {
                    Text(state.error, color = AniColors.ErrorText, fontSize = 13.sp)
                } else if (!isBatch) {
                    state.candidates.forEachIndexed { idx, cand ->
                        val selected = idx == state.selectedCandidateIndex
                        val est = state.estimatedSizes[idx]
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (selected) AniColors.AccentSubtle else AniColors.BgElevated)
                                .border(1.dp, if (selected) AniColors.Accent else AniColors.BorderSubtle, RoundedCornerShape(8.dp))
                                .clickable { onSelectCandidate(idx) }
                                .padding(10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${cand.quality} · ${cand.server}", color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 3.dp)) {
                                    val (st, sc) = when (cand.subtitle) {
                                        is RawSubtitleRef.NativeArabic -> "AR Native" to AniColors.BadgeArabic
                                        is RawSubtitleRef.AutoTranslateEnglish -> "EN → AR" to AniColors.BadgeWarn
                                        RawSubtitleRef.None -> "External/None" to AniColors.TextMuted
                                    }
                                    StatusPill(st, sc)
                                    StatusPill(if (cand.isHls) "HLS" else "MP4", AniColors.TextSecondary)
                                }
                            }
                            Text(
                                if (est != null && est > 0L) "~${formatBytes(est)}" else "...",
                                color = AniColors.BadgeArabic,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                        }
                    }
                } else {
                    val quals = listOf("best", "1080p", "720p", "480p", "360p", "worst")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (q in quals) {
                            val active = state.selectedQualityPref.equals(q, ignoreCase = true)
                            val matchedIdx = MiruroClient.selectQualityIndex(state.candidates, q)
                            val est = state.estimatedSizes[matchedIdx]
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (active) AniColors.Accent else AniColors.BgElevated)
                                    .border(1.dp, if (active) AniColors.AccentHover else AniColors.BorderSubtle, RoundedCornerShape(8.dp))
                                    .clickable { onSelectQualityPref(q) }
                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    if (est != null && est > 0L) "$q (~${formatBytes(est)})" else q,
                                    color = if (active) AniColors.OnAccent else Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.5.sp
                                )
                            }
                        }
                    }
                    val selIdx = MiruroClient.selectQualityIndex(state.candidates, state.selectedQualityPref)
                    val perEp = state.estimatedSizes[selIdx] ?: 0L
                    if (perEp > 0L) {
                        val sizeText = if (isMovieModal || !isBatch) {
                            "${s.estimatedSize}: ~${formatBytes(perEp)}"
                        } else {
                            "${s.estimatedSize}: ~${formatBytes(perEp)} ${s.perEpisode} · ~${formatBytes(perEp * state.episodes.size)} ${s.totalBatch}"
                        }
                        Text(
                            sizeText,
                            color = AniColors.BadgeArabic,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.5.sp,
                            modifier = Modifier.padding(top = 6.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                shape = AniButtonShape,
                onClick = onConfirm,
                enabled = !state.probing && state.error == null && state.candidates.isNotEmpty(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = AniColors.Accent,
                    contentColor = AniColors.OnAccent
                )
            ) {
                Text(if (isMovieModal) s.startDownload else "${s.startDownload} (${state.episodes.size})")
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss, shape = AniButtonShape) { Text(s.cancel, color = AniColors.TextPrimary) }
        }
    )
}
