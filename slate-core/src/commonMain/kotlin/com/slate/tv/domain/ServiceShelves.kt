package com.slate.tv.domain

import com.slate.tv.data.db.VodItemEntity

/** One streaming service's page: shelves, and everything it has for "Browse all". */
data class ServiceFeed(
    val shelves: List<ShelfRowModel>,
    val all: List<MediaCardModel>,
)

/** The shelves of Movies or Series → Streaming. Every shelf holds one media type. */
object ServiceShelves {
    const val MIN_ITEMS = 3
    private const val MAX_ITEMS = 20
    private const val MIN_GENRE_ITEMS = 5
    private const val MAX_GENRES = 3
    private const val POPULAR_MIN_RATING = 6.0f
    private const val TOP_RATED_MIN_VOTES = 150

    /**
     * [items] may hold any title; only [mediaType]'s on [provider] are used. [comingSoon] is already limited to
     * the service. [disliked] titles are not suggested, but stay in [ServiceFeed.all].
     * [picks] is the profile's Picks shelf built from this service's titles; it goes after "New", never first.
     * The other shelves don't depend on the profile's taste.
     */
    fun build(
        mediaType: MediaType,
        provider: StreamingProvider,
        items: List<VodItemEntity>,
        nowEpochMs: Long,
        lastWatchedByKey: Map<String, Long> = emptyMap(),
        disliked: Set<String> = emptySet(),
        comingSoon: ShelfRowModel? = null,
        picks: ShelfRowModel? = null,
    ): ServiceFeed {
        val onService = items.filter { it.mediaType == mediaType.name && (it.providerMask and provider.bit) != 0L }
        val suggestable = onService.filter { it.itemKey !in disliked && RankingEngine.passesQualityGate(it, nowEpochMs) }

        fun card(item: VodItemEntity) =
            RowEngine.toMediaCard(item, provider.label, provider.accentHex, lastWatchedByKey[item.itemKey])

        fun shelf(id: String, title: String, sortCue: String, titles: List<VodItemEntity>): ShelfRowModel? =
            if (titles.size < MIN_ITEMS) {
                null
            } else {
                ShelfRowModel(
                    id = "svc_${provider.id}_${mediaType.name}_$id",
                    title = "$title on ${provider.label}",
                    mediaType = mediaType,
                    accentHex = provider.accentHex,
                    sortCue = sortCue,
                    cardStyle = ShelfCardStyle.POSTER_2_3,
                    vodItems = titles.take(MAX_ITEMS).map(::card),
                )
            }

        val premieres = suggestable.filter { RankingEngine.isNewRelease(it, nowEpochMs) }
            .sortedWith(compareByDescending<VodItemEntity> { it.releaseDate }.thenByDescending { it.popularity })
        val newSeasons = suggestable.filter { RankingEngine.hasNewSeason(it, nowEpochMs) }
            .sortedWith(compareByDescending<VodItemEntity> { it.latestReleaseDate }.thenByDescending { it.popularity })
        val popular = suggestable
            .filter { RankingEngine.computeBayesianRating(it.voteCount, it.voteAverage) >= POPULAR_MIN_RATING }
            .map { it to RankingEngine.computePopularScore(it, nowEpochMs) }
            .sortedByDescending { it.second }
            .map { it.first }
        val topRated = suggestable.filter { it.voteCount >= TOP_RATED_MIN_VOTES && it.voteAverage > 0f }
            .sortedWith(compareByDescending<VodItemEntity> { it.voteAverage }.thenByDescending { it.voteCount })

        val byGenre = HashMap<Int, MutableList<VodItemEntity>>()
        for (item in suggestable) {
            item.genreIdsCsv.split(',').mapNotNull { it.trim().toIntOrNull() }.distinct()
                .forEach { byGenre.getOrPut(it) { mutableListOf() }.add(item) }
        }
        val genres = byGenre.entries
            .filter { it.value.size >= MIN_GENRE_ITEMS && it.key in RowEngine.GENRE_LABELS }
            .sortedWith(compareByDescending<Map.Entry<Int, List<VodItemEntity>>> { it.value.size }.thenBy { it.key })
            .take(MAX_GENRES)
            .mapNotNull { (genreId, titles) ->
                val ranked = titles.map { it to RankingEngine.computePopularNewScore(it, nowEpochMs) }
                    .sortedByDescending { it.second }
                    .map { it.first }
                shelf("genre_$genreId", RowEngine.GENRE_LABELS.getValue(genreId), "Popular & Recent", ranked)
            }

        val generic = listOfNotNull(
            shelf("new", "New", "Newest First", premieres),
            shelf("seasons", "New seasons", "Recently Updated", newSeasons),
            shelf("popular", "Popular", "Most Popular", popular),
            shelf("top", "Top rated", "Highest Rated", topRated),
            comingSoon?.takeIf { it.vodItems.size >= MIN_ITEMS }
                ?.copy(title = "Coming soon on ${provider.label}", accentHex = provider.accentHex),
        ) + genres
        // After "New", which leads when there is one; with no other shelf there is nothing to follow
        val shelves = if (picks == null || generic.isEmpty()) {
            generic
        } else {
            val own = picks.copy(
                id = "svc_${provider.id}_${mediaType.name}_picks",
                title = "Picks for You on ${provider.label}",
                accentHex = provider.accentHex,
            )
            generic.take(1) + own + generic.drop(1)
        }

        val all = onService
            .sortedWith(
                compareByDescending<VodItemEntity> { it.latestReleaseDate.ifBlank { it.releaseDate } }
                    .thenByDescending { it.popularity },
            )
            .map(::card)
        return ServiceFeed(shelves, all)
    }
}
