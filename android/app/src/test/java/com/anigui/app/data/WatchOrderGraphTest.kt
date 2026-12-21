package com.anigui.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchOrderGraphTest {
    private fun entry(
        id: String,
        title: String,
        format: String = "TV",
        year: Int? = 2020,
        month: Int = 1,
        rel: String = ""
    ) = FranchiseEntry(
        anilistId = id,
        title = title,
        format = format,
        seasonYear = year,
        startMonth = month,
        relationType = rel
    )

    @Test
    fun mainStoryIntegratesSequelMoviesAndSeparatesSideContent() {
        val entries = listOf(
            entry("101", "Season 1", "TV", 2019, 4),
            entry("102", "Canon Movie", "MOVIE", 2020, 10),
            entry("103", "Season 2", "TV", 2021, 12),
            entry("201", "Side Story OVA", "OVA", 2020, 6, "SIDE_STORY"),
            entry("202", "Season 1 Recap", "MOVIE", 2020, 8, "SUMMARY"),
            entry("203", "Spin-Off Chibi", "ONA", 2022, 1, "SPIN_OFF")
        )
        val edges = listOf(
            FranchiseEdge("101", "102", "SEQUEL"),
            FranchiseEdge("102", "101", "PREQUEL"),
            FranchiseEdge("102", "103", "SEQUEL"),
            FranchiseEdge("103", "102", "PREQUEL"),
            FranchiseEdge("101", "201", "SIDE_STORY"),
            FranchiseEdge("201", "101", "PARENT"),
            FranchiseEdge("101", "202", "SUMMARY"),
            FranchiseEdge("101", "203", "SPIN_OFF")
        )
        val res = WatchOrderBuilder.build(FranchiseGraph(entries, edges), currentId = "102")
        assertEquals(listOf("101", "102", "103"), res.mainStory.map { it.entry.anilistId })
        assertEquals(listOf(1, 2, 3), res.mainStory.map { it.orderNumber })
        assertEquals(listOf("201", "202", "203"), res.sideStories.map { it.entry.anilistId })
        assertEquals(listOf("SIDE_STORY", "SUMMARY", "SPIN_OFF"), res.sideStories.map { it.relationTag })
        // Pure chronological releaseOrder includes canon movie and side stories by date
        assertEquals(
            listOf("101", "201", "202", "102", "103", "203"),
            res.releaseOrder.map { it.anilistId }
        )
    }

    @Test
    fun viewingSideStoryResolvesParentMainChainAndHandlesCycles() {
        val entries = listOf(
            entry("1", "Part A", "TV", 2020),
            entry("2", "Part B", "TV", 2021),
            entry("3", "Side Special", "SPECIAL", 2021, rel = "SIDE_STORY")
        )
        val edges = listOf(
            FranchiseEdge("1", "2", "SEQUEL"),
            // Artificial cycle edge back to 1
            FranchiseEdge("2", "1", "SEQUEL"),
            FranchiseEdge("1", "3", "SIDE_STORY"),
            FranchiseEdge("3", "1", "PARENT")
        )
        val res = WatchOrderBuilder.build(FranchiseGraph(entries, edges), currentId = "3")
        assertEquals(listOf("1", "2"), res.mainStory.map { it.entry.anilistId })
        assertEquals(listOf("3"), res.sideStories.map { it.entry.anilistId })
        assertTrue(res.mainStory.none { it.entry.anilistId == "3" })
    }
}
