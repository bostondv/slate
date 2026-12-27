package com.slate.tv.data.repo

import com.slate.tv.domain.HeroStageModel
import com.slate.tv.domain.MediaCardModel
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.ShelfCardStyle
import com.slate.tv.domain.ShelfRowModel
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** A saved shelf: titles in full, live channels as keys only. */
internal class SavedShelf(val row: ShelfRowModel, val channelKeys: List<String>)

internal class SavedHome(val hero: HeroStageModel, val shelves: List<SavedShelf>)

/**
 * The last Home on disk, so a cold start paints before the catalogue is read.
 * Live channels are stored by key: what's on changes, and their stream address holds the playlist login.
 */
internal class HomeFeedStore(private val file: File) {

    @Synchronized
    fun save(profileId: Long, isKids: Boolean, hero: HeroStageModel?, rows: List<ShelfRowModel>) {
        if (hero == null || hero.isLive || rows.isEmpty()) return clear()
        val json = JSONObject()
            .put("version", VERSION)
            .put("profile", profileId)
            .put("kids", isKids)
            .put("hero", hero.toJson())
            .put("rows", JSONArray(rows.map { it.toJson() }))
        val temp = File(file.path + ".tmp")
        temp.writeText(json.toString())
        if (!temp.renameTo(file)) temp.delete()
    }

    /** Null when nothing is saved for exactly this profile, or it can't be read. */
    @Synchronized
    fun load(profileId: Long, isKids: Boolean): SavedHome? = runCatching {
        if (!file.exists()) return null
        val json = JSONObject(file.readText())
        if (json.getInt("version") != VERSION) return null
        if (json.getLong("profile") != profileId || json.getBoolean("kids") != isKids) return null
        SavedHome(json.getJSONObject("hero").toHero(), json.getJSONArray("rows").objects().map { it.toShelf() })
    }.getOrNull()

    @Synchronized
    fun clear() {
        file.delete()
    }

    private fun ShelfRowModel.toJson() = JSONObject()
        .put("id", id).put("title", title).put("type", mediaType.name).put("accent", accentHex)
        .put("cue", sortCue).put("style", cardStyle.name)
        .put("vod", JSONArray(vodItems.map { it.toJson() }))
        .put("live", JSONArray(liveItems.map { it.channelKey }))

    private fun JSONObject.toShelf(): SavedShelf {
        val live = getJSONArray("live")
        return SavedShelf(
            row = ShelfRowModel(
                id = getString("id"),
                title = getString("title"),
                mediaType = MediaType.valueOf(getString("type")),
                accentHex = getLong("accent"),
                sortCue = getString("cue"),
                cardStyle = ShelfCardStyle.valueOf(getString("style")),
                vodItems = getJSONArray("vod").objects().map { it.toCard() },
            ),
            channelKeys = List(live.length()) { live.getString(it) },
        )
    }

    private fun MediaCardModel.toJson() = JSONObject()
        .put("key", itemKey).put("type", mediaType.name).put("tmdb", tmdbId ?: JSONObject.NULL)
        .put("title", title).put("year", year).put("rating", rating.toDouble()).put("runtime", runtime)
        .put("poster", posterUrl).put("backdrop", backdropUrl).put("quality", qualityBadge)
        .put("sources", sourceCount).put("provider", providerName).put("providerAccent", providerAccentHex)
        .put("synopsis", synopsis).put("tech", techReadout).put("progress", progressFraction.toDouble())
        .put("episode", episodeLabel).put("newEpisode", hasNewEpisode).put("cert", certification)
        .put("dateLabel", dateLabel).put("reminded", isReminded)

    private fun JSONObject.toCard() = MediaCardModel(
        itemKey = getString("key"),
        mediaType = MediaType.valueOf(getString("type")),
        tmdbId = if (isNull("tmdb")) null else getInt("tmdb"),
        title = getString("title"),
        year = getInt("year"),
        rating = getDouble("rating").toFloat(),
        runtime = getInt("runtime"),
        posterUrl = getString("poster"),
        backdropUrl = getString("backdrop"),
        qualityBadge = getString("quality"),
        sourceCount = getInt("sources"),
        providerName = getString("provider"),
        providerAccentHex = getLong("providerAccent"),
        synopsis = getString("synopsis"),
        techReadout = getString("tech"),
        progressFraction = getDouble("progress").toFloat(),
        episodeLabel = getString("episode"),
        hasNewEpisode = getBoolean("newEpisode"),
        certification = getString("cert"),
        dateLabel = optString("dateLabel"),
        isReminded = optBoolean("reminded"),
    )

    private fun HeroStageModel.toJson() = JSONObject()
        .put("key", itemKey).put("type", mediaType.name).put("title", title).put("provider", providerLabel)
        .put("providerAccent", providerAccentHex).put("typeLabel", typeLabel).put("rating", rating.toDouble())
        .put("year", year).put("length", lengthLabel).put("quality", qualityBadge).put("synopsis", synopsis)
        .put("play", playLabel).put("sources", sourceCount).put("tech", techReadout).put("backdrop", backdropUrl)

    private fun JSONObject.toHero() = HeroStageModel(
        itemKey = getString("key"),
        mediaType = MediaType.valueOf(getString("type")),
        title = getString("title"),
        providerLabel = getString("provider"),
        providerAccentHex = getLong("providerAccent"),
        typeLabel = getString("typeLabel"),
        rating = getDouble("rating").toFloat(),
        year = getInt("year"),
        lengthLabel = getString("length"),
        qualityBadge = getString("quality"),
        synopsis = getString("synopsis"),
        playLabel = getString("play"),
        sourceCount = getInt("sources"),
        techReadout = getString("tech"),
        backdropUrl = getString("backdrop"),
    )

    private fun JSONArray.objects(): List<JSONObject> = List(length()) { getJSONObject(it) }

    private companion object {
        const val VERSION = 1
    }
}
