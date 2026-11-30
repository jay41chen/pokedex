package io.github.jay41chen.pokedex.ui.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.jay41chen.pokedex.domain.model.CaptureId
import io.github.jay41chen.pokedex.domain.model.CapturedPokemon
import io.github.jay41chen.pokedex.domain.model.PokemonCard
import io.github.jay41chen.pokedex.domain.model.PokemonId
import io.github.jay41chen.pokedex.ui.theme.PokedexTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PocketSectionTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun captured(n: Int, name: String = "Mon$n") = CapturedPokemon(
        captureId = CaptureId("c$n"),
        pokemon = PokemonCard(PokemonId(n), name, "https://example.invalid/$n.png"),
        capturedAtEpochMillis = n.toLong(),
    )

    private val initial = (1..10).map { captured(it) }
    private var pocket by mutableStateOf(initial)
    private var scrollToNewest by mutableStateOf(false)
    private var scrolledCount = 0

    private fun showAndScrollToEnd() {
        composeRule.setContent {
            PokedexTheme {
                PocketSection(
                    pocket = pocket,
                    onRelease = {},
                    onPokemonClick = {},
                    tileWidth = 120.dp,
                    scrollToNewest = scrollToNewest,
                    onScrolledToNewest = {
                        scrolledCount++
                        scrollToNewest = false
                    },
                )
            }
        }
        composeRule.onNode(hasScrollAction()).performScrollToIndex(9)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Mon10").assertIsDisplayed()
        composeRule.onNodeWithText("Mon1").assertIsNotDisplayed()
    }

    @Test
    fun U6a_newCaptureWithFlagScrollsBackToNewestAndClearsFlagOnce() {
        showAndScrollToEnd()

        composeRule.runOnIdle {
            pocket = listOf(captured(11, "Newbie")) + initial
            scrollToNewest = true
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Newbie").assertIsDisplayed()
        val left = composeRule.onNodeWithText("Newbie").getUnclippedBoundsInRoot().left
        assertTrue("Newbie card left edge should be on screen, was $left", left >= 0.dp)
        assertEquals(1, scrolledCount)
    }

    @Test
    fun U6b_headChangeWithoutFlagDoesNotScroll() {
        showAndScrollToEnd()

        composeRule.runOnIdle {
            pocket = initial.drop(1)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Mon10").assertIsDisplayed()
        assertEquals(0, scrolledCount)
    }
}
