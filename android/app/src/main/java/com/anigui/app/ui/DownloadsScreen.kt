package com.anigui.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.anigui.app.data.DownloadJob
import com.anigui.app.data.DownloadStatus
import com.anigui.app.data.MiruroClient
import com.anigui.app.data.RawSubtitleRef
import com.anigui.app.data.SavedDownload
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
            .background(AniColors.BgSurface, RoundedCornerShape(12.dp))
            .border(1.dp, if (hasStorageAccess) AniColors.BorderSubtle else AniColors.BadgeWarn, RoundedCornerShape(12.dp))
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
            OutlinedButton(onClick = onBrowseDownloadFolder, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                Text(s.browseFolder, color = AniColors.TextPrimary, fontSize = 12.sp)
            }
            Button(
                onClick = { onSaveDownloadDir(draftPath) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = AniColors.Accent,
                    contentColor = AniColors.OnAccent
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(s.saveFolder, fontSize = 12.sp)
            }
            OutlinedButton(onClick = onResetDownloadFolder, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                Text(s.resetDefaultFolder, color = AniColors.TextSecondary, fontSize = 12.sp)
            }
        }
        if (!hasStorageAccess) {
            Text(s.storagePermissionNeeded, color = AniColors.BadgeWarn, fontSize = 12.sp)
            Button(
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DownloadsScreen(
    activeJobs: List<DownloadJob>,
    savedDownloads: List<SavedDownload>,
    onScanFolder: () -> Unit,
    onDismissFailed: () -> Unit,
    onPause: (Long) -> Unit,
    onResume: (DownloadJob) -> Unit,
    onCancel: (Long) -> Unit,
    onPlayOffline: (SavedDownload) -> Unit,
    onOpenDetails: (SavedDownload) -> Unit,
    onDeleteSaved: (SavedDownload) -> Unit,
    onDeleteSavedBatch: (List<SavedDownload>) -> Unit
) {
    val s = LocalStrings.current
    var selectMode by remember { mutableStateOf(false) }
    var selectedPaths by remember { mutableStateOf(emptySet<String>()) }
    var confirmBulkDelete by remember { mutableStateOf(false) }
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
    val validSavedPaths = remember(visibleSaved) { visibleSaved.mapTo(HashSet()) { it.videoPath } }
    val activeSelection = selectedPaths.filterTo(HashSet()) { it in validSavedPaths }
    val hasFailed = activeJobs.any { it.status == DownloadStatus.Failed }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AniColors.BgCanvas)
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Header (no download path or folder editor shown here)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(s.downloads, color = AniColors.TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp)
            OutlinedButton(onClick = onScanFolder, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                Icon(Icons.Default.Refresh, null, tint = AniColors.TextPrimary, modifier = Modifier.size(16.dp))
                Text(" ${s.scanFolder}", color = AniColors.TextPrimary, fontSize = 12.sp)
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
                    OutlinedButton(onClick = onDismissFailed, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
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

        // Saved on Device Section
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(s.savedOnDevice, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                StatusPill("${visibleSaved.size}", AniColors.BadgeArabic)
            }
            if (visibleSaved.isNotEmpty()) {
                OutlinedButton(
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
        }

        if (selectMode && visibleSaved.isNotEmpty()) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        selectedPaths = validSavedPaths.toSet()
                        confirmBulkDelete = false
                    },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(s.selectAll, color = AniColors.TextPrimary, fontSize = 12.sp)
                }
                if (activeSelection.isNotEmpty()) {
                    OutlinedButton(
                        onClick = {
                            selectedPaths = emptySet()
                            confirmBulkDelete = false
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(s.clearSelection, color = AniColors.TextSecondary, fontSize = 12.sp)
                    }
                    Button(
                        onClick = {
                            if (!confirmBulkDelete) {
                                confirmBulkDelete = true
                            } else {
                                val targets = visibleSaved.filter { it.videoPath in activeSelection }
                                onDeleteSavedBatch(targets)
                                selectedPaths = emptySet()
                                confirmBulkDelete = false
                                selectMode = false
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (confirmBulkDelete) AniColors.ErrorText else AniColors.DestructiveFill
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

        if (visibleSaved.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(AniColors.BgSurface, RoundedCornerShape(10.dp))
                    .border(1.dp, AniColors.BorderSubtle, RoundedCornerShape(10.dp))
                    .padding(18.dp)
            ) {
                Text(s.noSavedDownloads, color = AniColors.TextSecondary, fontSize = 13.sp)
            }
        } else {
            for (item in visibleSaved) {
                val isSelected = item.videoPath in activeSelection
                SavedDownloadCard(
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
                    onDetails = { onOpenDetails(item) },
                    onDelete = { onDeleteSaved(item) }
                )
            }
        }
        Spacer(Modifier.height(LocalFloatingNavBottomPadding.current))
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
        DownloadStatus.Failed -> s.failed to AniColors.DestructiveFill
        DownloadStatus.Completed -> s.offlineReady to AniColors.BadgeArabic
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(AniColors.BgSurface, RoundedCornerShape(10.dp))
            .border(
                1.dp,
                when (job.status) {
                    DownloadStatus.Downloading -> AniColors.Accent
                    DownloadStatus.Muxing -> AniColors.BadgeBlue
                    else -> AniColors.BorderSubtle
                },
                RoundedCornerShape(10.dp)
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
            LinearProgressIndicator(
                progress = { job.progressFraction },
                color = if (job.status == DownloadStatus.Paused) AniColors.BadgeWarn else AniColors.Accent,
                trackColor = AniColors.TrackBg,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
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
            val sizeText = if (job.totalBytes > 0L) {
                "${formatBytes(job.downloadedBytes)} / ${formatBytes(job.totalBytes)}"
            } else {
                formatBytes(job.downloadedBytes)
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

@Composable
private fun SavedDownloadCard(
    item: SavedDownload,
    selectMode: Boolean,
    selected: Boolean,
    onToggleSelect: () -> Unit,
    onPlay: () -> Unit,
    onDetails: () -> Unit,
    onDelete: () -> Unit
) {
    val s = LocalStrings.current
    var confirmDel by remember(item.videoPath) { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(AniColors.BgSurface, RoundedCornerShape(10.dp))
            .border(
                width = if (selectMode && selected) 1.5.dp else 1.dp,
                color = if (selectMode && selected) AniColors.Accent else AniColors.BorderSubtle,
                shape = RoundedCornerShape(10.dp)
            )
            .let { if (selectMode) it.clickable(onClick = onToggleSelect) else it }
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
                    uncheckedColor = AniColors.TextSecondary
                )
            )
        }
        PosterCard(
            coverUrl = item.coverUrl,
            title = item.title,
            modifier = Modifier.width(62.dp),
            onClick = if (selectMode) onToggleSelect else onPlay
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(item.title, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val savedEpMeta = when {
                item.anilistId.startsWith("mv_") || item.seasonName.equals("Movies", ignoreCase = true) ->
                    "${item.seasonName} · ${s.fullMovie}"
                item.anilistId.startsWith("tv_") -> "${item.seasonName} · ${item.episode}"
                else -> "${item.seasonName} · ${s.episodeShort} ${item.episode}"
            }
            Text(savedEpMeta, color = AniColors.TextSecondary, fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StatusPill(s.offlineReady, AniColors.BadgeArabic)
                if ((!item.subtitlePath.isNullOrBlank() && File(item.subtitlePath).exists()) || item.hasEmbeddedSubtitle) {
                    StatusPill("AR Sub", AniColors.BadgeBlue)
                }
            }
            Text("${formatBytes(item.fileSizeBytes)} · ${File(item.videoPath).name}", color = AniColors.TextMuted, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!selectMode) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
                    Button(
                        onClick = onPlay,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AniColors.Accent,
                            contentColor = AniColors.OnAccent
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                        modifier = Modifier.height(32.dp)
                    ) { Text(s.play, fontSize = 12.sp) }
                    OutlinedButton(
                        onClick = onDetails,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                        modifier = Modifier.height(32.dp)
                    ) { Text(s.details, color = AniColors.TextPrimary, fontSize = 12.sp) }
                    if (confirmDel) {
                        Button(
                            onClick = { confirmDel = false; onDelete() },
                            colors = ButtonDefaults.buttonColors(containerColor = AniColors.DestructiveFill),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.height(32.dp)
                        ) { Text(s.confirmDelete, fontSize = 11.sp) }
                    } else {
                        IconButton(onClick = { confirmDel = true }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Default.Delete, s.delete, tint = AniColors.ErrorText, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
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
        containerColor = AniColors.BgSurface,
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
                                    StatusPill(if (cand.isHls) "HLS" else "MP4", AniColors.BgCanvas, AniColors.TextSecondary)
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
            OutlinedButton(onClick = onDismiss) { Text(s.cancel, color = AniColors.TextPrimary) }
        }
    )
}
