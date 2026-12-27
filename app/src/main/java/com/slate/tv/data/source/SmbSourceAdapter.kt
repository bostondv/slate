package com.slate.tv.data.source

import com.hierynomus.mserref.NtStatus
import com.hierynomus.mssmb2.SMBApiException
import com.slate.tv.data.db.PlaylistConfigEntity
import com.slate.tv.data.db.VodCategoryEntity
import com.slate.tv.data.dvr.SmbPlaybackProxy
import com.slate.tv.data.remote.SmbFiles
import com.slate.tv.data.remote.SmbMediaScanner
import com.slate.tv.data.remote.SmbVideo
import com.slate.tv.data.remote.SmbjShares
import com.slate.tv.data.remote.XtreamEpisodeItem
import com.slate.tv.data.remote.XtreamSeriesInfo
import com.slate.tv.domain.DvrSmbConfig
import com.slate.tv.domain.RawProviderVodEntry
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Movies and series filed on a NAS or computer's shared folder, with no server software. Entry and episode
 * ids are `smb-<path>`, and playback goes through a loopback proxy.
 */
class SmbSourceAdapter(private val files: SmbFiles = SmbjShares()) : MediaSourceAdapter {

    override val protocol = SourceProtocol.SMB

    override val setupFields = listOf(
        SetupField(FIELD_HOST, "Computer or NAS Address", placeholder = "192.168.1.50"),
        SetupField(FIELD_SHARE, "Share Name", placeholder = "Media"),
        SetupField(FIELD_USERNAME, "Username, or leave empty for guest", required = false),
        SetupField(FIELD_PASSWORD, "Password", type = "password", required = false),
        SetupField(FIELD_MOVIES, "Movies Folder", required = false, placeholder = "Movies"),
        SetupField(FIELD_SERIES, "Series Folder", required = false, placeholder = "TV Shows"),
    )

    override val canTestConnection = true

    private val scanner = SmbMediaScanner(files)

    /** Sign-ins of the sources being played, by source id. */
    private val configs = ConcurrentHashMap<String, DvrSmbConfig>()

    private val proxy = SmbPlaybackProxy(
        openStream = { id, path, offset -> configs[id]?.let { files.open(it, path, offset) } },
        fileLength = { id, path -> configs[id]?.let { files.length(it, path) } ?: 0L },
    )

    private class Folders(val config: DvrSmbConfig, val movies: String, val series: String)

    override fun isSameSource(existing: PlaylistConfigEntity, fields: Map<String, String>): Boolean {
        val share = runCatching { JSONObject(existing.extraConfigJson).getString(EXTRA_SHARE) }.getOrNull()
        return cleanHost(fields[FIELD_HOST]).equals(existing.host, ignoreCase = true) &&
            cleanShare(fields[FIELD_SHARE]).equals(share, ignoreCase = true)
    }

    override suspend fun testConnection(fields: Map<String, String>): String {
        check(folders(fields))
        return "Connected. The share and folders can be read."
    }

    override suspend fun connect(fields: Map<String, String>): PlaylistConfigEntity {
        val folders = folders(fields)
        check(folders)
        return PlaylistConfigEntity(
            name = SourceProtocol.label(protocol),
            protocol = protocol,
            host = folders.config.host,
            username = fields[FIELD_USERNAME].orEmpty().trim(),
            password = folders.config.password,
            extraConfigJson = JSONObject()
                .put(EXTRA_SHARE, folders.config.share)
                .put(EXTRA_MOVIES, folders.movies)
                .put(EXTRA_SERIES, folders.series)
                .toString(),
        )
    }

    override suspend fun syncCatalog(source: PlaylistConfigEntity): SourceCatalog {
        val folders = folders(source)
        val library = readingShare { scanner.scan(folders.config, folders.movies, folders.series) }
        val movies = library.movies.map { movie ->
            entry(
                source,
                id = ID_PREFIX + movie.video.path,
                mediaType = "MOVIE",
                title = movie.title,
                ref = FILE_REF + movie.video.path,
                poster = movie.poster,
                fanart = movie.fanart,
                modifiedMs = movie.video.modifiedMs,
                extension = movie.video.extension(),
            )
        }
        val series = library.series.map { show ->
            entry(
                source,
                id = SERIES_ID_PREFIX + show.key,
                mediaType = "SERIES",
                title = show.title,
                ref = SERIES_REF + show.key,
                poster = show.poster,
                fanart = show.fanart,
                modifiedMs = show.episodes.maxOf { it.video.modifiedMs },
                extension = "",
            )
        }
        return SourceCatalog(
            movieCategories = category(source, "MOVIE", MOVIE_CATEGORY_ID, MOVIE_CATEGORY_NAME, movies),
            movies = movies,
            seriesCategories = category(source, "SERIES", SERIES_CATEGORY_ID, SERIES_CATEGORY_NAME, series),
            series = series,
        )
    }

