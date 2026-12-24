package com.slate.tv.ui.components

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.slate.tv.domain.ShelfRowModel

/**
 * Shelves that don't move under the viewer. A background update can reorder rows and drop titles, which
 * would take away the focused card. While focus is on a card, only the cards already shown are refreshed;
 * the new shelves wait until focus leaves. A reload the viewer caused, such as coming back from the player,
 * shows at once.
 */
@Stable
class SteadyRows(initial: List<ShelfRowModel>? = null) {
    var rows by mutableStateOf(initial)
        private set
    private var waiting: List<ShelfRowModel>? = null
    private var onCards = false
    private var shownNonce: Int? = null

    fun update(latest: List<ShelfRowModel>, nonce: Int) {
        val current = rows
        val background = shownNonce == null || shownNonce == nonce
        shownNonce = nonce
        if (onCards && background && !current.isNullOrEmpty() && latest.isNotEmpty()) {
            rows = current.refreshedFrom(latest)
            waiting = latest
        } else {
            rows = latest
            waiting = null
        }
    }

    fun onCardsFocusChanged(focused: Boolean) {
        onCards = focused
        if (!focused) {
            waiting?.let { rows = it }
            waiting = null
        }
    }

    private fun List<ShelfRowModel>.refreshedFrom(latest: List<ShelfRowModel>): List<ShelfRowModel> {
        val latestById = latest.associateBy { it.id }
        return map { row ->
            val fresh = latestById[row.id] ?: return@map row
            val vod = fresh.vodItems.associateBy { it.itemKey }
            val live = fresh.liveItems.associateBy { it.channelKey }
            row.copy(
                vodItems = row.vodItems.map { vod[it.itemKey] ?: it },
                liveItems = row.liveItems.map { live[it.channelKey] ?: it },
            )
        }
    }
}
