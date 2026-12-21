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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.anigui.app.data.TimestampBookmark
import com.anigui.app.data.nowUnix
import java.io.File

internal fun formatBookmarkTimestamp(totalSecs: Long): String {
    val safe = totalSecs.coerceAtLeast(0L)
    val h = safe / 3600L
    val m = (safe % 3600L) / 60L
    val s = safe % 60L
    return if (h > 0L) "%d:%02d:%02d".format(java.util.Locale.US, h, m, s)
    else "%02d:%02d".format(java.util.Locale.US, m, s)
}

internal fun formatRelativeBookmarkTime(createdAtUnix: Long, now: Long, s: AppStrings): String {
    if (createdAtUnix <= 0L) return s.justNow
    val diff = (now - createdAtUnix).coerceAtLeast(0L)
    return when {
        diff < 60L -> s.justNow
        diff < 3600L -> s.minutesAgo.format((diff / 60L).coerceAtLeast(1L))
        diff < 86_400L -> s.hoursAgo.format((diff / 3600L).coerceAtLeast(1L))
        else -> s.daysAgo.format((diff / 86_400L).coerceAtLeast(1L))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BookmarksShowcaseSection(
    bookmarks: List<TimestampBookmark>,
    thumbVersion: Long,
    onPlayBookmark: (TimestampBookmark) -> Unit,
    onUpdateNote: (id: String, newNote: String) -> Unit,
    onDeleteBookmark: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val s = LocalStrings.current
    var showAll by remember { mutableStateOf(false) }
    var selectedMediaFilter by remember { mutableStateOf<String?>(null) }
    var editingBookmark by remember { mutableStateOf<TimestampBookmark?>(null) }
    var editingNoteDraft by remember { mutableStateOf("") }

    val uniqueTitles = remember(bookmarks) {
        bookmarks.map { it.mediaId to it.title }
            .distinctBy { it.first }
    }
    val effectiveFilter = selectedMediaFilter?.takeIf { fid -> uniqueTitles.any { it.first == fid } }
    val filtered = remember(bookmarks, effectiveFilter) {
        if (effectiveFilter == null) bookmarks else bookmarks.filter { it.mediaId == effectiveFilter }
    }
    val now = remember(bookmarks) { nowUnix() }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .liquidGlassSurface(
                tier = GlassTier.Card,
                shape = RoundedCornerShape(AniRadii.Card),
                solidFill = AniColors.BgSurface,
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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(AniColors.AccentSubtle),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Rounded.Bookmark,
                        contentDescription = null,
                        tint = AniColors.AccentHover,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Text(
                    text = s.savedMoments,
                    color = AniColors.TextPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.5.sp
                )
                if (bookmarks.isNotEmpty()) {
                    StatusPill("${bookmarks.size}", AniColors.Accent)
                }
            }
            if (filtered.size > 3) {
                TextButton(
                    onClick = { showAll = !showAll },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = if (showAll) s.showLess else s.viewAll,
                        color = AniColors.AccentHover,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }
            }
        }

        if (bookmarks.isEmpty()) {
            Text(
                text = s.savedMomentsEmpty,
                color = AniColors.TextSecondary,
                fontSize = 12.5.sp,
                lineHeight = 18.sp
            )
        } else {
            if (uniqueTitles.size > 1) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    BookmarkFilterChip(
                        label = s.allTitles,
                        selected = effectiveFilter == null,
                        onClick = { selectedMediaFilter = null }
                    )
                    uniqueTitles.forEach { (mid, mTitle) ->
                        BookmarkFilterChip(
                            label = mTitle,
                            selected = effectiveFilter == mid,
                            onClick = { selectedMediaFilter = if (effectiveFilter == mid) null else mid }
                        )
                    }
                }
            }

            if (showAll) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    filtered.forEach { bm ->
                        MomentBookmarkCard(
                            bookmark = bm,
                            thumbVersion = thumbVersion,
                            nowUnix = now,
                            onPlay = { onPlayBookmark(bm) },
                            onEdit = {
                                editingBookmark = bm
                                editingNoteDraft = bm.note
                            },
                            onDelete = { onDeleteBookmark(bm.id) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            } else {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(filtered.take(8), key = { it.id }) { bm ->
                        MomentBookmarkCard(
                            bookmark = bm,
                            thumbVersion = thumbVersion,
                            nowUnix = now,
                            onPlay = { onPlayBookmark(bm) },
                            onEdit = {
                                editingBookmark = bm
                                editingNoteDraft = bm.note
                            },
                            onDelete = { onDeleteBookmark(bm.id) },
                            modifier = Modifier.width(228.dp)
                        )
                    }
                }
            }
        }
    }

    editingBookmark?.let { target ->
        LiquidGlassModal(
            onDismissRequest = { editingBookmark = null },
            maxWidth = 400.dp
        ) {
            Text(s.editNote, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text(
                "${target.title} · ${target.episodeLabel.ifBlank { target.episodeNumber }} · ${formatBookmarkTimestamp(target.timestampSec)}",
                color = AniColors.AccentHover,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            OutlinedTextField(
                value = editingNoteDraft,
                onValueChange = { editingNoteDraft = it },
                placeholder = { Text(s.momentNoteHint, fontSize = 12.5.sp) },
                maxLines = 3,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = AniColors.Accent,
                    unfocusedBorderColor = AniColors.BorderSubtle,
                    focusedTextColor = AniColors.TextPrimary,
                    unfocusedTextColor = AniColors.TextPrimary
                ),
                modifier = Modifier.fillMaxWidth()
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                LiquidGlassButton(
                    text = s.cancelLabel,
                    primary = false,
                    onClick = { editingBookmark = null },
                    modifier = Modifier.weight(1f)
                )
                LiquidGlassButton(
                    text = s.saveLabel,
                    primary = true,
                    onClick = {
                        onUpdateNote(target.id, editingNoteDraft)
                        editingBookmark = null
                    },
                    modifier = Modifier.weight(1.2f)
                )
            }
        }
    }
}

