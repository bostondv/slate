package com.slate.tv.player

import com.slate.tv.data.remote.ExternalSubtitleResult
import com.slate.tv.domain.SourceOption
import com.slate.tv.domain.SubtitleSize
import com.slate.tv.domain.SubtitleStyle

// What the settings panel offers. A column or row appears only when choosing it changes something.

enum class PictureSize(val label: String) { FIT("Fit"), FILL("Fill"), ZOOM("Zoom") }

enum class SleepOption(val label: String, val minutes: Int?) {
    OFF("Off", null),
    THIRTY_MINUTES("30 minutes", 30),
    ONE_HOUR("1 hour", 60),
    END("When this ends", null),
}

/** [setAtMs] restarts the countdown when the same option is chosen again. */
data class SleepTimer(val option: SleepOption = SleepOption.OFF, val setAtMs: Long = 0L)

val PLAYBACK_SPEEDS = listOf(1f, 0.75f, 1.25f, 1.5f)

const val SUBTITLE_DELAY_STEP_MS = 500L

sealed interface PanelChoice {
    data object SubtitlesOff : PanelChoice
    data class Subtitle(val groupIndex: Int, val trackIndex: Int) : PanelChoice
    data class External(val result: ExternalSubtitleResult) : PanelChoice
    data object SearchOnline : PanelChoice
    data class Audio(val groupIndex: Int, val trackIndex: Int) : PanelChoice
    data class Source(val index: Int) : PanelChoice
    data object SwitchEngine : PanelChoice
    data class SubtitleSizeChoice(val size: SubtitleSize) : PanelChoice
    data class SubtitleStyleChoice(val style: SubtitleStyle) : PanelChoice
    data class Speed(val speed: Float) : PanelChoice
    data class Picture(val size: PictureSize) : PanelChoice
    data class Sleep(val option: SleepOption) : PanelChoice
    /** Null puts the subtitles back in sync; otherwise moves them by this much (positive is later). */
    data class Timing(val stepMs: Long?) : PanelChoice
}

data class PanelRow(val label: String, val detail: String, val selected: Boolean, val choice: PanelChoice)

/** OpenSubtitles requires the credit wherever its search or results are offered. */
const val OPENSUBTITLES_CREDIT = "Subtitles provided by OpenSubtitles.com"

/** [note] is plain text under the title; focus never lands on it. */
data class PanelColumnUi(
    val column: PanelColumn,
    val title: String,
    val rows: List<PanelRow>,
    val note: String? = null,
) {
    fun info() = PanelColumnInfo(column, rows.size, rows.indexOfFirst { it.selected }.coerceAtLeast(0))
}

/** Audio in these formats may be sent to the receiver untouched, where playback speed can't change. */
private val PASSTHROUGH_CODECS = setOf("AC-3", "E-AC-3", "DTS", "TrueHD")

fun speedAvailable(kind: PlayerKind, ui: PlayerUiState): Boolean {
    if (kind == PlayerKind.LIVE) return false
    if (ui.usingVlcFallback || !ui.audioPassthrough) return true
    return ui.audioTracks.none { it.isSelected && it.codec in PASSTHROUGH_CODECS }
}

/** Fit, Fill and Zoom look the same when the video already has the screen's shape. */
fun pictureSizeMatters(videoAspect: Float): Boolean =
    videoAspect == 0f || kotlin.math.abs(videoAspect - 16f / 9f) > 0.02f

