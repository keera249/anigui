package com.anigui.app.ui

import android.graphics.BitmapFactory
import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.util.Base64
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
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
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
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
import com.anigui.app.data.MediaFilter
import com.anigui.app.data.MediaKind

val LocalAppTheme = compositionLocalOf { AppTheme.Obsidian }
val LocalLiquidGlassEnabled = compositionLocalOf { true }
val LocalFloatingNavBottomPadding = compositionLocalOf { 104.dp }

object AniRadii {
    val Card = 10.dp
    val Poster = 8.dp
    val Tile = 8.dp
    val Pill = 8.dp
    val Badge = 4.dp
    val Modal = 12.dp
    val NavDock = 14.dp
}

val AniButtonShape = RoundedCornerShape(AniRadii.Tile)

enum class GlassTier {
    Card,
    Elevated,
    Chip,
    Modal,
    Chrome
}

object AniColors {
    var BgCanvas by mutableStateOf(Color(0xFF000000))
        private set
    var BgSurface by mutableStateOf(Color(0xFF0E0E11))
        private set
    var BgElevated by mutableStateOf(Color(0xFF151519))
        private set
    var BgHover by mutableStateOf(Color(0xFF1E1E24))
        private set
    var ExtremeBg by mutableStateOf(Color(0xFF050507))
        private set
    var BorderSubtle by mutableStateOf(Color(0x14FFFFFF))
        private set
    var BorderStrong by mutableStateOf(Color(0x38FFFFFF))
        private set
    var TextPrimary by mutableStateOf(Color(0xFFF9FAFB))
        private set
    val TextSecondary = Color(0xFF9CA3AF)
    val TextMuted = Color(0xFF6B7280)

    var Accent by mutableStateOf(AppTheme.Obsidian.primaryAccent)
        private set
    var AccentHover by mutableStateOf(AppTheme.Obsidian.accentHover)
        private set
    var AccentSubtle by mutableStateOf(AppTheme.Obsidian.accentSubtle)
        private set
    var AccentSoftTint by mutableStateOf(AppTheme.Obsidian.softTint)
        private set
    var OnAccent by mutableStateOf(AppTheme.Obsidian.onAccent)
        private set
    var EpWatchedBorder by mutableStateOf(AppTheme.Obsidian.epWatchedBorder)
        private set
    var EpWatchedBg by mutableStateOf(AppTheme.Obsidian.epWatchedBg)
        private set
    var EpWatchedAccent by mutableStateOf(AppTheme.Obsidian.epWatchedAccent)
        private set
    var EpProgressBar by mutableStateOf(AppTheme.Obsidian.epProgressBar)
        private set
    var EpNextBorder by mutableStateOf(AppTheme.Obsidian.epNextBorder)
        private set
    var NetflixRed by mutableStateOf(AppTheme.Obsidian.primaryAccent)
        private set
    var NetflixRedHover by mutableStateOf(AppTheme.Obsidian.accentHover)
        private set

    var NetflixCardBg by mutableStateOf(Color(0xFF0E0E11))
        private set
    var HeroBg by mutableStateOf(Color(0xFF050507))
        private set
    var SectionBg by mutableStateOf(Color(0xFF08080A))
        private set
    var TileBg by mutableStateOf(Color(0xFF151519))
        private set
    var TrackBg by mutableStateOf(Color(0xFF27272A))
        private set

