package com.anigui.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * GPU-composited tactile card press feedback (`scale 0.96` + subtle theme-accent border glow).
 */
fun Modifier.tactileCardPress(
    interactionSource: MutableInteractionSource,
    shape: Shape = RoundedCornerShape(AniRadii.Card),
    enabled: Boolean = true
): Modifier = composed {
    val motionEnabled = LocalLiquidGlassMotionEnabled.current
    val theme = LocalAppTheme.current
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (enabled && pressed && motionEnabled) 0.96f else 1f,
        animationSpec = if (motionEnabled) {
            spring(dampingRatio = 0.62f, stiffness = 520f)
        } else {
            tween(0)
        },
        label = "tactile_card_press_scale"
    )
    val pressGlow by animateFloatAsState(
        targetValue = if (enabled && pressed) 1f else 0f,
        animationSpec = tween(durationMillis = if (motionEnabled) 90 else 0),
        label = "tactile_card_press_glow"
    )

    this
        .graphicsLayer {
            scaleX = pressScale
            scaleY = pressScale
            this.shape = shape
            clip = false
        }
        .drawWithContent {
            drawContent()
            if (pressGlow > 0.01f) {
                val cornerPx = AniRadii.Card.toPx()
                drawRoundRect(
                    color = theme.primaryAccent.copy(alpha = 0.12f * pressGlow),
                    cornerRadius = CornerRadius(cornerPx, cornerPx)
                )
                drawRoundRect(
                    color = theme.accentHover.copy(alpha = 0.85f * pressGlow),
                    cornerRadius = CornerRadius(cornerPx, cornerPx),
                    style = Stroke(width = 1.6.dp.toPx())
                )
            }
        }
}

private data class TabletScrollDynamics(
    val leanAnim: Animatable<Float, AnimationVector1D>,
    val overscrollAnim: Animatable<Float, AnimationVector1D>,
    val connection: NestedScrollConnection
)

@Composable
private fun rememberTabletScrollDynamics(
    listState: LazyListState,
    motionEnabled: Boolean,
    maxOverscrollPx: Float
): TabletScrollDynamics {
    val scope = rememberCoroutineScope()
    val leanAnim = remember { Animatable(0f) }
    val overscrollAnim = remember { Animatable(0f) }

    LaunchedEffect(listState.isScrollInProgress, motionEnabled) {
        if (!motionEnabled) {
            leanAnim.snapTo(0f)
            overscrollAnim.snapTo(0f)
        } else if (!listState.isScrollInProgress) {
            launch {
                leanAnim.animateTo(
                    0f,
                    animationSpec = spring(dampingRatio = 0.56f, stiffness = 240f)
                )
            }
            launch {
                overscrollAnim.animateTo(
                    0f,
                    animationSpec = spring(dampingRatio = 0.50f, stiffness = 280f)
                )
            }
        }
    }

    val connection = remember(motionEnabled, maxOverscrollPx) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (!motionEnabled) return Offset.Zero
                if (source == NestedScrollSource.UserInput && abs(available.x) > 0.25f) {
                    val targetLean = (-available.x * 0.30f).coerceIn(-11f, 11f)
                    scope.launch {
                        leanAnim.snapTo(leanAnim.value * 0.68f + targetLean * 0.32f)
                    }
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                if (!motionEnabled) return Offset.Zero
                if (source == NestedScrollSource.UserInput && abs(available.x) > 0.5f) {
                    scope.launch {
                        val next = (overscrollAnim.value + available.x * 0.32f)
                            .coerceIn(-maxOverscrollPx, maxOverscrollPx)
                        overscrollAnim.snapTo(next)
                    }
                }
                return Offset.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (!motionEnabled) return Velocity.Zero
                if (abs(available.x) > 120f && abs(overscrollAnim.value) < maxOverscrollPx * 0.5f) {
                    val kick = (available.x * 0.012f).coerceIn(
                        -maxOverscrollPx * 0.7f,
                        maxOverscrollPx * 0.7f
                    )
                    overscrollAnim.snapTo(kick)
                }
                scope.launch {
                    leanAnim.animateTo(
                        0f,
                        animationSpec = spring(dampingRatio = 0.56f, stiffness = 240f)
                    )
                }
                scope.launch {
                    overscrollAnim.animateTo(
                        0f,
                        animationSpec = spring(dampingRatio = 0.50f, stiffness = 280f)
                    )
                }
                return Velocity.Zero
            }
        }
    }

    return remember(leanAnim, overscrollAnim, connection) {
        TabletScrollDynamics(leanAnim, overscrollAnim, connection)
    }
}

