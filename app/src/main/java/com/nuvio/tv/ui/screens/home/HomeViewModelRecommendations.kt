package com.nuvio.tv.ui.screens.home

import android.util.Log
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.core.tmdb.TmdbFastRecommendationItem
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.LibraryEntry
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PERSONAL_RECOMMENDATIONS_ADDON_ID
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.domain.model.WatchedItem
import com.nuvio.tv.domain.model.isSeriesLikeType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.Locale

private const val REC_ROW_FOR_YOU_CATALOG_ID = "recommended_for_you"
private const val REC_ROW_BECAUSE_CATALOG_ID = "because_you_watched"
private const val REC_ADDON_DISPLAY_NAME = "TheMovieMonk"
private const val REC_FOR_YOU_MAX_ITEMS = 20
private const val REC_BECAUSE_MAX_ITEMS = 16
private const val REC_DEBOUNCE_MS = 3_000L

private data class RecommendationInputs(
    val progress: List<WatchProgress>,
    val watched: List<WatchedItem>,
    val library: List<LibraryEntry>,
    val localeTag: String,
    val profileId: Int
)

private data class RecommendationSeed(
    val canonicalKey: String,
    val contentId: String,
    val explicitTmdbId: Int?,
    val apiType: String,
    val contentType: ContentType,
    val title: String,
    val weight: Double,
    val timestampMs: Long,
    val isWatchedOrStarted: Boolean
)

private data class SeedRecommendationsResult(
    val seed: RecommendationSeed,
    val resolvedTmdbId: String,
    val items: List<TmdbFastRecommendationItem>
)

private data class ScoredCandidate(
    val key: String,
    val item: TmdbFastRecommendationItem,
    var score: Double = 0.0,
    var matchCount: Int = 0,
    val seedKeys: MutableSet<String> = mutableSetOf()
)

private data class MutableRecommendationSeed(
    val canonicalKey: String,
    var contentId: String,
    var explicitTmdbId: Int?,
    val apiType: String,
    val contentType: ContentType,
    var title: String,
    var weight: Double,
    var timestampMs: Long,
    var isWatchedOrStarted: Boolean,
    var episodeCount: Int = 0
)

@OptIn(FlowPreview::class)
internal fun HomeViewModel.startPersonalRecommendationsPipeline() {
    if (BuildConfig.TMDB_API_KEY.isBlank()) return
    personalRecommendationsJob?.cancel()
    personalRecommendationsJob = viewModelScope.launch {
        // Defer first run past startup animations and initial catalog paint so Home stays 60fps.
        delay(if (isLowRamDevice) 3_500L else 1_800L)

        combine(
            watchProgressRepository.allProgress,
            watchProgressRepository.watchedItems,
            libraryRepository.libraryItems,
            _currentLocaleTag,
            profileManager.activeProfileId
        ) { progress, watched, library, localeTag, profileId ->
            RecommendationInputs(
                progress = progress,
                watched = watched,
                library = library,
                localeTag = localeTag,
                profileId = profileId
            )
        }
            .debounce(REC_DEBOUNCE_MS)
            .distinctUntilChanged { old, new ->
                old.profileId == new.profileId &&
                    old.localeTag == new.localeTag &&
                    old.progress.size == new.progress.size &&
                    old.watched.size == new.watched.size &&
                    old.library.size == new.library.size &&
                    old.progress.firstOrNull()?.contentId == new.progress.firstOrNull()?.contentId &&
                    old.progress.firstOrNull()?.lastWatched == new.progress.firstOrNull()?.lastWatched &&
                    old.watched.firstOrNull()?.contentId == new.watched.firstOrNull()?.contentId &&
                    old.library.firstOrNull()?.id == new.library.firstOrNull()?.id
            }
            .collectLatest { inputs ->
                try {
                    computeAndPublishPersonalRecommendations(inputs)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(HomeViewModel.TAG, "Personal recommendations pipeline failed: ${e.message}")
                }
            }
    }
}

