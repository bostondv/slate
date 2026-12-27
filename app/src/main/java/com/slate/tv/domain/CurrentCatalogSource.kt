package com.slate.tv.domain

import com.slate.tv.BuildConfig

private val built: CatalogSource = when (BuildConfig.CATALOGUE) {
    "tmdb" -> CatalogSource.TMDB
    "none" -> CatalogSource.NONE
    else -> CatalogSource.TVDB
}

/** The source this APK was built with. */
val CatalogSource.Companion.current: CatalogSource get() = built
