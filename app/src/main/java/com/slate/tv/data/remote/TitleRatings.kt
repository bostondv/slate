package com.slate.tv.data.remote

import android.util.JsonReader
import com.slate.tv.data.db.TmdbCatalogEntity
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets

/**
 * Ratings out of ten for a catalogue that has none, by IMDb id, written by `snapshot-builder/build_ratings.py`.
 * They ship and download as their own file, because TVmaze's licence covers the whole file its data is in.
 */
class TitleRatings private constructor(
    private val films: Map<String, Float>,
    private val series: Map<String, Float>,
) {
    fun addTo(rows: List<TmdbCatalogEntity>): List<TmdbCatalogEntity> {
        if (films.isEmpty() && series.isEmpty()) return rows
        return rows.map { row ->
            val rating = (if (row.mediaType == "SERIES") series else films)[row.imdbId] ?: return@map row
            row.copy(voteAverage = rating)
        }
    }

    companion object {
        val NONE = TitleRatings(emptyMap(), emptyMap())

        /** Reads unzipped JSON. Throws when it isn't a ratings file, so the caller can use its other copy. */
        fun parse(stream: InputStream): TitleRatings {
            var films = emptyMap<String, Float>()
            var series = emptyMap<String, Float>()
            JsonReader(InputStreamReader(stream, StandardCharsets.UTF_8).buffered()).use { reader ->
                reader.beginObject()
                while (reader.hasNext()) {
                    when (reader.nextName()) {
                        "films" -> films = readRatings(reader)
                        "series" -> series = readRatings(reader)
                        else -> reader.skipValue()
                    }
                }
                reader.endObject()
            }
            require(films.isNotEmpty() && series.isNotEmpty()) { "Not a ratings file" }
            return TitleRatings(films, series)
        }

        private fun readRatings(reader: JsonReader): Map<String, Float> {
            val ratings = HashMap<String, Float>()
            reader.beginObject()
            while (reader.hasNext()) ratings[reader.nextName()] = reader.nextDouble().toFloat()
            reader.endObject()
            return ratings
        }
    }
}
