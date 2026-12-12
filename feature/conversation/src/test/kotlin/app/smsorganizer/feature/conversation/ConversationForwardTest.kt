package app.smsorganizer.feature.conversation

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.model.Attachment
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MmsWaiting
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.ZoneId

/**
 * Forwarding a message from the thread it is in: **TC-FWD-01**, step 1.7b.
 *
 * Its own class rather than more of `ConversationActionsTest`, which is 1.7a's
 * two claims about one bubble -- what reaches the clipboard and what the
 * provider knows. This is a third claim of a different shape: forwarding is the
 * one item in that menu which does nothing here and asks the graph to go
 * somewhere, so what there is to assert is *what is reported* and, just as
 * much, **what is not done**.
 *
 * Which composer the report opens, with which arguments, is `ForwardRouteTest`
 * in `:app`: this screen may not name a destination (docs/03 §2) and the test
 * that owns a claim is the one that calls the layer deciding it.
 *
 * Every address and body is synthetic (CLAUDE.md).
 */
@RunWith(RobolectricTestRunner::class)
class ConversationForwardTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `a bubble's menu offers forward`() {
        show(state(listOf(received())))

        openMenu()

        compose.onNodeWithTag(ConversationTestTags.forward(MessageKind.SMS, 1)).assertExists()
    }

    @Test
    fun `forwarding reports the message the menu was opened on`() {
        val forwarded = mutableListOf<Message>()
        // Two messages, because a screen that reported "the newest" or "the
        // first" would pass with one and be wrong on every thread.
        show(state(listOf(received(), sent())), onForward = forwarded::add)

        openMenu(id = 2)
        compose.onNodeWithTag(ConversationTestTags.forward(MessageKind.SMS, 2)).performClick()

        assertThat(forwarded.map { it.id to it.body }).containsExactly(2L to "On my way")
    }

    /** 1.6c's survivor, held to here too: a menu left open hangs over what answers the tap. */
    @Test
    fun `forwarding closes the menu behind it`() {
        show(state(listOf(received())))

        openMenu()
        compose.onNodeWithTag(ConversationTestTags.forward(MessageKind.SMS, 1)).performClick()

        compose.onAllNodesWithTag(ConversationTestTags.forward(MessageKind.SMS, 1)).assertCountEquals(0)
    }

    /**
     * TC-FWD-01's third claim, at the only layer on this screen that could
     * break it: **the original thread is unchanged.**
     *
     * Forwarding writes nothing, so what this asserts is an absence -- nothing
     * was sent, no draft was touched, nothing was retried or re-fetched. Those
     * are the four events this screen has, and `onSend` is the sharp one: it
     * would put a *new row in the thread the user was reading*, which is
     * exactly the row TC-FWD-01 forbids. The four are asserted together
     * because "unchanged" is a claim about all of them and not about the one
     * that happens to be easiest to break.
     */
    @Test
    fun `forwarding writes nothing to the thread it came from`() {
        val done = mutableListOf<String>()
        show(
            state(listOf(received())),
            onSend = { done += "send" },
            onDraftChange = { done += "draft" },
            onRetry = { done += "retry" },
            onDownload = { done += "download" },
        )

        openMenu()
        compose.onNodeWithTag(ConversationTestTags.forward(MessageKind.SMS, 1)).performClick()

        assertThat(done).isEmpty()
    }

    /**
     * The MMS scope decision, from the user's side (docs/06 §1.7b): v1 forwards
     * words, so a message that is a picture is not offered the item at all.
     *
     * Not offered rather than offered-and-empty: a Forward on a photo message
     * would open a composer with nothing in it, and the user would have no way
     * of telling whether the picture was attached and invisible or simply gone.
     */
    @Test
    fun `forward is not offered on a message that is only a picture`() {
        show(state(listOf(photo())))

        openMenu(kind = MessageKind.MMS, id = 3)

        compose.onAllNodesWithTag(ConversationTestTags.forward(MessageKind.MMS, 3)).assertCountEquals(0)
        // The menu did open, and its other items are there: the absence above
        // is the guard and not a bubble that ignored the gesture.
        compose.onNodeWithTag(ConversationTestTags.details(MessageKind.MMS, 3)).assertExists()
    }

    /**
     * The quieter half of the same decision, and the one worth a test of its
     * own: a photo *with a caption* has words to forward, and forwarding them
     * would send the caption and drop the picture with nothing saying so.
     */
    @Test
    fun `forward is not offered on a picture that has a caption either`() {
        show(state(listOf(photo().copy(body = "This is the one"))))

        openMenu(kind = MessageKind.MMS, id = 3)

        compose.onAllNodesWithTag(ConversationTestTags.forward(MessageKind.MMS, 3)).assertCountEquals(0)
    }

    /**
     * A text-only MMS is words, and words are what v1 forwards. Such rows are
     * real -- a subject, or a body too long for one SMS -- so the guard tests
     * the content and not the table it came from.
     */
    @Test
    fun `forward is offered on an MMS that is only words`() {
        show(state(listOf(photo().copy(body = "Flat 4, second floor", attachments = emptyList()))))

        openMenu(kind = MessageKind.MMS, id = 3)

        compose.onNodeWithTag(ConversationTestTags.forward(MessageKind.MMS, 3)).assertExists()
    }

    /**
     * `isNotBlank` and not `isNotEmpty`, which is a distinction a mutation
     * found rather than a thought: a body of nothing but whitespace is a body
     * with nothing in it, and forwarding one opens a composer that cannot send
     * (`ComposeUiState.canSend` wants a non-blank draft too). The user would be
     * looking at an empty box with a dead Send button and no idea why.
     */
    @Test
    fun `forward is not offered on a message that is only whitespace`() {
        show(state(listOf(received().copy(body = "   \n "))))

        openMenu()

        compose.onAllNodesWithTag(ConversationTestTags.forward(MessageKind.SMS, 1)).assertCountEquals(0)
        compose.onNodeWithTag(ConversationTestTags.details(MessageKind.SMS, 1)).assertExists()
    }

    /**
     * A message the carrier has announced and nothing has fetched has no words
     * yet, so there is nothing to forward. It needs no clause of its own in
     * `canBeForwarded` -- a waiting message has an empty body by construction
     * -- and this is the test that says the empty-body rule is what covers it.
     */
    @Test
    fun `forward is not offered on a message still at the carrier`() {
        show(state(listOf(waiting())))

        openMenu(kind = MessageKind.MMS, id = 4)

        compose.onAllNodesWithTag(ConversationTestTags.forward(MessageKind.MMS, 4)).assertCountEquals(0)
    }

    private fun openMenu(
        kind: MessageKind = MessageKind.SMS,
        id: Long = 1,
    ) = compose.onNodeWithTag(ConversationTestTags.actions(kind, id)).performClick()

    @Suppress("LongParameterList")
    private fun show(
        state: ConversationUiState,
        onForward: (Message) -> Unit = {},
        onSend: () -> Unit = {},
        onDraftChange: (String) -> Unit = {},
        onRetry: (Long) -> Unit = {},
        onDownload: (Long) -> Unit = {},
    ) = compose.setContent {
        SmsOrganizerTheme {
            ConversationScreen(
                state = state,
                onBack = {},
                onDraftChange = onDraftChange,
                onSelectSim = {},
                onSend = onSend,
                onRetry = onRetry,
                onDownload = onDownload,
                onBlockSender = {},
                onForward = onForward,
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

    private fun state(messages: List<Message>) =
        ConversationUiState(
            title = "Sakura",
            messages = messages,
            isLoading = false,
        )

    private fun received() =
        Message(
            id = 1,
            threadId = 7,
            address = "+919876500000",
            body = "See you at 7",
            timestamp = RECEIVED_MS,
            box = MessageBox.INBOX,
            isRead = true,
        )

    private fun sent() = received().copy(id = 2, body = "On my way", box = MessageBox.SENT)

    private fun photo() =
        received().copy(
            id = 3,
            body = "",
            kind = MessageKind.MMS,
            attachments = listOf(Attachment(uri = "content://mms/part/9", contentType = "image/jpeg")),
        )

    private fun waiting() =
        received().copy(
            id = 4,
            body = "",
            kind = MessageKind.MMS,
            waiting = MmsWaiting(sizeBytes = 48_000, expiresAt = NOW + ONE_DAY_MS),
        )

    private companion object {
        val UTC: ZoneId = ZoneId.of("UTC")

        /** 5 December 2026: 17:00 UTC now, the messages at 09:41. */
        const val NOW = 1_796_490_000_000L
        const val RECEIVED_MS = 1_796_463_660_000L
        const val ONE_DAY_MS = 86_400_000L
    }
}
