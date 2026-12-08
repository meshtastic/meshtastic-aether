package org.meshtastic.aether.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import org.meshtastic.aether.music.MusicGenre
import org.meshtastic.aether.theme.AmbientTheme
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class GenreListUiTest {
    private val ambient = TestGenre("ambient")
    private val dub = TestGenre("dub", experimental = true)

    @Test
    fun `the list marks the chosen genre and a tap picks another`() = runComposeUiTest {
        var picked: MusicGenre? = null
        setContent { AmbientTheme { GenreRows(listOf(ambient, dub), ambient) { picked = it } } }
        onNodeWithText("Experimental").assertExists()
        onNodeWithText("Ambient").assertExists()
        onNodeWithText("The dub test genre").assertExists()
        onNodeWithText("Ambient").assertIsSelected()
        onNodeWithText("Dub").assertIsNotSelected().performClick()
        assertEquals("dub", picked?.id)
    }

    @Test
    fun `no experimental heading when every genre is finished`() = runComposeUiTest {
        setContent { AmbientTheme { GenreRows(listOf(ambient, TestGenre("drone")), ambient) {} } }
        onNodeWithText("Experimental").assertDoesNotExist()
    }

    @Test
    fun `the genre button shows only while there is a choice and opens the list`() = runComposeUiTest {
        val alone = Controls(genres = listOf(ambient))
        val two = Controls(genre = ambient, genres = listOf(ambient, dub))
        var controls by mutableStateOf(alone)
        setContent { AmbientTheme { GenreButton(controls, tooltips = false) } }
        onNodeWithContentDescription("Genre").assertDoesNotExist()
        controls = two
        onNodeWithContentDescription("Genre").performClick()
        onNodeWithText("Dub").performClick()
        assertEquals("dub", two.genre.id)
        assertEquals(false, two.genreListOpen)
    }

    // Regression: a list taller than the room above its button ran off the window, so on a TV the D-pad focused rows
    // that never came into view, Fireplace among them.
    @Test
    fun `a list taller than the room above its button scrolls the last row into view when it takes focus`() =
        runComposeUiTest {
            val genres = (1..12).map { TestGenre("g$it") }
            val controls = Controls(genre = genres.first(), genres = genres)
            setContent {
                AmbientTheme {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                        GenreButton(controls, tooltips = false)
                    }
                }
            }
            onNodeWithContentDescription("Genre").performClick()
            waitForIdle()
            onNodeWithText("G12").requestFocus()
            waitForIdle()
            onNodeWithText("G12").assertIsFocused().assertIsDisplayed()
        }
}
