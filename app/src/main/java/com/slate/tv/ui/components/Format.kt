package com.slate.tv.ui.components

import com.slate.tv.domain.MediaCardModel
import com.slate.tv.domain.MediaType
import java.text.NumberFormat
import java.util.Locale

/** Words and numbers as the Line design shows them. */

private val TrailingDotsRegex = Regex("""(?:\s*(?:\.{2,}|…))+$""")
private val RepeatedEllipsisRegex = Regex("""…(?:\s*…)+""")
private val ProviderNoteRegex = Regex("""\s*¤[^\n]*""")

/** Drops provider notes ("¤ Category: …") and truncated tails ("...", "… …") from a description. */
fun cleanSynopsis(text: String): String =
    text.replace(ProviderNoteRegex, "")
        .trim()
        .replace(RepeatedEllipsisRegex, "…")
        .replace(TrailingDotsRegex, "")
        .trimEnd()

/** 166 -> "2h 46m". */
fun formatRuntime(minutes: Int): String {
    if (minutes <= 0) return ""
    val h = minutes / 60
    val m = minutes % 60
    return when {
        h == 0 -> "${m}m"
        m == 0 -> "${h}h"
        else -> "${h}h ${m}m"
    }
}

fun formatCount(count: Int): String = NumberFormat.getIntegerInstance(Locale.US).format(count)

fun formatRating(rating: Float): String =
    if (rating > 0f) String.format(Locale.US, "★ %.1f", rating) else ""

private val DoubledEpisodeRegex =
    Regex("""^(S\d+\s*E\d+)\s*[·•:\-]\s*\1(?:\s*[·•:\-]\s*|\s+|$)""", RegexOption.IGNORE_CASE)
private val EpisodeCodeRegex = Regex("""^S0*(\d+)\s*E0*(\d+)""", RegexOption.IGNORE_CASE)

/** "S01E05 · S01E05 · Pilot" -> "S1 E5 · Pilot". */
fun cleanEpisodeLabel(raw: String): String {
    var label = raw.trim()
    DoubledEpisodeRegex.find(label)?.let { match ->
        val rest = label.substring(match.range.last + 1).trim()
        label = if (rest.isEmpty()) match.groupValues[1] else "${match.groupValues[1]} · $rest"
    }
    if (label.equals("Series", ignoreCase = true) || label.equals("Movie", ignoreCase = true)) return ""
    return label.replace(EpisodeCodeRegex) { "S${it.groupValues[1]} E${it.groupValues[2]}" }
}

/** Year, length and episode of a card, without the rating (it is drawn in its own colour). */
fun cardMeta(card: MediaCardModel): String = listOfNotNull(
    // A dated card says its date; the year beside it would only repeat it
    card.dateLabel.ifBlank { card.year.takeIf { it > 0 }?.toString() },
    cleanEpisodeLabel(card.episodeLabel).ifBlank {
        if (card.mediaType == MediaType.MOVIE) formatRuntime(card.runtime) else ""
    }.ifBlank { null },
    "New episode".takeIf { card.hasNewEpisode },
).joinToString(" · ")

private val RowTitles = mapOf(
    "Continue Watching Series" to "Continue watching series",
    "Continue Watching Movies" to "Continue watching movies",
    "Popular New Movies" to "Popular new movies",
    "Popular New Series" to "Popular new series",
    "New & Well-Rated Movies" to "New and well-rated movies",
    "New & Well-Rated Series" to "New and well-rated series",
    "New Seasons" to "New seasons",
    "Trending Movies" to "Trending movies",
    "Trending Series" to "Trending series",
    "Popular Movies" to "Popular movies",
    "Popular Series" to "Popular series",
    "Top Rated Movies" to "Top rated movies",
    "Top Rated Series" to "Top rated series",
    "Live Sports On Now" to "Sports on now",
    "Movies Airing Live Right Now" to "Movies on TV now",
    "Live News On Now" to "News on now",
    "Saved Series" to "Saved series",
    "Saved Movies" to "Saved movies",
    "Series History" to "Series history",
    "Movie History" to "Movie history",
    "Favorite Channels" to "Favorite channels",
    "All Series" to "All series",
    "All Movies" to "All movies",
    "Watched Series" to "Watched series",
    "Watched Movies" to "Watched movies",
    "On TV Right Now" to "On TV now",
    "Picks for You" to "Picks for you",
    "Movie Picks for You" to "Movie picks for you",
    "Series Picks for You" to "Series picks for you",
    "Well Rated, Easy to Miss" to "Well rated, easy to miss",
    "Something Different" to "Something different",
)
private const val BECAUSE = "Because You Watched "
private const val BECAUSE_LIKED = "Because You Liked "
private val ProviderRowRegex = Regex("""^New on (.+) · (Series|Movies)$""")

/** Sentence case for the row titles the row engine writes. Unknown titles (folders, genres) pass through. */
fun displayRowTitle(title: String): String =
    RowTitles[title]
        ?: title.takeIf { it.startsWith(BECAUSE) }?.let { "Because you watched " + it.removePrefix(BECAUSE) }
        ?: title.takeIf { it.startsWith(BECAUSE_LIKED) }?.let { "Because you liked " + it.removePrefix(BECAUSE_LIKED) }
        ?: ProviderRowRegex.matchEntire(title)?.let { match ->
        "New ${match.groupValues[2].lowercase(Locale.US)} on ${match.groupValues[1]}"
    } ?: title

private val BareMinutes = Regex("""^(\d+)m$""")
private val PlayLabels = mapOf("Play Movie" to "Play", "Watch Series" to "Play", "Watch Live" to "Watch")

/** "151m" (as the row engine writes it) to "2h 31m". Anything else passes through. */
fun displayLength(label: String): String =
    BareMinutes.matchEntire(label)?.let { formatRuntime(it.groupValues[1].toInt()) } ?: label

fun displayPlayLabel(label: String): String = PlayLabels[label] ?: label.ifBlank { "Watch" }