fun panelColumns(
    kind: PlayerKind,
    sources: List<SourceOption>,
    ui: PlayerUiState,
    sleep: SleepOption,
    canSleepToEnd: Boolean,
    onlineSearch: Boolean,
    subtitleSize: SubtitleSize = SubtitleSize.MEDIUM,
    subtitleStyle: SubtitleStyle = SubtitleStyle.STANDARD,
): List<PanelColumnUi> = buildList {
    val offersOnline = onlineSearch && kind != PlayerKind.LIVE
    val subtitlesShowing = ui.subtitlesEnabled && (ui.activeExternalFileId != null || ui.subtitleTracks.any { it.isSelected })
    // Without online search, a file with no subtitles has nothing to choose
    if (offersOnline || ui.subtitleTracks.isNotEmpty()) {
        val languages = subtitleLanguages(ui, offersOnline)
        val current = languages.firstOrNull { language -> language.versions.any { it.selected } }
        val rows = buildList {
            add(PanelRow("Off", "", !subtitlesShowing, PanelChoice.SubtitlesOff))
            languages.forEach { language ->
                val version = language.versions.firstOrNull { it.selected } ?: language.versions.first()
                add(PanelRow(language.name, if (language.inVideo) "" else "Online", language == current, version.choice))
            }
            if (offersOnline && ui.externalSubtitles.isEmpty() && !ui.isSearchingSubtitles &&
                ui.subtitleSearchError != null && ui.subtitleSearchError != NO_SUBTITLES_ONLINE
            ) {
                add(PanelRow("Search again", "", false, PanelChoice.SearchOnline))
            }
        }
        val note = when {
            !offersOnline -> null
            ui.isSearchingSubtitles && ui.externalSubtitles.isEmpty() -> "Looking on OpenSubtitles.com…"
            ui.isSearchingSubtitles -> "Loading from OpenSubtitles.com…"
            !ui.subtitleSearchError.isNullOrBlank() -> ui.subtitleSearchError
            else -> OPENSUBTITLES_CREDIT
        }
        add(PanelColumnUi(PanelColumn.SUBTITLES, "Subtitles", rows, note))
        if (current != null && (offersOnline || current.versions.size > 1)) {
            add(PanelColumnUi(PanelColumn.SUBTITLE_VERSION, "Version", current.versions))
        }
    }

    if (subtitlesShowing) {
        // LibVLC reads the look only when a video starts
        val note = "Size and style apply from the next video".takeIf { ui.usingVlcFallback }
        val sizes = SubtitleSize.entries.map {
            PanelRow(it.label, "", it == subtitleSize, PanelChoice.SubtitleSizeChoice(it))
        }
        add(PanelColumnUi(PanelColumn.SUBTITLE_SIZE, "Size", sizes, note))
        val styles = SubtitleStyle.entries.map {
            PanelRow(it.label, "", it == subtitleStyle, PanelChoice.SubtitleStyleChoice(it))
        }
        add(PanelColumnUi(PanelColumn.SUBTITLE_STYLE, "Style", styles))
    }

    if (kind != PlayerKind.LIVE && subtitlesShowing) {
        val delay = ui.subtitleDelayMs
        val offset = "%+.1fs".format(java.util.Locale.US, delay / 1_000f).replace('-', '−')
        add(
            PanelColumnUi(
                PanelColumn.SUBTITLE_TIMING,
                "Timing",
                listOf(
                    PanelRow("In sync", "", delay == 0L, PanelChoice.Timing(null)),
                    PanelRow(
                        "Earlier",
                        if (delay < 0L) "now $offset" else "−0.5s",
                        delay < 0L,
                        PanelChoice.Timing(-SUBTITLE_DELAY_STEP_MS),
                    ),
                    PanelRow(
                        "Later",
                        if (delay > 0L) "now $offset" else "+0.5s",
                        delay > 0L,
                        PanelChoice.Timing(SUBTITLE_DELAY_STEP_MS),
                    ),
                ),
            ),
        )
    }

    if (ui.audioTracks.isNotEmpty()) {
        val rows = ui.audioTracks.map { track ->
            val parts = track.label.split(" · ")
            PanelRow(
                label = parts.first(),
                detail = if (track.isSupported) parts.drop(1).joinToString(" · ") else "Unsupported",
                selected = track.isSelected,
                choice = PanelChoice.Audio(track.groupIndex, track.trackIndex),
            )
        }
        add(PanelColumnUi(PanelColumn.AUDIO, "Audio", rows))
    }

    val sourceRows = sources.mapIndexed { index, source ->
        val active = index == ui.activeSourceIndex
        val failed = active && !ui.errorMessage.isNullOrBlank()
        val detail = listOfNotNull(
            source.qualityLabel.takeIf { it.isNotBlank() && !source.label.contains(it, ignoreCase = true) },
            source.languageTag.takeIf { it.isNotBlank() && !source.label.contains(it, ignoreCase = true) },
            "CAM".takeIf { source.isCam },
            "Failed".takeIf { failed },
        ).joinToString(" · ")
        PanelRow(source.label, detail, active && !failed, PanelChoice.Source(index))
    }
    val engine = if (ui.usingVlcFallback) "Use Media3 player" else "Use VLC player"
    add(PanelColumnUi(PanelColumn.SOURCE, "Source", sourceRows + PanelRow(engine, "", false, PanelChoice.SwitchEngine)))

    if (speedAvailable(kind, ui)) {
        val rows = PLAYBACK_SPEEDS.map { speed ->
            val label = if (speed == 1f) "Normal" else "${speed.toString().removeSuffix(".0")}×"
            PanelRow(label, "", speed == ui.speed, PanelChoice.Speed(speed))
        }
        add(PanelColumnUi(PanelColumn.SPEED, "Speed", rows))
    }

    if (pictureSizeMatters(ui.videoAspect)) {
        val rows = PictureSize.entries.map { PanelRow(it.label, "", it == ui.pictureSize, PanelChoice.Picture(it)) }
        add(PanelColumnUi(PanelColumn.PICTURE_SIZE, "Picture size", rows))
    }

    add(
        PanelColumnUi(
            PanelColumn.SLEEP_TIMER,
            "Sleep timer",
            SleepOption.entries
                .filter { it != SleepOption.END || canSleepToEnd }
                .map { PanelRow(it.label, "", it == sleep, PanelChoice.Sleep(it)) },
        ),
    )
}

