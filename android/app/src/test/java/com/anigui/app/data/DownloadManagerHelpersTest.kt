package com.anigui.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

class DownloadManagerHelpersTest {

    @Test
    fun parseHlsMasterVariantExtractsVideoAndMatchingAudioRendition() {
        val master = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aac",NAME="Alt",DEFAULT=NO,AUTOSELECT=YES,URI="audio_alt.m3u8"
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aac",NAME="Main",DEFAULT=YES,AUTOSELECT=YES,URI="/audio/main.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=900000,AVERAGE-BANDWIDTH=800000,AUDIO="aac"
            720p/media.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2400000,AVERAGE-BANDWIDTH=2000000,AUDIO="aac"
            1080p/media.m3u8
        """.trimIndent()

        val parsed = DownloadManager.parseHlsMasterVariant(master, "https://cdn.example.com/hls/master.m3u8")!!
        assertEquals("https://cdn.example.com/hls/1080p/media.m3u8", parsed.first)
        assertEquals(2_000_000L, parsed.second)
        assertEquals("https://cdn.example.com/audio/main.m3u8", parsed.third)
    }

    @Test(expected = IOException::class)
    fun parseHlsKeyTagRejectsSampleAesEncryption() {
        DownloadManager.parseHlsKeyTag(
            """#EXT-X-KEY:METHOD=SAMPLE-AES,URI="https://example.com/k.key"""",
            "https://example.com/media.m3u8"
        )
    }

    @Test
    fun parseHlsKeyTagSupportsNoneAndAes128() {
        val none = DownloadManager.parseHlsKeyTag("#EXT-X-KEY:METHOD=NONE", "https://example.com/media.m3u8")
        assertEquals(null to null, none)

        val aes = DownloadManager.parseHlsKeyTag(
            """#EXT-X-KEY:METHOD=AES-128,URI="keys/1.key",IV=0x00000000000000000000000000000001""",
            "https://example.com/hls/media.m3u8"
        )
        assertEquals("https://example.com/hls/keys/1.key", aes.first)
        assertEquals("00000000000000000000000000000001", aes.second)
    }

    @Test
    fun validateOrInitHlsMetaClearsMismatchedSegmentsAndKeepsMatching() {
        val dir = Files.createTempDirectory("anigui_hls_meta_test").toFile()
        try {
            val seg = File(dir, "v_00000.seg")
            seg.writeBytes(byteArrayOf(1, 2, 3))

            // Missing hls_meta.json -> clears stale segments before recording layout
            DownloadManager.validateOrInitHlsMeta(dir, vCount = 10, aCount = 0, hasVInit = false, hasAInit = false)
            assertFalse(seg.exists())

            seg.writeBytes(byteArrayOf(4, 5, 6))
            // Matching layout -> keeps existing segments
            DownloadManager.validateOrInitHlsMeta(dir, vCount = 10, aCount = 0, hasVInit = false, hasAInit = false)
            assertTrue(seg.exists())

            // Mismatched layout -> clears incompatible segments
            DownloadManager.validateOrInitHlsMeta(dir, vCount = 12, aCount = 1, hasVInit = true, hasAInit = false)
            assertFalse(seg.exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}
