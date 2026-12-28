package com.anigui.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.anigui.app.data.AppTheme
import com.anigui.app.data.LibraryState
import com.anigui.app.data.MonthlyRecapCalculator
import com.anigui.app.data.MonthlyRecapStats
import com.anigui.app.data.RecapMonthKey
import com.anigui.app.data.WatchHistoryEntry
import com.anigui.app.player.saveBitmapToPicturesEma
import com.anigui.app.player.shareImageUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun MonthlyRecapSection(
    library: LibraryState,
    history: List<WatchHistoryEntry>,
    profileName: String,
    onShowToast: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val s = LocalStrings.current
    val months = remember(history) { MonthlyRecapCalculator.availableMonths(history) }
    val currentKey = months.first()
    val currentStats = remember(library, history, currentKey) {
        MonthlyRecapCalculator.compute(library, history, currentKey)
    }
    var modalOpen by remember { mutableStateOf(false) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .liquidGlassSurface(
                tier = GlassTier.Card,
                shape = RoundedCornerShape(AniRadii.Card),
                accentBorder = AniColors.Accent.copy(alpha = 0.45f),
                solidFill = AniColors.BgSurface,
                solidBorder = AniColors.BorderSubtle
            )
            .clickable { modalOpen = true }
            .padding(14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.weight(1f)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(AniColors.Accent.copy(alpha = 0.18f))
                    .border(1.dp, AniColors.AccentHover.copy(alpha = 0.45f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = AniColors.AccentHover,
                    modifier = Modifier.size(20.dp)
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "${s.monthlyRecapTitle} · ${currentKey.formatLabel(s.isArabic)}",
                    color = AniColors.TextPrimary,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 14.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val summary = if (currentStats.isEmpty) {
                    s.monthlyRecapBadge
                } else {
                    "${currentStats.totalHoursPart}h ${currentStats.remainingMinutesPart}${s.monthlyRecapMinutesUnit} · ${currentStats.completedEpisodes} ${s.episodesShort}"
                }
                Text(
                    text = summary,
                    color = AniColors.TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        StatusPill(
            text = s.monthlyRecapOpen,
            color = AniColors.Accent,
            textColor = AniColors.OnAccent,
            solid = true
        )
    }

    if (modalOpen) {
        MonthlyRecapModal(
            library = library,
            history = history,
            months = months,
            profileName = profileName,
            onDismiss = { modalOpen = false },
            onShowToast = onShowToast
        )
    }
}

@Composable
private fun MonthlyRecapModal(
    library: LibraryState,
    history: List<WatchHistoryEntry>,
    months: List<RecapMonthKey>,
    profileName: String,
    onDismiss: () -> Unit,
    onShowToast: (String) -> Unit
) {
    val s = LocalStrings.current
    val context = LocalContext.current
    val theme = LocalAppTheme.current
    val scope = rememberCoroutineScope()
    var monthIdx by remember { mutableIntStateOf(0) }
    val selectedMonth = months.getOrElse(monthIdx) { months.first() }
    val stats = remember(library, history, selectedMonth) {
        MonthlyRecapCalculator.compute(library, history, selectedMonth)
    }
    var exporting by remember { mutableStateOf(false) }

    LiquidGlassModal(
        onDismissRequest = onDismiss,
        maxWidth = 420.dp
    ) {
        // Month Picker Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = { if (monthIdx < months.lastIndex) monthIdx++ },
                enabled = monthIdx < months.lastIndex,
                modifier = Modifier.size(34.dp)
            ) {
                Icon(
                    Icons.Rounded.ChevronLeft,
                    contentDescription = null,
                    tint = if (monthIdx < months.lastIndex) AniColors.TextPrimary else AniColors.TextMuted
                )
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = s.monthlyRecapBadge,
                    color = AniColors.AccentHover,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 11.sp
                )
                Text(
                    text = selectedMonth.formatLabel(s.isArabic),
                    color = AniColors.TextPrimary,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 16.sp
                )
            }
            IconButton(
                onClick = { if (monthIdx > 0) monthIdx-- },
                enabled = monthIdx > 0,
                modifier = Modifier.size(34.dp)
            ) {
                Icon(
                    Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = if (monthIdx > 0) AniColors.TextPrimary else AniColors.TextMuted
                )
            }
        }

        // Theme-Matched Vertical Shareable Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(
                    Brush.verticalGradient(
                        listOf(
                            theme.primaryAccent.copy(alpha = if (theme.isOledBlack) 0.16f else 0.24f),
                            AniColors.BgSurface,
                            AniColors.BgCanvas
                        )
                    )
                )
                .border(1.dp, AniColors.Accent.copy(alpha = 0.45f), RoundedCornerShape(18.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = profileName.ifBlank { "E-MA" },
                        color = AniColors.TextPrimary,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 17.sp
                    )
                    Text(
                        text = "${s.monthlyRecapTitle} · ${selectedMonth.formatLabel(s.isArabic)}",
                        color = AniColors.TextSecondary,
                        fontSize = 12.sp
                    )
                }
                StatusPill(
                    text = s.monthlyRecapBadge,
                    color = AniColors.Accent,
                    textColor = AniColors.OnAccent,
                    solid = true
                )
            }

            if (stats.isEmpty) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 26.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = s.monthlyRecapEmpty,
                        color = AniColors.TextSecondary,
                        fontSize = 13.sp
                    )
                }
            } else {
                // Big Watch Time Hero
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(AniColors.BgElevated.copy(alpha = 0.9f))
                        .border(1.dp, AniColors.BorderSubtle, RoundedCornerShape(14.dp))
                        .padding(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        Icons.Rounded.Schedule,
                        contentDescription = null,
                        tint = AniColors.AccentHover,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "${stats.totalHoursPart}h ${stats.remainingMinutesPart}${s.monthlyRecapMinutesUnit}",
                        color = AniColors.TextPrimary,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 28.sp
                    )
                    Text(
                        text = s.statsTotalHours,
                        color = AniColors.TextSecondary,
                        fontSize = 11.5.sp
                    )
                }

                // KPI Mini Tiles
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    RecapMiniStat(
                        icon = Icons.Rounded.PlayCircleOutline,
                        value = "${stats.completedEpisodes}",
                        label = s.monthlyRecapCompletedEps,
                        modifier = Modifier.weight(1f)
                    )
                    RecapMiniStat(
                        icon = Icons.Rounded.Movie,
                        value = "${stats.completedMovies}",
                        label = s.monthlyRecapCompletedMovies,
                        modifier = Modifier.weight(1f)
                    )
                    RecapMiniStat(
                        icon = Icons.Rounded.LocalFireDepartment,
                        value = "${stats.longestStreakDays} ${s.monthlyRecapDaysUnit}",
                        label = s.monthlyRecapStreak,
                        modifier = Modifier.weight(1f)
                    )
                }

                stats.topGenre?.let { genre ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(AniColors.Accent.copy(alpha = 0.14f))
                            .border(1.dp, AniColors.Accent.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = s.monthlyRecapTopGenre,
                            color = AniColors.TextSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (s.isArabic) genre.labelAr else genre.labelEn,
                            color = AniColors.AccentHover,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }

                if (stats.topTitles.isNotEmpty()) {
                    Text(
                        text = s.monthlyRecapTopTitles,
                        color = AniColors.TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.5.sp
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        stats.topTitles.take(3).forEachIndexed { idx, item ->
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(2f / 3f)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(AniColors.BgElevated)
                                        .border(1.dp, AniColors.BorderSubtle, RoundedCornerShape(10.dp))
                                ) {
                                    AsyncImage(
                                        model = ImageRequest.Builder(context)
                                            .data(item.coverUrl)
                                            .crossfade(true)
                                            .build(),
                                        contentDescription = item.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopStart)
                                            .padding(5.dp)
                                            .size(22.dp)
                                            .clip(CircleShape)
                                            .background(AniColors.Accent),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "#${idx + 1}",
                                            color = AniColors.OnAccent,
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = 10.sp
                                        )
                                    }
                                }
                                Text(
                                    text = item.title,
                                    color = AniColors.TextPrimary,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${item.minutesWatched}${s.monthlyRecapMinutesUnit}",
                                    color = AniColors.AccentHover,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
        }

        // Actions: Close & Save / Share PNG
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            LiquidGlassButton(
                text = s.close,
                primary = false,
                onClick = onDismiss,
                modifier = Modifier.weight(0.8f)
            )
            LiquidGlassButton(
                text = s.monthlyRecapSaveShare,
                primary = true,
                icon = Icons.Rounded.Share,
                enabled = !exporting && !stats.isEmpty,
                onClick = {
                    exporting = true
                    scope.launch {
                        val result = exportMonthlyRecapPng(
                            context = context,
                            stats = stats,
                            profileName = profileName.ifBlank { "E-MA" },
                            theme = theme,
                            isArabic = s.isArabic
                        )
                        exporting = false
                        if (result != null) {
                            onShowToast(s.monthlyRecapSavedToast)
                            shareImageUri(context, result.uri, "${s.monthlyRecapTitle} - ${selectedMonth.formatLabel(s.isArabic)}")
                        } else {
                            onShowToast(s.monthlyRecapFailedToast)
                        }
                    }
                },
                modifier = Modifier.weight(1.4f),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
            )
        }
        if (exporting) {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                    color = AniColors.AccentHover,
                    strokeWidth = 2.5.dp,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun RecapMiniStat(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    value: String,
    label: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(AniColors.BgElevated.copy(alpha = 0.85f))
            .border(1.dp, AniColors.BorderSubtle, RoundedCornerShape(12.dp))
            .padding(vertical = 9.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Icon(icon, null, tint = AniColors.AccentHover, modifier = Modifier.size(16.dp))
        Text(value, color = AniColors.TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 13.5.sp, maxLines = 1)
        Text(label, color = AniColors.TextSecondary, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private suspend fun exportMonthlyRecapPng(
    context: Context,
    stats: MonthlyRecapStats,
    profileName: String,
    theme: AppTheme,
    isArabic: Boolean
) = runCatching {
    val posters = withContext(Dispatchers.IO) {
        val loader = ImageLoader(context)
        stats.topTitles.take(3).map { item ->
            if (item.coverUrl.isNullOrBlank()) null
            else runCatching {
                val req = ImageRequest.Builder(context)
                    .data(item.coverUrl)
                    .allowHardware(false)
                    .size(300, 450)
                    .build()
                ((loader.execute(req) as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
            }.getOrNull()
        }
    }

    val width = 1080
    val height = 1560
    val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)

    val bgTop = if (theme.isOledBlack) android.graphics.Color.parseColor("#0D0D10") else android.graphics.Color.parseColor("#12141C")
    val bgBot = if (theme.isOledBlack) android.graphics.Color.parseColor("#000000") else android.graphics.Color.parseColor("#0B0D12")
    val surfaceColor = if (theme.isOledBlack) android.graphics.Color.parseColor("#151519") else android.graphics.Color.parseColor("#181B26")
    val borderColor = theme.primaryAccent.copy(alpha = 0.5f).toArgb()
    val accentColor = theme.primaryAccent.toArgb()
    val accentHover = theme.accentHover.toArgb()
    val onAccentColor = theme.onAccent.toArgb()
    val textPrimary = android.graphics.Color.WHITE
    val textSecondary = android.graphics.Color.parseColor("#CBD5E1")

    val boldType = runCatching {
        Typeface.createFromAsset(context.assets, "fonts/NotoNaskhArabic-Bold.ttf")
    }.getOrDefault(Typeface.DEFAULT_BOLD)
    val regType = runCatching {
        Typeface.createFromAsset(context.assets, "fonts/NotoNaskhArabic-Regular.ttf")
    }.getOrDefault(Typeface.DEFAULT)

    // Background Gradient
    canvas.drawRect(
        0f,
        0f,
        width.toFloat(),
        height.toFloat(),
        Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, height.toFloat(), bgTop, bgBot, Shader.TileMode.CLAMP)
        }
    )

    // Accent Frame
    val frameRect = RectF(44f, 44f, width - 44f, height - 44f)
    canvas.drawRoundRect(
        frameRect,
        40f,
        40f,
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = borderColor
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
    )

    val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accentHover
        textSize = 36f
        typeface = boldType
        textAlign = Paint.Align.CENTER
    }
    canvas.drawText("E-MA WRAPPED", width / 2f, 138f, titlePaint)

    val namePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textPrimary
        textSize = 58f
        typeface = boldType
        textAlign = Paint.Align.CENTER
    }
    canvas.drawText(profileName, width / 2f, 215f, namePaint)

    val subPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textSecondary
        textSize = 32f
        typeface = regType
        textAlign = Paint.Align.CENTER
    }
    val heading = if (isArabic) {
        "ملخص الشهر · ${stats.monthKey.formatLabel(true)}"
    } else {
        "Monthly Recap · ${stats.monthKey.formatLabel(false)}"
    }
    canvas.drawText(heading, width / 2f, 272f, subPaint)

    // Hero Time Box
    val heroRect = RectF(90f, 326f, width - 90f, 520f)
    canvas.drawRoundRect(heroRect, 28f, 28f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = surfaceColor })
    val bigTime = "${stats.totalHoursPart}h ${stats.remainingMinutesPart}m"
    canvas.drawText(
        bigTime,
        width / 2f,
        438f,
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textPrimary
            textSize = 84f
            typeface = boldType
            textAlign = Paint.Align.CENTER
        }
    )
    canvas.drawText(
        if (isArabic) "إجمالي وقت المشاهدة" else "TOTAL WATCH TIME",
        width / 2f,
        490f,
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentHover
            textSize = 26f
            typeface = boldType
            textAlign = Paint.Align.CENTER
        }
    )

    // 3 KPI Boxes
    val kpis = listOf(
        stats.completedEpisodes.toString() to (if (isArabic) "حلقات مكتملة" else "Episodes"),
        stats.completedMovies.toString() to (if (isArabic) "أفلام" else "Movies"),
        "${stats.longestStreakDays}d" to (if (isArabic) "أطول سلسلة" else "Best Streak")
    )
    val boxGap = 24f
    val boxW = (width - 180f - boxGap * 2) / 3f
    kpis.forEachIndexed { idx, (valStr, lbl) ->
        val left = 90f + idx * (boxW + boxGap)
        val r = RectF(left, 560f, left + boxW, 700f)
        canvas.drawRoundRect(r, 22f, 22f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = surfaceColor })
        canvas.drawText(
            valStr,
            left + boxW / 2f,
            632f,
            TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = textPrimary
                textSize = 46f
                typeface = boldType
                textAlign = Paint.Align.CENTER
            }
        )
        canvas.drawText(
            lbl,
            left + boxW / 2f,
            675f,
            TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = textSecondary
                textSize = 24f
                typeface = regType
                textAlign = Paint.Align.CENTER
            }
        )
    }

    // Favorite Genre Pill
    stats.topGenre?.let { genre ->
        val pillRect = RectF(160f, 740f, width - 160f, 824f)
        canvas.drawRoundRect(pillRect, 42f, 42f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accentColor })
        val gText = if (isArabic) {
            "التصنيف المفضل: ${genre.labelAr}"
        } else {
            "Favorite Genre: ${genre.labelEn}"
        }
        canvas.drawText(
            gText,
            width / 2f,
            794f,
            TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = onAccentColor
                textSize = 32f
                typeface = boldType
                textAlign = Paint.Align.CENTER
            }
        )
    }

    // Top 3 Posters
    canvas.drawText(
        if (isArabic) "أكثر 3 أعمال مشاهدة" else "TOP 3 MOST-WATCHED",
        width / 2f,
        900f,
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textPrimary
            textSize = 32f
            typeface = boldType
            textAlign = Paint.Align.CENTER
        }
    )

    val pGap = 28f
    val pW = (width - 180f - pGap * 2) / 3f
    val pH = pW * 1.48f
    val pTop = 940f
    stats.topTitles.take(3).forEachIndexed { idx, item ->
        val left = 90f + idx * (pW + pGap)
        val pRect = RectF(left, pTop, left + pW, pTop + pH)
        canvas.drawRoundRect(pRect, 18f, 18f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = surfaceColor })
        val poster = posters.getOrNull(idx)
        if (poster != null) {
            canvas.save()
            val clipPath = android.graphics.Path().apply { addRoundRect(pRect, 18f, 18f, android.graphics.Path.Direction.CW) }
            canvas.clipPath(clipPath)
            canvas.drawBitmap(poster, null, pRect, Paint(Paint.FILTER_BITMAP_FLAG))
            canvas.restore()
        } else {
            canvas.drawText(
                item.title.take(1).uppercase(),
                left + pW / 2f,
                pTop + pH / 2f + 22f,
                TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = accentHover
                    textSize = 72f
                    typeface = boldType
                    textAlign = Paint.Align.CENTER
                }
            )
        }
        val badgeRect = RectF(left + 12f, pTop + 12f, left + 74f, pTop + 56f)
        canvas.drawRoundRect(badgeRect, 16f, 16f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accentColor })
        canvas.drawText(
            "#${idx + 1}",
            badgeRect.centerX(),
            badgeRect.centerY() + 10f,
            TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = onAccentColor
                textSize = 24f
                typeface = boldType
                textAlign = Paint.Align.CENTER
            }
        )
        val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textPrimary
            textSize = 24f
            typeface = boldType
            textAlign = Paint.Align.CENTER
        }
        val ellipsized = TextUtils.ellipsize(item.title, labelPaint, pW, TextUtils.TruncateAt.END).toString()
        canvas.drawText(ellipsized, left + pW / 2f, pTop + pH + 38f, labelPaint)
        canvas.drawText(
            "${item.minutesWatched}m",
            left + pW / 2f,
            pTop + pH + 72f,
            TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = accentHover
                textSize = 22f
                typeface = boldType
                textAlign = Paint.Align.CENTER
            }
        )
    }

    canvas.drawText(
        "Generated locally by E-MA",
        width / 2f,
        height - 82f,
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textSecondary
            textSize = 24f
            typeface = regType
            textAlign = Paint.Align.CENTER
        }
    )

    val outName = "EMA_Wrapped_${stats.monthKey.year}_${stats.monthKey.month.toString().padStart(2, '0')}.png"
    try {
        saveBitmapToPicturesEma(context, bmp, outName)
    } finally {
        bmp.recycle()
    }
}.getOrNull()
