package com.anigui.app

import com.anigui.app.data.AnimeSearchResult
import com.anigui.app.data.DiscoverCursor
import com.anigui.app.data.DiscoveryCategory
import com.anigui.app.data.MediaFilter
import com.anigui.app.data.MediaKind
import com.anigui.app.data.SearchFilters
import com.anigui.app.state.NavBackEntry
import com.anigui.app.ui.GridScrollPos
import com.anigui.app.ui.ScrollPositionStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationScrollPreservationTest {

    @Test
    fun scrollPositionStorePreservesAndIsolatesPerSessionKeys() {
        val store = ScrollPositionStore()
        store.saveGrid("expanded:2", GridScrollPos(index = 14, offset = 180))
        store.saveGrid("search:3", GridScrollPos(index = 6, offset = 42))
        store.saveColumn("discover_root:All", 920)

        assertEquals(GridScrollPos(14, 180), store.getGrid("expanded:2"))
        assertEquals(GridScrollPos(6, 42), store.getGrid("search:3"))
        assertEquals(920, store.getColumn("discover_root:All"))

        // Fresh category/search session keys start cleanly at 0
        assertEquals(GridScrollPos(0, 0), store.getGrid("expanded:4"))
        assertEquals(0, store.getColumn("details:5"))

        // Negative values are clamped safely
        store.saveGrid("expanded:2", GridScrollPos(index = -3, offset = -10))
        store.saveColumn("discover_root:All", -50)
        assertEquals(GridScrollPos(0, 0), store.getGrid("expanded:2"))
        assertEquals(0, store.getColumn("discover_root:All"))

        store.clear()
        assertEquals(GridScrollPos(0, 0), store.getGrid("search:3"))
        assertEquals(0, store.getColumn("discover_root:All"))
    }

    @Test
    fun searchBackEntryRetainsExpandedDiscoveryStateAndPagination() {
        val trendingItems = listOf(
            AnimeSearchResult("1::", "1", title = "Cowboy Bebop"),
            AnimeSearchResult("21::", "21", title = "One Piece")
        )
        val entry = NavBackEntry.Search(
            query = "",
            filters = SearchFilters(mediaType = MediaFilter.All),
            results = emptyList(),
            rawResults = emptyList(),
            hasMore = false,
            cursor = DiscoverCursor(),
            openedFromDetails = false,
            discoverKind = MediaKind.Anime,
            completedSearchQuery = "",
            completedSearchFilter = MediaFilter.All,
            searchScrollSessionId = 2L,
            expandedDiscovery = DiscoveryCategory.Trending,
            expandedDiscoveryKind = MediaKind.Anime,
            expandedDiscoveryItems = trendingItems,
            expandedDiscoveryPage = 3,
            expandedDiscoveryHasMore = true,
            expandedDiscoverySessionId = 7L
        )

        assertEquals(DiscoveryCategory.Trending, entry.expandedDiscovery)
        assertEquals(MediaKind.Anime, entry.expandedDiscoveryKind)
        assertEquals(2, entry.expandedDiscoveryItems.size)
        assertEquals(3, entry.expandedDiscoveryPage)
        assertTrue(entry.expandedDiscoveryHasMore)
        assertEquals(7L, entry.expandedDiscoverySessionId)
    }
}
