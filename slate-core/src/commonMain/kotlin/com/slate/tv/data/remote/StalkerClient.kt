package com.slate.tv.data.remote

import com.slate.tv.core.HttpUrl
import com.slate.tv.core.HttpUrl.Companion.toHttpUrlOrNull
import com.slate.tv.core.JSONArray
import com.slate.tv.core.JSONObject
import com.slate.tv.core.concurrentMap
import com.slate.tv.core.md5
import com.slate.tv.core.platformHttpClient
import com.slate.tv.core.sha256
import com.slate.tv.core.toHex
import com.slate.tv.data.db.EpgProgrammeEntity
import com.slate.tv.domain.TextCleaner
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.Clock
import kotlinx.io.IOException

/**
 * Client for Stalker Portal / Ministra (MAG MAC-address) IPTV servers.
 *
 * Performs the MAG STB handshake (`type=stb&action=handshake` + `get_profile`), caches bearer tokens
 * per `(portalUrl, mac)` with automatic single re-handshake on expiry, paces paginated requests and
 * retries HTTP 429 with backoff, streams Live TV / VOD / Series catalogs and built-in EPG, and
 * resolves short-lived playback URLs just-in-time via `create_link`.
 */
class StalkerClient(
    private val http: HttpClient = platformHttpClient(15_000, 90_000, 240_000),
    private val minRequestIntervalMs: Long = DEFAULT_MIN_REQUEST_INTERVAL_MS,
    private val retryBaseDelayMs: Long = DEFAULT_RETRY_DELAY_MS,
) {
    private val endpointCache = concurrentMap<String, String>()
    private val tokenCache = concurrentMap<String, String>()
    private val lastRequestAtMs = concurrentMap<String, Long>()
    private val rateLock = Mutex()

    data class ParsedStreamUri(
        val playlistId: Long,
        val type: String, // "itv" or "vod"
        val cmd: String,
        val episode: Int = 0,
    )

    companion object {
        const val SCHEME = "stalker"
        private const val MAG_USER_AGENT =
            "Mozilla/5.0 (QtEmbedded; U; Linux; C) AppleWebKit/533.3 (KHTML, like Gecko) MAG200 stbapp ver: 2 rev: 250 Safari/533.3"
        private const val MAG_X_USER_AGENT = "Model: MAG250; Link: WiFi"
        const val INITIAL_SYNC_PAGES = 1
        const val CATEGORY_LAZY_PAGES = 3
        const val SEARCH_LAZY_PAGES = 2
        private const val DEFAULT_MAX_PAGES = 25
        private const val DEFAULT_MIN_REQUEST_INTERVAL_MS = 1_200L
        private const val DEFAULT_RETRY_DELAY_MS = 5_000L
        private const val MAX_RATE_LIMIT_RETRIES = 3

        private val STREAM_CMD_PREFIX = Regex("""^(?:ffmpeg|ffrt\d*|auto|solution)\s+""", RegexOption.IGNORE_CASE)
        private val NON_HEX = Regex("""[^0-9a-fA-F]""")
        private val SEASON_NUM_REGEX = Regex("""(\d+)""")

        fun normalizePortalUrl(raw: String): String {
            var cleaned = raw.trim().trimEnd('/')
            if (cleaned.isEmpty()) return ""
            if (!cleaned.startsWith("http://", ignoreCase = true) &&
                !cleaned.startsWith("https://", ignoreCase = true)
            ) {
                cleaned = "http://$cleaned"
            }
            return cleaned.trimEnd('/')
        }

        /**
         * Accepts MAC addresses with colons, dashes, spaces, or bare 12-hex-digit strings
         * and returns canonical uppercase `XX:XX:XX:XX:XX:XX`, or `""` if invalid.
         */
        fun normalizeMac(raw: String): String {
            val hex = NON_HEX.replace(raw.trim(), "").uppercase()
            if (hex.length != 12) return ""
            return hex.chunked(2).joinToString(":")
        }

        fun isValidMac(raw: String): Boolean = normalizeMac(raw).isNotEmpty()

        /** Stable MAG-prefixed virtual MAC (`00:1A:79:XX:XX:XX`) derived from a device identifier. */
        fun defaultVirtualMac(seed: String): String {
            val digest = sha256("slate-mag-mac:${seed.trim()}".encodeToByteArray())
            return "00:1A:79:" + digest.copyOf(3).toHex().uppercase().chunked(2).joinToString(":")
        }

        fun candidateEndpoints(portalUrl: String): List<String> {
            val normalized = normalizePortalUrl(portalUrl)
            if (normalized.isEmpty()) return emptyList()
            if (normalized.lowercase().endsWith(".php")) return listOf(normalized)

            val out = LinkedHashSet<String>()
            if (normalized.lowercase().endsWith("/c")) {
                val base = normalized.dropLast(2).trimEnd('/')
                out += "$base/portal.php"
                out += "$base/server/load.php"
                if (!base.lowercase().endsWith("/stalker_portal")) {
                    out += "$base/stalker_portal/server/load.php"
                }
            } else {
                out += "$normalized/portal.php"
                out += "$normalized/stalker_portal/server/load.php"
                out += "$normalized/server/load.php"
            }
            return out.toList()
        }

        fun encodeStreamUri(playlistId: Long, type: String, cmd: String, episode: Int = 0): String {
            val cleanType = if (type.equals("itv", ignoreCase = true)) "itv" else "vod"
            val encCmd = HttpUrl.formEncode(cmd.trim())
            return buildString {
                append(SCHEME).append("://").append(playlistId).append('/').append(cleanType)
                append("?cmd=").append(encCmd)
                if (episode > 0) append("&ep=").append(episode)
            }
        }

        fun parseStreamUri(uri: String): ParsedStreamUri? {
            if (!uri.startsWith("$SCHEME://")) return null
            val rest = uri.removePrefix("$SCHEME://")
            val queryIdx = rest.indexOf('?')
            if (queryIdx < 0) return null
            val pathPart = rest.substring(0, queryIdx)
            val queryPart = rest.substring(queryIdx + 1)
            val slashIdx = pathPart.indexOf('/')
            if (slashIdx < 0) return null
            val playlistId = pathPart.substring(0, slashIdx).toLongOrNull() ?: return null
            val type = pathPart.substring(slashIdx + 1).ifBlank { "itv" }

            var cmd = ""
            var episode = 0
            for (pair in queryPart.split('&')) {
                val eq = pair.indexOf('=')
                if (eq < 0) continue
                val key = pair.substring(0, eq)
                val value = HttpUrl.formDecode(pair.substring(eq + 1))
                when (key) {
                    "cmd" -> cmd = value
                    "ep" -> episode = value.toIntOrNull() ?: 0
                }
            }
            if (cmd.isBlank()) return null
            return ParsedStreamUri(playlistId = playlistId, type = type, cmd = cmd, episode = episode)
        }

        fun cleanPlayableUrl(rawCmd: String): String {
            var s = rawCmd.trim()
            while (STREAM_CMD_PREFIX.containsMatchIn(s)) {
                s = STREAM_CMD_PREFIX.replaceFirst(s, "").trim()
            }
            return s
        }

        fun resolveAssetUrl(portalUrl: String, rawPath: String): String {
            val trimmed = rawPath.trim()
            if (trimmed.isEmpty()) return ""
            if (trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true)
            ) {
                return trimmed
            }
            val parsed = normalizePortalUrl(portalUrl).toHttpUrlOrNull() ?: return trimmed
            val portPart = if ((parsed.scheme == "http" && parsed.port == 80) ||
                (parsed.scheme == "https" && parsed.port == 443)
            ) {
                ""
            } else {
                ":${parsed.port}"
            }
            val origin = "${parsed.scheme}://${parsed.host}$portPart"
            return if (trimmed.startsWith("/")) "$origin$trimmed" else "$origin/$trimmed"
        }
    }

    private fun cacheKey(portalUrl: String, mac: String): String =
        "${normalizePortalUrl(portalUrl)}|${normalizeMac(mac)}"

    private suspend fun ensureSession(portalUrl: String, mac: String, forceRefresh: Boolean = false): Pair<String, String> {
        val normPortal = normalizePortalUrl(portalUrl)
        val normMac = normalizeMac(mac)
        if (normPortal.isEmpty() || normMac.isEmpty()) {
            throw IllegalArgumentException("Invalid Stalker portal URL or MAC address")
        }
        val key = "$normPortal|$normMac"
        if (!forceRefresh) {
            val ep = endpointCache[normPortal]
            val tok = tokenCache[key]
            if (!ep.isNullOrBlank() && !tok.isNullOrBlank()) return ep to tok
        }

        val candidates = endpointCache[normPortal]?.let { cached ->
            listOf(cached) + candidateEndpoints(normPortal).filterNot { it == cached }
        } ?: candidateEndpoints(normPortal)

        var lastError: Throwable? = null
        for (endpoint in candidates) {
            try {
                val handshakeUrl = buildApiUrl(
                    endpoint,
                    mapOf("type" to "stb", "action" to "handshake", "token" to "", "prehash" to "0"),
                )
                val body = executeGet(handshakeUrl, normPortal, normMac, token = null)
                val json = parseJsonObject(body) ?: continue
                val js = json.optJSONObject("js") ?: continue
                val token = js.optString("token", "").trim()
                if (token.isNotEmpty()) {
                    endpointCache[normPortal] = endpoint
                    tokenCache[key] = token
                    // Derive deterministic MAG250 device identifiers from the MAC (matching BuzzTV/TiviMate)
                    val sn = md5Hex(normMac).take(13).uppercase()
                    val deviceId = sha256Hex(normMac).uppercase()
                    val signature = sha256Hex("$normMac$sn$deviceId").uppercase()
                    val metrics = JSONObject()
                        .put("mac", normMac)
                        .put("sn", sn)
                        .put("model", "MAG250")
                        .put("type", "STB")
                        .put("uid", "")
                        .put("random", js.optString("random", ""))
                        .toString()
                    // Many Stalker portals require get_profile right after handshake to activate the token
                    try {
                        val profileUrl = buildApiUrl(
                            endpoint,
                            mapOf(
                                "type" to "stb",
                                "action" to "get_profile",
                                "hd" to "1",
                                "stb_type" to "MAG250",
                                "ver" to "ImageDescription: 0.2.18-r14-pub-250; ImageDate: Fri Jan 15 15:20:44 EET 2016; PORTAL version: 5.1.0; API Version: JS API version: 328; STB API version: 134; Player Engine version: 0x566",
                                "num_banks" to "2",
                                "sn" to sn,
                                "client_type" to "STB",
                                "image_version" to "218",
                                "device_id" to deviceId,
                                "device_id2" to deviceId,
                                "signature" to signature,
                                "auth_second_step" to "1",
                                "hw_version" to "1.7-BD-00",
                                "not_valid_token" to "0",
                                "metrics" to metrics,
                            ),
                        )
                        executeGet(profileUrl, normPortal, normMac, token = token)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // The portal may work without it
                    }
                    return endpoint to token
                }
            } catch (e: ProviderHttpException) {
                lastError = e
                // 401/403/429 means the endpoint exists; never hammer fallback endpoints
                if (e.code == 401 || e.code == 403 || e.code == 429) throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw (lastError as? IOException) ?: IOException("Unable to complete Stalker portal handshake")
    }

    private fun md5Hex(input: String): String = md5(input.encodeToByteArray()).toHex()

    private fun sha256Hex(input: String): String = sha256(input.encodeToByteArray()).toHex()

    private suspend fun apiCall(
        portalUrl: String,
        mac: String,
        params: Map<String, String>,
        retryOnAuth: Boolean = true,
    ): JSONObject {
        val normPortal = normalizePortalUrl(portalUrl)
        val normMac = normalizeMac(mac)
        val (endpoint, token) = ensureSession(normPortal, normMac, forceRefresh = false)
        val url = buildApiUrl(endpoint, params)
        val raw = try {
            executeGet(url, normPortal, normMac, token)
        } catch (e: ProviderHttpException) {
            if (retryOnAuth && (e.code == 401 || e.code == 403)) {
                tokenCache.remove(cacheKey(normPortal, normMac))
                val (freshEp, freshTok) = ensureSession(normPortal, normMac, forceRefresh = true)
                return parseJsonObject(executeGet(buildApiUrl(freshEp, params), normPortal, normMac, freshTok))
                    ?: throw IOException("Invalid JSON response from Stalker portal")
            }
            throw e
        }

        if (retryOnAuth && looksLikeAuthExpired(raw)) {
            tokenCache.remove(cacheKey(normPortal, normMac))
            val (freshEp, freshTok) = ensureSession(normPortal, normMac, forceRefresh = true)
            val retried = executeGet(buildApiUrl(freshEp, params), normPortal, normMac, freshTok)
            if (looksLikeAuthExpired(retried)) throw ProviderHttpException(401)
            return parseJsonObject(retried) ?: throw IOException("Invalid JSON response from Stalker portal")
        }
        return parseJsonObject(raw) ?: throw IOException("Invalid JSON response from Stalker portal")
    }

    private fun looksLikeAuthExpired(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return true
        return trimmed.contains("Authorization failed", ignoreCase = true) ||
            trimmed.equals("false", ignoreCase = true)
    }

    private fun parseJsonObject(raw: String): JSONObject? {
        val trimmed = raw.trim().removePrefix("\uFEFF")
        if (!trimmed.startsWith("{")) return null
        return runCatching { JSONObject(trimmed) }.getOrNull()
    }

    private fun buildApiUrl(endpoint: String, params: Map<String, String>): String {
        val parsed = endpoint.toHttpUrlOrNull()
            ?: throw IllegalArgumentException("Invalid Stalker endpoint URL")
        val builder = parsed.newBuilder()
        for ((k, v) in params) {
            builder.addQueryParameter(k, v)
        }
        builder.addQueryParameter("JsHttpRequest", "1-xml")
        return builder.build().toString()
    }

    private suspend fun executeGet(url: String, portalUrl: String, mac: String, token: String?): String {
        val encodedMac = HttpUrl.formEncode(mac)
        var attempt = 0
        while (true) {
            paceRequest(portalUrl)
            val response = http.request(url) {
                header("User-Agent", MAG_USER_AGENT)
                header("X-User-Agent", MAG_X_USER_AGENT)
                header("Cookie", "mac=$encodedMac; stb_lang=en; timezone=UTC")
                header("Referer", "${portalUrl.trimEnd('/')}/")
                header("Accept", "*/*")
                if (!token.isNullOrBlank()) header("Authorization", "Bearer $token")
            }
            if (response.status.isSuccess()) return response.bodyAsText()
            val code = response.status.value
            if (code != 429 || attempt >= MAX_RATE_LIMIT_RETRIES) throw ProviderHttpException(code)
            val retryAfterMs = response.headers["Retry-After"]?.trim()?.toLongOrNull()?.coerceIn(1L, 30L)?.times(1_000L)
            val waitMs = retryAfterMs ?: (retryBaseDelayMs * (1L shl attempt))
            attempt++
            if (waitMs > 0L) delay(waitMs)
        }
    }

    private suspend fun paceRequest(portalUrl: String) {
        if (minRequestIntervalMs <= 0L) return
        val waitMs = rateLock.withLock {
            val now = Clock.System.now().toEpochMilliseconds()
            val nextAllowed = (lastRequestAtMs[portalUrl] ?: 0L) + minRequestIntervalMs
            lastRequestAtMs[portalUrl] = maxOf(now, nextAllowed)
            (nextAllowed - now).coerceAtLeast(0L)
        }
        if (waitMs > 0L) delay(waitMs)
    }

    // ---- Live TV ----

    suspend fun getLiveCategories(portalUrl: String, mac: String): List<XtreamCategory> {
        val json = apiCall(portalUrl, mac, mapOf("type" to "itv", "action" to "get_genres"))
        return parseCategories(json.opt("js"))
    }

    suspend fun streamLiveChannels(
        playlistId: Long,
        portalUrl: String,
        mac: String,
        batchSize: Int = 500,
        onBatch: (List<XtreamLiveStream>) -> Unit,
    ) {
        val allJson = try {
            apiCall(portalUrl, mac, mapOf("type" to "itv", "action" to "get_all_channels"))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }

        val allData = allJson?.optJSONObject("js")?.optJSONArray("data")
        if (allData != null && allData.length() > 0) {
            val batch = ArrayList<XtreamLiveStream>(batchSize)
            for (i in 0 until allData.length()) {
                val obj = allData.optJSONObject(i) ?: continue
                parseLiveChannel(playlistId, portalUrl, obj)?.let { batch.add(it) }
                if (batch.size >= batchSize) {
                    onBatch(batch.toList())
                    batch.clear()
                }
            }
            if (batch.isNotEmpty()) onBatch(batch.toList())
            return
        }

        // Fallback: paginated get_ordered_list
        var page = 1
        var fetchedAny = false
        while (page <= DEFAULT_MAX_PAGES) {
            val json = try {
                apiCall(
                    portalUrl,
                    mac,
                    mapOf(
                        "type" to "itv",
                        "action" to "get_ordered_list",
                        "genre" to "*",
                        "force_ch_link_check" to "0",
                        "p" to page.toString(),
                    ),
                )
            } catch (e: ProviderHttpException) {
                if (e.code == 429 && fetchedAny) break else throw e
            }
            val js = json.optJSONObject("js") ?: break
            val data = js.optJSONArray("data") ?: break
            if (data.length() == 0) break

            val batch = ArrayList<XtreamLiveStream>(data.length())
            for (i in 0 until data.length()) {
                val obj = data.optJSONObject(i) ?: continue
                parseLiveChannel(playlistId, portalUrl, obj)?.let { batch.add(it) }
            }
            if (batch.isNotEmpty()) {
                fetchedAny = true
                onBatch(batch)
            }

            val total = js.optInt("total_items", 0)
            val perPage = js.optInt("max_page_items", data.length()).coerceAtLeast(1)
            if (total <= 0 || page * perPage >= total) break
            page++
        }
    }

    private fun parseLiveChannel(playlistId: Long, portalUrl: String, obj: JSONObject): XtreamLiveStream? {
        val id = obj.optString("id", "").trim()
        val name = TextCleaner.clean(obj.optString("name", "")).trim()
        val cmd = obj.optString("cmd", "").trim()
        if (id.isEmpty() || name.isEmpty() || cmd.isEmpty()) return null

        val number = obj.optString("number", "0").toIntOrNull() ?: 0
        val genreId = obj.optString("tv_genre_id", "0").trim().ifEmpty { "0" }
        val logo = resolveAssetUrl(portalUrl, obj.optString("logo", ""))
        val xmltvId = obj.optString("xmltv_id", "").trim()
        val epgId = xmltvId.ifBlank { "stalker:$playlistId:$id" }
        val archive = obj.optInt("enable_tv_archive", 0) == 1
        val archiveDays = (obj.optInt("tv_archive_duration", 0) / 24).coerceAtLeast(if (archive) 1 else 0)

        return XtreamLiveStream(
            streamId = id,
            num = number,
            name = name,
            streamIcon = logo,
            epgChannelId = epgId,
            categoryId = genreId,
            streamUrl = encodeStreamUri(playlistId, "itv", cmd),
            tvArchive = archive,
            tvArchiveDays = archiveDays,
        )
    }

    // ---- Built-in Stalker EPG ----

    suspend fun fetchBuiltInEpg(
        playlistId: Long,
        portalUrl: String,
        mac: String,
        epgIdByChannelId: Map<String, String>,
        nowEpochMs: Long = Clock.System.now().toEpochMilliseconds(),
        periodHours: Int = 6,
        movieMatcher: ((String) -> Pair<Int, String>?)? = null,
    ): List<EpgProgrammeEntity> {
        val json = apiCall(
            portalUrl,
            mac,
            mapOf("type" to "itv", "action" to "get_epg_info", "period" to periodHours.toString()),
        )
        val data = json.optJSONObject("js")?.optJSONObject("data") ?: return emptyList()
        val cutoffPast = nowEpochMs - 2 * 3600_000L
        val cutoffFuture = nowEpochMs + 24 * 3600_000L
        val results = ArrayList<EpgProgrammeEntity>()

        val keys = data.keys()
        while (keys.hasNext()) {
            val chId = keys.next()
            val epgChannelId = epgIdByChannelId[chId] ?: "stalker:$playlistId:$chId"
            val progs = data.optJSONArray(chId) ?: continue
            for (i in 0 until progs.length()) {
                val p = progs.optJSONObject(i) ?: continue
                val title = TextCleaner.clean(p.optString("name", "")).trim()
                if (title.isEmpty()) continue
                val startSec = p.optLong("start_timestamp", 0L)
                val stopSec = p.optLong("stop_timestamp", 0L)
                if (startSec <= 0L || stopSec <= startSec) continue
                val startMs = startSec * 1000L
                val stopMs = stopSec * 1000L
                if (stopMs < cutoffPast || startMs > cutoffFuture) continue
                val descr = TextCleaner.clean(p.optString("descr", "")).trim()
                val match = movieMatcher?.invoke(title)
                results.add(
                    EpgProgrammeEntity(
                        epgChannelId = epgChannelId,
                        title = title,
                        description = descr,
                        startEpochMs = startMs,
                        endEpochMs = stopMs,
                        matchedTmdbId = match?.first,
                        matchedBackdropUrl = match?.second.orEmpty(),
                    ),
                )
            }
        }
        return results
    }

    // ---- Movies (VOD) ----

    suspend fun getVodCategories(portalUrl: String, mac: String): List<XtreamCategory> {
        val json = apiCall(portalUrl, mac, mapOf("type" to "vod", "action" to "get_categories"))
        return parseCategories(json.opt("js"))
    }

    suspend fun streamVodStreams(
        playlistId: Long,
        portalUrl: String,
        mac: String,
        categoryId: String = "*",
        search: String = "",
        startPage: Int = 1,
        maxPages: Int = INITIAL_SYNC_PAGES,
        onBatch: (List<XtreamVodStream>) -> Unit,
    ) {
        var page = startPage.coerceAtLeast(1)
        val endPage = page + maxPages - 1
        var fetchedAny = false
        while (page <= endPage) {
            val params = LinkedHashMap<String, String>().apply {
                put("type", "vod")
                put("action", "get_ordered_list")
                put("category", categoryId.ifBlank { "*" })
                put("sortby", "added")
                put("p", page.toString())
                if (search.isNotBlank()) put("search", search.trim())
            }
            val json = try {
                apiCall(portalUrl, mac, params)
            } catch (e: ProviderHttpException) {
                if (e.code == 429 && fetchedAny) break else throw e
            }
            val js = json.optJSONObject("js") ?: break
            val data = js.optJSONArray("data") ?: break
            if (data.length() == 0) break

            val batch = ArrayList<XtreamVodStream>(data.length())
            for (i in 0 until data.length()) {
                val obj = data.optJSONObject(i) ?: continue
                if (obj.optInt("is_series", 0) == 1) continue
                parseVodItem(playlistId, portalUrl, obj)?.let { batch.add(it) }
            }
            if (batch.isNotEmpty()) {
                fetchedAny = true
                onBatch(batch)
            }

            val total = js.optInt("total_items", 0)
            val perPage = js.optInt("max_page_items", data.length()).coerceAtLeast(1)
            if (total <= 0 || page * perPage >= total) break
            page++
        }
    }

    private fun parseVodItem(playlistId: Long, portalUrl: String, obj: JSONObject): XtreamVodStream? {
        val id = obj.optString("id", "").trim()
        val name = TextCleaner.clean(obj.optString("name", "")).trim()
        val cmd = obj.optString("cmd", "").trim()
        if (id.isEmpty() || name.isEmpty() || cmd.isEmpty()) return null

        val catId = obj.optString("category_id", "0").trim().ifEmpty { "0" }
        val poster = resolveAssetUrl(portalUrl, obj.optString("screenshot_uri", ""))
        val year = obj.optString("year", "").trim().take(4).toIntOrNull()
        val rating = obj.optString("rating_imdb", "").toFloatOrNull()
            ?: obj.optString("rating_kinopoisk", "").toFloatOrNull()
            ?: 0f
        val tmdbId = obj.optString("tmdb_id", "").trim().toIntOrNull()?.takeIf { it > 0 }

        return XtreamVodStream(
            streamId = id,
            name = name,
            containerExtension = "",
            streamIcon = poster,
            categoryId = catId,
            tmdbId = tmdbId,
            addedEpochSec = 0L,
            rating = rating,
            year = year,
            streamUrl = encodeStreamUri(playlistId, "vod", cmd),
        )
    }

    // ---- Series ----

    suspend fun getSeriesCategories(portalUrl: String, mac: String): List<XtreamCategory> {
        val json = apiCall(portalUrl, mac, mapOf("type" to "series", "action" to "get_categories"))
        return parseCategories(json.opt("js"))
    }

    suspend fun streamSeries(
        portalUrl: String,
        mac: String,
        categoryId: String = "*",
        search: String = "",
        startPage: Int = 1,
        maxPages: Int = INITIAL_SYNC_PAGES,
        onBatch: (List<XtreamSeriesItem>) -> Unit,
    ) {
        var page = startPage.coerceAtLeast(1)
        val endPage = page + maxPages - 1
        var fetchedAny = false
        while (page <= endPage) {
            val params = LinkedHashMap<String, String>().apply {
                put("type", "series")
                put("action", "get_ordered_list")
                put("category", categoryId.ifBlank { "*" })
                put("sortby", "added")
                put("p", page.toString())
                if (search.isNotBlank()) put("search", search.trim())
            }
            val json = try {
                apiCall(portalUrl, mac, params)
            } catch (e: ProviderHttpException) {
                if (e.code == 429 && fetchedAny) break else throw e
            }
            val js = json.optJSONObject("js") ?: break
            val data = js.optJSONArray("data") ?: break
            if (data.length() == 0) break

            val batch = ArrayList<XtreamSeriesItem>(data.length())
            for (i in 0 until data.length()) {
                val obj = data.optJSONObject(i) ?: continue
                parseSeriesItem(portalUrl, obj)?.let { batch.add(it) }
            }
            if (batch.isNotEmpty()) {
                fetchedAny = true
                onBatch(batch)
            }

            val total = js.optInt("total_items", 0)
            val perPage = js.optInt("max_page_items", data.length()).coerceAtLeast(1)
            if (total <= 0 || page * perPage >= total) break
            page++
        }
    }

    private fun parseSeriesItem(portalUrl: String, obj: JSONObject): XtreamSeriesItem? {
        val id = obj.optString("id", "").trim()
        val name = TextCleaner.clean(obj.optString("name", "")).trim()
        if (id.isEmpty() || name.isEmpty()) return null

        val catId = obj.optString("category_id", "0").trim().ifEmpty { "0" }
        val cover = resolveAssetUrl(portalUrl, obj.optString("screenshot_uri", ""))
        val year = obj.optString("year", "").trim().take(4).toIntOrNull()
        val rating = obj.optString("rating_imdb", "").toFloatOrNull()
            ?: obj.optString("rating_kinopoisk", "").toFloatOrNull()
            ?: 0f
        val tmdbId = obj.optString("tmdb_id", "").trim().toIntOrNull()?.takeIf { it > 0 }

        return XtreamSeriesItem(
            seriesId = id,
            name = name,
            coverUrl = cover,
            categoryId = catId,
            tmdbId = tmdbId,
            lastModifiedEpochSec = 0L,
            rating = rating,
            releaseYear = year,
        )
    }

    suspend fun getSeriesInfo(
        playlistId: Long,
        portalUrl: String,
        mac: String,
        seriesId: String,
    ): XtreamSeriesInfo? {
        val seasonsMap = LinkedHashMap<Int, MutableList<XtreamEpisodeItem>>()
        var page = 1
        var fallbackOverview = ""

        while (page <= 10) {
            val json = apiCall(
                portalUrl,
                mac,
                mapOf(
                    "type" to "series",
                    "action" to "get_ordered_list",
                    "movie_id" to seriesId,
                    "season_id" to "0",
                    "episode_id" to "0",
                    "p" to page.toString(),
                ),
            )
            val js = json.optJSONObject("js") ?: break
            val data = js.optJSONArray("data") ?: break
            if (data.length() == 0) break

            for (i in 0 until data.length()) {
                val seasonObj = data.optJSONObject(i) ?: continue
                val seasonId = seasonObj.optString("id", "").trim()
                val seasonName = seasonObj.optString("name", "").trim()
                val seasonNum = seasonObj.optString("season_number", "").toIntOrNull()
                    ?: SEASON_NUM_REGEX.find(seasonName)?.groupValues?.get(1)?.toIntOrNull()
                    ?: (i + 1)
                if (fallbackOverview.isBlank()) {
                    fallbackOverview = TextCleaner.clean(seasonObj.optString("description", "")).trim()
                }
                val seasonCmd = seasonObj.optString("cmd", "").trim()
                val inlineEpisodes = seasonObj.optJSONArray("series")

                val list = seasonsMap.getOrPut(seasonNum) { ArrayList() }
                if (inlineEpisodes != null && inlineEpisodes.length() > 0 && seasonCmd.isNotEmpty()) {
                    // Layout A: season carries cmd + integer episode array [1, 2, 3, ...]
                    for (e in 0 until inlineEpisodes.length()) {
                        val epNum = inlineEpisodes.optInt(e, -1).takeIf { it > 0 } ?: continue
                        list.add(
                            XtreamEpisodeItem(
                                episodeId = "${seriesId}:s${seasonNum}:e${epNum}",
                                seasonNumber = seasonNum,
                                episodeNumber = epNum,
                                title = "Episode $epNum",
                                overview = "",
                                durationLabel = "",
                                stillUrl = "",
                                containerExtension = "",
                                streamUrl = encodeStreamUri(playlistId, "vod", seasonCmd, episode = epNum),
                            ),
                        )
                    }
                } else if (seasonId.isNotEmpty()) {
                    // Layout B: child get_ordered_list per season_id
                    fetchSeasonEpisodes(playlistId, portalUrl, mac, seriesId, seasonId, seasonNum, list)
                }
            }

            val total = js.optInt("total_items", 0)
            val perPage = js.optInt("max_page_items", data.length()).coerceAtLeast(1)
            if (total <= 0 || page * perPage >= total) break
            page++
        }

        if (seasonsMap.isEmpty()) return null
        return XtreamSeriesInfo(
            tmdbId = null,
            overview = fallbackOverview,
            castCsv = "",
            backdropUrl = "",
            seasons = seasonsMap.mapValues { (_, eps) -> eps.sortedBy { it.episodeNumber } },
        )
    }

    private suspend fun fetchSeasonEpisodes(
        playlistId: Long,
        portalUrl: String,
        mac: String,
        seriesId: String,
        seasonId: String,
        seasonNum: Int,
        out: MutableList<XtreamEpisodeItem>,
    ) {
        var page = 1
        while (page <= 10) {
            val json = try {
                apiCall(
                    portalUrl,
                    mac,
                    mapOf(
                        "type" to "series",
                        "action" to "get_ordered_list",
                        "movie_id" to seriesId,
                        "season_id" to seasonId,
                        "episode_id" to "0",
                        "p" to page.toString(),
                    ),
                )
} catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                break
            }
            val js = json.optJSONObject("js") ?: break
            val data = js.optJSONArray("data") ?: break
            if (data.length() == 0) break

            for (i in 0 until data.length()) {
                val epObj = data.optJSONObject(i) ?: continue
                val epCmd = epObj.optString("cmd", "").trim()
                if (epCmd.isEmpty()) continue
                val epNum = epObj.optString("series_number", "").toIntOrNull()
                    ?: epObj.optString("episode_number", "").toIntOrNull()
                    ?: (out.size + 1)
                val epId = epObj.optString("id", "").trim().ifEmpty { "${seriesId}:s${seasonNum}:e${epNum}" }
                val epName = TextCleaner.clean(epObj.optString("name", "")).trim()
                    .ifEmpty { "Episode $epNum" }
                out.add(
                    XtreamEpisodeItem(
                        episodeId = epId,
                        seasonNumber = seasonNum,
                        episodeNumber = epNum,
                        title = epName,
                        overview = TextCleaner.clean(epObj.optString("description", "")).trim(),
                        durationLabel = "",
                        stillUrl = resolveAssetUrl(portalUrl, epObj.optString("screenshot_uri", "")),
                        containerExtension = "",
                        streamUrl = encodeStreamUri(playlistId, "vod", epCmd, episode = epNum),
                    ),
                )
            }

            val total = js.optInt("total_items", 0)
            val perPage = js.optInt("max_page_items", data.length()).coerceAtLeast(1)
            if (total <= 0 || page * perPage >= total) break
            page++
        }
    }

    // ---- Just-in-Time Playback Link Resolution ----

    suspend fun createLink(
        portalUrl: String,
        mac: String,
        type: String,
        cmd: String,
        episode: Int = 0,
    ): String {
        val cleanType = if (type.equals("itv", ignoreCase = true)) "itv" else "vod"
        val params = LinkedHashMap<String, String>().apply {
            put("type", cleanType)
            put("action", "create_link")
            put("cmd", cmd)
            put("series", if (episode > 0) episode.toString() else "")
            put("forced_storage", "0")
            put("disable_ad", "0")
            put("download", "0")
            put("force_ch_link_check", "0")
        }
        val json = apiCall(portalUrl, mac, params)
        val rawLink = json.optJSONObject("js")?.optString("cmd", "").orEmpty()
        val resolved = cleanPlayableUrl(rawLink)
        if (resolved.isNotBlank()) return resolved

        val directFallback = cleanPlayableUrl(cmd)
        if (directFallback.startsWith("http://", ignoreCase = true) ||
            directFallback.startsWith("https://", ignoreCase = true)
        ) {
            return directFallback
        }
        throw IOException("Stalker portal returned an empty playback link")
    }

    private fun parseCategories(js: Any?): List<XtreamCategory> {
        val array = js as? JSONArray ?: return emptyList()
        val out = ArrayList<XtreamCategory>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val id = obj.optString("id", "").trim()
            val title = TextCleaner.clean(obj.optString("title", "")).trim()
            if (id.isEmpty() || id == "*" || title.isEmpty()) continue
            out.add(XtreamCategory(categoryId = id, categoryName = title))
        }
        return out
    }
}