/**
 * Reusable horizontal shelf that renders an iOS App Switcher-style overlapping stacked deck
 * when `items.size >= 3` on phones, and a GPU-composited velocity-skew + elastic-overscroll
 * carousel on wide tablet viewports (with tactile press feedback everywhere).
 */
@Composable
fun <T> StackedDeckCarousel(
    items: List<T>,
    key: (Int, T) -> Any,
    cardWidth: Dp = 172.dp,
    smallRowCardWidth: Dp = cardWidth,
    modifier: Modifier = Modifier,
    onFocusedItemClick: (T) -> Unit,
    itemContent: @Composable (
        item: T,
        width: Dp,
        deckModifier: Modifier,
        overlayModifier: Modifier,
        isFocused: Boolean,
        onCardClick: () -> Unit
    ) -> Unit
) {
    if (items.isEmpty()) return

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val wideTablet = maxWidth >= 600.dp
        val theme = LocalAppTheme.current
        val glassOn = LocalLiquidGlassEnabled.current
        val motionEnabled = LocalLiquidGlassMotionEnabled.current
        val dirSign = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
        val density = LocalDensity.current
        val maxOverscrollPx = with(density) { 34.dp.toPx() }
        val cardShape = RoundedCornerShape(AniRadii.Card)

        if (items.size < 3) {
            val smallListState = rememberLazyListState()
            val smallDynamics = rememberTabletScrollDynamics(
                listState = smallListState,
                motionEnabled = motionEnabled,
                maxOverscrollPx = maxOverscrollPx
            )
            LazyRow(
                state = smallListState,
                modifier = Modifier
                    .fillMaxWidth()
                    .nestedScroll(smallDynamics.connection),
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                itemsIndexed(items, key = { idx, item -> key(idx, item) }) { _, item ->
                    val smallDeckModifier = if (motionEnabled) {
                        Modifier.graphicsLayer {
                            val leanDeg = smallDynamics.leanAnim.value
                            val overscrollPx = smallDynamics.overscrollAnim.value
                            val stretch = (abs(overscrollPx) / maxOverscrollPx).coerceIn(0f, 1f)
                            scaleX = 1f + 0.03f * stretch
                            translationX = overscrollPx * 0.7f
                            rotationY = (dirSign * leanDeg * 0.75f).coerceIn(-10f, 10f)
                            cameraDistance = 14f * density.density
                        }
                    } else {
                        Modifier
                    }
                    Box(modifier = Modifier.padding(vertical = 4.dp)) {
                        itemContent(
                            item,
                            if (wideTablet) cardWidth else smallRowCardWidth,
                            smallDeckModifier,
                            Modifier,
                            true
                        ) { onFocusedItemClick(item) }
                    }
                }
            }
            return@BoxWithConstraints
        }

        if (wideTablet) {
            val listState = rememberLazyListState()
            val dynamics = rememberTabletScrollDynamics(
                listState = listState,
                motionEnabled = motionEnabled,
                maxOverscrollPx = maxOverscrollPx
            )
            LazyRow(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .nestedScroll(dynamics.connection),
                contentPadding = PaddingValues(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                itemsIndexed(items, key = { idx, item -> key(idx, item) }) { idx, item ->
                    val tabletDeckModifier = Modifier.graphicsLayer {
                        val layoutInfo = listState.layoutInfo
                        val itemInfo = layoutInfo.visibleItemsInfo.firstOrNull { it.index == idx }
                        val viewportCenter =
                            (layoutInfo.viewportStartOffset + layoutInfo.viewportEndOffset) / 2f
                        val viewportHalf =
                            ((layoutInfo.viewportEndOffset - layoutInfo.viewportStartOffset) / 2f)
                                .coerceAtLeast(1f)
                        val signedNorm = if (itemInfo != null) {
                            val itemCenter = itemInfo.offset + itemInfo.size / 2f
                            ((itemCenter - viewportCenter) / viewportHalf).coerceIn(-1.25f, 1.25f)
                        } else {
                            0f
                        }
                        val focusAmount = (1f - abs(signedNorm) * 0.92f).coerceIn(0f, 1f)

                        if (motionEnabled) {
                            val leanDeg = dynamics.leanAnim.value
                            val overscrollPx = dynamics.overscrollAnim.value
                            val scrollEnergy = (abs(leanDeg) / 11f).coerceIn(0f, 1f)
                            val stretchFactor = (abs(overscrollPx) / maxOverscrollPx).coerceIn(0f, 1f)
                            val baseScale = 0.915f + 0.105f * focusAmount

                            scaleX = (baseScale - 0.018f * scrollEnergy) * (1f + 0.04f * stretchFactor)
                            scaleY = baseScale - 0.018f * scrollEnergy
                            translationX =
                                overscrollPx * (0.45f + 0.55f * (1f - abs(signedNorm).coerceIn(0f, 1f)))
                            translationY =
                                (1f - focusAmount) * 9.dp.toPx() -
                                    focusAmount * 3.dp.toPx() +
                                    scrollEnergy * 2.dp.toPx()
                            rotationY =
                                ((-dirSign * signedNorm * 7.0f) + (dirSign * leanDeg)).coerceIn(-16f, 16f)
                            rotationZ = (dirSign * leanDeg * 0.14f).coerceIn(-2.0f, 2.0f)
                            cameraDistance = 12f * density.density
                            alpha = (0.82f + 0.18f * focusAmount).coerceIn(0.80f, 1f)
                        } else {
                            alpha = 1f
                        }

                        shape = cardShape
                        clip = false
                        shadowElevation = (2f + 14f * focusAmount).dp.toPx()
                        if (focusAmount > 0.15f) {
                            ambientShadowColor = theme.primaryAccent.copy(
                                alpha = (if (glassOn) 0.48f else 0.28f) * focusAmount
                            )
                            spotShadowColor = theme.primaryAccent.copy(
                                alpha = (if (glassOn) 0.64f else 0.40f) * focusAmount
                            )
                        } else {
                            ambientShadowColor = Color.Black
                            spotShadowColor = Color.Black
                        }
                    }

                    val tabletOverlayModifier = Modifier.drawWithContent {
                        drawContent()
                        val layoutInfo = listState.layoutInfo
                        val itemInfo = layoutInfo.visibleItemsInfo.firstOrNull { it.index == idx }
                        val viewportCenter =
                            (layoutInfo.viewportStartOffset + layoutInfo.viewportEndOffset) / 2f
                        val viewportHalf =
                            ((layoutInfo.viewportEndOffset - layoutInfo.viewportStartOffset) / 2f)
                                .coerceAtLeast(1f)
                        val signedNorm = if (itemInfo != null) {
                            val itemCenter = itemInfo.offset + itemInfo.size / 2f
                            ((itemCenter - viewportCenter) / viewportHalf).coerceIn(-1.25f, 1.25f)
                        } else {
                            0f
                        }
                        val focusAmount = (1f - abs(signedNorm) * 0.92f).coerceIn(0f, 1f)
                        val scrollEnergy = if (motionEnabled) {
                            (abs(dynamics.leanAnim.value) / 11f).coerceIn(0f, 1f)
                        } else {
                            0f
                        }
                        val cornerPx = AniRadii.Card.toPx()

                        val edgeDim = (0.18f * (1f - focusAmount)).coerceIn(0f, 0.20f)
                        if (edgeDim > 0.005f) {
                            drawRoundRect(
                                color = (if (theme.isOledBlack) Color(0xFF000000) else Color(0xFF07090F)).copy(alpha = edgeDim),
                                cornerRadius = CornerRadius(cornerPx, cornerPx)
                            )
                        }
                        val rimBoost = (focusAmount + 0.25f * scrollEnergy).coerceIn(0f, 1f)
                        if (rimBoost > 0.30f) {
                            val rimAlpha = ((rimBoost - 0.30f) / 0.70f).coerceIn(0f, 1f)
                            val strokePx = (1.45f * rimAlpha).dp.toPx()
                            if (glassOn) {
                                drawRoundRect(
                                    brush = Brush.verticalGradient(
                                        colors = listOf(
                                            Color.White.copy(alpha = 0.14f * rimAlpha),
                                            Color.Transparent
                                        ),
                                        startY = 0f,
                                        endY = size.height * 0.24f
                                    ),
                                    cornerRadius = CornerRadius(cornerPx, cornerPx)
                                )
                            }
                            drawRoundRect(
                                color = theme.accentHover.copy(alpha = 0.62f * rimAlpha),
                                cornerRadius = CornerRadius(cornerPx, cornerPx),
                                style = Stroke(width = strokePx)
                            )
                        }
                    }

                    Box(
                        modifier = Modifier.padding(vertical = 10.dp)
                    ) {
                        itemContent(
                            item,
                            cardWidth,
                            tabletDeckModifier,
                            tabletOverlayModifier,
                            true
                        ) { onFocusedItemClick(item) }
                    }
                }
            }
            return@BoxWithConstraints
        }

        val pagerState = rememberPagerState(initialPage = 0, pageCount = { items.size })
        val scope = rememberCoroutineScope()

        LaunchedEffect(items.size) {
            if (items.isNotEmpty() && pagerState.currentPage >= items.size) {
                pagerState.scrollToPage((items.size - 1).coerceAtLeast(0))
            }
        }

        val flingBehavior = PagerDefaults.flingBehavior(
            state = pagerState,
            pagerSnapDistance = PagerSnapDistance.atMost(2),
            snapAnimationSpec = spring(
                dampingRatio = 0.80f,
                stiffness = 380f
            )
        )

        val sidePadding = ((maxWidth - cardWidth) / 2f).coerceAtLeast(16.dp)

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            HorizontalPager(
                state = pagerState,
                pageSize = PageSize.Fixed(cardWidth),
                contentPadding = PaddingValues(horizontal = sidePadding),
                pageSpacing = (-22).dp,
                beyondViewportPageCount = 2,
                flingBehavior = flingBehavior,
                key = { idx -> items.getOrNull(idx)?.let { key(idx, it) } ?: idx },
                modifier = Modifier.fillMaxWidth()
            ) { page ->
                val item = items[page]
                val isFocused by remember(page, pagerState) {
                    derivedStateOf {
                        pagerState.currentPage == page && abs(pagerState.currentPageOffsetFraction) < 0.35f
                    }
                }
                val zOrder = 10f - abs((pagerState.currentPage - page) + pagerState.currentPageOffsetFraction)

                val deckLayerModifier = Modifier.graphicsLayer {
                    val pageOffset = (pagerState.currentPage - page) + pagerState.currentPageOffsetFraction
                    val absOffset = abs(pageOffset)
                    val primaryDepth = absOffset.coerceIn(0f, 1f)
                    val extraDepth = (absOffset - 1f).coerceIn(0f, 1f)
                    val scale = 1f - 0.11f * primaryDepth - 0.06f * extraDepth
                    val focusAmount = 1f - primaryDepth

                    scaleX = scale
                    scaleY = scale
                    translationX = dirSign * pageOffset.coerceIn(-2f, 2f) * 12.dp.toPx()
                    translationY = absOffset.coerceAtMost(1.5f) * 4.dp.toPx()
                    shape = cardShape
                    clip = false
                    shadowElevation = (3f + 15f * focusAmount).dp.toPx()
                    if (focusAmount > 0.05f) {
                        ambientShadowColor = theme.primaryAccent.copy(
                            alpha = (if (glassOn) 0.55f else 0.32f) * focusAmount
                        )
                        spotShadowColor = theme.primaryAccent.copy(
                            alpha = (if (glassOn) 0.70f else 0.42f) * focusAmount
                        )
                    } else {
                        ambientShadowColor = Color.Black
                        spotShadowColor = Color.Black
                    }
                }

                val overlayModifier = Modifier.drawWithContent {
                    drawContent()
                    val pageOffset = (pagerState.currentPage - page) + pagerState.currentPageOffsetFraction
                    val absOffset = abs(pageOffset)
                    val primaryDepth = absOffset.coerceIn(0f, 1f)
                    val extraDepth = (absOffset - 1f).coerceIn(0f, 1f)
                    val focusAmount = 1f - primaryDepth
                    val cornerPx = AniRadii.Card.toPx()

                    val dimAlpha = (0.34f * primaryDepth + 0.10f * extraDepth).coerceIn(0f, 0.46f)
                    if (dimAlpha > 0.005f) {
                        drawRoundRect(
                            color = (if (theme.isOledBlack) Color(0xFF000000) else Color(0xFF07090F)).copy(alpha = dimAlpha),
                            cornerRadius = CornerRadius(cornerPx, cornerPx)
                        )
                    }

                    if (focusAmount > 0.02f) {
                        val strokePx = (1.6f * focusAmount).dp.toPx()
                        if (glassOn) {
                            drawRoundRect(
                                brush = Brush.verticalGradient(
                                    colors = listOf(
                                        Color.White.copy(alpha = 0.16f * focusAmount),
                                        Color.Transparent
                                    ),
                                    startY = 0f,
                                    endY = size.height * 0.24f
                                ),
                                cornerRadius = CornerRadius(cornerPx, cornerPx)
                            )
                            drawRoundRect(
                                brush = Brush.linearGradient(
                                    colors = listOf(
                                        theme.accentHover.copy(alpha = 0.90f * focusAmount),
                                        theme.primaryAccent.copy(alpha = 0.65f * focusAmount),
                                        Color.White.copy(alpha = 0.22f * focusAmount)
                                    ),
                                    start = Offset.Zero,
                                    end = Offset(size.width, size.height)
                                ),
                                cornerRadius = CornerRadius(cornerPx, cornerPx),
                                style = Stroke(width = strokePx)
                            )
                        } else {
                            drawRoundRect(
                                color = theme.primaryAccent.copy(alpha = 0.88f * focusAmount),
                                cornerRadius = CornerRadius(cornerPx, cornerPx),
                                style = Stroke(width = strokePx)
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .zIndex(zOrder)
                        .padding(vertical = 10.dp)
                ) {
                    itemContent(
                        item,
                        cardWidth,
                        deckLayerModifier,
                        overlayModifier,
                        isFocused
                    ) {
                        if (isFocused) {
                            onFocusedItemClick(item)
                        } else {
                            scope.launch {
                                pagerState.animateScrollToPage(
                                    page,
                                    animationSpec = spring(
                                        dampingRatio = 0.80f,
                                        stiffness = 380f
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }

        // Compact active-card indicator below the stacked deck
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (items.size <= 10) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    for (idx in items.indices) {
                        val active = idx == pagerState.currentPage
                        Box(
                            modifier = Modifier
                                .height(5.dp)
                                .width(if (active) 16.dp else 5.dp)
                                .clip(CircleShape)
                                .background(
                                    if (active) theme.primaryAccent
                                    else AniColors.TextMuted.copy(alpha = 0.45f)
                                )
                                .clickable {
                                    scope.launch {
                                        pagerState.animateScrollToPage(
                                            idx,
                                            animationSpec = spring(
                                                dampingRatio = 0.80f,
                                                stiffness = 380f
                                            )
                                        )
                                    }
                                }
                        )
                    }
                }
            } else {
                StatusPill(
                    text = "${pagerState.currentPage + 1} / ${items.size}",
                    color = theme.primaryAccent
                )
            }
        }
    }
}
