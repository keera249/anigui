package com.anigui.app.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import java.util.concurrent.ConcurrentHashMap

/**
 * Plain integer scroll coordinates for a [LazyGridState].
 */
data class GridScrollPos(
    val index: Int = 0,
    val offset: Int = 0
)

/**
 * Thread-safe in-memory store for preserving grid and column scroll offsets
 * across navigation transitions (e.g., Discover -> Details -> Back) and tab switches.
 * Holds only plain integer coordinates so scrolling never triggers extra recompositions.
 */
class ScrollPositionStore {
    private val gridPositions = ConcurrentHashMap<String, GridScrollPos>()
    private val columnPositions = ConcurrentHashMap<String, Int>()

    fun getGrid(key: String): GridScrollPos = gridPositions[key] ?: GridScrollPos()

    fun saveGrid(key: String, pos: GridScrollPos) {
        if (key.isBlank()) return
        gridPositions[key] = GridScrollPos(
            index = pos.index.coerceAtLeast(0),
            offset = pos.offset.coerceAtLeast(0)
        )
    }

    fun getColumn(key: String): Int = columnPositions[key] ?: 0

    fun saveColumn(key: String, value: Int) {
        if (key.isBlank()) return
        columnPositions[key] = value.coerceAtLeast(0)
    }

    fun clear() {
        gridPositions.clear()
        columnPositions.clear()
    }
}

val LocalScrollPositionStore = staticCompositionLocalOf { ScrollPositionStore() }

/**
 * Creates a [LazyGridState] initialized immediately at any previously saved scroll position
 * for [key], and persists updates whenever scrolling settles or the composable disposes.
 */
@Composable
fun rememberPreservedLazyGridState(key: String): LazyGridState {
    val store = LocalScrollPositionStore.current
    val state = remember(key, store) {
        val saved = store.getGrid(key)
        LazyGridState(
            firstVisibleItemIndex = saved.index,
            firstVisibleItemScrollOffset = saved.offset
        )
    }

    LaunchedEffect(key, state, store) {
        snapshotFlow { state.isScrollInProgress }
            .distinctUntilChanged()
            .filter { !it }
            .collect {
                store.saveGrid(
                    key,
                    GridScrollPos(
                        index = state.firstVisibleItemIndex,
                        offset = state.firstVisibleItemScrollOffset
                    )
                )
            }
    }

    DisposableEffect(key, state, store) {
        onDispose {
            store.saveGrid(
                key,
                GridScrollPos(
                    index = state.firstVisibleItemIndex,
                    offset = state.firstVisibleItemScrollOffset
                )
            )
        }
    }

    return state
}

/**
 * Creates a [ScrollState] initialized immediately at any previously saved offset for [key],
 * and persists updates whenever scrolling settles or the composable disposes.
 */
@Composable
fun rememberPreservedScrollState(key: String): ScrollState {
    val store = LocalScrollPositionStore.current
    val state = remember(key, store) {
        ScrollState(initial = store.getColumn(key))
    }

    LaunchedEffect(key, state, store) {
        snapshotFlow { state.isScrollInProgress }
            .distinctUntilChanged()
            .filter { !it }
            .collect {
                store.saveColumn(key, state.value)
            }
    }

    DisposableEffect(key, state, store) {
        onDispose {
            store.saveColumn(key, state.value)
        }
    }

    return state
}