    fun applyTheme(theme: AppTheme) {
        if (Accent != theme.primaryAccent) Accent = theme.primaryAccent
        if (AccentHover != theme.accentHover) AccentHover = theme.accentHover
        if (AccentSubtle != theme.accentSubtle) AccentSubtle = theme.accentSubtle
        if (AccentSoftTint != theme.softTint) AccentSoftTint = theme.softTint
        if (OnAccent != theme.onAccent) OnAccent = theme.onAccent
        if (EpWatchedBorder != theme.epWatchedBorder) EpWatchedBorder = theme.epWatchedBorder
        if (EpWatchedBg != theme.epWatchedBg) EpWatchedBg = theme.epWatchedBg
        if (EpWatchedAccent != theme.epWatchedAccent) EpWatchedAccent = theme.epWatchedAccent
        if (EpProgressBar != theme.epProgressBar) EpProgressBar = theme.epProgressBar
        if (EpNextBorder != theme.epNextBorder) EpNextBorder = theme.epNextBorder
        if (NetflixRed != theme.primaryAccent) NetflixRed = theme.primaryAccent
        if (NetflixRedHover != theme.accentHover) NetflixRedHover = theme.accentHover

        val canvas = if (theme.isOledBlack) Color(0xFF000000) else Color(0xFF0B0D12)
        val surface = if (theme.isOledBlack) Color(0xFF0E0E11) else Color(0xFF12141C)
        val elevated = if (theme.isOledBlack) Color(0xFF151519) else Color(0xFF181B26)
        val hover = if (theme.isOledBlack) Color(0xFF1E1E24) else Color(0xFF212532)
        val extreme = if (theme.isOledBlack) Color(0xFF050507) else Color(0xFF08090D)
        val bSubtle = if (theme.isOledBlack) Color(0x14FFFFFF) else Color(0xFF242836)
        val bStrong = if (theme.isOledBlack) Color(0x38FFFFFF) else Color(0xFF363C50)
        val tPrimary = if (theme.isOledBlack) Color(0xFFF9FAFB) else Color(0xFFF3F4F6)
        val cardBg = if (theme.isOledBlack) Color(0xFF0E0E11) else Color(0xFF141418)
        val heroBg = if (theme.isOledBlack) Color(0xFF050507) else Color(0xFF101117)
        val sectionBg = if (theme.isOledBlack) Color(0xFF08080A) else Color(0xFF0F1016)
        val tileBg = if (theme.isOledBlack) Color(0xFF151519) else Color(0xFF181922)
        val trackBg = if (theme.isOledBlack) Color(0xFF27272A) else Color(0xFF383A44)

        if (BgCanvas != canvas) BgCanvas = canvas
        if (BgSurface != surface) BgSurface = surface
        if (BgElevated != elevated) BgElevated = elevated
        if (BgHover != hover) BgHover = hover
        if (ExtremeBg != extreme) ExtremeBg = extreme
        if (BorderSubtle != bSubtle) BorderSubtle = bSubtle
        if (BorderStrong != bStrong) BorderStrong = bStrong
        if (TextPrimary != tPrimary) TextPrimary = tPrimary
        if (NetflixCardBg != cardBg) NetflixCardBg = cardBg
        if (HeroBg != heroBg) HeroBg = heroBg
        if (SectionBg != sectionBg) SectionBg = sectionBg
        if (TileBg != tileBg) TileBg = tileBg
        if (TrackBg != trackBg) TrackBg = trackBg
    }

