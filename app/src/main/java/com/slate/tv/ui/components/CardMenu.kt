package com.slate.tv.ui.components

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.slate.tv.data.download.DownloadChoice
import com.slate.tv.data.download.nextUnwatched
import com.slate.tv.domain.MediaCardModel
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.domain.TitleState
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.launch

/** One row of an [ActionMenu]. [checked] ticks a choice that is on; [locked] marks one that needs Premium. */
data class MenuAction(
    val label: String,
    val checked: Boolean = false,
    val locked: Boolean = false,
    val onChoose: () -> Unit,
)

/**
 * The held-OK menu: the name of the thing over plain rows, in the bottom panel. It opens while OK is still
 * down, so it ignores that press until a new one starts.
 */
@Composable
fun ActionMenu(title: String, actions: List<MenuAction>, onDismiss: () -> Unit) {
    val first = remember { FocusRequester() }
    var pressed by remember { mutableStateOf(false) }
    RequestFocusOnce(first, title)
    // The menu's rows must not become the place focus returns to
    CompositionLocalProvider(LocalFocusMemory provides null) {
        SlateBottomPanel(
            onDismiss = onDismiss,
            modifier = Modifier.onPreviewKeyEvent { event ->
                val select = event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter
                if (select && event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) pressed = true
                select && !pressed
            },
        ) {
            Column(modifier = Modifier.offset(x = -SlateSpace.s14).widthIn(max = 420.dp).focusGroup()) {
                Text(
                    text = title,
                    style = SlateTheme.typography.rowHeading,
                    color = SlateTheme.colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = SlateSpace.s14, bottom = SlateSpace.s8),
                )
                // Room for ticks only when something has one
                val ticks = actions.any { it.checked }
                actions.forEachIndexed { index, action ->
                    SlateRow(
                        label = action.label,
                        checked = action.checked.takeIf { ticks },
                        locked = action.locked,
                        onClick = action.onChoose,
                        modifier = if (index == 0) Modifier.focusRequester(first) else Modifier,
                    )
                }
            }
        }
    }
}

/** What kind of shelf a card is on, which decides what its menu offers. */
enum class CardShelf { CONTINUE, SAVED, HISTORY, REMINDED, OTHER }

/** [onlyCard]: the shelf goes away if this card leaves it. */
data class CardMenuTarget(val card: MediaCardModel, val shelf: CardShelf, val onlyCard: Boolean)

/** Cards ask here for their menu; one [CardMenuHost] over the shell shows it. */
@Stable
class CardMenuController {
    var requested by mutableStateOf<CardMenuTarget?>(null)
        private set
    /** True while the menu is on screen and owns focus. */
    var isShowing by mutableStateOf(false)
        internal set

    fun open(card: MediaCardModel, shelf: CardShelf = CardShelf.OTHER, onlyCard: Boolean = false) {
        requested = CardMenuTarget(card, shelf, onlyCard)
    }

    fun close() {
        requested = null
        isShowing = false
    }
}

val LocalCardMenu = staticCompositionLocalOf<CardMenuController?> { null }

@Composable
fun CardMenuHost(
    controller: CardMenuController,
    repository: SlateRepositoryContract,
    /** Where focus is remembered on the screen the card is on. */
    focusMemory: FocusMemory,
    onOpen: (String) -> Unit,
    onPlay: (String) -> Unit,
    /** Something a screen lists has changed. */
    onChanged: () -> Unit,
    /** How the rows are shown: the TV's bottom panel, or a sheet on touch. */
    menu: @Composable (title: String, actions: List<MenuAction>, onDismiss: () -> Unit) -> Unit = { t, a, d -> ActionMenu(t, a, d) },
) {
    // Outlives the menu: what was chosen is carried out after it has closed
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val target = controller.requested ?: return
    val restoreFocus = remember(target) { focusMemory.bookmark() }
    // Read before showing, so no row appears or changes under the viewer's thumb
    var loaded by remember { mutableStateOf<Pair<CardMenuTarget, TitleState?>?>(null) }
    LaunchedEffect(target) {
        loaded = target to repository.getTitleState(target.card.itemKey)
        controller.isShowing = true
    }
    val title = (loaded?.takeIf { it.first === target } ?: return).second
    val key = target.card.itemKey
    val downloads = LocalDownloads.current
    // Taken as the menu opens, so no row changes under the viewer's thumb
    val downloadRows = remember(loaded) { downloads?.rowsFor(key).orEmpty() }

    fun close(leaves: Boolean, then: suspend () -> Unit = {}) {
        controller.close()
        scope.launch {
            withFrameNanos { }
            restoreFocus()
            // Its shelf is about to go: move to the one below or above first
            if (leaves && target.onlyCard && !focusManager.moveFocus(FocusDirection.Down)) {
                focusManager.moveFocus(FocusDirection.Up)
            }
            then()
        }
    }

    fun change(leaves: Boolean = false, reload: Boolean = true, write: suspend () -> Unit) = close(leaves) {
        write()
        if (reload) onChanged()
    }

    val actions = cardActions(
        target = target,
        state = title,
        open = { controller.close(); onOpen(key) },
        play = { controller.close(); onPlay(key) },
        remove = { change(leaves = true) { repository.removeFromContinueWatching(key) } },
        setWatched = { watched, leaves ->
            val episode = title?.resumeEpisode.takeIf { target.shelf == CardShelf.CONTINUE }
            change(leaves) { repository.setWatched(key, episode, watched) }
        },
        toggleSaved = { mediaType ->
            change(leaves = target.shelf == CardShelf.SAVED && title?.isSaved == true) {
                repository.toggleSaved(key, mediaType)
            }
        },
        toggleReminder = {
            change(leaves = target.shelf == CardShelf.REMINDED) { repository.toggleReminder(key) }
        },
        // A thumbs up changes nothing on screen, so shelves stay as they are
        vote = { mediaType, vote -> change(reload = vote < 0) { repository.setVote(key, mediaType, vote) } },
    )
    val downloadActions = if (downloads == null || title == null || title.isUpcoming) {
        emptyList()
    } else if (title.mediaType == MediaType.MOVIE) {
        downloads.choices(downloadRows.firstOrNull()).map { choice ->
            MenuAction(choice.label, locked = downloads.locked(choice)) { close(leaves = false) { downloads.perform(choice, key) } }
        }
    } else {
        // A series tile manages its episodes together, and can take the next few
        val next = MenuAction("Download next 3 unwatched", locked = !downloads.premium) {
            close(leaves = false) {
                val episodes = nextUnwatched(repository.getSeriesEpisodes(key), title.resumeEpisode?.episodeId.orEmpty())
                downloads.download(key, episodes)
            }
        }.takeIf { downloads.premium || downloads.canOffer }
        listOfNotNull(next) + downloadRows.flatMap { downloads.choices(it) }.distinct()
            .filter { it != DownloadChoice.DOWNLOAD }
            .sortedBy { it.ordinal }
            .map { choice ->
                MenuAction(choice.label, locked = downloads.locked(choice)) {
                    close(leaves = false) { downloads.performOnAll(choice, key) }
                }
            }
    }
    menu(target.card.title, actions + downloadActions) { close(leaves = false) }
}

