package com.anigui.app.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlin.math.roundToInt

data class GenreStat(
    val key: String,
    val labelAr: String,
    val labelEn: String,
    val count: Int,
    val percent: Int
)

data class ViewerBadge(
    val labelAr: String,
    val labelEn: String
)

data class WatchStats(
    val totalHours: Double,
    val totalEpisodesWatched: Int,
    val animeCount: Int,
    val seriesCount: Int,
    val moviesCount: Int,
    val topGenres: List<GenreStat>,
    val completionRatePercent: Int,
    val badge: ViewerBadge,
    val currentlyWatching: List<AnimeSearchResult>
) {
    val isEmpty: Boolean
        get() = animeCount == 0 && seriesCount == 0 && moviesCount == 0 &&
            totalEpisodesWatched == 0 && totalHours < 0.05 && currentlyWatching.isEmpty()
}

data class TasteMatchResult(
    val percent: Int,
    val sharedTitles: List<AnimeSearchResult>
)

object WatchStatsCalculator {

    private fun cleanId(raw: String): String =
        raw.trim().removePrefix("al:").substringBefore("::").trim()

    private fun inferKind(id: String, catalogItem: AnimeSearchResult?): MediaKind = when {
        id.startsWith("mv_") -> MediaKind.Movie
        id.startsWith("tv_") -> MediaKind.Series
        else -> catalogItem?.inferredMediaKind() ?: MediaKind.Anime
    }

    private fun parseEpOrdinal(epNo: String): Int? {
        val trimmed = epNo.trim()
        trimmed.toIntOrNull()?.let { if (it > 0) return it }
        trimmed.toDoubleOrNull()?.let { if (it > 0.0) return it.toInt().coerceAtLeast(1) }
        CinemaClient.parseSeasonEpisodeToken(trimmed)?.let { (s, e) ->
            return (s - 1).coerceAtLeast(0) * 100 + e
        }
        return null
    }

    fun computeForFriend(
        library: LibraryState,
        friendHistory: List<FriendHistoryItem>
    ): WatchStats {
        val adapted = friendHistory.map { h ->
            WatchHistoryEntry(
                epNo = h.ep,
                anilistId = cleanId(h.id),
                title = h.title,
                timestamp = h.ts,
                resume = null
            )
        }
        return compute(library = library, history = adapted, cwHidden = emptyMap())
    }

    private fun isPlanToWatchList(list: StatusList): Boolean = list.isPlanToWatchList()

