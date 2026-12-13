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

    fun isSafeLiveForKids(channel: LiveChannelEntity, approvedChannelKeys: Set<String>): Boolean {
        return channel.channelKey in approvedChannelKeys
    }
}
