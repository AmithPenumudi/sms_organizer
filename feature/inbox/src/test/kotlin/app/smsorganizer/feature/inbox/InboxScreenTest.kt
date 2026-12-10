package app.smsorganizer.feature.inbox

import android.content.Intent
import android.provider.ContactsContract
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.designsystem.formatConversationTimestamp
import app.smsorganizer.core.model.ContactTarget
import app.smsorganizer.core.model.ConversationSummary
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * TC-UI-03 (docs/07 §3.12) and the inbox's three states.
 *
 * Robolectric rather than an emulator, so these run on every push. TC-UI-01 --
 * the screenshots -- is `InboxScreenshotTest`.
 */
@RunWith(RobolectricTestRunner::class)
class InboxScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `a conversation shows who it is with, the last message and when`() {
        showInbox(InboxUiState(conversations = listOf(conversation()), isLoading = false))

        compose.onNodeWithText("Sakura").assertExists()
        compose.onNodeWithText("See you at 7").assertExists()
        // The formatter's output, not a literal: which string "9:41 am" is
        // depends on the locale, and choosing the format is
        // ConversationTimestampTest's job. What matters here is that the row
        // shows it at all.
        compose.onNodeWithText(formatConversationTimestamp(SENT, NOW)).assertExists()
    }

    /**
     * TC-UI-03. The unread dot is the one thing in a row with no text, so it is
     * the one thing that needs a description for TalkBack to mention it at all.
     */
    @Test
    fun `an unread conversation is announced as unread`() {
        showInbox(InboxUiState(conversations = listOf(conversation(isRead = false)), isLoading = false))

        compose.onNodeWithContentDescription("Unread").assertExists()
    }

    @Test
    fun `a read conversation has no unread marker`() {
        showInbox(InboxUiState(conversations = listOf(conversation(isRead = true)), isLoading = false))

        compose.onAllNodesWithContentDescription("Unread").assertCountEquals(0)
    }

    @Test
    fun `a thread with no recipient left is shown as an unknown sender`() {
        showInbox(InboxUiState(conversations = listOf(conversation(displayName = "")), isLoading = false))

        compose.onNodeWithText("Unknown sender").assertExists()
    }

    @Test
    fun `tapping a conversation opens that thread`() {
        val opened = mutableListOf<Long>()
        showInbox(
            state = InboxUiState(conversations = listOf(conversation()), isLoading = false),
            onEvent = { event -> opened += (event as InboxEvent.OpenConversation).threadId },
        )

        compose.onNodeWithTag(InboxTestTags.conversationRow(threadId = 7)).performClick()

        assertThat(opened).containsExactly(7L)
    }

    @Test
    fun `an inbox with no conversations says so`() {
        showInbox(InboxUiState(conversations = emptyList(), isLoading = false))

        compose.onNodeWithTag(InboxTestTags.EMPTY).assertExists()
        compose.onNodeWithText("No messages yet").assertExists()
    }

    /** Loading is not the same as empty, and must not claim there are no messages. */
    @Test
    fun `a loading inbox shows progress rather than an empty state`() {
        showInbox(InboxUiState(isLoading = true))

        compose.onNodeWithTag(InboxTestTags.LOADING).assertExists()
        compose.onAllNodesWithContentDescription("No messages yet").assertCountEquals(0)
    }

    /**
     * The only way into the new-message screen from inside the app (FR-M8,
     * step 1.4e); the other way in is a `SENDTO` from another app.
     */
    @Test
    fun `tapping the button asks for a new message`() {
        val events = mutableListOf<InboxEvent>()
        showInbox(InboxUiState(conversations = listOf(conversation()), isLoading = false)) { events += it }

        compose.onNodeWithTag(InboxTestTags.COMPOSE).performClick()

        assertThat(events).containsExactly(InboxEvent.ComposeNew)
    }

    /**
     * An inbox with nothing in it is exactly where a user wants to start their
     * first message, so the button is drawn there too.
     */
    @Test
    fun `an empty inbox still offers a new message`() {
        showInbox(InboxUiState(conversations = emptyList(), isLoading = false))

        compose.onNodeWithTag(InboxTestTags.COMPOSE).assertExists()
    }

    /** NFR-7: an icon with no words of its own. */
    @Test
    fun `the new-message button is reachable by name`() {
        showInbox(InboxUiState(conversations = emptyList(), isLoading = false))

        compose.onNodeWithContentDescription("New message").assertExists()
    }

    /**
     * The provider's `snippet` is the last message's text, and an image MMS
     * usually has none (docs/04 §2), so a row that drew it as it comes would
     * have a blank second line -- which reads as a row that failed to load
     * rather than as a picture (step 1.5b).
     */
    @Test
    fun `a conversation whose last message has no text says there is an attachment`() {
        showInbox(
            InboxUiState(conversations = listOf(conversation(snippet = "")), isLoading = false),
        )

        compose.onNodeWithText("Attachment").assertExists()
    }

    @Test
    fun `a conversation with text shows the text and no placeholder`() {
        showInbox(InboxUiState(conversations = listOf(conversation()), isLoading = false))

        compose.onNodeWithText("See you at 7").assertExists()
        compose.onAllNodesWithText("Attachment").assertCountEquals(0)
    }

    @Test
    fun `tapping search opens the search screen`() {
        val events = mutableListOf<InboxEvent>()
        showInbox(InboxUiState(conversations = listOf(conversation()), isLoading = false), onEvent = { events += it })

        compose.onNodeWithTag(InboxTestTags.SEARCH).performClick()

        assertThat(events).containsExactly(InboxEvent.Search)
    }

    /** TC-UI-03: the magnifying glass has no words of its own. */
    @Test
    fun `the search button is described for a screen reader`() {
        showInbox(InboxUiState(conversations = listOf(conversation()), isLoading = false))

        compose.onNodeWithContentDescription("Search").assertExists()
    }

    @Test
    fun `search is offered on an inbox with nothing in it`() {
        showInbox(InboxUiState(isLoading = false))

        // The empty state is a phone whose messages this app cannot see yet,
        // not a phone with no messages: hiding search there hides it exactly
        // where somebody might go looking for one.
        compose.onNodeWithTag(InboxTestTags.SEARCH).assertExists()
    }

    /**
     * FR-M12's way back: the Blocked folder is the only place a block can be
     * undone while there is no app database (docs/06 §1.6), so the inbox has to
     * offer a way in.
     */
    @Test
    fun `the overflow opens the Blocked folder`() {
        val events = mutableListOf<InboxEvent>()
        showInbox(
            state = InboxUiState(conversations = listOf(conversation()), isLoading = false),
            onEvent = { event -> events += event },
        )

        compose.onNodeWithTag(InboxTestTags.MENU).performClick()
        compose.onNodeWithTag(InboxTestTags.BLOCKED).performClick()

        assertThat(events).containsExactly(InboxEvent.OpenBlocked)
    }

    /** TC-UI-03: the overflow has no words of its own. */
    @Test
    fun `the overflow is announced to a screen reader`() {
        showInbox(InboxUiState(conversations = listOf(conversation()), isLoading = false))

        compose.onNodeWithContentDescription("More options").assertExists()
    }

    @Test
    fun `the Blocked folder is reachable from an inbox with nothing in it`() {
        showInbox(InboxUiState(isLoading = false))

        // For the reason search is: an empty inbox is where somebody wonders
        // where their messages went, and a sender they blocked is one answer.
        compose.onNodeWithTag(InboxTestTags.MENU).assertExists()
    }

    // ---- Deleting, with undo (step 1.6c, TC-DEL-01) ----

    @Test
    fun `a long press on a conversation offers to delete it`() {
        showInbox(InboxUiState(conversations = listOf(conversation()), isLoading = false))

        compose.onNodeWithTag(InboxTestTags.conversationRow(threadId = 7)).performTouchInput { longClick() }

        compose.onNodeWithTag(InboxTestTags.deleteConversation(threadId = 7)).assertExists()
    }

    @Test
    fun `nothing is offered until it is asked for`() {
        showInbox(InboxUiState(conversations = listOf(conversation()), isLoading = false))

        // An ordinary tap opens the thread. A Delete sitting on every row is a
        // destructive action one mis-tap away, which docs/10 §5 answers with
        // undo and not with a dialogue -- but it still has to be asked for.
        compose.onAllNodesWithText("Delete").assertCountEquals(0)
    }

    @Test
    fun `tapping Delete asks for the conversation as the row showed it`() {
        val events = mutableListOf<InboxEvent>()
        showInbox(
            state = InboxUiState(conversations = listOf(conversation()), isLoading = false),
            onEvent = { events += it },
        )

        compose.onNodeWithTag(InboxTestTags.conversationRow(threadId = 7)).performTouchInput { longClick() }
        compose.onNodeWithTag(InboxTestTags.deleteConversation(threadId = 7)).performClick()

        // The timestamp travels with the request: the delete does not happen
        // yet, and a message arriving inside the undo window has to be told
        // apart from the thread the user was looking at (ADR-0009).
        assertThat(events).containsExactly(InboxEvent.DeleteConversation(threadId = 7, lastMessageAt = SENT))
        // And the menu goes, or it is left hanging over the undo bar that
        // answers the tap.
        compose.onAllNodesWithTag(InboxTestTags.deleteConversation(threadId = 7)).assertCountEquals(0)
    }

    @Test
    fun `a pending delete is on offer to undo`() {
        showInbox(InboxUiState(conversations = emptyList(), isLoading = false, isDeletePending = true))

        compose.onNodeWithTag(InboxTestTags.UNDO_BAR).assertExists()
        compose.onNodeWithText("Conversation deleted").assertExists()
        compose.onNodeWithText("Undo").assertExists()
    }

    @Test
    fun `an inbox with nothing pending has no undo bar`() {
        showInbox(InboxUiState(conversations = listOf(conversation()), isLoading = false))

        // The bar is drawn from the pending delete and from nothing else, so
        // there is no second timer that could leave it up (step 1.6c).
        compose.onAllNodesWithText("Undo").assertCountEquals(0)
    }

    @Test
    fun `tapping Undo asks to keep the conversation`() {
        val events = mutableListOf<InboxEvent>()
        showInbox(
            state = InboxUiState(isLoading = false, isDeletePending = true),
            onEvent = { events += it },
        )

        compose.onNodeWithTag(InboxTestTags.UNDO).performClick()

        assertThat(events).containsExactly(InboxEvent.UndoDelete)
    }

    // ---- The contacts app, from a row (step 1.7c, TC-CONT-01, TC-CONT-02) ----

    @Test
    fun `a long press on an unsaved number offers to add it to contacts`() {
        showInbox(InboxUiState(conversations = listOf(unsavedNumber()), isLoading = false))

        compose.onNodeWithTag(InboxTestTags.conversationRow(threadId = 7)).performTouchInput { longClick() }

        compose.onNodeWithTag(InboxTestTags.addToContacts(threadId = 7)).assertExists()
        // And not the other wording. One tag would let this test pass whichever
        // item was drawn, which is the whole difference the step is about.
        compose.onAllNodesWithTag(InboxTestTags.openContact(threadId = 7)).assertCountEquals(0)
    }

    @Test
    fun `a long press on a saved contact offers to open it instead`() {
        showInbox(InboxUiState(conversations = listOf(savedContact()), isLoading = false))

        compose.onNodeWithTag(InboxTestTags.conversationRow(threadId = 7)).performTouchInput { longClick() }

        compose.onNodeWithTag(InboxTestTags.openContact(threadId = 7)).assertExists()
        // Offering to *add* a number somebody is already saved under is how a
        // user ends up with two contacts for one person.
        compose.onAllNodesWithTag(InboxTestTags.addToContacts(threadId = 7)).assertCountEquals(0)
    }

    /** TC-CONT-02, at the screen: `AX-HDFCBK-T` cannot be a contact. */
    @Test
    fun `a sender that cannot be a contact is offered neither`() {
        showInbox(InboxUiState(conversations = listOf(conversation(displayName = "AX-HDFCBK-T")), isLoading = false))

        compose.onNodeWithTag(InboxTestTags.conversationRow(threadId = 7)).performTouchInput { longClick() }

        compose.onAllNodesWithTag(InboxTestTags.addToContacts(threadId = 7)).assertCountEquals(0)
        compose.onAllNodesWithTag(InboxTestTags.openContact(threadId = 7)).assertCountEquals(0)
        // The menu is still there: Delete is offered on every row.
        compose.onNodeWithTag(InboxTestTags.deleteConversation(threadId = 7)).assertExists()
    }

    /**
     * The hand-off. Which extras ride on the intent is settled in
     * `ContactsAppTest`, next to the code that builds it; what this test adds is
     * that the row's own number is the one that gets there, and that no
     * [InboxEvent] is invented for something nothing comes back from.
     */
    @Test
    fun `tapping Add to contacts hands the number to the contacts app`() {
        val events = mutableListOf<InboxEvent>()
        showInbox(
            state = InboxUiState(conversations = listOf(unsavedNumber()), isLoading = false),
            onEvent = { events += it },
        )

        compose.onNodeWithTag(InboxTestTags.conversationRow(threadId = 7)).performTouchInput { longClick() }
        compose.onNodeWithTag(InboxTestTags.addToContacts(threadId = 7)).performClick()

        val started = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity
        assertThat(started.action).isEqualTo(ContactsContract.Intents.Insert.ACTION)
        assertThat(started.getStringExtra(ContactsContract.Intents.Insert.PHONE)).isEqualTo("+919876500000")
        assertThat(events).isEmpty()
        // And the menu goes, or it is left hanging over the other app's screen.
        compose.onAllNodesWithTag(InboxTestTags.addToContacts(threadId = 7)).assertCountEquals(0)
    }

    @Test
    fun `tapping Open contact opens the contact the row already has`() {
        showInbox(InboxUiState(conversations = listOf(savedContact()), isLoading = false))

        compose.onNodeWithTag(InboxTestTags.conversationRow(threadId = 7)).performTouchInput { longClick() }
        compose.onNodeWithTag(InboxTestTags.openContact(threadId = 7)).performClick()

        val started = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity
        assertThat(started.action).isEqualTo(Intent.ACTION_VIEW)
        assertThat(started.data.toString()).isEqualTo(LOOKUP_URI)
    }

    private fun showInbox(
        state: InboxUiState,
        onEvent: (InboxEvent) -> Unit = {},
    ) = compose.setContent {
        SmsOrganizerTheme {
            InboxScreen(state = state, onEvent = onEvent, now = NOW)
        }
    }

    private fun unsavedNumber() =
        conversation(displayName = "+919876500000", contactTarget = ContactTarget.Unsaved("+919876500000"))

    private fun savedContact() = conversation(contactTarget = ContactTarget.Saved(LOOKUP_URI))

    private fun conversation(
        threadId: Long = 7,
        displayName: String = "Sakura",
        isRead: Boolean = true,
        snippet: String = "See you at 7",
        contactTarget: ContactTarget? = null,
    ) = ConversationSummary(
        threadId = threadId,
        displayName = displayName,
        snippet = snippet,
        timestamp = SENT,
        isRead = isRead,
        contactTarget = contactTarget,
    )

    private companion object {
        /** 4 December 2026, 17:00 UTC, and a message sent at 09:41 the same day. */
        const val NOW = 1_796_490_000_000L
        const val SENT = 1_796_463_660_000L

        /**
         * A contact lookup uri in the shape the provider hands over. Synthetic
         * (CLAUDE.md), and a literal here rather than built with
         * `Contacts.getLookupUri`, because what this screen does with it is pass
         * it along untouched -- the *shape* is pinned where it is produced
         * (`PhoneLookupContactRepositoryTest`).
         */
        const val LOOKUP_URI = "content://com.android.contacts/contacts/lookup/0r7-4A94/11"
    }
}