    fun compute(
        library: LibraryState,
        history: List<WatchHistoryEntry>,
        cwHidden: Map<String, HiddenCwEntry> = emptyMap()
    ): WatchStats {
        val catalogMap = buildMap<String, AnimeSearchResult> {
            for ((k, v) in library.catalog) {
                put(cleanId(k), v)
            }
        }

        val planToWatchIds = linkedSetOf<String>()
        val nonPtwStatusListIds = linkedSetOf<String>()
        for (sl in library.statusLists) {
            val target = if (isPlanToWatchList(sl)) planToWatchIds else nonPtwStatusListIds
            for (raw in sl.items) {
                val cid = cleanId(raw)
                if (cid.isNotBlank()) target.add(cid)
            }
        }
        nonPtwStatusListIds.removeAll(planToWatchIds)

        val completedIds = library.statusLists
            .firstOrNull { it.id.trim().equals("completed", ignoreCase = true) }
            ?.items
            ?.map { cleanId(it) }
            ?.filter { it.isNotBlank() && it !in planToWatchIds }
            ?.toSet()
            .orEmpty()

        val historyById = linkedMapOf<String, MutableList<WatchHistoryEntry>>()
        for (h in history) {
            val cid = cleanId(h.anilistId)
            if (cid.isBlank() || cid in planToWatchIds) continue
            historyById.getOrPut(cid) { mutableListOf() }.add(h)
        }

        val candidateIds = linkedSetOf<String>()
        candidateIds.addAll(nonPtwStatusListIds)
        candidateIds.addAll(historyById.keys)
        candidateIds.removeAll(planToWatchIds)

        var animeCount = 0
        var seriesCount = 0
        var moviesCount = 0
        var totalMinutes = 0.0
        var totalEpisodesWatched = 0

        val genreCounts = linkedMapOf<String, Int>()
        var totalGenreMentions = 0

        for (cid in candidateIds) {
            val cat = catalogMap[cid]
            val kind = inferKind(cid, cat)
            val entries = historyById[cid].orEmpty()
            val isCompleted = cid in completedIds

            var itemMinutes = 0.0
            var itemWatchedEps = 0

            if (kind == MediaKind.Movie) {
                val activeResume = entries.firstNotNullOfOrNull { it.resume }
                val defaultMin = 110.0
                if (isCompleted) {
                    val durMin = activeResume?.durationSecs?.takeIf { it > 600.0 }?.div(60.0) ?: defaultMin
                    itemMinutes = durMin
                    itemWatchedEps = 1
                } else if (entries.isNotEmpty()) {
                    if (activeResume != null) {
                        val frac = activeResume.fraction()
                        if (frac >= 0.50f) {
                            val durMin = activeResume.durationSecs.takeIf { it > 600.0 }?.div(60.0) ?: defaultMin
                            itemMinutes = durMin
                            itemWatchedEps = 1
                        } else if (activeResume.posSecs > 0.0) {
                            itemMinutes = (activeResume.posSecs / 60.0).coerceAtLeast(0.0)
                        }
                    } else {
                        itemMinutes = defaultMin
                        itemWatchedEps = 1
                    }
                }
            } else {
                val defaultEpMin = if (kind == MediaKind.Series) 45.0 else 24.0
                val distinctEps = entries.map { it.epNo.trim() }.filter { it.isNotBlank() }.toSet().size
                val maxOrd = if (kind == MediaKind.Anime) {
                    entries.mapNotNull { parseEpOrdinal(it.epNo) }.maxOrNull() ?: 0
                } else {
                    0
                }
                val histEps = maxOf(distinctEps, maxOrd)
                val catTotal = cat?.episodesCount?.takeIf { it > 0 } ?: 0
                val watchedEps = if (isCompleted) {
                    maxOf(catTotal, histEps, 1)
                } else {
                    histEps
                }

                if (watchedEps > 0) {
                    val latestResume = entries.firstNotNullOfOrNull { it.resume }
                    if (!isCompleted && latestResume != null && latestResume.posSecs >= 0.0) {
                        val epMin = latestResume.durationSecs.takeIf { it > 300.0 }?.div(60.0) ?: defaultEpMin
                        val fullEps = (watchedEps - 1).coerceAtLeast(0)
                        itemMinutes = fullEps * epMin + (latestResume.posSecs / 60.0)
                        itemWatchedEps = if (latestResume.fraction() >= 0.85f) watchedEps else fullEps
                    } else {
                        itemMinutes = watchedEps * defaultEpMin
                        itemWatchedEps = watchedEps
                    }
                }
            }

            if (!isCompleted && itemWatchedEps <= 0 && itemMinutes <= 0.0) {
                continue
            }

            totalMinutes += itemMinutes
            totalEpisodesWatched += itemWatchedEps

            when (kind) {
                MediaKind.Anime -> animeCount++
                MediaKind.Series -> seriesCount++
                MediaKind.Movie -> moviesCount++
            }

            if (cat != null && cat.genres.isNotEmpty()) {
                val seenForTitle = hashSetOf<String>()
                for (g in cat.genres) {
                    val key = GenreCatalog.normalizeKey(g)
                    if (key.isNotBlank() && seenForTitle.add(key)) {
                        genreCounts[key] = (genreCounts[key] ?: 0) + 1
                        totalGenreMentions++
                    }
                }
            }
        }

        val topGenres = genreCounts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .take(3)
            .map { (key, count) ->
                val def = GenreCatalog.findDef(key)
                GenreStat(
                    key = key,
                    labelAr = def?.labelAr ?: key,
                    labelEn = def?.labelEn ?: key,
                    count = count,
                    percent = if (totalGenreMentions > 0) ((count * 100.0) / totalGenreMentions).roundToInt().coerceIn(1, 100) else 0
                )
            }

        val completionRate = if (nonPtwStatusListIds.isNotEmpty()) {
            val completedInLists = nonPtwStatusListIds.count { it in completedIds }
            ((completedInLists * 100.0) / nonPtwStatusListIds.size).roundToInt().coerceIn(0, 100)
        } else {
            0
        }

        val badge = deriveViewerBadge(animeCount, seriesCount, moviesCount, topGenres.firstOrNull()?.key)

        // Currently Watching preview (up to 3 titles: watching status list first, then recent non-finished history)
        val watchingListIds = library.statusLists
            .firstOrNull { it.id == "watching" }
            ?.items
            ?.map { cleanId(it) }
            ?.filter { it.isNotBlank() && it !in planToWatchIds }
            .orEmpty()

        val previewIds = linkedSetOf<String>()
        for (id in watchingListIds) {
            if (previewIds.size >= 3) break
            previewIds.add(id)
        }
        if (previewIds.size < 3) {
            for (h in history) {
                if (previewIds.size >= 3) break
                val cid = cleanId(h.anilistId)
                if (cid.isBlank() || cid in completedIds || cid in planToWatchIds) continue
                val hidden = cwHidden[cid]
                if (hidden != null) {
                    val cut = hidden.effectiveHiddenAt()
                    val ts = h.resume?.savedAt ?: h.timestamp
                    if (ts <= cut) continue
                }
                previewIds.add(cid)
            }
        }

        val currentlyWatching = previewIds.map { cid ->
            catalogMap[cid] ?: run {
                val histTitle = historyById[cid]?.firstOrNull()?.title?.takeIf { it.isNotBlank() } ?: cid
                val kind = inferKind(cid, null)
                AnimeSearchResult(
                    animeId = if (kind.isCinema()) cid else "$cid::",
                    anilistId = cid,
                    title = histTitle,
                    format = when (kind) {
                        MediaKind.Movie -> "MOVIE"
                        MediaKind.Series -> "SERIES"
                        MediaKind.Anime -> ""
                    },
                    mediaKind = kind,
                    imdbId = cid.removePrefix("mv_").removePrefix("tv_").takeIf { it != cid && it.startsWith("tt") }
                )
            }
        }

        return WatchStats(
            totalHours = (totalMinutes / 60.0),
            totalEpisodesWatched = totalEpisodesWatched,
            animeCount = animeCount,
            seriesCount = seriesCount,
            moviesCount = moviesCount,
            topGenres = topGenres,
            completionRatePercent = completionRate,
            badge = badge,
            currentlyWatching = currentlyWatching
        )
    }

