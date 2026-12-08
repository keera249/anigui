package com.anigui.app.data

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.util.MediaFormatUtil
import androidx.media3.common.util.UnstableApi
import androidx.media3.muxer.Mp4Muxer
import androidx.media3.muxer.Muxer
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure-Android media muxer powered by Media3 `Mp4Muxer` that combines downloaded video,
 * separate audio (if any), and parsed Arabic soft-subtitles into a single faststart `.mp4`
 * container with proper B-frame `ctts` timestamps, interleaved A/V samples, and a standard
 * ISO BMFF `tx3g` (`mov_text`) subtitle track.
 */
object MediaMuxerHelper {
    private const val TAG = "MediaMuxerHelper"
    private const val SUBTITLE_TIMESCALE = 1000L
    // ISO 639-2/T packed 15-bit code for "ara": ('a'-0x60)<<10 | ('r'-0x60)<<5 | ('a'-0x60) = 0x0641
    private const val LANG_ARA_PACKED = 0x0641
    private val AAC_SAMPLE_RATES = intArrayOf(
        96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350
    )

    private data class AdtsHeaderInfo(
        val headerLen: Int,
        val frameLength: Int,
        val audioObjectType: Int,
        val samplingFreqIdx: Int,
        val channelConfig: Int,
        val sampleRate: Int
    )

    private fun parseAdtsHeader(bytes: ByteArray, offset: Int = 0): AdtsHeaderInfo? {
        if (offset < 0 || offset + 7 > bytes.size) return null
        val b0 = bytes[offset].toInt() and 0xFF
        val b1 = bytes[offset + 1].toInt() and 0xFF
        if (b0 != 0xFF || (b1 and 0xF6) != 0xF0) return null
        val protectionAbsent = (b1 and 0x01) == 1
        val headerLen = if (protectionAbsent) 7 else 9
        if (offset + headerLen > bytes.size) return null
        val b2 = bytes[offset + 2].toInt() and 0xFF
        val b3 = bytes[offset + 3].toInt() and 0xFF
        val b4 = bytes[offset + 4].toInt() and 0xFF
        val b5 = bytes[offset + 5].toInt() and 0xFF
        val audioObjectType = ((b2 and 0xC0) ushr 6) + 1
        val samplingFreqIdx = (b2 and 0x3C) ushr 2
        if (samplingFreqIdx !in AAC_SAMPLE_RATES.indices) return null
        val channelConfig = ((b2 and 0x01) shl 2) or ((b3 and 0xC0) ushr 6)
        val frameLength = ((b3 and 0x03) shl 11) or (b4 shl 3) or ((b5 and 0xE0) ushr 5)
        if (headerLen >= frameLength || offset + frameLength > bytes.size) return null
        return AdtsHeaderInfo(
            headerLen = headerLen,
            frameLength = frameLength,
            audioObjectType = audioObjectType,
            samplingFreqIdx = samplingFreqIdx,
            channelConfig = channelConfig,
            sampleRate = AAC_SAMPLE_RATES[samplingFreqIdx]
        )
    }

    private fun synthesizeAudioSpecificConfig(
        audioObjectType: Int,
        samplingFreqIdx: Int,
        channelConfig: Int
    ): ByteArray {
        val byte0 = (((audioObjectType and 0x1F) shl 3) or ((samplingFreqIdx and 0x0F) ushr 1)).toByte()
        val byte1 = (((samplingFreqIdx and 0x01) shl 7) or ((channelConfig and 0x0F) shl 3)).toByte()
        return byteArrayOf(byte0, byte1)
    }

    private fun stripAdtsFrames(bytes: ByteArray, isAdtsHint: Boolean): List<ByteArray> {
        val first = parseAdtsHeader(bytes, 0) ?: return listOf(bytes)
        val frames = mutableListOf<ByteArray>()
        var pos = 0
        while (pos < bytes.size) {
            val hdr = parseAdtsHeader(bytes, pos) ?: break
            frames.add(bytes.copyOfRange(pos + hdr.headerLen, pos + hdr.frameLength))
            pos += hdr.frameLength
        }
        if (frames.isNotEmpty() && (pos == bytes.size || (isAdtsHint && first.frameLength <= bytes.size))) {
            return frames
        }
        return listOf(bytes)
    }

    private fun decodeSamplingFreqIdx(sampleRate: Int): Int {
        val exact = AAC_SAMPLE_RATES.indexOf(sampleRate)
        if (exact >= 0) return exact
        var bestIdx = 3 // 48000 Hz fallback
        var bestDiff = Int.MAX_VALUE
        for (i in AAC_SAMPLE_RATES.indices) {
            val diff = kotlin.math.abs(AAC_SAMPLE_RATES[i] - sampleRate)
            if (diff < bestDiff) {
                bestDiff = diff
                bestIdx = i
            }
        }
        return bestIdx
    }

    private fun parseAudioSpecificConfigInfo(csd0: ByteArray): Pair<Int, Int>? {
        if (csd0.size < 2) return null
        val b0 = csd0[0].toInt() and 0xFF
        val b1 = csd0[1].toInt() and 0xFF
        val aot = (b0 ushr 3) and 0x1F
        var freqIdx = ((b0 and 0x07) shl 1) or ((b1 ushr 7) and 0x01)
        var bitOffset = 9
        if (aot == 31) {
            // Extended AOT (5 + 6 bits), freqIdx follows after
            if (csd0.size < 3) return null
            val b2 = csd0[2].toInt() and 0xFF
            freqIdx = ((b1 and 0x03) shl 2) or ((b2 ushr 6) and 0x03)
            bitOffset = 15
        }
        if (freqIdx !in AAC_SAMPLE_RATES.indices) return null
        val sr = AAC_SAMPLE_RATES[freqIdx]
        val chByteIdx = bitOffset / 8
        val chBitInByte = bitOffset % 8
        val ch = if (chByteIdx + 1 <= csd0.size) {
            val hi = csd0[chByteIdx].toInt() and 0xFF
            val lo = if (chByteIdx + 1 < csd0.size) (csd0[chByteIdx + 1].toInt() and 0xFF) else 0
            val word = (hi shl 8) or lo
            (word ushr (16 - chBitInByte - 4)) and 0x0F
        } else 0
        return sr to ch
    }

    @OptIn(UnstableApi::class)
    private fun buildNormalizedAudioFormat(
        aFormat: MediaFormat,
        initialSamples: List<BufferedSample>
    ): Format {
        val base = MediaFormatUtil.createFormatFromMediaFormat(aFormat)
        if (!base.sampleMimeType.equals("audio/mp4a-latm", ignoreCase = true)) {
            return base
        }
        val adts = initialSamples.firstNotNullOfOrNull { parseAdtsHeader(it.data, 0) }
        val rawCsd0 = runCatching {
            aFormat.getByteBuffer("csd-0")?.let { bb ->
                val dup = bb.duplicate()
                dup.position(0)
                ByteArray(dup.remaining()).also { dup.get(it) }
            }
        }.getOrNull() ?: base.initializationData.firstOrNull()

        val csd0 = if (rawCsd0 != null && rawCsd0.size >= 2) {
            rawCsd0
        } else if (adts != null) {
            synthesizeAudioSpecificConfig(
                audioObjectType = adts.audioObjectType.coerceIn(1, 30),
                samplingFreqIdx = adts.samplingFreqIdx,
                channelConfig = adts.channelConfig.takeIf { it > 0 } ?: base.channelCount.takeIf { it > 0 } ?: 2
            )
        } else {
            val aot = runCatching { aFormat.getInteger(MediaFormat.KEY_AAC_PROFILE) }
                .getOrDefault(2).coerceIn(1, 30)
            val sr = base.sampleRate.takeIf { it > 0 } ?: 48000
            val ch = base.channelCount.takeIf { it > 0 } ?: 2
            synthesizeAudioSpecificConfig(aot, decodeSamplingFreqIdx(sr), ch.coerceIn(1, 7))
        }

        val csdInfo = parseAudioSpecificConfigInfo(csd0)
        val sr = base.sampleRate.takeIf { it > 0 }
            ?: adts?.sampleRate
            ?: csdInfo?.first?.takeIf { it > 0 }
            ?: 48000
        val ch = base.channelCount.takeIf { it > 0 }
            ?: adts?.channelConfig?.takeIf { it > 0 }
            ?: csdInfo?.second?.takeIf { it > 0 }
            ?: 2

        return base.buildUpon()
            .setSampleMimeType("audio/mp4a-latm")
            .setInitializationData(listOf(csd0))
            .setSampleRate(sr)
            .setChannelCount(ch)
            .build()
    }

