package com.slate.tv.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FrameRateTest {
    private fun modes(vararg rates: Float) = rates.mapIndexed { index, rate -> ModeInfo(index + 1, 3840, 2160, rate) }

    private val tv = modes(60f, 59.94f, 50f, 30f, 25f, 24f, 23.976f, 119.88f)

    private fun pick(fps: Float, current: Float, modes: List<ModeInfo> = tv): Float? {
        val id = frameRateModeId(modes.first { it.refreshRate == current }, modes, fps)
        return modes.firstOrNull { it.id == id }?.refreshRate
    }

    @Test
    fun `film and broadcast rates find their multiple`() {
        assertEquals(119.88f, pick(23.976f, current = 60f))
        assertEquals(50f, pick(25f, current = 60f))
        assertEquals(50f, pick(50f, current = 59.94f))
        assertEquals(59.94f, pick(29.97f, current = 50f))
        assertEquals(60f, pick(30f, current = 50f))
    }

    @Test
    fun `an exact fraction beats a near one`() {
        assertEquals(59.94f, pick(29.97f, current = 60f))
        assertEquals(23.976f, pick(23.976f, current = 60f, modes(60f, 24f, 23.976f)))
        assertEquals(24f, pick(24f, current = 60f, modes(60f, 24f, 23.976f)))
    }

    @Test
    fun `a near rate is used when there is no exact one`() {
        assertEquals(24f, pick(23.976f, current = 60f, modes(60f, 24f)))
        // 60 Hz is already close enough for 29.97 when nothing is exact
        assertNull(pick(29.97f, current = 60f, modes(60f, 50f)))
    }

    @Test
    fun `stays put when the mode already fits or nothing does`() {
        assertNull(pick(25f, current = 50f))
        assertNull(pick(23.976f, current = 119.88f))
        assertNull(pick(25f, current = 60f, modes(60f, 24f)))
        assertNull(pick(60f, current = 50f, modes(50f, 30f)))
        assertNull(pick(0f, current = 60f))
    }

    @Test
    fun `never changes resolution`() {
        val current = ModeInfo(1, 1920, 1080, 60f)
        assertNull(frameRateModeId(current, listOf(current, ModeInfo(2, 3840, 2160, 50f)), 25f))
    }

    private fun estimate(stepUs: (Int) -> Long): Float? {
        val estimator = FrameRateEstimator()
        var time = 0L
        repeat(150) {
            time += stepUs(it)
            estimator.add(time)
        }
        return estimator.estimate()
    }

    @Test
    fun `reads the rate from frame times`() {
        assertEquals(25f, estimate { 40_000L })
        // Transport stream clock ticks, then millisecond container stamps
        assertEquals(23.976f, estimate { if (it % 4 == 0) 41_700L else 41_711L })
        // Millisecond stamps: each frame time rounded, so steps are 41 or 42 ms
        fun rounded(frame: Int) = Math.round(frame * 1001.0 / 24.0) * 1000L
        assertEquals(23.976f, estimate { rounded(it + 1) - rounded(it) })
    }

    @Test
    fun `dropped frames are ignored, uneven ones give nothing`() {
        assertEquals(50f, estimate { if (it % 20 == 0) 40_000L else 20_000L })
        assertNull(estimate { if (it % 2 == 0) 20_000L else 40_000L })
        assertNull(FrameRateEstimator().estimate())
    }
}