    override suspend fun seriesInfo(source: PlaylistConfigEntity, streamId: String): XtreamSeriesInfo? {
        if (!streamId.startsWith(SERIES_ID_PREFIX)) return null
        val key = streamId.removePrefix(SERIES_ID_PREFIX)
        val folders = folders(source)
        // With a Series folder set, the films don't need reading again
        val movies = if (folders.series.isBlank()) folders.movies else ""
        val show = readingShare { scanner.scan(folders.config, movies, folders.series) }
            .series.firstOrNull { it.key == key } ?: return null
        val episodes = show.episodes.map { episode ->
            XtreamEpisodeItem(
                episodeId = ID_PREFIX + episode.video.path,
                seasonNumber = episode.season,
                episodeNumber = episode.number,
                title = episode.title.ifBlank { "Episode ${episode.number}" },
                overview = "",
                durationLabel = "",
                stillUrl = "",
                containerExtension = episode.video.extension(),
                streamUrl = MediaSourceUri(source.id, FILE_REF + episode.video.path).toString(),
            )
        }
        return XtreamSeriesInfo(
            tmdbId = null,
            overview = "",
            castCsv = "",
            backdropUrl = "",
            seasons = episodes.groupBy { it.seasonNumber },
        )
    }

    override suspend fun resolvePlayback(source: PlaylistConfigEntity, ref: String): String {
        val path = filePath(ref) ?: throw IOException("Nothing to play for this shared folder title")
        return proxyUrl(source, path)
    }

    override suspend fun subtitles(source: PlaylistConfigEntity, ref: String): List<SourceSubtitle> {
        val path = filePath(ref) ?: return emptyList()
        val folder = path.substringBeforeLast('/', "")
        val base = path.substringAfterLast('/').substringBeforeLast('.')
        val entries = readingShare { files.browse(folders(source).config) { it.list(folder) } }
        return entries.filterNot { it.isDirectory }.mapNotNull { file ->
            val mimeType = SUBTITLE_TYPES[file.name.substringAfterLast('.').lowercase()] ?: return@mapNotNull null
            val stem = file.name.substringBeforeLast('.')
            val suffix = when {
                stem.equals(base, ignoreCase = true) -> ""
                stem.startsWith("$base.", ignoreCase = true) -> stem.substring(base.length + 1)
                else -> return@mapNotNull null
            }
            val language = suffix.split('.')
                .firstOrNull { it.length in 2..3 && it.all(Char::isLetter) }.orEmpty().lowercase()
            SourceSubtitle(
                url = proxyUrl(source, file.path),
                mimeType = mimeType,
                language = language,
                label = suffix.ifEmpty { "Subtitles" },
            )
        }
    }

    override suspend fun openImage(source: PlaylistConfigEntity, ref: String): InputStream? {
        val path = filePath(ref) ?: return null
        return readingShare {
            val config = folders(source).config
            val length = files.length(config, path)
            if (length > MAX_IMAGE_BYTES) return@readingShare null
            // Only as many bytes as the file has: not every server answers a read past the end properly
            val bytes = ByteArray(length.toInt())
            DataInputStream(files.open(config, path, 0L)).use { it.readFully(bytes) }
            ByteArrayInputStream(bytes)
        }
    }

    private fun proxyUrl(source: PlaylistConfigEntity, path: String): String {
        val id = source.id.toString()
        configs[id] = folders(source).config
        return proxy.prepareUrl(id, path)
    }

    private suspend fun check(folders: Folders) {
        require(folders.config.isConfigured) { "Enter the address and share name" }
        readingShare {
            files.browse(folders.config) { directory ->
                val wanted = listOf(folders.movies, folders.series).filter { it.isNotBlank() }.ifEmpty { listOf("") }
                wanted.forEach { directory.list(it) }
            }
        }
    }

