package app.smsorganizer.feature.conversation

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.model.ContactTarget
import app.smsorganizer.feature.conversation.components.ConversationTopBar
import app.smsorganizer.feature.conversation.components.ThreadOrganise
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * **TC-UI-17** (step 2.37): the overflow's *sender* header is drawn when, and only when, the
 * sender group has something in it.
 *
 * The header exists so that nobody blocks a sender thinking they archived a thread (docs/02
 * §4.4), and a header is a promise about the items beneath it. It used to be drawn on
 * `organise != null` — the condition for the group *above* it — so it got the promise wrong in
 * both directions, and both directions are tested here.
 *
 * This drives `ConversationTopBar` directly rather than the whole route: what is under test is
 * one predicate, and a ViewModel between the test and that predicate would only add ways for
 * the test to pass for the wrong reason.
 */
@RunWith(RobolectricTestRunner::class)
class ScopeHeaderTest {
    @get:Rule
    val compose = createComposeRule()

    private val organise =
        ThreadOrganise(isPinned = false, onPin = {}, isMuted = false, onMute = {}, onArchive = {})

    @Test
    fun `a thread with nothing to do to its sender draws no sender header -- TC-UI-17`() {
        showMenu(canBlockSender = false, contactTarget = null, why = null, organise = organise)

        // The conversation group is there...
        compose.onNodeWithTag(ConversationTestTags.PIN).assertIsDisplayed()
        // ...and the sender header is not, because nothing would be under it.
        compose.onNodeWithText(SENDER_HEADER).assertDoesNotExist()
    }

    @Test
    fun `a thread with a sender item draws the sender header -- TC-UI-17`() {
        showMenu(canBlockSender = true, contactTarget = null, why = null, organise = organise)

        compose.onNodeWithText(SENDER_HEADER).assertIsDisplayed()
        compose.onNodeWithTag(ConversationTestTags.BLOCK_SENDER).assertIsDisplayed()
    }

    /**
     * The other direction, and the one the old predicate also failed: a thread with sender items
     * but no organise block showed Block with no header saying what it acts on — which is the
     * exact confusion the header was added to prevent.
     */
    @Test
    fun `sender items with no conversation group still get their header -- TC-UI-17`() {
        showMenu(canBlockSender = true, contactTarget = null, why = null, organise = null)

        compose.onNodeWithText(SENDER_HEADER).assertIsDisplayed()
        compose.onNodeWithTag(ConversationTestTags.BLOCK_SENDER).assertIsDisplayed()
        // No conversation group, so no conversation header either.
        compose.onNodeWithText(CONVERSATION_HEADER).assertDoesNotExist()
    }

    @Test
    fun `the why-category item alone is enough to earn the header -- TC-UI-17`() {
        showMenu(canBlockSender = false, contactTarget = null, why = {}, organise = organise)

        compose.onNodeWithText(SENDER_HEADER).assertIsDisplayed()
    }

    @Test
    fun `a saved contact alone is enough to earn the header -- TC-UI-17`() {
        showMenu(
            canBlockSender = false,
            contactTarget = ContactTarget.Unsaved("+919876500000"),
            why = null,
            organise = organise,
        )

        compose.onNodeWithText(SENDER_HEADER).assertIsDisplayed()
    }

    @Test
    fun `a thread acts on one conversation, so its own header is the singular -- TC-UI-17`() {
        showMenu(canBlockSender = true, contactTarget = null, why = null, organise = organise)

        compose.onNodeWithText(CONVERSATION_HEADER).assertIsDisplayed()
    }

    private fun showMenu(
        canBlockSender: Boolean,
        contactTarget: ContactTarget?,
        why: (() -> Unit)?,
        organise: ThreadOrganise?,
    ) {
        setContent {
            ConversationTopBar(
                title = "Sakura",
                canBlockSender = canBlockSender,
                contactTarget = contactTarget,
                onBack = {},
                onBlockSender = {},
                onWhyThisCategory = why,
                organise = organise,
            )
        }
        compose.onNodeWithTag(ConversationTestTags.MENU).performClick()
        compose.waitForIdle()
    }

    private fun setContent(content: @Composable () -> Unit) {
        compose.setContent { SmsOrganizerTheme(dynamicColor = false) { content() } }
    }

    private companion object {
        /**
         * The words themselves, not the resource. These tests are about *which* header appears,
         * and resolving the same resource the screen resolves would make the assertion agree
         * with the screen however either of them changed.
         */
        const val SENDER_HEADER = "All messages from this sender"
        const val CONVERSATION_HEADER = "This conversation"
    }
}
