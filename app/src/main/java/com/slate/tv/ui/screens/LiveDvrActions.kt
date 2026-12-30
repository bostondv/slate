package com.slate.tv.ui.screens

import com.slate.tv.data.dvr.DvrRepository
import com.slate.tv.domain.DvrRecordingModel
import com.slate.tv.domain.DvrRepeatRule
import com.slate.tv.domain.DvrScheduleModel
import com.slate.tv.domain.DvrSettings
import com.slate.tv.domain.GuideProgrammeModel
import com.slate.tv.domain.LiveCardModel
import com.slate.tv.domain.LiveSubTab
import com.slate.tv.domain.SlateRepositoryContract

/* What Live TV's record actions do, shared by the remote and touch screens. */

internal val RECORD_PADDING_OPTIONS = listOf(0, 5, 15, 30)
internal val RECORD_LENGTH_OPTIONS_MIN = listOf(30, 60, 120, 180)
internal val RECORD_DELAY_OPTIONS_MIN = listOf(0, 30, 60, 120)

private const val INSTANT_RECORDING_MS = 2 * 60 * 60_000L

/** `"$channelKey:$startMs"` for every programme scheduled or recording. */
internal fun scheduledProgrammeKeys(
    schedules: List<DvrScheduleModel>,
    recordings: List<DvrRecordingModel>,
): Set<String> = buildSet {
    schedules.forEach { add("${it.channelKey}:${it.startMs}") }
    recordings.filter { it.isRecording }.forEach { add("${it.channelKey}:${it.startMs}") }
}

/** Records [channel] from now; returns what to tell the viewer. */
internal suspend fun recordChannelNow(dvr: DvrRepository, channel: LiveCardModel): String {
    dvr.startInstantRecording(
        channel = channel,
        title = channel.nowTitle.ifBlank { channel.channelName },
        description = channel.nowDescription,
        endAtMs = System.currentTimeMillis() + INSTANT_RECORDING_MS,
    )
    return "Recording ${channel.channelName}"
}

/** A fixed-length recording of [channel], with no guide programme behind it. */
internal suspend fun scheduleChannelRecording(
    dvr: DvrRepository,
    channel: LiveCardModel,
    delayMin: Int,
    durationMin: Int,
    repeat: DvrRepeatRule,
    settings: DvrSettings?,
): String {
    val startMs = System.currentTimeMillis() + delayMin * 60_000L
    dvr.scheduleProgramme(
        channelKey = channel.channelKey,
        channelName = channel.channelName,
        channelLogoUrl = channel.logoUrl,
        streamUrl = channel.streamUrl,
        epgChannelId = channel.epgChannelId,
        title = channel.nowTitle.ifBlank { channel.channelName },
        description = channel.nowDescription,
        startMs = startMs,
        endMs = startMs + durationMin * 60_000L,
        startPaddingMin = if (delayMin == 0) 0 else (settings?.startPaddingMin ?: 1),
        endPaddingMin = settings?.endPaddingMin ?: 5,
        repeatRule = repeat,
    )
    return if (delayMin == 0) "Recording ${channel.channelName}" else "Scheduled ${channel.channelName}"
}

/** Records a guide programme; null when its channel is gone. */
internal suspend fun scheduleGuideProgramme(
    repository: SlateRepositoryContract,
    dvr: DvrRepository,
    channelKey: String,
    programme: GuideProgrammeModel,
    endPaddingMin: Int,
    repeat: DvrRepeatRule,
): String? {
    val live = repository.getLiveChannels(LiveSubTab.ALL, null)
        .firstOrNull { it.channelKey == channelKey } ?: return null
    dvr.scheduleProgramme(
        channelKey = live.channelKey,
        channelName = live.channelName,
        channelLogoUrl = live.logoUrl,
        streamUrl = live.streamUrl,
        epgChannelId = live.epgChannelId,
        title = programme.title,
        description = programme.description,
        startMs = programme.startMs,
        endMs = programme.endMs,
        endPaddingMin = endPaddingMin,
        repeatRule = repeat,
    )
    return "Scheduled ${programme.title}"
}
