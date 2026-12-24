package com.anigui.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.anigui.app.BuildConfig
import com.anigui.app.data.AppTheme
import kotlin.math.pow

internal fun easeOutBack(x: Float): Float {
    val c1 = 1.70158f
    val c3 = c1 + 1f
    val t = (x.coerceIn(0f, 1f) - 1f)
    return 1f + c3 * t * t * t + c1 * t * t
}

internal fun easeOutCubic(x: Float): Float {
    val inv = 1f - x.coerceIn(0f, 1f)
    return 1f - inv * inv * inv
}

@Composable
fun EmaHeroMedallion(
    theme: AppTheme,
    glassOn: Boolean,
    size: Dp = 108.dp,
    sweepProgress: Float = 0f,
    modifier: Modifier = Modifier
) {
    val corner = (size.value * 0.16f).coerceIn(10f, 16f).dp
    val medallionShape = RoundedCornerShape(corner)
    val logoSize = (size.value * 0.74f).dp

    Box(
        modifier = modifier
            .size(size)
            .shadow(
                elevation = if (glassOn) 24.dp else 14.dp,
                shape = medallionShape,
                ambientColor = theme.primaryAccent.copy(alpha = 0.45f),
                spotColor = theme.accentHover.copy(alpha = 0.55f)
            )
            .clip(medallionShape)
            .then(
                if (glassOn) {
                    Modifier
                        .background(
                            if (theme.isOledBlack) Color(0xFF0E0E11).copy(alpha = 0.84f)
                            else Color(0xFF181D2B).copy(alpha = 0.68f)
                        )
                        .border(
                            width = 1.2.dp,
                            brush = Brush.linearGradient(
                                colors = if (theme.isOledBlack) {
                                    listOf(
                                        Color.White.copy(alpha = 0.34f),
                                        Color(0xFFA1A1AA).copy(alpha = 0.22f),
                                        Color.White.copy(alpha = 0.08f)
                                    )
                                } else {
                                    listOf(
                                        Color.White.copy(alpha = 0.48f),
                                        theme.accentHover.copy(alpha = 0.44f),
                                        theme.primaryAccent.copy(alpha = 0.16f)
                                    )
                                }
                            ),
                            shape = medallionShape
                        )
                } else {
                    Modifier
                        .background(if (theme.isOledBlack) Color(0xFF0E0E11) else Color(0xFF141720))
                        .border(
                            1.dp,
                            theme.primaryAccent.copy(alpha = if (theme.isOledBlack) 0.26f else 0.52f),
                            medallionShape
                        )
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        if (glassOn) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0f to Color.White.copy(alpha = 0.14f),
                            0.42f to Color.Transparent
                        )
                    )
            )
        }

        EmaBrandLogo(size = logoSize, theme = theme)

        if (glassOn && sweepProgress > 0f && sweepProgress < 1f) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val travel = this.size.width * 2.2f
                val x = -this.size.width * 0.6f + travel * sweepProgress
                drawLine(
                    brush = Brush.linearGradient(
                        colors = listOf(
                            Color.Transparent,
                            Color.White.copy(alpha = 0.28f),
                            Color.Transparent
                        ),
                        start = Offset(x - 24.dp.toPx(), 0f),
                        end = Offset(x + 24.dp.toPx(), this.size.height)
                    ),
                    start = Offset(x - 16.dp.toPx(), -10f),
                    end = Offset(x + 26.dp.toPx(), this.size.height + 10f),
                    strokeWidth = 34.dp.toPx()
                )
            }
        }
    }
}

