package com.anigui.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoGraph
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.anigui.app.data.AnimeSearchResult
import com.anigui.app.data.WatchStats
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun WatchStatsCard(
    stats: WatchStats,
    onOpenDetails: (AnimeSearchResult) -> Unit,
    modifier: Modifier = Modifier
) {
    val s = LocalStrings.current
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
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header + Viewer Badge
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    Icons.Rounded.AutoGraph,
                    contentDescription = null,
                    tint = AniColors.AccentHover,
                    modifier = Modifier.size(19.dp)
                )
                Text(
                    text = s.statsTitle,
                    color = AniColors.TextPrimary,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (!stats.isEmpty) {
                StatusPill(
                    text = if (s.isArabic) stats.badge.labelAr else stats.badge.labelEn,
                    color = AniColors.Accent,
                    textColor = AniColors.OnAccent,
                    solid = true
                )
            }
        }

        if (stats.isEmpty) {
            Text(
                text = s.statsNoData,
                color = AniColors.TextSecondary,
                fontSize = 12.5.sp
            )
            return@Column
        }

        // Core KPIs: Total Hours, Total Episodes, Completion Rate
        val hoursLabel = if (stats.totalHours >= 10.0) {
            "${stats.totalHours.roundToInt()}"
        } else {
            String.format(Locale.US, "%.1f", stats.totalHours)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            StatsKpiTile(
                icon = Icons.Rounded.Schedule,
                value = "$hoursLabel ${s.statsHoursUnit}",
                label = s.statsTotalHours,
                accentTint = AniColors.AccentHover,
                modifier = Modifier.weight(1f)
            )
            StatsKpiTile(
                icon = Icons.Rounded.PlayCircleOutline,
                value = "${stats.totalEpisodesWatched}",
                label = s.statsTotalEpisodes,
                accentTint = AniColors.BadgeArabic,
                modifier = Modifier.weight(1f)
            )
            StatsKpiTile(
                icon = Icons.Rounded.CheckCircle,
                value = "${stats.completionRatePercent}%",
                label = s.statsCompletionRate,
                accentTint = AniColors.NetflixGreen,
                modifier = Modifier.weight(1f)
            )
        }

        // Media Breakdown: Anime / Series / Movies
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = s.statsMediaBreakdown,
                color = AniColors.TextSecondary,
                fontWeight = FontWeight.Bold,
                fontSize = 11.5.sp
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MediaBreakdownChip(
                    icon = Icons.Rounded.LiveTv,
                    label = s.mediaAnime,
                    count = stats.animeCount,
                    modifier = Modifier.weight(1f)
                )
                MediaBreakdownChip(
                    icon = Icons.Rounded.Tv,
                    label = s.mediaSeries,
                    count = stats.seriesCount,
                    modifier = Modifier.weight(1f)
                )
                MediaBreakdownChip(
                    icon = Icons.Rounded.Movie,
                    label = s.mediaMovies,
                    count = stats.moviesCount,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Top 3 Genres
        if (stats.topGenres.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text(
                    text = s.statsTopGenres,
                    color = AniColors.TextSecondary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.5.sp
                )
                stats.topGenres.forEachIndexed { idx, genre ->
                    val genreLabel = if (s.isArabic) genre.labelAr else genre.labelEn
                    val barColor = when (idx) {
                        0 -> AniColors.Accent
                        1 -> AniColors.AccentHover
                        else -> AniColors.BadgeArabic
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${idx + 1}. $genreLabel",
                                color = AniColors.TextPrimary,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "${genre.count} (${genre.percent}%)",
                                color = AniColors.TextSecondary,
                                fontWeight = FontWeight.Medium,
                                fontSize = 11.sp
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(AniRadii.Pill))
                                .background(AniColors.TrackBg)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth((genre.percent / 100f).coerceIn(0.08f, 1f))
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(AniRadii.Pill))
                                    .background(barColor)
                            )
                        }
                    }
                }
            }
        }

        // Currently Watching 3-Poster Preview
        if (stats.currentlyWatching.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text(
                    text = s.statsCurrentlyWatching,
                    color = AniColors.TextSecondary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.5.sp
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val ctx = LocalContext.current
                    for (item in stats.currentlyWatching.take(3)) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .aspectRatio(2f / 3f)
                                .clip(RoundedCornerShape(AniRadii.Tile))
                                .background(AniColors.BgElevated)
                                .border(1.dp, AniColors.BorderSubtle, RoundedCornerShape(AniRadii.Tile))
                                .clickable { onOpenDetails(item) }
                        ) {
                            val url = item.thumbnailUrl()
                            if (!url.isNullOrBlank()) {
                                AsyncImage(
                                    model = ImageRequest.Builder(ctx)
                                        .data(url)
                                        .size(260, 390)
                                        .memoryCachePolicy(CachePolicy.ENABLED)
                                        .diskCachePolicy(CachePolicy.ENABLED)
                                        .crossfade(120)
                                        .build(),
                                    contentDescription = item.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(
                                        Brush.verticalGradient(
                                            listOf(Color.Transparent, Color(0xD8080A10))
                                        )
                                    )
                            )
                            Text(
                                text = item.title,
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 10.5.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(6.dp)
                            )
                        }
                    }
                    repeat((3 - stats.currentlyWatching.size).coerceAtLeast(0)) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun StatsKpiTile(
    icon: ImageVector,
    value: String,
    label: String,
    accentTint: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .liquidGlassSurface(
                tier = GlassTier.Elevated,
                shape = RoundedCornerShape(AniRadii.Tile),
                solidFill = AniColors.BgElevated,
                solidBorder = AniColors.BorderSubtle
            )
            .padding(horizontal = 9.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Icon(icon, contentDescription = null, tint = accentTint, modifier = Modifier.size(16.dp))
        Text(
            text = value,
            color = AniColors.TextPrimary,
            fontWeight = FontWeight.ExtraBold,
            fontSize = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = label,
            color = AniColors.TextSecondary,
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun MediaBreakdownChip(
    icon: ImageVector,
    label: String,
    count: Int,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .liquidGlassSurface(
                tier = GlassTier.Chip,
                shape = RoundedCornerShape(AniRadii.Tile),
                solidFill = AniColors.BgElevated,
                solidBorder = AniColors.BorderSubtle
            )
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(icon, contentDescription = null, tint = AniColors.AccentHover, modifier = Modifier.size(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "$count",
                color = AniColors.TextPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                maxLines = 1
            )
            Text(
                text = label,
                color = AniColors.TextSecondary,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
