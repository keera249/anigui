package com.anigui.app.ui

import android.content.Context
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import com.anigui.app.data.NavTab
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

enum class LiquidGlassTier {
    /** Tier-A: Floating overlays, modals, dialogs, nav dock, storage header. */
    OpticalFloating,

    /** Tier-B: Scrollable cards, list rows, dense chip grids. */
    LightweightScroll
}

val LocalLiquidGlassMotionEnabled = compositionLocalOf { true }

@Composable
fun rememberLiquidMotionEnabled(): Boolean {
    val ctx = LocalContext.current
    return remember(ctx) {
        val powerSave = runCatching {
            val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.isPowerSaveMode == true
        }.getOrDefault(false)
        val animScale = runCatching {
            Settings.Global.getFloat(
                ctx.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1.0f
            )
        }.getOrDefault(1.0f)
        !powerSave && animScale > 0.05f
    }
}

@Suppress("UNUSED_PARAMETER")
fun applyLiquidDialogWindowBlur(
    dialogView: View,
    glassOn: Boolean,
    motionEnabled: Boolean,
    blurRadiusPx: Int = 34
) {
    // Lightweight Liquid Glass uses frosted backdrop surfaces without heavy window blur.
}

/**
 * Lightweight frosted backdrop for floating overlays and modals.
 * Zero-cost no-op when Liquid Glass is disabled.
 */
@Composable
fun LiquidGlassOpticalBackdrop(
    shape: Shape,
    @Suppress("UNUSED_PARAMETER") cornerRadiusDp: Dp = 18.dp,
    modifier: Modifier = Modifier
) {
    FrostedChromeBackdrop(shape = shape, modifier = modifier)
}

/**
 * Lightweight translucent glass surface modifier delegating to [Modifier.liquidGlassSurface].
 */
fun Modifier.liquidGlassBevel(
    tier: LiquidGlassTier = LiquidGlassTier.LightweightScroll,
    shape: Shape = RoundedCornerShape(AniRadii.Card),
    accentGlow: Color? = null,
    @Suppress("UNUSED_PARAMETER") scrimAlpha: Float = 0f,
    solidFill: Color? = null,
    solidBorder: Color? = null,
    @Suppress("UNUSED_PARAMETER") pressedBoost: Boolean = false
): Modifier {
    val mappedTier = when (tier) {
        LiquidGlassTier.OpticalFloating -> GlassTier.Modal
        LiquidGlassTier.LightweightScroll -> GlassTier.Card
    }
    return this.liquidGlassSurface(
        tier = mappedTier,
        shape = shape,
        accentBorder = accentGlow,
        solidFill = solidFill,
        solidBorder = solidBorder
    )
}