    private fun extractAnnexBNalUnits(data: ByteArray): List<ByteArray> {
        val nals = mutableListOf<ByteArray>()
        var i = 0
        val n = data.size
        var nalStart = -1
        while (i < n) {
            val scLen = when {
                i + 3 < n && data[i] == 0.toByte() && data[i + 1] == 0.toByte() && data[i + 2] == 0.toByte() && data[i + 3] == 1.toByte() -> 4
                i + 2 < n && data[i] == 0.toByte() && data[i + 1] == 0.toByte() && data[i + 2] == 1.toByte() -> 3
                else -> 0
            }
            if (scLen > 0) {
                if (nalStart >= 0 && i > nalStart) {
                    nals.add(data.copyOfRange(nalStart, i))
                }
                i += scLen
                nalStart = i
            } else {
                i++
            }
        }
        if (nalStart >= 0 && nalStart < n) {
            nals.add(data.copyOfRange(nalStart, n))
        }
        return nals
    }

    private fun hasAnnexBStartCode(data: ByteArray): Boolean =
        (data.size >= 4 && data[0] == 0.toByte() && data[1] == 0.toByte() && data[2] == 0.toByte() && data[3] == 1.toByte()) ||
            (data.size >= 3 && data[0] == 0.toByte() && data[1] == 0.toByte() && data[2] == 1.toByte())

    private fun ensureAnnexBSample(data: ByteArray): ByteArray {
        if (data.isEmpty() || hasAnnexBStartCode(data)) return data
        // Check if data is 4-byte length-prefixed AVCC/HVCC NAL units
        var pos = 0
        val nals = mutableListOf<Pair<Int, Int>>()
        while (pos + 4 <= data.size) {
            val len = ((data[pos].toInt() and 0xFF) shl 24) or
                ((data[pos + 1].toInt() and 0xFF) shl 16) or
                ((data[pos + 2].toInt() and 0xFF) shl 8) or
                (data[pos + 3].toInt() and 0xFF)
            if (len <= 0 || pos + 4L + len.toLong() > data.size.toLong()) {
                return data
            }
            nals.add((pos + 4) to len)
            pos += 4 + len
        }
        if (pos != data.size || nals.isEmpty()) return data
        val out = ByteArrayOutputStream(data.size + nals.size * 4)
        for ((start, len) in nals) {
            out.write(0); out.write(0); out.write(0); out.write(1)
            out.write(data, start, len)
        }
        return out.toByteArray()
    }

    private fun collectCsdNals(rawList: List<ByteArray>): List<ByteArray> {
        val out = mutableListOf<ByteArray>()
        for (entry in rawList) {
            if (entry.isEmpty()) continue
            val nals = extractAnnexBNalUnits(entry)
            if (nals.isNotEmpty()) {
                out.addAll(nals)
            } else {
                // Might be a raw NAL unit without start code or 4-byte length prefixed
                val converted = ensureAnnexBSample(entry)
                val convertedNals = extractAnnexBNalUnits(converted)
                if (convertedNals.isNotEmpty()) out.addAll(convertedNals) else out.add(entry)
            }
        }
        return out
    }

    private fun withStartCode4(nal: ByteArray): ByteArray {
        val out = ByteArray(4 + nal.size)
        out[0] = 0; out[1] = 0; out[2] = 0; out[3] = 1
        System.arraycopy(nal, 0, out, 4, nal.size)
        return out
    }

    @OptIn(UnstableApi::class)
    private fun buildNormalizedVideoFormat(
        vFormat: MediaFormat,
        initialSamples: List<BufferedSample>
    ): Format {
        val base = MediaFormatUtil.createFormatFromMediaFormat(vFormat)
        val mime = base.sampleMimeType.orEmpty()
        if (mime.equals("video/avc", ignoreCase = true)) {
            val csdNals = collectCsdNals(base.initializationData)
            var sps = csdNals.firstOrNull { (it[0].toInt() and 0x1F) == 7 }
            var pps = csdNals.firstOrNull { (it[0].toInt() and 0x1F) == 8 }
            if (sps == null || pps == null) {
                for (s in initialSamples) {
                    val sampleNals = extractAnnexBNalUnits(ensureAnnexBSample(s.data))
                    if (sps == null) sps = sampleNals.firstOrNull { (it[0].toInt() and 0x1F) == 7 }
                    if (pps == null) pps = sampleNals.firstOrNull { (it[0].toInt() and 0x1F) == 8 }
                    if (sps != null && pps != null) break
                }
            }
            if (sps != null && pps != null) {
                return base.buildUpon()
                    .setInitializationData(listOf(withStartCode4(sps), withStartCode4(pps)))
                    .build()
            }
        } else if (mime.equals("video/hevc", ignoreCase = true)) {
            val csdNals = collectCsdNals(base.initializationData)
            var vps = csdNals.firstOrNull { ((it[0].toInt() ushr 1) and 0x3F) == 32 }
            var sps = csdNals.firstOrNull { ((it[0].toInt() ushr 1) and 0x3F) == 33 }
            var pps = csdNals.firstOrNull { ((it[0].toInt() ushr 1) and 0x3F) == 34 }
            if (vps == null || sps == null || pps == null) {
                for (s in initialSamples) {
                    val sampleNals = extractAnnexBNalUnits(ensureAnnexBSample(s.data))
                    if (vps == null) vps = sampleNals.firstOrNull { ((it[0].toInt() ushr 1) and 0x3F) == 32 }
                    if (sps == null) sps = sampleNals.firstOrNull { ((it[0].toInt() ushr 1) and 0x3F) == 33 }
                    if (pps == null) pps = sampleNals.firstOrNull { ((it[0].toInt() ushr 1) and 0x3F) == 34 }
                    if (vps != null && sps != null && pps != null) break
                }
            }
            val combined = ByteArrayOutputStream()
            listOfNotNull(vps, sps, pps).forEach { combined.write(withStartCode4(it)) }
            if (combined.size() > 0) {
                return base.buildUpon()
                    .setInitializationData(listOf(combined.toByteArray()))
                    .build()
            }
        }
        return base
    }

