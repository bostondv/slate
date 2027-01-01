package com.slate.tv.domain

import com.slate.tv.platform.currentTimeMillis
import com.slate.tv.data.db.EpgProgrammeEntity
import com.slate.tv.data.db.LiveChannelEntity
import com.slate.tv.data.db.SavedItemEntity
import com.slate.tv.data.db.VodCategoryEntity
import com.slate.tv.data.db.VodItemEntity
import com.slate.tv.data.db.WatchHistoryEntity
import kotlinx.datetime.Clock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.math.max

object RowEngine {

    const val MIN_VOD_ROW_ITEMS = 4
    const val MIN_LIVE_ROW_ITEMS = 3
    private const val MAX_ITEMS_PER_ROW = 20
    private const val FEATURED_POOL = 6
    private const val HERO_TASTE = 0.1f
    private const val FEATURED_MIN_RATING = 6.5f
    private const val FEATURED_TURN_MS = 4 * 60 * 60 * 1000L
    private const val MAX_CONSECUTIVE_SAME_TYPE = 2
    private const val MAX_HOME_ROWS = 28

    private const val DEFAULT_ACCENT = 0xFF3B82F6L
    private const val LIVE_ACCENT = 0xFFEF4444L
    private const val SERIES_ACCENT = 0xFF8B5CF6L
    private const val MOVIE_ACCENT = 0xFF0EA5E9L

    private val SPORTS_KEYWORDS = listOf(
        "sport", "espn", "fox sports", "bein", "sky sports", "dazn", "nfl", "nba",
        "mlb", "nhl", "ufc", "soccer", "football", "premier league", "f1", "formula",
        "golf", "tennis", "tsn", "sportsnet", "tnt sports", "cbssn",
    ).toWordRegex()
    private val NEWS_KEYWORDS = listOf(
        "news", "cnn", "msnbc", "fox news", "bbc news", "cnbc", "bloomberg", "aljazeera",
        "al jazeera", "sky news", "euronews", "abc news", "cbs news", "nbc news", "france 24",
    ).toWordRegex()

    private fun List<String>.toWordRegex(): Regex =
        Regex(joinToString("|", prefix = "\\b(", postfix = ")s?\\b") { Regex.escape(it) }, RegexOption.IGNORE_CASE)

    internal data class CandidateRow(
        val row: ShelfRowModel,
        val priority: Float,
    )

