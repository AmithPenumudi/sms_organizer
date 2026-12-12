package app.smsorganizer.feature.conversation

import android.content.Intent
import android.provider.ContactsContract
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.model.ContactTarget
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.time.ZoneId

/**
 * What the thread's sender overflow offers about the person it is with:
 * **TC-CONT-01** and **TC-CONT-02** (docs/07 §3.16), step 1.7c.
 *
 * Its own class rather than more of `ConversationScreenTest`, for the reason
 * `ConversationActionsTest` is one: detekt already calls that class too large,
 * and adding these to it made it fail. The split is also the right one -- that
 * class is about the thread, `ConversationActionsTest` is about one message,
 * and this is about the *sender*, which is what the overflow holds.
 *
 * **The intent is asserted, never launched for real.** Which extras ride on it
 * is settled in `ContactsAppTest`, next to the code that builds it; what is
 * added here is that the thread's own sender is the one that gets there, and
 * that the neighbouring item -- 1.6d's Block, one row away -- is not what was
 * tapped.
 *
 * Every address is synthetic (CLAUDE.md).
 */
@RunWith(RobolectricTestRunner::class)
class ConversationContactsTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `the sender menu offers to add an unsaved number to contacts`() {
        show(state(contactTarget = ContactTarget.Unsaved(NUMBER)))

        openMenu()

        compose.onNodeWithTag(ConversationTestTags.ADD_TO_CONTACTS).assertExists()
        // And not the other wording. One tag for both states would let this
        // pass whichever item was drawn, which is the difference the step is
        // about.
        compose.onAllNodesWithTag(ConversationTestTags.OPEN_CONTACT).assertCountEquals(0)
        // Beside Block, in one menu: this is a sender action and so is that
        // one. A second overflow for the second action would be two buttons
        // that look the same.
        compose.onNodeWithTag(ConversationTestTags.BLOCK_SENDER).assertExists()
    }

    @Test
    fun `the sender menu offers to open a contact that already exists`() {
        show(state(contactTarget = ContactTarget.Saved(LOOKUP_URI)))

        openMenu()

        compose.onNodeWithTag(ConversationTestTags.OPEN_CONTACT).assertExists()
        // Offering to *add* a number somebody is already saved under is how a
        // user ends up with two contacts for one person.
        compose.onAllNodesWithTag(ConversationTestTags.ADD_TO_CONTACTS).assertCountEquals(0)
    }

    /** TC-CONT-02: a DLT header is nobody's contact, and the menu still opens for Block. */
    @Test
    fun `a thread whose sender cannot be a contact offers neither`() {
        show(state(contactTarget = null))

        openMenu()

        compose.onAllNodesWithTag(ConversationTestTags.ADD_TO_CONTACTS).assertCountEquals(0)
        compose.onAllNodesWithTag(ConversationTestTags.OPEN_CONTACT).assertCountEquals(0)
        compose.onNodeWithTag(ConversationTestTags.BLOCK_SENDER).assertExists()
    }

    /**
     * The menu's condition is "either action" since this step, not Block alone.
     * A group thread cannot be blocked (1.6d's rule, untouched) and would not
     * normally be offered a contact either -- but the two conditions are
     * separate now, and a thread with one and not the other still has to get a
     * menu.
     */
    @Test
    fun `a thread that can only offer contacts still gets a menu`() {
        show(
            state(contactTarget = ContactTarget.Unsaved(NUMBER)).copy(
                messages = listOf(received(), received().copy(id = 2, address = "+919876500001")),
                senderNames = mapOf(NUMBER to "Sakura", "+919876500001" to "Ravi"),
            ),
        )

        openMenu()

        compose.onNodeWithTag(ConversationTestTags.ADD_TO_CONTACTS).assertExists()
        compose.onAllNodesWithTag(ConversationTestTags.BLOCK_SENDER).assertCountEquals(0)
    }

    @Test
    fun `tapping Add to contacts hands the number to the contacts app`() {
        val blocked = mutableListOf<Unit>()
        show(state(contactTarget = ContactTarget.Unsaved(NUMBER)), onBlockSender = { blocked += Unit })

        openMenu()
        compose.onNodeWithTag(ConversationTestTags.ADD_TO_CONTACTS).performClick()

        val started = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity
        assertThat(started.action).isEqualTo(ContactsContract.Intents.Insert.ACTION)
        assertThat(started.getStringExtra(ContactsContract.Intents.Insert.PHONE)).isEqualTo(NUMBER)
        // The item one row below hides every message a sender ever sends.
        assertThat(blocked).isEmpty()
    }

    @Test
    fun `tapping Open contact opens the contact the thread already has`() {
        show(state(contactTarget = ContactTarget.Saved(LOOKUP_URI)))

        openMenu()
        compose.onNodeWithTag(ConversationTestTags.OPEN_CONTACT).performClick()

        val started = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity
        assertThat(started.action).isEqualTo(Intent.ACTION_VIEW)
        assertThat(started.data.toString()).isEqualTo(LOOKUP_URI)
    }

    @Test
    fun `the menu closes behind the tap`() {
        show(state(contactTarget = ContactTarget.Unsaved(NUMBER)))

        openMenu()
        compose.onNodeWithTag(ConversationTestTags.ADD_TO_CONTACTS).performClick()

        // Or it is left hanging over the other app's screen (step 1.6c's rule).
        compose.onAllNodesWithTag(ConversationTestTags.ADD_TO_CONTACTS).assertCountEquals(0)
    }

    private fun openMenu() = compose.onNodeWithTag(ConversationTestTags.MENU).performClick()

    private fun show(
        state: ConversationUiState,
        onBlockSender: () -> Unit = {},
    ) = compose.setContent {
        SmsOrganizerTheme {
            ConversationScreen(
                state = state,
                onBack = {},
                onDraftChange = {},
                onSelectSim = {},
                onSend = {},
                onRetry = {},
                onDownload = {},
                onBlockSender = onBlockSender,
                // 1.7b's, and nothing here uses it: this class is about the
                // sender, and forwarding is about one message.
                onForward = {},
                // 1.7d's, and nothing here uses them either: selection is
                // about some messages, and this class is about the sender.
                onToggleSelection = {},
                onClearSelection = {},
                onDeleteSelected = {},
                onMarkSelectedRead = {},
                onUndoDelete = {},
                now = NOW,
                zone = UTC,
            )
        }
    }

    private fun state(contactTarget: ContactTarget?) =
        ConversationUiState(
            title = "Sakura",
            messages = listOf(received()),
            isLoading = false,
            contactTarget = contactTarget,
        )

    private fun received() =
        Message(
            id = 1,
            threadId = 7,
            address = NUMBER,
            body = "See you at 7",
            timestamp = RECEIVED_MS,
            box = MessageBox.INBOX,
            isRead = true,
        )

    private companion object {
        val UTC: ZoneId = ZoneId.of("UTC")

        const val NUMBER = "+919876500000"

        /**
         * A contact lookup uri in the shape the provider hands over, synthetic
         * (CLAUDE.md). A literal here, because what this screen does with it is
         * pass it along untouched -- the shape is pinned where it is built
         * (`PhoneLookupContactRepositoryTest`).
         */
        const val LOOKUP_URI = "content://com.android.contacts/contacts/lookup/0r7-4A94/11"

        /** 5 December 2026, 17:00 UTC, and a message at 09:41 the same day. */
        const val NOW = 1_796_490_000_000L
        const val RECEIVED_MS = 1_796_463_660_000L
    }
}
