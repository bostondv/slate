package com.slate.tv.data.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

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

data class TitlePersonRow(val personId: Int, val name: String, val photoUrl: String, val role: String, val character: String)

@Dao
interface ExtrasDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertPeople(rows: List<PersonEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertTitlePeople(rows: List<TitlePersonEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertTrailers(rows: List<TitleTrailerEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertUpcoming(rows: List<UpcomingTitleEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertNextEpisodes(rows: List<NextEpisodeEntity>)

    @Query("SELECT COUNT(*) FROM people") suspend fun countPeople(): Int
    @Query("SELECT COUNT(*) FROM next_episodes") suspend fun countNextEpisodes(): Int

    @Query("DELETE FROM people") suspend fun clearPeople()
    @Query("DELETE FROM title_people") suspend fun clearTitlePeople()
    @Query("DELETE FROM title_trailers") suspend fun clearTrailers()
    @Query("DELETE FROM upcoming_titles") suspend fun clearUpcoming()

    /** What the daily import clears: a saved title that left the list keeps its last known row. */
    @Query("DELETE FROM upcoming_titles WHERE mediaType || ':tmdb:' || tmdbId NOT IN (SELECT itemKey FROM saved_items)")
    suspend fun clearUnsavedUpcoming()
    @Query("DELETE FROM next_episodes") suspend fun clearNextEpisodes()

    @Query(
        """
        SELECT p.personId, p.name, p.photoUrl, t.role, t.character FROM title_people t
        INNER JOIN people p ON p.personId = t.personId
        WHERE t.mediaType = :mediaType AND t.tmdbId = :tmdbId
        ORDER BY t.position
        """,
    )
    suspend fun getPeople(mediaType: String, tmdbId: Int): List<TitlePersonRow>

    @Query("SELECT * FROM people WHERE personId = :personId")
    suspend fun getPerson(personId: Int): PersonEntity?

    @Query("SELECT * FROM title_people WHERE personId = :personId")
    suspend fun getTitlesOf(personId: Int): List<TitlePersonEntity>

    @Query("SELECT youtubeId FROM title_trailers WHERE mediaType = :mediaType AND tmdbId = :tmdbId")
    suspend fun getTrailer(mediaType: String, tmdbId: Int): String?

    @Query("SELECT * FROM upcoming_titles WHERE mediaType = :mediaType AND releaseDate >= :fromDate ORDER BY releaseDate, score DESC")
    suspend fun getUpcoming(mediaType: String, fromDate: String): List<UpcomingTitleEntity>

    @Query("SELECT * FROM upcoming_titles WHERE mediaType = :mediaType AND tmdbId = :tmdbId")
    suspend fun getUpcomingTitle(mediaType: String, tmdbId: Int): UpcomingTitleEntity?

    @Query("SELECT * FROM next_episodes WHERE airDate >= :fromDate")
    suspend fun getNextEpisodes(fromDate: String): List<NextEpisodeEntity>

    @Query("SELECT * FROM next_episodes WHERE tmdbId = :tmdbId")
    suspend fun getNextEpisode(tmdbId: Int): NextEpisodeEntity?
}