@Composable
fun LiquidGlassSurface(
    tier: LiquidGlassTier = LiquidGlassTier.OpticalFloating,
    shape: Shape = RoundedCornerShape(AniRadii.Card),
    @Suppress("UNUSED_PARAMETER") cornerRadiusDp: Dp = AniRadii.Card,
    accentGlow: Color? = null,
    @Suppress("UNUSED_PARAMETER") scrimAlpha: Float = 0f,
    solidFill: Color? = null,
    solidBorder: Color? = null,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val glassOn = LocalLiquidGlassEnabled.current
    val outerMod = if (tier == LiquidGlassTier.OpticalFloating && glassOn) {
        modifier.shadow(
            elevation = 10.dp,
            shape = shape,
            ambientColor = Color.Black.copy(alpha = 0.40f),
            spotColor = Color.Black.copy(alpha = 0.55f)
        )
    } else {
        modifier
    }

    val surfaceTier = if (tier == LiquidGlassTier.OpticalFloating) GlassTier.Modal else GlassTier.Card

    Box(modifier = outerMod) {
        if (tier == LiquidGlassTier.OpticalFloating && glassOn) {
            FrostedChromeBackdrop(
                shape = shape,
                modifier = Modifier.matchParentSize()
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlassSurface(
                    tier = surfaceTier,
                    shape = shape,
                    accentBorder = accentGlow,
                    solidFill = solidFill,
                    solidBorder = solidBorder
                ),
            content = content
        )
    }
}

@Composable
fun LiquidGlassButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = true,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = 14.dp, vertical = 9.dp)
) {
    val glassOn = LocalLiquidGlassEnabled.current
    val motionEnabled = LocalLiquidGlassMotionEnabled.current
    val theme = LocalAppTheme.current
    val shape = RoundedCornerShape(AniRadii.Tile)
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()

    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) (if (glassOn) 0.96f else 0.98f) else 1f,
        animationSpec = if (motionEnabled) {
            spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMediumLow)
        } else {
            tween(0)
        },
        label = "lg_btn_scale"
    )
    val bgModifier = if (primary) {
        if (glassOn) {
            Modifier
                .clip(shape)
                .background(
                    if (enabled) theme.primaryAccent.copy(alpha = 0.92f) else theme.primaryAccent.copy(alpha = 0.42f),
                    shape
                )
                .border(
                    width = 0.85.dp,
                    color = Color.White.copy(alpha = if (pressed) 0.28f else 0.20f),
                    shape = shape
                )
        } else {
            Modifier
                .clip(shape)
                .background(if (enabled) theme.primaryAccent else theme.primaryAccent.copy(alpha = 0.45f), shape)
        }
    } else {
        Modifier.liquidGlassSurface(
            tier = GlassTier.Elevated,
            shape = shape,
            solidFill = AniColors.BgElevated,
            solidBorder = AniColors.BorderStrong
        )
    }

    val fgColor = when {
        !enabled -> AniColors.TextMuted
        primary -> theme.onAccent
        else -> AniColors.TextPrimary
    }

    Row(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.6f
            }
            .then(bgModifier)
            .clickable(
                interactionSource = src,
                indication = LocalIndication.current,
                enabled = enabled,
                onClick = onClick
            )
            .padding(contentPadding),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = fgColor, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = text,
            color = fgColor,
            fontSize = 12.5.sp,
            fontWeight = if (primary) FontWeight.ExtraBold else FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun LiquidGlassPill(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true
) {
    val glassOn = LocalLiquidGlassEnabled.current
    val motionEnabled = LocalLiquidGlassMotionEnabled.current
    val theme = LocalAppTheme.current
    val shape = RoundedCornerShape(AniRadii.Pill)
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()

    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.96f else 1f,
        animationSpec = if (motionEnabled) {
            spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMediumLow)
        } else {
            tween(0)
        },
        label = "lg_pill_scale"
    )
    val tintColor by animateColorAsState(
        targetValue = if (selected) theme.primaryAccent.copy(alpha = if (glassOn) 0.90f else 1f) else Color.Transparent,
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "lg_pill_tint"
    )

    Row(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .then(
                if (selected) {
                    Modifier
                        .clip(shape)
                        .background(tintColor, shape)
                        .border(
                            width = 0.85.dp,
                            color = Color.White.copy(alpha = if (glassOn) 0.24f else 0.16f),
                            shape = shape
                        )
                } else {
                    Modifier.liquidGlassSurface(
                        tier = GlassTier.Chip,
                        shape = shape,
                        solidFill = AniColors.BgElevated,
                        solidBorder = AniColors.BorderSubtle
                    )
                }
            )
            .clickable(
                interactionSource = src,
                indication = LocalIndication.current,
                enabled = enabled,
                onClick = onClick
            )
            .padding(horizontal = 11.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) theme.onAccent else AniColors.TextSecondary,
                modifier = Modifier.size(15.dp)
            )
            Spacer(Modifier.width(5.dp))
        }
        Text(
            text = text,
            color = if (selected) theme.onAccent else AniColors.TextPrimary,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun <T> LiquidGlassSegmentedControl(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier
) {
    if (options.isEmpty()) return
    val glassOn = LocalLiquidGlassEnabled.current
    val motionEnabled = LocalLiquidGlassMotionEnabled.current
    val theme = LocalAppTheme.current
    val troughShape = RoundedCornerShape(AniRadii.Pill)
    val pillShape = RoundedCornerShape(AniRadii.Tile)
    val selectedIdx = options.indexOfFirst { it.first == selected }.coerceAtLeast(0)

    BoxWithConstraints(
        modifier = modifier
            .liquidGlassSurface(
                tier = GlassTier.Card,
                shape = troughShape,
                solidFill = AniColors.BgSurface,
                solidBorder = AniColors.BorderSubtle
            )
            .padding(3.dp)
    ) {
        val segW = maxWidth / options.size.coerceAtLeast(1)
        val indicatorX by animateDpAsState(
            targetValue = segW * selectedIdx,
            animationSpec = if (motionEnabled) {
                spring(dampingRatio = 0.68f, stiffness = Spring.StiffnessMediumLow)
            } else {
                tween(0)
            },
            label = "lg_seg_offset"
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
        ) {
            Box(
                modifier = Modifier
                    .offset(x = indicatorX)
                    .width(segW)
                    .fillMaxHeight()
                    .padding(1.dp)
                    .clip(pillShape)
                    .background(
                        if (glassOn) theme.primaryAccent.copy(alpha = 0.90f) else theme.primaryAccent,
                        pillShape
                    )
                    .border(
                        width = 0.85.dp,
                        color = Color.White.copy(alpha = if (glassOn) 0.22f else 0.14f),
                        shape = pillShape
                    )
            )
            Row(modifier = Modifier.fillMaxSize()) {
                for ((value, label) in options) {
                    val isSel = value == selected
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(pillShape)
                            .clickable(
                                interactionSource = remember(value) { MutableInteractionSource() },
                                indication = null
                            ) { onSelect(value) }
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            color = if (isSel) theme.onAccent else AniColors.TextSecondary,
                            fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun LiquidGlassModal(
    onDismissRequest: () -> Unit,
    maxWidth: Dp = 440.dp,
    scrimAlpha: Float = 0.64f,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val glassOn = LocalLiquidGlassEnabled.current
    val motionEnabled = LocalLiquidGlassMotionEnabled.current
    val modalShape = RoundedCornerShape(AniRadii.Modal)
    var entered by remember { mutableStateOf(!motionEnabled) }
    LaunchedEffect(Unit) { entered = true }

    val animScale by animateFloatAsState(
        targetValue = if (entered) 1f else 0.94f,
        animationSpec = if (motionEnabled) {
            spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow)
        } else {
            tween(0)
        },
        label = "lg_modal_scale"
    )
    val animAlpha by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(if (motionEnabled) 180 else 0, easing = FastOutSlowInEasing),
        label = "lg_modal_alpha"
    )

    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = scrimAlpha * animAlpha))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismissRequest
                )
                .padding(18.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = modifier
                    .widthIn(max = maxWidth)
                    .fillMaxWidth()
                    .graphicsLayer {
                        scaleX = animScale
                        scaleY = animScale
                        alpha = animAlpha
                    }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
            ) {
                if (glassOn) {
                    FrostedChromeBackdrop(
                        shape = modalShape,
                        modifier = Modifier.matchParentSize()
                    )
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlassSurface(
                            tier = GlassTier.Modal,
                            shape = modalShape,
                            solidFill = AniColors.BgSurface,
                            solidBorder = AniColors.BorderStrong
                        )
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    content = content
                )
            }
        }
    }
}

