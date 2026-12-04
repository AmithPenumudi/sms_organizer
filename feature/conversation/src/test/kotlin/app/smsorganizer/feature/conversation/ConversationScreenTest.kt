package app.smsorganizer.feature.conversation

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate
import java.time.ZoneId

/**
 * The conversation screen's states and its accessibility contract. TC-UI-02 --
 * the screenshots -- is `ConversationScreenshotTest`.
 *
 * Every case pins the time zone to UTC. Day headings are the one thing on this
 * screen that depends on the zone: "Today" and "Yesterday" are decided by which
 * calendar day a timestamp falls in, so a test left on the host's zone would
 * pass in London and fail in Kolkata.
 */
@RunWith(RobolectricTestRunner::class)
class ConversationScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `a message shows its text and the time it arrived`() {
        show(state(messages = listOf(received())))

        // Unmerged: a bubble replaces its children's semantics with one
        // description for TalkBack (see MessageBubble), so in the merged tree
        // the body and the time are not separate nodes. The unmerged tree is
        // what proves the Text composables really render them.
        compose.onNodeWithText("See you at 7", useUnmergedTree = true).assertExists()
        // The formatter's output rather than a literal: which string "9:41 am"
        // is depends on the locale, and that choice belongs to
        // ConversationItemsTest. What matters here is that the bubble shows it.
        compose.onNodeWithText(bubbleTime(TODAY_0941, UTC), useUnmergedTree = true).assertExists()
    }

    @Test
    fun `the title says who the conversation is with`() {
        show(state(title = "Sakura", messages = listOf(received())))

        compose.onNodeWithText("Sakura").assertExists()
    }

    @Test
    fun `a thread with nobody left to name is shown as an unknown sender`() {
        show(state(title = "", messages = listOf(received())))

        compose.onNodeWithText("Unknown sender").assertExists()
    }

    /**
     * TalkBack cannot see which side a bubble sits on, so the direction has to
     * be in words. This is the accessibility half of TC-UI-03 for this screen.
     */
    @Test
    fun `a received message is announced as received`() {
        show(state(messages = listOf(received())))

        compose.onNodeWithContentDescription("Received: See you at 7, ${bubbleTime(TODAY_0941, UTC)}").assertExists()
    }

    @Test
    fun `a sent message is announced as ours`() {
        show(state(messages = listOf(sent())))

        compose.onNodeWithContentDescription("You: On my way, ${bubbleTime(TODAY_1215, UTC)}").assertExists()
    }

    @Test
    fun `a failed send says so, in the bubble and out loud`() {
        show(state(messages = listOf(failed())))

        compose.onNodeWithText("Not sent", useUnmergedTree = true).assertExists()
        compose
            .onNodeWithContentDescription("You: Call me, ${bubbleTime(TODAY_1232, UTC)}, Not sent")
            .assertExists()
    }

    @Test
    fun `messages from two days get a heading each`() {
        show(state(messages = listOf(received(timestamp = YESTERDAY_2010), sent())))

        compose.onNodeWithText("Today").assertExists()
        compose.onNodeWithText("Yesterday").assertExists()
    }

    /** One heading per day, not one per message. */
    @Test
    fun `messages from the same day share a single heading`() {
        show(state(messages = listOf(received(), sent(), failed())))

        compose.onAllNodesWithText("Today").assertCountEquals(1)
    }

    @Test
    fun `a day older than yesterday is given its date`() {
        show(state(messages = listOf(received(timestamp = OLDER_1105))))

        compose.onAllNodesWithText("Today").assertCountEquals(0)
        compose.onAllNodesWithText("Yesterday").assertCountEquals(0)
        // 28 November 2026, however this locale writes it.
        compose.onNodeWithText(dayDate(LocalDate.of(2026, 11, 28))).assertExists()
    }

    @Test
    fun `going back leaves the conversation`() {
        val backs = mutableListOf<Unit>()
        show(state(messages = listOf(received())), onBack = { backs += Unit })

        compose.onNodeWithTag(ConversationTestTags.BACK).performClick()

        assertThat(backs).hasSize(1)
    }

    @Test
    fun `an empty thread says so`() {
        show(state(messages = emptyList()))

        compose.onNodeWithTag(ConversationTestTags.EMPTY).assertExists()
        compose.onNodeWithText("No messages in this conversation").assertExists()
    }

    /** Loading is not empty, and must not claim the thread has no messages. */
    @Test
    fun `a loading thread shows progress rather than an empty state`() {
        show(ConversationUiState(isLoading = true))

        compose.onNodeWithTag(ConversationTestTags.LOADING).assertExists()
        compose.onAllNodesWithContentDescription("No messages in this conversation").assertCountEquals(0)
    }

    private fun show(
        state: ConversationUiState,
        onBack: () -> Unit = {},
    ) = compose.setContent {
        SmsOrganizerTheme {
            ConversationScreen(state = state, onBack = onBack, now = NOW, zone = UTC)
        }
    }

    private fun state(
        title: String = "Sakura",
        messages: List<Message> = emptyList(),
    ) = ConversationUiState(title = title, messages = messages, isLoading = false)

    private fun received(timestamp: Long = TODAY_0941) =
        message(id = 1, body = "See you at 7", timestamp = timestamp, box = MessageBox.INBOX)

    private fun sent() = message(id = 2, body = "On my way", timestamp = TODAY_1215, box = MessageBox.SENT)

    private fun failed() = message(id = 3, body = "Call me", timestamp = TODAY_1232, box = MessageBox.FAILED)

    private fun message(
        id: Long,
        body: String,
        timestamp: Long,
        box: MessageBox,
    ) = Message(
        id = id,
        threadId = 7,
        address = "+919876500000",
        body = body,
        timestamp = timestamp,
        box = box,
        isRead = true,
    )

    private companion object {
        val UTC: ZoneId = ZoneId.of("UTC")

        /** 5 December 2026, 17:00 UTC, and messages earlier the same day. */
        const val NOW = 1_796_490_000_000L
        const val TODAY_0941 = 1_796_463_660_000L
        const val TODAY_1215 = 1_796_472_900_000L
        const val TODAY_1232 = 1_796_473_920_000L
        const val YESTERDAY_2010 = 1_796_415_000_000L
        const val OLDER_1105 = 1_795_863_900_000L
    }
}