@Composable
private fun BookmarkFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    LiquidGlassPill(
        text = label,
        selected = selected,
        onClick = onClick
    )
}

@Composable
private fun MomentBookmarkCard(
    bookmark: TimestampBookmark,
    thumbVersion: Long,
    nowUnix: Long,
    onPlay: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val s = LocalStrings.current
    val ctx = LocalContext.current
    val localThumb = remember(bookmark.id, thumbVersion) {
        val safe = bookmark.id.replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "bm" }
        File(File(ctx.cacheDir, "bookmark_thumbs"), "$safe.jpg").takeIf { it.isFile && it.length() > 0L }
    }
    val imageModel: Any? = localThumb ?: bookmark.posterUrl

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(AniRadii.Tile))
            .background(AniColors.BgElevated)
            .border(1.dp, AniColors.BorderSubtle, RoundedCornerShape(AniRadii.Tile))
            .clickable(onClick = onPlay)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .background(Color(0xFF0B0F17))
        ) {
            if (imageModel != null) {
                AsyncImage(
                    model = ImageRequest.Builder(ctx).data(imageModel).crossfade(true).build(),
                    contentDescription = bookmark.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Black.copy(alpha = 0.12f),
                                Color.Black.copy(alpha = 0.72f)
                            )
                        )
                    )
            )
            // Accent timestamp pill in corner
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(7.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(AniColors.Accent)
                    .padding(horizontal = 7.dp, vertical = 2.dp)
            ) {
                Text(
                    text = formatBookmarkTimestamp(bookmark.timestampSec),
                    color = AniColors.OnAccent,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 11.sp
                )
            }
            // Play icon center badge
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.56f))
                    .border(1.dp, Color.White.copy(alpha = 0.4f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(20.dp)
                )
            }
            // Episode badge bottom start
            val epText = bookmark.episodeLabel.ifBlank { bookmark.episodeNumber }
            if (epText.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(7.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(Color.Black.copy(alpha = 0.65f))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = epText,
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 10.5.sp,
                        maxLines = 1
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = bookmark.title,
                color = AniColors.TextPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (bookmark.note.isNotBlank()) {
                Text(
                    text = "“${bookmark.note}”",
                    color = AniColors.AccentHover,
                    fontStyle = FontStyle.Italic,
                    fontSize = 11.5.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = formatRelativeBookmarkTime(bookmark.createdAt, nowUnix, s),
                    color = AniColors.TextMuted,
                    fontSize = 10.5.sp
                )
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    IconButton(onClick = onEdit, modifier = Modifier.size(28.dp)) {
                        Icon(
                            Icons.Rounded.Edit,
                            contentDescription = s.editNote,
                            tint = AniColors.TextSecondary,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(28.dp)) {
                        Icon(
                            Icons.Rounded.DeleteOutline,
                            contentDescription = null,
                            tint = AniColors.ErrorText,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}
