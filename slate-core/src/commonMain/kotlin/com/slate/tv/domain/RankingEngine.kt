package com.slate.tv.domain

import com.slate.tv.platform.currentTimeMillis
import com.slate.tv.data.db.VodItemEntity
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max

object RankingEngine {

    private const val PRIOR_VOTE_WEIGHT = 100f
    private const val PRIOR_MEAN_RATING = 6.5f
    private const val RECENCY_HALF_LIFE_DAYS = 180.0
    private const val MIN_RECENCY_FLOOR = 0.05
    private const val POPULAR_DECAY_DAYS = 365.0
    private const val MIN_POPULAR_FLOOR = 0.02
    private const val NEW_RELEASE_DAYS = 365L
    private const val NEW_SEASON_DAYS = 180L
    private const val WELL_RATED_MIN_RATING = 7.2f
    private const val WELL_RATED_MIN_VOTES = 40

    /**
     * Quality gate for featured discovery shelves.
     * Hard-excludes CAM-only items, unmatched items, and low-vote junk.
     */
    fun passesQualityGate(
        item: VodItemEntity,
        nowEpochMs: Long = currentTimeMillis(),
    ): Boolean {
        if (item.allSourcesAreCam) return false
        if (item.matchConfidence <= 0 || item.tmdbId == null) return false

        val isTrending = (item.microGenreMask and MicroGenreBits.TRENDING_WEEK) != 0L
        if (item.voteCount >= 40) return true
        if (isTrending) return true

        val daysSince = daysSinceRelease(item.latestReleaseDate.ifBlank { item.releaseDate }, item.releaseYear, nowEpochMs)
        return daysSince in 0..90 && item.popularity >= 25f
    }

    /**
     * Composite Popular New Releases formula:
     * RecencyDecay(days_since_release) * log10(vote_count + 10) * BayesianRating * TrendingBoost
     */
    fun computePopularNewScore(
        latestReleaseDate: String,
        releaseYear: Int,
        voteCount: Int,
        voteAverage: Float,
        microGenreMask: Long,
        nowEpochMs: Long = currentTimeMillis(),
    ): Float {
        val daysSince = daysSinceRelease(latestReleaseDate, releaseYear, nowEpochMs)
        val recencyDecay = computeRecencyDecay(daysSince)
        val voteScale = log10((voteCount.coerceAtLeast(0) + 10).toDouble()).toFloat()
        val bayesian = computeBayesianRating(voteCount, voteAverage)
        val trendingBoost = computeTrendingBoost(microGenreMask)
        return recencyDecay * voteScale * bayesian * trendingBoost
    }

    fun computePopularNewScore(
        item: VodItemEntity,
        nowEpochMs: Long = currentTimeMillis(),
    ): Float {
        return computePopularNewScore(
            latestReleaseDate = item.latestReleaseDate.ifBlank { item.releaseDate },
            releaseYear = item.releaseYear,
            voteCount = item.voteCount,
            voteAverage = item.voteAverage,
            microGenreMask = item.microGenreMask,
            nowEpochMs = nowEpochMs,
        )
    }

    /** Premiered in the last year. A new season doesn't make a long-running series new. */
    fun isNewRelease(item: VodItemEntity, nowEpochMs: Long): Boolean =
        daysSinceRelease(item.releaseDate, item.releaseYear, nowEpochMs) <= NEW_RELEASE_DAYS

    /** An older series with an episode in the last few months. */
    fun hasNewSeason(item: VodItemEntity, nowEpochMs: Long): Boolean {
        if (item.mediaType != "SERIES" || isNewRelease(item, nowEpochMs)) return false
        // No year fallback: without a date there is nothing to say a season is new
        val latestDay = parseEpochDay(item.latestReleaseDate) ?: return false
        return nowEpochMs.floorDiv(MS_PER_DAY) - latestDay <= NEW_SEASON_DAYS
    }

    fun isNewAndWellRated(item: VodItemEntity, nowEpochMs: Long): Boolean =
        item.voteCount >= WELL_RATED_MIN_VOTES && item.voteAverage >= WELL_RATED_MIN_RATING &&
            isNewRelease(item, nowEpochMs)

    /**
     * Rating plus freshness, ignoring popularity, trending and vote volume beyond a light prior,
     * so an acclaimed small release can lead a blockbuster.
     */
    fun computeFreshAcclaimScore(item: VodItemEntity, nowEpochMs: Long): Float {
        val count = item.voteCount.coerceAtLeast(0).toFloat()
        val rating = (count * item.voteAverage + WELL_RATED_MIN_VOTES * PRIOR_MEAN_RATING) /
            (count + WELL_RATED_MIN_VOTES)
        return rating + computeRecencyDecay(daysSinceRelease(item.releaseDate, item.releaseYear, nowEpochMs))
    }

