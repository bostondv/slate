package com.slate.tv.data.repo

import com.slate.tv.data.db.SlateDatabase
import com.slate.tv.data.db.VodItemEntity
import com.slate.tv.domain.KidsFilter
import com.slate.tv.domain.MediaCardModel
import com.slate.tv.domain.PersonDetailModel
import com.slate.tv.domain.PersonModel
import com.slate.tv.domain.PersonRole
import com.slate.tv.domain.RowEngine
import com.slate.tv.domain.TitleDetailModel

/** Who is in a title, its trailer, and what else the playlist has of someone. */
internal class TitleExtrasStore(database: SlateDatabase) {
    private val extras = database.extrasDao()
    private val vodDao = database.vodDao()

    suspend fun addTo(model: TitleDetailModel, isKids: Boolean): TitleDetailModel {
        val tmdbId = model.card.tmdbId ?: return model
        val mediaType = model.card.mediaType.name
        val people = extras.getPeople(mediaType, tmdbId).mapNotNull { row ->
            val role = PersonRole.entries.firstOrNull { it.name == row.role } ?: return@mapNotNull null
            PersonModel(row.personId, row.name, row.photoUrl, role, row.character)
        }
        return model.copy(
            people = people.sortedBy { it.role }, // stable: billing order stays within a role
            // Trailers are YouTube's, outside anything a parent chose
            trailerId = if (isKids) "" else extras.getTrailer(mediaType, tmdbId).orEmpty(),
        )
    }

    suspend fun getPerson(personId: Int, isKids: Boolean): PersonDetailModel? {
        val person = extras.getPerson(personId) ?: return null
        val ids = extras.getTitlesOf(personId).groupBy({ it.mediaType }, { it.tmdbId })

        suspend fun cards(mediaType: String): List<MediaCardModel> = ids[mediaType].orEmpty()
            .distinct()
            .chunked(900)
            .flatMap { vodDao.getAllActiveMatchedItemsByTmdbIds(mediaType, it) }
            .filter { !it.allSourcesAreCam && (!isKids || KidsFilter.isSafeForKids(it)) }
            .distinctBy { it.tmdbId }
            .sortedWith(
                compareByDescending<VodItemEntity> { it.releaseYear }
                    .thenByDescending { it.releaseDate }
                    .thenByDescending { it.popularity },
            )
            .map { RowEngine.toMediaCard(it) }

        val films = cards("MOVIE")
        val series = cards("SERIES")
        if (isKids && films.isEmpty() && series.isEmpty()) return null
        return PersonDetailModel(person.personId, person.name, person.photoUrl, films, series)
    }
}