private suspend fun HomeViewModel.computeAndPublishPersonalRecommendations(
    inputs: RecommendationInputs
) {
    val maxSeeds = if (isLowRamDevice) 4 else 6
    val (selectedSeeds, excludedTmdbIds, excludedTitles) = withContext(Dispatchers.Default) {
        buildRecommendationSeedsAndExclusions(inputs, maxSeeds)
    }

    if (selectedSeeds.isEmpty()) {
        if (personalRecommendationRows.isNotEmpty() || lastRecommendationSignature != null) {
            lastRecommendationSignature = null
            personalRecommendationRows = emptyList()
            scheduleUpdateCatalogRows()
        }
        return
    }

    val language = inputs.localeTag.takeIf { it.isNotBlank() } ?: "en"
    val signature = buildString {
        append(inputs.profileId)
        append('|')
        append(language)
        append('|')
        append(excludedTmdbIds.size)
        append('|')
        append(excludedTitles.size)
        append('|')
        selectedSeeds.forEach { seed ->
            append(seed.canonicalKey)
            append(':')
            append(seed.isWatchedOrStarted)
            append(',')
        }
    }
    if (signature == lastRecommendationSignature && personalRecommendationRows.isNotEmpty()) {
        return
    }

    val semaphore = Semaphore(if (isLowRamDevice) 2 else 3)
    val seedResults = withContext(Dispatchers.IO) {
        coroutineScope {
            selectedSeeds.map { seed ->
                async {
                    semaphore.withPermit {
                        val resolvedId = seed.explicitTmdbId?.takeIf { it > 0 }?.toString()
                            ?: runCatching {
                                tmdbService.ensureTmdbId(seed.contentId, seed.apiType)
                            }.getOrNull()
                            ?: return@withPermit null

                        val recs = tmdbMetadataService.fetchFastRecommendations(
                            tmdbId = resolvedId,
                            contentType = seed.contentType,
                            language = language,
                            maxItems = 18
                        )
                        if (recs.isEmpty()) return@withPermit null
                        SeedRecommendationsResult(
                            seed = seed,
                            resolvedTmdbId = resolvedId,
                            items = recs
                        )
                    }
                }
            }.awaitAll().filterNotNull()
        }
    }

    val allExcludedTmdbIds = excludedTmdbIds + seedResults.map { it.resolvedTmdbId }
    val rows = withContext(Dispatchers.Default) {
        buildRecommendationCatalogRows(
            seedResults = seedResults,
            excludedTmdbIds = allExcludedTmdbIds,
            excludedTitles = excludedTitles
        )
    }

    lastRecommendationSignature = signature
    if (rows != personalRecommendationRows) {
        personalRecommendationRows = rows
        scheduleUpdateCatalogRows()
    }
}

