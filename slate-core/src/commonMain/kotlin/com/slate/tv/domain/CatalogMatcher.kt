package com.slate.tv.domain

import com.slate.tv.platform.currentTimeMillis
import com.slate.tv.data.db.TmdbCatalogEntity
import com.slate.tv.data.db.VodItemEntity
import com.slate.tv.data.db.VodSourceEntity
import kotlin.math.abs

data class RawProviderVodEntry(
    val streamId: String,
    val mediaType: String, // "MOVIE" or "SERIES"
    val rawTitle: String,
    val containerExtension: String,
    val streamUrl: String,
    val streamIcon: String,
    val categoryId: String,
    val categoryName: String,
    val providerTmdbId: Int? = null,
    val addedEpochSec: Long = 0L,
    val providerRating: Float = 0f,
    val providerYear: Int? = null,
    /** Ids a media server has already identified the title by; trusted over its name. */
    val externalIds: ExternalIds? = null,
    /** Used only when the catalogue has no backdrop. */
    val backdropUrl: String = "",
)

data class ExternalIds(val tmdbId: Int? = null, val tvdbId: Int? = null, val imdbId: String = "")

data class MatchedVodResult(
    val items: List<VodItemEntity>,
    val sources: List<VodSourceEntity>,
)

data class MatchResult(
    val catalog: TmdbCatalogEntity?,
    val confidence: Int, // 2 = HIGH, 1 = MEDIUM, 0 = UNMATCHED
    val parsed: NormalizedTitleInfo,
)