    val BadgeArabic = Color(0xFF22C55E)
    val BadgeWarn = Color(0xFFF59E0B)
    val BadgeBlue = Color(0xFF3B82F6)
    val NetflixGreen = Color(0xFF46D369)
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
fun EmaTheme(
    appTheme: AppTheme = AppTheme.Obsidian,
    liquidGlassEnabled: Boolean = true,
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
    val shapes = remember {
        Shapes(
            extraSmall = RoundedCornerShape(AniRadii.Badge),
            small = RoundedCornerShape(AniRadii.Tile),
            medium = RoundedCornerShape(AniRadii.Card),
            large = RoundedCornerShape(AniRadii.Modal),
            extraLarge = RoundedCornerShape(AniRadii.Modal)
        )
    }
    val motionEnabled = rememberLiquidMotionEnabled()
    CompositionLocalProvider(
        LocalAppTheme provides appTheme,
        LocalLiquidGlassEnabled provides liquidGlassEnabled,
        LocalLiquidGlassMotionEnabled provides motionEnabled
    ) {
        MaterialTheme(colorScheme = colors, typography = typography, shapes = shapes, content = content)
    }
}

@Composable
fun LiquidGlassBackdrop(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val glassOn = LocalLiquidGlassEnabled.current
    val theme = LocalAppTheme.current
    if (!glassOn) {
        Box(
            modifier = modifier.background(AniColors.BgCanvas),
            content = content
        )
        return
    }
    if (theme.isOledBlack) {
        Box(
            modifier = modifier
                .background(Color(0xFF000000))
                .drawBehind {
                    val silver = Color(0xFFA1A1AA)
                    val minDim = size.minDimension.coerceAtLeast(1f)
                    val maxDim = size.maxDimension.coerceAtLeast(1f)
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(silver.copy(alpha = 0.06f), Color.Transparent),
                            center = Offset(size.width * 0.14f, size.height * 0.12f),
                            radius = maxDim * 0.56f
                        )
                    )
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(silver.copy(alpha = 0.035f), Color.Transparent),
                            center = Offset(size.width * 0.88f, size.height * 0.34f),
                            radius = minDim * 0.66f
                        )
                    )
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(silver.copy(alpha = 0.045f), Color.Transparent),
                            center = Offset(size.width * 0.76f, size.height * 0.90f),
                            radius = maxDim * 0.52f
                        )
                    )
                },
            content = content
        )
        return
    }
    Box(
        modifier = modifier
            .background(Color(0xFF07090F))
            .drawBehind {
                val primary = theme.primaryAccent
                val hover = theme.accentHover
                val minDim = size.minDimension.coerceAtLeast(1f)
                val maxDim = size.maxDimension.coerceAtLeast(1f)
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(primary.copy(alpha = 0.17f), Color.Transparent),
                        center = Offset(size.width * 0.14f, size.height * 0.12f),
                        radius = maxDim * 0.62f
                    )
                )
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(hover.copy(alpha = 0.09f), Color.Transparent),
                        center = Offset(size.width * 0.88f, size.height * 0.34f),
                        radius = minDim * 0.72f
                    )
                )
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(primary.copy(alpha = 0.13f), Color.Transparent),
                        center = Offset(size.width * 0.76f, size.height * 0.90f),
                        radius = maxDim * 0.58f
                    )
                )
            },
        content = content
    )
}

@Composable
fun Modifier.screenCanvasBackground(): Modifier =
    background(if (LocalLiquidGlassEnabled.current) Color.Transparent else AniColors.BgCanvas)

/**
 * GPU-composited spring press feedback (scale + alpha via graphicsLayer only, zero layout reflow).
 */
fun Modifier.liquidPressEffect(
    enabled: Boolean = true,
    interactionSource: MutableInteractionSource? = null
): Modifier = composed {
    if (!enabled) return@composed this
    val glassOn = LocalLiquidGlassEnabled.current
    val motionEnabled = LocalLiquidGlassMotionEnabled.current
    val src = interactionSource ?: remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val animSpec = if (motionEnabled) {
        spring<Float>(dampingRatio = 0.65f, stiffness = Spring.StiffnessMediumLow)
    } else {
        tween(0)
    }
    val scale by animateFloatAsState(
        targetValue = if (pressed) (if (glassOn) 0.96f else 0.975f) else 1f,
        animationSpec = animSpec,
        label = "liquid_press_scale"
    )
    val alpha by animateFloatAsState(
        targetValue = if (pressed) 0.92f else 1f,
        animationSpec = animSpec,
        label = "liquid_press_alpha"
    )
    this.graphicsLayer {
        scaleX = scale
        scaleY = scale
        this.alpha = alpha
    }
}

fun Modifier.liquidClickable(
    enabled: Boolean = true,
    onClick: () -> Unit
): Modifier = composed {
    val src = remember { MutableInteractionSource() }
    this
        .liquidPressEffect(enabled = enabled, interactionSource = src)
        .clickable(
            interactionSource = src,
            indication = LocalIndication.current,
            enabled = enabled,
            onClick = onClick
        )
}

