package com.slate.tv.data.remote

import com.slate.tv.domain.DvrSmbConfig
import com.slate.tv.domain.TitleNormalizer
import java.io.IOException

data class SmbSubtitleFile(val path: String, val language: String)

data class SmbVideo(
    val path: String,
    val size: Long,
    val modifiedMs: Long,
    val subtitles: List<SmbSubtitleFile> = emptyList(),
)

/** A film file. [title] reads `Name (Year) 1080p`, the year and quality when the file says. */
data class SmbMovie(val title: String, val video: SmbVideo, val poster: String = "", val fanart: String = "")

data class SmbEpisode(val season: Int, val number: Int, val title: String, val video: SmbVideo)

/** A show's episodes, one file each, in order. [key] stays the same while the show's name does. */
data class SmbSeries(
    val key: String,
    val title: String,
    val episodes: List<SmbEpisode>,
    val poster: String = "",
    val fanart: String = "",
)

data class SmbLibrary(val movies: List<SmbMovie>, val series: List<SmbSeries>)

/** Walks the Movies and Series folders of a share. With neither set, the whole share is sorted by file name. */
class SmbMediaScanner(private val files: SmbFiles = SmbjShares()) {

    /** Throws when a folder can't be read, rather than return part of the library. */
    fun scan(config: DvrSmbConfig, moviesFolder: String, seriesFolder: String): SmbLibrary {
        val movieRoot = cleanPath(moviesFolder)
        val seriesRoot = cleanPath(seriesFolder)
        val movies = ArrayList<SmbMovie>()
        val episodes = ArrayList<FoundEpisode>()
        files.browse(config) { directory ->
            if (moviesFolder.isBlank() && seriesFolder.isBlank()) {
                walk(directory, "", 0) { found -> found.sort("", movies, episodes, takeMovies = true, takeEpisodes = true) }
            } else {
                if (moviesFolder.isNotBlank()) {
                    walk(directory, movieRoot, 0) { it.sort(movieRoot, movies, null, takeMovies = true, takeEpisodes = false) }
                }
                if (seriesFolder.isNotBlank()) {
                    walk(directory, seriesRoot, 0) {
                        it.sort(seriesRoot, movies, episodes, takeMovies = false, takeEpisodes = true)
                    }
                }
            }
        }
        val series = episodes.groupBy { it.showKey }.map { (key, found) ->
            SmbSeries(
                key = key,
                title = found.first().showTitle,
                episodes = found.map { it.episode }
                    // Two copies of an episode: the larger one is the better
                    .sortedByDescending { it.video.size }
                    .distinctBy { it.season to it.number }
                    .sortedWith(compareBy({ it.season }, { it.number })),
                poster = found.firstNotNullOfOrNull { it.poster.ifEmpty { null } }.orEmpty(),
                fanart = found.firstNotNullOfOrNull { it.fanart.ifEmpty { null } }.orEmpty(),
            )
        }
        return SmbLibrary(movies, series)
    }

    private class FoundFolder(val path: String, val videos: List<SmbEntry>, val others: List<SmbEntry>, val directory: SmbDirectory)

    private class FoundEpisode(
        val showKey: String,
        val showTitle: String,
        val episode: SmbEpisode,
        val poster: String,
        val fanart: String,
    )

    private fun walk(directory: SmbDirectory, path: String, depth: Int, visit: (FoundFolder) -> Unit) {
        val (folders, plain) = directory.list(path).partition { it.isDirectory }
        val visible = plain.filterNot { it.name.startsWith(".") }
        val videos = visible.filter { it.name.extension() in VIDEO_EXTENSIONS && !isExtra(it.name) }
        if (videos.isNotEmpty()) visit(FoundFolder(path, videos.sortedBy { it.path }, visible, directory))
        if (depth >= MAX_DEPTH) return
        folders.filterNot { skipFolder(it.name) }.sortedBy { it.path }.forEach { walk(directory, it.path, depth + 1, visit) }
    }