class CatalogMatcher(
    catalogEntries: List<TmdbCatalogEntity>,
) {
    private class MediaTypeIndex {
        val byTmdbId = HashMap<Int, TmdbCatalogEntity>()
        val byImdbId = HashMap<String, TmdbCatalogEntity>()
        val byTitleYear = HashMap<Pair<String, Int>, TmdbCatalogEntity>()
        val byTitle = HashMap<String, MutableList<TmdbCatalogEntity>>()
    }

    private val movieIndex = MediaTypeIndex()
    private val seriesIndex = MediaTypeIndex()

    init {
        for (entry in catalogEntries) {
            val idx = indexFor(entry.mediaType)
            idx.byTmdbId[entry.tmdbId] = entry
            if (entry.imdbId.isNotBlank()) idx.byImdbId[entry.imdbId] = entry

            val normTitle = TitleNormalizer.normalizeTitle(
                entry.normalizedTitle.ifBlank { entry.canonicalTitle },
            )
            if (normTitle.isBlank()) continue

            if (entry.releaseYear > 0) {
                val key = normTitle to entry.releaseYear
                val existing = idx.byTitleYear[key]
                if (existing == null || entry.popularity > existing.popularity) {
                    idx.byTitleYear[key] = entry
                }
            }

            idx.byTitle.getOrPut(normTitle) { ArrayList(2) }.add(entry)
        }

        // Keep candidate lists sorted by popularity DESC for O(1) dominant lookup
        listOf(movieIndex, seriesIndex).forEach { idx ->
            idx.byTitle.values.forEach { list ->
                if (list.size > 1) {
                    list.sortByDescending { it.popularity }
                }
            }
        }
    }

    fun matchSingle(
        mediaType: String,
        rawTitle: String,
        providerTmdbId: Int? = null,
        providerYear: Int? = null,
    ): MatchResult {
        val parsed = TitleNormalizer.parse(rawTitle)
        val effectiveYear = parsed.year ?: providerYear?.takeIf { it in 1920..2030 }
        val idx = indexFor(mediaType)

        // Tier 1 (HIGH): Valid provider TMDB ID with loose token overlap
        if (providerTmdbId != null && providerTmdbId > 0) {
            val candidate = idx.byTmdbId[providerTmdbId]
            if (candidate != null && hasLooseTokenOverlap(parsed.normalizedTitle, candidate)) {
                return MatchResult(candidate, CONFIDENCE_HIGH, parsed)
            }
        }

        val normTitle = parsed.normalizedTitle
        if (normTitle.isNotEmpty()) {
            // Tier 1 (HIGH): Exact (normalizedTitle, year)
            if (effectiveYear != null) {
                val exact = idx.byTitleYear[normTitle to effectiveYear]
                if (exact != null) {
                    return MatchResult(exact, CONFIDENCE_HIGH, parsed)
                }
            }

            val candidates = idx.byTitle[normTitle]
            if (!candidates.isNullOrEmpty()) {
                // Year +/- 1 tolerance if unique or top match
                if (effectiveYear != null) {
                    val nearYear = candidates.firstOrNull {
                        it.releaseYear > 0 && abs(it.releaseYear - effectiveYear) <= 1
                    }
                    if (nearYear != null) {
                        return MatchResult(nearYear, CONFIDENCE_MEDIUM, parsed)
                    }
                    // If provider explicitly specified a year and it's > 2 years away from all candidates, avoid remake mismatch
                    val anyCloseYear = candidates.any {
                        it.releaseYear == 0 || abs(it.releaseYear - effectiveYear) <= 2
                    }
                    if (!anyCloseYear) {
                        return MatchResult(null, CONFIDENCE_UNMATCHED, parsed)
                    }
                }

                // Tier 2 (MEDIUM): Exact normalizedTitle when single dominant candidate exists
                if (candidates.size == 1) {
                    return MatchResult(candidates[0], CONFIDENCE_MEDIUM, parsed)
                }

                val top = candidates[0]
                val second = candidates[1]
                val isDominant = top.popularity >= (second.popularity * 2.5f) && top.voteCount >= 100
                if (isDominant) {
                    return MatchResult(top, CONFIDENCE_MEDIUM, parsed)
                }
            }
        }

        return MatchResult(null, CONFIDENCE_UNMATCHED, parsed)
    }

    /**
     * Matches an EPG programme title against TMDB movies only (high-confidence or dominant exact match).
     */
    fun matchEpgMovieTitle(programmeTitle: String): TmdbCatalogEntity? {
        if (programmeTitle.isBlank()) return null
        val result = matchSingle(mediaType = "MOVIE", rawTitle = programmeTitle)
        return if (result.confidence >= CONFIDENCE_MEDIUM && (result.catalog?.voteCount ?: 0) >= 80) {
            result.catalog
        } else {
            null
        }
    }

    /**
     * Matches raw provider entries against TMDB catalog and collapses duplicate entries
     * sharing the same (mediaType, tmdbId) into one VodItemEntity + ranked VodSourceEntity list.
     */
    fun matchAndCollapse(
        playlistId: Long,
        entries: List<RawProviderVodEntry>,
        preferredLanguage: String,
        nowEpochMs: Long = currentTimeMillis(),
    ): MatchedVodResult {
        data class GroupedEntry(
            val entry: RawProviderVodEntry,
            val match: MatchResult,
        )

        val grouped = LinkedHashMap<String, MutableList<GroupedEntry>>(entries.size)

        for (entry in entries) {
            // Adult titles often share names with mainstream films; never let them borrow TMDB art
            val match = if (LiveCuration.isAdult(entry.categoryName)) {
                MatchResult(null, CONFIDENCE_UNMATCHED, TitleNormalizer.parse(entry.rawTitle))
            } else {
                matchByIds(entry) ?: matchSingle(
                    mediaType = entry.mediaType,
                    rawTitle = entry.rawTitle,
                    providerTmdbId = entry.providerTmdbId,
                    providerYear = entry.providerYear,
                )
            }
            val key = if (match.catalog != null) {
                "${entry.mediaType}:tmdb:${match.catalog.tmdbId}"
            } else {
                "${entry.mediaType}:raw:${entry.streamId}"
            }
            grouped.getOrPut(key) { ArrayList(2) }.add(GroupedEntry(entry, match))
        }

        val vodItems = ArrayList<VodItemEntity>(grouped.size)
        val vodSources = ArrayList<VodSourceEntity>(entries.size)
        val prefLang = preferredLanguage.trim().uppercase()

        for ((itemKey, group) in grouped) {
            val sortedGroup = group.sortedWith(
                compareBy<GroupedEntry>(
                    { languageTier(it.match.parsed.languageTag, prefLang) },
                    { if (it.match.parsed.isCam) 1 else 0 },
                    { qualityTier(it.match.parsed.qualityLabel, it.match.parsed.isCam) },
                    { -it.entry.addedEpochSec },
                    { it.entry.streamId },
                ),
            )

            val rankedSources = sortedGroup.mapIndexed { rank, item ->
                val parsed = item.match.parsed
                VodSourceEntity(
                    sourceId = "$playlistId:${item.entry.mediaType}:${item.entry.streamId}",
                    itemKey = itemKey,
                    playlistId = playlistId,
                    streamId = item.entry.streamId,
                    containerExtension = item.entry.containerExtension,
                    rawTitle = item.entry.rawTitle,
                    streamUrl = item.entry.streamUrl,
                    languageTag = parsed.languageTag,
                    qualityLabel = parsed.qualityLabel,
                    isCam = parsed.isCam,
                    sourceRank = rank,
                    categoryId = item.entry.categoryId,
                )
            }
            vodSources.addAll(rankedSources)

            val bestGroup = sortedGroup.first()
            val bestSource = rankedSources.first()
            val catalog = group.firstNotNullOfOrNull { it.match.catalog }
            val maxConfidence = group.maxOf { it.match.confidence }
            val allCam = rankedSources.all { it.isCam }
            val latestAdded = group.maxOf { it.entry.addedEpochSec }

            val vodItem = if (catalog != null) {
                val poster = CatalogSource.imageUrl(TMDB_POSTER_BASE, catalog.posterPath).ifEmpty {
                    group.firstOrNull { it.entry.streamIcon.isNotBlank() }?.entry?.streamIcon.orEmpty()
                }
                val backdrop = CatalogSource.imageUrl(TMDB_BACKDROP_BASE, catalog.backdropPath).ifEmpty {
                    group.firstOrNull { it.entry.backdropUrl.isNotBlank() }?.entry?.backdropUrl.orEmpty()
                }
                // TheTVDB has no ratings, so its titles show the playlist's own, as unmatched ones do
                val rating = if (RankingEngine.isUnrated(catalog.voteCount, catalog.voteAverage)) {
                    sortedGroup.firstOrNull { it.entry.providerRating > 0f }?.entry?.providerRating ?: 0f
                } else {
                    catalog.voteAverage
                }
                val latestDate = catalog.latestReleaseDate.ifBlank { catalog.releaseDate }
                val score = RankingEngine.computePopularNewScore(
                    latestReleaseDate = latestDate,
                    releaseYear = catalog.releaseYear,
                    voteCount = catalog.voteCount,
                    voteAverage = rating,
                    microGenreMask = catalog.microGenreMask,
                    nowEpochMs = nowEpochMs,
                )
                VodItemEntity(
                    itemKey = itemKey,
                    playlistId = playlistId,
                    mediaType = bestGroup.entry.mediaType,
                    tmdbId = catalog.tmdbId,
                    matchConfidence = maxConfidence,
                    title = catalog.canonicalTitle,
                    normalizedTitle = catalog.normalizedTitle.ifBlank {
                        TitleNormalizer.normalizeTitle(catalog.canonicalTitle)
                    },
                    releaseYear = catalog.releaseYear,
                    releaseDate = catalog.releaseDate,
                    latestReleaseDate = latestDate,
                    categoryId = bestGroup.entry.categoryId,
                    categoryName = bestGroup.entry.categoryName,
                    posterUrl = poster,
                    backdropUrl = backdrop,
                    voteAverage = rating,
                    voteCount = catalog.voteCount,
                    popularity = catalog.popularity,
                    runtime = catalog.runtime,
                    genreIdsCsv = catalog.genreIdsCsv,
                    providerMask = catalog.providerMask,
                    microGenreMask = catalog.microGenreMask,
                    recommendedIdsCsv = catalog.recommendedIdsCsv,
                    certification = catalog.certification,
                    tagsCsv = catalog.tagsCsv,
                    bestSourceId = bestSource.sourceId,
                    bestQualityLabel = bestSource.qualityLabel,
                    sourceCount = rankedSources.size,
                    allSourcesAreCam = allCam,
                    qualityScore = score,
                    addedEpochSec = latestAdded,
                )
            } else {
                val parsed = bestGroup.match.parsed
                VodItemEntity(
                    itemKey = itemKey,
                    playlistId = playlistId,
                    mediaType = bestGroup.entry.mediaType,
                    tmdbId = null,
                    matchConfidence = CONFIDENCE_UNMATCHED,
                    title = parsed.cleanTitle.ifBlank { bestGroup.entry.rawTitle },
                    normalizedTitle = parsed.normalizedTitle,
                    releaseYear = parsed.year ?: bestGroup.entry.providerYear ?: 0,
                    releaseDate = "",
                    latestReleaseDate = "",
                    categoryId = bestGroup.entry.categoryId,
                    categoryName = bestGroup.entry.categoryName,
                    posterUrl = bestGroup.entry.streamIcon,
                    backdropUrl = bestGroup.entry.backdropUrl,
                    voteAverage = bestGroup.entry.providerRating,
                    voteCount = 0,
                    popularity = 0f,
                    runtime = 0,
                    genreIdsCsv = "",
                    providerMask = 0L,
                    microGenreMask = 0L,
                    recommendedIdsCsv = "",
                    bestSourceId = bestSource.sourceId,
                    bestQualityLabel = bestSource.qualityLabel,
                    sourceCount = rankedSources.size,
                    allSourcesAreCam = allCam,
                    qualityScore = 0f,
                    addedEpochSec = latestAdded,
                )
            }
            vodItems.add(vodItem)
        }

        return MatchedVodResult(vodItems, vodSources)
    }

    private fun matchByIds(entry: RawProviderVodEntry): MatchResult? {
        val ids = entry.externalIds ?: return null
        val idx = indexFor(entry.mediaType)
        val catalog = ids.tmdbId?.let { idx.byTmdbId[it] }
            ?: idx.byImdbId[ids.imdbId]
            // The TheTVDB catalogue files a title TMDB doesn't have under its TheTVDB id
            ?: ids.tvdbId?.let { idx.byTmdbId[CatalogSource.TVDB_ID_BASE + it] }
            ?: return null
        return MatchResult(catalog, CONFIDENCE_HIGH, TitleNormalizer.parse(entry.rawTitle))
    }

    private fun indexFor(mediaType: String): MediaTypeIndex {
        return if (mediaType == "SERIES") seriesIndex else movieIndex
    }

    private fun hasLooseTokenOverlap(providerNormTitle: String, candidate: TmdbCatalogEntity): Boolean {
        if (providerNormTitle.isBlank()) return true
        val catalogNorm = TitleNormalizer.normalizeTitle(
            candidate.normalizedTitle.ifBlank { candidate.canonicalTitle },
        )
        if (catalogNorm.isBlank()) return false
        if (providerNormTitle == catalogNorm) return true
        if (providerNormTitle.contains(catalogNorm) || catalogNorm.contains(providerNormTitle)) return true

        val stopWords = setOf("the", "a", "an", "of", "and", "in", "on", "to", "for", "part")
        val pTokens = providerNormTitle.split(' ').filter { it.length > 1 && it !in stopWords }.toSet()
        val cTokens = catalogNorm.split(' ').filter { it.length > 1 && it !in stopWords }.toSet()
        if (pTokens.isEmpty() || cTokens.isEmpty()) {
            return providerNormTitle.split(' ').intersect(catalogNorm.split(' ').toSet()).isNotEmpty()
        }
        return pTokens.intersect(cTokens).isNotEmpty()
    }

    companion object {
        const val CONFIDENCE_HIGH = 2
        const val CONFIDENCE_MEDIUM = 1
        const val CONFIDENCE_UNMATCHED = 0

        const val TMDB_POSTER_BASE = "https://image.tmdb.org/t/p/w342"
        const val TMDB_BACKDROP_BASE = "https://image.tmdb.org/t/p/w1280"

        internal fun languageTier(sourceLang: String, preferredLang: String): Int {
            val normSource = sourceLang.trim().uppercase()
            val normPref = preferredLang.trim().uppercase().ifEmpty { "EN" }
            return when {
                normSource == normPref -> 0
                normSource == "MULTI" -> 1
                normSource.isEmpty() -> 2
                else -> 3
            }
        }

        internal fun qualityTier(qualityLabel: String, isCam: Boolean): Int {
            if (isCam || qualityLabel.equals("CAM", ignoreCase = true)) return 6
            return when (qualityLabel.uppercase()) {
                "4K HDR" -> 0
                "4K" -> 1
                "1080P" -> 2
                "720P" -> 3
                "HD" -> 4
                "SD" -> 5
                else -> 4
            }
        }
    }
}