    private fun deriveViewerBadge(
        animeCount: Int,
        seriesCount: Int,
        moviesCount: Int,
        topGenreKey: String?
    ): ViewerBadge {
        if (moviesCount > animeCount && moviesCount > seriesCount && moviesCount >= 2) {
            return ViewerBadge("عاشق السينما", "Cinema Buff")
        }
        if (seriesCount > animeCount && seriesCount > moviesCount && seriesCount >= 2) {
            return ViewerBadge("مدمن مسلسلات", "Series Binger")
        }
        return when (topGenreKey) {
            "mystery", "psychological" -> ViewerBadge("عاشق الغموض", "Mystery Sleuth")
            "action" -> ViewerBadge("بطل الأكشن", "Action Seeker")
            "fantasy", "supernatural" -> ViewerBadge("رحالة الخيال", "Fantasy Explorer")
            "romance" -> ViewerBadge("قلب رومانسي", "Romance Fan")
            "comedy", "slice_of_life" -> ViewerBadge("روح مرحة", "Comedy Lover")
            "scifi", "mecha" -> ViewerBadge("مستكشف الخيال العلمي", "Sci-Fi Voyager")
            "thriller", "horror" -> ViewerBadge("عاشق التشويق", "Thrill Chaser")
            "drama" -> ViewerBadge("متذوق الدراما", "Drama Connoisseur")
            else -> if (animeCount >= seriesCount && animeCount >= moviesCount && animeCount > 0) {
                ViewerBadge("خبير الأنمي", "Anime Connoisseur")
            } else {
                ViewerBadge("مشاهد شغوف", "Avid Viewer")
            }
        }
    }