private fun HomeViewModel.buildRecommendationSeedsAndExclusions(
    inputs: RecommendationInputs,
    maxSeeds: Int
): Triple<List<RecommendationSeed>, Set<String>, Set<String>> {
    val excludedTmdbIds = HashSet<String>()
    val excludedTitles = HashSet<String>()

    fun recordExclusion(contentId: String, explicitTmdbId: Int?, title: String?) {
        explicitTmdbId?.takeIf { it > 0 }?.let { excludedTmdbIds.add(it.toString()) }
        extractNumericTmdbId(contentId)?.let { excludedTmdbIds.add(it) }
        if (contentId.startsWith("tt", ignoreCase = true)) {
            val imdbBase = contentId.substringBefore(':')
            tmdbService.cachedTmdbId(imdbBase)?.let { excludedTmdbIds.add(it.toString()) }
        }
        normalizeTitleKey(title)?.let { excludedTitles.add(it) }
    }

    val seedsByKey = LinkedHashMap<String, MutableRecommendationSeed>()
    val nowMs = System.currentTimeMillis()
    val thirtyDaysMs = 30L * 24L * 60L * 60L * 1000L

    fun recencyBonus(timestampMs: Long): Double {
        if (timestampMs <= 0L) return 0.0
        val ageMs = (nowMs - timestampMs).coerceAtLeast(0L)
        val factor = (1.0 - (ageMs.toDouble() / thirtyDaysMs.toDouble())).coerceIn(0.0, 1.0)
        return factor * 0.45
    }

    fun upsertSeed(
        rawId: String,
        rawType: String,
        title: String?,
        explicitTmdbId: Int?,
        baseWeight: Double,
        timestampMs: Long,
        isWatchedOrStarted: Boolean,
        isEpisodeEntry: Boolean
    ) {
        val cleanId = sanitizeSeedContentId(rawId) ?: return
        val normalizedType = normalizeSeedApiType(rawType) ?: return
        val contentType = if (normalizedType == "series") ContentType.SERIES else ContentType.MOVIE
        val canonicalKey = "$normalizedType:${cleanId.lowercase(Locale.US)}"
        val safeTitle = title?.trim().orEmpty()

        val existing = seedsByKey[canonicalKey]
        if (existing == null) {
            seedsByKey[canonicalKey] = MutableRecommendationSeed(
                canonicalKey = canonicalKey,
                contentId = cleanId,
                explicitTmdbId = explicitTmdbId?.takeIf { it > 0 },
                apiType = normalizedType,
                contentType = contentType,
                title = safeTitle,
                weight = baseWeight + recencyBonus(timestampMs),
                timestampMs = timestampMs,
                isWatchedOrStarted = isWatchedOrStarted,
                episodeCount = if (isEpisodeEntry) 1 else 0
            )
        } else {
            if (existing.title.isBlank() && safeTitle.isNotBlank()) {
                existing.title = safeTitle
            }
            if (existing.explicitTmdbId == null && explicitTmdbId != null && explicitTmdbId > 0) {
                existing.explicitTmdbId = explicitTmdbId
            }
            if (timestampMs > existing.timestampMs) {
                existing.timestampMs = timestampMs
            }
            if (isWatchedOrStarted) {
                existing.isWatchedOrStarted = true
            }
            if (isEpisodeEntry) {
                existing.episodeCount += 1
            }
            // Combine signals gently (e.g., watched AND saved in library, or binged multiple episodes).
            val candidateWeight = baseWeight + recencyBonus(timestampMs)
            existing.weight = maxOf(existing.weight, candidateWeight) + 0.15
        }
    }

    // 1. Watch Progress (most recent & richest signal)
    inputs.progress.forEach { wp ->
        recordExclusion(wp.contentId, null, wp.name)
        val completed = wp.isCompleted()
        val pct = wp.progressPercentage
        val baseWeight = when {
            completed -> 1.05
            pct >= 0.15f -> 0.85
            else -> 0.35
        }
        upsertSeed(
            rawId = wp.contentId,
            rawType = wp.contentType,
            title = wp.name,
            explicitTmdbId = null,
            baseWeight = baseWeight,
            timestampMs = wp.lastWatched,
            isWatchedOrStarted = true,
            isEpisodeEntry = wp.season != null && wp.episode != null
        )
    }

    // 2. Completed Watched History
    inputs.watched.forEach { item ->
        recordExclusion(item.contentId, null, item.title)
        upsertSeed(
            rawId = item.contentId,
            rawType = item.contentType,
            title = item.title,
            explicitTmdbId = null,
            baseWeight = 1.0,
            timestampMs = item.watchedAt,
            isWatchedOrStarted = true,
            isEpisodeEntry = item.season != null && item.episode != null
        )
    }

    // 3. Saved Library / Favorites
    inputs.library.forEach { entry ->
        recordExclusion(entry.id, entry.tmdbId, entry.name)
        upsertSeed(
            rawId = entry.id,
            rawType = entry.type,
            title = entry.name,
            explicitTmdbId = entry.tmdbId,
            baseWeight = 0.90,
            timestampMs = entry.listedAt,
            isWatchedOrStarted = false,
            isEpisodeEntry = false
        )
    }

    if (seedsByKey.isEmpty()) {
        return Triple(emptyList(), excludedTmdbIds, excludedTitles)
    }

    val allSeeds = seedsByKey.values.map { s ->
        val bingeBonus = when {
            s.episodeCount >= 5 -> 0.30
            s.episodeCount >= 2 -> 0.15
            else -> 0.0
        }
        RecommendationSeed(
            canonicalKey = s.canonicalKey,
            contentId = s.contentId,
            explicitTmdbId = s.explicitTmdbId,
            apiType = s.apiType,
            contentType = s.contentType,
            title = s.title,
            weight = (s.weight + bingeBonus).coerceAtMost(2.2),
            timestampMs = s.timestampMs,
            isWatchedOrStarted = s.isWatchedOrStarted
        )
    }.sortedWith(
        compareByDescending<RecommendationSeed> { it.weight }
            .thenByDescending { it.timestampMs }
    )

    // Pick top seeds while balancing movies & series when the user watches both.
    val movies = allSeeds.filter { it.contentType == ContentType.MOVIE }
    val series = allSeeds.filter { it.contentType == ContentType.SERIES }
    val selected = LinkedHashMap<String, RecommendationSeed>()

    if (movies.isNotEmpty() && series.isNotEmpty() && maxSeeds >= 4) {
        val minorityReserve = 2
        val topMovies = movies.take(minorityReserve)
        val topSeries = series.take(minorityReserve)
        (topMovies + topSeries)
            .sortedByDescending { it.weight }
            .forEach { selected[it.canonicalKey] = it }
    }
    for (seed in allSeeds) {
        if (selected.size >= maxSeeds) break
        selected.putIfAbsent(seed.canonicalKey, seed)
    }

    val orderedSelected = selected.values.sortedWith(
        compareByDescending<RecommendationSeed> { it.weight }
            .thenByDescending { it.timestampMs }
    )
    return Triple(orderedSelected, excludedTmdbIds, excludedTitles)
}

