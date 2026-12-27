package com.slate.tv.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** An actor, director or creator from the extras file. */
@Entity(tableName = "people")
data class PersonEntity(
    @PrimaryKey val personId: Int,
    val name: String,
    val photoUrl: String, // "" when there is none
)

/** Who made or stars in a catalogue title, in billing order. */
@Entity(
    tableName = "title_people",
    primaryKeys = ["mediaType", "tmdbId", "role", "position"],
    indices = [Index(value = ["personId"])],
)
data class TitlePersonEntity(
    val mediaType: String, // "MOVIE" or "SERIES"
    val tmdbId: Int,       // the catalogue id, as in tmdb_catalog
    val role: String,
    val position: Int,
    val personId: Int,
    val character: String, // "" for crew and when unknown
) {
    companion object {
        const val CAST = "CAST"
        const val DIRECTOR = "DIRECTOR"
        const val CREATOR = "CREATOR"
    }
}

/** YouTube video id of a catalogue title's trailer. Titles without one have no row. */
@Entity(tableName = "title_trailers", primaryKeys = ["mediaType", "tmdbId"])
data class TitleTrailerEntity(
    val mediaType: String,
    val tmdbId: Int,
    val youtubeId: String,
)

/** A big film or series that isn't out yet. It is not in `tmdb_catalog` and a playlist may never have it. */
@Entity(tableName = "upcoming_titles", primaryKeys = ["mediaType", "tmdbId"], indices = [Index(value = ["mediaType", "releaseDate"])])
data class UpcomingTitleEntity(
    val mediaType: String,
    val tmdbId: Int,
    val title: String,
    val normalizedTitle: String,
    val releaseDate: String, // YYYY-MM-DD, its first release anywhere
    val releaseYear: Int,
    val runtime: Int,        // minutes, 0 when unknown
    val genreIdsCsv: String,
    val certification: String,
    val posterUrl: String,
    val backdropUrl: String,
    val overview: String,
    /** Studio, or the network or service a series is made for. */
    val company: String,
    /** Higher is bigger. Only for choosing which to show. */
    val score: Float,
)

/** The next episode of a series that is still going, from TVmaze. */
@Entity(tableName = "next_episodes")
data class NextEpisodeEntity(
    @PrimaryKey val tmdbId: Int, // the series' catalogue id
    val seasonNumber: Int,
    val episodeNumber: Int,
    val airDate: String,         // YYYY-MM-DD where it airs
    @ColumnInfo(defaultValue = "0") val airsAtMs: Long, // 0 when only the day is known
    val title: String,
)
