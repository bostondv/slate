package com.slate.tv.data.remote

import com.slate.tv.core.JsonReader
import com.slate.tv.data.db.NextEpisodeEntity
import com.slate.tv.data.db.PersonEntity
import com.slate.tv.data.db.TitlePersonEntity
import com.slate.tv.data.db.TitleTrailerEntity
import com.slate.tv.data.db.UpcomingTitleEntity
import kotlinx.io.Source

/** The extras tables, as far as an import writes them. */
interface ExtrasSink {
    suspend fun clearPeople()
    suspend fun clearTitlePeople()
    suspend fun clearTrailers()
    suspend fun clearUnsavedUpcoming()
    suspend fun clearNextEpisodes()
    suspend fun insertPeople(rows: List<PersonEntity>)
    suspend fun insertTitlePeople(rows: List<TitlePersonEntity>)
    suspend fun insertTrailers(rows: List<TitleTrailerEntity>)
    suspend fun insertUpcoming(rows: List<UpcomingTitleEntity>)
    suspend fun insertNextEpisodes(rows: List<NextEpisodeEntity>)
}

/**
 * Reads `extras.json.gz` (snapshot-builder/tvdb_extras.py) and `episodes.json.gz` (build_episodes.py), unzipped,
 * into the extras tables. Each import replaces what was there; call it inside a transaction, so that a file that
 * is cut off or isn't one throws and leaves the old rows.
 */
object TitleExtrasParser {
    private const val BATCH = 1_000
    private const val PHOTO_ORIGIN = "https://artworks.thetvdb.com"

    suspend fun importExtras(dao: ExtrasSink, source: Source) {
        dao.clearPeople()
        dao.clearTitlePeople()
        dao.clearTrailers()
        dao.clearUnsavedUpcoming()

        val people = Batch<PersonEntity> { dao.insertPeople(it) }
        val credits = Batch<TitlePersonEntity> { dao.insertTitlePeople(it) }
        val trailers = Batch<TitleTrailerEntity> { dao.insertTrailers(it) }
        val upcoming = Batch<UpcomingTitleEntity> { dao.insertUpcoming(it) }
        JsonReader(source).use { json ->
            json.beginObject()
            while (json.hasNext()) {
                when (json.nextName()) {
                    "people" -> json.array {
                        json.beginArray()
                        val id = json.nextInt()
                        val name = json.nextString()
                        val photo = json.nextString()
                        json.endArray()
                        people.add(PersonEntity(id, name, if (photo.startsWith("/")) PHOTO_ORIGIN + photo else photo))
                    }
                    "titles" -> json.array { readTitle(json, credits, trailers) }
                    "soon" -> json.array { upcoming.add(readTitle(json, credits, trailers)) }
                    else -> json.skipValue()
                }
            }
            json.endObject()
        }
        people.flush()
        credits.flush()
        trailers.flush()
        upcoming.flush()
        require(people.count > 0 && credits.count > 0) { "Not an extras file" }
    }

    suspend fun importEpisodes(dao: ExtrasSink, source: Source) {
        dao.clearNextEpisodes()
        val episodes = Batch<NextEpisodeEntity> { dao.insertNextEpisodes(it) }
        JsonReader(source).use { json ->
            json.beginObject()
            while (json.hasNext()) {
                if (json.nextName() != "shows") {
                    json.skipValue()
                    continue
                }
                json.array {
                    json.beginArray()
                    val id = json.nextInt()
                    val season = json.nextInt()
                    val number = json.nextInt()
                    val airDate = json.nextString()
                    val airsAtSeconds = json.nextLong()
                    val title = json.nextString()
                    json.endArray()
                    episodes.add(NextEpisodeEntity(id, season, number, airDate, airsAtSeconds * 1000, title))
                }
            }
            json.endObject()
        }
        episodes.flush()
        require(episodes.count > 0) { "Not an episodes file" }
    }

    /**
     * One entry of "titles" or "soon": writes its people and trailer, and returns the rest as a coming title
     * (only "soon" entries have it). `id` and `t` come first in the file.
     */
    private suspend fun readTitle(
        json: JsonReader,
        credits: Batch<TitlePersonEntity>,
        trailers: Batch<TitleTrailerEntity>,
    ): UpcomingTitleEntity {
        var id = 0
        var type = ""
        var title = ""
        var normalized = ""
        var date = ""
        var year = 0
        var runtime = 0
        val genres = ArrayList<Int>()
        var certification = ""
        var poster = ""
        var backdrop = ""
        var overview = ""
        var company = ""
        var score = 0f
        suspend fun credit(role: String, position: Int, person: Int, character: String) {
            require(id > 0 && type.isNotEmpty()) { "A title without an id" }
            credits.add(TitlePersonEntity(type, id, role, position, person, character))
        }
        json.beginObject()
        while (json.hasNext()) {
            when (json.nextName()) {
                "id" -> id = json.nextInt()
                "t" -> type = if (json.nextString() == "S") "SERIES" else "MOVIE"
                "ti" -> title = json.nextString()
                "nt" -> normalized = json.nextString()
                "rd" -> date = json.nextString()
                "y" -> year = json.nextInt()
                "rt" -> runtime = json.nextInt()
                "g" -> json.array { genres.add(json.nextInt()) }
                "c" -> certification = json.nextString()
                "pp" -> poster = json.nextString()
                "bp" -> backdrop = json.nextString()
                "ov" -> overview = json.nextString()
                "co" -> company = json.nextString()
                "score" -> score = json.nextDouble().toFloat()
                "tr" -> trailers.add(TitleTrailerEntity(type, id, json.nextString()))
                "ca" -> {
                    var position = 0
                    json.array {
                        json.beginArray()
                        val person = json.nextInt()
                        val character = json.nextString()
                        json.endArray()
                        credit(TitlePersonEntity.CAST, position++, person, character)
                    }
                }
                "di" -> {
                    var position = 0
                    json.array { credit(TitlePersonEntity.DIRECTOR, position++, json.nextInt(), "") }
                }
                "cr" -> {
                    var position = 0
                    json.array { credit(TitlePersonEntity.CREATOR, position++, json.nextInt(), "") }
                }
                else -> json.skipValue()
            }
        }
        json.endObject()
        return UpcomingTitleEntity(
            type, id, title, normalized, date, year, runtime, genres.joinToString(","), certification,
            poster, backdrop, overview, company, score,
        )
    }

    private inline fun JsonReader.array(item: () -> Unit) {
        beginArray()
        while (hasNext()) item()
        endArray()
    }

    private class Batch<T>(private val insert: suspend (List<T>) -> Unit) {
        private val rows = ArrayList<T>(BATCH)
        var count = 0
            private set

        suspend fun add(row: T) {
            rows.add(row)
            count++
            if (rows.size >= BATCH) flush()
        }

        suspend fun flush() {
            if (rows.isNotEmpty()) insert(rows)
            rows.clear()
        }
    }
}