    private fun FoundFolder.sort(
        root: String,
        movies: MutableList<SmbMovie>,
        episodes: MutableList<FoundEpisode>?,
        takeMovies: Boolean,
        takeEpisodes: Boolean,
    ) {
        val below = path.removePrefix(root).split('/').filter { it.isNotEmpty() }
        for (file in videos) {
            val base = file.name.substringBeforeLast('.')
            val video = SmbVideo(file.path, file.size, file.modifiedMs, subtitlesFor(base))
            val numbered = parseEpisode(base)
            if (numbered == null) {
                if (takeMovies) {
                    // A poster beside several films belongs to none of them in particular
                    val alone = videos.size == 1
                    movies.add(
                        SmbMovie(
                            title = movieTitle(base, below.lastOrNull().takeIf { alone }),
                            video = video,
                            poster = if (alone) artwork(others, POSTER_NAMES) else "",
                            fanart = if (alone) artwork(others, FANART_NAMES) else "",
                        ),
                    )
                }
                continue
            }
            if (!takeEpisodes || episodes == null) continue
            val inSeason = below.isNotEmpty() && SEASON_FOLDER.matches(below.last())
            // The folder that holds the seasons names the show; loose files name it themselves
            val showDepth = when {
                inSeason -> below.size - 1
                below.isEmpty() -> 0
                root.isNotEmpty() -> 1
                // Across a whole share a folder may hold anything, so a file that names another show wins
                numbered.showName.isNotEmpty() && !sameShow(numbered.showName, below.last()) -> 0
                else -> below.size
            }
            val folderName = below.getOrNull(showDepth - 1)
            val named = folderName ?: numbered.showName.ifEmpty { root.substringAfterLast('/') }
            val parsed = TitleNormalizer.parse(spaced(named))
            if (parsed.normalizedTitle.isEmpty()) continue
            val showFolder = if (folderName == null) null else {
                (root.split('/').filter { it.isNotEmpty() } + below.take(showDepth)).joinToString("/")
            }
            val art = showFolder?.let { folder ->
                if (folder == path) others else directory.list(folder).filterNot { it.isDirectory }
            }.orEmpty()
            val title = parsed.cleanTitle + parsed.year?.let { " ($it)" }.orEmpty()
            episodes.add(
                FoundEpisode(
                    showKey = parsed.normalizedTitle + parsed.year?.let { " $it" }.orEmpty(),
                    showTitle = title,
                    episode = SmbEpisode(numbered.season, numbered.number, numbered.title, video),
                    poster = artwork(art, POSTER_NAMES),
                    fanart = artwork(art, FANART_NAMES),
                ),
            )
        }
    }

    private fun sameShow(first: String, second: String): Boolean =
        TitleNormalizer.parse(spaced(first)).normalizedTitle == TitleNormalizer.parse(spaced(second)).normalizedTitle

    private fun FoundFolder.subtitlesFor(base: String): List<SmbSubtitleFile> = others.mapNotNull { file ->
        if (file.name.extension() !in SUBTITLE_EXTENSIONS) return@mapNotNull null
        val stem = file.name.substringBeforeLast('.')
        val suffix = when {
            stem.equals(base, ignoreCase = true) -> ""
            stem.startsWith("$base.", ignoreCase = true) -> stem.substring(base.length + 1)
            else -> return@mapNotNull null
        }
        val language = suffix.split('.').firstOrNull { it.length in 2..3 && it.all(Char::isLetter) }.orEmpty()
        SmbSubtitleFile(file.path, language.lowercase())
    }

    private fun artwork(entries: List<SmbEntry>, names: List<String>): String =
        names.firstNotNullOfOrNull { name -> entries.firstOrNull { it.name.equals(name, ignoreCase = true) } }
            ?.path.orEmpty()

    private fun cleanPath(folder: String): String {
        val parts = folder.trim().split('/', '\\').filter { it.isNotEmpty() && it != "." }
        if (".." in parts) throw IOException("A folder path can't contain ..")
        return parts.joinToString("/")
    }

    private fun skipFolder(name: String): Boolean =
        name.startsWith(".") || name.startsWith("@") || name.startsWith("$") || name.startsWith("#") ||
            name.lowercase() in SKIPPED_FOLDERS

