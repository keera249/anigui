package com.anigui.app.widget

import androidx.compose.ui.graphics.toArgb
import com.anigui.app.data.AnimeSearchResult
import com.anigui.app.data.AppLanguage
import com.anigui.app.data.AppTheme
import com.anigui.app.data.HiddenCwEntry
import com.anigui.app.data.LibraryState
import com.anigui.app.data.MediaKind
import com.anigui.app.data.NextEpisodeInfo
import com.anigui.app.data.ResumeInfo
import com.anigui.app.data.StatusList
import com.anigui.app.data.WatchHistoryEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetSnapshotManagerTest {

    @Test
    fun `snapshot json roundtrip preserves fields and items`() {
        val original = WidgetSnapshot(
            signedIn = true,
            themeId = AppTheme.Cyan.id,
            isArabic = true,
            updatedAt = 1734000000L,
            items = listOf(
                WidgetCwItem(
                    anilistId = "21",
                    animeId = "21:one-piece:21",
                    epNo = "1122",
                    title = "One Piece",
                    mediaKind = MediaKind.Anime,
                    coverUrl = "https://example.com/op.jpg",
                    posSecs = 860.0,
                    durationSecs = 1440.0,
                    posStr = "14:20",
                    durStr = "24:00",
                    hasResume = true,
                    timestamp = 1734000000L
                )
            )
        )
        val parsed = WidgetSnapshot.fromJson(original.toJson())
        assertEquals(original.signedIn, parsed.signedIn)
        assertEquals(original.themeId, parsed.themeId)
        assertEquals(original.isArabic, parsed.isArabic)
        assertEquals(original.updatedAt, parsed.updatedAt)
        assertEquals(1, parsed.items.size)
        assertEquals("14:20 / 24:00", parsed.items[0].timestampLabel(true))
        assertEquals("الحلقة 1122", parsed.items[0].episodeLabel(true))
        assertEquals("Ep 1122", parsed.items[0].episodeLabel(false))
    }

    @Test
    fun `buildSnapshotFromState caps at 6 and excludes cwHidden and finished movies`() {
        val history = listOf(
            WatchHistoryEntry(
                epNo = "1",
                anilistId = "mv_tt1234567",
                title = "Finished Movie",
                timestamp = 5000L,
                resume = null
            ),
            WatchHistoryEntry(
                epNo = "5",
                anilistId = "100",
                title = "Hidden Show",
                timestamp = 4000L,
                resume = ResumeInfo(posSecs = 120.0, durationSecs = 1440.0, savedAt = 4000L, posStr = "02:00")
            ),
            WatchHistoryEntry(
                epNo = "2",
                anilistId = "101",
                title = "Show A",
                timestamp = 3000L,
                resume = ResumeInfo(posSecs = 300.0, durationSecs = 1440.0, savedAt = 3000L, posStr = "05:00")
            ),
            WatchHistoryEntry(
                epNo = "S01E03",
                anilistId = "tv_tt9999999",
                title = "Series B",
                timestamp = 2000L,
                resume = ResumeInfo(posSecs = 600.0, durationSecs = 2700.0, savedAt = 2000L, posStr = "10:00")
            ),
            WatchHistoryEntry(
                epNo = "1",
                anilistId = "mv_tt7654321",
                title = "In Progress Movie",
                timestamp = 1500L,
                resume = ResumeInfo(posSecs = 900.0, durationSecs = 6600.0, savedAt = 1500L, posStr = "15:00")
            ),
            WatchHistoryEntry(
                epNo = "9",
                anilistId = "104",
                title = "Show D",
                timestamp = 1000L,
                resume = null
            ),
            WatchHistoryEntry(
                epNo = "10",
                anilistId = "105",
                title = "Show E",
                timestamp = 900L,
                resume = null
            ),
            WatchHistoryEntry(
                epNo = "11",
                anilistId = "106",
                title = "Show F",
                timestamp = 800L,
                resume = null
            ),
            WatchHistoryEntry(
                epNo = "12",
                anilistId = "107",
                title = "Show G (Overflow)",
                timestamp = 700L,
                resume = null
            )
        )
        val cwHidden = mapOf(
            "100" to HiddenCwEntry(epNo = "5", historyTimestamp = 4000L, hiddenAt = 4100L)
        )
        val lib = LibraryState(
            catalog = mapOf(
                "101" to AnimeSearchResult(animeId = "101::", anilistId = "101", title = "Show A", coverUrl = "https://img/a.jpg")
            )
        )

        val snap = WidgetSnapshotManager.buildSnapshotFromState(
            signedIn = true,
            theme = AppTheme.Purple,
            language = AppLanguage.Arabic,
            history = history,
            cwHidden = cwHidden,
            library = lib
        )

        assertTrue(snap.signedIn)
        assertEquals(AppTheme.Purple.id, snap.themeId)
        assertEquals(6, snap.items.size)
        assertEquals(listOf("101", "tv_tt9999999", "mv_tt7654321", "104", "105", "106"), snap.items.map { it.anilistId })
        assertEquals("فيلم", snap.items[2].episodeLabel(true))
        assertEquals("S01E03", snap.items[1].episodeLabel(true))
    }

    @Test
    fun `signed out state yields empty widget snapshot`() {
        val snap = WidgetSnapshotManager.buildSnapshotFromState(
            signedIn = false,
            theme = AppTheme.Gold,
            language = AppLanguage.English,
            history = listOf(WatchHistoryEntry("1", "101", "Test", 1000L, null)),
            cwHidden = emptyMap(),
            library = LibraryState()
        )
        assertFalse(snap.signedIn)
        assertTrue(snap.items.isEmpty())
        assertFalse(snap.isArabic)
    }

    @Test
    fun `all themes produce distinct widget palettes`() {
        val accents = AppTheme.entries.map { WidgetThemePalette.fromTheme(it).accent }.toSet()
        val surfaces = AppTheme.entries.map { WidgetThemePalette.fromTheme(it).surfaceDrawableRes }.toSet()
        val capsules = AppTheme.entries.map { WidgetThemePalette.fromTheme(it).capsuleDrawableRes }.toSet()
        val borders = AppTheme.entries.map { WidgetThemePalette.fromTheme(it).posterBorderDrawableRes }.toSet()
        assertEquals(AppTheme.entries.size, accents.size)
        assertEquals(AppTheme.entries.size, surfaces.size)
        assertEquals(AppTheme.entries.size, capsules.size)
        assertEquals(AppTheme.entries.size, borders.size)
        for (theme in AppTheme.entries) {
            val palette = WidgetThemePalette.fromTheme(theme)
            assertEquals(theme.primaryAccent.toArgb(), palette.accent)
            assertEquals(theme.logoDrawableRes, palette.logoDrawableRes)
        }
        assertEquals(AppTheme.Obsidian, AppTheme.entries.first())
        assertEquals(AppTheme.Obsidian, AppTheme.fromId(null))
        assertEquals(AppTheme.Obsidian, AppTheme.fromId("obsidian"))
        assertEquals(AppTheme.Obsidian, AppTheme.fromId("black"))
        val obsidianPalette = WidgetThemePalette.fromTheme(AppTheme.Obsidian)
        assertEquals(0xFF000000.toInt(), obsidianPalette.bgCanvas)
        assertEquals(0xFF09090B.toInt(), obsidianPalette.onAccent)
    }

    @Test
    fun `smart highlight selects soonest airing episode and falls back to plan to watch`() {
        val now = 1_734_000_000L
        val lib = LibraryState(
            statusLists = listOf(
                StatusList(id = "watching", name = "Watching", items = listOf("10", "20")),
                StatusList(id = "completed", name = "Completed", items = listOf("30")),
                StatusList(id = "plan_to_watch", name = "Plan to Watch", items = listOf("40"))
            ),
            catalog = mapOf(
                "10" to AnimeSearchResult("10::", "10", title = "Later Show", coverUrl = "https://img/10.jpg"),
                "20" to AnimeSearchResult("20::", "20", title = "Sooner Show", coverUrl = "https://img/20.jpg"),
                "30" to AnimeSearchResult("30::", "30", title = "Completed Show", coverUrl = "https://img/30.jpg"),
                "40" to AnimeSearchResult("40::", "40", title = "PTW Pick", seasonYear = 2024, coverUrl = "https://img/40.jpg")
            )
        )
        val nextMap = mapOf(
            "10" to NextEpisodeInfo("10", MediaKind.Anime, "Later Show", episodeNumber = 8, airingAtUnix = now + 7200L),
            "20" to NextEpisodeInfo("20", MediaKind.Anime, "Sooner Show", episodeNumber = 4, airingAtUnix = now + 1800L),
            "30" to NextEpisodeInfo("30", MediaKind.Anime, "Completed Show", episodeNumber = 12, airingAtUnix = now + 600L)
        )

        val snapWithAiring = WidgetSnapshotManager.buildSnapshotFromState(
            signedIn = true,
            theme = AppTheme.Cyan,
            language = AppLanguage.Arabic,
            history = emptyList(),
            cwHidden = emptyMap(),
            library = lib,
            nextEpisodeMap = nextMap,
            nowUnixSec = now
        )
        val hlAiring = snapWithAiring.activeSmartHighlight(now)
        assertNotNull(hlAiring)
        assertEquals("20", hlAiring?.anilistId)
        assertTrue(hlAiring?.isAiring == true)
        assertEquals(1, snapWithAiring.ptwItems.size)
        assertEquals("40", snapWithAiring.ptwItems[0].anilistId)

        // JSON roundtrip preserves airingHighlight and ptwItems
        val roundtrip = WidgetSnapshot.fromJson(snapWithAiring.toJson())
        assertEquals("20", roundtrip.airingHighlight?.anilistId)
        assertEquals(1, roundtrip.ptwItems.size)
        assertEquals("40", roundtrip.ptwItems[0].anilistId)

        // When no airing episode exists, falls back to Plan to Watch item
        val snapPtwOnly = WidgetSnapshotManager.buildSnapshotFromState(
            signedIn = true,
            theme = AppTheme.Emerald,
            language = AppLanguage.Arabic,
            history = emptyList(),
            cwHidden = emptyMap(),
            library = lib,
            nextEpisodeMap = emptyMap(),
            nowUnixSec = now
        )
        assertNull(snapPtwOnly.airingHighlight)
        val hlPtw = snapPtwOnly.activeSmartHighlight(now)
        assertNotNull(hlPtw)
        assertEquals("40", hlPtw?.anilistId)
        assertFalse(hlPtw?.isAiring == true)
    }
}