@Composable
fun LiquidGlassProgressBar(
    progress: Float,
    modifier: Modifier = Modifier,
    color: Color = AniColors.Accent,
    isAnimating: Boolean = false,
    height: Dp = 6.dp
) {
    val glassOn = LocalLiquidGlassEnabled.current
    val motionEnabled = LocalLiquidGlassMotionEnabled.current
    val frac = progress.coerceIn(0f, 1f)
    val trackShape = RoundedCornerShape(height)

    val sheenProgress = if (isAnimating && glassOn && motionEnabled && frac > 0.02f) {
        val transition = rememberInfiniteTransition(label = "lg_progress_sheen")
        val value by transition.animateFloat(
            initialValue = -0.35f,
            targetValue = 1.35f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1500, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "lg_progress_x"
        )
        value
    } else {
        -1f
    }

    val glassTrackBg = if (LocalAppTheme.current.isOledBlack) Color(0xB3151519) else Color(0x88131926)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(trackShape)
            .background(if (glassOn) glassTrackBg else AniColors.TrackBg)
            .border(
                width = 0.75.dp,
                color = if (glassOn) Color.White.copy(alpha = 0.14f) else AniColors.BorderSubtle,
                shape = trackShape
            )
    ) {
        if (frac > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(frac.coerceAtLeast(0.02f))
                    .fillMaxHeight()
                    .clip(trackShape)
                    .drawBehind {
                        drawRoundRect(
                            color = color,
                            cornerRadius = CornerRadius(size.height * 0.5f, size.height * 0.5f)
                        )
                        if (glassOn && sheenProgress in -0.35f..1.35f) {
                            val cx = size.width * sheenProgress
                            val sw = (size.width * 0.28f).coerceAtLeast(18f)
                            drawRect(
                                brush = Brush.horizontalGradient(
                                    colors = listOf(
                                        Color.Transparent,
                                        Color.White.copy(alpha = 0.30f),
                                        Color.Transparent
                                    ),
                                    startX = cx - sw,
                                    endX = cx + sw
                                )
                            )
                        }
                    }
            )
        }
    }
}