    fun computeTasteMatch(
        myLibrary: LibraryState,
        myHistory: List<WatchHistoryEntry>,
        friendLibrary: LibraryState,
        friendHistory: List<FriendHistoryItem>
    ): TasteMatchResult {
        val myCatalog = myLibrary.catalog.entries.associate { cleanId(it.key) to it.value }
        val friendCatalog = friendLibrary.catalog.entries.associate { cleanId(it.key) to it.value }

        val myIds = linkedSetOf<String>()
        myLibrary.statusLists.forEach { l -> l.items.forEach { cleanId(it).takeIf(String::isNotBlank)?.let(myIds::add) } }
        myLibrary.collections.forEach { c -> c.items.forEach { cleanId(it).takeIf(String::isNotBlank)?.let(myIds::add) } }
        myHistory.forEach { cleanId(it.anilistId).takeIf(String::isNotBlank)?.let(myIds::add) }

        val friendIds = linkedSetOf<String>()
        friendLibrary.statusLists.forEach { l -> l.items.forEach { cleanId(it).takeIf(String::isNotBlank)?.let(friendIds::add) } }
        friendLibrary.collections.forEach { c -> c.items.forEach { cleanId(it).takeIf(String::isNotBlank)?.let(friendIds::add) } }
        friendHistory.forEach { cleanId(it.id).takeIf(String::isNotBlank)?.let(friendIds::add) }

        if (myIds.isEmpty() || friendIds.isEmpty()) {
            return TasteMatchResult(percent = 0, sharedTitles = emptyList())
        }

        val sharedIds = myIds.intersect(friendIds)
        val unionSize = myIds.union(friendIds).size
        val titleJaccard = if (unionSize > 0) sharedIds.size.toDouble() / unionSize.toDouble() else 0.0
        val minSize = minOf(myIds.size, friendIds.size)
        val titleOverlap = if (minSize > 0) sharedIds.size.toDouble() / minSize.toDouble() else 0.0
        val titleScore = 0.65 * titleOverlap + 0.35 * titleJaccard

        val myGenres = genreVector(myIds, myCatalog)
        val friendGenres = genreVector(friendIds, friendCatalog)
        val genreCosine = cosineSimilarity(myGenres, friendGenres)

        val blended = if (myGenres.isNotEmpty() && friendGenres.isNotEmpty()) {
            0.55 * titleScore + 0.45 * genreCosine
        } else {
            titleScore
        }
        val pct = (blended * 100.0).roundToInt().coerceIn(0, 100)
        val sharedTitles = sharedIds.mapNotNull { cid ->
            friendCatalog[cid] ?: myCatalog[cid] ?: run {
                val title = friendHistory.firstOrNull { cleanId(it.id) == cid }?.title
                    ?: myHistory.firstOrNull { cleanId(it.anilistId) == cid }?.title
                    ?: return@mapNotNull null
                val kind = inferKind(cid, null)
                AnimeSearchResult(
                    animeId = if (kind.isCinema()) cid else "$cid::",
                    anilistId = cid,
                    title = title,
                    mediaKind = kind
                )
            }
        }
        return TasteMatchResult(percent = pct, sharedTitles = sharedTitles)
    }

    private fun genreVector(
        ids: Set<String>,
        catalog: Map<String, AnimeSearchResult>
    ): Map<String, Double> {
        val counts = linkedMapOf<String, Double>()
        for (id in ids) {
            val cat = catalog[id] ?: continue
            val seen = hashSetOf<String>()
            for (g in cat.genres) {
                val key = GenreCatalog.normalizeKey(g)
                if (key.isNotBlank() && seen.add(key)) {
                    counts[key] = (counts[key] ?: 0.0) + 1.0
                }
            }
        }
        return counts
    }

    private fun cosineSimilarity(a: Map<String, Double>, b: Map<String, Double>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        for ((k, va) in a) {
            normA += va * va
            b[k]?.let { vb -> dot += va * vb }
        }
        for (vb in b.values) normB += vb * vb
        val denom = kotlin.math.sqrt(normA) * kotlin.math.sqrt(normB)
        return if (denom > 0.0) (dot / denom).coerceIn(0.0, 1.0) else 0.0
    }
}

