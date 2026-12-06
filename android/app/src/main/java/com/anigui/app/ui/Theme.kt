package com.anigui.app.ui

import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.anigui.app.data.AppTheme
import com.anigui.app.data.BUILTIN_AVATARS

val LocalAppTheme = compositionLocalOf { AppTheme.Crimson }
val LocalFloatingNavBottomPadding = compositionLocalOf { 104.dp }

object AniColors {
    val BgCanvas = Color(0xFF0B0D12)
    val BgSurface = Color(0xFF12141C)
    val BgElevated = Color(0xFF181B26)
    val BgHover = Color(0xFF212532)
    val ExtremeBg = Color(0xFF08090D)
    val BorderSubtle = Color(0xFF242836)
    val BorderStrong = Color(0xFF363C50)
    val TextPrimary = Color(0xFFF3F4F6)
    val TextSecondary = Color(0xFF9CA3AF)
    val TextMuted = Color(0xFF6B7280)

    var Accent by mutableStateOf(AppTheme.Crimson.primaryAccent)
        private set
    var AccentHover by mutableStateOf(AppTheme.Crimson.accentHover)
        private set
    var AccentSubtle by mutableStateOf(AppTheme.Crimson.accentSubtle)
        private set
    var AccentSoftTint by mutableStateOf(AppTheme.Crimson.softTint)
        private set
    var OnAccent by mutableStateOf(AppTheme.Crimson.onAccent)
        private set
    var NetflixRed by mutableStateOf(AppTheme.Crimson.primaryAccent)
        private set
    var NetflixRedHover by mutableStateOf(AppTheme.Crimson.accentHover)
        private set

    fun applyTheme(theme: AppTheme) {
        if (Accent != theme.primaryAccent) Accent = theme.primaryAccent
        if (AccentHover != theme.accentHover) AccentHover = theme.accentHover
        if (AccentSubtle != theme.accentSubtle) AccentSubtle = theme.accentSubtle
        if (AccentSoftTint != theme.softTint) AccentSoftTint = theme.softTint
        if (OnAccent != theme.onAccent) OnAccent = theme.onAccent
        if (NetflixRed != theme.primaryAccent) NetflixRed = theme.primaryAccent
        if (NetflixRedHover != theme.accentHover) NetflixRedHover = theme.accentHover
    }

    val BadgeArabic = Color(0xFF22C55E)
    val BadgeWarn = Color(0xFFF59E0B)
    val BadgeBlue = Color(0xFF3B82F6)
    val NetflixGreen = Color(0xFF46D369)
    val NetflixCardBg = Color(0xFF141418)
    val HeroBg = Color(0xFF101117)
    val SectionBg = Color(0xFF0F1016)
    val TileBg = Color(0xFF181922)
    val TrackBg = Color(0xFF383A44)
    val ErrorText = Color(0xFFFCA5A5)
    val DestructiveFill = Color(0xFF4C181E)
    val ModalBackdrop = Color(0xB906080C)

    val AvatarPalette = listOf(
        Color(0xFF2563EB),
        Color(0xFF10B981),
        Color(0xFFF59E0B),
        Color(0xFF8B5CF6),
        Color(0xFF06B6D4),
        Color(0xFFEC4899),
        Color(0xFFEA580C),
        Color(0xFF6366F1)
    )
}

@Composable
fun AniGuiTheme(
    appTheme: AppTheme = AppTheme.Crimson,
    content: @Composable () -> Unit
) {
    AniColors.applyTheme(appTheme)
    val ctx = LocalContext.current
    val fontFamily = remember(ctx) {
        val tf = runCatching {
            Typeface.createFromAsset(ctx.assets, "fonts/NotoSansArabicUI-Regular.ttf")
        }.getOrDefault(Typeface.DEFAULT)
        FontFamily(tf)
    }
    val typography = remember(fontFamily) {
        Typography(
            displaySmall = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.Bold, fontSize = 28.sp),
            headlineMedium = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.Bold, fontSize = 22.sp),
            titleLarge = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.Bold, fontSize = 18.sp),
            titleMedium = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.SemiBold, fontSize = 15.sp),
            bodyLarge = TextStyle(fontFamily = fontFamily, fontSize = 14.sp),
            bodyMedium = TextStyle(fontFamily = fontFamily, fontSize = 13.sp),
            bodySmall = TextStyle(fontFamily = fontFamily, fontSize = 11.5.sp),
            labelMedium = TextStyle(fontFamily = fontFamily, fontWeight = FontWeight.Bold, fontSize = 11.sp)
        )
    }
    val colors = remember(appTheme) {
        darkColorScheme(
            primary = appTheme.primaryAccent,
            onPrimary = appTheme.onAccent,
            secondary = appTheme.accentHover,
            background = AniColors.BgCanvas,
            onBackground = AniColors.TextPrimary,
            surface = AniColors.BgSurface,
            onSurface = AniColors.TextPrimary,
            surfaceVariant = AniColors.BgElevated,
            onSurfaceVariant = AniColors.TextSecondary,
            outline = AniColors.BorderSubtle,
            error = appTheme.primaryAccent,
            onError = appTheme.onAccent
        )
    }
    CompositionLocalProvider(LocalAppTheme provides appTheme) {
        MaterialTheme(colorScheme = colors, typography = typography, content = content)
    }
}