    private fun isExtra(name: String): Boolean {
        val base = name.substringBeforeLast('.').lowercase()
        return base == "sample" || base.endsWith("-sample") || base.endsWith("-trailer")
    }

    private fun String.extension(): String = substringAfterLast('.', "").lowercase()

    data class EpisodeName(val showName: String, val season: Int, val number: Int, val title: String)

    companion object {
        val VIDEO_EXTENSIONS = setOf("mkv", "mp4", "m4v", "ts", "avi", "mov")
        private val SUBTITLE_EXTENSIONS = setOf("srt", "vtt", "ass")
        private val POSTER_NAMES = listOf("poster.jpg", "folder.jpg")
        private val FANART_NAMES = listOf("fanart.jpg", "backdrop.jpg")
        private val SKIPPED_FOLDERS = setOf(
            "system volume information", "sample", "samples", "extras", "featurettes", "trailers",
            "behind the scenes", "deleted scenes", "slate recordings", "slate downloads",
        )
        private const val MAX_DEPTH = 8

        private val EPISODE = Regex("""(?i)(?<![a-z0-9])s(\d{1,2})[ ._-]?e(\d{1,4})(?:-?e\d{1,4})*(?![a-z0-9])""")
        private val EPISODE_X = Regex("""(?i)(?<![a-z0-9])(\d{1,2})x(\d{2,3})(?![a-z0-9])""")
        private val SEASON_FOLDER = Regex("""(?i)^(season[ ._-]*\d{1,4}|s\d{1,2}|specials)$""")
        private val BRACKETED_YEAR = Regex("""[\[(](19[2-9]\d|20[0-3]\d)[\])]""")
        private val BARE_YEAR = Regex("""(?<=\s)(19[2-9]\d|20[0-3]\d)(?=\s|$)""")

        /** Release names use dots or underscores for spaces. */
        private fun spaced(name: String): String =
            if (' ' in name.trim()) name else name.replace('.', ' ').replace('_', ' ')

        /** `Show Name S01E02 - Title` or `Show.Name.1x02`; null for anything else. */
        fun parseEpisode(baseName: String): EpisodeName? {
            val match = EPISODE.find(baseName) ?: EPISODE_X.find(baseName) ?: return null
            val before = baseName.substring(0, match.range.first)
            val after = baseName.substring(match.range.last + 1)
            return EpisodeName(
                showName = spaced(before).trim(' ', '-', '.', '_'),
                season = match.groupValues[1].toInt(),
                number = match.groupValues[2].toInt(),
                title = TitleNormalizer.parse(spaced(after).trim(' ', '-', '.', '_'))
                    .takeIf { after.isNotBlank() }?.cleanTitle.orEmpty(),
            )
        }

        /**
         * `Movie Name (2021)` from a file name such as `Movie.Name.2021.1080p.x264`; [folder], when the film has
         * one to itself, supplies the year a short file name leaves out.
         */
        fun movieTitle(baseName: String, folder: String? = null): String {
            val quality = TitleNormalizer.parse(spaced(baseName)).qualityLabel.takeUnless { it == "HD" || it == "CAM" }
            val named = splitYear(baseName).let { own ->
                if (own.second != null || folder == null) own else splitYear(folder).takeIf { it.second != null } ?: own
            }
            return listOfNotNull(named.first, named.second?.let { "($it)" }, quality).joinToString(" ")
        }

        /** Whatever follows the year is about the release, not the film. */
        private fun splitYear(name: String): Pair<String, String?> {
            val text = spaced(name)
            val match = BRACKETED_YEAR.findAll(text).lastOrNull() ?: BARE_YEAR.findAll(text).lastOrNull()
            val title = match?.let { text.substring(0, it.range.first).trim(' ', '-', '(', '[') }
            return if (match != null && !title.isNullOrEmpty()) {
                title to match.groupValues[1]
            } else {
                TitleNormalizer.parse(text).cleanTitle to null
            }
        }
    }
}