    /** Runs [block] off the main thread and says in plain words why the share couldn't be read. */
    private suspend fun <T> readingShare(block: () -> T): T = withContext(Dispatchers.IO) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: SMBApiException) {
            throw IOException(
                when (e.status) {
                    NtStatus.STATUS_LOGON_FAILURE -> "The username or password was not accepted"
                    NtStatus.STATUS_ACCESS_DENIED -> "This sign-in isn't allowed to read the share"
                    NtStatus.STATUS_BAD_NETWORK_NAME -> "There is no share with that name"
                    NtStatus.STATUS_OBJECT_NAME_NOT_FOUND,
                    NtStatus.STATUS_OBJECT_PATH_NOT_FOUND,
                    -> "The share or a folder on it wasn't found"
                    else -> "The share couldn't be read (${e.status.name})"
                },
                e,
            )
        } catch (e: Exception) {
            throw IOException("Couldn't reach the shared folder. Check the address and that it is turned on.", e)
        }
    }

    private fun folders(fields: Map<String, String>): Folders {
        val user = fields[FIELD_USERNAME].orEmpty().trim()
        return Folders(
            config(
                host = cleanHost(fields[FIELD_HOST]),
                share = cleanShare(fields[FIELD_SHARE]),
                user = user,
                password = if (user.isEmpty()) "" else fields[FIELD_PASSWORD].orEmpty(),
            ),
            movies = cleanFolder(fields[FIELD_MOVIES]),
            series = cleanFolder(fields[FIELD_SERIES]),
        )
    }

    private fun folders(source: PlaylistConfigEntity): Folders {
        val extra = runCatching { JSONObject(source.extraConfigJson) }.getOrNull()
        val share = extra?.optString(EXTRA_SHARE).orEmpty()
        if (share.isEmpty()) throw IOException("The shared folder source is not set up")
        return Folders(
            config(source.host, share, source.username, source.password),
            movies = extra?.optString(EXTRA_MOVIES).orEmpty(),
            series = extra?.optString(EXTRA_SERIES).orEmpty(),
        )
    }

    /** [user] may carry a domain, as `WORKGROUP\name`. */
    private fun config(host: String, share: String, user: String, password: String) = DvrSmbConfig(
        host = host,
        share = share,
        folder = "",
        username = user.substringAfter('\\'),
        password = password,
        domain = user.substringBefore('\\', ""),
    )

    private fun cleanHost(host: String?): String =
        host.orEmpty().trim().removePrefix("smb://").trim('/', '\\')

    private fun cleanShare(share: String?): String = share.orEmpty().trim().trim('/', '\\')

    private fun cleanFolder(folder: String?): String =
        folder.orEmpty().trim().replace('\\', '/').trim('/')

    private fun filePath(ref: String): String? =
        ref.takeIf { it.startsWith(FILE_REF) }?.removePrefix(FILE_REF)?.takeIf { ".." !in it.split('/') }

    private fun entry(
        source: PlaylistConfigEntity,
        id: String,
        mediaType: String,
        title: String,
        ref: String,
        poster: String,
        fanart: String,
        modifiedMs: Long,
        extension: String,
    ): RawProviderVodEntry {
        val movie = mediaType == "MOVIE"
        return RawProviderVodEntry(
            streamId = id,
            mediaType = mediaType,
            rawTitle = title,
            containerExtension = extension,
            streamUrl = MediaSourceUri(source.id, ref).toString(),
            streamIcon = image(source, poster),
            backdropUrl = image(source, fanart),
            categoryId = if (movie) MOVIE_CATEGORY_ID else SERIES_CATEGORY_ID,
            categoryName = if (movie) MOVIE_CATEGORY_NAME else SERIES_CATEGORY_NAME,
            addedEpochSec = modifiedMs / 1000,
        )
    }

    private fun image(source: PlaylistConfigEntity, path: String): String =
        if (path.isEmpty()) "" else MediaSourceUri(source.id, FILE_REF + path).toString()

    private fun category(
        source: PlaylistConfigEntity,
        mediaType: String,
        id: String,
        name: String,
        entries: List<RawProviderVodEntry>,
    ): List<VodCategoryEntity> =
        if (entries.isEmpty()) emptyList() else listOf(VodCategoryEntity(source.id, mediaType, id, name, 0))

    private fun SmbVideo.extension(): String = path.substringAfterLast('.', "").lowercase()

    companion object {
        const val FIELD_HOST = "host"
        const val FIELD_SHARE = "share"
        const val FIELD_USERNAME = "username"
        const val FIELD_PASSWORD = "password"
        const val FIELD_MOVIES = "movies"
        const val FIELD_SERIES = "series"
        private const val EXTRA_SHARE = "share"
        private const val EXTRA_MOVIES = "moviesFolder"
        private const val EXTRA_SERIES = "seriesFolder"
        private const val ID_PREFIX = "smb-"
        private const val SERIES_ID_PREFIX = "smb-series-"
        private const val FILE_REF = "file/"
        private const val MAX_IMAGE_BYTES = 16L * 1024 * 1024
        private const val SERIES_REF = "series/"
        private const val MOVIE_CATEGORY_ID = "smb-movies"
        private const val MOVIE_CATEGORY_NAME = "Shared Movies"
        private const val SERIES_CATEGORY_ID = "smb-series"
        private const val SERIES_CATEGORY_NAME = "Shared Series"
        private val SUBTITLE_TYPES =
            mapOf("srt" to "application/x-subrip", "vtt" to "text/vtt", "ass" to "text/x-ssa")
    }
}
