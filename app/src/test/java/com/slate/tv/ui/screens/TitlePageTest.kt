package com.slate.tv.ui.screens

import android.app.Application
import androidx.compose.ui.input.key.Key
import com.slate.tv.domain.PersonKey
import com.slate.tv.domain.PersonModel
import com.slate.tv.domain.PersonRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class TitlePageTest {

    @Test
    fun `someone who directs and acts is one face with both`() {
        val faces = castFaces(
            listOf(
                PersonModel(1, "Ada Byron", "", PersonRole.CAST, "Ann"),
                PersonModel(2, "Grace Hopper", "", PersonRole.CAST),
                PersonModel(1, "Ada Byron", "", PersonRole.DIRECTOR),
                PersonModel(3, "Alan Turing", "", PersonRole.CREATOR),
            ),
        )
        assertEquals(listOf(1, 2, 3), faces.map { it.personId })
        assertEquals(listOf("Director · Ann", "", "Creator"), faces.map { it.line })
    }

    @Test
    fun initialsOfAName() {
        assertEquals("MW", initials("Mary Jane  Watson"))
        assertEquals("C", initials("cher"))
        assertEquals("", initials(" "))
    }

    @Test
    fun `a person's place on the Detail stack is not a title's`() {
        assertEquals(12, PersonKey.personId(PersonKey.of(12)))
        assertNull(PersonKey.personId("MOVIE:tmdb:12"))
        assertNull(PersonKey.personId(null))
    }

    @Test
    fun `a coming title names the day in English`() {
        val today = LocalDate.of(2026, 12, 18)
        assertEquals("Coming Friday, December 18, 2026", comingLine("2026-12-18", today))
        assertEquals("Not in your playlist yet", comingLine("2026-12-17", today))
        assertEquals("Coming soon", comingLine("soon", today))
    }

    @Test
    fun `only a YouTube video id goes into the trailer page`() {
        assertTrue(trailerPage("1bq0qff4iF8")!!.contains("videoId:'1bq0qff4iF8'"))
        assertTrue(trailerPage("1bq0qff4iF8")!!.contains("origin:'https://com.slate.tv'"))
        assertTrue(!trailerPage("1bq0qff4iF8")!!.contains("cc_load_policy"))
        assertTrue(trailerPage("1bq0qff4iF8", captions = true)!!.contains("cc_load_policy:1"))
        assertNull(trailerPage(""))
        assertNull(trailerPage("x'});alert(1)//"))
    }

    @Test
    fun `remote keys drive the player`() {
        assertEquals("toggle()", trailerCommand(Key.DirectionCenter))
        assertEquals("skip(-10)", trailerCommand(Key.DirectionLeft))
        assertEquals("skip(10)", trailerCommand(Key.MediaFastForward))
        assertNull(trailerCommand(Key.Back))
    }
}