    fun computeRecencyDecay(daysSinceRelease: Long): Float {
        val clampedDays = max(0L, daysSinceRelease).toDouble()
        val decay = exp(-clampedDays / RECENCY_HALF_LIFE_DAYS)
        return max(MIN_RECENCY_FLOOR, decay).toFloat()
    }

    /** Known, but from a source without ratings: a rated title always scores above zero. */
    fun isUnrated(voteCount: Int, voteAverage: Float): Boolean = voteCount > 0 && voteAverage <= 0f

    fun computeBayesianRating(voteCount: Int, voteAverage: Float): Float {
        if (isUnrated(voteCount, voteAverage)) return PRIOR_MEAN_RATING
        val count = voteCount.coerceAtLeast(0).toFloat()
        val avg = voteAverage.coerceIn(0f, 10f)
        return (count * avg + PRIOR_VOTE_WEIGHT * PRIOR_MEAN_RATING) / (count + PRIOR_VOTE_WEIGHT)
    }

    fun computeTrendingBoost(microGenreMask: Long): Float {
        return when {
            (microGenreMask and MicroGenreBits.TRENDING_WEEK) != 0L -> 1.5f
            (microGenreMask and MicroGenreBits.NOW_PLAYING_OR_AIRING) != 0L -> 1.25f
            else -> 1.0f
        }
    }

    fun computeTopRatedScore(item: VodItemEntity): Float {
        val voteScale = log10((item.voteCount.coerceAtLeast(0) + 10).toDouble()).toFloat()
        return computeBayesianRating(item.voteCount, item.voteAverage) * voteScale
    }

    /**
     * Popularity faded with age so "Popular" rows surface new and popular titles while older ones
     * can still fill a short row. Uses release date for movies, latest episode date (falling back
     * to release date) for series.
     */
    fun computePopularScore(item: VodItemEntity, nowEpochMs: Long = currentTimeMillis()): Float {
        val date = if (item.mediaType == "SERIES") item.latestReleaseDate.ifBlank { item.releaseDate } else item.releaseDate
        val days = max(0L, daysSinceRelease(date, item.releaseYear, nowEpochMs)).toDouble()
        return (item.popularity * max(MIN_POPULAR_FLOOR, exp(-days / POPULAR_DECAY_DAYS))).toFloat()
    }

    fun computeTrendingScore(item: VodItemEntity): Float {
        val bayesian = computeBayesianRating(item.voteCount, item.voteAverage)
        val boost = computeTrendingBoost(item.microGenreMask)
        return item.popularity * boost * (bayesian / 10f)
    }

    fun computeAffinityBoost(item: VodItemEntity, affinities: Map<String, Float>): Float {
        if (affinities.isEmpty()) return 1.0f
        var boost = 0f

        if (item.genreIdsCsv.isNotBlank()) {
            item.genreIdsCsv.split(',').forEach { rawId ->
                val gid = rawId.trim()
                if (gid.isNotEmpty()) {
                    boost += affinities["genre:$gid"] ?: 0f
                }
            }
        }

        if (item.providerMask != 0L) {
            for (provider in ProviderBits.MAJOR_PROVIDERS) {
                if ((item.providerMask and provider.bit) != 0L) {
                    boost += affinities["provider:${provider.id}"] ?: 0f
                }
            }
        }

        return (1.0f + (boost * 0.08f).coerceIn(-0.25f, 0.75f))
    }

    // Hot path: called for every title in every ranked row, so avoid java.time parsing/allocation.
    fun daysSinceRelease(
        releaseDateStr: String,
        fallbackYear: Int,
        nowEpochMs: Long = currentTimeMillis(),
    ): Long {
        val nowDay = nowEpochMs.floorDiv(MS_PER_DAY)
        val parsedDay = parseEpochDay(releaseDateStr)
        if (parsedDay != null) return max(0L, nowDay - parsedDay)
        if (fallbackYear in 1900..2100) return max(0L, nowDay - epochDay(fallbackYear, 7, 1))
        return 730L
    }

    private const val MS_PER_DAY = 86_400_000L

    /** "YYYY-MM-DD..." -> days since 1970-01-01, or null if malformed. */
    internal fun parseEpochDay(dateStr: String): Long? {
        val s = dateStr.trim()
        if (s.length < 10 || s[4] != '-' || s[7] != '-') return null
        val y = s.substring(0, 4).toIntOrNull() ?: return null
        val m = s.substring(5, 7).toIntOrNull() ?: return null
        val d = s.substring(8, 10).toIntOrNull() ?: return null
        if (m !in 1..12 || d !in 1..31) return null
        return epochDay(y, m, d)
    }

    // Howard Hinnant's days_from_civil
    private fun epochDay(year: Int, month: Int, day: Int): Long {
        val y = (if (month <= 2) year - 1 else year).toLong()
        val era = y.floorDiv(400L)
        val yoe = y - era * 400
        val mp = (month + 9) % 12
        val doy = (153 * mp + 2) / 5 + day - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146097 + doe - 719468
    }
}
