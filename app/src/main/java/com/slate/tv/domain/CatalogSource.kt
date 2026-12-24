package com.slate.tv.domain

import com.slate.tv.BuildConfig

/** Where title details and artwork come from. Fixed when the app is built, with `-Pslate.catalogue`. */
enum class CatalogSource(
    /** Bundled copy in assets, or empty when the build ships none. */
    val seedAsset: String,
    val label: String,
    /** The credit this source's terms ask for. */
    val credit: String,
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
    ),
    NONE(seedAsset = "", label = "", credit = ""),
    ;

    companion object {
        /**
         * Titles are keyed by TMDB id whichever source is used. TheTVDB lists that id for most titles; the rest get
         * this plus their TheTVDB id. Must match TVDB_ID_BASE in `snapshot-builder/build_tvdb_snapshot.py`.
         */
        const val TVDB_ID_BASE = 1_000_000_000

        val current: CatalogSource = when (BuildConfig.CATALOGUE) {
            "tvdb" -> TVDB
            "none" -> NONE
            else -> TMDB
        }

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