fun Modifier.liquidGlassSurface(
    tier: GlassTier = GlassTier.Card,
    shape: Shape = RoundedCornerShape(AniRadii.Card),
    accentBorder: Color? = null,
    solidFill: Color? = null,
    solidBorder: Color? = null
): Modifier = composed {
    val glassOn = LocalLiquidGlassEnabled.current
    val theme = LocalAppTheme.current

    if (!glassOn) {
        val fill = solidFill ?: when (tier) {
            GlassTier.Card -> AniColors.BgSurface
            GlassTier.Elevated, GlassTier.Chip -> AniColors.BgElevated
            GlassTier.Modal -> AniColors.BgSurface
            GlassTier.Chrome -> AniColors.BgSurface
        }
        val borderCol = accentBorder ?: solidBorder ?: AniColors.BorderSubtle
        return@composed this
            .clip(shape)
            .background(fill, shape)
            .border(1.dp, borderCol, shape)
    }

    val isOled = theme.isOledBlack
    val baseFill = if (isOled) {
        when (tier) {
            GlassTier.Card -> Color(0xB80E0E11)      // rgba(14, 14, 17, 0.72)
            GlassTier.Elevated -> Color(0xCC151519)  // elevated obsidian glass
            GlassTier.Chip -> Color(0xB8151519)
            GlassTier.Modal -> Color(0xEB0E0E11)
            GlassTier.Chrome -> Color(0xD90A0A0D)
        }
    } else {
        when (tier) {
            GlassTier.Card -> Color(0xA6131824)
            GlassTier.Elevated -> Color(0xB81A2030)
            GlassTier.Chip -> Color(0x9E192030)
            GlassTier.Modal -> Color(0xE00F1420)
            GlassTier.Chrome -> Color(0xCC111623)
        }
    }
    val tintAlpha = if (isOled) {
        when (tier) {
            GlassTier.Card -> 0.018f
            GlassTier.Elevated -> 0.024f
            GlassTier.Chip -> 0.020f
            GlassTier.Modal -> 0.028f
            GlassTier.Chrome -> 0.024f
        }
    } else {
        when (tier) {
            GlassTier.Card -> 0.045f
            GlassTier.Elevated -> 0.055f
            GlassTier.Chip -> 0.045f
            GlassTier.Modal -> 0.065f
            GlassTier.Chrome -> 0.06f
        }
    }
    val topRim = accentBorder?.copy(alpha = if (isOled) 0.45f else 0.78f) ?: Color.White.copy(
        alpha = when {
            isOled && (tier == GlassTier.Modal || tier == GlassTier.Chrome) -> 0.22f
            isOled -> 0.14f
            tier == GlassTier.Modal || tier == GlassTier.Chrome -> 0.30f
            else -> 0.24f
        }
    )
    val midRim = accentBorder?.copy(alpha = if (isOled) 0.24f else 0.36f)
        ?: if (isOled) Color(0xFFA1A1AA).copy(alpha = 0.10f) else theme.accentHover.copy(alpha = 0.16f)
    val bottomRim = accentBorder?.copy(alpha = 0.14f) ?: Color.White.copy(alpha = if (isOled) 0.05f else 0.06f)

    this
        .clip(shape)
        .background(baseFill, shape)
        .background(theme.primaryAccent.copy(alpha = tintAlpha), shape)
        .drawWithContent {
            drawContent()
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color.White.copy(alpha = 0.09f), Color.Transparent),
                    startY = 0f,
                    endY = size.height * 0.36f
                )
            )
        }
        .border(
            width = if (accentBorder != null) 1.dp else 0.85.dp,
            brush = Brush.linearGradient(
                colorStops = arrayOf(
                    0.0f to topRim,
                    0.48f to midRim,
                    1.0f to bottomRim
                )
            ),
            shape = shape
        )
}