data class RecapMonthKey(
    val year: Int,
    val month: Int
) : Comparable<RecapMonthKey> {
    override fun compareTo(other: RecapMonthKey): Int {
        val yc = other.year.compareTo(this.year)
        return if (yc != 0) yc else other.month.compareTo(this.month)
    }

    fun formatLabel(isArabic: Boolean): String {
        val arNames = arrayOf(
            "يناير", "فبراير", "مارس", "أبريل", "مايو", "يونيو",
            "يوليو", "أغسطس", "سبتمبر", "أكتوبر", "نوفمبر", "ديسمبر"
        )
        val enNames = arrayOf(
            "January", "February", "March", "April", "May", "June",
            "July", "August", "September", "October", "November", "December"
        )
        val idx = (month - 1).coerceIn(0, 11)
        val name = if (isArabic) arNames[idx] else enNames[idx]
        return "$name $year"
    }
}

data class RecapTopTitle(
    val anilistId: String,
    val title: String,
    val coverUrl: String?,
    val mediaKind: MediaKind,
    val episodesCount: Int,
    val minutesWatched: Int
)

data class MonthlyRecapStats(
    val monthKey: RecapMonthKey,
    val totalMinutes: Int,
    val completedEpisodes: Int,
    val completedMovies: Int,
    val topTitles: List<RecapTopTitle>,
    val topGenre: GenreStat?,
    val longestStreakDays: Int,
    val activeDays: Int
) {
    val totalHoursPart: Int get() = totalMinutes / 60
    val remainingMinutesPart: Int get() = totalMinutes % 60
    val isEmpty: Boolean
        get() = totalMinutes <= 0 && completedEpisodes == 0 && completedMovies == 0 && topTitles.isEmpty()
}

object MonthlyRecapCalculator {
    private fun cleanId(raw: String): String =
        raw.trim().removePrefix("al:").substringBefore("::").trim()

    private fun inferKind(id: String, cat: AnimeSearchResult?): MediaKind = when {
        id.startsWith("mv_") -> MediaKind.Movie
        id.startsWith("tv_") -> MediaKind.Series
        else -> cat?.inferredMediaKind() ?: MediaKind.Anime
    }

    private fun effectiveEpochSec(entry: WatchHistoryEntry): Long =
        entry.resume?.savedAt?.takeIf { it > 0L } ?: entry.timestamp

