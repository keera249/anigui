package com.anigui.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.io.IOException
import java.net.URI
import java.net.URLEncoder

object MiruroClient {

    private fun unescapeJs(s: String): String =
        s.replace("\\\"", "\"")
            .replace("\\'", "'")
            .replace("\\\\", "\\")
            .replace("\\u002F", "/")
            .replace("\\/", "/")

    fun search(miruroBase: String, query: String, exactMatch: Boolean = false): List<AnimeSearchResult> {
        val base = miruroBase.trim().trimEnd('/').ifBlank { DEFAULT_MIRURO_BASE }
        val encoded = URLEncoder.encode(query.replace('+', ' ').trim(), "UTF-8").replace("+", "%20")
        val html = HttpClient.getText("$base/search?q=$encoded", timeoutSec = 12)
        val parsed = parseSearchHtml(html)
        return if (exactMatch) filterExactMatches(parsed, query) else parsed
    }

    fun parseSearchHtml(html: String): List<AnimeSearchResult> {
        val out = mutableListOf<AnimeSearchResult>()
        val seen = hashSetOf<String>()

        val idRe = Regex("""(?:^|[{,])id:"([^"]+)"""")
        val extRe = Regex("""external_ids:\{(.*?)\},title:""")
        val alRe = Regex("""anilist:\["([^"]+)"\]""")
        val malRe = Regex("""mal:\["([^"]+)"\]""")
        val titleBlockRe = Regex("""title:\{(.*?)\},format:""")
        val engRe = Regex("""english:"((?:\\.|[^"\\])*)"""")
        val romRe = Regex("""romaji:"((?:\\.|[^"\\])*)"""")
        val fmtRe = Regex("""format:"?([A-Za-z0-9_]+)"?""")
        val statusRe = Regex("""status:"?([A-Za-z0-9_ ]+)"?""")

        for (line in html.lineSequence()) {
            val start = line.indexOf("items:[")
            if (start < 0) continue
            val afterStart = start + "items:[".length
            val end = line.indexOf("],entityItems:", afterStart)
            val body = if (end > afterStart) line.substring(afterStart, end) else line.substring(afterStart)
            val chunks = body.split("},{id:\"")
            for ((idx, rawChunk) in chunks.withIndex()) {
                val chunk = if (idx == 0) rawChunk else "id:\"$rawChunk"
                val miruroId = idRe.find(chunk)?.groupValues?.get(1)?.trim().orEmpty()
                if (miruroId.isBlank()) continue
                val extBlock = extRe.find(chunk)?.groupValues?.get(1).orEmpty()
                val anilistId = alRe.find(extBlock)?.groupValues?.get(1)?.trim().orEmpty()
                if (anilistId.isBlank()) continue
                val malId = malRe.find(extBlock)?.groupValues?.get(1)?.trim().orEmpty()
                val tBlock = titleBlockRe.find(chunk)?.groupValues?.get(1).orEmpty()
                val english = engRe.find(tBlock)?.groupValues?.get(1)?.let { unescapeJs(it) }?.trim().orEmpty()
                val romaji = romRe.find(tBlock)?.groupValues?.get(1)?.let { unescapeJs(it) }?.trim().orEmpty()
                val display = english.ifBlank { romaji.ifBlank { miruroId } }
                val fmtRaw = fmtRe.find(chunk)?.groupValues?.get(1).orEmpty()
                val fmt = if (fmtRaw.equals("null", ignoreCase = true)) "" else fmtRaw
                val statusRaw = statusRe.find(chunk)?.groupValues?.get(1)?.trim().orEmpty()
                val mediaStatus = if (statusRaw.equals("null", ignoreCase = true)) "" else statusRaw
                if (isUnreleasedMedia(rawStatus = mediaStatus, releaseDate = null, seasonYear = null, hasRating = false, strictMissingDate = false)) {
                    continue
                }
                val key = "$anilistId:$miruroId"
                if (!seen.add(key)) continue
                out.add(
                    AnimeSearchResult(
                        animeId = "$anilistId:$miruroId:$malId",
                        anilistId = anilistId,
                        miruroId = miruroId,
                        malId = malId,
                        title = display,
                        englishTitle = english,
                        romajiTitle = romaji,
                        format = fmt,
                        mediaStatus = mediaStatus
                    )
                )
            }
        }
        return out
    }

    private fun normTitle(s: String): String =
        s.lowercase().trim().replace(Regex("\\s+"), " ")

    fun filterExactMatches(items: List<AnimeSearchResult>, query: String): List<AnimeSearchResult> {
        val q = normTitle(query)
        val matched = items.filter {
            normTitle(it.title) == q ||
                (it.englishTitle.isNotBlank() && normTitle(it.englishTitle) == q) ||
                (it.romajiTitle.isNotBlank() && normTitle(it.romajiTitle) == q)
        }
        if (matched.isEmpty()) throw IOException("No exact title match found for \"$query\"")
        return matched
    }

    fun fetchEpisodes(miruroBase: String, miruroId: String): List<String> {
        val base = miruroBase.trim().trimEnd('/').ifBlank { DEFAULT_MIRURO_BASE }
        val html = HttpClient.getText("$base/watch/$miruroId/x?ep=1", timeoutSec = 12)
        return parseEpisodesHtml(html)
    }

    fun parseEpisodesHtml(html: String): List<String> {
        val re = Regex("""(?:[,{;]number:|[.]number=)([0-9]+(?:[.][0-9]+)?)""")
        val byNum = linkedMapOf<String, Pair<Double, String>>()
        for (m in re.findAll(html)) {
            val raw = m.groupValues[1]
            val num = raw.toDoubleOrNull() ?: continue
            val key = "%.6f".format(java.util.Locale.US, num)
            if (!byNum.containsKey(key)) {
                byNum[key] = num to raw
            }
        }
        return byNum.values.sortedBy { it.first }.map { it.second }
    }

    fun parseSkipTimesHtml(html: String): String {
        val re = Regex("""\{kind:"(intro|outro|op|ed|recap)",start:([0-9]+(?:\.[0-9]+)?),end:([0-9]+(?:\.[0-9]+)?)\}""")
        val seen = linkedSetOf<String>()
        for (m in re.findAll(html)) {
            seen.add("${m.groupValues[1]}:${m.groupValues[2]}-${m.groupValues[3]}")
        }
        return seen.joinToString(",")
    }

    fun parseSkipSegments(skipTimesStr: String): List<SkipSegment> {
        if (skipTimesStr.isBlank()) return emptyList()
        val out = mutableListOf<SkipSegment>()
        for (tok in skipTimesStr.split(',')) {
            val parts = tok.trim().split(':')
            if (parts.size != 2) continue
            val kind = when (parts[0].lowercase()) {
                "intro", "op", "opening", "mixed-op" -> "op"
                "outro", "ed", "ending", "mixed-ed" -> "ed"
                "recap" -> "recap"
                else -> continue
            }
            val range = parts[1].split('-')
            if (range.size != 2) continue
            val start = range[0].toDoubleOrNull() ?: continue
            val end = range[1].toDoubleOrNull() ?: continue
            if (end > start) out.add(SkipSegment(kind, start, end))
        }
        return out
    }

    suspend fun fetchStreams(
        miruroBase: String,
        miruroId: String,
        epNo: String,
        mode: WatchMode
    ): Pair<List<StreamCandidate>, String> = coroutineScope {
        val base = miruroBase.trim().trimEnd('/').ifBlank { DEFAULT_MIRURO_BASE }
        val html = HttpClient.getText("$base/watch/$miruroId/x?ep=$epNo", timeoutSec = 12)
        val skipTimes = parseSkipTimesHtml(html)
        val rawCandidates = parseMediaPageRaw(html, mode, skipTimes)

        // Pre-fetch all unique HLS master playlists in parallel
        val uniqueHls = rawCandidates.filter { it.isHls }.map { Triple(it.videoUrl, it.referer, it.origin) }.distinct()
        val m3u8Map = uniqueHls.map { (url, refr, orig) ->
            async(Dispatchers.IO) {
                val headers = buildMap {
                    if (refr.isNotBlank()) put("Referer", refr)
                    if (orig.isNotBlank()) put("Origin", orig)
                }
                val content = runCatching { HttpClient.getText(url, headers, timeoutSec = 8) }.getOrNull()
                url to content
            }
        }.awaitAll().toMap()

        val expanded = mutableListOf<StreamCandidate>()
        for (rc in rawCandidates) {
            if (!rc.isHls) {
                expanded.add(rc)
            } else {
                val m3u8 = m3u8Map[rc.videoUrl]
                if (m3u8 != null && m3u8.contains("#EXTM3U")) {
                    val (audioUrl, variants) = parseM3u8(m3u8, rc.videoUrl)
                    for ((q, vUrl) in variants) {
                        expanded.add(
                            rc.copy(
                                quality = q,
                                videoUrl = vUrl,
                                audioUrl = audioUrl.ifBlank { rc.audioUrl }
                            )
                        )
                    }
                } else {
                    expanded.add(rc)
                }
            }
        }

        val sorted = expanded.withIndex()
            .sortedWith(compareByDescending<IndexedValue<StreamCandidate>> { it.value.qualityRank() }.thenBy { it.index })
            .map { it.value }
        sorted to skipTimes
    }

    private fun parseMediaPageRaw(html: String, mode: WatchMode, skipTimes: String): List<StreamCandidate> {
        val wantedTracks = if (mode == WatchMode.Dub) listOf("dub") else listOf("ssub", "sub")
        var hoistedPrefix = ""
        var tracksBody = ""
        for (line in html.lineSequence()) {
            val idx = line.indexOf("tracks:[")
            if (idx >= 0) {
                hoistedPrefix = line.substring(0, idx)
                val start = idx + "tracks:[".length
                val end = line.indexOf("],config:", start)
                tracksBody = if (end > start) line.substring(start, end) else line.substring(start)
                break
            }
        }
        if (tracksBody.isBlank()) return emptyList()

        // Split tracks
        val trackSections = splitByToken(tracksBody, "{track:\"")
        val byTrackKind = linkedMapOf<String, MutableList<StreamCandidate>>()

        val refererRe = Regex("""Referer:"([^"]+)"""")
        val originRe = Regex("""Origin:"([^"]+)"""")
        val originFromRefRe = Regex("""^(https?://[^/]+)""")
        val urlRe = Regex("""(?:^|[,{])url:"([^"]+)"""")
        val formatRe = Regex("""format:"([^"]+)"""")
        val qualityRe = Regex("""quality:"([^"]+)"""")
        val serverRe = Regex("""(?:^|[,{])server:"([^"]+)"""")
        val providerRe = Regex("""(?:^|[,{])provider:"([^"]+)"""")

        for (tSec in trackSections) {
            val trackName = tSec.substringBefore("\"").lowercase()
            if (trackName !in wantedTracks) continue

            val provSections = splitByToken(tSec, "{provider:\"")
            for (pSec in provSections) {
                val providerName = providerRe.find("{provider:\"$pSec")?.groupValues?.get(1)?.trim().orEmpty()
                val subRef = extractProviderSubtitle(pSec, hoistedPrefix)

                val srvSections = splitByToken(pSec, "{server:\"")
                for (sSec in srvSections) {
                    val srvName = serverRe.find("{server:\"$sSec")?.groupValues?.get(1)?.trim().orEmpty()
                    val displayServer = if (providerName.isNotBlank() && !srvName.equals(providerName, ignoreCase = true)) {
                        "$providerName / $srvName"
                    } else {
                        srvName.ifBlank { providerName.ifBlank { "Miruro" } }
                    }

                    val refr = refererRe.find(sSec)?.groupValues?.get(1)?.let { unescapeJs(it) }.orEmpty()
                    var orig = originRe.find(sSec)?.groupValues?.get(1)?.let { unescapeJs(it) }.orEmpty()
                    if (orig.isBlank() && refr.isNotBlank()) {
                        orig = originFromRefRe.find(refr)?.groupValues?.get(1).orEmpty()
                    }

                    val streamsIdx = sSec.indexOf("streams:[")
                    if (streamsIdx < 0) continue
                    val streamListBody = extractBracketContent(sSec, streamsIdx + "streams:".length) ?: continue
                    val streamObjs = streamListBody.split("},{url:\"")
                    for ((i, rawObj) in streamObjs.withIndex()) {
                        val objStr = if (i == 0) rawObj else "url:\"$rawObj"
                        val vUrl = urlRe.find(objStr)?.groupValues?.get(1)?.let { unescapeJs(it) }.orEmpty()
                        if (vUrl.isBlank() || !vUrl.startsWith("http")) continue
                        val fmt = formatRe.find(objStr)?.groupValues?.get(1).orEmpty().lowercase()
                        val qual = qualityRe.find(objStr)?.groupValues?.get(1).orEmpty().ifBlank { "default" }
                        val isHls = fmt.contains("hls") || vUrl.contains(".m3u8", ignoreCase = true)
                        byTrackKind.getOrPut(trackName) { mutableListOf() }.add(
                            StreamCandidate(
                                quality = qual,
                                server = displayServer,
                                videoUrl = vUrl,
                                referer = refr,
                                origin = orig,
                                isHls = isHls,
                                subtitle = subRef,
                                skipTimes = skipTimes
                            )
                        )
                    }
                }
            }
        }

        for (tk in wantedTracks) {
            val list = byTrackKind[tk]
            if (!list.isNullOrEmpty()) return list
        }
        return emptyList()
    }

    private fun splitByToken(text: String, token: String): List<String> {
        val out = mutableListOf<String>()
        var pos = 0
        while (true) {
            val idx = text.indexOf(token, pos)
            if (idx < 0) break
            val start = idx + token.length
            val next = text.indexOf(token, start)
            if (next < 0) {
                out.add(text.substring(start))
                break
            } else {
                out.add(text.substring(start, next))
                pos = next
            }
        }
        return out
    }

    private fun extractBracketContent(s: String, openIdx: Int): String? {
        if (openIdx >= s.length || s[openIdx] != '[') return null
        var depth = 0
        var inStr = false
        var esc = false
        for (i in openIdx until s.length) {
            val c = s[i]
            if (esc) {
                esc = false
                continue
            }
            if (c == '\\' && inStr) {
                esc = true
                continue
            }
            if (c == '"') {
                inStr = !inStr
                continue
            }
            if (!inStr) {
                if (c == '[') depth++
                else if (c == ']') {
                    depth--
                    if (depth == 0) return s.substring(openIdx + 1, i)
                }
            }
        }
        return null
    }

    internal fun extractProviderSubtitle(providerSection: String, hoistedPrefix: String): RawSubtitleRef {
        val inlineBlocks = mutableListOf<String>()
        var pos = 0
        while (true) {
            val idx = providerSection.indexOf("subtitles:[", pos)
            if (idx < 0) break
            val content = extractBracketContent(providerSection, idx + "subtitles:".length)
            if (content != null) {
                inlineBlocks.add(content)
                pos = idx + "subtitles:[".length + content.length + 1
            } else {
                break
            }
        }
        if (inlineBlocks.isEmpty()) {
            inlineBlocks.add(providerSection)
        }

        val hoistedBlocks = mutableListOf<String>()
        val varRefRe = Regex("""subtitles:([A-Za-z_$][A-Za-z0-9_$]*)[,}]""")
        for (m in varRefRe.findAll(providerSection)) {
            val varName = m.groupValues[1]
            if (varName == "null" || varName == "void" || varName == "undefined") continue
            val escaped = Regex.escape(varName)
            // Indexed assignments: varName[0]={...}
            val idxAssignRe = Regex("""(?:^|[^A-Za-z0-9_$])$escaped\[\d+\]=(\{[^}]*\})""")
            val indexedMatches = idxAssignRe.findAll(hoistedPrefix).map { it.groupValues[1] }.toList()
            if (indexedMatches.isNotEmpty()) {
                hoistedBlocks.add(indexedMatches.joinToString(","))
            }
            // Array literal: varName=[...]
            val arrAssignRe = Regex("""(?:^|[^A-Za-z0-9_$])$escaped=\[""")
            val arrMatch = arrAssignRe.find(hoistedPrefix)
            if (arrMatch != null) {
                val bracketPos = hoistedPrefix.indexOf('[', arrMatch.range.first)
                if (bracketPos >= 0) {
                    extractBracketContent(hoistedPrefix, bracketPos)?.let { hoistedBlocks.add(it) }
                }
            }
        }

        val splitObjRe = Regex("""\}\s*,\s*\{""")
        val urlRe = Regex("""(?:file|url):"([^"]+)"""")
        val forcedRe = Regex("""label:"[^"]*(?:forced|signs)""", RegexOption.IGNORE_CASE)
        val arRe = Regex("""language:"[Aa][Rr](?:-[^"]+|a|abic)?"|label:"[Aa]rabic|label:"[^"]*العربية""")
        val enRe = Regex("""language:"en(?:-[^"]+|g)?"|language:"[Ee]nglish"|label:"[Ee]nglish""")
        val defRe = Regex("""[,{]default:true[,}]""")

        fun pickMatch(blocks: List<String>, langRe: Regex): String? {
            var chosen: String? = null
            for (b in blocks) {
                val objs = splitObjRe.split(b).map { part ->
                    "{" + part.trim('{', '}') + "}"
                }
                for (obj in objs) {
                    if (!langRe.containsMatchIn(obj) || forcedRe.containsMatchIn(obj)) continue
                    val u = urlRe.find(obj)?.groupValues?.get(1)?.let { unescapeJs(it) }?.trim() ?: continue
                    if (!u.startsWith("http")) continue
                    if (chosen == null || defRe.containsMatchIn(obj)) {
                        chosen = u
                    }
                }
            }
            return chosen
        }

        pickMatch(inlineBlocks, arRe)?.let { return RawSubtitleRef.NativeArabic(it) }
        pickMatch(hoistedBlocks, arRe)?.let { return RawSubtitleRef.NativeArabic(it) }
        pickMatch(inlineBlocks, enRe)?.let { return RawSubtitleRef.AutoTranslateEnglish(it) }
        pickMatch(hoistedBlocks, enRe)?.let { return RawSubtitleRef.AutoTranslateEnglish(it) }
        return RawSubtitleRef.None
    }

    fun resolveM3u8Url(baseUrl: String, relative: String): String {
        val rel = relative.trim()
        if (rel.startsWith("http://") || rel.startsWith("https://")) return rel
        if (rel.startsWith("//")) return "https:$rel"
        return try {
            URI(baseUrl).resolve(rel).toString()
        } catch (_: Exception) {
            rel
        }
    }

    fun parseM3u8(m3u8: String, playlistUrl: String): Pair<String, List<Pair<String, String>>> {
        var bestAudio = ""
        var audioIsDefault = false
        val uriRe = Regex("""URI="([^"]+)"""")
        val resRe = Regex("""RESOLUTION=\d+x(\d+)""")

        val lines = m3u8.lines().map { it.trim() }
        val variants = mutableListOf<Triple<Int, Int, Pair<String, String>>>()

        for (i in lines.indices) {
            val line = lines[i]
            if (line.startsWith("#EXT-X-MEDIA:") && line.contains("TYPE=AUDIO")) {
                val u = uriRe.find(line)?.groupValues?.get(1)
                if (!u.isNullOrBlank()) {
                    val isDef = line.contains("DEFAULT=YES")
                    if (bestAudio.isBlank() || (isDef && !audioIsDefault)) {
                        bestAudio = resolveM3u8Url(playlistUrl, u)
                        audioIsDefault = isDef
                    }
                }
            } else if (line.startsWith("#EXT-X-STREAM-INF:")) {
                val height = resRe.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                val qLabel = if (height > 0) "${height}p" else "default"
                var nextUrl = ""
                for (j in (i + 1) until lines.size) {
                    val l = lines[j]
                    if (l.isNotBlank() && !l.startsWith("#")) {
                        nextUrl = resolveM3u8Url(playlistUrl, l)
                        break
                    }
                }
                if (nextUrl.isNotBlank()) {
                    variants.add(Triple(height, i, qLabel to nextUrl))
                }
            }
        }

        if (variants.isEmpty()) {
            return bestAudio to listOf("default" to playlistUrl)
        }
        val sorted = variants.sortedWith(compareByDescending<Triple<Int, Int, Pair<String, String>>> { it.first }.thenBy { it.second })
            .map { it.third }
        return bestAudio to sorted
    }

    fun selectQualityIndex(candidates: List<StreamCandidate>, pref: String): Int {
        if (candidates.isEmpty()) return 0
        val p = pref.trim().lowercase()
        var idx = when {
            p.isBlank() || p == "best" -> 0
            p == "worst" -> {
                val lastValid = candidates.indexOfLast { it.qualityRank() >= 100 }
                if (lastValid >= 0) lastValid else candidates.lastIndex
            }
            else -> {
                val exact = candidates.indexOfFirst {
                    it.quality.equals(p, ignoreCase = true) ||
                        "${it.quality} ${it.server}".contains(p, ignoreCase = true)
                }
                if (exact >= 0) exact else {
                    val wantRank = Regex("""(\d+)""").find(p)?.groupValues?.get(1)?.toIntOrNull()
                    if (wantRank != null) {
                        candidates.withIndex()
                            .minWithOrNull(
                                compareBy<IndexedValue<StreamCandidate>> { kotlin.math.abs(it.value.qualityRank() - wantRank) }
                                    .thenByDescending { it.value.qualityRank() }
                                    .thenBy { it.index }
                            )?.index ?: 0
                    } else 0
                }
            }
        }

        // Arabic subtitle auto-promotion matching E-MA exactly
        val chosen = candidates[idx]
        if (chosen.subtitle !is RawSubtitleRef.NativeArabic) {
            val sameQArabic = candidates.indexOfFirst {
                it.quality.equals(chosen.quality, ignoreCase = true) && it.subtitle is RawSubtitleRef.NativeArabic
            }
            if (sameQArabic >= 0) {
                idx = sameQArabic
            } else {
                val anyArabic = candidates.indexOfFirst { it.subtitle is RawSubtitleRef.NativeArabic }
                if (anyArabic >= 0) {
                    idx = anyArabic
                } else if (chosen.subtitle is RawSubtitleRef.None) {
                    val sameQEn = candidates.indexOfFirst {
                        it.quality.equals(chosen.quality, ignoreCase = true) && it.subtitle is RawSubtitleRef.AutoTranslateEnglish
                    }
                    if (sameQEn >= 0) {
                        idx = sameQEn
                    } else {
                        val anyEn = candidates.indexOfFirst { it.subtitle is RawSubtitleRef.AutoTranslateEnglish }
                        if (anyEn >= 0) idx = anyEn
                    }
                }
            }
        }
        return idx
    }
}