fun navTabVisualOrder(tab: NavTab): Int = when (tab) {
    NavTab.Home -> 0
    NavTab.Search -> 1
    NavTab.Lists -> 2
    NavTab.Collections -> 3
    NavTab.Downloads -> 4
    NavTab.Friends -> 5
    NavTab.Schedule -> 6
    NavTab.Profile -> 7
    NavTab.Users -> 8
    NavTab.Settings -> 9
    NavTab.Upcoming -> 10
    NavTab.Details -> 11
    NavTab.NowPlaying -> 12
}

fun screenTransitionDirection(from: NavTab, to: NavTab): Int = when {
    to == NavTab.Details || to == NavTab.Upcoming || to == NavTab.Settings -> 1
    from == NavTab.Details || from == NavTab.Upcoming || from == NavTab.Settings -> -1
    navTabVisualOrder(to) >= navTabVisualOrder(from) -> 1
    else -> -1
}

/**
 * Crisp directional navigation transition with zero ghost overlap:
 * outgoing screen exits cleanly (120ms) before incoming screen settles into place (220ms).
 */
fun liquidGlassDirectionalScreenTransition(
    motionEnabled: Boolean,
    direction: Int = 1,
    isRtl: Boolean = false,
    exitSlidePx: Int = 64,
    enterSlidePx: Int = 76
): ContentTransform {
    if (!motionEnabled) {
        return EnterTransition.None togetherWith ExitTransition.None
    }
    val dir = if (direction >= 0) 1 else -1
    val sign = if (isRtl) -dir else dir
    val enterEasing = CubicBezierEasing(0.18f, 0.92f, 0.24f, 1.0f)

    val exit = fadeOut(
        animationSpec = tween(durationMillis = 120, easing = FastOutLinearInEasing)
    ) + slideOutHorizontally(
        animationSpec = tween(durationMillis = 120, easing = FastOutLinearInEasing),
        targetOffsetX = { -sign * exitSlidePx }
    )

    val enter = fadeIn(
        animationSpec = tween(durationMillis = 200, delayMillis = 105, easing = enterEasing)
    ) + slideInHorizontally(
        animationSpec = tween(durationMillis = 220, delayMillis = 105, easing = enterEasing),
        initialOffsetX = { sign * enterSlidePx }
    )

    return ContentTransform(
        targetContentEnter = enter,
        initialContentExit = exit,
        targetContentZIndex = 1f,
        sizeTransform = SizeTransform(clip = true)
    )
}

/**
 * Unified global Liquid Glass navigation transition used across top-level screens
 * (Home, Discover, Details, Upcoming, Lists, Settings, etc.) and sub-screen routes.
 */
fun liquidGlassScreenTransition(motionEnabled: Boolean): ContentTransform =
    liquidGlassDirectionalScreenTransition(motionEnabled = motionEnabled)