    fun availableMonths(
        history: List<WatchHistoryEntry>,
        nowEpochSec: Long = nowUnix(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<RecapMonthKey> {
        val out = sortedSetOf<RecapMonthKey>()
        val nowDate = Instant.ofEpochSecond(nowEpochSec.coerceAtLeast(0L)).atZone(zoneId).toLocalDate()
        out.add(RecapMonthKey(nowDate.year, nowDate.monthValue))
        for (entry in history) {
            val ts = effectiveEpochSec(entry)
            if (ts <= 0L) continue
            val d = Instant.ofEpochSecond(ts).atZone(zoneId).toLocalDate()
            out.add(RecapMonthKey(d.year, d.monthValue))
        }
        return out.toList()
    }

    fun compute(
        library: LibraryState,
        history: List<WatchHistoryEntry>,
        targetMonth: RecapMonthKey,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): MonthlyRecapStats {
        val catalogMap = buildMap<String, AnimeSearchResult> {
            for ((k, v) in library.catalog) {
                put(cleanId(k), v)
            }
        }

        // Deduplicate (titleId, episode) within the target month keeping best watch minutes
        data class EpAccum(
            val cid: String,
            val title: String,
            val kind: MediaKind,
            val minutes: Double,
            val completed: Boolean
        )

        val dedup = linkedMapOf<Pair<String, String>, EpAccum>()
        val activeDates = sortedSetOf<LocalDate>()

        for (entry in history) {
            val ts = effectiveEpochSec(entry)
            if (ts <= 0L) continue
            val date = Instant.ofEpochSecond(ts).atZone(zoneId).toLocalDate()
            if (date.year != targetMonth.year || date.monthValue != targetMonth.month) continue
            val cid = cleanId(entry.anilistId)
            if (cid.isBlank()) continue
            val epKey = entry.epNo.trim().ifBlank { "1" }
            val cat = catalogMap[cid]
            val kind = inferKind(cid, cat)
            activeDates.add(date)

            val defaultMin = when (kind) {
                MediaKind.Movie -> 110.0
                MediaKind.Series -> 45.0
                MediaKind.Anime -> 24.0
            }
            val resume = entry.resume
            val (mins, completed) = if (resume != null && (resume.posSecs > 0.0 || resume.durationSecs > 0.0)) {
                val frac = resume.fraction()
                val durMin = resume.durationSecs.takeIf { it > 180.0 }?.div(60.0) ?: defaultMin
                val isDone = frac >= (if (kind == MediaKind.Movie) 0.85f else 0.85f)
                val watchedMin = if (isDone) durMin else (resume.posSecs / 60.0).coerceAtLeast(1.0)
                watchedMin to isDone
            } else {
                defaultMin to true
            }

            val k = cid to epKey
            val prev = dedup[k]
            if (prev == null || mins > prev.minutes || (completed && !prev.completed)) {
                dedup[k] = EpAccum(
                    cid = cid,
                    title = cat?.title?.takeIf { it.isNotBlank() } ?: entry.title.ifBlank { cid },
                    kind = kind,
                    minutes = maxOf(prev?.minutes ?: 0.0, mins),
                    completed = completed || (prev?.completed == true)
                )
            }
        }

        var totalMinutesDouble = 0.0
        var completedEpisodes = 0
        var completedMovies = 0

        data class TitleAgg(
            var title: String,
            val coverUrl: String?,
            val kind: MediaKind,
            var eps: Int,
            var mins: Double
        )

        val byTitle = linkedMapOf<String, TitleAgg>()
        val genreWeights = linkedMapOf<String, Double>()
        var totalGenreWeight = 0.0

        for (acc in dedup.values) {
            totalMinutesDouble += acc.minutes
            if (acc.completed) {
                if (acc.kind == MediaKind.Movie) completedMovies++ else completedEpisodes++
            }
            val cat = catalogMap[acc.cid]
            val agg = byTitle.getOrPut(acc.cid) {
                TitleAgg(acc.title, cat?.coverUrl, acc.kind, 0, 0.0)
            }
            agg.eps += 1
            agg.mins += acc.minutes

            if (cat != null && cat.genres.isNotEmpty()) {
                val seen = hashSetOf<String>()
                for (g in cat.genres) {
                    val gk = GenreCatalog.normalizeKey(g)
                    if (gk.isNotBlank() && seen.add(gk)) {
                        genreWeights[gk] = (genreWeights[gk] ?: 0.0) + acc.minutes
                        totalGenreWeight += acc.minutes
                    }
                }
            }
        }

        val topTitles = byTitle.entries
            .sortedWith(
                compareByDescending<Map.Entry<String, TitleAgg>> { it.value.mins }
                    .thenByDescending { it.value.eps }
                    .thenBy { it.value.title.lowercase(Locale.US) }
            )
            .take(3)
            .map { (cid, agg) ->
                RecapTopTitle(
                    anilistId = cid,
                    title = agg.title,
                    coverUrl = agg.coverUrl,
                    mediaKind = agg.kind,
                    episodesCount = agg.eps,
                    minutesWatched = agg.mins.roundToInt().coerceAtLeast(1)
                )
            }

        val topGenre = genreWeights.entries
            .sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value }.thenBy { it.key })
            .firstOrNull()
            ?.let { (gk, weight) ->
                val def = GenreCatalog.findDef(gk)
                GenreStat(
                    key = gk,
                    labelAr = def?.labelAr ?: gk,
                    labelEn = def?.labelEn ?: gk,
                    count = weight.roundToInt().coerceAtLeast(1),
                    percent = if (totalGenreWeight > 0.0) ((weight * 100.0) / totalGenreWeight).roundToInt().coerceIn(1, 100) else 0
                )
            }

        var longestStreak = 0
        var currentStreak = 0
        var prevDate: LocalDate? = null
        for (d in activeDates) {
            currentStreak = if (prevDate != null && prevDate.plusDays(1) == d) currentStreak + 1 else 1
            if (currentStreak > longestStreak) longestStreak = currentStreak
            prevDate = d
        }

        return MonthlyRecapStats(
            monthKey = targetMonth,
            totalMinutes = totalMinutesDouble.roundToInt().coerceAtLeast(0),
            completedEpisodes = completedEpisodes,
            completedMovies = completedMovies,
            topTitles = topTitles,
            topGenre = topGenre,
            longestStreakDays = longestStreak,
            activeDays = activeDates.size
        )
    }
}
