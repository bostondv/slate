package com.slate.tv.data.db

import com.slate.tv.data.remote.ExtrasSink
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

data class TitlePersonRow(val personId: Int, val name: String, val photoUrl: String, val role: String, val character: String)

@Dao
interface ExtrasDao : ExtrasSink {
    @Insert(onConflict = OnConflictStrategy.REPLACE) override suspend fun insertPeople(rows: List<PersonEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) override suspend fun insertTitlePeople(rows: List<TitlePersonEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) override suspend fun insertTrailers(rows: List<TitleTrailerEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) override suspend fun insertUpcoming(rows: List<UpcomingTitleEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) override suspend fun insertNextEpisodes(rows: List<NextEpisodeEntity>)

    @Query("SELECT COUNT(*) FROM people") suspend fun countPeople(): Int
    @Query("SELECT COUNT(*) FROM next_episodes") suspend fun countNextEpisodes(): Int

    @Query("DELETE FROM people") override suspend fun clearPeople()
    @Query("DELETE FROM title_people") override suspend fun clearTitlePeople()
    @Query("DELETE FROM title_trailers") override suspend fun clearTrailers()
    @Query("DELETE FROM upcoming_titles") suspend fun clearUpcoming()

    /** What the daily import clears: a saved or reminded title that left the list keeps its last known row. */
    @Query("DELETE FROM upcoming_titles WHERE mediaType || ':tmdb:' || tmdbId NOT IN (SELECT itemKey FROM saved_items UNION SELECT itemKey FROM reminders)")
    override suspend fun clearUnsavedUpcoming()
    @Query("DELETE FROM next_episodes") override suspend fun clearNextEpisodes()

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