@Composable
fun AppLaunchIntroOverlay(
    theme: AppTheme,
    glassOn: Boolean,
    isArabic: Boolean,
    onRevealProgress: (Float) -> Unit,
    onFinished: () -> Unit
) {
    val progress = remember { Animatable(0f) }
    var dismissed by remember { mutableStateOf(false) }

    val finishOnce: () -> Unit = {
        if (!dismissed) {
            dismissed = true
            onFinished()
        }
    }

    LaunchedEffect(Unit) {
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 1350, easing = LinearEasing)
        )
        finishOnce()
    }

    val t = progress.value
    val exitRaw = ((t - 0.72f) / 0.28f).coerceIn(0f, 1f)
    val exitEased = FastOutSlowInEasing.transform(exitRaw)
    LaunchedEffect(exitEased) {
        onRevealProgress(exitEased)
    }

    val overlayAlpha = (1f - exitEased).coerceIn(0f, 1f)
    val emblemP = (t / 0.42f).coerceIn(0f, 1f)
    val emblemBack = easeOutBack(emblemP)
    val emblemAlpha = easeOutCubic((t / 0.22f).coerceIn(0f, 1f))
    val emblemScale = (0.66f + 0.34f * emblemBack) * (1f + 0.08f * exitEased)
    val emblemLiftY = (16f * (1f - easeOutCubic(emblemP))).dp

    val titleP = easeOutCubic(((t - 0.18f) / 0.30f).coerceIn(0f, 1f))
    val barP = easeOutCubic(((t - 0.26f) / 0.30f).coerceIn(0f, 1f))
    val subP = easeOutCubic(((t - 0.34f) / 0.26f).coerceIn(0f, 1f))
    val bloomP = easeOutCubic((t / 0.44f).coerceIn(0f, 1f))

    val sweepP = ((t - 0.28f) / 0.38f).coerceIn(0f, 1f)
    val ring1P = ((t - 0.08f) / 0.64f).coerceIn(0f, 1f)
    val ring2P = ((t - 0.20f) / 0.62f).coerceIn(0f, 1f)

    val isOled = theme.isOledBlack
    val baseCanvas = if (isOled) Color(0xFF000000) else if (glassOn) Color(0xFF07090F) else Color(0xFF0B0D12)
    val glowPrimary = if (isOled) Color(0xFFA1A1AA) else theme.primaryAccent
    val glowHover = if (isOled) Color(0xFFE4E4E7) else theme.accentHover
    val medallionShape = RoundedCornerShape(16.dp)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = overlayAlpha }
            .background(baseCanvas)
            .clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() }
            ) { finishOnce() },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val minDim = size.minDimension
            val center = Offset(size.width * 0.5f, size.height * 0.46f)

            if (glassOn) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            glowPrimary.copy(alpha = (if (isOled) 0.08f else 0.20f) * bloomP),
                            Color.Transparent
                        ),
                        center = Offset(size.width * 0.16f, size.height * 0.14f),
                        radius = minDim * 0.85f
                    ),
                    radius = minDim * 0.85f,
                    center = Offset(size.width * 0.16f, size.height * 0.14f)
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            glowHover.copy(alpha = (if (isOled) 0.055f else 0.14f) * bloomP),
                            Color.Transparent
                        ),
                        center = Offset(size.width * 0.86f, size.height * 0.84f),
                        radius = minDim * 0.78f
                    ),
                    radius = minDim * 0.78f,
                    center = Offset(size.width * 0.86f, size.height * 0.84f)
                )
            }

            // Center hero glow behind emblem
            val heroGlowR = minDim * (0.28f + 0.34f * bloomP)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        glowHover.copy(alpha = (if (isOled) (if (glassOn) 0.14f else 0.10f) else if (glassOn) 0.34f else 0.24f) * bloomP),
                        glowPrimary.copy(alpha = (if (isOled) (if (glassOn) 0.07f else 0.05f) else if (glassOn) 0.16f else 0.10f) * bloomP),
                        Color.Transparent
                    ),
                    center = center,
                    radius = heroGlowR.coerceAtLeast(1f)
                ),
                radius = heroGlowR.coerceAtLeast(1f),
                center = center
            )

            // Concentric pulse rings
            if (ring1P > 0f && ring1P < 1f) {
                val r1 = 56.dp.toPx() + minDim * 0.36f * easeOutCubic(ring1P)
                val a1 = 0.52f * (1f - ring1P).pow(1.4f)
                drawCircle(
                    color = theme.accentHover.copy(alpha = a1),
                    radius = r1,
                    center = center,
                    style = Stroke(width = 2.dp.toPx())
                )
            }
            if (ring2P > 0f && ring2P < 1f) {
                val r2 = 56.dp.toPx() + minDim * 0.30f * easeOutCubic(ring2P)
                val a2 = 0.40f * (1f - ring2P).pow(1.4f)
                drawCircle(
                    color = theme.primaryAccent.copy(alpha = a2),
                    radius = r2,
                    center = center,
                    style = Stroke(width = 1.5.dp.toPx())
                )
            }
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.offset(y = (-14).dp)
        ) {
            // Hero Logo Medallion
            EmaHeroMedallion(
                theme = theme,
                glassOn = glassOn,
                size = 108.dp,
                sweepProgress = sweepP,
                modifier = Modifier
                    .offset(y = emblemLiftY)
                    .graphicsLayer {
                        scaleX = emblemScale
                        scaleY = emblemScale
                        alpha = emblemAlpha
                    }
            )

            Spacer(Modifier.height(22.dp))

            // Wordmark
            Text(
                text = "E-MA",
                color = AniColors.TextPrimary,
                fontSize = 28.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = (3f + 4f * titleP).sp,
                modifier = Modifier
                    .offset(y = (10f * (1f - titleP)).dp)
                    .graphicsLayer { alpha = titleP }
            )

            Spacer(Modifier.height(10.dp))

            // Symmetric expanding accent shimmer bar
            Box(
                modifier = Modifier
                    .width((108f * barP).dp)
                    .height(2.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(
                                Color.Transparent,
                                theme.accentHover,
                                Color.Transparent
                            )
                        )
                    )
            )

            Spacer(Modifier.height(12.dp))

            // Tagline + version badge
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .offset(y = (6f * (1f - subP)).dp)
                    .graphicsLayer { alpha = subP }
            ) {
                Text(
                    text = if (isArabic) "أنمي · أفلام · مسلسلات" else "ANIME · MOVIES · SERIES",
                    color = AniColors.TextSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = if (isArabic) 0.sp else 2.4.sp
                )
                Text(
                    text = "v${BuildConfig.VERSION_NAME}",
                    color = theme.accentHover,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(AniRadii.Tile))
                        .background(theme.primaryAccent.copy(alpha = 0.14f))
                        .border(0.75.dp, theme.primaryAccent.copy(alpha = 0.35f), RoundedCornerShape(AniRadii.Tile))
                        .padding(horizontal = 10.dp, vertical = 3.dp)
                )
            }
        }
    }
}
