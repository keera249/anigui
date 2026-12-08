package com.anigui.app

import com.anigui.app.data.StreamCandidate
import com.anigui.app.data.WAIT_FOR_ME_MESSAGE
import com.anigui.app.data.WatchMode
import com.anigui.app.data.WatchPartyClient
import com.anigui.app.data.WatchPartyMedia
import com.anigui.app.data.WatchPartyPlaybackState
import com.anigui.app.data.WatchPartyRoomSnapshot
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchPartyClientTest {

    @Test
    fun liveTargetPositionAdvancesOnlyWhenPlaying() {
        val playing = WatchPartyPlaybackState(isPlaying = true, positionSec = 120.0, updatedAtMs = 1_700_000_000_000L)
        assertEquals(125.5, playing.liveTargetPositionSec(1_700_000_005_500L), 0.001)
        // Clamps negative clock deltas to 0 elapsed
        assertEquals(120.0, playing.liveTargetPositionSec(1_699_999_995_000L), 0.001)

        val paused = WatchPartyPlaybackState(isPlaying = false, positionSec = 120.0, updatedAtMs = 1_700_000_000_000L)
        assertEquals(120.0, paused.liveTargetPositionSec(1_700_000_050_000L), 0.001)
    }

    @Test
    fun ssePutAndPatchUpdateRoomTreeAndHandleDeletion() {
        val initial = JSONObject(
            """
            {
              "host_uid": "uid_host",
              "host_name": "Keera",
              "allow_guests_control": false,
              "media": {
                "media_id": "21",
                "media_type": "anime",
                "title": "One Piece",
                "episode_label": "1071",
                "episode_number": 1071,
                "source_id": "sub|Kiwi|1080p",
                "poster_url": ""
              },
              "state": {
                "is_playing": true,
                "position_sec": 42.5,
                "updated_at": 1700000000000
              },
              "members": {
                "uid_host": { "user_id": "keera", "name": "Keera", "avatar": "", "joined_at": 1700000000000 }
              }
            }
            """.trimIndent()
        )
        var tree = WatchPartyClient.applySsePut(null, "/", initial)
        assertNotNull(tree)

        // Patch allow_guests_control and state via nested paths
        tree = WatchPartyClient.applySsePut(tree, "/allow_guests_control", true)
        tree = WatchPartyClient.applySsePatch(
            tree,
            "/state",
            JSONObject("""{"is_playing":false,"position_sec":99.0,"updated_at":1700000010000}""")
        )
        tree = WatchPartyClient.applySsePut(
            tree,
            "/pings/uid_guest",
            JSONObject("""{"name":"Ali","message":"$WAIT_FOR_ME_MESSAGE","ts":1700000012000}""")
        )

        val snap = WatchPartyRoomSnapshot.fromJson("A7K9P2", tree)
        assertNotNull(snap)
        assertTrue(snap!!.allowGuestsControl)
        assertFalse(snap.state.isPlaying)
        assertEquals(99.0, snap.state.positionSec, 0.001)
        assertEquals(WAIT_FOR_ME_MESSAGE, snap.pings["uid_guest"]?.message)
        assertTrue(snap.canControl("uid_guest"))

        // Root null put means room deleted
        val deleted = WatchPartyClient.applySsePut(tree, "/", null)
        assertNull(WatchPartyRoomSnapshot.fromJson("A7K9P2", deleted))
    }

    @Test
    fun sourceIdEncodingAndCandidateMatchingWorkCrossPlatform() {
        val sourceId = WatchPartyClient.encodeSourceId(WatchMode.Dub, "Kiwi", "1080p")
        assertEquals("dub|Kiwi|1080p", sourceId)
        assertEquals(WatchMode.Dub, WatchPartyClient.parseWatchModeFromSource(sourceId, WatchMode.Sub))

        val candidates = listOf(
            StreamCandidate(quality = "720p", server = "Zoro", videoUrl = "https://a"),
            StreamCandidate(quality = "1080p", server = "Kiwi", videoUrl = "https://b"),
            StreamCandidate(quality = "1080p", server = "Zoro", videoUrl = "https://c")
        )
        assertEquals(1, WatchPartyClient.matchCandidateIndex(candidates, sourceId, "best"))
        assertEquals(0, WatchPartyClient.matchCandidateIndex(candidates, "sub|Zoro|720p", "best"))
    }

    @Test
    fun roomCodeAndAvatarSanitizationAreSafe() {
        val code = WatchPartyClient.generateRoomCode()
        assertEquals(6, code.length)
        assertEquals(code, WatchPartyClient.sanitizeRoomId("  $code  "))
        assertEquals("", WatchPartyClient.sanitizeRoomId("ab"))
        assertEquals("", WatchPartyClient.sanitizeAvatarForRtdb("custom:AAAA..."))
        assertEquals("crimson_blade", WatchPartyClient.sanitizeAvatarForRtdb("crimson_blade"))
    }

    @Test
    fun mediaIdParsesPlainAndDesktopTripleFormats() {
        val plain = WatchPartyMedia(
            mediaId = "21",
            mediaType = "anime",
            title = "One Piece"
        ).toAnimeSearchResult()
        assertEquals("21", plain.anilistId)
        assertEquals("", plain.miruroId)
        assertEquals("", plain.malId)
        assertEquals("21::", plain.animeId)

        val triple = WatchPartyMedia(
            mediaId = "21:1089:21",
            mediaType = "anime",
            title = "One Piece"
        ).toAnimeSearchResult()
        assertEquals("21", triple.anilistId)
        assertEquals("1089", triple.miruroId)
        assertEquals("21", triple.malId)
        assertEquals("21:1089:21", triple.animeId)
    }
}