private fun buildRecommendationCatalogRows(
    seedResults: List<SeedRecommendationsResult>,
    excludedTmdbIds: Set<String>,
    excludedTitles: Set<String>
): List<CatalogRow> {
    if (seedResults.isEmpty()) return emptyList()

    fun isExcluded(item: TmdbFastRecommendationItem): Boolean {
        if (item.tmdbId.toString() in excludedTmdbIds) return true
        val normTitle = normalizeTitleKey(item.preview.name)
        if (normTitle != null && normTitle in excludedTitles) return true
        return false
    }

    val candidates = LinkedHashMap<String, ScoredCandidate>()
    seedResults.forEach { result ->
        result.items.forEach { item ->
            if (isExcluded(item)) return@forEach
            val key = "${item.preview.apiType}:${item.tmdbId}"
            val rankWeight = (1.0 - item.rankIndex * 0.035).coerceAtLeast(0.30)
            val contribution = result.seed.weight * rankWeight
            val entry = candidates.getOrPut(key) { ScoredCandidate(key = key, item = item) }
            if (entry.seedKeys.add(result.seed.canonicalKey)) {
                entry.matchCount += 1
                entry.score += contribution
            }
        }
    }

    if (candidates.isEmpty()) return emptyList()

    // Apply multi-seed consensus bonus + gentle quality adjustment.
    val rankedForYou = candidates.values
        .map { candidate ->
            val consensusBonus = if (candidate.matchCount > 1) {
                (candidate.matchCount - 1) * 1.15
            } else {
                0.0
            }
            val qualityAdjustment = when {
                candidate.item.voteCount >= 50 && candidate.item.voteAverage >= 7.5 -> 0.25
                candidate.item.voteCount >= 50 && candidate.item.voteAverage >= 6.8 -> 0.12
                candidate.item.voteCount >= 30 && candidate.item.voteAverage in 0.1..5.2 -> -0.35
                else -> 0.0
            }
            candidate to (candidate.score + consensusBonus + qualityAdjustment)
        }
        .sortedByDescending { it.second }

    // Keep row diverse when multiple seeds contributed by capping single-seed-only runs.
    val forYouItems = ArrayList<MetaPreview>(REC_FOR_YOU_MAX_ITEMS)
    val perSingleSeedCount = HashMap<String, Int>()
    val singleSeedCap = if (seedResults.size >= 3) 6 else REC_FOR_YOU_MAX_ITEMS
    val overflow = ArrayList<MetaPreview>()

    for ((candidate, _) in rankedForYou) {
        if (forYouItems.size >= REC_FOR_YOU_MAX_ITEMS) break
        if (candidate.matchCount == 1) {
            val soleSeed = candidate.seedKeys.firstOrNull().orEmpty()
            val used = perSingleSeedCount.getOrDefault(soleSeed, 0)
            if (used >= singleSeedCap) {
                overflow.add(candidate.item.preview)
                continue
            }
            perSingleSeedCount[soleSeed] = used + 1
        }
        forYouItems.add(candidate.item.preview)
    }
    if (forYouItems.size < REC_FOR_YOU_MAX_ITEMS && overflow.isNotEmpty()) {
        for (extra in overflow) {
            if (forYouItems.size >= REC_FOR_YOU_MAX_ITEMS) break
            forYouItems.add(extra)
        }
    }

    val rows = mutableListOf<CatalogRow>()
    if (forYouItems.size >= 3) {
        rows.add(
            CatalogRow(
                addonId = PERSONAL_RECOMMENDATIONS_ADDON_ID,
                addonName = REC_ADDON_DISPLAY_NAME,
                addonBaseUrl = "",
                catalogId = REC_ROW_FOR_YOU_CATALOG_ID,
                catalogName = "Recommended For You",
                type = ContentType.UNKNOWN,
                rawType = "mixed",
                items = forYouItems,
                isLoading = false,
                hasMore = false,
                supportsSkip = false
            )
        )
    }

    // Row 2: "Because You Watched <Title>" (prefer most recent watched/in-progress seed with a clean title).
    val heroSeedResult = seedResults
        .filter { it.seed.title.isNotBlank() }
        .sortedWith(
            compareByDescending<SeedRecommendationsResult> { it.seed.isWatchedOrStarted }
                .thenByDescending { it.seed.timestampMs }
                .thenByDescending { it.seed.weight }
        )
        .firstOrNull()

    if (heroSeedResult != null) {
        val topForYouIds = forYouItems.take(6).mapTo(HashSet()) { it.id }
        val filteredBecauseItems = heroSeedResult.items
            .filterNot { isExcluded(it) }
            .map { it.preview }
        val dedupedBecauseItems = filteredBecauseItems
            .filterNot { it.id in topForYouIds }
            .ifEmpty { filteredBecauseItems }
            .take(REC_BECAUSE_MAX_ITEMS)

        if (dedupedBecauseItems.size >= 4) {
            val prefix = if (heroSeedResult.seed.isWatchedOrStarted) {
                "Because You Watched"
            } else {
                "Because You Saved"
            }
            val cleanTitle = heroSeedResult.seed.title.trim().take(42)
            rows.add(
                CatalogRow(
                    addonId = PERSONAL_RECOMMENDATIONS_ADDON_ID,
                    addonName = REC_ADDON_DISPLAY_NAME,
                    addonBaseUrl = "",
                    catalogId = REC_ROW_BECAUSE_CATALOG_ID,
                    catalogName = "$prefix $cleanTitle",
                    type = heroSeedResult.seed.contentType,
                    rawType = heroSeedResult.seed.apiType,
                    items = dedupedBecauseItems,
                    isLoading = false,
                    hasMore = false,
                    supportsSkip = false
                )
            )
        }
    }

    return rows
}