    private fun isVideoKeyFrame(mime: String, annexBData: ByteArray, extractorFlags: Int): Boolean {
        if ((extractorFlags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0) return true
        val nals = extractAnnexBNalUnits(annexBData)
        if (mime.equals("video/avc", ignoreCase = true)) {
            return nals.any { it.isNotEmpty() && (it[0].toInt() and 0x1F) == 5 }
        }
        if (mime.equals("video/hevc", ignoreCase = true)) {
            return nals.any {
                it.isNotEmpty() && (((it[0].toInt() ushr 1) and 0x3F) in 16..21)
            }
        }
        return false
    }

    private fun hasAudioTrack(file: File): Boolean = runCatching {
        val ext = MediaExtractor()
        try {
            ext.setDataSource(file.absolutePath)
            (0 until ext.trackCount).any { idx ->
                ext.getTrackFormat(idx).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")
            }
        } finally {
            runCatching { ext.release() }
        }
    }.getOrDefault(false)

    fun verifyPlayableMp4(file: File, expectAudio: Boolean, rejectAdts: Boolean = true): Boolean {
        if (!file.exists() || file.length() < 16L) return false
        val ext = MediaExtractor()
        return try {
            ext.setDataSource(file.absolutePath)
            var vTrack = -1
            var aTrack = -1
            var aFmt: MediaFormat? = null
            for (i in 0 until ext.trackCount) {
                val fmt = ext.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (vTrack < 0 && mime.startsWith("video/")) {
                    vTrack = i
                } else if (aTrack < 0 && mime.startsWith("audio/")) {
                    aTrack = i
                    aFmt = fmt
                }
            }
            if (vTrack < 0) return false
            ext.selectTrack(vTrack)
            val vBuf = ByteBuffer.allocateDirect(512 * 1024)
            val vFirstSize = ext.readSampleData(vBuf, 0)
            ext.unselectTrack(vTrack)
            if (vFirstSize <= 0) return false

            if (expectAudio) {
                if (aTrack < 0 || aFmt == null) return false
                val aMime = aFmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (aMime.equals("audio/mp4a-latm", ignoreCase = true)) {
                    val csd0 = aFmt.getByteBuffer("csd-0") ?: return false
                    if (csd0.remaining() < 2) return false
                }
                ext.selectTrack(aTrack)
                val aBuf = ByteBuffer.allocateDirect(64 * 1024)
                val aFirstSize = ext.readSampleData(aBuf, 0)
                if (aFirstSize <= 0) return false
                if (rejectAdts && aMime.equals("audio/mp4a-latm", ignoreCase = true)) {
                    val sample = ByteArray(aFirstSize)
                    aBuf.position(0)
                    aBuf.limit(aFirstSize)
                    aBuf.get(sample)
                    if (parseAdtsHeader(sample, 0) != null) {
                        Log.w(TAG, "verifyPlayableMp4 rejected file with raw ADTS framing in audio track")
                        return false
                    }
                }
            }
            true
        } catch (t: Throwable) {
            Log.w(TAG, "verifyPlayableMp4 failed for ${file.name}: ${t.message}")
            false
        } finally {
            runCatching { ext.release() }
        }
    }

    fun muxToSingleMp4(
        videoFile: File,
        audioFile: File?,
        subtitleFile: File?,
        outputFile: File
    ): Boolean {
        if (!videoFile.exists() || videoFile.length() == 0L) return false
        outputFile.parentFile?.mkdirs()

        val tempAv = File(outputFile.parentFile, "${outputFile.nameWithoutExtension}.av_tmp.mp4")
        var createdTempAv = false
        return try {
            val hasSeparateAudio = audioFile != null && audioFile.exists() && audioFile.length() > 0L
            val sourceHasAudio = hasSeparateAudio || hasAudioTrack(videoFile)
            val alreadyCleanFaststartMp4 = !hasSeparateAudio &&
                hasValidMp4Header(videoFile) &&
                !isFragmentedMp4(videoFile) &&
                isFaststartMp4(videoFile) &&
                verifyPlayableMp4(videoFile, expectAudio = sourceHasAudio, rejectAdts = true)
            val needsAvRemux = !alreadyCleanFaststartMp4

            val avSource: File = if (needsAvRemux) {
                if (!remuxAvToMp4(videoFile, audioFile, tempAv)) return false
                if (!verifyPlayableMp4(tempAv, expectAudio = sourceHasAudio, rejectAdts = true)) {
                    Log.w(TAG, "remuxAvToMp4 output failed MediaExtractor verification")
                    return false
                }
                createdTempAv = true
                tempAv
            } else {
                videoFile
            }

            val cues = if (subtitleFile != null && subtitleFile.exists() && subtitleFile.length() > 0L) {
                val rawText = SubtitleEngine.decodeSubtitleBytes(subtitleFile.readBytes())
                SubtitleEngine.parseTimedCues(rawText)
            } else {
                emptyList()
            }

            if (cues.isNotEmpty()) {
                val injected = injectTx3gSubtitleTrack(avSource, cues, outputFile)
                if (!injected || !verifyPlayableMp4(outputFile, expectAudio = sourceHasAudio, rejectAdts = true)) {
                    Log.w(TAG, "tx3g subtitle injection failed or failed verification; falling back to A/V MP4")
                    copyOrMoveTo(avSource, outputFile)
                }
            } else {
                copyOrMoveTo(avSource, outputFile)
            }

            outputFile.exists() &&
                outputFile.length() > 0L &&
                hasValidMp4Header(outputFile) &&
                verifyPlayableMp4(outputFile, expectAudio = sourceHasAudio, rejectAdts = true)
        } catch (t: Throwable) {
            Log.w(TAG, "muxToSingleMp4 failed: ${t.message}", t)
            runCatching { outputFile.delete() }
            false
        } finally {
            if (createdTempAv) {
                runCatching { tempAv.delete() }
            }
        }
    }

    private fun copyOrMoveTo(src: File, dst: File) {
        if (src.absolutePath == dst.absolutePath) return
        if (dst.exists()) dst.delete()
        if (!src.renameTo(dst)) {
            src.copyTo(dst, overwrite = true)
        }
    }

    private fun hasValidMp4Header(file: File): Boolean {
        if (!file.exists() || file.length() < 16L) return false
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val hdr = ByteArray(8)
                raf.readFully(hdr)
                hdr[4] == 'f'.code.toByte() &&
                    hdr[5] == 't'.code.toByte() &&
                    hdr[6] == 'y'.code.toByte() &&
                    hdr[7] == 'p'.code.toByte()
            }
        }.getOrDefault(false)
    }

    private fun isFragmentedMp4(file: File): Boolean = runCatching {
        RandomAccessFile(file, "r").use { raf ->
            val len = raf.length()
            var pos = 0L
            var hasMoov = false
            while (pos + 8L <= len) {
                raf.seek(pos)
                val size32 = raf.readInt().toLong() and 0xFFFFFFFFL
                val typeBuf = ByteArray(4)
                raf.readFully(typeBuf)
                val type = String(typeBuf, Charsets.US_ASCII)
                val boxSize = if (size32 == 1L && pos + 16L <= len) {
                    raf.readLong()
                } else if (size32 == 0L) {
                    len - pos
                } else {
                    size32
                }
                if (boxSize < 8L) break
                if (type == "moof") return@use true
                if (type == "moov") hasMoov = true
                pos += boxSize
            }
            !hasMoov
        }
    }.getOrDefault(true)

    private fun isFaststartMp4(file: File): Boolean = runCatching {
        RandomAccessFile(file, "r").use { raf ->
            val boxes = findTopLevelBoxes(raf)
            val moovIdx = boxes.indexOfFirst { it.type == "moov" }
            val mdatIdx = boxes.indexOfFirst { it.type == "mdat" }
            moovIdx >= 0 && (mdatIdx < 0 || moovIdx < mdatIdx)
        }
    }.getOrDefault(false)

    private data class BufferedSample(
        val data: ByteArray,
        val ptsUs: Long,
        val flags: Int
    )

    @OptIn(UnstableApi::class)
    private fun remuxAvToMp4(videoFile: File, audioFile: File?, outFile: File): Boolean {
        if (outFile.exists()) outFile.delete()
        val videoExt = MediaExtractor()
        var audioExt: MediaExtractor? = null
        var fos: FileOutputStream? = null
        var muxer: Mp4Muxer? = null
        try {
            videoExt.setDataSource(videoFile.absolutePath)
            var vSrcTrack = -1
            var vFormat: MediaFormat? = null
            var embeddedASrcTrack = -1
            var embeddedAFormat: MediaFormat? = null

            for (i in 0 until videoExt.trackCount) {
                val fmt = videoExt.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (vSrcTrack < 0 && mime.startsWith("video/")) {
                    vSrcTrack = i
                    vFormat = fmt
                } else if (audioFile == null && embeddedASrcTrack < 0 && mime.startsWith("audio/")) {
                    embeddedASrcTrack = i
                    embeddedAFormat = fmt
                }
            }
            if (vSrcTrack < 0 || vFormat == null) return false

            var aSrcTrack = -1
            var aFormat: MediaFormat? = null
            if (audioFile != null && audioFile.exists() && audioFile.length() > 0L) {
                val ae = MediaExtractor()
                ae.setDataSource(audioFile.absolutePath)
                for (i in 0 until ae.trackCount) {
                    val fmt = ae.getTrackFormat(i)
                    val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                    if (mime.startsWith("audio/")) {
                        aSrcTrack = i
                        aFormat = fmt
                        break
                    }
                }
                if (aSrcTrack >= 0) {
                    audioExt = ae
                } else {
                    ae.release()
                }
            } else if (embeddedASrcTrack >= 0 && embeddedAFormat != null) {
                // Separate extractor on the same source file so video & audio can interleave strictly by PTS
                val ae = MediaExtractor()
                ae.setDataSource(videoFile.absolutePath)
                aSrcTrack = embeddedASrcTrack
                aFormat = embeddedAFormat
                audioExt = ae
            }

            videoExt.selectTrack(vSrcTrack)
            if (audioExt != null && aSrcTrack >= 0) {
                audioExt.selectTrack(aSrcTrack)
            }

            val initialCap = (2 * 1024 * 1024).coerceAtLeast(
                runCatching { vFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) }.getOrDefault(0)
            )
            var vReadBuf = ByteBuffer.allocateDirect(initialCap)
            var aReadBuf = ByteBuffer.allocateDirect(256 * 1024)

            fun readNextSample(
                extractor: MediaExtractor,
                getBuf: () -> ByteBuffer,
                setBuf: (ByteBuffer) -> Unit
            ): BufferedSample? {
                while (true) {
                    var buf = getBuf()
                    val estSize = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        runCatching { extractor.sampleSize }.getOrDefault(-1L)
                    } else {
                        -1L
                    }
                    if (estSize > buf.capacity().toLong()) {
                        buf = ByteBuffer.allocateDirect((estSize.toInt() + 64 * 1024).coerceAtLeast(buf.capacity() * 2))
                        setBuf(buf)
                    }
                    buf.clear()
                    val sampleSize = try {
                        extractor.readSampleData(buf, 0)
                    } catch (_: IllegalArgumentException) {
                        val grown = ByteBuffer.allocateDirect(buf.capacity() * 2)
                        setBuf(grown)
                        continue
                    }
                    if (sampleSize < 0) return null
                    val ptsUs = extractor.sampleTime.coerceAtLeast(0L)
                    val sFlags = extractor.sampleFlags
                    val codecFlags = if ((sFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                        MediaCodec.BUFFER_FLAG_KEY_FRAME
                    } else {
                        0
                    }
                    val bytes = ByteArray(sampleSize)
                    buf.position(0)
                    buf.limit(sampleSize)
                    buf.get(bytes)
                    extractor.advance()
                    return BufferedSample(bytes, ptsUs, codecFlags)
                }
            }

            val vMimeRaw = vFormat.getString(MediaFormat.KEY_MIME).orEmpty()
            val isAvcOrHevc = vMimeRaw.equals("video/avc", ignoreCase = true) ||
                vMimeRaw.equals("video/hevc", ignoreCase = true)
            val isAac = aFormat?.getString(MediaFormat.KEY_MIME).equals("audio/mp4a-latm", ignoreCase = true)
            val isAdtsHint = runCatching { aFormat?.getInteger(MediaFormat.KEY_IS_ADTS) == 1 }.getOrDefault(false)

            // Warm up initial samples across video & audio so B-frame GOP reordering, SPS/PPS/ADTS probing,
            // and non-zero container start offsets share a single synchronized minStartPts.
            val videoQueue = ArrayDeque<BufferedSample>()
            val audioQueue = ArrayDeque<BufferedSample>()
            var videoEof = false
            var audioEof = (audioExt == null || aSrcTrack < 0)

            var seenVideoKeyframe = false
            while (videoQueue.size < 64) {
                val s = readNextSample(videoExt, { vReadBuf }, { vReadBuf = it })
                if (s == null) {
                    videoEof = true
                    break
                }
                videoQueue.addLast(s)
                val checkBytes = if (isAvcOrHevc) ensureAnnexBSample(s.data) else s.data
                if (isVideoKeyFrame(vMimeRaw, checkBytes, s.flags)) {
                    seenVideoKeyframe = true
                }
                if (videoQueue.size >= 16 && seenVideoKeyframe) break
            }
            if (!audioEof && audioExt != null) {
                repeat(8) {
                    val s = readNextSample(audioExt, { aReadBuf }, { aReadBuf = it })
                    if (s != null) {
                        audioQueue.addLast(s)
                    } else {
                        audioEof = true
                        return@repeat
                    }
                }
            }

            if (videoQueue.isEmpty() && videoEof) return false

            var minStartPts = Long.MAX_VALUE
            for (s in videoQueue) {
                if (s.ptsUs < minStartPts) minStartPts = s.ptsUs
            }
            for (s in audioQueue) {
                if (s.ptsUs < minStartPts) minStartPts = s.ptsUs
            }
            if (minStartPts == Long.MAX_VALUE) minStartPts = 0L

            val outStream = FileOutputStream(outFile)
            fos = outStream
            val builtMuxer = Mp4Muxer.Builder(outStream)
                .setAttemptStreamableOutputEnabled(true)
                .setSampleCopyEnabled(true)
                .setLastSampleDurationBehavior(
                    Mp4Muxer.LAST_SAMPLE_DURATION_BEHAVIOR_SET_FROM_END_OF_STREAM_BUFFER_OR_DUPLICATE_PREVIOUS
                )
                .build()
            muxer = builtMuxer

            val vMedia3Format = buildNormalizedVideoFormat(vFormat, videoQueue.toList())
            val muxVideoTrack: Muxer.TrackToken = builtMuxer.addTrack(0, vMedia3Format)
            var audioSampleRate = 48000
            val muxAudioTrack: Muxer.TrackToken? = aFormat?.let {
                val aMedia3Format = buildNormalizedAudioFormat(it, audioQueue.toList())
                if (aMedia3Format.sampleRate > 0) audioSampleRate = aMedia3Format.sampleRate
                builtMuxer.addTrack(1, aMedia3Format)
            }

            val info = MediaCodec.BufferInfo()
            var lastAudioPtsUs = -1L
            val audioFrameDurUs = (1024L * 1_000_000L) / audioSampleRate.coerceAtLeast(8000).toLong()

            fun peekVideoPts(): Long? {
                videoQueue.firstOrNull()?.let { return it.ptsUs }
                if (videoEof) return null
                if (videoExt.sampleTrackIndex < 0) {
                    videoEof = true
                    return null
                }
                return videoExt.sampleTime.coerceAtLeast(0L)
            }

            fun peekAudioPts(): Long? {
                if (muxAudioTrack == null || audioExt == null) return null
                audioQueue.firstOrNull()?.let { return it.ptsUs }
                if (audioEof) return null
                if (audioExt.sampleTrackIndex < 0) {
                    audioEof = true
                    return null
                }
                return audioExt.sampleTime.coerceAtLeast(0L)
            }

            while (true) {
                val vPts = peekVideoPts()
                val aPts = peekAudioPts()
                if (vPts == null && aPts == null) break

                val pickVideo = aPts == null || (vPts != null && vPts <= aPts)
                if (pickVideo) {
                    val sample = if (videoQueue.isNotEmpty()) {
                        videoQueue.removeFirst()
                    } else {
                        val s = readNextSample(videoExt, { vReadBuf }, { vReadBuf = it })
                        if (s == null) {
                            videoEof = true
                            continue
                        }
                        s
                    }
                    val normPts = (sample.ptsUs - minStartPts).coerceAtLeast(0L)
                    val videoBytes = if (isAvcOrHevc) ensureAnnexBSample(sample.data) else sample.data
                    val videoFlags = if (isVideoKeyFrame(vMimeRaw, videoBytes, sample.flags)) {
                        MediaCodec.BUFFER_FLAG_KEY_FRAME
                    } else {
                        0
                    }
                    val sampleBuf = ByteBuffer.wrap(videoBytes)
                    info.set(0, videoBytes.size, normPts, videoFlags)
                    builtMuxer.writeSampleData(muxVideoTrack, sampleBuf, info)
                } else if (muxAudioTrack != null && audioExt != null) {
                    val sample = if (audioQueue.isNotEmpty()) {
                        audioQueue.removeFirst()
                    } else {
                        val s = readNextSample(audioExt, { aReadBuf }, { aReadBuf = it })
                        if (s == null) {
                            audioEof = true
                            continue
                        }
                        s
                    }
                    var framePts = (sample.ptsUs - minStartPts).coerceAtLeast(0L)
                    val frames = if (isAac) stripAdtsFrames(sample.data, isAdtsHint) else listOf(sample.data)
                    for (frameBytes in frames) {
                        if (frameBytes.isEmpty()) continue
                        if (lastAudioPtsUs >= 0L && framePts <= lastAudioPtsUs) {
                            framePts = lastAudioPtsUs + 1L
                        }
                        lastAudioPtsUs = framePts
                        val sampleBuf = ByteBuffer.wrap(frameBytes)
                        info.set(0, frameBytes.size, framePts, 0)
                        builtMuxer.writeSampleData(muxAudioTrack, sampleBuf, info)
                        framePts += audioFrameDurUs
                    }
                }
            }

            builtMuxer.close()
            muxer = null
            outStream.flush()
            outStream.close()
            fos = null

            return outFile.exists() && outFile.length() > 0L
        } catch (t: Throwable) {
            Log.w(TAG, "remuxAvToMp4 failed: ${t.message}", t)
            runCatching { outFile.delete() }
            return false
        } finally {
            runCatching { muxer?.close() }
            runCatching { fos?.close() }
            runCatching { videoExt.release() }
            runCatching { audioExt?.release() }
        }
    }

    // --- ISO BMFF tx3g (mov_text) Soft-Subtitle Track Injector & Reader ---

    private data class BoxSpan(
        val type: String,
        val start: Long,
        val size: Long,
        val headerSize: Int,
        val isUnboundedSize: Boolean = false
    )

    internal data class Tx3gSample(val durationMs: Long, val textBytes: ByteArray?)

    internal fun buildNormalizedTx3gSamples(cues: List<TimedCue>): List<Tx3gSample> {
        val validCues = cues.mapNotNull { cue ->
            val clean = cue.text.replace("\r\n", "\n").replace('\r', '\n').trim()
            if (clean.isEmpty() || cue.endMs <= cue.startMs) null else cue.copy(text = clean)
        }
        if (validCues.isEmpty()) return emptyList()

        val boundaries = sortedSetOf<Long>()
        for (c in validCues) {
            boundaries.add(c.startMs.coerceAtLeast(0L))
            boundaries.add(c.endMs.coerceAtLeast(1L))
        }
        val pts = boundaries.toList()
        if (pts.size < 2) return emptyList()

        val samples = mutableListOf<Tx3gSample>()
        var cursorMs = 0L
        for (i in 0 until pts.size - 1) {
            val segStart = pts[i]
            val segEnd = pts[i + 1]
            if (segEnd <= segStart) continue
            val activeLines = validCues
                .filter { it.startMs <= segStart && it.endMs >= segEnd }
                .sortedBy { it.startMs }
                .map { it.text }
                .distinct()
            if (activeLines.isEmpty()) continue
            if (segStart > cursorMs) {
                samples.add(Tx3gSample(segStart - cursorMs, null))
            }
            val utf8 = activeLines.joinToString("\n").toByteArray(Charsets.UTF_8)
            val trimmed = if (utf8.size > 65535) utf8.copyOfRange(0, 65535) else utf8
            samples.add(Tx3gSample(segEnd - segStart, trimmed))
            cursorMs = segEnd
        }
        if (samples.isEmpty()) return emptyList()
        samples.add(Tx3gSample(1L, null))
        return samples
    }

    private fun findTopLevelBoxes(raf: RandomAccessFile): List<BoxSpan> {
        val len = raf.length()
        val out = mutableListOf<BoxSpan>()
        var pos = 0L
        while (pos + 8L <= len) {
            raf.seek(pos)
            val size32 = raf.readInt().toLong() and 0xFFFFFFFFL
            val typeBuf = ByteArray(4)
            raf.readFully(typeBuf)
            val type = String(typeBuf, Charsets.US_ASCII)
            val (boxSize, hdrSize) = if (size32 == 1L && pos + 16L <= len) {
                raf.readLong() to 16
            } else if (size32 == 0L) {
                (len - pos) to 8
            } else {
                size32 to 8
            }
            if (boxSize < hdrSize) break
            out.add(BoxSpan(type, pos, boxSize, hdrSize, isUnboundedSize = (size32 == 0L)))
            pos += boxSize
        }
        return out
    }

    private fun childHeaderSize(buf: ByteArray, pos: Int, end: Int): Int {
        if (pos + 8 > end) return 8
        val size32 = ByteBuffer.wrap(buf, pos, 4).order(ByteOrder.BIG_ENDIAN).int.toLong() and 0xFFFFFFFFL
        return if (size32 == 1L && pos + 16 <= end) 16 else 8
    }

    private fun findChildBoxes(buf: ByteArray, start: Int, end: Int): List<Triple<String, Int, Int>> {
        val out = mutableListOf<Triple<String, Int, Int>>()
        var pos = start
        while (pos + 8 <= end) {
            val size32 = ByteBuffer.wrap(buf, pos, 4).order(ByteOrder.BIG_ENDIAN).int.toLong() and 0xFFFFFFFFL
            val type = String(buf, pos + 4, 4, Charsets.US_ASCII)
            val (boxSize, hdrSize) = if (size32 == 1L && pos + 16 <= end) {
                ByteBuffer.wrap(buf, pos + 8, 8).order(ByteOrder.BIG_ENDIAN).long to 16
            } else if (size32 == 0L) {
                (end - pos).toLong() to 8
            } else {
                size32 to 8
            }
            if (boxSize < hdrSize || pos + boxSize > end) break
            out.add(Triple(type, pos, (pos + boxSize).toInt()))
            pos += boxSize.toInt()
        }
        return out
    }

    private fun patchChunkOffsets(
        moovBuf: ByteArray,
        boxRelocations: List<Pair<BoxSpan, Long>>
    ): Boolean {
        if (boxRelocations.isEmpty()) return true
        val bb = ByteBuffer.wrap(moovBuf).order(ByteOrder.BIG_ENDIAN)

        fun mapOffset(oldOff: Long): Long? {
            val rel = boxRelocations.firstOrNull { (orig, _) ->
                oldOff >= orig.start && oldOff < orig.start + orig.size
            } ?: return null
            return rel.second + (oldOff - rel.first.start)
        }

        for ((tType, tStart, tEnd) in findChildBoxes(moovBuf, 0, moovBuf.size)) {
            if (tType != "trak") continue
            val tHdr = childHeaderSize(moovBuf, tStart, tEnd)
            val mdia = findChildBoxes(moovBuf, tStart + tHdr, tEnd).firstOrNull { it.first == "mdia" } ?: continue
            val mHdr = childHeaderSize(moovBuf, mdia.second, mdia.third)
            val minf = findChildBoxes(moovBuf, mdia.second + mHdr, mdia.third).firstOrNull { it.first == "minf" } ?: continue
            val minfHdr = childHeaderSize(moovBuf, minf.second, minf.third)
            val stbl = findChildBoxes(moovBuf, minf.second + minfHdr, minf.third).firstOrNull { it.first == "stbl" } ?: continue
            val stblHdr = childHeaderSize(moovBuf, stbl.second, stbl.third)

            for ((cType, cStart, cEnd) in findChildBoxes(moovBuf, stbl.second + stblHdr, stbl.third)) {
                val cHdr = childHeaderSize(moovBuf, cStart, cEnd)
                val payloadStart = cStart + cHdr
                if (cType == "stco" && payloadStart + 8 <= cEnd) {
                    val count = bb.getInt(payloadStart + 4)
                    if (count < 0 || payloadStart + 8 + count.toLong() * 4L > cEnd) return false
                    for (i in 0 until count) {
                        val pos = payloadStart + 8 + i * 4
                        val oldOff = bb.getInt(pos).toLong() and 0xFFFFFFFFL
                        val newOff = mapOffset(oldOff) ?: return false
                        if (newOff < 0L || newOff > 0xFFFFFFFFL) return false
                        bb.putInt(pos, newOff.toInt())
                    }
                } else if (cType == "co64" && payloadStart + 8 <= cEnd) {
                    val count = bb.getInt(payloadStart + 4)
                    if (count < 0 || payloadStart + 8 + count.toLong() * 8L > cEnd) return false
                    for (i in 0 until count) {
                        val pos = payloadStart + 8 + i * 8
                        val oldOff = bb.getLong(pos)
                        val newOff = mapOffset(oldOff) ?: return false
                        if (newOff < 0L) return false
                        bb.putLong(pos, newOff)
                    }
                }
            }
        }
        return true
    }

    private fun injectTx3gSubtitleTrack(avMp4: File, rawCues: List<TimedCue>, outFile: File): Boolean {
        val samples = buildNormalizedTx3gSamples(rawCues)
        if (samples.isEmpty()) return false

        val mdatPayloadStream = ByteArrayOutputStream()
        val sampleSizes = IntArray(samples.size)
        val sampleDurations = LongArray(samples.size)
        var totalSubDurationMs = 0L

        for (i in samples.indices) {
            val s = samples[i]
            sampleDurations[i] = s.durationMs.coerceAtLeast(1L)
            totalSubDurationMs += sampleDurations[i]
            val textLen = s.textBytes?.size ?: 0
            mdatPayloadStream.write((textLen ushr 8) and 0xFF)
            mdatPayloadStream.write(textLen and 0xFF)
            if (s.textBytes != null && textLen > 0) {
                mdatPayloadStream.write(s.textBytes)
            }
            sampleSizes[i] = 2 + textLen
        }
        val subMdatPayload = mdatPayloadStream.toByteArray()

        val (topBoxes, moovSpan, moovBytes) = RandomAccessFile(avMp4, "r").use { raf ->
            val boxes = findTopLevelBoxes(raf)
            val moov = boxes.firstOrNull { it.type == "moov" } ?: return false
            if (moov.size > 64L * 1024L * 1024L) return false
            val payloadLen = (moov.size - moov.headerSize).toInt()
            val payload = ByteArray(payloadLen)
            raf.seek(moov.start + moov.headerSize)
            raf.readFully(payload)
            Triple(boxes, moov, payload)
        }

        // Parse movieTimescale, nextTrackId from mvhd, max existing trackId, and video width/height
        val moovCopy = moovBytes.copyOf()
        val children = findChildBoxes(moovCopy, 0, moovCopy.size)
        val mvhd = children.firstOrNull { it.first == "mvhd" } ?: return false
        val mvhdOff = mvhd.second + childHeaderSize(moovCopy, mvhd.second, mvhd.third)
        val mvhdVer = moovCopy[mvhdOff].toInt() and 0xFF
        val bbMvhd = ByteBuffer.wrap(moovCopy).order(ByteOrder.BIG_ENDIAN)
        val movieTimescale: Long
        val mvhdDuration: Long
        val nextTrackIdPos: Int
        val nextTrackId: Int
        if (mvhdVer == 1) {
            if (mvhdOff + 112 > mvhd.third) return false
            movieTimescale = bbMvhd.getInt(mvhdOff + 20).toLong() and 0xFFFFFFFFL
            mvhdDuration = bbMvhd.getLong(mvhdOff + 24)
            nextTrackIdPos = mvhdOff + 108
            nextTrackId = bbMvhd.getInt(nextTrackIdPos)
        } else {
            if (mvhdOff + 100 > mvhd.third) return false
            movieTimescale = bbMvhd.getInt(mvhdOff + 12).toLong() and 0xFFFFFFFFL
            mvhdDuration = bbMvhd.getInt(mvhdOff + 16).toLong() and 0xFFFFFFFFL
            nextTrackIdPos = mvhdOff + 96
            nextTrackId = bbMvhd.getInt(nextTrackIdPos)
        }

        var maxExistingTrackId = 0
        var videoWidthFixed = 1280 shl 16
        var videoHeightFixed = 720 shl 16
        var foundVideoDims = false
        for ((type, tStart, tEnd) in children) {
            if (type != "trak") continue
            val tKids = findChildBoxes(moovCopy, tStart + childHeaderSize(moovCopy, tStart, tEnd), tEnd)
            val tkhd = tKids.firstOrNull { it.first == "tkhd" } ?: continue
            val tkhdOff = tkhd.second + childHeaderSize(moovCopy, tkhd.second, tkhd.third)
            val tkVer = moovCopy[tkhdOff].toInt() and 0xFF
            val tidOff = if (tkVer == 1) tkhdOff + 20 else tkhdOff + 12
            if (tidOff + 4 <= tkhd.third) {
                val tid = ByteBuffer.wrap(moovCopy, tidOff, 4).order(ByteOrder.BIG_ENDIAN).int
                if (tid > maxExistingTrackId) maxExistingTrackId = tid
            }
            if (!foundVideoDims) {
                val mdia = tKids.firstOrNull { it.first == "mdia" } ?: continue
                val mdiaKids = findChildBoxes(moovCopy, mdia.second + childHeaderSize(moovCopy, mdia.second, mdia.third), mdia.third)
                val hdlr = mdiaKids.firstOrNull { it.first == "hdlr" } ?: continue
                val hdlrOff = hdlr.second + childHeaderSize(moovCopy, hdlr.second, hdlr.third)
                if (hdlrOff + 12 <= hdlr.third) {
                    val hdlrType = String(moovCopy, hdlrOff + 8, 4, Charsets.US_ASCII)
                    if (hdlrType == "vide") {
                        val dimOff = if (tkVer == 1) tkhdOff + 88 else tkhdOff + 76
                        if (dimOff + 8 <= tkhd.third) {
                            val w = ByteBuffer.wrap(moovCopy, dimOff, 4).order(ByteOrder.BIG_ENDIAN).int
                            val h = ByteBuffer.wrap(moovCopy, dimOff + 4, 4).order(ByteOrder.BIG_ENDIAN).int
                            if (w > 0 && h > 0) {
                                videoWidthFixed = w
                                videoHeightFixed = h
                                foundVideoDims = true
                            }
                        }
                    }
                }
            }
        }
        val assignedTrackId = maxOf(nextTrackId, maxExistingTrackId + 1, 1)
        bbMvhd.putInt(nextTrackIdPos, assignedTrackId + 1)

        val rawMovieDur = if (movieTimescale > 0L) {
            (totalSubDurationMs * movieTimescale) / SUBTITLE_TIMESCALE
        } else totalSubDurationMs
        val movieDur = if (mvhdDuration > 0L) minOf(rawMovieDur, mvhdDuration) else rawMovieDur

        val useCo64 = (avMp4.length() + subMdatPayload.size.toLong() + 16L * 1024L * 1024L) > 0xFFFFFFFFL

        val hasUnboundedLargeBox = topBoxes.any { it.isUnboundedSize && it.size > 0xFFFFFFFFL }
        if (hasUnboundedLargeBox) return false

        val tmpOut = File(outFile.parentFile, "${outFile.nameWithoutExtension}.sub_tmp.mp4")
        if (tmpOut.exists()) tmpOut.delete()

        val firstMdatIdx = topBoxes.indexOfFirst { it.type == "mdat" }
        val beforeMdat = if (firstMdatIdx >= 0) {
            topBoxes.subList(0, firstMdatIdx).filter { it.type != "moov" && it.type != "free" }
        } else {
            topBoxes.filter { it.type != "moov" && it.type != "free" }
        }
        val fromMdat = if (firstMdatIdx >= 0) {
            topBoxes.subList(firstMdatIdx, topBoxes.size).filter { it.type != "moov" && it.type != "free" }
        } else {
            emptyList()
        }

        val placeholderSubTrak = buildTx3gTrakBox(
            trackId = assignedTrackId,
            movieDuration = movieDur,
            subDurationMs = totalSubDurationMs,
            widthFixed = videoWidthFixed,
            heightFixed = videoHeightFixed,
            sampleDurations = sampleDurations,
            sampleSizes = sampleSizes,
            mdatPayloadOffset = 0L,
            useCo64 = useCo64
        )
        val newMoovSizeLong = 8L + moovCopy.size.toLong() + placeholderSubTrak.size.toLong()
        var faststartCursor = beforeMdat.sumOf { it.size } + newMoovSizeLong
        val relocations = mutableListOf<Pair<BoxSpan, Long>>()
        for (b in fromMdat) {
            relocations.add(b to faststartCursor)
            faststartCursor += b.size
        }
        val faststartSubMdatPayloadOffset = faststartCursor + 8L

        val moovFaststart = moovCopy.copyOf()
        val patchedOk = !hasUnboundedLargeBox &&
            newMoovSizeLong <= 0xFFFFFFFFL &&
            patchChunkOffsets(moovFaststart, relocations)

        FileInputStream(avMp4).use { fis ->
            FileOutputStream(tmpOut).use { fos ->
                if (patchedOk) {
                    for (b in beforeMdat) {
                        copyRange(fis, fos, b.start, b.size)
                    }
                    val subTrak = buildTx3gTrakBox(
                        trackId = assignedTrackId,
                        movieDuration = movieDur,
                        subDurationMs = totalSubDurationMs,
                        widthFixed = videoWidthFixed,
                        heightFixed = videoHeightFixed,
                        sampleDurations = sampleDurations,
                        sampleSizes = sampleSizes,
                        mdatPayloadOffset = faststartSubMdatPayloadOffset,
                        useCo64 = useCo64
                    )
                    val newMoovSize = 8 + moovFaststart.size + subTrak.size
                    fos.write(u32Bytes(newMoovSize))
                    fos.write("moov".toByteArray(Charsets.US_ASCII))
                    fos.write(moovFaststart)
                    fos.write(subTrak)

                    for (b in fromMdat) {
                        if (b.isUnboundedSize) {
                            fos.write(u32Bytes(b.size.toInt()))
                            fos.write(b.type.toByteArray(Charsets.US_ASCII))
                            copyRange(fis, fos, b.start + b.headerSize, b.size - b.headerSize)
                        } else {
                            copyRange(fis, fos, b.start, b.size)
                        }
                    }
                    val mdatSize = 8L + subMdatPayload.size.toLong()
                    fos.write(u32Bytes(mdatSize.toInt()))
                    fos.write("mdat".toByteArray(Charsets.US_ASCII))
                    fos.write(subMdatPayload)
                } else {
                    // Fallback: preserve original stco/co64 offsets by keeping mdat in-place and placing moov at end
                    val moovEnd = moovSpan.start + moovSpan.size
                    val fileLen = avMp4.length()
                    val subMdatPayloadOffset: Long
                    copyRange(fis, fos, 0L, moovSpan.start)
                    if (moovEnd < fileLen) {
                        writeFreeBox(fos, moovSpan.size)
                        for (b in topBoxes.filter { it.start >= moovEnd }) {
                            if (b.isUnboundedSize) {
                                fos.write(u32Bytes(b.size.toInt()))
                                fos.write(b.type.toByteArray(Charsets.US_ASCII))
                                copyRange(fis, fos, b.start + b.headerSize, b.size - b.headerSize)
                            } else {
                                copyRange(fis, fos, b.start, b.size)
                            }
                        }
                        subMdatPayloadOffset = fileLen + 8L
                    } else {
                        subMdatPayloadOffset = moovSpan.start + 8L
                    }
                    val mdatSize = 8L + subMdatPayload.size.toLong()
                    fos.write(u32Bytes(mdatSize.toInt()))
                    fos.write("mdat".toByteArray(Charsets.US_ASCII))
                    fos.write(subMdatPayload)

                    val subTrak = buildTx3gTrakBox(
                        trackId = assignedTrackId,
                        movieDuration = movieDur,
                        subDurationMs = totalSubDurationMs,
                        widthFixed = videoWidthFixed,
                        heightFixed = videoHeightFixed,
                        sampleDurations = sampleDurations,
                        sampleSizes = sampleSizes,
                        mdatPayloadOffset = subMdatPayloadOffset,
                        useCo64 = true
                    )
                    val newMoovSize = 8 + moovCopy.size + subTrak.size
                    fos.write(u32Bytes(newMoovSize))
                    fos.write("moov".toByteArray(Charsets.US_ASCII))
                    fos.write(moovCopy)
                    fos.write(subTrak)
                }
                fos.flush()
            }
        }

        if (outFile.exists()) outFile.delete()
        if (!tmpOut.renameTo(outFile)) {
            tmpOut.copyTo(outFile, overwrite = true)
            tmpOut.delete()
        }
        return outFile.exists() && outFile.length() > 0L
    }

    private fun copyRange(fis: FileInputStream, fos: FileOutputStream, offset: Long, length: Long) {
        if (length <= 0L) return
        fis.channel.position(offset)
        val buf = ByteArray(256 * 1024)
        var rem = length
        while (rem > 0L) {
            val toRead = minOf(rem, buf.size.toLong()).toInt()
            val n = fis.read(buf, 0, toRead)
            if (n <= 0) break
            fos.write(buf, 0, n)
            rem -= n.toLong()
        }
    }

    private fun writeFreeBox(fos: FileOutputStream, size: Long) {
        if (size < 8L) return
        val hdrSize: Int
        if (size <= 0xFFFFFFFFL) {
            fos.write(u32Bytes(size.toInt()))
            fos.write("free".toByteArray(Charsets.US_ASCII))
            hdrSize = 8
        } else {
            fos.write(u32Bytes(1))
            fos.write("free".toByteArray(Charsets.US_ASCII))
            val b8 = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putLong(size).array()
            fos.write(b8)
            hdrSize = 16
        }
        var rem = size - hdrSize
        val zeros = ByteArray(64 * 1024)
        while (rem > 0L) {
            val chunk = minOf(rem, zeros.size.toLong()).toInt()
            fos.write(zeros, 0, chunk)
            rem -= chunk.toLong()
        }
    }

    private fun u32Bytes(v: Int): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(v).array()

    private fun box(type: String, payload: ByteArray): ByteArray {
        val out = ByteArray(8 + payload.size)
        val bb = ByteBuffer.wrap(out).order(ByteOrder.BIG_ENDIAN)
        bb.putInt(8 + payload.size)
        bb.put(type.toByteArray(Charsets.US_ASCII), 0, 4)
        System.arraycopy(payload, 0, out, 8, payload.size)
        return out
    }

    private fun buildTx3gTrakBox(
        trackId: Int,
        movieDuration: Long,
        subDurationMs: Long,
        widthFixed: Int,
        heightFixed: Int,
        sampleDurations: LongArray,
        sampleSizes: IntArray,
        mdatPayloadOffset: Long,
        useCo64: Boolean = false
    ): ByteArray {
        // tkhd (version 0, flags = 3: enabled + in_movie)
        val tkhdPayload = ByteArrayOutputStream().apply {
            val d = DataOutputStream(this)
            d.writeInt(0x00000003) // version=0, flags=3
            d.writeInt(0) // creation_time
            d.writeInt(0) // modification_time
            d.writeInt(trackId)
            d.writeInt(0) // reserved
            d.writeInt(movieDuration.coerceIn(0L, 0x7FFFFFFFL).toInt())
            d.writeInt(0); d.writeInt(0) // reserved[2]
            d.writeShort(0) // layer
            d.writeShort(0) // alternate_group
            d.writeShort(0) // volume
            d.writeShort(0) // reserved
            // identity matrix (9 * int32)
            d.writeInt(0x00010000); d.writeInt(0); d.writeInt(0)
            d.writeInt(0); d.writeInt(0x00010000); d.writeInt(0)
            d.writeInt(0); d.writeInt(0); d.writeInt(0x40000000)
            d.writeInt(widthFixed)
            d.writeInt(heightFixed)
        }.toByteArray()

        // mdhd (version 0, timescale=1000, language="ara")
        val mdhdPayload = ByteArrayOutputStream().apply {
            val d = DataOutputStream(this)
            d.writeInt(0) // version=0, flags=0
            d.writeInt(0) // creation_time
            d.writeInt(0) // modification_time
            d.writeInt(SUBTITLE_TIMESCALE.toInt())
            d.writeInt(subDurationMs.coerceIn(0L, 0x7FFFFFFFL).toInt())
            d.writeShort(LANG_ARA_PACKED)
            d.writeShort(0) // pre_defined
        }.toByteArray()

        // hdlr ("sbtl" / "Arabic\0")
        val hdlrPayload = ByteArrayOutputStream().apply {
            val d = DataOutputStream(this)
            d.writeInt(0) // version + flags
            d.writeInt(0) // pre_defined
            d.write("sbtl".toByteArray(Charsets.US_ASCII))
            d.writeInt(0); d.writeInt(0); d.writeInt(0) // reserved[3]
            d.write("Arabic\u0000".toByteArray(Charsets.US_ASCII))
        }.toByteArray()

        // nmhd
        val nmhdPayload = ByteArray(4)

        // dinf -> dref -> url
        val urlBox = box("url ", ByteArrayOutputStream().apply {
            DataOutputStream(this).writeInt(1) // self-contained flag
        }.toByteArray())
        val drefPayload = ByteArrayOutputStream().apply {
            val d = DataOutputStream(this)
            d.writeInt(0) // version + flags
            d.writeInt(1) // entry_count
            d.write(urlBox)
        }.toByteArray()
        val dinfBox = box("dinf", box("dref", drefPayload))

        // stsd -> tx3g -> ftab
        val ftabPayload = ByteArrayOutputStream().apply {
            val d = DataOutputStream(this)
            d.writeShort(1) // entry count
            d.writeShort(1) // font id
            val fn = "Sans".toByteArray(Charsets.US_ASCII)
            d.writeByte(fn.size)
            d.write(fn)
        }.toByteArray()
        val ftabBox = box("ftab", ftabPayload)

        val wPx = (widthFixed ushr 16).coerceAtLeast(320)
        val hPx = (heightFixed ushr 16).coerceAtLeast(180)
        val subBoxHeight = (hPx * 15 / 100).coerceIn(48, 160)
        val subBoxTop = (hPx - subBoxHeight).coerceAtLeast(0)

        val tx3gPayload = ByteArrayOutputStream().apply {
            val d = DataOutputStream(this)
            d.write(ByteArray(6)) // reserved
            d.writeShort(1) // data_reference_index
            d.writeInt(0) // displayFlags
            d.writeByte(1) // horizontalJustification: center
            d.writeByte(-1) // verticalJustification: bottom (0xFF)
            d.writeInt(0) // bgColor RGBA (transparent)
            // defaultTextBox: top, left, bottom, right
            d.writeShort(subBoxTop)
            d.writeShort(0)
            d.writeShort(subBoxTop + subBoxHeight)
            d.writeShort(wPx)
            // defaultStyleRecord
            d.writeShort(0) // startChar
            d.writeShort(0) // endChar
            d.writeShort(1) // fontID
            d.writeByte(0) // faceStyleFlags
            d.writeByte(24) // fontSize
            d.writeInt(-1) // textColor RGBA (white 0xFFFFFFFF)
            d.write(ftabBox)
        }.toByteArray()
        val stsdPayload = ByteArrayOutputStream().apply {
            val d = DataOutputStream(this)
            d.writeInt(0) // version + flags
            d.writeInt(1) // entry_count
            d.write(box("tx3g", tx3gPayload))
        }.toByteArray()

        // stts (run-length compressed)
        val sttsEntries = mutableListOf<Pair<Int, Int>>()
        for (dur in sampleDurations) {
            val d32 = dur.coerceIn(1L, 0x7FFFFFFFL).toInt()
            if (sttsEntries.isNotEmpty() && sttsEntries.last().second == d32) {
                val prev = sttsEntries.last()
                sttsEntries[sttsEntries.lastIndex] = (prev.first + 1) to d32
            } else {
                sttsEntries.add(1 to d32)
            }
        }
        val sttsPayload = ByteArrayOutputStream().apply {
            val d = DataOutputStream(this)
            d.writeInt(0)
            d.writeInt(sttsEntries.size)
            for ((cnt, delta) in sttsEntries) {
                d.writeInt(cnt)
                d.writeInt(delta)
            }
        }.toByteArray()

        // stsc (1 chunk containing all samples)
        val stscPayload = ByteArrayOutputStream().apply {
            val d = DataOutputStream(this)
            d.writeInt(0)
            d.writeInt(1) // entry_count
            d.writeInt(1) // first_chunk
            d.writeInt(sampleSizes.size) // samples_per_chunk
            d.writeInt(1) // sample_description_index
        }.toByteArray()

        // stsz
        val stszPayload = ByteArrayOutputStream().apply {
            val d = DataOutputStream(this)
            d.writeInt(0) // version + flags
            d.writeInt(0) // variable sample_size
            d.writeInt(sampleSizes.size)
            for (sz in sampleSizes) d.writeInt(sz)
        }.toByteArray()

        // stco (32-bit) or co64 (64-bit chunk offset for >4GB safety)
        val chunkOffsetBox = if (useCo64) {
            val co64Payload = ByteArrayOutputStream().apply {
                val d = DataOutputStream(this)
                d.writeInt(0)
                d.writeInt(1)
                d.writeLong(mdatPayloadOffset)
            }.toByteArray()
            box("co64", co64Payload)
        } else {
            val stcoPayload = ByteArrayOutputStream().apply {
                val d = DataOutputStream(this)
                d.writeInt(0)
                d.writeInt(1)
                d.writeInt(mdatPayloadOffset.toInt())
            }.toByteArray()
            box("stco", stcoPayload)
        }

        val stblBox = box(
            "stbl",
            box("stsd", stsdPayload) +
                box("stts", sttsPayload) +
                box("stsc", stscPayload) +
                box("stsz", stszPayload) +
                chunkOffsetBox
        )
        val minfBox = box("minf", box("nmhd", nmhdPayload) + dinfBox + stblBox)
        val mdiaBox = box("mdia", box("mdhd", mdhdPayload) + box("hdlr", hdlrPayload) + minfBox)
        return box("trak", box("tkhd", tkhdPayload) + mdiaBox)
    }

    /**
     * Reads embedded ISO BMFF `tx3g` (`sbtl`/`text`) soft-subtitle cues from an `.mp4` file
     * so offline playback preserves custom Arabic font/outline/delay styling without external files.
     */
    fun extractEmbeddedSubtitles(mp4File: File): List<TimedCue> {
        if (!mp4File.exists() || mp4File.length() < 16L) return emptyList()
        return runCatching {
            RandomAccessFile(mp4File, "r").use { raf ->
                val moovSpan = findTopLevelBoxes(raf).firstOrNull { it.type == "moov" } ?: return@use emptyList()
                if (moovSpan.size > 64L * 1024L * 1024L) return@use emptyList()
                val moovBuf = ByteArray((moovSpan.size - moovSpan.headerSize).toInt())
                raf.seek(moovSpan.start + moovSpan.headerSize)
                raf.readFully(moovBuf)

                for ((tType, tStart, tEnd) in findChildBoxes(moovBuf, 0, moovBuf.size)) {
                    if (tType != "trak") continue
                    val tHdr = childHeaderSize(moovBuf, tStart, tEnd)
                    val mdia = findChildBoxes(moovBuf, tStart + tHdr, tEnd).firstOrNull { it.first == "mdia" } ?: continue
                    val mdiaHdr = childHeaderSize(moovBuf, mdia.second, mdia.third)
                    val mdiaKids = findChildBoxes(moovBuf, mdia.second + mdiaHdr, mdia.third)
                    val hdlr = mdiaKids.firstOrNull { it.first == "hdlr" } ?: continue
                    val hdlrOff = hdlr.second + childHeaderSize(moovBuf, hdlr.second, hdlr.third)
                    if (hdlrOff + 12 > hdlr.third) continue
                    val hdlrType = String(moovBuf, hdlrOff + 8, 4, Charsets.US_ASCII)
                    if (hdlrType != "sbtl" && hdlrType != "text") continue

                    val mdhd = mdiaKids.firstOrNull { it.first == "mdhd" } ?: continue
                    val mdhdOff = mdhd.second + childHeaderSize(moovBuf, mdhd.second, mdhd.third)
                    val mdhdVer = moovBuf[mdhdOff].toInt() and 0xFF
                    val bb = ByteBuffer.wrap(moovBuf).order(ByteOrder.BIG_ENDIAN)
                    val timescale = if (mdhdVer == 1) {
                        bb.getInt(mdhdOff + 20).toLong() and 0xFFFFFFFFL
                    } else {
                        bb.getInt(mdhdOff + 12).toLong() and 0xFFFFFFFFL
                    }.coerceAtLeast(1L)

                    val minf = mdiaKids.firstOrNull { it.first == "minf" } ?: continue
                    val minfHdr = childHeaderSize(moovBuf, minf.second, minf.third)
                    val stbl = findChildBoxes(moovBuf, minf.second + minfHdr, minf.third)
                        .firstOrNull { it.first == "stbl" } ?: continue
                    val stblHdr = childHeaderSize(moovBuf, stbl.second, stbl.third)
                    val stblKids = findChildBoxes(moovBuf, stbl.second + stblHdr, stbl.third)

                    // Parse stts -> durations in ticks
                    val stts = stblKids.firstOrNull { it.first == "stts" } ?: continue
                    val sttsOff = stts.second + childHeaderSize(moovBuf, stts.second, stts.third)
                    val sttsCount = bb.getInt(sttsOff + 4)
                    val durationsTicks = mutableListOf<Long>()
                    var p = sttsOff + 8
                    for (i in 0 until sttsCount) {
                        if (p + 8 > stts.third) break
                        val cnt = bb.getInt(p)
                        val delta = bb.getInt(p + 4).toLong() and 0xFFFFFFFFL
                        repeat(cnt.coerceAtMost(200_000)) { durationsTicks.add(delta) }
                        p += 8
                    }

                    // Parse stsz -> per-sample byte sizes
                    val stsz = stblKids.firstOrNull { it.first == "stsz" } ?: continue
                    val stszOff = stsz.second + childHeaderSize(moovBuf, stsz.second, stsz.third)
                    val fixedSz = bb.getInt(stszOff + 4)
                    val sampleCount = bb.getInt(stszOff + 8)
                    val sampleSizes = IntArray(sampleCount)
                    if (fixedSz > 0) {
                        sampleSizes.fill(fixedSz)
                    } else {
                        var sp = stszOff + 12
                        for (i in 0 until sampleCount) {
                            if (sp + 4 > stsz.third) break
                            sampleSizes[i] = bb.getInt(sp)
                            sp += 4
                        }
                    }

                    // Parse stco or co64 -> chunk offsets
                    val chunkOffsets: LongArray = stblKids.firstOrNull { it.first == "co64" }?.let { co64 ->
                        val off = co64.second + childHeaderSize(moovBuf, co64.second, co64.third)
                        val cnt = bb.getInt(off + 4)
                        LongArray(cnt) { idx -> bb.getLong(off + 8 + idx * 8) }
                    } ?: stblKids.firstOrNull { it.first == "stco" }?.let { stco ->
                        val off = stco.second + childHeaderSize(moovBuf, stco.second, stco.third)
                        val cnt = bb.getInt(off + 4)
                        LongArray(cnt) { idx -> bb.getInt(off + 8 + idx * 4).toLong() and 0xFFFFFFFFL }
                    } ?: continue

                    // Parse stsc -> (firstChunk1Based, samplesPerChunk)
                    val stsc = stblKids.firstOrNull { it.first == "stsc" } ?: continue
                    val stscOff = stsc.second + childHeaderSize(moovBuf, stsc.second, stsc.third)
                    val stscCnt = bb.getInt(stscOff + 4)
                    val stscRows = mutableListOf<Pair<Int, Int>>()
                    var cp = stscOff + 8
                    for (i in 0 until stscCnt) {
                        if (cp + 12 > stsc.third) break
                        stscRows.add(bb.getInt(cp) to bb.getInt(cp + 4))
                        cp += 12
                    }

                    // Walk chunks & samples
                    val cues = mutableListOf<TimedCue>()
                    var sampleIdx = 0
                    var timeTicks = 0L
                    for (chunkIdx0 in chunkOffsets.indices) {
                        if (sampleIdx >= sampleSizes.size) break
                        val chunk1 = chunkIdx0 + 1
                        val spc = stscRows.lastOrNull { it.first <= chunk1 }?.second ?: 1
                        var filePos = chunkOffsets[chunkIdx0]
                        for (j in 0 until spc) {
                            if (sampleIdx >= sampleSizes.size) break
                            val sz = sampleSizes[sampleIdx]
                            val durTicks = durationsTicks.getOrElse(sampleIdx) { 1000L }
                            val startMs = (timeTicks * 1000L) / timescale
                            val endMs = ((timeTicks + durTicks) * 1000L) / timescale
                            timeTicks += durTicks

                            if (sz >= 2 && filePos >= 0L && filePos + sz <= raf.length()) {
                                raf.seek(filePos)
                                val textLen = raf.readUnsignedShort()
                                if (textLen > 0 && textLen <= sz - 2) {
                                    val txtBytes = ByteArray(textLen)
                                    raf.readFully(txtBytes)
                                    val text = String(txtBytes, Charsets.UTF_8).trim()
                                    if (text.isNotEmpty() && endMs > startMs) {
                                        cues.add(TimedCue(startMs, endMs, text))
                                    }
                                }
                            }
                            filePos += sz.toLong()
                            sampleIdx++
                        }
                    }
                    if (cues.isNotEmpty()) return@use cues
                }
                emptyList()
            }
        }.getOrDefault(emptyList())
    }
}
