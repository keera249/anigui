package com.anigui.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SubtitleParityTest {

    private fun zipOf(entries: List<Pair<String, ByteArray>>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            for ((name, bytes) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    @Test
    fun miruroExtractsFileFieldAndEnglishLabelVariantsAndHoistedVars() {
        val inlineSection =
            """{id:"kiwi",subtitles:[{file:"https:\/\/cdn.example.com\/subs\/forced.vtt",label:"English - Signs/Forced",language:"en"},{file:"https:\/\/cdn.example.com\/subs\/en_us.vtt",label:"English (US)",default:true},{file:"https:\/\/cdn.example.com\/subs\/ar.ass",label:"Arabic",language:"ar"}]}"""
        val resInline = MiruroClient.extractProviderSubtitle(inlineSection, "")
        assertEquals(
            RawSubtitleRef.NativeArabic("https://cdn.example.com/subs/ar.ass"),
            resInline
        )

        val enOnlySection =
            """{id:"kiwi",subtitles:[{file:"https://cdn.example.com/subs/en_cc.vtt",label:"English - CC"}]}"""
        val resEn = MiruroClient.extractProviderSubtitle(enOnlySection, "")
        assertEquals(
            RawSubtitleRef.AutoTranslateEnglish("https://cdn.example.com/subs/en_cc.vtt"),
            resEn
        )

        val hoistedPrefix =
            """var data=[{file:"https://cdn.example.com/wrong.vtt",label:"Arabic"}],a=[{file:"https://cdn.example.com/right_en.vtt",label:"English (US)"}];"""
        val hoistedSection = """{id:"kiwi",subtitles:a}"""
        val resHoisted = MiruroClient.extractProviderSubtitle(hoistedSection, hoistedPrefix)
        assertEquals(
            RawSubtitleRef.AutoTranslateEnglish("https://cdn.example.com/right_en.vtt"),
            resHoisted
        )
    }

    @Test
    fun parseAssCuesPreservesTopCenteredShadedDefaultsAndDedupesLayers() {
        val ass = """
            [Script Info]
            Title: Test
            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            Dialogue: 0,0:00:01.00,0:00:03.00,Top,,0,0,0,,Line on top
            Dialogue: 0,0:00:04.00,0:00:06.00,Centered,,0,0,0,,Centered dialogue
            Dialogue: 0,0:00:07.00,0:00:09.00,Shaded,,0,0,0,,Shaded dialogue
            Dialogue: 0,0:00:10.00,0:00:12.00,Subtitles,,0,0,0,,Subtitles style
            Dialogue: 0,0:00:13.00,0:00:15.00,Defaults,,0,0,0,,Default layer 1
            Dialogue: 1,0:00:13.00,0:00:15.00,Defaults,,0,0,0,,Default layer 1
            Dialogue: 0,0:00:16.00,0:00:18.00,Sign,,0,0,0,,{\pos(320,100)}Episode Title
            Dialogue: 0,0:00:19.00,0:00:21.00,OP,,0,0,0,,Opening lyric
            Dialogue: 0,0:00:22.00,0:00:24.00,Default,,0,0,0,,{\p1}m 0 0 l 100 100
        """.trimIndent()

        val playbackCues = SubtitleEngine.parseTimedCues(ass, dialogueOnlyForSync = false)
        val texts = playbackCues.map { it.text }
        assertTrue(texts.contains("Line on top"))
        assertTrue(texts.contains("Centered dialogue"))
        assertTrue(texts.contains("Shaded dialogue"))
        assertTrue(texts.contains("Subtitles style"))
        assertEquals(1, texts.count { it == "Default layer 1" })
        assertTrue(texts.contains("Episode Title"))
        assertTrue(texts.none { it.contains("m 0 0") })

        val syncCues = SubtitleEngine.parseTimedCues(ass, dialogueOnlyForSync = true)
        val syncTexts = syncCues.map { it.text }
        assertTrue(syncTexts.contains("Line on top"))
        assertTrue(syncTexts.contains("Centered dialogue"))
        assertTrue(syncTexts.none { it == "Episode Title" })
        assertTrue(syncTexts.none { it == "Opening lyric" })
    }

    @Test
    fun parseSrtVttCuesAcceptsIntegerSeconds() {
        val srt = """
            1
            00:01:02 --> 00:01:05
            مرحباً بكم!
        """.trimIndent()
        val cues = SubtitleEngine.parseTimedCues(srt)
        assertEquals(1, cues.size)
        assertEquals(62_000L, cues[0].startMs)
        assertEquals(65_000L, cues[0].endMs)
        assertEquals("مرحباً بكم!", cues[0].text)
    }

    @Test
    fun extractSubPayloadRejectsNonSubtitleTextAndMatchesUnderscoreEpisodeInZip() {
        val htmlError = "<html><body><h1>403 Forbidden - Rate limited by host</h1></body></html>".toByteArray()
        assertNull(SubtitleEngine.extractSubPayload(htmlError, epNum = 5, season = 1))

        val zipBytes = zipOf(
            listOf(
                "Show.S01E04_Arabic.srt" to "1\n00:00:01,000 --> 00:00:02,000\nEp4\n".toByteArray(),
                "Show.S01E05_Arabic.srt" to "1\n00:00:01,000 --> 00:00:02,000\nEp5\n".toByteArray(),
                "Show.S01E06_Arabic.srt" to "1\n00:00:01,000 --> 00:00:02,000\nEp6\n".toByteArray()
            )
        )
        val extracted = SubtitleEngine.extractSubPayload(zipBytes, epNum = 5, season = 1)
        assertNotNull(extracted)
        assertEquals("srt", extracted!!.first)
        assertTrue(extracted.second.contains("Ep5"))
    }

    @Test
    fun syncPlanPreservesBoundaryStraddlingCuesClampsNegativesAndRoundsAss() {
        val srt = """
            1
            00:00:01,000 --> 00:00:03,000
            Early negative

            2
            00:00:59,500 --> 00:01:01,500
            Straddles split
        """.trimIndent()

        val splitPlan = SubtitleEngine.SyncPlan.Split(
            splitMs = 60_000L,
            earlyOffsetMs = -5_000.0,
            lateOffsetMs = 10_000.0
        )
        val shifted = SubtitleEngine.applySyncPlanToSubtitle(srt, "srt", splitPlan)
        val cues = SubtitleEngine.parseTimedCues(shifted)
        // Cue 1 shifted to [-4s, -2s] clamps cleanly to (0, 0), so parseTimedCues drops it instead of flashing 100ms at 00:00
        assertEquals(1, cues.size)
        // Cue 2 starts at 59.5s (< 60s), so both start and end shift by earlyOffset (-5s) -> [54.5s, 56.5s]
        assertEquals(54_500L, cues[0].startMs)
        assertEquals(56_500L, cues[0].endMs)

        // ASS centisecond rounding
        assertEquals("0:00:01.01", SubtitleEngine.formatAssMs(1006L))
    }

    @Test
    fun extractSyncCuesExtendsEndMsOnCloseDuplicates() {
        val srt = """
            1
            00:00:10,000 --> 00:00:12,000
            First

            2
            00:00:10,050 --> 00:00:14,000
            Longer overlap
        """.trimIndent()
        val syncCues = SubtitleEngine.extractSyncCues(srt)
        assertEquals(1, syncCues.size)
        assertEquals(10_000L to 14_000L, syncCues[0])
    }

    @Test
    fun titleEpAndUnwrapVttParity() {
        assertEquals("Attack on Titan" to 2, SubtitleEngine.parseTitleSeason("Attack on Titan Season 2 (25 episodes)"))
        assertEquals(12, SubtitleEngine.parseEpNum("12v2"))
        val (pre, clean, suf) = SubtitleEngine.unwrapVtt("""{\an8}<i>Hello &amp; world</i>""")
        assertEquals("""{\an8}<i>""", pre)
        assertEquals("Hello & world", clean)
        assertEquals("</i>", suf)
    }

    @Test
    fun tx3gSweepLinePreservesOverlappingCues() {
        val samples = MediaMuxerHelper.buildNormalizedTx3gSamples(
            listOf(
                TimedCue(1_000L, 4_000L, "First line"),
                TimedCue(2_000L, 3_000L, "Second line")
            )
        )
        val nonEmpty = samples.filter { it.textBytes != null }
        assertEquals(3, nonEmpty.size)
        assertEquals(1_000L, nonEmpty[0].durationMs)
        assertEquals("First line", String(nonEmpty[0].textBytes!!, Charsets.UTF_8))
        assertEquals(1_000L, nonEmpty[1].durationMs)
        assertEquals("First line\nSecond line", String(nonEmpty[1].textBytes!!, Charsets.UTF_8))
        assertEquals(1_000L, nonEmpty[2].durationMs)
        assertEquals("First line", String(nonEmpty[2].textBytes!!, Charsets.UTF_8))
    }

    @Test
    fun subtitleTitleParserExtractsSeasonPartAndFinalSeasonCleanly() {
        val p1 = SubtitleEngine.parseTitleSeasonPart("Attack on Titan Final Season Part 2")
        assertEquals("Attack on Titan", p1.baseTitle)
        assertEquals(null, p1.seasonNumber)
        assertEquals(2, p1.partNumber)
        assertEquals(true, p1.isFinalSeason)

        val p2 = SubtitleEngine.parseTitleSeasonPart("Jujutsu Kaisen Season 2 2nd Cour")
        assertEquals("Jujutsu Kaisen", p2.baseTitle)
        assertEquals(2, p2.seasonNumber)
        assertEquals(2, p2.partNumber)
        assertEquals(false, p2.isFinalSeason)

        val p3 = SubtitleEngine.parseTitleSeasonPart("Mushoku Tensei: Jobless Reincarnation Season 2 Part 1 (12 episodes)")
        assertEquals("Mushoku Tensei: Jobless Reincarnation", p3.baseTitle)
        assertEquals(2, p3.seasonNumber)
        assertEquals(1, p3.partNumber)
    }

    @Test
    fun subdlFilterStrictlyExcludesWrongSeasonAndConflictingPart() {
        fun entry(release: String, season: Int? = null, sdId: Long = 10L, epFrom: Int? = null, epTo: Int? = null): org.json.JSONObject =
            org.json.JSONObject().apply {
                put("release_name", release)
                put("sd_id", sdId)
                if (season != null) put("season", season)
                if (epFrom != null) put("episode_from", epFrom)
                if (epTo != null) put("episode_to", epTo)
                put("url", "/sub/$release.zip")
            }

        val resMap = mapOf(10L to ("Spy x Family" to ""))
        val wrongS1 = entry("Spy.x.Family.S01.Part.2.1080p", season = 1, epFrom = 1, epTo = 12)
        val wrongPart1 = entry("Spy.x.Family.S02.Part.1.1080p", season = 2, epFrom = 1, epTo = 12)
        val rightPart2 = entry("Spy.x.Family.S02.Part.2.1080p", season = 2, epFrom = 1, epTo = 12)
        val fullPack = entry("Spy.x.Family.S02.Complete.1080p", season = 2, epFrom = 1, epTo = 24)

        val filtered = SubtitleEngine.filterAndSortSubdlEntries(
            subs = listOf(wrongS1, wrongPart1, fullPack, rightPart2),
            resMap = resMap,
            allAliases = listOf("Spy x Family"),
            season = 2,
            partNumber = 2,
            isFinalSeason = false,
            epNum = 1,
            isMovie = false,
            imdbId = null
        )
        assertEquals(listOf("Spy.x.Family.S02.Part.2.1080p", "Spy.x.Family.S02.Complete.1080p"), filtered.map { it.getString("release_name") })

        // Final Season Ep 1 must not exclude Season 4 entries!
        val aotRes = mapOf(20L to ("Attack on Titan" to ""))
        val s1Aot = entry("Shingeki.no.Kyojin.S01E01", season = 1)
        val s4p2Aot = entry("Attack.on.Titan.Final.Season.Part.2.Ep01", season = 4)
        val aotFiltered = SubtitleEngine.filterAndSortSubdlEntries(
            subs = listOf(s1Aot, s4p2Aot),
            resMap = aotRes,
            allAliases = listOf("Attack on Titan"),
            season = null,
            partNumber = 2,
            isFinalSeason = true,
            epNum = 1,
            isMovie = false,
            imdbId = null
        )
        assertEquals(listOf("Attack.on.Titan.Final.Season.Part.2.Ep01"), aotFiltered.map { it.getString("release_name") })
    }

    @Test
    fun extractSubPayloadMapsPart2ContinuousZipEpisodes() {
        val baos = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(baos).use { zos ->
            for (ep in 13..24) {
                zos.putNextEntry(java.util.zip.ZipEntry("Anime.S02E$ep.srt"))
                val srt = "1\n00:00:01,000 --> 00:00:03,000\nEpisode $ep Arabic\n\n"
                zos.write(srt.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
        val bytes = baos.toByteArray()
        val picked = SubtitleEngine.extractSubPayload(bytes, epNum = 1, season = 2, partNumber = 2)
        requireNotNull(picked)
        assertEquals("srt", picked.first)
        assert(picked.second.contains("Episode 13 Arabic"))
    }
}