@Composable
fun FrostedChromeBackdrop(
    shape: Shape,
    modifier: Modifier = Modifier
) {
    val glassOn = LocalLiquidGlassEnabled.current
    val theme = LocalAppTheme.current
    if (!glassOn) return

    val blurMod = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        Modifier.graphicsLayer {
            runCatching {
                renderEffect = AndroidRenderEffect
                    .createBlurEffect(22f, 22f, Shader.TileMode.CLAMP)
                    .asComposeRenderEffect()
            }
        }
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .clip(shape)
            .then(blurMod)
            .drawBehind {
                if (theme.isOledBlack) {
                    drawRect(Color(0xB80E0E11))
                    val silver = Color(0xFFA1A1AA)
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(silver.copy(alpha = 0.09f), Color.Transparent),
                            center = Offset(size.width * 0.22f, size.height * 0.15f),
                            radius = size.maxDimension.coerceAtLeast(1f) * 0.72f
                        )
                    )
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(silver.copy(alpha = 0.05f), Color.Transparent),
                            center = Offset(size.width * 0.82f, size.height * 0.85f),
                            radius = size.maxDimension.coerceAtLeast(1f) * 0.65f
                        )
                    )
                } else {
                    drawRect(Color(0x9A0E1320))
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(theme.primaryAccent.copy(alpha = 0.22f), Color.Transparent),
                            center = Offset(size.width * 0.22f, size.height * 0.15f),
                            radius = size.maxDimension.coerceAtLeast(1f) * 0.72f
                        )
                    )
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(theme.accentHover.copy(alpha = 0.14f), Color.Transparent),
                            center = Offset(size.width * 0.82f, size.height * 0.85f),
                            radius = size.maxDimension.coerceAtLeast(1f) * 0.65f
                        )
                    )
                }
            }
    )
}

@Composable
fun StatusPill(
    text: String,
    color: Color,
    textColor: Color = Color.White,
    solid: Boolean = false,
    icon: ImageVector? = null,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(AniRadii.Badge)
    if (solid) {
        Row(
            modifier = modifier
                .clip(shape)
                .background(color)
                .border(0.85.dp, Color.White.copy(alpha = 0.22f), shape)
                .padding(horizontal = 7.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = textColor, modifier = Modifier.size(11.dp))
            }
            Text(
                text = text,
                color = textColor,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        return
    }

    val isDarkDestructive = color == AniColors.DestructiveFill
    val pillTint = if (isDarkDestructive) AniColors.ErrorText else color
    val resolvedTextColor = when {
        isDarkDestructive -> AniColors.ErrorText
        textColor != Color.White && textColor != AniColors.OnAccent -> textColor
        color == AniColors.Accent || color == AniColors.NetflixRed -> AniColors.AccentHover
        else -> color
    }

    Row(
        modifier = modifier
            .clip(shape)
            .background(pillTint.copy(alpha = 0.22f))
            .border(1.dp, pillTint.copy(alpha = 0.62f), shape)
            .padding(horizontal = 7.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = resolvedTextColor, modifier = Modifier.size(11.dp))
        }
        Text(
            text = text,
            color = resolvedTextColor,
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
            .clip(RoundedCornerShape(AniRadii.Tile))
            .border(
                1.dp,
                theme.primaryAccent.copy(alpha = if (theme.isOledBlack) 0.24f else 0.48f),
                RoundedCornerShape(AniRadii.Tile)
            )
    )
}

@Composable
fun PosterCard(
    coverUrl: String?,
    title: String,
    modifier: Modifier = Modifier,
    topBadge: String? = null,
    topBadgeIcon: ImageVector? = null,
    topBadgeColor: Color = AniColors.BgCanvas.copy(alpha = 0.88f),
    topBadgeTextColor: Color = AniColors.TextPrimary,
    bottomProgress: Float? = null,
    compact: Boolean = false,
    onClick: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val motionEnabled = LocalLiquidGlassMotionEnabled.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed && onClick != null && motionEnabled) 0.965f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 520f),
        label = "posterPressScale"
    )
    val clickMod = if (onClick != null) {
        modifier
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                onClick = onClick
            )
    } else {
        modifier
    }
    val reqWidth = if (compact) 180 else 360
    val reqHeight = if (compact) 270 else 540
    var imageLoaded by remember(coverUrl) { mutableStateOf(false) }

    val glassOn = LocalLiquidGlassEnabled.current
    val theme = LocalAppTheme.current
    val posterShape = RoundedCornerShape(AniRadii.Poster)
    val posterBorder = if (glassOn) {
        if (theme.isOledBlack) {
            Brush.linearGradient(
                listOf(Color.White.copy(alpha = 0.18f), Color(0xFFA1A1AA).copy(alpha = 0.10f), Color.White.copy(alpha = 0.05f))
            )
        } else {
            Brush.linearGradient(
                listOf(Color.White.copy(alpha = 0.24f), theme.accentHover.copy(alpha = 0.14f), Color.White.copy(alpha = 0.06f))
            )
        }
    } else {
        Brush.linearGradient(listOf(AniColors.BorderSubtle, AniColors.BorderSubtle))
    }

    Box(
        modifier = clickMod
            .aspectRatio(2f / 3f)
            .clip(posterShape)
            .background(if (glassOn) (if (theme.isOledBlack) Color(0xCC0E0E11) else Color(0xB3161B28)) else AniColors.BgElevated)
            .border(if (glassOn) 0.85.dp else 1.dp, posterBorder, posterShape)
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
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(topBadgeColor)
                    .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(5.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                if (topBadgeIcon != null) {
                    Icon(
                        topBadgeIcon,
                        contentDescription = null,
                        tint = topBadgeTextColor,
                        modifier = Modifier.size(10.dp)
                    )
                }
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
                color = if (isAdmin) AniColors.OnAccent else Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = (size.value * 0.36f).sp
            )
        }
    }
}

