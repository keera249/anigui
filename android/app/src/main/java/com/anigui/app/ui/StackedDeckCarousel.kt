package com.anigui.app.ui

import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Reusable horizontal shelf that renders an iOS App Switcher-style overlapping stacked deck
 * when `items.size >= 3` (with GPU-accelerated `graphicsLayer` scale, z-ordering, spring snap,
 * and active dot/counter indicator) and falls back to a clean horizontal `LazyRow` for 1–2 items.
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

    if (items.size < 3) {
        LazyRow(
            modifier = modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            itemsIndexed(items, key = { idx, item -> key(idx, item) }) { _, item ->
                itemContent(
                    item,
                    smallRowCardWidth,
                    Modifier,
                    Modifier,
                    true
                ) { onFocusedItemClick(item) }
            }
        }
        return
    }

    val pagerState = rememberPagerState(initialPage = 0, pageCount = { items.size })
    val scope = rememberCoroutineScope()
    val theme = LocalAppTheme.current
    val glassOn = LocalLiquidGlassEnabled.current
    val dirSign = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
    val cardShape = RoundedCornerShape(AniRadii.Card)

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

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val sidePadding = ((maxWidth - cardWidth) / 2f).coerceAtLeast(16.dp)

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
                            color = Color(0xFF07090F).copy(alpha = dimAlpha),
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
