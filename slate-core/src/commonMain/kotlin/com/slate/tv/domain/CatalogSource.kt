package com.slate.tv.domain

/** Where title details and artwork come from. Fixed when the app is built, with `-Pslate.catalogue`. */
enum class CatalogSource(
    /** Bundled copy in assets, or empty when the build ships none. */
    val seedAsset: String,
    val label: String,
    /** The credit this source's terms ask for. */
    val credit: String,
    /** Bundled ratings, for a source that has none of its own. */
    val ratingsAsset: String = "",
    /** Bundled cast, trailers and coming titles, and next episodes. */
    val extrasAsset: String = "",
    val episodesAsset: String = "",
    /** Said after a film's rating on its page when it is not viewers' own. */
    val filmRatingNote: String = "",
    val ratingsLabel: String = "",
    val ratingsCredit: String = "",
    val availabilityLabel: String = "",
    val availabilityCredit: String = "",
    val availabilityUrl: String = "",
) {
    TMDB(
        seedAsset = "catalog_seed.json.gz",
        label = "TMDB",
        credit = "This product uses the TMDB API but is not endorsed or certified by TMDB.",
    ),
    TVDB(
        seedAsset = "catalog_seed_tvdb.json.gz",
        label = "TheTVDB",
        credit = "Metadata provided by TheTVDB. Please consider adding missing information or subscribing at thetvdb.com.",
        ratingsAsset = "ratings_seed.json.gz",
        extrasAsset = "extras_seed.json.gz",
        episodesAsset = "episodes_seed.json.gz",
        filmRatingNote = "critics",
        ratingsLabel = "TVmaze and Wikidata",
        ratingsCredit = "Series ratings and episode dates from TVmaze, tvmaze.com (CC BY-SA 4.0). Films show critics' averages from Wikidata. " +
            "Titles without either show your playlist's rating.",
        availabilityLabel = "Movie of the Night",
        availabilityCredit = "Streaming availability information is provided by Streaming Availability API by Movie of the Night. " +
            "https://www.movieofthenight.com/about/api",
        availabilityUrl = "https://www.movieofthenight.com/about/api",
    ),
    NONE(seedAsset = "", label = "", credit = ""),
    ;

    companion object {
        /**
         * Titles are keyed by TMDB id whichever source is used. TheTVDB lists that id for most titles; the rest get
         * this plus their TheTVDB id. Must match TVDB_ID_BASE in `snapshot-builder/build_tvdb_snapshot.py`.
         */
        const val TVDB_ID_BASE = 1_000_000_000

        /** True for an id other services know as a TMDB id. */
        fun isTmdbId(id: Int): Boolean = id in 1 until TVDB_ID_BASE

        /** TMDB gives a path to put after its image address; TheTVDB gives the whole address. */
        fun imageUrl(tmdbBase: String, path: String): String = when {
            path.isBlank() -> ""
            path.startsWith("https://") -> path
            else -> tmdbBase + path
        }
    }
}