data class MediaFilterCounts(
    val all: Int,
    val anime: Int,
    val movie: Int,
    val series: Int
) {
    fun countFor(filter: MediaFilter): Int = when (filter) {
        MediaFilter.All -> all
        MediaFilter.Anime -> anime
        MediaFilter.Movie -> movie
        MediaFilter.Series -> series
    }
}

fun computeMediaFilterCounts(
    ids: List<String>,
    resolveKind: (String) -> MediaKind
): MediaFilterCounts {
    var anime = 0
    var movie = 0
    var series = 0
    for (id in ids) {
        when (resolveKind(id)) {
            MediaKind.Anime -> anime++
            MediaKind.Movie -> movie++
            MediaKind.Series -> series++
        }
    }
    return MediaFilterCounts(
        all = ids.size,
        anime = anime,
        movie = movie,
        series = series
    )
}

@Composable
fun MediaFilterPillsBar(
    selected: MediaFilter,
    onSelect: (MediaFilter) -> Unit,
    modifier: Modifier = Modifier,
    counts: MediaFilterCounts? = null,
    contentPadding: PaddingValues = PaddingValues(vertical = 2.dp)
) {
    val s = LocalStrings.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(contentPadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        for (f in MediaFilter.entries) {
            val isSelected = selected == f
            val lbl = when (f) {
                MediaFilter.All -> s.mediaAll
                MediaFilter.Anime -> s.mediaAnime
                MediaFilter.Movie -> s.mediaMovies
                MediaFilter.Series -> s.mediaSeries
            }
            val displayText = if (counts != null) "$lbl (${counts.countFor(f)})" else lbl
            Text(
                text = displayText,
                color = if (isSelected) AniColors.OnAccent else AniColors.TextSecondary,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                fontSize = 12.5.sp,
                modifier = Modifier
                    .then(
                        if (isSelected) {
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
                    .clickable { onSelect(f) }
                    .padding(horizontal = 13.dp, vertical = 6.dp)
            )
        }
    }
}