private fun sanitizeSeedContentId(rawId: String): String? {
    val trimmed = rawId.trim()
    if (trimmed.isBlank()) return null
    val lower = trimmed.lowercase(Locale.US)
    if (lower.startsWith("nuviovod:") ||
        lower.startsWith("youtube:") ||
        lower.startsWith("yt:") ||
        lower.startsWith("iptv:") ||
        lower.startsWith("livetv:") ||
        lower.startsWith("__")
    ) {
        return null
    }
    // Strip episode suffix if present (e.g. "tt0903747:1:2" -> "tt0903747" or "tmdb:1396:1:2" -> "tmdb:1396")
    return when {
        lower.startsWith("tmdb:") -> {
            val numeric = trimmed.substringAfter(':').substringBefore(':').trim()
            if (numeric.isNotEmpty() && numeric.all { it.isDigit() }) "tmdb:$numeric" else null
        }
        lower.startsWith("tt") -> {
            val imdb = trimmed.substringBefore(':').trim()
            if (imdb.length >= 4) imdb else null
        }
        trimmed.all { it.isDigit() } -> "tmdb:$trimmed"
        else -> null
    }
}

private fun extractNumericTmdbId(rawId: String): String? {
    val trimmed = rawId.trim()
    val lower = trimmed.lowercase(Locale.US)
    return when {
        lower.startsWith("tmdb:") -> trimmed.substringAfter(':').substringBefore(':').trim().takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
        trimmed.isNotEmpty() && trimmed.all(Char::isDigit) -> trimmed
        else -> null
    }
}

private fun normalizeSeedApiType(rawType: String): String? {
    val lower = rawType.trim().lowercase(Locale.US)
    return when {
        isSeriesLikeType(lower) -> "series"
        lower == "movie" || lower == "film" -> "movie"
        else -> null
    }
}

private fun normalizeTitleKey(title: String?): String? {
    if (title.isNullOrBlank()) return null
    val cleaned = title.lowercase(Locale.US)
        .replace(Regex("[^a-z0-9]"), "")
    return cleaned.takeIf { it.length >= 2 }
}
