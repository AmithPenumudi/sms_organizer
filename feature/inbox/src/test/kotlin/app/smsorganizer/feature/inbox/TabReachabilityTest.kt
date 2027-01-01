package app.smsorganizer.feature.inbox

import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.model.Category
import app.smsorganizer.feature.inbox.components.InboxTabs
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * **TC-UI-18** (step 2.39): at the largest font every tab is still **reachable**, because the
 * strip scrolls.
 *
 * **This asserts reachability and deliberately not fit.** Three labels and their counts need
 * about 630 dp at font scale 2 — Personal 166, Transactions 228, Promotions 228, measured — and
 * a phone is 320 dp wide, so they cannot all be on screen at once and no layout makes them. That
 * is why step 2.2b chose a scrolling strip: the owner's rule was that a tab a scroll away is a
 * better failure than a word broken in half.
 *
 * So the thing worth guarding is not a width but **that the scroll is still there**. The
 * measurement is what makes it worth guarding: the strip is load-bearing at a large font, and if
 * someone swapped `PrimaryScrollableTabRow` for a fixed `TabRow` the three labels would silently
 * become two and a half crushed ones. Nothing in the suite caught that before this test — the
 * mutant for it is exactly that swap.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w320dp-h470dp")
class TabReachabilityTest {
    @get:Rule
    val compose = createComposeRule()

    private val chosen = mutableListOf<Category>()

    @Test
    @Config(fontScale = 2f)
    fun `every tab is reachable at the largest font -- TC-UI-18`() {
        show()

        // Including the last one, which at this scale starts beyond the right edge.
        Category.entries.forEach { category ->
            compose.onNodeWithTag(InboxTestTags.tab(category)).performScrollTo().assertIsDisplayed()
        }
    }

    @Test
    @Config(fontScale = 2f)
    fun `the tab beyond the edge can be scrolled to and chosen -- TC-UI-18`() {
        show()

        compose
            .onNodeWithTag(InboxTestTags.tab(Category.PROMOTIONAL))
            .performScrollTo()
            .assertHasClickAction()
            .performClick()

        assertThat(chosen).containsExactly(Category.PROMOTIONAL)
    }

    @Test
    fun `the same holds at the default font, where they already fit -- TC-UI-18`() {
        show()

        Category.entries.forEach { category ->
            compose.onNodeWithTag(InboxTestTags.tab(category)).performScrollTo().assertIsDisplayed()
        }
    }

    private fun show() {
        compose.setContent {
            SmsOrganizerTheme(dynamicColor = false) {
                InboxTabs(
                    state =
                        InboxUiState(
                            tab = Category.PERSONAL,
                            unreadByTab =
                                mapOf(
                                    Category.PERSONAL to 2,
                                    Category.TRANSACTIONAL to 14,
                                    Category.PROMOTIONAL to 120,
                                ),
                        ),
                    onSelect = { chosen += it },
                )
            }
        }
        compose.waitForIdle()
    }
}
