package com.slate.tv.ui

import com.slate.tv.data.cloud.SyncStatus
import com.slate.tv.ui.screens.countdown
import com.slate.tv.ui.screens.epochMs
import com.slate.tv.ui.screens.syncLabel
import org.junit.Assert.assertEquals
import org.junit.Test

class AccountLabelsTest {
    @Test
    fun countdownRoundsUp() {
        assertEquals("0:01", countdown(1))
        assertEquals("1:05", countdown(64_200))
    }

    @Test
    fun serverTimesInSecondsOrMillisecondsBothRead() {
        assertEquals(1_800_000_000_000L, epochMs(1_800_000_000L))
        assertEquals(1_800_000_000_000L, epochMs(1_800_000_000_000L))
    }

    @Test
    fun syncIsSaidInWords() {
        assertEquals("Paused on the free plan", syncLabel(SyncStatus(SyncStatus.Phase.PAUSED)))
        assertEquals("Couldn't sync", syncLabel(SyncStatus(SyncStatus.Phase.IDLE, error = "x")))
    }
}