    fun buildHomeFeed(
        movies: List<VodItemEntity>,
        series: List<VodItemEntity>,
        liveChannels: List<LiveChannelEntity>,
        epgByChannelId: Map<String, List<EpgProgrammeEntity>>,
        watchHistory: List<WatchHistoryEntity>,
        savedItems: List<SavedItemEntity>,
        affinities: Map<String, Float>,
        nowEpochMs: Long = currentTimeMillis(),
        localHourOfDay: Int = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).hour,
        /** Non-empty only when there is no catalogue to match against. */
        playlistCategories: List<VodCategoryEntity> = emptyList(),
        favoriteOrder: Map<String, Int> = emptyMap(),
        /** Titles the viewer turned down: not suggested. */
        disliked: Set<String> = emptySet(),
        catalogSource: CatalogSource = CatalogSource.TVDB,
        /** Orders the service and mood shelves, and nudges Featured. Never the titles of a generic shelf. */
        taste: TasteScorer = TasteScorer.NONE,
        /** The profile's built taste shelves, from [TasteShelves.rows]. */
        tasteRows: List<ShelfRowModel> = emptyList(),
        /** Titles with a thumbs up. */
        liked: Set<String> = emptySet(),
        /** History and saves from before this don't pick a "Because" title. */
        tasteResetAtMs: Long = 0L,
    ): Pair<HeroStageModel?, List<ShelfRowModel>> {
        val vodByKey = HashMap<String, VodItemEntity>(movies.size + series.size).apply {
            movies.forEach { put(it.itemKey, it) }
            series.forEach { put(it.itemKey, it) }
        }
        val lastWatchedByKey = watchHistory.associate { it.itemKey to it.lastWatchedAtMs }
        val movieByTmdb = movies.mapNotNull { m -> m.tmdbId?.let { it to m } }.toMap()

        val liveCards = liveChannels
            .filterNot { it.isDead || LiveCuration.isAdult(it.categoryName, it.name) }
            .map { ch -> toLiveCard(ch, epgByChannelId[ch.epgChannelId].orEmpty(), movieByTmdb, nowEpochMs) }
        // Themed rows only show channels with a real programme on, one feed per network
        val onAirCards = liveCards
            .filter { it.hasGuide && !LiveCuration.isInfomercial(it.nowTitle) }
            .sortedByOnce { LiveCuration.networkRank(it.channelName) }
            .distinctBy { LiveCuration.networkKey(it.channelName) }

        val gatedMovies = movies.filter { RankingEngine.passesQualityGate(it, nowEpochMs) }
        val gatedSeries = series.filter { RankingEngine.passesQualityGate(it, nowEpochMs) }

        val emittedRows = mutableListOf<ShelfRowModel>()
        val recentVodWindow = ArrayDeque<Set<String>>()
        val recentLiveWindow = ArrayDeque<Set<String>>()
        val usedVodKeys = HashSet<String>()

        // 1. Pinned Anchors
        val continueSeries = buildContinueWatchingRow(
            id = "continue_series",
            title = "Continue Watching Series",
            mediaType = MediaType.SERIES,
            history = watchHistory,
            vodByKey = vodByKey,
        )
        if (continueSeries != null) {
            emittedRows.add(continueSeries)
            val keys = continueSeries.vodItems.mapTo(HashSet()) { it.itemKey }
            pushWindow(recentVodWindow, keys)
            usedVodKeys.addAll(keys)
        }

        val continueMovies = buildContinueWatchingRow(
            id = "continue_movies",
            title = "Continue Watching Movies",
            mediaType = MediaType.MOVIE,
            history = watchHistory,
            vodByKey = vodByKey,
        )
        if (continueMovies != null) {
            emittedRows.add(continueMovies)
            val keys = continueMovies.vodItems.mapTo(HashSet()) { it.itemKey }
            pushWindow(recentVodWindow, keys)
            usedVodKeys.addAll(keys)
        }

        val onTvNow = buildOnTvRightNowRow(liveChannels, liveCards, onAirCards, favoriteOrder)
        if (onTvNow != null) {
            emittedRows.add(onTvNow)
            pushWindow(recentLiveWindow, onTvNow.liveItems.mapTo(HashSet()) { it.channelKey })
        }

        // 2. Dynamic Candidate Pool (~35-44 pure rows)
        val candidates = homeCandidates(
            gatedMovies = gatedMovies,
            gatedSeries = gatedSeries,
            vodByKey = vodByKey,
            onAirCards = onAirCards,
            watchHistory = watchHistory,
            savedItems = savedItems,
            affinities = affinities,
            nowEpochMs = nowEpochMs,
            disliked = disliked,
            catalogSource = catalogSource,
            taste = taste,
            tasteRows = tasteRows,
            liked = liked,
            tasteResetAtMs = tasteResetAtMs,
        )

        // 3. Rank candidates (applying time-of-day weighting), deduplicate adjacent rows, and enforce max 2 consecutive same MediaType
        val remaining = candidates
            .map { it.copy(priority = it.priority + timeOfDayBoost(it.row.id, localHourOfDay)) }
            .sortedByDescendingOnce { it.priority }
            .toMutableList()

        while (remaining.isNotEmpty() && emittedRows.size < MAX_HOME_ROWS) {
            val disallowedType = trailingTwoSameType(emittedRows)

            val tasteFull = emittedRows.size >= 2 && emittedRows.takeLast(2).all(TasteShelves::isTaste)
            val allowed = { candidate: CandidateRow -> !tasteFull || !TasteShelves.isTaste(candidate.row) }

            val nextIndex = remaining.indexOfFirst { allowed(it) && it.row.mediaType != disallowedType }
                .let { if (it >= 0) it else remaining.indexOfFirst(allowed) }
            if (nextIndex < 0) break

            val chosen = remaining.removeAt(nextIndex)
            val dedupedRow = deduplicateRow(
                row = chosen.row,
                recentVodWindow = recentVodWindow,
                recentLiveWindow = recentLiveWindow,
                usedVodKeys = usedVodKeys,
            ) ?: continue

            emittedRows.add(dedupedRow)
            when (dedupedRow.mediaType) {
                MediaType.LIVE_TV -> pushWindow(
                    recentLiveWindow,
                    dedupedRow.liveItems.mapTo(HashSet()) { it.channelKey },
                )
                MediaType.MOVIE, MediaType.SERIES -> {
                    val keys = dedupedRow.vodItems.mapTo(HashSet()) { it.itemKey }
                    pushWindow(recentVodWindow, keys)
                    usedVodKeys.addAll(keys)
                }
            }
        }

        if (playlistCategories.isNotEmpty()) {
            emittedRows += ProviderShelves.rows(MediaType.MOVIE, movies, playlistCategories, lastWatchedByKey)
            emittedRows += ProviderShelves.rows(MediaType.SERIES, series, playlistCategories, lastWatchedByKey)
        }

        val heroMovies = if (playlistCategories.isNotEmpty()) movies else gatedMovies
        val heroSeries = if (playlistCategories.isNotEmpty()) series else gatedSeries
        val hero = selectHeroStage(
            movies = heroMovies.filterNot { it.itemKey in disliked },
            series = heroSeries.filterNot { it.itemKey in disliked },
            liveCards = onAirCards.ifEmpty { liveCards },
            nowEpochMs = nowEpochMs,
            taste = taste,
            seenKeys = lastWatchedByKey.keys,
        )

        return hero to emittedRows.hiding(disliked)
    }

    /** Every shelf Home chooses from, before ordering and duplicate handling. */
    internal fun homeCandidates(
        gatedMovies: List<VodItemEntity>,
        gatedSeries: List<VodItemEntity>,
        vodByKey: Map<String, VodItemEntity>,
        onAirCards: List<LiveCardModel>,
        watchHistory: List<WatchHistoryEntity>,
        savedItems: List<SavedItemEntity>,
        affinities: Map<String, Float>,
        nowEpochMs: Long,
        disliked: Set<String> = emptySet(),
        catalogSource: CatalogSource = CatalogSource.TVDB,
        taste: TasteScorer = TasteScorer.NONE,
        tasteRows: List<ShelfRowModel> = emptyList(),
        liked: Set<String> = emptySet(),
        tasteResetAtMs: Long = 0L,
    ): List<CandidateRow> {
        // TheTVDB ranks by overall popularity and has no weekly chart
        val hasWeeklyChart = catalogSource != CatalogSource.TVDB
        val popularLabel = if (hasWeeklyChart) "Trending" else "Popular"
        val popularCue = if (hasWeeklyChart) "This Week" else "Most Popular"
        val lastWatchedByKey = watchHistory.associate { it.itemKey to it.lastWatchedAtMs }
        val candidates = mutableListOf<CandidateRow>()

        // Core Discovery
        addVodCandidate(
            candidates,
            id = "popular_new_movies",
            title = "Popular New Movies",
            mediaType = MediaType.MOVIE,
            accentHex = MOVIE_ACCENT,
            sortCue = "$popularLabel & Recent",
            items = gatedMovies.filter { RankingEngine.isNewRelease(it, nowEpochMs) }.sortedByDescendingOnce {
                RankingEngine.computePopularNewScore(it, nowEpochMs)
            },
            basePriority = 100f,
            lastWatchedByKey = lastWatchedByKey,
        )
        addVodCandidate(
            candidates,
            id = "popular_new_series",
            title = "Popular New Series",
            mediaType = MediaType.SERIES,
            accentHex = SERIES_ACCENT,
            sortCue = "$popularLabel & Recent",
            items = gatedSeries.filter { RankingEngine.isNewRelease(it, nowEpochMs) }.sortedByDescendingOnce {
                RankingEngine.computePopularNewScore(it, nowEpochMs)
            },
            basePriority = 99f,
            lastWatchedByKey = lastWatchedByKey,
        )
        addVodCandidate(
            candidates,
            id = "new_rated_movies",
            title = "New & Well-Rated Movies",
            mediaType = MediaType.MOVIE,
            accentHex = MOVIE_ACCENT,
            sortCue = "Rating & Recent",
            items = newAndWellRated(gatedMovies, nowEpochMs),
            basePriority = 86.9f,
            lastWatchedByKey = lastWatchedByKey,
        )
        addVodCandidate(
            candidates,
            id = "new_rated_series",
            title = "New & Well-Rated Series",
            mediaType = MediaType.SERIES,
            accentHex = SERIES_ACCENT,
            sortCue = "Rating & Recent",
            items = newAndWellRated(gatedSeries, nowEpochMs),
            basePriority = 86.8f,
            lastWatchedByKey = lastWatchedByKey,
        )
        addVodCandidate(
            candidates,
            id = "new_seasons_series",
            title = "New Seasons",
            mediaType = MediaType.SERIES,
            accentHex = SERIES_ACCENT,
            sortCue = "Recently Updated",
            items = gatedSeries.filter { RankingEngine.hasNewSeason(it, nowEpochMs) }.sortedByDescendingOnce {
                RankingEngine.computePopularNewScore(it, nowEpochMs)
            },
            basePriority = 86.7f,
            lastWatchedByKey = lastWatchedByKey,
        )
        addVodCandidate(
            candidates,
            id = "trending_movies",
            title = "$popularLabel Movies",
            mediaType = MediaType.MOVIE,
            accentHex = MOVIE_ACCENT,
            sortCue = popularCue,
            items = gatedMovies
                .sortedByDescendingOnce {
                    if (hasWeeklyChart) {
                        val bitBoost = if ((it.microGenreMask and MicroGenreBits.TRENDING_WEEK) != 0L) 2.5f else 1.0f
                        RankingEngine.computeTrendingScore(it) * bitBoost
                    } else {
                        RankingEngine.computePopularScore(it, nowEpochMs)
                    }
                },
            basePriority = 94f,
            lastWatchedByKey = lastWatchedByKey,
        )
        addVodCandidate(
            candidates,
            id = "trending_series",
            title = "$popularLabel Series",
            mediaType = MediaType.SERIES,
            accentHex = SERIES_ACCENT,
            sortCue = popularCue,
            items = gatedSeries
                .sortedByDescendingOnce {
                    if (hasWeeklyChart) {
                        val bitBoost = if ((it.microGenreMask and MicroGenreBits.TRENDING_WEEK) != 0L) 2.5f else 1.0f
                        RankingEngine.computeTrendingScore(it) * bitBoost
                    } else {
                        RankingEngine.computePopularScore(it, nowEpochMs)
                    }
                },
            basePriority = 93f,
            lastWatchedByKey = lastWatchedByKey,
        )
        addVodCandidate(
            candidates,
            id = "top_rated_movies",
            title = "Top Rated Movies",
            mediaType = MediaType.MOVIE,
            accentHex = MOVIE_ACCENT,
            sortCue = "Highest Rated",
            items = gatedMovies
                .filter { it.voteCount >= 150 && it.voteAverage > 0f }
                .sortedByDescendingOnce { RankingEngine.computeTopRatedScore(it) },
            basePriority = 82f,
            lastWatchedByKey = lastWatchedByKey,
        )
        addVodCandidate(
            candidates,
            id = "top_rated_series",
            title = "Top Rated Series",
            mediaType = MediaType.SERIES,
            accentHex = SERIES_ACCENT,
            sortCue = "Highest Rated",
            items = gatedSeries
                .filter { it.voteCount >= 100 && it.voteAverage > 0f }
                .sortedByDescendingOnce { RankingEngine.computeTopRatedScore(it) },
            basePriority = 81f,
            lastWatchedByKey = lastWatchedByKey,
        )

        // Live TV Thematic Rows
        val sportsLive = onAirCards
            .filter { SPORTS_KEYWORDS.containsMatchIn("${it.categoryName} ${it.channelName}") }
            .sortedByDescendingOnce { LiveCuration.looksLikeLiveEvent(it.nowTitle) }
            .distinctBy { it.nowTitle }
        if (sportsLive.size >= MIN_LIVE_ROW_ITEMS) {
            val boost = (affinities["live_group:sports"] ?: 0f) * 3f
            candidates.add(
                CandidateRow(
                    ShelfRowModel(
                        id = "live_sports_now",
                        title = "Live Sports On Now",
                        mediaType = MediaType.LIVE_TV,
                        accentHex = LIVE_ACCENT,
                        sortCue = "Live Channels",
                        cardStyle = ShelfCardStyle.LIVE_16_9,
                        liveItems = sportsLive.take(MAX_ITEMS_PER_ROW),
                    ),
                    priority = 92f + boost,
                ),
            )
        }

        val moviesOnTv = onAirCards.filter { card ->
            card.matchedVodItemKey != null || card.backdropUrl.isNotBlank() ||
                card.categoryName.contains("movie", ignoreCase = true) ||
                card.categoryName.contains("cinema", ignoreCase = true)
        }
        if (moviesOnTv.size >= MIN_LIVE_ROW_ITEMS) {
            candidates.add(
                CandidateRow(
                    ShelfRowModel(
                        id = "live_movies_now",
                        title = "Movies Airing Live Right Now",
                        mediaType = MediaType.LIVE_TV,
                        accentHex = LIVE_ACCENT,
                        sortCue = "Now Playing on TV",
                        cardStyle = ShelfCardStyle.LIVE_16_9,
                        liveItems = moviesOnTv
                            .sortedByDescendingOnce { if (it.backdropUrl.isNotBlank()) 1 else 0 }
                            .take(MAX_ITEMS_PER_ROW),
                    ),
                    priority = 88f,
                ),
            )
        }

        val newsLive = onAirCards.filter {
            NEWS_KEYWORDS.containsMatchIn("${it.categoryName} ${it.channelName}")
        }
        if (newsLive.size >= MIN_LIVE_ROW_ITEMS) {
            val boost = (affinities["live_group:news"] ?: 0f) * 3f
            candidates.add(
                CandidateRow(
                    ShelfRowModel(
                        id = "live_news_now",
                        title = "Live News On Now",
                        mediaType = MediaType.LIVE_TV,
                        accentHex = LIVE_ACCENT,
                        sortCue = "Breaking & Headlines",
                        cardStyle = ShelfCardStyle.LIVE_16_9,
                        liveItems = newsLive.take(MAX_ITEMS_PER_ROW),
                    ),
                    priority = 76f + boost,
                ),
            )
        }

        // Streaming Provider Freshness Shelves (Series & Movies separated, ordered by latestReleaseDate DESC)
        ProviderBits.MAJOR_PROVIDERS.forEachIndexed { idx, provider ->
            val provAffinity = taste.provider(provider.bit) * 8f
            val baseProvPriority = 86f - (idx * 1.5f) + provAffinity

            val providerSeries = gatedSeries
                .filter { (it.providerMask and provider.bit) != 0L }
                .sortedWith(
                    compareByDescending<VodItemEntity> { it.latestReleaseDate.ifBlank { it.releaseDate } }
                        .thenByDescending { it.popularity },
                )
            addVodCandidate(
                candidates,
                id = "provider_${provider.id}_series",
                title = "New on ${provider.label} · Series",
                mediaType = MediaType.SERIES,
                accentHex = provider.accentHex,
                sortCue = "Most Recent First",
                items = providerSeries,
                basePriority = baseProvPriority,
                providerLabel = provider.label,
                providerAccent = provider.accentHex,
                lastWatchedByKey = lastWatchedByKey,
            )

            val providerMovies = gatedMovies
                .filter { (it.providerMask and provider.bit) != 0L }
                .sortedWith(
                    compareByDescending<VodItemEntity> { it.latestReleaseDate.ifBlank { it.releaseDate } }
                        .thenByDescending { it.popularity },
                )
            addVodCandidate(
                candidates,
                id = "provider_${provider.id}_movies",
                title = "New on ${provider.label} · Movies",
                mediaType = MediaType.MOVIE,
                accentHex = provider.accentHex,
                sortCue = "Most Recent First",
                items = providerMovies,
                basePriority = baseProvPriority - 0.5f,
                providerLabel = provider.label,
                providerAccent = provider.accentHex,
                lastWatchedByKey = lastWatchedByKey,
            )
        }

        tasteRows.firstOrNull { TasteKind.PICKS.owns(it) && it.mediaType == MediaType.MOVIE }
            ?.let { candidates.add(CandidateRow(it.copy(title = "Movie Picks for You"), 97f)) }
        tasteRows.firstOrNull { TasteKind.PICKS.owns(it) && it.mediaType == MediaType.SERIES }
            ?.let { candidates.add(CandidateRow(it.copy(title = "Series Picks for You"), 96f)) }

        // Because You Watched [X] (playable-only recommendedIds intersection)
        for ((type, pool, priority) in listOf(
            Triple(MediaType.MOVIE, gatedMovies, 91f),
            Triple(MediaType.SERIES, gatedSeries, 90f),
        )) {
            val built = tasteRows.firstOrNull { TasteKind.BECAUSE.owns(it) && it.mediaType == type }
            if (built != null) {
                candidates.add(CandidateRow(built, priority))
                continue
            }
            addBecauseYouWatchedCandidate(
                candidates = candidates,
                mediaType = type,
                pool = pool,
                vodByKey = vodByKey,
                watchHistory = watchHistory.filter { it.lastWatchedAtMs > tasteResetAtMs },
                savedItems = savedItems.filter { it.savedAtMs > tasteResetAtMs },
                priority = priority,
                watched = TasteShelves.watchedKeys(watchHistory),
                lastWatchedByKey = lastWatchedByKey,
                disliked = disliked,
                liked = liked,
            )
        }

        // Micro-Genre Shelves (strictly type-pure)
        addMicroGenreShelves(
            candidates = candidates,
            gatedMovies = gatedMovies,
            gatedSeries = gatedSeries,
            taste = taste,
            nowEpochMs = nowEpochMs,
            lastWatchedByKey = lastWatchedByKey,
        )
        return candidates
    }

    fun buildCatalogSectionFeed(
        mediaType: MediaType,
        subTab: CatalogSubTab,
        items: List<VodItemEntity>,
        categories: List<VodCategoryEntity>,
        watchHistory: List<WatchHistoryEntity>,
        savedItems: List<SavedItemEntity>,
        genreId: Int? = null,
        providerBit: Long? = null,
        categoryId: String? = null,
        nowEpochMs: Long = currentTimeMillis(),
        disliked: Set<String> = emptySet(),
        catalogSource: CatalogSource = CatalogSource.TVDB,
        taste: TasteScorer = TasteScorer.NONE,
        tasteRows: List<ShelfRowModel> = emptyList(),
    ): Pair<HeroStageModel?, List<ShelfRowModel>> {
        // TheTVDB ranks by overall popularity and has no weekly chart
        val hasWeeklyChart = catalogSource != CatalogSource.TVDB
        val popularLabel = if (hasWeeklyChart) "Trending" else "Popular"
        val popularCue = if (hasWeeklyChart) "This Week" else "Most Popular"
        val typeStr = mediaType.name
        val filteredAll = items.filter { it.mediaType == typeStr }
        val gated = filteredAll.filter { RankingEngine.passesQualityGate(it, nowEpochMs) }
        val accent = if (mediaType == MediaType.SERIES) SERIES_ACCENT else MOVIE_ACCENT
        val lastWatchedByKey = watchHistory.associate { it.itemKey to it.lastWatchedAtMs }

        val rows = mutableListOf<ShelfRowModel>()
        when (subTab) {
            CatalogSubTab.DISCOVER -> {
                val label = if (mediaType == MediaType.SERIES) "Series" else "Movies"
                addRowIfViable(
                    rows,
                    "sec_pop_$typeStr",
                    "Popular New $label",
                    mediaType,
                    accent,
                    "$popularLabel & Recent",
                    gated.filter { RankingEngine.isNewRelease(it, nowEpochMs) }
                        .sortedByDescendingOnce { RankingEngine.computePopularNewScore(it, nowEpochMs) },
                    lastWatchedByKey = lastWatchedByKey,
                )
                addRowIfViable(
                    rows,
                    "sec_rated_new_$typeStr",
                    "New & Well-Rated $label",
                    mediaType,
                    accent,
                    "Rating & Recent",
                    newAndWellRated(gated, nowEpochMs),
                    lastWatchedByKey = lastWatchedByKey,
                )
                addRowIfViable(
                    rows,
                    "sec_seasons_$typeStr",
                    "New Seasons",
                    mediaType,
                    accent,
                    "Recently Updated",
                    gated.filter { RankingEngine.hasNewSeason(it, nowEpochMs) }
                        .sortedByDescendingOnce { RankingEngine.computePopularNewScore(it, nowEpochMs) },
                    lastWatchedByKey = lastWatchedByKey,
                )
                addRowIfViable(
                    rows,
                    "sec_trend_$typeStr",
                    "$popularLabel $label",
                    mediaType,
                    accent,
                    popularCue,
                    gated.sortedByDescendingOnce {
                        if (hasWeeklyChart) {
                            RankingEngine.computeTrendingScore(it)
                        } else {
                            RankingEngine.computePopularScore(it, nowEpochMs)
                        }
                    },
                    lastWatchedByKey = lastWatchedByKey,
                )
                addRowIfViable(
                    rows,
                    "sec_top_$typeStr",
                    "Top Rated $label",
                    mediaType,
                    accent,
                    "Critically Acclaimed",
                    gated.sortedByDescendingOnce { RankingEngine.computeTopRatedScore(it) },
                    lastWatchedByKey = lastWatchedByKey,
                )
                val microCandidates = mutableListOf<CandidateRow>()
                if (mediaType == MediaType.MOVIE) {
                    addMicroGenreShelves(microCandidates, gated, emptyList(), taste, nowEpochMs, lastWatchedByKey)
                } else {
                    addMicroGenreShelves(microCandidates, emptyList(), gated, taste, nowEpochMs, lastWatchedByKey)
                }
                microCandidates.sortedByDescendingOnce { it.priority }.forEach { rows.add(it.row) }
                val shelves = tasteRows.filter { it.mediaType == mediaType }
                if (shelves.isNotEmpty()) {
                    val ordered = discoverOrder(typeStr, rows, shelves)
                    rows.clear()
                    rows.addAll(TasteShelves.spaced(ordered))
                }
            }

            CatalogSubTab.GENRES -> {
                if (genreId != null) {
                    val gLabel = GENRE_LABELS[genreId] ?: "Genre $genreId"
                    val matching = gated
                        .filter { hasGenre(it.genreIdsCsv, genreId) }
                        .sortedByDescendingOnce { RankingEngine.computePopularNewScore(it, nowEpochMs) }
                    if (matching.isNotEmpty()) {
                        rows.add(
                            ShelfRowModel(
                                id = "genre_${typeStr}_$genreId",
                                title = gLabel,
                                mediaType = mediaType,
                                accentHex = accent,
                                sortCue = "${matching.size} Titles",
                                cardStyle = ShelfCardStyle.POSTER_2_3,
                                vodItems = matching.map { toMediaCard(it, lastWatchedAtMs = lastWatchedByKey[it.itemKey]) },
                            ),
                        )
                    }
                } else {
                    val allSorted = gated
                        .sortedByDescendingOnce { RankingEngine.computePopularNewScore(it, nowEpochMs) }
                    if (allSorted.isNotEmpty()) {
                        rows.add(
                            ShelfRowModel(
                                id = "genre_${typeStr}_all",
                                title = if (mediaType == MediaType.SERIES) "All Series" else "All Movies",
                                mediaType = mediaType,
                                accentHex = accent,
                                sortCue = "${allSorted.size} Titles",
                                cardStyle = ShelfCardStyle.POSTER_2_3,
                                vodItems = allSorted.map { toMediaCard(it, lastWatchedAtMs = lastWatchedByKey[it.itemKey]) },
                            ),
                        )
                    }
                }
            }

            CatalogSubTab.PROVIDERS -> Unit // A page per service: see ServiceShelves

            CatalogSubTab.SAVED -> {
                val vodByKey = filteredAll.associateBy { it.itemKey }
                val savedCards = savedItems
                    .filter { it.mediaType == typeStr }
                    .mapNotNull { vodByKey[it.itemKey]?.let { v -> toMediaCard(v, lastWatchedAtMs = lastWatchedByKey[v.itemKey]) } }
                if (savedCards.isNotEmpty()) {
                    rows.add(
                        ShelfRowModel(
                            id = "saved_$typeStr",
                            title = if (mediaType == MediaType.SERIES) "Saved Series" else "Saved Movies",
                            mediaType = mediaType,
                            accentHex = accent,
                            sortCue = "Recently Added",
                            cardStyle = ShelfCardStyle.POSTER_2_3,
                            vodItems = savedCards,
                        ),
                    )
                }
            }

            CatalogSubTab.HISTORY -> {
                val vodByKey = filteredAll.associateBy { it.itemKey }
                val historyCards = watchHistory
                    .filter { it.mediaType == typeStr }
                    .map { h ->
                        val v = vodByKey[h.itemKey]
                        if (v != null) {
                            toMediaCard(v, lastWatchedAtMs = h.lastWatchedAtMs).copy(
                                progressFraction = h.progressFraction,
                                episodeLabel = if (h.seasonNumber > 0) "S${h.seasonNumber} E${h.episodeNumber}" else "",
                            )
                        } else {
                            MediaCardModel(
                                itemKey = h.itemKey,
                                mediaType = mediaType,
                                tmdbId = null,
                                title = h.title,
                                year = 0,
                                rating = 0f,
                                runtime = 0,
                                posterUrl = h.posterUrl,
                                backdropUrl = h.backdropUrl,
                                qualityBadge = "",
                                sourceCount = 1,
                                progressFraction = h.progressFraction,
                                episodeLabel = if (h.seasonNumber > 0) "S${h.seasonNumber} E${h.episodeNumber}" else "",
                            )
                        }
                    }
                if (historyCards.isNotEmpty()) {
                    rows.add(
                        ShelfRowModel(
                            id = "history_$typeStr",
                            title = if (mediaType == MediaType.SERIES) "Series History" else "Movie History",
                            mediaType = mediaType,
                            accentHex = accent,
                            sortCue = "Most Recent",
                            cardStyle = ShelfCardStyle.CONTINUE_16_9,
                            vodItems = historyCards,
                        ),
                    )
                }
            }

            CatalogSubTab.FOLDERS -> {
                val byCat = filteredAll.groupBy { it.categoryId }
                val targetCategory = if (!categoryId.isNullOrBlank()) {
                    categories.firstOrNull { it.categoryId == categoryId }
                } else {
                    categories.firstOrNull { !byCat[it.categoryId].isNullOrEmpty() } ?: categories.firstOrNull()
                }

                if (targetCategory != null) {
                    val catItems = byCat[targetCategory.categoryId].orEmpty()
                        .sortedByDescendingOnce { if (it.matchConfidence > 0) it.qualityScore else it.addedEpochSec.toFloat() }
                    if (catItems.isNotEmpty()) {
                        rows.add(
                            ShelfRowModel(
                                id = "folder_${typeStr}_${targetCategory.categoryId}",
                                title = LiveCuration.cleanCategoryName(targetCategory.name),
                                mediaType = mediaType,
                                accentHex = accent,
                                sortCue = "${catItems.size} Titles",
                                cardStyle = ShelfCardStyle.POSTER_2_3,
                                vodItems = catItems.map { toMediaCard(it, lastWatchedAtMs = lastWatchedByKey[it.itemKey]) },
                            ),
                        )
                    }
                } else if (categoryId.isNullOrBlank() && filteredAll.isNotEmpty()) {
                    val allItems = filteredAll
                        .sortedByDescendingOnce { if (it.matchConfidence > 0) it.qualityScore else it.addedEpochSec.toFloat() }
                    rows.add(
                        ShelfRowModel(
                            id = "folder_${typeStr}_all",
                            title = if (mediaType == MediaType.SERIES) "All Series" else "All Movies",
                            mediaType = mediaType,
                            accentHex = accent,
                            sortCue = "${allItems.size} Titles",
                            cardStyle = ShelfCardStyle.POSTER_2_3,
                            vodItems = allItems.map { toMediaCard(it, lastWatchedAtMs = lastWatchedByKey[it.itemKey]) },
                        ),
                    )
                }
            }
        }

        // No catalogue: show the playlist's own categories instead of an empty page
        if (subTab == CatalogSubTab.DISCOVER && rows.isEmpty() && filteredAll.none { it.matchConfidence > 0 }) {
            rows.addAll(ProviderShelves.rows(mediaType, filteredAll, categories, lastWatchedByKey))
        }

        val featurable = gated.filterNot { it.itemKey in disliked }
        val hero = if (mediaType == MediaType.MOVIE) {
            selectHeroStage(featurable, emptyList(), emptyList(), nowEpochMs, taste, lastWatchedByKey.keys, ahead = 1)
        } else {
            selectHeroStage(emptyList(), featurable, emptyList(), nowEpochMs, taste, lastWatchedByKey.keys, ahead = 1)
        }
        return hero to rows
    }

    /** Discover with taste shelves in it; a missing shelf closes the gap. */
    private fun discoverOrder(typeStr: String, generic: List<ShelfRowModel>, taste: List<ShelfRowModel>): List<ShelfRowModel> {
        val byId = generic.associateBy { it.id }
        fun shelf(kind: TasteKind) = taste.firstOrNull { kind.owns(it) }
        val head = listOfNotNull(
            shelf(TasteKind.PICKS),
            byId["sec_pop_$typeStr"],
            shelf(TasteKind.BECAUSE),
            byId["sec_rated_new_$typeStr"],
            shelf(TasteKind.PERSON),
            shelf(TasteKind.PAIR),
            byId["sec_trend_$typeStr"],
            shelf(TasteKind.EASY_MISS),
            byId["sec_seasons_$typeStr"],
            shelf(TasteKind.DIFFERENT),
        )
        val placed = head.mapTo(HashSet()) { it.id }
        // Top Rated, then the mood shelves
        return head + generic.filterNot { it.id in placed }
    }

    fun buildLibraryFeed(
        subTab: LibrarySubTab,
        movies: List<VodItemEntity>,
        series: List<VodItemEntity>,
        liveChannels: List<LiveChannelEntity>,
        epgByChannelId: Map<String, List<EpgProgrammeEntity>>,
        watchHistory: List<WatchHistoryEntity>,
        savedItems: List<SavedItemEntity>,
        nowEpochMs: Long = currentTimeMillis(),
    ): List<ShelfRowModel> {
        val vodByKey = HashMap<String, VodItemEntity>(movies.size + series.size).apply {
            movies.forEach { put(it.itemKey, it) }
            series.forEach { put(it.itemKey, it) }
        }
        val lastWatchedByKey = watchHistory.associate { it.itemKey to it.lastWatchedAtMs }
        val rows = mutableListOf<ShelfRowModel>()

        when (subTab) {
            LibrarySubTab.CONTINUE -> {
                buildContinueWatchingRow("lib_cont_series", "Continue Watching Series", MediaType.SERIES, watchHistory, vodByKey)
                    ?.let { rows.add(it) }
                buildContinueWatchingRow("lib_cont_movies", "Continue Watching Movies", MediaType.MOVIE, watchHistory, vodByKey)
                    ?.let { rows.add(it) }
            }

            LibrarySubTab.SAVED -> {
                val savedSeries = savedItems.filter { it.mediaType == "SERIES" }
                    .mapNotNull { vodByKey[it.itemKey]?.let { v -> toMediaCard(v, lastWatchedAtMs = lastWatchedByKey[v.itemKey]) } }
                if (savedSeries.isNotEmpty()) {
                    rows.add(
                        ShelfRowModel(
                            id = "lib_saved_series",
                            title = "Saved Series",
                            mediaType = MediaType.SERIES,
                            accentHex = SERIES_ACCENT,
                            sortCue = "${savedSeries.size} Saved",
                            cardStyle = ShelfCardStyle.POSTER_2_3,
                            vodItems = savedSeries,
                        ),
                    )
                }
                val savedMovies = savedItems.filter { it.mediaType == "MOVIE" }
                    .mapNotNull { vodByKey[it.itemKey]?.let { v -> toMediaCard(v, lastWatchedAtMs = lastWatchedByKey[v.itemKey]) } }
                if (savedMovies.isNotEmpty()) {
                    rows.add(
                        ShelfRowModel(
                            id = "lib_saved_movies",
                            title = "Saved Movies",
                            mediaType = MediaType.MOVIE,
                            accentHex = MOVIE_ACCENT,
                            sortCue = "${savedMovies.size} Saved",
                            cardStyle = ShelfCardStyle.POSTER_2_3,
                            vodItems = savedMovies,
                        ),
                    )
                }
            }

            LibrarySubTab.HISTORY -> {
                val histSeries = watchHistory.filter { it.mediaType == "SERIES" }.map { h ->
                    val v = vodByKey[h.itemKey]
                    (v?.let { toMediaCard(it, lastWatchedAtMs = h.lastWatchedAtMs) } ?: MediaCardModel(
                        itemKey = h.itemKey,
                        mediaType = MediaType.SERIES,
                        tmdbId = null,
                        title = h.title,
                        year = 0,
                        rating = 0f,
                        runtime = 0,
                        posterUrl = h.posterUrl,
                        backdropUrl = h.backdropUrl,
                        qualityBadge = "",
                        sourceCount = 1,
                    )).copy(
                        progressFraction = h.progressFraction,
                        episodeLabel = if (h.seasonNumber > 0) "S${h.seasonNumber} E${h.episodeNumber}" else "",
                    )
                }
                if (histSeries.isNotEmpty()) {
                    rows.add(
                        ShelfRowModel(
                            id = "lib_hist_series",
                            title = "Watched Series",
                            mediaType = MediaType.SERIES,
                            accentHex = SERIES_ACCENT,
                            sortCue = "History",
                            cardStyle = ShelfCardStyle.CONTINUE_16_9,
                            vodItems = histSeries,
                        ),
                    )
                }
                val histMovies = watchHistory.filter { it.mediaType == "MOVIE" }.map { h ->
                    val v = vodByKey[h.itemKey]
                    (v?.let { toMediaCard(it, lastWatchedAtMs = h.lastWatchedAtMs) } ?: MediaCardModel(
                        itemKey = h.itemKey,
                        mediaType = MediaType.MOVIE,
                        tmdbId = null,
                        title = h.title,
                        year = 0,
                        rating = 0f,
                        runtime = 0,
                        posterUrl = h.posterUrl,
                        backdropUrl = h.backdropUrl,
                        qualityBadge = "",
                        sourceCount = 1,
                    )).copy(progressFraction = h.progressFraction)
                }
                if (histMovies.isNotEmpty()) {
                    rows.add(
                        ShelfRowModel(
                            id = "lib_hist_movies",
                            title = "Watched Movies",
                            mediaType = MediaType.MOVIE,
                            accentHex = MOVIE_ACCENT,
                            sortCue = "History",
                            cardStyle = ShelfCardStyle.CONTINUE_16_9,
                            vodItems = histMovies,
                        ),
                    )
                }
            }

            LibrarySubTab.FAV_CHANNELS -> {
                val movieByTmdb = movies.mapNotNull { m -> m.tmdbId?.let { it to m } }.toMap()
                val favs = liveChannels.filter { it.isFavorite }.map { ch ->
                    toLiveCard(ch, epgByChannelId[ch.epgChannelId].orEmpty(), movieByTmdb, nowEpochMs)
                }
                if (favs.isNotEmpty()) {
                    rows.add(
                        ShelfRowModel(
                            id = "lib_fav_channels",
                            title = "Favorite Channels",
                            mediaType = MediaType.LIVE_TV,
                            accentHex = LIVE_ACCENT,
                            sortCue = "${favs.size} Channels",
                            cardStyle = ShelfCardStyle.LIVE_16_9,
                            liveItems = favs,
                        ),
                    )
                }
            }
        }
        return rows
    }

    fun toMediaCard(
        item: VodItemEntity,
        providerName: String = "",
        providerAccentHex: Long = 0L,
        lastWatchedAtMs: Long? = null,
    ): MediaCardModel {
        val resolvedProvider = if (providerName.isNotEmpty()) {
            providerName to providerAccentHex
        } else {
            primaryProviderInfo(item.providerMask)
        }
        val mType = if (item.mediaType == "SERIES") MediaType.SERIES else MediaType.MOVIE
        val techParts = buildList {
            if (item.sourceCount > 1) add("${item.sourceCount} sources")
        }
        val hasNewEp = if (mType == MediaType.SERIES && lastWatchedAtMs != null && lastWatchedAtMs > 0L) {
            val releaseDay = RankingEngine.parseEpochDay(item.latestReleaseDate)
            val watchedDay = lastWatchedAtMs.floorDiv(86_400_000L)
            releaseDay != null && releaseDay - watchedDay >= 1L
        } else {
            false
        }
        return MediaCardModel(
            itemKey = item.itemKey,
            mediaType = mType,
            tmdbId = item.tmdbId,
            title = item.title,
            year = item.releaseYear,
            rating = item.voteAverage,
            runtime = item.runtime,
            posterUrl = item.posterUrl,
            backdropUrl = item.backdropUrl,
            qualityBadge = item.bestQualityLabel,
            sourceCount = item.sourceCount,
            providerName = resolvedProvider.first,
            providerAccentHex = resolvedProvider.second,
            synopsis = "",
            techReadout = techParts.joinToString(" · "),
            hasNewEpisode = hasNewEp,
            certification = item.certification,
        )
    }

    fun toLiveCard(
        channel: LiveChannelEntity,
        programmes: List<EpgProgrammeEntity>,
        movieByTmdb: Map<Int, VodItemEntity>,
        nowEpochMs: Long = currentTimeMillis(),
    ): LiveCardModel {
        val nowProg = programmes.firstOrNull {
            it.startEpochMs <= nowEpochMs && it.endEpochMs > nowEpochMs && !LiveCuration.isPlaceholder(it)
        }
        val nextProg = programmes.firstOrNull {
            it.startEpochMs >= (nowProg?.endEpochMs ?: nowEpochMs) && !LiveCuration.isPlaceholder(it)
        }

        val durationMs = if (nowProg != null) max(1L, nowProg.endEpochMs - nowProg.startEpochMs) else 0L
        val elapsedMs = if (nowProg != null) (nowEpochMs - nowProg.startEpochMs).coerceIn(0L, durationMs) else 0L
        val progress = if (nowProg != null) (elapsedMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
        val remainingMin = if (nowProg != null) ((nowProg.endEpochMs - nowEpochMs) / 60_000L).coerceAtLeast(0L) else 0L
        val remainingLabel = if (nowProg != null) "${remainingMin}m left" else ""

        val matchedVodKey = nowProg?.matchedTmdbId?.let { movieByTmdb[it]?.itemKey }
        val backdrop = nowProg?.matchedBackdropUrl.orEmpty()

        return LiveCardModel(
            channelKey = channel.channelKey,
            streamId = channel.streamId,
            channelNum = channel.channelNum,
            channelName = channel.name,
            categoryId = channel.categoryId,
            categoryName = LiveCuration.cleanCategoryName(channel.categoryName),
            logoUrl = channel.logoUrl,
            streamUrl = channel.streamUrl,
            isFavorite = channel.isFavorite,
            nowTitle = nowProg?.title?.trim() ?: channel.name,
            nowDescription = nowProg?.description?.trim().orEmpty(),
            nextTitle = nextProg?.title.orEmpty(),
            remainingLabel = remainingLabel,
            progressFraction = progress,
            qualityLabel = channel.observedQuality,
            backdropUrl = backdrop,
            matchedVodItemKey = matchedVodKey,
            hasGuide = nowProg != null,
            isDead = channel.isDead,
            epgChannelId = channel.epgChannelId,
            catchUpDays = if (channel.tvArchive) channel.tvArchiveDays.coerceAtLeast(1) else 0,
        )
    }

    /** Started or with a next episode, and not taken off Continue Watching since it was last watched. */
    fun isInContinueWatching(entry: WatchHistoryEntity) = entry.continueHiddenAtMs < entry.lastWatchedAtMs &&
        if (entry.completed) entry.nextEpisodeId.isNotBlank() else entry.progressFraction in 0.01f..0.92f

    /** A finished episode with a successor is shown as that successor, not yet started. */
    private fun WatchHistoryEntity.upNext() = if (completed && nextEpisodeId.isNotBlank()) {
        copy(
            seasonNumber = nextSeasonNumber,
            episodeNumber = nextEpisodeNumber,
            episodeTitle = nextEpisodeTitle,
            progressFraction = 0f,
        )
    } else {
        this
    }

    private fun buildContinueWatchingRow(
        id: String,
        title: String,
        mediaType: MediaType,
        history: List<WatchHistoryEntity>,
        vodByKey: Map<String, VodItemEntity>,
    ): ShelfRowModel? {
        val typeStr = mediaType.name
        val cards = history
            .filter { it.mediaType == typeStr && isInContinueWatching(it) }
            .sortedByDescendingOnce { it.lastWatchedAtMs }
            .take(MAX_ITEMS_PER_ROW)
            .map { entry ->
                val h = entry.upNext()
                val vod = vodByKey[h.itemKey]
                val epLabel = if (mediaType == MediaType.SERIES && h.seasonNumber > 0) {
                    (if (entry.completed) "Next · " else "") + "S${h.seasonNumber} E${h.episodeNumber}" +
                        if (h.episodeTitle.isNotBlank()) " · ${h.episodeTitle}" else ""
                } else {
                    ""
                }
                if (vod != null) {
                    toMediaCard(vod, lastWatchedAtMs = h.lastWatchedAtMs).copy(
                        progressFraction = h.progressFraction,
                        episodeLabel = epLabel,
                    )
                } else {
                    MediaCardModel(
                        itemKey = h.itemKey,
                        mediaType = mediaType,
                        tmdbId = null,
                        title = h.title,
                        year = 0,
                        rating = 0f,
                        runtime = 0,
                        posterUrl = h.posterUrl,
                        backdropUrl = h.backdropUrl,
                        qualityBadge = "",
                        sourceCount = 1,
                        progressFraction = h.progressFraction,
                        episodeLabel = epLabel,
                    )
                }
            }
        if (cards.isEmpty()) return null
        return ShelfRowModel(
            id = id,
            title = title,
            mediaType = mediaType,
            accentHex = if (mediaType == MediaType.SERIES) SERIES_ACCENT else MOVIE_ACCENT,
            sortCue = "Resume",
            cardStyle = ShelfCardStyle.CONTINUE_16_9,
            vodItems = cards,
        )
    }

    private fun buildOnTvRightNowRow(
        channels: List<LiveChannelEntity>,
        liveCards: List<LiveCardModel>,
        onAirCards: List<LiveCardModel>,
        favoriteOrder: Map<String, Int>,
    ): ShelfRowModel? {
        val aliveCards = liveCards.filterNot { it.isDead }
        val aliveOnAir = onAirCards.filterNot { it.isDead }
        if (aliveCards.isEmpty()) return null
        val channelByKey = channels.associateBy { it.channelKey }
        val lastWatched = { card: LiveCardModel -> channelByKey[card.channelKey]?.lastWatchedAtMs ?: 0L }
        // The user's own channels always lead, then well-known networks that have something on
        val personal = aliveCards
            .filter { it.isFavorite || lastWatched(it) > 0L }
            .sortedWith(
                compareByDescending<LiveCardModel> { it.isFavorite }
                    .thenBy { card -> favoriteOrder[card.channelKey].takeIf { card.isFavorite } ?: Int.MAX_VALUE }
                    .thenByDescending { lastWatched(it) },
            )
        val sorted = (personal + aliveOnAir.ifEmpty { aliveCards })
            .distinctBy { it.channelKey }
            .take(MAX_ITEMS_PER_ROW)

        return ShelfRowModel(
            id = "on_tv_now",
            title = "On TV Right Now",
            mediaType = MediaType.LIVE_TV,
            accentHex = LIVE_ACCENT,
            sortCue = "Live Now & Next",
            cardStyle = ShelfCardStyle.LIVE_16_9,
            liveItems = sorted,
        )
    }

    private fun addBecauseYouWatchedCandidate(
        candidates: MutableList<CandidateRow>,
        mediaType: MediaType,
        pool: List<VodItemEntity>,
        vodByKey: Map<String, VodItemEntity>,
        watchHistory: List<WatchHistoryEntity>,
        savedItems: List<SavedItemEntity>,
        priority: Float,
        watched: Set<String> = emptySet(),
        lastWatchedByKey: Map<String, Long> = emptyMap(),
        disliked: Set<String> = emptySet(),
        liked: Set<String> = emptySet(),
    ) {
        val typeStr = mediaType.name
        val anchorVod = watchHistory
            .filter { it.mediaType == typeStr }
            .sortedByDescendingOnce { it.lastWatchedAtMs }
            .mapNotNull { vodByKey[it.itemKey] }
            .firstOrNull { it.recommendedIdsCsv.isNotBlank() && it.itemKey !in disliked }
            ?: savedItems
                .filter { it.mediaType == typeStr }
                .sortedByDescendingOnce { it.savedAtMs }
                .mapNotNull { vodByKey[it.itemKey] }
                .firstOrNull { it.recommendedIdsCsv.isNotBlank() && it.itemKey !in disliked }
            ?: return

        val recIds = anchorVod.recommendedIdsCsv
            .split(',')
            .mapNotNull { it.trim().toIntOrNull() }
            .toSet()
        if (recIds.isEmpty()) return

        val poolByTmdb = pool.mapNotNull { v -> v.tmdbId?.let { it to v } }.toMap()
        val playableRecs = recIds.mapNotNull { poolByTmdb[it] }
            .filter { it.itemKey != anchorVod.itemKey }
            .sortedByDescendingOnce { it.qualityScore }
            .sortedBy { it.itemKey in watched }

        addVodCandidate(
            candidates = candidates,
            id = "because_you_watched_${typeStr}_${anchorVod.tmdbId ?: anchorVod.itemKey}",
            title = TasteShelves.becauseTitle(anchorVod.title, anchorVod.itemKey in liked),
            mediaType = mediaType,
            accentHex = if (mediaType == MediaType.SERIES) SERIES_ACCENT else MOVIE_ACCENT,
            sortCue = "Recommended For You",
            items = playableRecs,
            basePriority = priority,
            lastWatchedByKey = lastWatchedByKey,
        )
    }

    private fun addMicroGenreShelves(
        candidates: MutableList<CandidateRow>,
        gatedMovies: List<VodItemEntity>,
        gatedSeries: List<VodItemEntity>,
        taste: TasteScorer,
        nowEpochMs: Long,
        lastWatchedByKey: Map<String, Long> = emptyMap(),
    ) {
        data class MicroSpec(
            val id: String,
            val title: String,
            val mediaType: MediaType,
            val bit: Long,
            val fallbackGenreIds: Set<Int>,
            val minRating: Float = 0f,
            val yearRange: IntRange? = null,
            val runtimeRange: IntRange? = null,
            val priority: Float,
            val affinityTag: String,
        )

        val specs = listOf(
            MicroSpec("quick_movies", "Quick Movie Night Under 100 Min", MediaType.MOVIE, MicroGenreBits.QUICK_MOVIE, emptySet(), 6.5f, null, 60..100, 78f, "genre:35"),
            MicroSpec("acclaimed_dramas", "Critically Acclaimed Dramas", MediaType.MOVIE, MicroGenreBits.ACCLAIMED_DRAMA, setOf(18), 7.4f, null, null, 77f, "genre:18"),
            MicroSpec("classics_90s_00s", "90s & 2000s Classics", MediaType.MOVIE, MicroGenreBits.CLASSICS_90S_00S, emptySet(), 7.2f, 1990..2009, null, 75f, "genre:18"),
            MicroSpec("binge_crime", "Binge-Worthy Crime & Mystery", MediaType.SERIES, MicroGenreBits.BINGE_CRIME, setOf(80, 9648), 7.2f, null, null, 79f, "genre:80"),
            MicroSpec("prestige_drama_tv", "Prestige TV Dramas", MediaType.SERIES, MicroGenreBits.PRESTIGE_DRAMA_TV, setOf(18), 7.6f, null, null, 76f, "genre:18"),
            MicroSpec("limited_series", "Limited Series & Miniseries", MediaType.SERIES, MicroGenreBits.LIMITED_SERIES, emptySet(), 7.2f, null, null, 74f, "genre:18"),
            MicroSpec("scifi_movies", "Sci-Fi & Fantasy Worlds · Movies", MediaType.MOVIE, MicroGenreBits.SCI_FI_WORLDS, setOf(878, 14), 6.8f, null, null, 73f, "genre:878"),
            MicroSpec("scifi_series", "Sci-Fi & Fantasy Worlds · Series", MediaType.SERIES, MicroGenreBits.SCI_FI_WORLDS, setOf(10765, 878, 14), 7.0f, null, null, 72f, "genre:10765"),
            MicroSpec("action_movies", "Action Blockbusters", MediaType.MOVIE, MicroGenreBits.ACTION_BLOCKBUSTER, setOf(28, 12), 6.5f, null, null, 71f, "genre:28"),
            MicroSpec("comedy_movies", "Crowd-Pleasing Comedies", MediaType.MOVIE, MicroGenreBits.CROWD_COMEDY, setOf(35), 6.5f, null, null, 70f, "genre:35"),
            MicroSpec("comedy_series", "Comedy · Series", MediaType.SERIES, MicroGenreBits.CROWD_COMEDY, setOf(35), 7.0f, null, null, 69f, "genre:35"),
            MicroSpec("thrillers", "Edge-of-Your-Seat Thrillers", MediaType.MOVIE, MicroGenreBits.THRILLER_NIGHT, setOf(53), 6.6f, null, null, 68f, "genre:53"),
            MicroSpec("family_movie_night", "Family Movie Night", MediaType.MOVIE, MicroGenreBits.FAMILY_MOVIE_NIGHT, setOf(10751, 16), 6.6f, null, null, 67f, "genre:10751"),
            MicroSpec("docs_movies", "Documentaries · Movies", MediaType.MOVIE, MicroGenreBits.DOCS_AND_TRUE_CRIME, setOf(99), 6.8f, null, null, 65f, "genre:99"),
            MicroSpec("docs_series", "Docuseries & True Crime", MediaType.SERIES, MicroGenreBits.DOCS_AND_TRUE_CRIME, setOf(99), 7.0f, null, null, 64f, "genre:99"),
            MicroSpec("epic_cinema", "Epic Cinema 2.5h+", MediaType.MOVIE, MicroGenreBits.EPIC_CINEMA, emptySet(), 7.3f, null, 150..400, 63f, "genre:12"),
            MicroSpec("horror_night", "Horror & Supernatural", MediaType.MOVIE, MicroGenreBits.HORROR_NIGHT, setOf(27), 6.2f, null, null, 62f, "genre:27"),
        ) + ThemedShelves.on(nowEpochMs).map { theme ->
            MicroSpec(theme.id, theme.title, theme.mediaType, theme.bit, emptySet(), priority = theme.priority, affinityTag = theme.affinityTag)
        }

        for (spec in specs) {
            val sourcePool = if (spec.mediaType == MediaType.SERIES) gatedSeries else gatedMovies
            if (sourcePool.isEmpty()) continue

            val matched = sourcePool.filter { item ->
                if ((item.microGenreMask and spec.bit) != 0L) return@filter true
                val ratingOk = item.voteAverage >= spec.minRating
                val yearOk = spec.yearRange == null || item.releaseYear in spec.yearRange
                val runtimeOk = spec.runtimeRange == null || item.runtime in spec.runtimeRange
                val genreOk = spec.fallbackGenreIds.isEmpty() ||
                    spec.fallbackGenreIds.any { gid -> hasGenre(item.genreIdsCsv, gid) }
                val hasFallbackRule = spec.fallbackGenreIds.isNotEmpty() || spec.yearRange != null || spec.runtimeRange != null
                hasFallbackRule && ratingOk && yearOk && runtimeOk && genreOk
            }.sortedByDescendingOnce { RankingEngine.computePopularNewScore(it, nowEpochMs) }

            val affinityBoost = (spec.affinityTag.removePrefix("genre:").toIntOrNull()?.let(taste::genre) ?: 0f) * 9f
            addVodCandidate(
                candidates = candidates,
                id = spec.id,
                title = spec.title,
                mediaType = spec.mediaType,
                accentHex = if (spec.mediaType == MediaType.SERIES) SERIES_ACCENT else MOVIE_ACCENT,
                sortCue = "Curated",
                items = matched,
                basePriority = spec.priority + affinityBoost,
                lastWatchedByKey = lastWatchedByKey,
            )
        }
    }

    private fun timeOfDayBoost(rowId: String, localHourOfDay: Int): Float {
        return when (localHourOfDay) {
            in 6..11 -> when (rowId) {
                "live_news_now" -> 20f
                "family_movie_night" -> 20f
                else -> 0f
            }
            in 18..22 -> when (rowId) {
                "live_sports_now" -> 12f
                "popular_new_movies" -> 10f
                "quick_movies" -> 18f
                "live_movies_now" -> 12f
                else -> 0f
            }
            23, in 0..5 -> when (rowId) {
                "binge_crime" -> 18f
                "thrillers" -> 24f
                "horror_night" -> 28f
                "scifi_movies", "scifi_series" -> 16f
                else -> 0f
            }
            else -> 0f
        }
    }

    private fun newAndWellRated(pool: List<VodItemEntity>, nowEpochMs: Long): List<VodItemEntity> =
        pool.filter { RankingEngine.isNewAndWellRated(it, nowEpochMs) }
            .sortedByDescendingOnce { RankingEngine.computeFreshAcclaimScore(it, nowEpochMs) }

    private fun addVodCandidate(
        candidates: MutableList<CandidateRow>,
        id: String,
        title: String,
        mediaType: MediaType,
        accentHex: Long,
        sortCue: String,
        items: List<VodItemEntity>,
        basePriority: Float,
        providerLabel: String = "",
        providerAccent: Long = 0L,
        lastWatchedByKey: Map<String, Long> = emptyMap(),
    ) {
        if (items.size < MIN_VOD_ROW_ITEMS) return
        val cards = items.take(MAX_ITEMS_PER_ROW * 2).map {
            toMediaCard(it, providerLabel, providerAccent, lastWatchedByKey[it.itemKey])
        }
        candidates.add(
            CandidateRow(
                row = ShelfRowModel(
                    id = id,
                    title = title,
                    mediaType = mediaType,
                    accentHex = accentHex,
                    sortCue = sortCue,
                    cardStyle = ShelfCardStyle.POSTER_2_3,
                    vodItems = cards,
                ),
                priority = basePriority,
            ),
        )
    }

    private fun addRowIfViable(
        target: MutableList<ShelfRowModel>,
        id: String,
        title: String,
        mediaType: MediaType,
        accentHex: Long,
        sortCue: String,
        items: List<VodItemEntity>,
        providerName: String = "",
        providerAccent: Long = 0L,
        lastWatchedByKey: Map<String, Long> = emptyMap(),
    ) {
        if (items.size < MIN_VOD_ROW_ITEMS) return
        target.add(
            ShelfRowModel(
                id = id,
                title = title,
                mediaType = mediaType,
                accentHex = accentHex,
                sortCue = sortCue,
                cardStyle = ShelfCardStyle.POSTER_2_3,
                vodItems = items.take(MAX_ITEMS_PER_ROW).map {
                    toMediaCard(it, providerName, providerAccent, lastWatchedByKey[it.itemKey])
                },
            ),
        )
    }

    private fun deduplicateRow(
        row: ShelfRowModel,
        recentVodWindow: ArrayDeque<Set<String>>,
        recentLiveWindow: ArrayDeque<Set<String>>,
        usedVodKeys: Set<String>,
    ): ShelfRowModel? {
        return when (row.mediaType) {
            MediaType.LIVE_TV -> {
                val adjacentLive = recentLiveWindow.flatten().toSet()
                val filtered = row.liveItems.filterNot { it.channelKey in adjacentLive }.take(MAX_ITEMS_PER_ROW)
                if (filtered.size < MIN_LIVE_ROW_ITEMS) return null
                row.copy(liveItems = filtered)
            }
            MediaType.MOVIE, MediaType.SERIES -> {
                val adjacentVod = recentVodWindow.flatten().toSet()
                // A taste shelf's order means something (the mix, unwatched first): drop repeats, don't reshuffle
                if (TasteKind.PICKS.owns(row) || TasteKind.BECAUSE.owns(row)) {
                    val kept = row.vodItems.filterNot { it.itemKey in adjacentVod }
                    val items = if (kept.size < MIN_VOD_ROW_ITEMS) row.vodItems else kept
                    return row.copy(vodItems = items.take(MAX_ITEMS_PER_ROW))
                }
                val nonAdjacent = row.vodItems.filterNot { it.itemKey in adjacentVod }
                val isSemanticAnchorRow = row.id.startsWith("provider_") ||
                    // Small pools: keep the shelf even when some of its titles showed just above
                    row.id.startsWith("new_rated_") || row.id.startsWith("new_seasons_")
                if (!isSemanticAnchorRow && nonAdjacent.size < MIN_VOD_ROW_ITEMS) return null
                // Prefer unseen non-adjacent items first, then seen non-adjacent, then adjacent fallback for semantic anchor rows
                val fresh = nonAdjacent.filterNot { it.itemKey in usedVodKeys }
                val reused = nonAdjacent.filter { it.itemKey in usedVodKeys }
                val adjacentFallback = if (isSemanticAnchorRow) {
                    row.vodItems.filter { it.itemKey in adjacentVod }
                } else {
                    emptyList()
                }
                val finalItems = (fresh + reused + adjacentFallback).take(MAX_ITEMS_PER_ROW)
                if (finalItems.size < MIN_VOD_ROW_ITEMS) return null
                row.copy(vodItems = finalItems)
            }
        }
    }

    private fun trailingTwoSameType(rows: List<ShelfRowModel>): MediaType? {
        if (rows.size < MAX_CONSECUTIVE_SAME_TYPE) return null
        val last = rows[rows.size - 1].mediaType
        val prev = rows[rows.size - 2].mediaType
        return if (last == prev) last else null
    }

    private fun pushWindow(window: ArrayDeque<Set<String>>, keys: Set<String>) {
        window.addLast(keys)
        while (window.size > 2) {
            window.removeFirst()
        }
    }

    /**
     * The Featured title: recent, well rated, close to what this profile watches and not started yet. The best
     * [FEATURED_POOL] take turns, so a page shows a few different ones through a day and the same one on
     * every visit in between.
     */
    internal fun selectHeroStage(
        movies: List<VodItemEntity>,
        series: List<VodItemEntity>,
        liveCards: List<LiveCardModel>,
        nowEpochMs: Long,
        taste: TasteScorer = TasteScorer.NONE,
        seenKeys: Set<String> = emptySet(),
        // Movies and Series run one turn ahead of Home, so they don't open on the title Home just showed
        ahead: Int = 0,
    ): HeroStageModel? {
        // Hero freshness uses the original release date so a long-running show with a new
        // season (e.g. a 1989 sitcom) cannot outrank a genuinely new title.
        val heroScore = { item: VodItemEntity ->
            RankingEngine.computePopularNewScore(
                latestReleaseDate = item.releaseDate.ifBlank { item.latestReleaseDate },
                releaseYear = item.releaseYear,
                voteCount = item.voteCount,
                voteAverage = item.voteAverage,
                microGenreMask = item.microGenreMask,
                nowEpochMs = nowEpochMs,
            ) * (1f + HERO_TASTE * taste.match(item).coerceIn(-1f, 1f))
        }
        val pictured = (movies + series).filter { it.backdropUrl.isNotBlank() }
        val pool = pictured
            .filter { it.itemKey !in seenKeys && it.voteAverage >= FEATURED_MIN_RATING }
            .sortedByDescendingOnce(heroScore)
            .take(FEATURED_POOL)
        val turn = (nowEpochMs / FEATURED_TURN_MS + ahead).mod(pool.size.coerceAtLeast(1))

        val topVod = pool.getOrNull(turn)
            ?: pictured.maxByOrNull(heroScore)
            ?: (movies + series).maxByOrNull(heroScore)

        if (topVod != null) {
            val isSeries = topVod.mediaType == "SERIES"
            val prov = primaryProviderInfo(topVod.providerMask)
            val lengthLabel = when {
                isSeries -> "Series"
                topVod.runtime > 0 -> "${topVod.runtime}m"
                else -> "Movie"
            }
            val tech = if (topVod.sourceCount > 1) "${topVod.sourceCount} sources" else ""

            return HeroStageModel(
                itemKey = topVod.itemKey,
                mediaType = if (isSeries) MediaType.SERIES else MediaType.MOVIE,
                title = topVod.title,
                providerLabel = prov.first,
                providerAccentHex = prov.second,
                typeLabel = if (isSeries) "SERIES" else "MOVIE",
                rating = topVod.voteAverage,
                year = topVod.releaseYear,
                lengthLabel = lengthLabel,
                qualityBadge = topVod.bestQualityLabel,
                synopsis = "",
                playLabel = if (isSeries) "Watch Series" else "Play Movie",
                sourceCount = topVod.sourceCount,
                techReadout = tech,
                backdropUrl = topVod.backdropUrl,
                isLive = false,
            )
        }

        val topLive = liveCards.firstOrNull { it.isFavorite } ?: liveCards.firstOrNull() ?: return null
        return HeroStageModel(
            itemKey = topLive.channelKey,
            mediaType = MediaType.LIVE_TV,
            title = topLive.nowTitle.ifBlank { topLive.channelName },
            providerLabel = topLive.channelName,
            providerAccentHex = LIVE_ACCENT,
            typeLabel = "LIVE TV",
            rating = 0f,
            year = 0,
            lengthLabel = topLive.remainingLabel.ifBlank { "Live" },
            qualityBadge = topLive.qualityLabel,
            synopsis = topLive.nowDescription,
            playLabel = "Watch Live",
            sourceCount = 1,
            techReadout = listOf(topLive.channelName, topLive.qualityLabel).filter { it.isNotBlank() }.joinToString(" · "),
            backdropUrl = topLive.backdropUrl,
            isLive = true,
            liveChannel = topLive,
        )
    }

    private fun primaryProviderInfo(providerMask: Long): Pair<String, Long> {
        if (providerMask != 0L) {
            for (provider in ProviderBits.MAJOR_PROVIDERS) {
                if ((providerMask and provider.bit) != 0L) {
                    return provider.label to provider.accentHex
                }
            }
        }
        return "" to DEFAULT_ACCENT
    }

    private fun hasGenre(genreIdsCsv: String, genreId: Int): Boolean {
        if (genreIdsCsv.isBlank()) return false
        val target = genreId.toString()
        return genreIdsCsv.split(',').any { it.trim() == target }
    }

    internal val GENRE_LABELS = mapOf(
        28 to "Action",
        12 to "Adventure",
        16 to "Animation",
        35 to "Comedy",
        80 to "Crime",
        99 to "Documentary",
        18 to "Drama",
        10751 to "Family",
        14 to "Fantasy",
        36 to "History",
        27 to "Horror",
        9648 to "Mystery",
        10749 to "Romance",
        878 to "Sci-Fi",
        10759 to "Action & Adventure",
        10762 to "Kids",
        10765 to "Sci-Fi & Fantasy",
        10768 to "War & Politics",
        53 to "Thriller",
        10752 to "War",
    )

    private val GENRE_ORDER = listOf(
        28, 12, 18, 35, 80, 9648, 878, 10765, 14, 53, 27, 10751, 16, 99, 10749, 36, 10752,
    )

    // Selectors here parse dates and run regexes; plain sortedBy would re-run them on every
    // comparison (n log n times). Compute each key once, then sort.
    private inline fun <T, R : Comparable<R>> List<T>.sortedByDescendingOnce(selector: (T) -> R): List<T> =
        map { it to selector(it) }.sortedByDescending { it.second }.map { it.first }

    private inline fun <T, R : Comparable<R>> List<T>.sortedByOnce(selector: (T) -> R): List<T> =
        map { it to selector(it) }.sortedBy { it.second }.map { it.first }
}
