package app.smsorganizer.feature.search

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.designsystem.testing.captureWhenDrawn
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.model.SearchResult
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * TC-UI-05 (docs/07 §3.12) for the search screen: light, dark, font scale 2.0
 * and the empty field, against baselines committed next to this test.
 *
 * Font scale 2.0 is where this screen breaks first, and in its own way: the
 * field shares the bar with two icon buttons, and each result is a name, two
 * lines of message and a time on one row.
 *
 * Dynamic colour is off, or the baseline would depend on the wallpaper of the
 * machine that recorded it. The clock is fixed for the reason the inbox's is:
 * a row shows a time, and a baseline recorded at 17:00 would differ from a run
 * at midnight.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SearchScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun resultsInLightTheme() = capture("search_light") { Search(darkTheme = false) }

    @Test
    fun resultsInDarkTheme() = capture("search_dark") { Search(darkTheme = true) }

    @Test
    fun resultsAtDoubleFontScale() =
        capture("search_font_scale_2") {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = density.density, fontScale = 2f),
            ) {
                Search(darkTheme = false)
            }
        }

    /** What the user sees having tapped the magnifying glass, before typing. */
    @Test
    fun anEmptyField() = capture("search_prompt") { Search(darkTheme = false, state = SearchUiState()) }

    @Composable
    private fun Search(
        darkTheme: Boolean,
        state: SearchUiState = SEEDED,
    ) {
        SmsOrganizerTheme(darkTheme = darkTheme, dynamicColor = false) {
            SearchScreen(
                state = state,
                onQueryChange = {},
                onOpenResult = {},
                onBack = {},
                now = NOW,
            )
        }
    }

    private fun capture(
        name: String,
        content: @Composable () -> Unit,
    ) {
        compose.setContent(content)
        compose.captureWhenDrawn(compose.onRoot(), "src/test/screenshots/$name.png")
    }

    private companion object {
        /** 4 December 2026, 17:00 UTC. */
        const val NOW = 1_796_490_000_000L

        /**
         * Three matches of the shapes this list has to hold: a saved contact, a
         * photo message whose words came out of its part table, and a DLT
         * sender whose message is four lines of a bank statement -- which is
         * what the two-line limit exists for. All synthetic (CLAUDE.md).
         */
        val SEEDED =
            SearchUiState(
                query = "keys",
                searched = "keys",
                results =
                    listOf(
                        SearchResult(
                            threadId = 1,
                            ref = MessageRef(id = 12, kind = MessageKind.SMS),
                            displayName = "Sakura",
                            body = "The keys are with the guard",
                            timestamp = NOW - 26_340_000L,
                        ),
                        SearchResult(
                            threadId = 2,
                            ref = MessageRef(id = 12, kind = MessageKind.MMS),
                            displayName = "+919876500001",
                            body = "Here are the keys to the flat",
                            timestamp = NOW - 3 * 60 * 60 * 1_000L,
                        ),
                        SearchResult(
                            threadId = 3,
                            ref = MessageRef(id = 404, kind = MessageKind.SMS),
                            displayName = "AX-HDFCBK-T",
                            body =
                                "Rs.2,499.00 debited from a/c XX1234 on 04-12-26 to a merchant. " +
                                    "Not you? Report it in the app or call 1800 000 0000. " +
                                    "Keys to your account are never asked for by SMS.",
                            timestamp = NOW - 4 * 24 * 60 * 60 * 1_000L,
                        ),
                    ),
            )
    }
}
