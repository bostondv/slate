package com.slate.tv.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.relocation.BringIntoViewResponder
import androidx.compose.foundation.relocation.bringIntoViewResponder
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.slate.tv.domain.PersonModel
import com.slate.tv.domain.PersonRole
import com.slate.tv.ui.components.holdsSideways
import com.slate.tv.ui.components.RowScroll
import com.slate.tv.ui.components.GroupHeading
import com.slate.tv.ui.components.SizedImage
import com.slate.tv.ui.components.SlateFocusableCard
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme

/** One person on the cast shelf, however many parts they had in making the title. */
internal data class CastFace(val personId: Int, val name: String, val photoUrl: String, val line: String)

private val FaceWidth = 104.dp

/** Billing order as given (cast, then directors or creators), each person once: "Director · Paul". */
internal fun castFaces(people: List<PersonModel>): List<CastFace> =
    people.groupBy { it.personId }.values.map { parts ->
        val words = parts.sortedByDescending { it.role }.map { part ->
            when (part.role) {
                PersonRole.DIRECTOR -> "Director"
                PersonRole.CREATOR -> "Creator"
                PersonRole.CAST -> part.character
            }
        }
        val first = parts.first()
        CastFace(first.personId, first.name, first.photoUrl, words.filter { it.isNotBlank() }.distinct().joinToString(" · "))
    }

/** "Mary Jane Watson" -> "MW". */
internal fun initials(name: String): String {
    val words = name.split(' ').filter { it.isNotBlank() }
    return listOfNotNull(words.firstOrNull(), words.drop(1).lastOrNull())
        .joinToString("") { String(Character.toChars(it.codePointAt(0))).uppercase() }
}

/** A portrait, or the person's initials on a plain card when there is none. */
@Composable
internal fun PersonPhoto(name: String, photoUrl: String, modifier: Modifier = Modifier) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Text(text = initials(name), style = SlateTheme.typography.screenTitle, color = SlateTheme.colors.inkMuted)
        if (photoUrl.isNotBlank()) {
            SizedImage(url = photoUrl, widthPx = 192, heightPx = 288, modifier = Modifier.fillMaxSize())
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun CastShelf(
    faces: List<CastFace>,
    onOpen: (personId: Int) -> Unit,
    rowState: LazyListState,
    /** The face to give focus back to after its page is closed. */
    restoreId: Int?,
    restoreRequester: FocusRequester,
    startPadding: Dp,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    var shelfSize by remember { mutableStateOf(IntSize.Zero) }
    val margin = with(LocalDensity.current) { SlateSize.edgeTop.toPx() }
    // A focused face asks for the whole shelf, so its heading comes into view with it (as ShelfRowSection does)
    val wholeShelf = remember(margin) {
        object : BringIntoViewResponder {
            override fun calculateRectForParent(localRect: Rect): Rect =
                Rect(localRect.left, -margin, localRect.right, shelfSize.height.toFloat())

            override suspend fun bringChildIntoView(localRect: () -> Rect?) = Unit
        }
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .bringIntoViewResponder(wholeShelf)
            .onSizeChanged { shelfSize = it }
            .holdsSideways(),
    ) {
        GroupHeading(title = "Cast", modifier = Modifier.padding(start = startPadding))
        RowScroll { LazyRow(
            state = rowState,
            contentPadding = PaddingValues(
                start = startPadding,
                end = SlateSize.edgeEnd,
                top = SlateSpace.s10,
                bottom = SlateSpace.s8,
            ),
            horizontalArrangement = Arrangement.spacedBy(SlateSize.posterGap),
        ) {
            items(faces, key = { it.personId }, contentType = { "face" }) { face ->
                Column(modifier = Modifier.width(FaceWidth)) {
                    SlateFocusableCard(
                        onClick = { onOpen(face.personId) },
                        containerColor = colors.cardElevated,
                        modifier = (if (face.personId == restoreId) Modifier.focusRequester(restoreRequester) else Modifier)
                            .fillMaxWidth()
                            .aspectRatio(2f / 3f),
                    ) {
                        PersonPhoto(face.name, face.photoUrl, Modifier.fillMaxSize())
                    }
                    Text(
                        text = face.name,
                        style = SlateTheme.typography.cardTitle,
                        color = colors.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = SlateSpace.s10),
                    )
                    Text(
                        text = face.line,
                        style = SlateTheme.typography.metaTabular,
                        color = colors.inkMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        } }
    }
}