/** One subtitle language, however many files it comes in. [versions] is never empty and starts with the best one. */
private class SubtitleLanguage(val name: String, val inVideo: Boolean, val versions: List<PanelRow>)

private val VLC_LANGUAGE = Regex("\\[([^]]+)]")

private fun TrackOption.languageLabel(): String {
    val first = label.split(" · ").first()
    return language.ifBlank { VLC_LANGUAGE.find(first)?.groupValues?.get(1) ?: first }
}

/** The video's own languages come first and never move, so a finished search only adds rows below. */
private fun subtitleLanguages(ui: PlayerUiState, offersOnline: Boolean): List<SubtitleLanguage> {
    val showingOnline = ui.activeExternalFileId.takeIf { ui.subtitlesEnabled }
    // An attached online subtitle shows up as a track too; it is listed once, as the search result
    val own = ui.subtitleTracks
        .filter { track -> ui.externalSubtitleLabel.let { it == null || !track.label.startsWith(it) } }
        .groupBy { it.languageLabel() }
    val online = if (offersOnline) ui.externalSubtitles.groupBy { languageName(it.language).ifBlank { "Other" } } else emptyMap()
    return (own.keys + online.keys).map { name ->
        val inVideo = own[name].orEmpty().sortedBy { " · Forced" in it.label }.map { track ->
            val parts = track.label.split(" · ")
            PanelRow(
                label = parts.first().takeIf { it != name && VLC_LANGUAGE !in it } ?: "In this video",
                detail = parts.drop(1).firstOrNull { it == "Forced" || it == "CC" }.orEmpty(),
                selected = ui.subtitlesEnabled && showingOnline == null && track.isSelected,
                choice = PanelChoice.Subtitle(track.groupIndex, track.trackIndex),
            )
        }
        val found = online[name].orEmpty().map { result ->
            PanelRow(
                label = result.releaseName.ifBlank { result.fileName },
                detail = if (result.hearingImpaired) "CC" else "",
                selected = result.fileId == showingOnline,
                choice = PanelChoice.External(result),
            )
        }
        SubtitleLanguage(name, inVideo.isNotEmpty(), inVideo + found)
    }
}