@Composable
fun StatusPill(
    text: String,
    color: Color,
    textColor: Color = Color.White,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .background(color.copy(alpha = 0.22f))
            .border(1.dp, color.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
            .padding(horizontal = 7.dp, vertical = 2.dp)
    ) {
        Text(
            text = text,
            color = if (textColor == Color.White && color != AniColors.Accent && color != AniColors.NetflixRed) color else textColor,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun EmaBrandLogo(
    size: Dp = 32.dp,
    theme: AppTheme = LocalAppTheme.current,
    modifier: Modifier = Modifier
) {
    Image(
        painter = painterResource(id = theme.logoDrawableRes),
        contentDescription = "E-MA",
        contentScale = ContentScale.Crop,
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(9.dp))
            .border(1.dp, theme.primaryAccent.copy(alpha = 0.48f), RoundedCornerShape(9.dp))
    )
}

@Composable
fun PosterCard(
    coverUrl: String?,
    title: String,
    modifier: Modifier = Modifier,
    topBadge: String? = null,
    topBadgeColor: Color = AniColors.BgCanvas.copy(alpha = 0.88f),
    topBadgeTextColor: Color = AniColors.TextPrimary,
    bottomProgress: Float? = null,
    compact: Boolean = false,
    onClick: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val clickMod = if (onClick != null) modifier.clickable(onClick = onClick) else modifier
    val reqWidth = if (compact) 180 else 360
    val reqHeight = if (compact) 270 else 540
    var imageLoaded by remember(coverUrl) { mutableStateOf(false) }

    Box(
        modifier = clickMod
            .aspectRatio(2f / 3f)
            .clip(RoundedCornerShape(8.dp))
            .background(AniColors.BgElevated)
            .border(1.dp, AniColors.BorderSubtle, RoundedCornerShape(8.dp))
    ) {
        if (!coverUrl.isNullOrBlank()) {
            if (!imageLoaded) {
                PosterPlaceholder(title)
            }
            val request = remember(coverUrl, reqWidth, reqHeight) {
                ImageRequest.Builder(context)
                    .data(coverUrl)
                    .size(reqWidth, reqHeight)
                    .memoryCachePolicy(CachePolicy.ENABLED)
                    .diskCachePolicy(CachePolicy.ENABLED)
                    .crossfade(120)
                    .build()
            }
            AsyncImage(
                model = request,
                contentDescription = title,
                contentScale = ContentScale.Crop,
                onSuccess = { imageLoaded = true },
                onError = { imageLoaded = false },
                modifier = Modifier.fillMaxSize()
            )
        } else {
            PosterPlaceholder(title)
        }

        if (!topBadge.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(topBadgeColor)
                    .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(5.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Text(
                    topBadge,
                    color = topBadgeTextColor,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            }
        }

        if (bottomProgress != null && bottomProgress > 0f) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(4.dp)
                    .background(AniColors.TrackBg)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(bottomProgress.coerceIn(0.03f, 1f))
                        .height(4.dp)
                        .background(AniColors.NetflixRed)
                )
            }
        }
    }
}

@Composable
private fun PosterPlaceholder(title: String) {
    val initials = title.split(" ").filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1).uppercase() }.ifBlank { "AN" }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AniColors.BgElevated)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(3.dp)
                .background(AniColors.Accent)
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(8.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(initials, color = AniColors.AccentHover, fontWeight = FontWeight.Bold, fontSize = 22.sp)
                Text(
                    title,
                    color = AniColors.TextSecondary,
                    fontSize = 11.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
fun AvatarCircle(
    avatar: String?,
    name: String,
    isAdmin: Boolean,
    size: Dp,
    borderColor: Color = if (isAdmin) AniColors.Accent else AniColors.BorderStrong,
    modifier: Modifier = Modifier
) {
    val ctx = LocalContext.current
    val bitmap = remember(avatar) {
        when {
            avatar.isNullOrBlank() -> null
            avatar.startsWith("preset:") -> {
                val id = avatar.removePrefix("preset:")
                val asset = BUILTIN_AVATARS.firstOrNull { it.id == id }?.assetPath
                asset?.let { path ->
                    runCatching {
                        ctx.assets.open(path).use { BitmapFactory.decodeStream(it)?.asImageBitmap() }
                    }.getOrNull()
                }
            }
            avatar.startsWith("custom:") -> {
                val b64 = avatar.removePrefix("custom:")
                runCatching {
                    val bytes = Base64.decode(b64, Base64.DEFAULT)
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                }.getOrNull()
            }
            else -> null
        }
    }

    val bgColor = remember(name, isAdmin, AniColors.Accent) {
        if (isAdmin) AniColors.Accent
        else AniColors.AvatarPalette[kotlin.math.abs(name.hashCode()) % AniColors.AvatarPalette.size]
    }
    val initials = remember(name) {
        name.trim().split(Regex("""\s+""")).filter { it.isNotBlank() }.take(2)
            .joinToString("") { it.take(1).uppercase() }.ifBlank { "?" }
    }

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(bgColor)
            .border(2.dp, borderColor, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Text(
                text = initials,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = (size.value * 0.36f).sp
            )
        }
    }
}