/** The rows for a card. [state] is null for a title Slate can no longer find. */
internal fun cardActions(
    target: CardMenuTarget,
    state: TitleState?,
    open: () -> Unit,
    play: () -> Unit,
    remove: () -> Unit,
    setWatched: (watched: Boolean, leaves: Boolean) -> Unit,
    toggleSaved: (MediaType) -> Unit,
    vote: (MediaType, Int) -> Unit,
    toggleReminder: () -> Unit,
): List<MenuAction> {
    if (target.shelf == CardShelf.CONTINUE) {
        return listOfNotNull(
            MenuAction("Open", onChoose = open),
            state?.takeUnless { it.isUpcoming }?.let { s -> MenuAction("Mark as watched") { setWatched(true, s.mediaType == MediaType.MOVIE) } },
            MenuAction("Remove from Continue Watching", onChoose = remove),
        )
    }
    if (state == null) return listOf(MenuAction("Open", onChoose = open))
    val type = state.mediaType
    val remind = when {
        target.shelf == CardShelf.REMINDED -> MenuAction("Dismiss reminder", onChoose = toggleReminder)
        state.canRemind || state.isReminded -> MenuAction(
            if (state.isReminded) "Reminder set" else "Remind me",
            checked = state.isReminded,
            onChoose = toggleReminder,
        )
        else -> null
    }
    val save = MenuAction(if (state.isSaved) "Saved" else "Save", checked = state.isSaved) { toggleSaved(type) }
    // First for a title with nothing to play, so it is one press away
    if (state.isUpcoming) return listOfNotNull(remind, MenuAction("Open", onChoose = open), save)
    return listOfNotNull(
        MenuAction(if (state.canResume) "Resume" else "Play", onChoose = play),
        remind,
        save,
        MenuAction(if (state.isWatched) "Mark as not watched" else "Mark as watched") {
            setWatched(!state.isWatched, state.isWatched && target.shelf == CardShelf.HISTORY)
        },
        MenuAction("Thumbs up", checked = state.vote > 0) { vote(type, if (state.vote > 0) 0 else 1) },
        MenuAction("Thumbs down", checked = state.vote < 0) { vote(type, if (state.vote < 0) 0 else -1) },
    )
}

/**
 * Keeps focus in a shelf when a reload takes away the card that had it (removed, hidden, unsaved): the card
 * that took its place gets it.
 */
@Stable
class ShelfFocusKeeper {
    private val requester = FocusRequester()
    private var keys: List<String> = emptyList()
    private var focused: String? = null
    var heir by mutableStateOf<String?>(null)
        private set

    fun update(latest: List<String>) {
        if (latest == keys) return
        val held = focused
        if (held != null && held !in latest && held in keys && latest.isNotEmpty()) {
            heir = latest[keys.indexOf(held).coerceAtMost(latest.lastIndex)]
        }
        keys = latest
    }

    fun onCardFocused(key: String) {
        focused = key
    }

    fun onShelfLostFocus() {
        focused = null
    }

    fun modifier(key: String): Modifier = if (key == heir) Modifier.focusRequester(requester) else Modifier

    suspend fun handOver() {
        if (heir == null) return
        repeat(6) {
            withFrameNanos { }
            if (runCatching { requester.requestFocus() }.isSuccess) {
                heir = null
                return
            }
        }
        heir = null
    }
}

@Composable
fun rememberShelfFocusKeeper(keys: List<String>): ShelfFocusKeeper {
    val keeper = remember { ShelfFocusKeeper() }
    // Noted while the old card still has focus, before the new list is applied
    keeper.update(keys)
    LaunchedEffect(keeper.heir) { keeper.handOver() }
    return keeper
}
