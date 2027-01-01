package app.smsorganizer.feature.inbox

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.model.Category
import app.smsorganizer.feature.inbox.components.SelectionTopBar
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * **TC-SEL-05** (step 2.37): the selection menu's scope headers say how many conversations they
 * act on.
 *
 * Both headers were fixed singulars, so a user with three rows selected read "This conversation"
 * over a Pin that would pin all three — the header saying the opposite of what the item does,
 * which is the one thing a scope header exists to prevent (docs/02 §4.4). The bar's *title*
 * already pluralised correctly; only the menu below it did not, which is why this was visible
 * to nobody until someone opened the menu with more than one row selected.
 *
 * The expected words are written out rather than resolved from the same resource the screen
 * resolves: a test that asked the resource for "whatever the screen will say" would agree with
 * the screen whatever either of them did.
 */
@RunWith(RobolectricTestRunner::class)
class SelectionScopeTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `one conversation selected reads as the singular -- TC-SEL-05`() {
        showMenu(count = 1)

        compose.onNodeWithText("This conversation").assertIsDisplayed()
        compose.onNodeWithText("All messages from this sender").assertIsDisplayed()
    }

    @Test
    fun `three conversations selected read as the plural, with the count -- TC-SEL-05`() {
        showMenu(count = 3)

        compose.onNodeWithText("These 3 conversations").assertIsDisplayed()
        compose.onNodeWithText("This conversation").assertDoesNotExist()
    }

    @Test
    fun `two conversations selected say senders, without inventing a count -- TC-SEL-05`() {
        showMenu(count = 2)

        // Not "these 2 senders": the selection counts conversations, and two of them can share
        // one sender, so the plural changes the wording and leaves the number out.
        compose.onNodeWithText("All messages from these senders").assertIsDisplayed()
        compose.onNodeWithText("All messages from this sender").assertDoesNotExist()
    }

    @Test
    fun `the count in the header is the selection, not a constant -- TC-SEL-05`() {
        showMenu(count = 7)

        compose.onNodeWithText("These 7 conversations").assertIsDisplayed()
    }

    private fun showMenu(count: Int) {
        compose.setContent {
            SmsOrganizerTheme(dynamicColor = false) {
                SelectionTopBar(
                    count = count,
                    onClearSelection = {},
                    onDeleteSelected = {},
                    onMarkSelectedRead = {},
                    onArchiveSelected = {},
                    pinned = false,
                    onPinSelected = {},
                    muted = false,
                    onMuteSelected = {},
                    // Non-empty, or the sender group — and its header — is not drawn at all.
                    moveTargets = listOf(Category.PROMOTIONAL),
                    onMoveSelected = {},
                )
            }
        }
        compose.onNodeWithTag(InboxTestTags.SELECTION_MENU).performClick()
        compose.waitForIdle()
    }
}
