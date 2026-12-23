package com.slate.tv.domain

import com.slate.tv.data.db.LiveChannelEntity
import com.slate.tv.data.db.VodItemEntity
import java.util.Locale

/**
 * Strict allowlist filter for Kids profiles.
 * VOD requires high-confidence TMDB match (matchConfidence >= 2) AND an explicit kid-safe rating.
 * Live TV requires explicit per-profile channel approval in channel_prefs.
 */
object KidsFilter {

    val KIDS_ALLOWED_CERTIFICATIONS: Set<String> = setOf(
        "G",
        "PG",
        "TV-Y",
        "TV-Y7",
        "TV-G",
        "TV-PG",
    )

    fun isSafeForKids(item: VodItemEntity): Boolean {
        if (item.matchConfidence < CatalogMatcher.CONFIDENCE_HIGH) return false
        val cert = item.certification.trim().uppercase(Locale.US)
        return cert in KIDS_ALLOWED_CERTIFICATIONS
    }

    /**
     * Kids Live TV is deny-by-default: a parent must allow the channel or its playlist category.
     * Adult content stays hidden even when a stored allow matches it.
     */
    fun isSafeLiveForKids(channel: LiveChannelEntity, allowlist: KidsLiveAllowlist): Boolean =
        !LiveCuration.isAdult(channel.categoryName, channel.name) &&
            (
                channel.channelKey in allowlist.channelKeys ||
                    KidsLiveAllowlist.categoryKey(channel.playlistId, channel.categoryId) in allowlist.categoryKeys
                )
}

/** What a parent has allowed for one Kids profile. Both key shapes start with "<playlistId>:". */
data class KidsLiveAllowlist(
    val channelKeys: Set<String> = emptySet(),
    val categoryKeys: Set<String> = emptySet(),
) {
    companion object {
        fun categoryKey(playlistId: Long, categoryId: String): String = "$playlistId:$categoryId"

        /** Moves a stored key onto a restored playlist's id; null when that playlist is unknown. */
        fun remapTarget(targetKey: String, playlistIds: Map<Long, Long>): String? {
            val newId = targetKey.substringBefore(':').toLongOrNull()?.let(playlistIds::get) ?: return null
            return "$newId:${targetKey.substringAfter(':')}"
        }
    }
}

/** Who has to enter a PIN before the Kids Live TV allowlist may be edited. */
sealed interface KidsLiveGate {
    data class RequirePin(val guardian: ProfileModel) : KidsLiveGate
    data object Open : KidsLiveGate
    data object Blocked : KidsLiveGate

    companion object {
        /**
         * Same guardian rule as Kids-mode exit and Settings. Unlike those, Kids mode with no PIN
         * anywhere is [Blocked], so a child can never add their own channels.
         */
        fun resolve(active: ProfileModel?, target: ProfileModel, profiles: List<ProfileModel>): KidsLiveGate {
            val adultWithPin = profiles.firstOrNull { !it.isKids && it.hasPin }
            val ownPin = active?.takeIf { it.hasPin }
            val guardian = ownPin ?: adultWithPin ?: target.takeIf { it.hasPin && active?.isKids == false }
            return when {
                guardian != null -> RequirePin(guardian)
                active?.isKids == false -> Open
                else -> Blocked
            }
        }
    }
}
