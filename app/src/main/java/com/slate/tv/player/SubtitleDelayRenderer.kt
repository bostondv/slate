package com.slate.tv.player

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.Renderer

/**
 * Media3 has no subtitle delay setting, so the text renderer is run on a shifted clock: a positive
 * [delayUs] shows each cue later, a negative one earlier.
 */
@OptIn(UnstableApi::class)
internal class SubtitleDelayRenderer(renderer: Renderer, private val delayUs: () -> Long) :
    ForwardingRenderer(renderer) {
    override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
        super.render(positionUs - delayUs(), elapsedRealtimeUs)
    }
}
