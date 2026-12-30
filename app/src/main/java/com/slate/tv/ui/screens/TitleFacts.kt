package com.slate.tv.ui.screens

import com.slate.tv.domain.EpisodeModel
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.SourceOption
import com.slate.tv.domain.TitleDetailModel
import com.slate.tv.ui.components.formatRuntime
import java.util.Locale

/* What a title's page says, shared by the TV page and the touch one. */

/** The season a series opens on: the one holding what Play would start. */
internal fun startSeason(model: TitleDetailModel): Int =
    model.seasons.entries
        .firstOrNull { (_, episodes) -> episodes.any { it.episodeId == model.resumeEpisodeId } }
        ?.key
        ?: model.seasons.keys.minOrNull() ?: 1

/** A provider that doesn't answer must not take the episodes off the page. */
internal fun TitleDetailModel.keepingSeasons(before: TitleDetailModel?): TitleDetailModel =
    if (seasons.isEmpty()) copy(seasons = before?.seasons.orEmpty()) else this

internal fun isResuming(model: TitleDetailModel, episode: EpisodeModel?): Boolean =
    episode != null || model.resumePositionMs > 0L

/** Minutes left in what Play would resume and how far it is, or zeroes when it can't be told. */
internal fun minutesLeft(model: TitleDetailModel, episode: EpisodeModel?): Pair<Int, Float> {
    val watchedMin = model.resumePositionMs / 60_000f
    if (watchedMin <= 0f) return 0 to 0f
    val fraction = episode?.progressFraction?.takeIf { it > 0f }
        ?: model.card.runtime.takeIf { episode == null && it > 0 }?.let { watchedMin / it }
        ?: return 0 to 0f
    val left = (watchedMin / fraction.coerceAtMost(1f) - watchedMin).toInt()
    return left.coerceAtLeast(0) to fraction.coerceIn(0f, 1f)
}

/** "Play", or "Resume S2 E4 · 23m left". */
internal fun playLabel(model: TitleDetailModel, episode: EpisodeModel?): String {
    if (!isResuming(model, episode)) return "Play"
    return listOfNotNull(
        "Resume" + episode?.let { " S${it.seasonNumber} E${it.episodeNumber}" }.orEmpty(),
        formatRuntime(minutesLeft(model, episode).first).takeIf { it.isNotBlank() }?.let { "$it left" },
    ).joinToString(" · ")
}

/** Year, length or seasons, certification, genres and company on one line. The rating goes beside it. */
internal fun titleFacts(model: TitleDetailModel): String = listOf(
    model.card.year.takeIf { it > 0 }?.toString().orEmpty(),
    if (model.card.mediaType == MediaType.SERIES && model.seasons.isNotEmpty()) {
        "${model.seasons.size} ${if (model.seasons.size == 1) "season" else "seasons"}"
    } else {
        formatRuntime(model.card.runtime)
    },
    model.certification,
    model.genres.take(3).joinToString(", "),
    model.company,
).filter { it.isNotBlank() }.joinToString(" · ")

internal fun sourceName(source: SourceOption, index: Int): String =
    source.rawTitle.ifBlank { source.label.ifBlank { "Source ${index + 1}" } }

internal fun sourceDetail(source: SourceOption): String = listOf(
    source.qualityLabel,
    source.languageTag.uppercase(Locale.US),
    if (source.isCam) "Camera recording" else "",
    if (source.isPrimary) "Recommended" else "",
).filter { it.isNotBlank() }.joinToString(" · ")
