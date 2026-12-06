package com.anigui.app.data

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure-Android media muxer that combines downloaded video, separate audio (if any),
 * and parsed Arabic soft-subtitles into a single clean `.mp4` container with a standard
 * ISO BMFF `tx3g` (`mov_text`) subtitle track.
 */
object MediaMuxerHelper {
    private const val SUBTITLE_TIMESCALE = 1000L
    // ISO 639-2/T packed 15-bit code for "ara": ('a'-0x60)<<10 | ('r'-0x60)<<5 | ('a'-0x60) = 0x0641
    private const val LANG_ARA_PACKED = 0x0641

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
            val needsAvRemux = (audioFile != null && audioFile.exists() && audioFile.length() > 0L) ||
                !videoFile.name.endsWith(".mp4", ignoreCase = true) ||
                isFragmentedMp4(videoFile)

            val avSource: File = if (needsAvRemux) {
                if (!remuxAvToMp4(videoFile, audioFile, tempAv)) return false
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
                if (!injected) {
                    copyOrMoveTo(avSource, outputFile)
                }
            } else {
                copyOrMoveTo(avSource, outputFile)
            }

            outputFile.exists() && outputFile.length() > 0L && hasValidMp4Header(outputFile)
        } catch (_: Throwable) {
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

    private fun remuxAvToMp4(videoFile: File, audioFile: File?, outFile: File): Boolean {
        if (outFile.exists()) outFile.delete()
        val videoExt = MediaExtractor()
        var audioExt: MediaExtractor? = null
        var muxer: MediaMuxer? = null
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

            var extASrcTrack = -1
            var extAFormat: MediaFormat? = null
            if (audioFile != null && audioFile.exists() && audioFile.length() > 0L) {
                val ae = MediaExtractor()
                ae.setDataSource(audioFile.absolutePath)
                for (i in 0 until ae.trackCount) {
                    val fmt = ae.getTrackFormat(i)
                    val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                    if (mime.startsWith("audio/")) {
                        extASrcTrack = i
                        extAFormat = fmt
                        break
                    }
                }
                if (extASrcTrack >= 0) {
                    audioExt = ae
                } else {
                    ae.release()
                }
            }

            muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val muxVideoTrack = muxer.addTrack(vFormat)
            val muxAudioTrack = when {
                extAFormat != null -> muxer.addTrack(extAFormat)
                embeddedAFormat != null -> muxer.addTrack(embeddedAFormat)
                else -> -1
            }

            muxer.start()

            val bufSize = (2 * 1024 * 1024).coerceAtLeast(
                runCatching { vFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) }.getOrDefault(0)
            )
            val buffer = ByteBuffer.allocate(bufSize)
            val info = MediaCodec.BufferInfo()

            fun copyExtractorSamples(extractor: MediaExtractor, srcTrack: Int, dstTrack: Int) {
                extractor.selectTrack(srcTrack)
                extractor.seekTo(0L, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                var lastPts = Long.MIN_VALUE
                while (true) {
                    buffer.clear()
                    val sampleSize = extractor.readSampleData(buffer, 0)
                    if (sampleSize < 0) break
                    var pts = extractor.sampleTime
                    if (pts < 0L) pts = 0L
                    if (lastPts != Long.MIN_VALUE && pts <= lastPts) {
                        pts = lastPts + 1L
                    }
                    lastPts = pts
                    val sampleFlags = extractor.sampleFlags
                    var codecFlags = 0
                    if ((sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                        codecFlags = codecFlags or MediaCodec.BUFFER_FLAG_KEY_FRAME
                    }
                    info.set(0, sampleSize, pts, codecFlags)
                    buffer.limit(sampleSize)
                    muxer.writeSampleData(dstTrack, buffer, info)
                    extractor.advance()
                }
                extractor.unselectTrack(srcTrack)
            }

            copyExtractorSamples(videoExt, vSrcTrack, muxVideoTrack)
            if (muxAudioTrack >= 0) {
                if (audioExt != null && extASrcTrack >= 0) {
                    copyExtractorSamples(audioExt, extASrcTrack, muxAudioTrack)
                } else if (embeddedASrcTrack >= 0) {
                    copyExtractorSamples(videoExt, embeddedASrcTrack, muxAudioTrack)
                }
            }

            muxer.stop()
            return outFile.exists() && outFile.length() > 0L
        } catch (_: Throwable) {
            return false
        } finally {
            runCatching { muxer?.release() }
            runCatching { videoExt.release() }
            runCatching { audioExt?.release() }
        }
    }

    // --- ISO BMFF tx3g (mov_text) Soft-Subtitle Track Injector & Reader ---

    private data class BoxSpan(val type: String, val start: Long, val size: Long, val headerSize: Int)

    private data class Tx3gSample(val durationMs: Long, val textBytes: ByteArray?)

    private fun buildNormalizedTx3gSamples(cues: List<TimedCue>): List<Tx3gSample> {
        if (cues.isEmpty()) return emptyList()
        val merged = mutableListOf<TimedCue>()
        for (cue in cues.sortedWith(compareBy<TimedCue> { it.startMs }.thenBy { it.endMs })) {
            val clean = cue.text.replace("\r\n", "\n").replace('\r', '\n').trim()
            if (clean.isEmpty() || cue.endMs <= cue.startMs) continue
            val prev = merged.lastOrNull()
            if (prev != null && kotlin.math.abs(prev.startMs - cue.startMs) <= 20L) {
                merged[merged.lastIndex] = prev.copy(
                    endMs = maxOf(prev.endMs, cue.endMs),
                    text = "${prev.text}\n$clean"
                )
            } else {
                merged.add(cue.copy(text = clean))
            }
        }
        if (merged.isEmpty()) return emptyList()

        val samples = mutableListOf<Tx3gSample>()
        var cursorMs = 0L
        for (i in merged.indices) {
            val c = merged[i]
            val start = maxOf(cursorMs, c.startMs)
            val nextStart = merged.getOrNull(i + 1)?.startMs ?: Long.MAX_VALUE
            val end = minOf(c.endMs, nextStart).coerceAtLeast(start + 1L)
            if (start > cursorMs) {
                samples.add(Tx3gSample(start - cursorMs, null))
            }
            val utf8 = c.text.toByteArray(Charsets.UTF_8)
            val trimmed = if (utf8.size > 65535) utf8.copyOfRange(0, 65535) else utf8
            samples.add(Tx3gSample(end - start, trimmed))
            cursorMs = end
        }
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
            out.add(BoxSpan(type, pos, boxSize, hdrSize))
            pos += boxSize
        }
        return out
    }

    private fun findChildBoxes(buf: ByteArray, start: Int, end: Int): List<Triple<String, Int, Int>> {
        val out = mutableListOf<Triple<String, Int, Int>>()
        var pos = start
        while (pos + 8 <= end) {
            val size = ByteBuffer.wrap(buf, pos, 4).order(ByteOrder.BIG_ENDIAN).int.toLong() and 0xFFFFFFFFL
            val type = String(buf, pos + 4, 4, Charsets.US_ASCII)
            val boxSize = if (size == 0L) (end - pos).toLong() else size
            if (boxSize < 8L || pos + boxSize > end) break
            out.add(Triple(type, pos, (pos + boxSize).toInt()))
            pos += boxSize.toInt()
        }
        return out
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

        val (moovSpan, moovBytes) = RandomAccessFile(avMp4, "r").use { raf ->
            val topBoxes = findTopLevelBoxes(raf)
            val moov = topBoxes.firstOrNull { it.type == "moov" } ?: return false
            if (moov.size > 64L * 1024L * 1024L) return false
            val payloadLen = (moov.size - moov.headerSize).toInt()
            val payload = ByteArray(payloadLen)
            raf.seek(moov.start + moov.headerSize)
            raf.readFully(payload)
            moov to payload
        }

        // Parse movieTimescale, nextTrackId from mvhd, and video width/height from first video tkhd
        val moovCopy = moovBytes.copyOf()
        val children = findChildBoxes(moovCopy, 0, moovCopy.size)
        val mvhd = children.firstOrNull { it.first == "mvhd" } ?: return false
        val mvhdOff = mvhd.second + 8
        val mvhdVer = moovCopy[mvhdOff].toInt() and 0xFF
        val bbMvhd = ByteBuffer.wrap(moovCopy).order(ByteOrder.BIG_ENDIAN)
        val movieTimescale: Long
        val nextTrackIdPos: Int
        val nextTrackId: Int
        if (mvhdVer == 1) {
            movieTimescale = bbMvhd.getInt(mvhdOff + 20).toLong() and 0xFFFFFFFFL
            nextTrackIdPos = mvhdOff + 108
            nextTrackId = bbMvhd.getInt(nextTrackIdPos)
        } else {
            movieTimescale = bbMvhd.getInt(mvhdOff + 12).toLong() and 0xFFFFFFFFL
            nextTrackIdPos = mvhdOff + 96
            nextTrackId = bbMvhd.getInt(nextTrackIdPos)
        }
        val assignedTrackId = maxOf(nextTrackId, 1)
        bbMvhd.putInt(nextTrackIdPos, assignedTrackId + 1)

        var videoWidthFixed = 1280 shl 16
        var videoHeightFixed = 720 shl 16
        for ((type, tStart, tEnd) in children) {
            if (type != "trak") continue
            val tKids = findChildBoxes(moovCopy, tStart + 8, tEnd)
            val tkhd = tKids.firstOrNull { it.first == "tkhd" } ?: continue
            val mdia = tKids.firstOrNull { it.first == "mdia" } ?: continue
            val hdlr = findChildBoxes(moovCopy, mdia.second + 8, mdia.third).firstOrNull { it.first == "hdlr" } ?: continue
            val hdlrType = String(moovCopy, hdlr.second + 16, 4, Charsets.US_ASCII)
            if (hdlrType == "vide") {
                val tkhdOff = tkhd.second + 8
                val tkVer = moovCopy[tkhdOff].toInt() and 0xFF
                val dimOff = if (tkVer == 1) tkhdOff + 88 else tkhdOff + 76
                if (dimOff + 8 <= tkhd.third) {
                    val w = ByteBuffer.wrap(moovCopy, dimOff, 4).order(ByteOrder.BIG_ENDIAN).int
                    val h = ByteBuffer.wrap(moovCopy, dimOff + 4, 4).order(ByteOrder.BIG_ENDIAN).int
                    if (w > 0 && h > 0) {
                        videoWidthFixed = w
                        videoHeightFixed = h
                    }
                }
                break
            }
        }

        val tmpOut = File(outFile.parentFile, "${outFile.nameWithoutExtension}.sub_tmp.mp4")
        if (tmpOut.exists()) tmpOut.delete()
        val moovEnd = moovSpan.start + moovSpan.size
        val fileLen = avMp4.length()

        var subMdatPayloadOffset = 0L
        FileInputStream(avMp4).use { fis ->
            FileOutputStream(tmpOut).use { fos ->
                copyRange(fis, fos, 0L, moovSpan.start)
                if (moovEnd < fileLen) {
                    // Replace original moov with a same-sized `free` box so all existing stco/co64 offsets stay valid
                    writeFreeBox(fos, moovSpan.size)
                    copyRange(fis, fos, moovEnd, fileLen - moovEnd)
                    subMdatPayloadOffset = fileLen + 8L
                } else {
                    subMdatPayloadOffset = moovSpan.start + 8L
                }

                // Write subtitle `mdat` box
                val mdatSize = 8L + subMdatPayload.size.toLong()
                fos.write(u32Bytes(mdatSize.toInt()))
                fos.write("mdat".toByteArray(Charsets.US_ASCII))
                fos.write(subMdatPayload)

                // Build new `trak` box and write updated `moov`
                val movieDur = if (movieTimescale > 0L) {
                    (totalSubDurationMs * movieTimescale) / SUBTITLE_TIMESCALE
                } else totalSubDurationMs
                val subTrak = buildTx3gTrakBox(
                    trackId = assignedTrackId,
                    movieDuration = movieDur,
                    subDurationMs = totalSubDurationMs,
                    widthFixed = videoWidthFixed,
                    heightFixed = videoHeightFixed,
                    sampleDurations = sampleDurations,
                    sampleSizes = sampleSizes,
                    mdatPayloadOffset = subMdatPayloadOffset
                )
                val newMoovSize = 8 + moovCopy.size + subTrak.size
                fos.write(u32Bytes(newMoovSize))
                fos.write("moov".toByteArray(Charsets.US_ASCII))
                fos.write(moovCopy)
                fos.write(subTrak)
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
        mdatPayloadOffset: Long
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

        // co64 (64-bit chunk offset for >4GB safety)
        val co64Payload = ByteArrayOutputStream().apply {
            val d = DataOutputStream(this)
            d.writeInt(0)
            d.writeInt(1)
            d.writeLong(mdatPayloadOffset)
        }.toByteArray()

        val stblBox = box(
            "stbl",
            box("stsd", stsdPayload) +
                box("stts", sttsPayload) +
                box("stsc", stscPayload) +
                box("stsz", stszPayload) +
                box("co64", co64Payload)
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
                    val mdia = findChildBoxes(moovBuf, tStart + 8, tEnd).firstOrNull { it.first == "mdia" } ?: continue
                    val mdiaKids = findChildBoxes(moovBuf, mdia.second + 8, mdia.third)
                    val hdlr = mdiaKids.firstOrNull { it.first == "hdlr" } ?: continue
                    val hdlrType = String(moovBuf, hdlr.second + 16, 4, Charsets.US_ASCII)
                    if (hdlrType != "sbtl" && hdlrType != "text") continue

                    val mdhd = mdiaKids.firstOrNull { it.first == "mdhd" } ?: continue
                    val mdhdOff = mdhd.second + 8
                    val mdhdVer = moovBuf[mdhdOff].toInt() and 0xFF
                    val bb = ByteBuffer.wrap(moovBuf).order(ByteOrder.BIG_ENDIAN)
                    val timescale = if (mdhdVer == 1) {
                        bb.getInt(mdhdOff + 20).toLong() and 0xFFFFFFFFL
                    } else {
                        bb.getInt(mdhdOff + 12).toLong() and 0xFFFFFFFFL
                    }.coerceAtLeast(1L)

                    val minf = mdiaKids.firstOrNull { it.first == "minf" } ?: continue
                    val stbl = findChildBoxes(moovBuf, minf.second + 8, minf.third)
                        .firstOrNull { it.first == "stbl" } ?: continue
                    val stblKids = findChildBoxes(moovBuf, stbl.second + 8, stbl.third)

                    // Parse stts -> durations in ticks
                    val stts = stblKids.firstOrNull { it.first == "stts" } ?: continue
                    val sttsCount = bb.getInt(stts.second + 12)
                    val durationsTicks = mutableListOf<Long>()
                    var p = stts.second + 16
                    for (i in 0 until sttsCount) {
                        if (p + 8 > stts.third) break
                        val cnt = bb.getInt(p)
                        val delta = bb.getInt(p + 4).toLong() and 0xFFFFFFFFL
                        repeat(cnt.coerceAtMost(200_000)) { durationsTicks.add(delta) }
                        p += 8
                    }

                    // Parse stsz -> per-sample byte sizes
                    val stsz = stblKids.firstOrNull { it.first == "stsz" } ?: continue
                    val fixedSz = bb.getInt(stsz.second + 12)
                    val sampleCount = bb.getInt(stsz.second + 16)
                    val sampleSizes = IntArray(sampleCount)
                    if (fixedSz > 0) {
                        sampleSizes.fill(fixedSz)
                    } else {
                        var sp = stsz.second + 20
                        for (i in 0 until sampleCount) {
                            if (sp + 4 > stsz.third) break
                            sampleSizes[i] = bb.getInt(sp)
                            sp += 4
                        }
                    }

                    // Parse stco or co64 -> chunk offsets
                    val chunkOffsets: LongArray = stblKids.firstOrNull { it.first == "co64" }?.let { co64 ->
                        val cnt = bb.getInt(co64.second + 12)
                        LongArray(cnt) { idx -> bb.getLong(co64.second + 16 + idx * 8) }
                    } ?: stblKids.firstOrNull { it.first == "stco" }?.let { stco ->
                        val cnt = bb.getInt(stco.second + 12)
                        LongArray(cnt) { idx -> bb.getInt(stco.second + 16 + idx * 4).toLong() and 0xFFFFFFFFL }
                    } ?: continue

                    // Parse stsc -> (firstChunk1Based, samplesPerChunk)
                    val stsc = stblKids.firstOrNull { it.first == "stsc" } ?: continue
                    val stscCnt = bb.getInt(stsc.second + 12)
                    val stscRows = mutableListOf<Pair<Int, Int>>()
                    var cp = stsc.second + 16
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
